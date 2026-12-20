package com.shinoaki.wowsreplay.shipdata.pickle;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * GameParams.data 专用 pickle 解码器（协议 2 为主，兼容 0/1 与 4/5 常见 opcode）。
 *
 * <p>与 core 的 {@code PickleReader} 分开：它只支持回放子集且与回放解析共享静态审计状态。
 * 类白名单只有 {@code GameParams.GPData}、{@code GameParams.TypeInfo}、
 * {@code copy_reg._reconstructor}、{@code __builtin__.object}；其余 GLOBAL 直接抛错。</p>
 *
 * <p>容器模型：dict → {@code LinkedHashMap}、list → {@code ArrayList}、tuple → {@link Tuple}；
 * Python2 字节串按「UTF-8 优先，失败回退 latin1」解码。</p>
 */
public final class GameParamsPickleReader {

    /** 解码结果 + 审计计数。 */
    public record Decoded(Object value, int protocol, Map<String, Integer> opcodeCounts,
                          int maxMemoIndex, List<String> globals) {
    }

    private static final Tuple EMPTY_TUPLE = new Tuple(List.of());

    private final byte[] data;
    private int pos;
    private int proto;
    private final ArrayList<Object> stack = new ArrayList<>(1024);
    private final ArrayList<Integer> marks = new ArrayList<>(16);
    private final ArrayList<Object> memo = new ArrayList<>(1024);
    private final int[] counts = new int[256];
    private int maxMemoIndex = -1;
    private final ArrayList<String> globals = new ArrayList<>(4);

    private GameParamsPickleReader(byte[] data) {
        this.data = data;
    }

    /** 解码并返回顶层值。 */
    public static Object decode(byte[] data) {
        return read(data).value();
    }

    /** 解码并返回审计信息。 */
    public static Decoded read(byte[] data) {
        if (data == null || data.length == 0) {
            throw new PickleException("empty pickle stream", 0, -1);
        }
        var r = new GameParamsPickleReader(data);
        Object value = r.parse();
        return new Decoded(value, r.proto, r.counts(), r.maxMemoIndex, List.copyOf(r.globals));
    }

    // ── 类引用（GLOBAL 白名单）─────────────────────────────────────────

    private record ClassRef(String name) {
    }

    private record FuncRef(String name) {
    }

    private Object resolveGlobal(String module, String name) {
        String full = module + "." + name;
        globals.add(full);
        switch (full) {
            case "GameParams.GPData":
                return new ClassRef("GPData");
            case "GameParams.TypeInfo":
                return new ClassRef("TypeInfo");
            case "copy_reg._reconstructor", "copyreg._reconstructor":
                return new FuncRef("_reconstructor");
            case "__builtin__.object", "builtins.object":
                return new ClassRef("object");
            default:
                throw err("unsupported GLOBAL: " + full, -1);
        }
    }

    private Object instantiate(Object cls, List<Object> args) {
        if (cls instanceof ClassRef c) {
            RawObject obj = switch (c.name()) {
                case "GPData" -> new RawObject("GPData");
                case "TypeInfo" -> new RawObject("TypeInfo");
                case "object" -> new RawObject("object");
                default -> throw err("unsupported class: " + c.name(), -1);
            };
            // GPData() 构造参数为空；个别版本用单 dict 构造时直接作为字段
            if (args.size() == 1 && args.getFirst() instanceof Map<?, ?> m) {
                mergeState(obj, m);
            }
            return obj;
        }
        throw err("unsupported callable for NEWOBJ/OBJ: " + cls, -1);
    }

    private Object reduce(Object func, List<Object> args) {
        if (func instanceof FuncRef f && f.name().equals("_reconstructor")) {
            if (args.size() < 3) throw err("_reconstructor needs 3 args", -1);
            RawObject obj = (RawObject) instantiate(args.get(0), List.of());
            Object state = args.get(2);
            if (state instanceof Map<?, ?> m) {
                mergeState(obj, m);
            } else if (state instanceof Tuple t) {
                applyStateTuple(obj, t);
            }
            return obj;
        }
        if (func instanceof ClassRef) {
            return instantiate(func, args);
        }
        throw err("unsupported REDUCE callable: " + func, -1);
    }

