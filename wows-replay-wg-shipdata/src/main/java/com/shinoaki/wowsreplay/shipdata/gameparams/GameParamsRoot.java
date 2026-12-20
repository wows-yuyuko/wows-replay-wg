package com.shinoaki.wowsreplay.shipdata.gameparams;

import com.shinoaki.wowsreplay.shipdata.pickle.RawObject;
import com.shinoaki.wowsreplay.shipdata.pickle.Tuple;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 取 GameParams 顶层基础字典（对齐 wowsunpack {@code base_params_dict}）。
 *
 * <p>现代 WG：{@code {"": {...}}}；旧 WG（或 Lesta）：扁平 dict、或 list/tuple 首元素是 dict。</p>
 */
public final class GameParamsRoot {

    private GameParamsRoot() {
    }

    public static Map<String, Object> baseDict(Object root) throws GameParamsFormatException {
        Map<?, ?> dict;
        if (root instanceof Map<?, ?> rootMap) {
            if (rootMap.containsKey("")) {
                Object nested = rootMap.get("");
                dict = asDict(nested);
                if (dict == null) {
                    throw new GameParamsFormatException("基础字典（键 ''）不是 dict: " + typeOf(nested));
                }
            } else {
                dict = rootMap;
            }
        } else if (root instanceof List<?> list && !list.isEmpty()) {
            dict = asDict(list.getFirst());
            if (dict == null) throw new GameParamsFormatException("根 list 首元素不是 dict: " + typeOf(list.getFirst()));
        } else if (root instanceof Tuple tuple && !tuple.isEmpty()) {
            dict = asDict(tuple.get(0));
            if (dict == null) throw new GameParamsFormatException("根 tuple 首元素不是 dict: " + typeOf(tuple.get(0)));
        } else {
            throw new GameParamsFormatException("unsupported root: " + typeOf(root));
        }

        var result = new LinkedHashMap<String, Object>(dict.size() * 2);
        for (Map.Entry<?, ?> e : dict.entrySet()) {
            if (!(e.getKey() instanceof String key)) {
                throw new GameParamsFormatException("实体键不是 str: " + e.getKey());
            }
            result.put(key, e.getValue());
        }
        return result;
    }

    private static Map<?, ?> asDict(Object v) {
        if (v instanceof Map<?, ?> m) return m;
        if (v instanceof RawObject ro) return ro.fields();
        return null;
    }

    private static String typeOf(Object v) {
        if (v == null) return "None";
        if (v instanceof Map<?, ?>) return "dict";
        if (v instanceof List<?>) return "list";
        if (v instanceof Tuple) return "tuple";
        if (v instanceof RawObject ro) return "<" + ro.className() + ">";
        return v.getClass().getSimpleName();
    }
}
