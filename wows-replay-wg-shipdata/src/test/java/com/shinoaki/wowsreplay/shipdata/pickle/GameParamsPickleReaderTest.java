package com.shinoaki.wowsreplay.shipdata.pickle;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** GameParamsPickleReader：手工拼的极小 pickle 覆盖协议 2 常用 opcode + 4 常见 opcode + 异常。 */
class GameParamsPickleReaderTest {

    private static ByteArrayOutputStream out() {
        return new ByteArrayOutputStream();
    }

    private static void proto(ByteArrayOutputStream o) {
        o.write(0x80);
        o.write(2);
    }

    private static void global(ByteArrayOutputStream o, String module, String name) {
        o.write('c');
        o.writeBytes((module + "\n" + name + "\n").getBytes(StandardCharsets.ISO_8859_1));
    }

    private static void shortStr(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        o.write('U');
        o.write(b.length);
        o.writeBytes(b);
    }

    private static void shortUnicode(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        o.write(0x8c);
        o.write(b.length);
        o.writeBytes(b);
    }

    private static void binInt1(ByteArrayOutputStream o, int v) {
        o.write('K');
        o.write(v);
    }

    private static void binFloat(ByteArrayOutputStream o, double v) {
        long bits = Double.doubleToLongBits(v);
        o.write('G');
        for (int i = 7; i >= 0; i--) o.write((int) ((bits >>> (8 * i)) & 0xFF));
    }

    @Test
    void decodesProto2DictWithScalars() {
        var o = out();
        proto(o);
        o.write('}');
        shortStr(o, "a");
        binInt1(o, 5);
        o.write('s');
        shortStr(o, "b");
        binFloat(o, 3.14159);
        o.write('s');
        shortStr(o, "c");
        o.write(0x8a); // LONG1
        o.write(2);
        o.write(0x01);
        o.write(0x00);
        o.write('s');
        shortStr(o, "d");
        o.write('N');
        o.write('s');
        o.write('.');
        byte[] bytes = o.toByteArray();

        var dec = GameParamsPickleReader.read(bytes);
        assertEquals(2, dec.protocol());
        var m = (Map<?, ?>) dec.value();
        assertEquals(5L, m.get("a"));
        assertEquals(3.14159, (Double) m.get("b"), 1e-12);
        assertEquals(1L, m.get("c"));
        assertTrue(m.containsKey("d"));
        assertNull(m.get("d"));
        assertEquals(1, dec.opcodeCounts().get("PROTO"));
        assertEquals(4, dec.opcodeCounts().get("SHORT_BINSTRING"));
        assertEquals(4, dec.opcodeCounts().get("SETITEM"));
    }

    @Test
    void decodesNewObjAndBuild() {
        var o = out();
        proto(o);
        global(o, "GameParams", "GPData");
        o.write(')'); // EMPTY_TUPLE
        o.write(0x81); // NEWOBJ
        o.write('}');
        shortStr(o, "id");
        binInt1(o, 7);
        o.write('s');
        shortStr(o, "name");
        shortStr(o, "PZSC719_Tianjin");
        o.write('s');
        o.write('b'); // BUILD
        o.write('.');

        Object v = GameParamsPickleReader.decode(o.toByteArray());
        var ro = assertInstanceOf(RawObject.class, v);
        assertEquals("GPData", ro.className());
        assertEquals(7L, ro.get("id"));
        assertEquals("PZSC719_Tianjin", ro.get("name"));
    }

    @Test
    void decodesTuplesMarkAndAppend() {
        var o2 = out();
        proto(o2);
        o2.write(']');
        binInt1(o2, 2);
        binInt1(o2, 3);
        o2.write(0x86);
        o2.write('a');
        o2.write('(');
        binInt1(o2, 7);
        binInt1(o2, 8);
        o2.write('t'); // TUPLE from mark
        o2.write('a');
        binInt1(o2, 9);
        o2.write(0x85); // TUPLE1
        o2.write('a');
        o2.write('.');

        var list = (List<?>) GameParamsPickleReader.decode(o2.toByteArray());
        assertEquals(3, list.size());
        assertEquals(new Tuple(List.of(2L, 3L)), list.get(0));
        assertEquals(new Tuple(List.of(7L, 8L)), list.get(1));
        assertEquals(new Tuple(List.of(9L)), list.get(2));
    }

