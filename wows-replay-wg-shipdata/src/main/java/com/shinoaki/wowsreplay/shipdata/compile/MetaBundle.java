package com.shinoaki.wowsreplay.shipdata.compile;

import com.shinoaki.wowsreplay.shipdata.emit.CommandersTable;
import com.shinoaki.wowsreplay.shipdata.emit.EquipmentTable;
import com.shinoaki.wowsreplay.shipdata.emit.ModifierMetaTable;
import com.shinoaki.wowsreplay.shipdata.emit.SignalsTable;
import com.shinoaki.wowsreplay.shipdata.emit.SkillGridTable;
import com.shinoaki.wowsreplay.shipdata.emit.TalentsTable;
import com.shinoaki.wowsreplay.shipdata.emit.TechTreeTable;

import java.util.List;

/** P3 的 7 张内存表 + 全量 unknownModifiers（P4 写出用）。 */
public record MetaBundle(EquipmentTable equipment, SignalsTable signals, TalentsTable talents,
                         CommandersTable commanders, SkillGridTable skillGrid,
                         ModifierMetaTable modifierMeta, TechTreeTable techTree,
                         List<String> unknownModifiers) {
}
