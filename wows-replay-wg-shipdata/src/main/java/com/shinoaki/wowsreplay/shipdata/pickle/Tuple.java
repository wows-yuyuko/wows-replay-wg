package com.shinoaki.wowsreplay.shipdata.pickle;

import java.util.List;

/** pickle 的 tuple（与 list 区分，不可变视图）。 */
public record Tuple(List<Object> values) {

    public int size() {
        return values.size();
    }

    public Object get(int i) {
        return values.get(i);
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    @Override
    public String toString() {
        return values.toString();
    }
}
