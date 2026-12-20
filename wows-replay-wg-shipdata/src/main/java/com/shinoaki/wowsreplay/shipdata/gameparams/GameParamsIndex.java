package com.shinoaki.wowsreplay.shipdata.gameparams;

import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Param;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 实体索引：byId / byIndex / byName 三张表 + 类型审计计数。 */
public final class GameParamsIndex {

    private final Map<Long, Param> byId;
    private final Map<String, Param> byIndex;
    private final Map<String, Param> byName;
    private final Map<String, Integer> typeCounts;
    private final Map<String, Integer> unmappedTypeCounts;

    private GameParamsIndex(Map<Long, Param> byId, Map<String, Param> byIndex, Map<String, Param> byName,
                            Map<String, Integer> typeCounts, Map<String, Integer> unmappedTypeCounts) {
        this.byId = byId;
        this.byIndex = byIndex;
        this.byName = byName;
        this.typeCounts = typeCounts;
        this.unmappedTypeCounts = unmappedTypeCounts;
    }

    public static GameParamsIndex build(Map<String, Object> baseDict, List<String> warnings)
            throws GameParamsFormatException {
        var fields = new Fields(warnings);
        final int n = baseDict.size();
        var byId = new LinkedHashMap<Long, Param>(n * 2);
        var byIndex = new LinkedHashMap<String, Param>(n * 2);
        var byName = new LinkedHashMap<String, Param>(n * 2);
        var typeCounts = new TreeMap<String, Integer>();
        var unmappedTypeCounts = new TreeMap<String, Integer>();

        for (Map.Entry<String, Object> e : baseDict.entrySet()) {
            String entityKey = e.getKey();
            Param param = RawParamMapper.toParam(entityKey, e.getValue(), fields);
            String rawType = RawParamMapper.rawTypeName(e.getValue());
            String bucket = rawType == null ? "(none)" : rawType;
            typeCounts.merge(bucket, 1, Integer::sum);
            if (param.type() == ParamType.OTHER) {
                unmappedTypeCounts.merge(bucket, 1, Integer::sum);
            }
            byId.put(param.id(), param);
            byIndex.put(param.index(), param);
            byName.put(entityKey, param);
            if (!entityKey.equals(param.name())) {
                byName.putIfAbsent(param.name(), param);
            }
        }
        return new GameParamsIndex(byId, byIndex, byName, typeCounts, unmappedTypeCounts);
    }

    public int size() {
        return byName.size();
    }

    public Collection<Param> all() {
        return byName.values();
    }

    public Param byId(long id) {
        return byId.get(id);
    }

    public Param byIndex(String index) {
        return byIndex.get(index);
    }

    public Param byName(String name) {
        return byName.get(name);
    }

    /** typeinfo.type 原文 → 实体数（升序，确定性）。 */
    public Map<String, Integer> typeCounts() {
        return typeCounts;
    }

    /** 未归类（ParamType.OTHER）的 typeinfo.type 原文 → 实体数。 */
    public Map<String, Integer> unmappedTypeCounts() {
        return unmappedTypeCounts;
    }
}