    // ── 主循环 ────────────────────────────────────────────────────────

    private Object parse() {
        while (pos < data.length) {
            int op = data[pos++] & 0xFF;
            counts[op]++;
            switch (op) {
                // ── 帧/结束 ──
                case 0x80 -> proto = readU8();                       // PROTO
                case 0x95 -> { ensure(8); pos += 8; }                // FRAME（长度不参与解析）
                case '.' -> {                                          // STOP
                    return stack.isEmpty() ? null : pop();
                }
                // ── 栈 ──
                case '(' -> marks.add(stack.size());                 // MARK
                case '0' -> pop();                                   // POP
                case '1' -> {                                        // POP_MARK
                    int m = markPop();
                    while (stack.size() > m) stack.removeLast();
                }
                case '2' -> stack.add(peek());                       // DUP
                // ── 容器 ──
                case ')' -> stack.add(EMPTY_TUPLE);                  // EMPTY_TUPLE
                case ']' -> stack.add(new ArrayList<>());            // EMPTY_LIST
                case '}' -> stack.add(new LinkedHashMap<>());        // EMPTY_DICT
                case 0x8f -> stack.add(new LinkedHashSet<>());       // EMPTY_SET
                case 'l' -> {                                        // LIST
                    int m = markPop();
                    var items = new ArrayList<>(stack.subList(m, stack.size()));
                    stack.subList(m, stack.size()).clear();
                    stack.add(items);
                }
                case 'd' -> {                                        // DICT
                    int m = markPop();
                    int end = stack.size();
                    if (((end - m) & 1) != 0) throw err("DICT odd item count", op);
                    var dict = new LinkedHashMap<Object, Object>();
                    for (int i = m; i + 1 < end; i += 2) dict.put(stack.get(i), stack.get(i + 1));
                    stack.subList(m, end).clear();
                    stack.add(dict);
                }
                case 't' -> stack.add(tupleFromMark());              // TUPLE
                case 0x85 -> stack.add(tupleOf(pop()));              // TUPLE1
                case 0x86 -> {                                       // TUPLE2
                    Object b = pop();
                    Object a = pop();
                    stack.add(tupleOf(a, b));
                }
                case 0x87 -> {                                       // TUPLE3
                    Object c = pop();
                    Object b = pop();
                    Object a = pop();
                    stack.add(tupleOf(a, b, c));
                }
                // ── 累加 ──
                case 'a' -> {                                        // APPEND
                    Object v = pop();
                    asListMut("APPEND", peek()).add(v);
                }
                case 'e' -> {                                        // APPENDS
                    int m = markPop();
                    var list = asListMut("APPENDS", belowMark(m));
                    list.addAll(new ArrayList<>(stack.subList(m, stack.size())));
                    stack.subList(m, stack.size()).clear();
                }
                case 0x90 -> {                                       // ADDITEMS
                    int m = markPop();
                    var set = asSetMut("ADDITEMS", belowMark(m));
                    set.addAll(new ArrayList<>(stack.subList(m, stack.size())));
                    stack.subList(m, stack.size()).clear();
                }
                case 's' -> {                                        // SETITEM
                    Object v = pop();
                    Object k = pop();
                    Object d = peek();
                    if (!(d instanceof Map<?, ?>)) throw err("SETITEM target is not dict", op);
                    asMapMut("SETITEM", d).put(k, v);
                }
                case 'u' -> {                                        // SETITEMS
                    int m = markPop();
                    Object target = belowMark(m);
                    var dict = asMapMut("SETITEMS", target);
                    int end = stack.size();
                    if (((end - m) & 1) != 0) throw err("SETITEMS odd item count", op);
                    for (int i = m; i + 1 < end; i += 2) dict.put(stack.get(i), stack.get(i + 1));
                    stack.subList(m, end).clear();
                }
                // ── 标量 ──
                case 'N' -> stack.add(null);                         // NONE
                case 0x88 -> stack.add(Boolean.TRUE);                // NEWTRUE
                case 0x89 -> stack.add(Boolean.FALSE);               // NEWFALSE
                case 'K' -> stack.add((long) readU8());              // BININT1
                case 'M' -> stack.add((long) (readU8() | (readU8() << 8))); // BININT2
                case 'J' -> stack.add((long) readInt32LE());         // BININT
                case 'I' -> stack.add(parseLongText(readLine()));    // INT
                case 'L' -> {                                        // LONG
                    String s = readLine();
                    if (!s.isEmpty() && (s.endsWith("L") || s.endsWith("l"))) {
                        s = s.substring(0, s.length() - 1);
                    }
                    stack.add(normalizeLong(new BigInteger(s)));
                }
                case 'G' -> {                                        // BINFLOAT（大端 IEEE754）
                    ensure(8);
                    long bits = 0;
                    for (int i = 0; i < 8; i++) bits = (bits << 8) | (data[pos++] & 0xFFL);
                    stack.add(Double.longBitsToDouble(bits));
                }
                case 'F' -> stack.add(parseFloatText(readLine()));   // FLOAT
                case 0x8a -> stack.add(parseLongLE(readU8()));       // LONG1
                case 0x8b -> {                                       // LONG4
                    int len = readInt32LE();
                    if (len < 0 || len > 1_000_000) throw err("LONG4 invalid length " + len, op);
                    stack.add(parseLongLE(len));
                }
                // ── 字符串 ──
                case 'T' -> stack.add(readPy2String(readInt32LE(), op)); // BINSTRING
                case 'U' -> stack.add(readPy2String(readU8(), op));      // SHORT_BINSTRING
                case 'X' -> stack.add(readUtf8(readInt32LE(), op));      // BINUNICODE
                case 'V' -> stack.add(decodeRawUnicodeEscape(readLine())); // UNICODE
                case 'S' -> stack.add(readQuotedString(op));             // STRING
                case 'B' -> stack.add(readBytes(readInt32LE(), op));     // BINBYTES
                case 'C' -> stack.add(readBytes(readU8(), op));          // SHORT_BINBYTES
                case 0x8c -> stack.add(readUtf8(readU8(), op));          // SHORT_BINUNICODE
                case 0x8d -> stack.add(readUtf8(checkedLen(readUInt64LE(), op), op)); // BINUNICODE8
                case 0x8e, 0x96 -> stack.add(readBytes(checkedLen(readUInt64LE(), op), op)); // BINBYTES8 / BYTEARRAY8
                // ── memo ──
                case 'h' -> stack.add(memoGet(readU8(), op));            // BINGET
                case 'q' -> memoSet(readU8(), peek(), op);               // BINPUT
                case 'j' -> stack.add(memoGet(checkedMemoIndex(readUInt32LE(), op), op)); // LONG_BINGET
                case 'r' -> memoSet(checkedMemoIndex(readUInt32LE(), op), peek(), op);    // LONG_BINPUT
                case 'g' -> stack.add(memoGet(parseIntText(readLine()), op));             // GET
                case 'p' -> memoSet(parseIntText(readLine()), peek(), op);               // PUT
                case 0x94 -> memoSet(memo.size(), peek(), op);           // MEMOIZE
                // ── 对象 ──
                case 'c' -> {                                            // GLOBAL
                    String module = readLine();
                    String name = readLine();
                    stack.add(resolveGlobal(module, name));
                }
                case 0x93 -> {                                           // STACK_GLOBAL
                    Object name = pop();
                    Object module = pop();
                    stack.add(resolveGlobal(asString(module, op), asString(name, op)));
                }
                case 'o' -> {                                            // OBJ（proto 1）
                    int m = markPop();
                    var items = new ArrayList<>(stack.subList(m, stack.size()));
                    stack.subList(m, stack.size()).clear();
                    if (items.isEmpty()) throw err("OBJ without class", op);
                    stack.add(instantiate(items.getFirst(), items.subList(1, items.size())));
                }
                case 'i' -> {                                            // INST（proto 0/1）
                    String module = readLine();
                    String name = readLine();
                    int m = markPop();
                    var args = new ArrayList<>(stack.subList(m, stack.size()));
                    stack.subList(m, stack.size()).clear();
                    stack.add(instantiate(resolveGlobal(module, name), args));
                }
                case 0x81 -> {                                           // NEWOBJ
                    Object args = pop();
                    Object cls = pop();
                    stack.add(instantiate(cls, asArgs(args, op)));
                }
                case 0x92 -> {                                           // NEWOBJ_EX（kwargs 未用）
                    pop();
                    Object args = pop();
                    Object cls = pop();
                    stack.add(instantiate(cls, asArgs(args, op)));
                }
                case 'R' -> {                                            // REDUCE
                    Object argsObj = pop();
                    Object func = pop();
                    stack.add(reduce(func, asArgs(argsObj, op)));
                }
                case 'b' -> {                                            // BUILD
                    Object state = pop();
                    Object target = peek();
                    if (!(target instanceof RawObject ro)) {
                        if (state == null) break;
                        throw err("BUILD target is not RawObject: " + typeName(target), op);
                    }
                    if (state == null) break;
                    if (state instanceof Map<?, ?> m) {
                        mergeState(ro, m);
                    } else if (state instanceof Tuple t) {
                        applyStateTuple(ro, t);
                    } else {
                        throw err("unsupported BUILD state: " + typeName(state), op);
                    }
                }
                default -> throw err("unknown/unsupported opcode " + opcodeName(op), op);
            }
        }
        throw err("pickle stream ended without STOP", -1);
    }

