package com.shinoaki.wowsreplay.shipdata.gameparams;

import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.Param;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 原始 GPData 字段 → {@link Param}：取 id/index/name/typeinfo、剔噪声字段。 */
public final class RawParamMapper {

    private RawParamMapper() {
    }

    /** 剔除的噪声字段（体积大且与卡面无关；沿用旧生成脚本口径）。 */
    public static final Set<String> NOISE_FIELDS = Set.of(
            "Cameras", "DockCamera", "UnderwaterCamera", "damageDistribution", "salvoParams");

    public static Param toParam(String entityKey, Object raw, Fields fields) throws GameParamsFormatException {
        Map<String, Object> m = Fields.asMap(raw);
        if (m == null) {
            throw new GameParamsFormatException("实体不是 dict: " + entityKey);
        }
        long id = fields.l64(m, "id", 0L);
        String index = fields.str(m, "index", entityKey);
        String name = fields.str(m, "name", entityKey);

        Map<String, Object> typeinfo = fields.map(m, "typeinfo");
        String typeStr = typeinfo == null ? null : fields.str(typeinfo, "type");
        String species = typeinfo == null ? null : fields.str(typeinfo, "species");
        String nation = typeinfo == null ? null : fields.str(typeinfo, "nation");

        var filtered = new LinkedHashMap<String, Object>(m.size() + 8);
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (NOISE_FIELDS.contains(e.getKey())) continue;
            filtered.put(e.getKey(), e.getValue());
        }
        return new Param(id, index, name, ParamType.fromTypeInfo(typeStr), species, nation, filtered);
    }

    /** 实体的 typeinfo.type 原文字符串（审计用；不做告警）。 */
    public static String rawTypeName(Object raw) {
        Map<String, Object> m = Fields.asMap(raw);
        if (m == null) return null;
        Map<String, Object> ti = Fields.asMap(m.get("typeinfo"));
        if (ti == null) return null;
        Object t = ti.get("type");
        return t instanceof String s ? s : null;
    }
}
