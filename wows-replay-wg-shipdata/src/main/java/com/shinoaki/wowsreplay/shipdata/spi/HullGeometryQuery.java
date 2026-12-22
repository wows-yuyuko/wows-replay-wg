package com.shinoaki.wowsreplay.shipdata.spi;

/**
 * 一次船体几何（hardpoint 朝向）查询。
 *
 * @param shipId      Ship 实体 id
 * @param shipIndex   GameParams index（如 {@code PJSB018}）
 * @param shipName    Ship param 名（如 {@code PJSB018_Yamato_1944}）
 * @param hullUpgrade 选中的 hull 升级项名（如 {@code PJUH911_Yamato_1944}）
 */
public record HullGeometryQuery(long shipId, String shipIndex, String shipName, String hullUpgrade) {
}