    // ── 对象/栈辅助 ────────────────────────────────────────────────────

    private PickleException err(String message, int op) {
        return new PickleException(message, Math.max(0, pos - 1), op);
    }

    private static String typeName(Object v) {
        if (v == null) return "None";
        if (v instanceof Map<?, ?>) return "dict";
        if (v instanceof List<?>) return "list";
        if (v instanceof Tuple) return "tuple";
        if (v instanceof String) return "str";
        if (v instanceof RawObject o) return "<" + o.className() + ">";
        return v.getClass().getSimpleName();
    }

    private static void mergeState(RawObject ro, Map<?, ?> state) {
        for (Map.Entry<?, ?> e : state.entrySet()) {
            if (!(e.getKey() instanceof String key)) {
                throw new PickleException("BUILD state key is not str: " + e.getKey(), -1, -1);
            }
            ro.fields().put(key, e.getValue());
        }
    }

    /** Python slots 状态形态：{@code (dict, slotState)} 两元组，分别合并。 */
    private void applyStateTuple(RawObject ro, Tuple t) {
        if (t.size() != 2) {
            throw new PickleException("unsupported BUILD tuple state (size " + t.size() + ")", -1, -1);
        }
        if (t.get(0) instanceof Map<?, ?> m) mergeState(ro, m);
        if (t.get(1) instanceof Map<?, ?> m) mergeState(ro, m);
    }

