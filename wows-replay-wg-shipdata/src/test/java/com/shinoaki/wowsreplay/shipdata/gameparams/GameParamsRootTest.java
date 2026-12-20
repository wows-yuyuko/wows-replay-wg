package com.shinoaki.wowsreplay.shipdata.gameparams;

import com.shinoaki.wowsreplay.shipdata.pickle.Tuple;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** GameParamsRoot 顶层形态：{"":{...}} / 扁平 dict / list 首元素 / tuple 首元素 / 非法。 */
class GameParamsRootTest {

    @Test
    void acceptsWrappedFlatListAndTupleShapes() throws Exception {
        var nested = Map.<String, Object>of("", Map.of("A", 1));
        assertEquals(Map.of("A", 1), GameParamsRoot.baseDict(nested));

        assertEquals(Map.of("B", 2), GameParamsRoot.baseDict(Map.of("B", 2)));

        assertEquals(Map.of("C", 3), GameParamsRoot.baseDict(List.of(Map.of("C", 3))));
        assertEquals(Map.of("D", 4), GameParamsRoot.baseDict(new Tuple(List.of(Map.of("D", 4)))));

        var e1 = assertThrows(GameParamsFormatException.class, () -> GameParamsRoot.baseDict(null));
        assertEquals(true, e1.getMessage().contains("unsupported root"));
        assertThrows(GameParamsFormatException.class, () -> GameParamsRoot.baseDict("oops"));
        assertThrows(GameParamsFormatException.class, () -> GameParamsRoot.baseDict(Map.of("", "not dict")));
        assertThrows(GameParamsFormatException.class, () -> GameParamsRoot.baseDict(List.of()));
        assertThrows(GameParamsFormatException.class, () -> GameParamsRoot.baseDict(List.of(123)));
    }
}