    @Test
    void decodesObjInstAndReduce() {
        var o = out();
        proto(o);
        // OBJ: MARK, class, args..., 'o'
        o.write('(');
        global(o, "GameParams", "TypeInfo");
        binInt1(o, 1);
        o.write('o');
        o.write('.');
        var ti = assertInstanceOf(RawObject.class, GameParamsPickleReader.decode(o.toByteArray()));
        assertEquals("TypeInfo", ti.className());

        var o2 = out();
        proto(o2);
        global(o2, "copy_reg", "_reconstructor");
        o2.write('(');
        global(o2, "GameParams", "GPData");
        global(o2, "__builtin__", "object");
        o2.write('N');
        o2.write('t');
        o2.write('R');
        o2.write('}');
        shortStr(o2, "index");
        shortStr(o2, "PZSC719");
        o2.write('s');
        o2.write('b');
        o2.write('.');
        var ro = assertInstanceOf(RawObject.class, GameParamsPickleReader.decode(o2.toByteArray()));
        assertEquals("GPData", ro.className());
        assertEquals("PZSC719", ro.get("index"));
    }

    @Test
    void decodesProto4ShortUnicodeStackGlobalAndMemoize() {
        var o = out();
        o.write(0x80);
        o.write(4);
        o.write(0x95);
        o.writeBytes(new byte[8]); // FRAME
        shortUnicode(o, "GameParams");
        shortUnicode(o, "GPData");
        o.write(0x93); // STACK_GLOBAL
        o.write(')');
        o.write(0x81); // NEWOBJ
        o.write('}');
        shortUnicode(o, "id");
        binInt1(o, 3);
        o.write('s');
        o.write('b');
        o.write(0x94); // MEMOIZE
        o.write('.');
        var ro = assertInstanceOf(RawObject.class, GameParamsPickleReader.decode(o.toByteArray()));
        assertEquals("GPData", ro.className());
        assertEquals(3L, ro.get("id"));
    }

    @Test
    void decodesPy2BytesUtf8ThenLatin1() {
        var o = out();
        proto(o);
        o.write(']');
        // 中文（合法 UTF-8）
        byte[] zh = "中文".getBytes(StandardCharsets.UTF_8);
        o.write('U');
        o.write(zh.length);
        o.writeBytes(zh);
        o.write('a');
        // 单字节 0xE9（非法 UTF-8）→ latin1 é
        o.write('U');
        o.write(1);
        o.write(0xE9);
        o.write('a');
        o.write('.');
        var list = (List<?>) GameParamsPickleReader.decode(o.toByteArray());
        assertEquals("中文", list.get(0));
        assertEquals("\u00e9", list.get(1));
    }

    @Test
    void decodesNegativeLong1() {
        var o = out();
        proto(o);
        o.write(0x8a);
        o.write(1);
        o.write(0xFF);
        o.write('.');
        assertEquals(-1L, GameParamsPickleReader.decode(o.toByteArray()));
    }

    @Test
    void rejectsUnknownGlobalUnknownOpcodeAndTruncated() {
        var o = out();
        proto(o);
        global(o, "os", "system");
        o.write('.');
        var e1 = assertThrows(PickleException.class, () -> GameParamsPickleReader.decode(o.toByteArray()));
        assertTrue(e1.getMessage().contains("unsupported GLOBAL: os.system"), e1.getMessage());

        var o2 = out();
        proto(o2);
        o2.write(0xFE);
        var e2 = assertThrows(PickleException.class, () -> GameParamsPickleReader.decode(o2.toByteArray()));
        assertEquals(2, e2.offset());
        assertEquals(0xFE, e2.opcode());

        var o3 = out();
        proto(o3);
        o3.write('U');
        o3.write(5);
        o3.writeBytes(new byte[]{'a', 'b'});
        assertThrows(PickleException.class, () -> GameParamsPickleReader.decode(o3.toByteArray()));

        assertThrows(PickleException.class, () -> GameParamsPickleReader.decode(new byte[0]));
    }

    @Test
    void appliesBuildTupleStateAndSingleDictArgs() {
        var o = out();
        proto(o);
        // GPData({...}) — 构造参数是单 dict
        global(o, "GameParams", "GPData");
        o.write('}');
        shortStr(o, "a");
        binInt1(o, 1);
        o.write('s');
        o.write(0x85); // TUPLE1
        o.write(0x81); // NEWOBJ
        o.write('.');
        var ro = assertInstanceOf(RawObject.class, GameParamsPickleReader.decode(o.toByteArray()));
        assertEquals(1L, ro.get("a"));

        // BUILD 状态为 (dict, slotState) 两元组
        var o2 = out();
        proto(o2);
        global(o2, "GameParams", "GPData");
        o2.write(')');
        o2.write(0x81);
        o2.write('(');
        o2.write('}');
        shortStr(o2, "a");
        binInt1(o2, 1);
        o2.write('s');
        o2.write('}');
        shortStr(o2, "b");
        binInt1(o2, 2);
        o2.write('s');
        o2.write('t');
        o2.write('b');
        o2.write('.');
        var ro2 = assertInstanceOf(RawObject.class, GameParamsPickleReader.decode(o2.toByteArray()));
        assertEquals(1L, ro2.get("a"));
        assertEquals(2L, ro2.get("b"));
    }
}