    private Object pop() {
        if (stack.isEmpty()) throw err("stack underflow", -1);
        return stack.removeLast();
    }

    private Object peek() {
        if (stack.isEmpty()) throw err("stack is empty", -1);
        return stack.getLast();
    }

    private int markPop() {
        if (marks.isEmpty()) throw err("MARK missing", -1);
        return marks.removeLast();
    }

    private Object belowMark(int m) {
        if (m <= 0 || m - 1 >= stack.size()) throw err("malformed MARK", -1);
        return stack.get(m - 1);
    }

    private static Tuple tupleOf(Object... values) {
        return new Tuple(Collections.unmodifiableList(Arrays.asList(values)));
    }

    private Tuple tupleFromMark() {
        int m = markPop();
        var items = new ArrayList<>(stack.subList(m, stack.size()));
        stack.subList(m, stack.size()).clear();
        return new Tuple(Collections.unmodifiableList(items));
    }

    @SuppressWarnings("unchecked")
    private List<Object> asListMut(String what, Object obj) {
        if (obj instanceof List<?> list) return (List<Object>) list;
        throw err(what + " target is not list: " + typeName(obj), -1);
    }

    @SuppressWarnings("unchecked")
    private Set<Object> asSetMut(String what, Object obj) {
        if (obj instanceof Set<?> set) return (Set<Object>) set;
        throw err(what + " target is not set: " + typeName(obj), -1);
    }

