package com.shinoaki.wowsreplay.shipdata.model;

import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;

import java.util.Map;

/**
 * 统一实体外壳（02 文档 §1）：每个 GameParams 实体归一成同一个 record，再按 {@code type} 分派。
 *
 * @param id      GameParams 的 id（Ship 如 3540956368）
 * @param index   如 PZSC719
 * @param name    GameParams 内部名（与实体键一致，如 PZSC719_Tianjin）
 * @param type    归类后的类型
 * @param species typeinfo.species（如 Cruiser；可空）
 * @param nation  typeinfo.nation（如 Pan_Asia；可空）
 * @param fields  原始字段（已剔噪声字段；值可能是 Map/List/Tuple/RawObject/标量）
 */
public record Param(long id, String index, String name, ParamType type, String species, String nation,
                    Map<String, Object> fields) {
}
