package com.shinoaki.wowsreplay.shipdata.model;

import com.shinoaki.wowsreplay.shipdata.pickle.RawObject;
import com.shinoaki.wowsreplay.shipdata.pickle.Tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 字段取值工具（02 文档 §1）：类型不符记告警、返回 null/默认值，绝不抛异常中断整船。
 *
 * <p>{@code RawObject}（内嵌 GPData/TypeInfo）与 {@code Map} 统一按 dict 看待；{@code Tuple} 与 list 同理。</p>
 */
public final class Fields {

    private final List<String> warnings;

    public Fields() {
        this(null);
    }

    public Fields(List<String> warnings) {
        this.warnings = warnings;
    }

    /** Map 或 RawObject 的字段表；否则 null。 */
    public static Map<String, Object> asMap(Object v) {
        if (v instanceof RawObject ro) return ro.fields();
        if (v instanceof Map<?, ?> m) {
            @SuppressWarnings("unchecked")
            var cast = (Map<String, Object>) m;
            return cast;
        }
        return null;
    }

    /** List 或 Tuple 的元素表；否则 null。 */
    public static List<Object> asList(Object v) {
        if (v instanceof Tuple t) return t.values();
        if (v instanceof List<?> l) {
            @SuppressWarnings("unchecked")
            var cast = (List<Object>) l;
            return cast;
        }
        return null;
    }

    private static String typeName(Object v) {
        if (v == null) return "None";
        if (v instanceof Map<?, ?>) return "dict";
        if (v instanceof List<?>) return "list";
        if (v instanceof Tuple) return "tuple";
        if (v instanceof RawObject ro) return "<" + ro.className() + ">";
        return v.getClass().getSimpleName();
    }

    private void warn(String key, Object value, String expected) {
        if (warnings != null) {
            warnings.add("字段 '" + key + "' 类型不符：期望 " + expected + "，实际 " + typeName(value));
        }
    }

    /** 直接追加一条告警（缺组件、stockFallback 等非字段类型问题）。 */
    public void warn(String message) {
        if (warnings != null) {
            warnings.add(message);
        }
    }

    /** 已收集告警条数。 */
    public int warningsCount() {
        return warnings == null ? 0 : warnings.size();
    }

    /** 前 n 条告警（诊断输出）。 */
    public List<String> firstWarnings(int n) {
        if (warnings == null) return List.of();
        return List.copyOf(warnings.subList(0, Math.min(n, warnings.size())));
    }

    public Map<String, Object> map(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        Map<String, Object> r = asMap(v);
        if (r == null) warn(key, v, "dict");
        return r;
    }

    public List<Object> list(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        List<Object> r = asList(v);
        if (r == null) warn(key, v, "list/tuple");
        return r;
    }

    /** list/tuple 里的字符串元素（非字符串元素跳过并告警一次）。 */
    public List<String> strList(Map<String, Object> m, String key) {
        List<Object> items = list(m, key);
        if (items == null) return List.of();
        var out = new ArrayList<String>(items.size());
        for (Object item : items) {
            if (item instanceof String s) {
                out.add(s);
            } else if (item != null) {
                warn(key + "[]", item, "str");
            }
        }
        return out;
    }

    public String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof String s) return s;
        warn(key, v, "str");
        return null;
    }

    public String str(Map<String, Object> m, String key, String def) {
        String s = str(m, key);
        return s == null ? def : s;
    }

    public Long l64(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        warn(key, v, "number");
        return null;
    }

    public long l64(Map<String, Object> m, String key, long def) {
        Long v = l64(m, key);
        return v == null ? def : v;
    }

    public Integer i32(Map<String, Object> m, String key) {
        Long v = l64(m, key);
        return v == null ? null : v.intValue();
    }

    public int i32(Map<String, Object> m, String key, int def) {
        Long v = l64(m, key);
        return v == null ? def : v.intValue();
    }

    public Double f64(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Number n) return n.doubleValue();
        warn(key, v, "number");
        return null;
    }

    public double f64(Map<String, Object> m, String key, double def) {
        Double v = f64(m, key);
        return v == null ? def : v;
    }

    public Boolean boolObj(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) return null;
        if (v instanceof Boolean b) return b;
        warn(key, v, "bool");
        return null;
    }

    public boolean bool(Map<String, Object> m, String key, boolean def) {
        Boolean v = boolObj(m, key);
        return v == null ? def : v;
    }
}
