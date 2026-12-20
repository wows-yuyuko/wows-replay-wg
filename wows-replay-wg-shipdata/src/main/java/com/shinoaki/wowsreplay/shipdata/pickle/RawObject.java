package com.shinoaki.wowsreplay.shipdata.pickle;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * pickle 里的类实例（仅白名单类）：{@code className} + 状态字段（{@code NEWOBJ/OBJ} 的 args 与 {@code BUILD} 的 state 合并）。
 *
 * <p>GameParams 里只有 {@code GPData} 与 {@code TypeInfo}。</p>
 */
public final class RawObject {

    private final String className;
    private final Map<String, Object> fields = new LinkedHashMap<>();

    public RawObject(String className) {
        this.className = className;
    }

    public String className() {
        return className;
    }

    public Map<String, Object> fields() {
        return fields;
    }

    public Object get(String key) {
        return fields.get(key);
    }

    @Override
    public String toString() {
        return "<" + className + " " + fields.size() + " fields>";
    }
}