    @SuppressWarnings("unchecked")
    private Map<Object, Object> asMapMut(String what, Object obj) {
        if (obj instanceof Map<?, ?> map) return (Map<Object, Object>) map;
        throw err(what + " target is not dict: " + typeName(obj), -1);
    }

    private List<Object> asArgs(Object argsObj, int op) {
        if (argsObj instanceof Tuple t) return t.values();
        if (argsObj instanceof List<?> l) {
            @SuppressWarnings("unchecked")
            var v = (List<Object>) l;
            return v;
        }
        throw err("expected args tuple, got " + typeName(argsObj), op);
    }

    private String asString(Object o, int op) {
        if (o instanceof String s) return s;
        throw err("expected str, got " + typeName(o), op);
    }

    // ── 字节读取 ──────────────────────────────────────────────────────

    private void ensure(int n) {
        if (n < 0 || pos + n > data.length) {
            throw err("truncated pickle stream (need " + n + " bytes)", -1);
        }
    }

    private int readU8() {
        ensure(1);
        return data[pos++] & 0xFF;
    }

    private int readInt32LE() {
        ensure(4);
        int v = (data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8)
                | ((data[pos + 2] & 0xFF) << 16) | (data[pos + 3] << 24);
        pos += 4;
        return v;
    }

    private long readUInt32LE() {
        return readInt32LE() & 0xFFFFFFFFL;
    }

    private long readUInt64LE() {
        ensure(8);
        long v = 0;
        for (int i = 0; i < 8; i++) v |= (data[pos + i] & 0xFFL) << (8 * i);
        pos += 8;
        return v;
    }

    private String readLine() {
        int start = pos;
        while (pos < data.length && data[pos] != '\n') pos++;
        if (pos >= data.length) throw err("unterminated line", -1);
        String s = new String(data, start, pos - start, StandardCharsets.ISO_8859_1);
        pos++; // skip '\n'
        return s;
    }

    private int checkedLen(long len, int op) {
        if (len < 0 || len > Integer.MAX_VALUE - 8 || len > data.length - pos) {
            throw err("invalid length " + len, op);
        }
        return (int) len;
    }

    private int checkedMemoIndex(long idx, int op) {
        if (idx < 0 || idx > 100_000_000L) throw err("invalid memo index " + idx, op);
        return (int) idx;
    }

    private String readPy2String(int len, int op) {
        int l = checkedLen(len, op);
        String s = decodeBytes(data, pos, l);
        pos += l;
        return s;
    }

    private String readUtf8(int len, int op) {
        int l = checkedLen(len, op);
        String s = new String(data, pos, l, StandardCharsets.UTF_8);
        pos += l;
        return s;
    }

    private byte[] readBytes(int len, int op) {
        int l = checkedLen(len, op);
        byte[] b = Arrays.copyOfRange(data, pos, pos + l);
        pos += l;
        return b;
    }

    /** Python 2 str（字节串）：UTF-8 严格解码成功则用之，否则按 latin1 保真。 */
    static String decodeBytes(byte[] data, int off, int len) {
        boolean ascii = true;
        for (int i = off, end = off + len; i < end; i++) {
            if (data[i] < 0) {
                ascii = false;
                break;
            }
        }
        if (ascii) return new String(data, off, len, StandardCharsets.ISO_8859_1);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data, off, len)).toString();
        } catch (CharacterCodingException e) {
            return new String(data, off, len, StandardCharsets.ISO_8859_1);
        }
    }

    /** STRING 字面量（proto 0 的 repr）：单/双引号包裹 + 反斜杠转义。 */
    private String readQuotedString(int op) {
        ensure(1);
        int quote = data[pos++] & 0xFF;
        var out = new java.io.ByteArrayOutputStream(32);
        while (pos < data.length) {
            int b = data[pos++] & 0xFF;
            if (b == quote) {
                if (pos < data.length && data[pos] == '\n') pos++;
                byte[] bytes = out.toByteArray();
                return decodeBytes(bytes, 0, bytes.length);
            }
            if (b != '\\') {
                out.write(b);
                continue;
            }
            if (pos >= data.length) break;
            int e = data[pos++] & 0xFF;
            switch (e) {
                case 'n' -> out.write('\n');
                case 'r' -> out.write('\r');
                case 't' -> out.write('\t');
                case 'a' -> out.write(7);
                case 'b' -> out.write(8);
                case 'f' -> out.write(12);
                case 'v' -> out.write(11);
                case '\\' -> out.write('\\');
                case '\'' -> out.write('\'');
                case '"' -> out.write('"');
                case 'x' -> {
                    if (pos + 2 > data.length) throw err("truncated \\x escape", op);
                    out.write((hexVal(data[pos]) << 4) | hexVal(data[pos + 1]));
                    pos += 2;
                }
                default -> {
                    if (e >= '0' && e <= '7') {
                        int v = e - '0';
                        for (int k = 0; k < 2 && pos < data.length
                                && data[pos] >= '0' && data[pos] <= '7'; k++) {
                            v = v * 8 + (data[pos++] - '0');
                        }
                        out.write(v & 0xFF);
                    } else {
                        out.write(e);
                    }
                }
            }
        }
        throw err("unterminated STRING literal", op);
    }

    private static int hexVal(byte b) {
        if (b >= '0' && b <= '9') return b - '0';
        if (b >= 'a' && b <= 'f') return b - 'a' + 10;
        if (b >= 'A' && b <= 'F') return b - 'A' + 10;
        return 0;
    }

    /** UNICODE（proto 0 的 raw-unicode-escape）。 */
    private static String decodeRawUnicodeEscape(String s) {
        int n = s.length();
        var sb = new StringBuilder(n);
        for (int i = 0; i < n; ) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < n) {
                char next = s.charAt(i + 1);
                if (next == 'u' && i + 6 <= n) {
                    sb.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16));
                    i += 6;
                    continue;
                }
                if (next == 'U' && i + 10 <= n) {
                    sb.appendCodePoint(Integer.parseInt(s.substring(i + 2, i + 10), 16));
                    i += 10;
                    continue;
                }
                if (next == '\\') {
                    sb.append('\\');
                    i += 2;
                    continue;
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    // ── 数值解析 ──────────────────────────────────────────────────────

    private Object parseLongLE(int len) {
        if (len < 0 || len > 1_000_000) throw err("invalid LONG length " + len, -1);
        ensure(len);
        if (len == 0) return 0L;
        byte[] be = new byte[len];
        for (int i = 0; i < len; i++) be[i] = data[pos + len - 1 - i];
        pos += len;
        return normalizeLong(new BigInteger(be));
    }

    private static Object normalizeLong(BigInteger bi) {
        if (bi.bitLength() < 64) return bi.longValue();
        return bi;
    }

    private static Object parseLongText(String s) {
        String t = s.trim();
        if (!t.isEmpty() && (t.endsWith("L") || t.endsWith("l"))) t = t.substring(0, t.length() - 1);
        return normalizeLong(new BigInteger(t));
    }

    private int parseIntText(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            throw err("invalid int: " + s, -1);
        }
    }

    private static Double parseFloatText(String s) {
        String t = s.trim();
        return switch (t) {
            case "inf", "Infinity" -> Double.POSITIVE_INFINITY;
            case "-inf", "-Infinity" -> Double.NEGATIVE_INFINITY;
            case "nan", "NaN" -> Double.NaN;
            default -> Double.parseDouble(t);
        };
    }

    // ── memo ─────────────────────────────────────────────────────────

    private Object memoGet(int idx, int op) {
        if (idx < 0 || idx >= memo.size()) throw err("memo index out of range: " + idx, op);
        return memo.get(idx);
    }

    private void memoSet(int idx, Object value, int op) {
        if (idx < 0 || idx > 100_000_000) throw err("invalid memo index: " + idx, op);
        if (idx >= memo.size()) {
            memo.ensureCapacity(idx + 1);
            while (memo.size() <= idx) memo.add(null);
        }
        memo.set(idx, value);
        if (idx > maxMemoIndex) maxMemoIndex = idx;
    }

    // ── 审计 ──────────────────────────────────────────────────────────

    private Map<String, Integer> counts() {
        var result = new LinkedHashMap<String, Integer>();
        for (int op = 0; op < 256; op++) {
            if (counts[op] > 0) result.put(opcodeName(op), counts[op]);
        }
        return result;
    }

    static String opcodeName(int op) {
        return switch (op) {
            case 0x80 -> "PROTO";
            case 0x95 -> "FRAME";
            case '.' -> "STOP";
            case '(' -> "MARK";
            case '0' -> "POP";
            case '1' -> "POP_MARK";
            case '2' -> "DUP";
            case ')' -> "EMPTY_TUPLE";
            case ']' -> "EMPTY_LIST";
            case '}' -> "EMPTY_DICT";
            case 0x8f -> "EMPTY_SET";
            case 'l' -> "LIST";
            case 'd' -> "DICT";
            case 't' -> "TUPLE";
            case 0x85 -> "TUPLE1";
            case 0x86 -> "TUPLE2";
            case 0x87 -> "TUPLE3";
            case 'a' -> "APPEND";
            case 'e' -> "APPENDS";
            case 0x90 -> "ADDITEMS";
            case 's' -> "SETITEM";
            case 'u' -> "SETITEMS";
            case 'N' -> "NONE";
            case 0x88 -> "NEWTRUE";
            case 0x89 -> "NEWFALSE";
            case 'K' -> "BININT1";
            case 'M' -> "BININT2";
            case 'J' -> "BININT";
            case 'I' -> "INT";
            case 'L' -> "LONG";
            case 'G' -> "BINFLOAT";
            case 'F' -> "FLOAT";
            case 0x8a -> "LONG1";
            case 0x8b -> "LONG4";
            case 'T' -> "BINSTRING";
            case 'U' -> "SHORT_BINSTRING";
            case 'X' -> "BINUNICODE";
            case 'V' -> "UNICODE";
            case 'S' -> "STRING";
            case 'B' -> "BINBYTES";
            case 'C' -> "SHORT_BINBYTES";
            case 0x8c -> "SHORT_BINUNICODE";
            case 0x8d -> "BINUNICODE8";
            case 0x8e -> "BINBYTES8";
            case 0x96 -> "BYTEARRAY8";
            case 'h' -> "BINGET";
            case 'q' -> "BINPUT";
            case 'j' -> "LONG_BINGET";
            case 'r' -> "LONG_BINPUT";
            case 'g' -> "GET";
            case 'p' -> "PUT";
            case 0x94 -> "MEMOIZE";
            case 'c' -> "GLOBAL";
            case 0x93 -> "STACK_GLOBAL";
            case 'o' -> "OBJ";
            case 'i' -> "INST";
            case 0x81 -> "NEWOBJ";
            case 0x92 -> "NEWOBJ_EX";
            case 'R' -> "REDUCE";
            case 'b' -> "BUILD";
            default -> String.format("0x%02x", op);
        };
    }
}
