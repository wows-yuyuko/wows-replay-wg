# 05 · 产物契约（`out/`）

> 归属：`wows-replay-wg-shipdata` 的 `emit/`（契约 record / 枚举）与 `view/`（`ViewFormat`；`ViewBuilder` 属 P4）。
> 消费方：`wows-replays-web` 的 `src/services/shipdata/types.ts`（类型声明见本目录 [shipdata-contract.d.ts](./shipdata-contract.d.ts)）。
> 契约源：**本文件 + Java record + TS interface 三处同步**。字段名、枚举值、JSON 形状按 P0 冻结；改字段要三处一起改并递增 `schema`。
> 状态：**P0–P5 ✅**（P0 契约类型冻结 · P2 卡面类型 · P3 modifier 数据源 · P4 `view` / `manifest` / `meta` / 契约自检 · P5 消耗品 / AA + prioritySector / 51 derived / aircraft / specialAbilities / 全量 golden 对拍）。收尾 145 单测 / 24 类（09 §11）。版本政策见 §9：**只向前兼容，不考虑向后兼容**。

---

## 1. 输出布局、通用约定与实现状态

### 1.1 目录布局

```text
out/
├─ manifest.json                 # 提交标记：Manifest（§2）
├─ ships/
│  └─ <shipId>.json              # 单船 VO：ShipVo（§3）；文件名 = 十进制 shipId
└─ meta/
   ├─ ships-index.json           # ShipsIndex       §5.1
   ├─ equipment.json             # EquipmentTable   §5.2
   ├─ signals.json               # SignalsTable     §5.3
   ├─ talents.json               # TalentsTable     §5.3
   ├─ commanders.json            # CommandersTable  §5.3
   ├─ skill-grid.json            # SkillGridTable   §5.4
   ├─ modifier-meta.json         # ModifierMetaTable §5.5
   └─ tech-tree.json             # TechTreeTable    §5.6
```

- `out/` 里只放契约规定的产物（`manifest.json` / `ships/` / `meta/`）；staging、备份与临时文件是编译期内部状态，不属契约（见 [06-library-api-and-io.md](./06-library-api-and-io.md)）。
- 8 张 meta 表的相对路径由 `manifest.meta` 给出；未产出的表对应字段为 null → 省略（前端按缺省不请求）。
- `meta` 只放从 `GameParams.data` 编得出的全局表。**部位装甲**（旧 `armor-summary.json`）由其它项目提供、不在本管线（D10）；旧 `consumables.json` 被单船 `blueprint.consumables[]`（P5）吸收，不再单独出表。
- 船序：`ships/` 的写文件顺序、`manifest` 与 `ships-index` 中的船 = `shipId` 升序。
- `CompileOptions.only` 的局部调试产物走单独的 `<out>/.partial-<selector>/`（06 §3.3），不是正式 `out/` 的契约内容；正式产物目录里不应出现它。

### 1.2 通用 JSON 约定

- **UTF-8、无 BOM；字段名 camelCase**（= Java record 组件名）。record 组件声明顺序就是 JSON key 顺序（Jackson 按 record 组件序列化），同一输入的 key 顺序稳定。
- **顶层对象都带 `schema: 1`**（`ShipVo.SCHEMA` / `Manifest.SCHEMA` / 各 Table 的 `SCHEMA` 常量）；嵌套 record 不带。
- **`@JsonInclude(NON_NULL)` 写在每个契约 record 上：null 值省略。** 「没有 / 不可算」用缺字段表达，不写 `null` 占位、不造 0/NaN 默认值。数组字段「缺失」与 `[]` 前端都按空处理（`ShipStats` 的 compact constructor 会把内部 null list 归一成 `List.of()`，`toBlueprint()` 因此可能输出 `[]`）。
- **数字**：`id` / `shipId` / `tier` 等用整型；测量值用小数；`Number value` 允许整数或浮点——`DerivedUnit.Count` 用 long（`Math.round`），其余用 double。**不输出 `NaN` / `Infinity`**（公式结果非有限时该行不产出、计入报告）。
- **顺序确定**：`stats.stock.rows` 按 `TtxStat` 声明顺序、`stats.stock.derived` 按 `DerivedStat` 声明顺序；同 stat 的多行（不同 `qualifier`）按公式内确定顺序。meta 数组按主键（`id` / `key`）稳定排序。同一输入文件 + version + 代码 → 除 `manifest.compiledAt` 外**字节级一致**。
- **文本**：所有游戏内文案字段一律为**原始 IDS key**（`IDS_...`，不带 `@`；§4）；内部名（Projectile 的 `name`、`key`、枚举字符串、`icon`）同样不带 `@`。
- `isPaperShip` / `isDamageIncreasing` 用 `@JsonProperty` 固定键名（不按 `isX` getter 规则变成 `paperShip` / `damageIncreasing`）。
- `manifest.compiledAt` 用带时区的 ISO-8601（建议 UTC `Z`）；其余字段不受时钟影响。

### 1.3 实现状态（当前）

**图例**：✅ 已实现并有测试锚点 · ⬜ 仅设计/类型，未实现。

| 契约面 | 已有类型 | 状态 |
|---|---|---|
| `emit/*` record、枚举、`ViewFormat`、TS 草案 | `emit/`、`derived/DerivedStat` + `derived/DerivedUnit`、`ttx/TtxStat`、`view/ViewFormat`、`shipdata-contract.d.ts` | ✅ **P0 冻结**；`ContractSerializationTest` 4 个单测锚定：`isPaperShip` 键名、null 省略、modifier-meta 形状、枚举 81/51 |
| `blueprint`（9 个数值分区） | `ttx.ShipStats.toBlueprint()` → `ShipVo.Blueprint` | ✅ durability / mobility / underwaterMobility / armor / battery / artillery / secondaries / torpedoes / visibility / consumables；8 船金样本逐字段 1e-4 相对通过。`fireControl` 恒 null（不输出） |
| `stats.stock.derived`（51 项） | `derived.Derived.core(...)` → `DerivedRow.toShipVo()` | ✅ **51 项全实现**（含 by-bearing 10 项，SPI facings 默认 null → 默认 41/51）；全量 golden 40650 行 |
| `stats.stock.rows` | `TtxStat`(81) 已定义；`ShipStats` 展平 | ✅ `ShipStats.rows()` 已实现（81 项 TtxStat 展平） |
| `view` | `emit.View`、`view.ViewFormat`(17) | ✅ `ViewBuilder` 已实现：view.sections 51 项（含 10 个分组） |
| `manifest.json` | `emit.Manifest` | ✅ 已组装 / 写出（含 counts / meta / warnings / report） |
| 单船顶层字段、`cost`、`nextShips`、`modules`、`extras` | P1 数据（`Ship` / `ShipUpgradeInfo`）+ 契约 record | ✅ `ShipVoAssembler` 已实现（含 `extras.hull`） |
| 8 张 `meta/*.json` | `emit/*Table` record | ✅ 8 张已写出（equipment / signals / talents / commanders / skill-grid / tech-tree / modifier-meta / ships-index） |
| 文本规则（原始 IDS key） | §4；`model.IdsKeys`（P1） | `IdsKeys` 规则代码 ✅；P3 选项表文本已拼装 ✅；ShipVo 文本 / 契约自检属 P4 ✅ |
| `variants` / `ammo`（各型号数值、弹道参数） | `compile.VariantsBuilder`、`compile.AmmoTable` | ✅ §3.8；白板型号与 `blueprint` 逐船相等（`VariantsRealDataTest`） |
| 内部公式台账 | `ttx.FormulaId`（33）/ `FormulaLedger`（33 条） | ✅ **P2** 已补出处与覆盖测试（`AA_*` 2 条属 P5） |
| 契约自检 | `compile.ContractCheck` | ✅ 已实现（`ShipDataCompiler.compile` 结束时执行） |

> **当前产物**：`api.ShipDataCompiler.compile(CompileOptions)` 一次写出 `out/`（manifest.json + 1246 ships + 8 meta）；`out/` 已按 15.10 重编译。

---

## 2. `manifest.json` — `emit.Manifest`

```java
public record Manifest(int schema, String version, String compiledAt, Source source, Counts counts,
                       Meta meta, List<String> warnings, Report report,
                       Boolean partial, List<String> partialOnly) {
    public static final int SCHEMA = 1;
    public record Source(String fileName, long bytes, String sha256, String modifiedAt, int pickleProtocol) {}
    public record Counts(int entities, int ships, int shipFiles, int metaTables, int warnings) {}
    public record Meta(String shipsIndex, String equipment, String signals, String talents,
                       String commanders, String skillGrid, String modifierMeta, String techTree) {}
    public record Report(Map<String, Integer> unknownEntityTypes, List<String> unknownModifiers,
                         int stockFallbacks, int missingComponents) {}
}
```

```jsonc
{
  "schema": 1,
  "version": "15.10.0",                        // CompileOptions.version；缺省 "gp-<sha256 前 12 位>"
  "compiledAt": "2026-12-21T01:30:00Z",
  "source": {
    "fileName": "GameParams.data",
    "bytes": 17424739,                         // 15.10 live 实测（PT 文件是 17425143，属另一份输入）
    "sha256": "…64 位十六进制…",
    "modifiedAt": "2026-12-19T12:00:00Z",
    "pickleProtocol": 2
  },
  "counts": { "entities": 24496, "ships": 1246, "shipFiles": 1246, "metaTables": 8, "warnings": 0 },
  "meta": {
    "shipsIndex": "meta/ships-index.json",
    "equipment": "meta/equipment.json",
    "signals": "meta/signals.json",
    "talents": "meta/talents.json",
    "commanders": "meta/commanders.json",
    "skillGrid": "meta/skill-grid.json",
    "modifierMeta": "meta/modifier-meta.json",
    "techTree": "meta/tech-tree.json"
  },
  "warnings": [],
  "report": {
    "unknownEntityTypes": {},
    "unknownModifiers": [],
    "stockFallbacks": 0,
    "missingComponents": 0
  }
  // 仅局部产物： "partial": true, "partialOnly": ["PZSC719"]
}
```

| 字段 | 说明 |
|---|---|
| `schema` | 恒 1。 |
| `version` | 实际使用的版本标签：`CompileOptions.version`，null 时 `gp-<sha256 前 12 位>`。前端缓存命名空间 = `version` + `source.sha256` 前 12 位；能解析成 `x.y.z` 时也给技能键版本分支用（P3）。 |
| `compiledAt` | 编译完成时刻（带 offset 的 ISO-8601；建议 UTC `Z`）。**唯一随运行时间变化的字段**。 |
| `source.fileName` | 源文件名（不含目录；文件名不参与解码，看内容）。 |
| `source.bytes` | 源文件字节数（15.10 live = 17,424,739）。 |
| `source.sha256` | 源文件 sha256（64 位十六进制）；「同一输入」判定与缓存失效依据。 |
| `source.modifiedAt` | 源文件 mtime（ISO-8601，可省略）。 |
| `source.pickleProtocol` | 解码出的 pickle 协议号（15.10 = 2）。 |
| `counts.entities` | 基础字典实体数（15.10 = 24,496）。 |
| `counts.ships` | Ship 实体数（15.10 = 1,246）。 |
| `counts.shipFiles` | 实际写出的 `ships/*.json` 数：全量 = `ships`；局部产物 = 选中的船数。 |
| `counts.metaTables` | 本次写出的 meta 表数（最多 8）。 |
| `counts.warnings` | 告警总数（`warnings` 只是摘要时仍以它为准）。 |
| `meta.*` | 各 meta 表的相对路径；未产出 = null（省略）。 |
| `warnings` | 告警摘要（人读字符串），**最多 50 条**；完整列表在 `CompileReport.warnings`。无告警写 `[]`。 |
| `report` | 可选审计摘要：`unknownEntityTypes`（raw type → 数）、`unknownModifiers`、`stockFallbacks`、`missingComponents`。未产出的计数可省略。 |
| `partial` / `partialOnly` | `only` 非空时 `partial=true`、`partialOnly` = 调用方给的 selector 列表；完整产物两者省略。**partial 不能当完整产物发布**。 |

**为什么它是提交标记**：`manifest` 是最后写入 `out/` 的文件（06 §3.2）。读方只有看到新的 `manifest.json`，才应把整个 `out/` 当作新版本；`meta` 段裁剪（某张表未实现）也由读方按缺省处理（不请求）。`manifest` 同时是审计入口：来源字节 / sha / 协议、计数、告警与报告都在这一份里。

---

## 3. 单船 VO：`ships/<shipId>.json` — `emit.ShipVo`

### 3.1 `ShipVo` 顶层与 `blueprint`（`ttx.ShipStats` 的产物形态）

```java
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ShipVo(int schema, long id, String index, String name, int tier, String group,
                     String type, String species, String nation,
                     @JsonProperty("isPaperShip") Boolean isPaperShip,
                     Cost cost, List<NextShip> nextShips, Blueprint blueprint,
                     Modules modules, Stats stats, View view, Extras extras,
                     Aircraft aircraft, SpecialAbilities specialAbilities, PrioritySector prioritySector,
                     Variants variants, Map<String, Ammo> ammo) {
    public static final int SCHEMA = 1;
    public record NextShip(String name, String index, Cost requires) {}
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `schema` | int | 恒 1。 |
| `id` | long | shipId（15.10 Tianjin = 3540956368）；文件名 = `<id>.json`。 |
| `index` | string | 内部短索引（`PZSC719`）；`name` 的 IDS key 为 `IDS_<index>`。 |
| `name` | string | 原始 IDS key（`IDS_PZSC719`，不带 `@`）。 |
| `tier` | int | 等级（Tianjin = 9）。 |
| `group` | string? | 分支组：`special` / `research` / `premium` … |
| `type` / `species` | string? | 舰种（`Cruiser` / `Destroyer` …）。**同源**；`type` 只为旧逻辑过渡保留，**新代码以 `species` 为准**。 |
| `nation` | string? | 国家（`Pan_Asia` …）。 |
| `isPaperShip` | bool? | 图纸船；固定 JSON 键名 `isPaperShip`。 |
| `cost` | `Cost`? | `{xp?, gold?, cr?}`；`gold` 仅舰船造价有。`nextShips[].requires` / 模块选项只用 xp/cr（`gold` 省略）。 |
| `nextShips` | `NextShip[]`? | 后继船：`name`（`IDS_…`）、`index`、`requires`（`Cost`）。 |
| `blueprint` | `Blueprint`? | stock 选择下的卡面基值，**与 `ttx.ShipStats` 同构同单位**。 |
| `modules` | `Modules`? | 5 槽可选升级项（§3.2）。 |
| `stats` | `Stats`? | 机器可读的 stock 卡：`TtxStat` 行 + `Derived` 行（§3.3）。 |
| `view` | `View`? | stock 展示模板（§3.5）。 |
| `extras` | `Extras`? | GameParams 可得的旧旁路字段（§3.6）。 |
| `aircraft` | `Aircraft`? | 机组 / 空袭 / 深弹明细（§3.7；三者都无 → 省略）。 |
| `specialAbilities` | `SpecialAbilities`? | 战斗指令 / 备选射击模式（§3.7；都无 → 省略）。 |
| `prioritySector` | `PrioritySector`? | 防空优先扇区（§3.7；无 phases / 无 AA aura → 省略，1131/1246 船有值）。 |
| `variants` | `Variants`? | 每个船体 / 主炮 / 鱼雷型号各自的数值（§3.8）。 |
| `ammo` | `Map<内部名, Ammo>`? | 本船用到的全部弹药的原始参数（§3.8）。 |

`Cost` 的三个组件都是 `Long` 可空 → 只出现有值的键（如 `{"xp":0,"cr":0}`）。

示例（15.10 · `PZSC719_Tianjin`；数值取金样本并四舍五入；`nextShips` / `modules` 仅示形）：

```jsonc
{
  "schema": 1,
  "id": 3540956368,
  "index": "PZSC719",
  "name": "IDS_PZSC719",
  "tier": 9,
  "group": "special",
  "type": "Cruiser",
  "species": "Cruiser",
  "nation": "Pan_Asia",
  "isPaperShip": true,
  "cost": { "xp": 0, "gold": 18000, "cr": 0 },
  "nextShips": [],
  "blueprint": { /* 见下 */ },
  "modules": { "slots": [
    { "slot": "hull", "baseline": "PZUH819_HULL_TIANJIN", "options": [
      { "key": "PZUH819_HULL_TIANJIN", "name": "IDS_PZUH819_HULL_TIANJIN", "cost": { "xp": 0, "cr": 0 } }
    ] }
  ] },
"stats": { "stock": { "rows": [/* 81 TtxStat 展平 */], "derived": [/* 见 §3.3 */] } },
  "view": { "sections": [/* 见 §3.5，P4 */] },
  "extras": { /* 见 §3.6，P4 */ }
}
```

> 注：`stats.stock.rows`、`view`、`extras` 在 P4/P5 前不会出现在真实产物中；`isPaperShip` 的 15.10 Tianjin 实测是 `true`。

#### `blueprint` — `ttx.ShipStats.toBlueprint()`

`Blueprint` 是 `ttx.ShipStats` 的逐字段拷贝：同名字段、同单位，**无单位换算、不补默认值**；`null` = 该分区/字段不可算 → 序列化省略。**它是 stock 卡的数值形状**，也是 8 船金样本对拍的对象。

```java
public record Blueprint(Durability durability, Mobility mobility, UnderwaterMobility underwaterMobility,
                        Armor armor, Battery battery, Artillery artillery, Secondaries secondaries,
                        Torpedoes torpedoes, FireControl fireControl, Visibility visibility,
                        List<Consumable> consumables) {}
```

| 分区 record | 字段（单位） |
|---|---|
| `Durability` | `health`（hp）；`torpedoProtection`（%，0–100） |
| `Mobility` | `speed`（kn）；`turningRadius`（m）；`rudderTime`（s） |
| `UnderwaterMobility` | `periscopeSpeed`（kn）；`speed`（kn）；`rudderTime`（s）；`buoyancySpeed`（m/s） |
| `Armor` | `min`、`max`（mm；只含卡面极值，部位装甲属 D10 边界外） |
| `Battery` | `capacity`（s）；`regeneration`（潜航秒/秒） |
| `Artillery` | `reloadTime`（s）；`range`（km）；`dispersion`、`dispersionVertical`（m）；`ammoSwitchTime`（s）；`gun`；`shells[]`；`sigma`（已乘射控系数）；`dispersionCurve`（§3.8）；`mounts[]`（按参数分组的炮座，混装炮塔会有多组；`gun` 只描述第一座） |
| `MainGun` | `caliber`（mm）；`numBarrels`；`numGuns`；`rotationSpeed`（deg/s）；`rotationTime`（s） |
| `Shell` | `name`（Projectile 内部名）；`ammo`（HE/AP/CS，可空）；`damage`；`caliber`；`speed`；`penetration`；`burnChance`；`floodChance`；`maxAmmo`（**-1 = 无限**）；`disabledUnderwater`（P2 恒 null） |
| `Secondaries` | `range`（km）；`mounts[]`；`sigma` |
| `SecondaryMount` | `caliber`；`label`（**合成口径标签**如 `130 mm` / `130 mm (2)`，非游戏文本、不带 `@`）；`reloadTime`；`rotationSpeed`；`rotationTime`；`numBarrels`；`numMounts`；`dispersion`；`dispersionVertical`；`shell`；`hardpoints[]`（HP_* 名）；`dispersionCurve` |
| `Torpedoes` | `reloadTime`（s）；`launchers[]`；`torpedoes[]` |
| `Launcher` | `rotationSpeed`；`rotationTime`；`numBarrels`；`reloadTime`；`ammo[]`（能装的鱼雷内部名）。一座一条，不合并 |
| `Torpedo` | `name`（内部名）；`damage`；`speed`；`range`；`visibility`；`distanceOfMaxDamage`；`isDamageIncreasing`（固定 JSON 键名）；`disabledUnderwater` |
| `FireControl` | `maxDist`；**字段在契约里，但当前 `Orchestrator.shipStats` 恒返回 null**（火控系数折进 `artillery.range`，没有独立卡面）→ 产物中省略 |
| `Visibility` | 8 个 km 值：`seaDetection`、`seaDetectionOnFire`、`airDetection`、`airDetectionOnFire`、`detectionInSmoke`、`mainGunRangeDetection`、`secondaryRangeDetection`、`periscopeDepthDetection`（不可算则省略） |
| `consumables[]` | `Consumable`（§3.2） |

`blueprint` 节选（Tianjin，真实数值）：

```jsonc
"blueprint": {
  "durability": { "health": 50500, "torpedoProtection": 18.9189 },
  "mobility": { "speed": 33.5, "turningRadius": 920, "rudderTime": 13.41 },
  "armor": { "min": 16, "max": 260 },
  "artillery": {
    "reloadTime": 15, "range": 19.283, "dispersion": 166.05, "dispersionVertical": 99.63, "ammoSwitchTime": 15,
    "gun": { "caliber": 220, "numBarrels": 3, "numGuns": 3, "rotationSpeed": 6.5, "rotationTime": 27.69 },
    "shells": [
      { "name": "PZPA071_220MM_HE_B43_TIANJIN", "ammo": "HE", "damage": 3050, "caliber": 220, "speed": 995,
        "penetration": 37, "burnChance": 14, "floodChance": 0, "maxAmmo": -1 },
      { "name": "PZPA070_220MM_AP_B43_TIANJIN", "ammo": "AP", "damage": 6050, "caliber": 220, "speed": 995,
        "maxAmmo": -1 }
    ]
  },
  "secondaries": {
    "range": 6.95,
    "mounts": [ { "caliber": 130, "label": "130 mm", "reloadTime": 5, "rotationSpeed": 60, "rotationTime": 3,
                  "numBarrels": 2, "numMounts": 6, "dispersion": 426.15, "dispersionVertical": 426.15,
                  "shell": { "name": "PRPA100_130MM_HE_OF_46_B2U_SG", "ammo": "HE", "damage": 1900,
                             "caliber": 130, "speed": 900, "penetration": 22, "burnChance": 8,
                             "floodChance": 0, "maxAmmo": -1 },
                  "hardpoints": ["HP_ZGS_1", "HP_ZGS_2", "HP_ZGS_3", "HP_ZGS_4", "HP_ZGS_5", "HP_ZGS_6"] } ]
  },
  "visibility": { "seaDetection": 14.88, "seaDetectionOnFire": 16.88, "airDetection": 8.62,
                  "airDetectionOnFire": 10.62, "detectionInSmoke": 9.88,
                  "mainGunRangeDetection": 19.283, "secondaryRangeDetection": 14.88,
                  "periscopeDepthDetection": 8.62 }
  // torpedoes / underwaterMobility / battery / fireControl 为 null → 省略；consumables 待 P5
}
```

不变量：
- `shells[]` / `mounts[]` / `torpedoes[]` 的顺序由工厂固定（同一输入确定；`hardpoints` 为 HP_* key 字典序）；`secondary mounts` 按 gun stats 相同的硬点分组、首次出现顺序，`label` 由口径合成（`130 mm` / `130 mm (2)`…）。
- `ammo` 可为空（找不到 ammoType 时省略）；`maxAmmo = -1` 是「无限」。
- 同一份 `blueprint` 与 `stats.stock` 必须来自同一次 `Orchestrator.shipStats` 的 stock 结果（同一 `Selection` / `ModifierBundle`），数值互相对齐。

### 3.2 `modules`（模块选项）

```java
public record Modules(List<Slot> slots) {}
public record Slot(String slot, String baseline, String top, List<Option> options) {}
public record Option(String key, String name, Cost cost) {}
```

- 槽位名固定五种：`hull` / `engine` / `artillery` / `torpedoes` / `fireControl`；**只含有数据的槽位**（航母没有 artillery / torpedoes / fireControl → 不出现该 slot）。
- `baseline` = stock 选项 key（P1 `UpgradeSlot.baseline()`，即 `prev == ""` 的项）；`top` = 研发链最深的一项（一样深取靠后的），详情页默认选它；`options` 按升级链 `prev` 排好序（stock 在前）。
- `options` 只给目录（`key` / `name` / `cost`），不下发组件 patch；换型号后的数值在 `variants`（§3.8），用同一个 `key` 查。`cost` 取 Unit 实体的 `costXP` / `costCR`，没有 gold。
- `name` = `IdsKeys.unit(optionKey)` = `IDS_<UPPER(optionKey)>`（如 `IDS_PZUH819_HULL_TIANJIN`）；`cost` 同 §3.1。
- 缺槽 = 槽位不出现（不是空 options，也不是 5 槽占位）；前端按 `slots` 实际内容渲染。

`Consumable`（`blueprint.consumables[]`，**P5**；当前恒 null）的 19 个字段：`key`、`name`、`type`、`reloadTime`、`workTime`、`preparationTime`、`charges`、`maxCapacity`、`minWorkTime`、`capacityRegen`、`detectionRadius`、`regenerationHpSpeed`、`smokeRadius`、`smokeLifetime`、`fightersCount`、`callFightersRadius`、`callFightersTimeDelay`、`callFightersTimeFromHeaven`、`planeRegenerationRate`。`charges = -1` 表示无限；字段**平铺**（不套 `extra`）；`name` / `type` 都不带 `@`。

在这 19 个字段之外还有：

| 字段 | 说明 |
|---|---|
| `group` / `slot` / `variant` | `ship` / `squadron`（决定吃哪组通用加成）；栏位号；本船用的变体名 |
| `torpedoDetectionRadius` | 声呐看鱼雷的距离（m） |
| `speedBoost` / `artilleryRangeCoeff` / `reloadCoeff` / `torpedoReloadTime` | 引擎加速、侦察机射程、主炮 / 副炮装填系数、鱼雷装填到几秒。系数都是 GameParams 原值 |
| `aaDamageCoeff` / `aaFlakCoeff` | 防空强化（15.11 里没有船在用） |
| `airSupport` | 叫飞机的消耗品（战斗机、支援机组…）：`planes`、`radius`（km）、`attackDelay`（s）、`arrivalTime`（s），原值不含加成。`callFighters*` 三个卡面字段沿用客户端口径，对 `fighter` 类型是空的，页面读这里 |
| `modifiers` | 生效期间附加的加成（名字与 `modifier-meta` 同一套） |

### 3.3 `stats.stock`（`TtxStat` / `DerivedStat` 行）

```java
public record Stats(Stock stock) {}
public record Stock(List<StatRow> rows, List<DerivedRow> derived) {}
public record StatRow(String stat, String qualifier, Number value) {}
public record DerivedRow(String stat, String qualifier, Number value, String unit, String consumable) {}
```

- `rows[]`：`stat` = `TtxStat` 枚举名；`qualifier` 可选（同一 stat 多行时的判别，如弹种 `HE`/`AP`、副炮组 label）；`value` 数值。**顺序 = `TtxStat` 声明顺序；只含非空值**。已实现：`ShipStats.rows()`。
- `derived[]`：`stat` = `DerivedStat` 枚举名；`qualifier` 可选（`HE`/`AP`/`CS`、副炮 `label` 等）；`value`；`unit` = `DerivedUnit.wire()`（必填）；`consumable` 可选（「按某消耗品平均」的标签；核心 9 项恒 null）。**顺序 = `DerivedStat` 声明顺序**。
  - ✅ 当前实现：核心 9 项（`MainBatteryBarrels` … `TorpedoTubes`）。`DerivedRow.toShipVo()` 把 `Count` → long（`Math.round`），其余 double；`qualifier` / `consumable` 原样传。
- ✅ 其余 42 项（`ConsumableAllChargesTime`、`BatteryRechargeTime`、`Fires*` / `Fire*` / `Flood*` / `Aa*` 等）已实现（51 项全）。
  - 行唯一键可看作 `(stat, qualifier, unit, consumable)`：同键不重复；缺键不补 0。`TorpedoTubes` 只有 Σ > 0 才出行；`MainBatteryBarrels` 在任一炮座 `numBarrels == null` 时整行不出行（详见 03 §4）。
- 为什么既要有 `blueprint` 又要有 `stats.stock`：`blueprint` 是「卡面显示值」的分区结构；`stats.stock` 是供机器读与对拍的扁平值（带 `qualifier` / `unit` / consumable 维度），也是 `view` 的输入。两者由同一次 stock 计算产出，必须一致。

### 3.4 内部公式台账（`ttx.FormulaId` / `FormulaLedger`，不随产物下发）

`view` 行不带 `formula` / `uses` / `path` 等调试字段：公式只在 Java 引擎里实现，用这份台账做登记与单测定位。

```java
public enum FormulaId { ... }   // 33 个；id() 是短名
public final class FormulaLedger {
    public record Entry(FormulaId id, String summary, List<String> modifiers, String reference) {}
    public static final List<Entry> ENTRIES = ...;   // 33 条
}
```

- **33 条** = P0 的 19 条 + P2 新增 14 条。`FactoriesTest.formulaLedgerCoversAllP2FormulaIds` 断言：`ENTRIES.size() == FormulaId.values().length`、无重复 id、`summary` 非空、`reference` 非空且无「待补」。**这是文档 / 测试用台账，运行期零成本**。
- `reference` 同时记**客户端反编译脚本出处**与参考实现定位行（例：`factories.rs:1040-1054 / FactoryArtillery.py:32`）。**客户端脚本出处是语义依据**：先查出处，不确定就标「待核」，不猜。
- 33 个 id（`FormulaId.id()` 短名）：

| 组 | id |
|---|---|
| P0（19） | `artilleryReload`、`artilleryRange`、`artilleryDispersion`、`artillerySigma`、`salvoDamage`、`dpm`、`speed`、`turningRadius`、`rudderTime`、`seaDetection`、`airDetection`、`torpedoReload`、`torpedoSpeed`、`torpedoDamage`、`aaDamage`、`aaRange`、`fireChance`、`floodChance`、`maxHp` |
| P2 新增（14） | `armorExtremes`、`ammoSwitchTime`、`gunRotation`、`shellDamage`、`shellPenetration`、`shellBurnChance`、`torpedoRange`、`torpedoVisibility`、`torpedoDistanceOfMaxDamage`、`torpedoTubes`、`torpedoLauncherRotation`、`secondaryDispersion`、`underwaterMobility`、`battery` |

- 33 条都已登记；`AA_DAMAGE` / `AA_RANGE` 两条属 P5（anti-air 未搬），其余 31 条随 P2 卡面实现。
- 改公式：改 `FormulaLedger` 的 `summary` / `modifiers` / `reference`，并补最小单测；不做成产物字段。

### 3.5 `view` 行规范与 `format` 集合 — `emit.View` + `view.ViewFormat`

```java
public record View(List<Section> sections) {}
public record Section(String key, List<Block> blocks) {}
public record Block(String key, String titleKey, List<Row> rows) {}
public record Row(String key, String labelKey, Map<String, Object> labelArgs, Object value,
                  String format, String unit, Boolean positive) {}
```

示例（**P4 已实现**，`ViewBuilder` 生成）：

```jsonc
"view": {
  "sections": [ {
    "key": "artillery",
    "blocks": [ {
      "key": "main",
      "titleKey": "datatools.ship.blocks.mainGuns",
      "rows": [ {
        "key": "artillery.reload",
        "labelKey": "datatools.ship.labels.reload",
        "value": 12.5, "format": "sec2", "unit": "s", "positive": false
      } ]
    } ]
  } ]
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `key` | string | 行唯一键（如 `artillery.reload`）；同一 block 内唯一；用于稳定排序与前端测试定位。 |
| `labelKey` | string | 界面 i18n key（**不是**游戏文本），如 `datatools.ship.labels.reload`。 |
| `labelArgs` | object? | i18n 命名参数（如 `{"caliber":310}` 对应 `主炮 · {caliber} mm`）。 |
| `value` | number / string | 后端算好的展示值。 |
| `format` | string | `ViewFormat` 之一（下表 / §6.4）。 |
| `unit` | string? | 单位标记（`s`/`km`/`hp`/`kn`/`%`/`mm`…）；`ttx.Unit` 是内部词表。 |
| `positive` | bool? | `true` =「越大越好」（红绿着色）；缺省 = 中性。 |

- **`view` 只描述「这一行怎么展示、值是多少」**：分区 / 分块 / 行序完全由后端决定；前端不做业务判断（「没鱼雷才显示」= 后端不生成该 block/row），不做数值计算。
- **不认识的 `key` / `block` 原样渲染；不认识的 `format` 按 `raw` 输出**（`ViewFormat.RAW`）。
- 调试字段（`path` / `formula` / `uses`）**不下发**；公式台账只在 Java 内部（§3.4）。排障若需额外信息，另设调试输出，不改 `view` 契约。
- 不变量：`view.sections[].key` 唯一、`blocks[].key` 在 section 内唯一、`rows[].key` 在 block 内唯一；`value` 与 `format` 类型相符；`labelKey` / `titleKey` 不带 `@`。
- `section.key` / `block.key` 可作前端图标 / 布局 hint（可选）：前端可以不认识，只按 rows 渲染。

`format` 集合（`view.ViewFormat`，17 个；枚举顺序 = 下表顺序）：

| format | 示例 | 规则 |
|---|---|---|
| `int` | `41,500` | 千分位整数（HP / 伤害 / 管数） |
| `dec0` / `dec1` / `dec2` | `13` / `12.5` / `12.50` | 固定小数位 |
| `km1` / `km2` | `17.8 km` / `12.40 km` | 公里，1 / 2 位 |
| `sec1` / `sec2` | `12.5 s` / `12.50 s` | 秒 |
| `kn0` / `kn1` | `33 kn` / `33.5 kn` | 节 |
| `m0` / `mm0` | `760 m` / `310 mm` | 米 / 毫米 |
| `pct0` / `pct1` | `31%` / `12.4%` | 0–100 百分数（后端给 31.0，不是 0.31） |
| `ratio` | `1.10` | 无量纲系数 / σ |
| `bool` | `是 / 否` | 布尔（i18n） |
| `raw` | 字符串 | 文本原样（IDS key 先 `resolveText`） |

- `ViewFormat.wire()` 与表中字符串一一对应（枚举名大写）。新增 `format` 是契约变更（05 + Java `ViewFormat` + TS 联合类型）。
- `view.value` 是**未格式化的数值**（`raw` 文本行除外）；小数位由前端按 `format` 决定，后端不输出带单位的字符串。

### 3.6 `extras`

```java
public record Extras(Hull hull, List<ModuleHp> moduleHp) {}
public record Hull(Integer tonnage, Double length, Double width, Double height,
                   Double deckHeight, Double draft, Double enginePower) {}
public record ModuleHp(String group, Double caliber, Double hp, Double reloadTime, Integer count) {}
```

- 白板船体的尺寸 / 吨位 / 吃水 / 甲板高 / 引擎功率，和各组炮座的血量（`group` = `artillery` / `secondary` / `aa`，按口径 + 血量 + 装填合并）；其他船体看 `variants.hulls[]`。**做不出的旧字段（部位装甲、`ammoPool` 特殊推导）不输出**，前端隐藏该行（D10）。
- `extras` 可为 null（省略）。

### 3.7 `aircraft`（机组 / 空袭 / 深弹）与 `specialAbilities`（P5 收尾，2026-12-23）

两者都可为 null（省略）。preview 页有对应 tab。

```java
public record Aircraft(List<Squadron> squadrons, List<AirStrike> airStrikes, DepthCharges depthCharges) {}
public record Squadron(String slot, String upgrade, boolean stock, List<Plane> planes) {}   // slot: fighter/diveBomber/torpedoBomber/skipBomber
public record Plane(String name, String role, List<String> subtypes, Integer squadronSize,
                    Integer attackFlightSize, Integer attackCount, Integer projectilesPerAttack,
                    Double attackCooldown, Double speedWithOrdnance, Double angleOfDive,
                    HangarRestore hangarRestore, Ordnance ordnance) {}
public record HangarRestore(Integer planes, Double time) {}
public record Ordnance(String name, String kind, String species, String ammoType, Double alphaDamage,
                       Double damage, Double burnProb, Double floodChance, Double hePenetration,
                       Double bulletDiameter, Double bulletMass, Double bulletSpeed, Double speed,
                       Double maxDist, Double fallingTimeCoef) {}
public record AirStrike(List<String> planes, List<Plane> aircraft, Integer charges, Double reloadTime,
                        Double maxDist, Double minDist) {}
public record DepthCharges(Integer maxPacks, Double reloadTime, Integer numShots, List<DepthChargeLauncher> launchers) {}
public record DepthChargeLauncher(String hardpoint, Integer numBombs, List<String> ammo) {}
```

- squadrons：ShipUpgradeInfo 的 4 个机队槽的全部 upgrade（stock + 研发，`stock` 标记）；plane = Aircraft param
  （numPlanesInSquadron / attackerSize / attackCount / projectilesPerAttack / attackCooldown / hangarSettings /
  speedMoveWithBomb / angleOfDive / bombName → ordnance）。
- airStrikes：hull 的 airSupport 组件（ammoList 飞机 + chargesNum / reloadTime / maxDist / minDist，单位 m）。
- depthCharges：hull 的 depthCharges 组件（maxPacks / reloadTime / numShots + HP_* 发射器 numBombs / ammoList）。
- ordnance.kind = planeAmmoType；species = projectile 的 typeinfo species；bulletDiameter 单位 m；maxDist 是 BW 原值（鱼雷用）。

```java
public record SpecialAbilities(CombatInstructions combatInstructions, AlternativeFireMode alternativeFireMode) {}
public record CombatInstructions(String name, String titleKey, String hull, boolean automatic,
                                 Double duration, Double preparation, Decay decay,
                                 Map<String, Object> modifiers, List<Trigger> triggers) {}
public record Decay(Double delay, Double loss, Double period) {}
public record Trigger(String event, String progressName, Double gain, Integer requiredCount,
                      Integer maxActivations, Boolean startsEnabled, Map<String, Object> details) {}
public record AlternativeFireMode(String component, Integer shotsCount, Double burstReloadTime,
                                  Double fullReloadTime, Map<String, Object> modifiers,
                                  List<AlternativeAmmo> secondaryAmmo) {}
public record AlternativeAmmo(String name, Long limit, Shell shell) {}  // Shell 同 §3.1
```

- combatInstructions：hull 的 specials 组件 `RageMode`；`titleKey` = `IDS_DOCK_RAGE_MODE_TITLE_<name 大写>`（IDS key，不是 @ 文本）；
  `decay` 只在 decrementCount > 0 时给；`triggers` 是 GameLogicTrigger\* 里 type=RageModeProgressAction 的那些；
  `event` = activator type，类型相关在 `details`（ribbons/subRibbons · per · period+repeating · consumables · radius · visible）。
- alternativeFireMode：stock artillery 组件的 `SwitchableModeArtilleryModule`（shotsCount / burstReloadTime / fullReloadTime /
  modifiers / secondaryAmmoList+Pool；limit = -1 表示无限）。
- **`secondaryAmmo[].shell`**：替代射击会改主炮参数 —— 替代弹是独立 Projectile（如 Victoria 的 `*_ALT`：AP 12000→9000、HE 5100→3825），
  用与 `blueprint.artillery.shells` 同一套 `ShellStatsFactory` 计算（stock identity modifiers）→ `Shell` 同形字段（ammo / damage / caliber / speed /
  penetration / burnChance / floodChance / maxAmmo）。`limit` 仍是每场备弹。无 secondaryAmmoList（纯 burst 模式）→ 空数组。
- 生成方：`aircraft.AircraftDetails`、`special.SpecialAbilitiesBuilder`（只做结构化数据；wows-query 的描述文本不在本管线）。

顶层还有 `prioritySector`（防空优先扇区，1131/1246 船有值）：

```java
public record PrioritySector(Double instantDamage, Double strength, Double duration, Double cooldown) {}
```

- 来自 components 里第一个带 `prioritySectorPhases` 的 AA 组件（且要有 ≥1 条 AA aura，Rust `anti_air()` 同）；
  `instantDamage = max(0, startDamage×coef + bonus/100)`；`strength = max(strengthTo)×coef + bonus/100`；
  `duration = Σ phase.duration×coef`；`cooldown = prioritySectorCooldown×coef`（可空）。


`Plane` 另有血量、最低 / 最高航速、加速时长与恢复、准备 / 瞄准 / 攻击间隔、甲板数量、受伤系数、隐蔽和机载 `consumables[]`；
`AirStrike` 另有 `maxFlightDist` / `timeBetweenShots` / `timeFromHeaven` / `flyAwayTime` / `climbAngle`。单位见 `ShipVo` 注释。

### 3.8 `variants`（各型号数值）与 `ammo`（弹药参数）

换船体 / 引擎 / 主炮 / 鱼雷 / 射控时，页面从这里取数。**谁决定的值就挂在谁下面，不做全组合**：

| 位置 | 选取方式 | 内容 |
|---|---|---|
| `variants.hulls[]` | `key` = 当前船体 | 血量、分段、起火 / 进水、隐蔽、副炮、防空、空袭、深弹、尺寸、副炮和防空炮座血量 |
| `variants.hulls[].mobility[]` | `engine` = 当前引擎（为空 = 没有引擎选项） | 航速、倒车、转弯半径、转舵 |
| `variants.hulls[].antiAir[]` | `artillery` 为空，或包含当前主炮 | 三段防空、黑云、优先扇区。15.11 只有 6 艘船的防空随主炮变 |
| `variants.artillery[]` | `key` = 主炮，`fireControl` = 射控，`hulls` 含当前船体 | 整张主炮卡 + 主炮血量 |
| `variants.torpedoes[]` | `key` = 鱼雷，`hulls` 含当前船体 | 整张鱼雷卡 + 发射管血量、能否单发 |

约定：

- 全部不含加成；只有一个型号的槽位也照样输出，页面不用分两套读法。白板型号与 `blueprint` 完全相等。
- `visibility` 不含「主炮射程隐蔽」：开火隐蔽 = `max(seaDetection, 当前主炮射程)`，由页面取较大值。
- 倒车航速 GameParams 里没有，用 `最高航速 / 4 + 4.9`（经验式，与站内原有数据一致）。
- 分段血量：`superstructure` 是 SS + SSC 合计；`auxiliaryRooms` 只算舵机舱，**不加弹药库**；比全船血量还大的上限是「不限」的占位（165500 / 1000000），省略 `hp`、保留 `regenRatio`。
- `fire[]` / `flood[]` 一项就是一个起火点 / 进水点。

散布（`dispersionCurve` 是原始七参数，射程或散布加成变了就按它重算；`k` = 散布系数，`d` = 距离 km，`D` = 当前最大射程 km）：

```text
水平半轴(m) = 30 × ( minRadius·k + d·1000/30 · (idealRadius − minRadius)·k / idealDistance )
垂直 / 水平 = d < delim·D ? lerp(radiusOnZero, radiusOnDelim, d / (delim·D))
                         : lerp(radiusOnDelim, radiusOnMax, (d − delim·D) / (D − delim·D))
```

`ammo` 的键是弹药内部名（`shells[].name`、`mounts[].ammo[]`、`launchers[].ammo[]`、飞机 `ordnance.name` 都用它查）：

- 炮弹给齐弹道所需的原值：`speed`（初速 m/s）、`mass`、`airDrag`、`krupp`、`caliber`、`fuseTime`、`armingThreshold`、跳弹角、被帽。AP 不给固定穿深。
- `timeFactor` 只在不是 1 时给出：**弹道按 `speed` 算，飞行时间除以 `timeFactor`**；卡面显示的初速是两者之积（`shells[].speed` 已经乘好）。
- 鱼雷 `range` km、`armingDistance` m（已换算成游戏内距离）；`damageByDistance[]` 的 `distance` 从引信解除处算起。
- `burnChance` / `floodChance` 是 0..1 的原始值，不夹取（AP 常见 −0.5 = 不起火）。

---

## 4. 文本规则（正式契约）：原始 IDS key

### 4.1 基本规则

1. 任何游戏内文案字段：直接给**原始 IDS key**（形如 `IDS_<...>`，如 `IDS_PZSC719`、`IDS_SKILL_HE_FIRE_PROBABILITY`）；不改大小写、不加后缀、**不加 `@` 前缀**。
2. 文本字段只放 IDS key 原值；图标键、内部 `key`、枚举（`HE`/`AP`、`Cruiser`）、数字、路径同样不带 `@`。`view` 的 `labelKey` / `titleKey` 是界面 i18n key，`SecondaryMount.label` 是合成口径标签（如 `130 mm`）。
3. 不允许把英文 / 中文硬编码进产物（文本一律是 IDS key，由前端查语言包）。

### 4.2 前端 `resolveText`

4. 文本字段值就是 `IDS_…` key → 直接查语言包 `lang[key]`；命中返回；未命中回退原 key（便于发现缺失）；非 IDS 文本原样返回。
   - 语言包查表沿用现有 `ids-translate.ts` 的加载 / 缓存机制（版本化 IndexedDB + 5 语言）。**语言包文件及生成不在本管线责任范围（D7）**。

### 4.3 文本字段清单

5. 文本字段清单：`ShipVo.name`、`nextShips[].name`、`modules.slots[].options[].name`、`blueprint.consumables[].name`、`equipment.json` 的 `name` / `nameAlt` / `description`、`signals.json` 的 `name` / `description`、`talents.json` 的 `name` / `description`、`commanders.json` 的 `name`、`tech-tree.json` 的 `name`、`Trigger.descKey` 等。纯值字段（`key`、`icon`、`type`、`ammo`、`species`、`nation`、`group`、`labelKey`）同样不带 `@`；`commanders.json` 的 `talents` / `skills` 是 key 列表，不是文本。
6. `view.rows[].value` 若为 `raw` 文本（如消耗品名），同样是原始 IDS key；数值 / 单位不是文本。

### 4.4 技能名双拼写（`nameAlt`）

7. **（已决）** `equipment.json.skills[]` 同时给 `name`（新版 `IDS_SKILL_<UPPER_SNAKE>`）与 `nameAlt`（旧版 `IDS_SKILL_<UPPERCASE>`）。前端先查 `name`，未命中再查 `nameAlt`（不看版本）。

---

## 5. `meta/*.json`

> 范围：`meta` 只放本管线从 `GameParams.data` 编出的 8 张全局表。**部位装甲（旧 `armor-summary.json`）由其它项目提供**（D10）；旧 `consumables.json` 被单船 `blueprint.consumables[]` 与机组数据吸收，不再单独出表。
> 状态：以下 record 都已存在（P0）；**P3 已产出内存表**（equipment / signals / talents / commanders / skill-grid / tech-tree / modifier-meta；09 §8），**写 `meta/*.json` 与 `ships-index` 属 P4**。字段名 = record 组件名；所有顶层带 `schema: 1`；数组按主键（`id` / `key`）稳定排序。

### 5.1 `ships-index.json` — `emit.ShipsIndex`

```java
public record ShipsIndex(int schema, List<Entry> ships) {
    public record Entry(long id, String index, String name, int tier, String species, String nation, String group) {}
}
```

```jsonc
{ "schema": 1, "ships": [
  { "id": 3540956368, "index": "PZSC719", "name": "IDS_PZSC719", "tier": 9,
    "species": "Cruiser", "nation": "Pan_Asia", "group": "special" }
] }
```

用途：搜索 / 列表 / 科技树初始数据。字段保持稳定最小集，按 `id` 升序；不含任何数值卡面（那是单船 `blueprint`）。

### 5.2 `equipment.json` — `emit.EquipmentTable`

```java
public record EquipmentTable(int schema, List<Modernization> modernizations, List<Skill> skills) {}
public record Modernization(String key, String name, String description, String icon, Integer slot,
                            Boolean unique, AppliesTo appliesTo, List<ModifierValue> modifiers,
                            List<Trigger> triggers) {}
public record Skill(String key, String name, String nameAlt, String description, String icon,
                    Integer tier, List<String> species, Integer points, Map<String, Integer> pointsBySpecies,
                    Boolean epic, List<ModifierValue> modifiers, List<Trigger> triggers, Boolean uiTrigger,
                    TriggeredEffects triggered, SkillTraits traits) {}
public record TriggeredEffects(List<ModifierValue> modifiers, List<ModifierValue> firstTimeModifiers,
                               List<Stage> stages) {}
public record Stage(int count, List<ModifierValue> modifiers) {}
public record SkillTraits(List<String> reloadExcludedConsumables, Boolean mergesFireZones) {}
```

共用值类型（也在 `emit/`）：

```java
public record ModifierValue(String name, Double value, Map<String, Double> speciesValues) {}
public record Trigger(String kind, String key, String descKey) {}   // kind: binary|stacking|heat|healthScaled
public record AppliesTo(List<String> ships, List<String> excludes, List<String> shipTypes,
                        List<Integer> tiers, List<String> nations, List<String> groups) {}
```

```jsonc
{
  "schema": 1,
  "modernizations": [
    { "key": "PCM013_MainGun_Mod_III", "name": "IDS_TITLE_PCM013_MAINGUN_MOD_III",
      "description": "IDS_DESC_PCM013_MAINGUN_MOD_III", "icon": "PCM013_MainGun_Mod_III",
      "slot": 5, "unique": false,
      "appliesTo": { "shipTypes": ["Battleship", "Cruiser", "Destroyer"], "tiers": [9, 10, 11], "nations": ["USA"] },
      "modifiers": [ { "name": "GMShotDelay", "value": 0.88 },
                     { "name": "GMRotationSpeed", "speciesValues": { "AirCarrier": 0.87, "Auxiliary": 0.87,
                                                                      "Battleship": 0.87, "Cruiser": 0.87,
                                                                      "Destroyer": 0.87, "Submarine": 0.87 } } ] }
    // triggers 有值时才是 [ { "kind": "binary", "key": "…", "descKey": "IDS_…" } ]；null 省略
  ],
  "skills": [
    { "key": "…", "name": "IDS_SKILL_…", "nameAlt": "IDS_SKILL_…", "description": "IDS_SKILL_DESC_…",
      "icon": "…", "tier": 2, "species": ["Cruiser"], "points": 3, "epic": false,
      "modifiers": [ { "name": "…", "value": 0.1 } ],
      "triggers": [ { "kind": "binary", "descKey": "IDS_…" } ] }
  ]
}
```

- `Modernization` = 升级品（`slot` / `unique` 传奇插件）；`Skill` = 舰长技能（`name` 主 key + `nameAlt` 旧拼写，§4.4；`species` 适用舰种；`points` 学习点数；`epic`）。
- `modifiers[]` 是**静态可折叠数据**（`name + value` 或 `speciesValues`），不是公式；「怎么显示」查 `modifier-meta`（§5.5）。**技能 / 插件加成的「怎么算」（折叠 + 应用）本库不负责** —— 只给数据源：`modifiers` + `traits` + `modifier-meta` 的 op/base（04 §2）。
- `triggers[]` 只描述条件 / 动态项（不参与 stock 计算）；**null 时省略，不写 `triggers: null`**。`appliesTo` 的 6 个数组可空（省略）。
- `ModifierValue.value` 与 `speciesValues` 二选一：按舰种取值不同时用 `speciesValues`。
- **P3 已定**：`AppliesTo.groups`（按组过滤）已加入 Java record + TS（第 6 个字段）；`OptionExtractor.isModApplicable` 使用它。
- `Skill.points` 是各舰种里最高的点数；各舰种不一样时 `pointsBySpecies` 给出每个舰种的点数，一样就省略（15.11 有 13 个技能带）。
- `Skill.triggered` = 满足触发条件后才有的加成：`modifiers` 触发后、`firstTimeModifiers` 仅第一次、`stages[]` 按次数分档（每档是这一次新增的，15.11 只有 `TriggerBurnGmReload`）。**不是常驻，不能和 `Skill.modifiers` 一起折叠**；三项都没有就省略。
- `Skill.uiTrigger` = 客户端把它当触发型技能展示（`uiTreatAsTrigger`），不是就省略。
- `Skill.traits` 是技能的非数值控制项（数据源）：`reloadExcludedConsumables`（`reloadFactor` 不作用的消耗品类型）、`mergesFireZones`（防火专家：起火点减 1）。都没有 → `traits` 省略。15.10 仅 2 个技能带：`ConsumablesReload` → `{"reloadExcludedConsumables":["crashCrew","regenCrew"]}`；`DefenceFireProbability` → `{"mergesFireZones":true}`。


### 5.3 `signals.json` / `talents.json` / `commanders.json`

```java
public record SignalsTable(int schema, List<Signal> signals) {}
public record Signal(String key, String name, String description, String icon, Integer sortOrder,
                     List<ModifierValue> modifiers) {}

public record TalentsTable(int schema, List<Talent> talents) {}
public record Talent(String key, String name, String description, String commander, String icon,
                     List<ModifierValue> modifiers, List<Trigger> triggers) {}

public record CommandersTable(int schema, List<Commander> commanders) {}
public record Commander(long id, String index, String key, String name, String personName,
                        String nation, List<String> nations, Boolean unique, String peculiarity,
                        List<String> talents, List<String> skills, List<SkillOverride> skillOverrides,
                        List<UniqueSkill> uniqueSkills, String icon) {}
public record SkillOverride(String key, Boolean epic, List<ModifierValue> modifiers,
                            TriggeredEffects triggered, SkillTraits traits) {}
public record UniqueSkill(String key, String talent, String battleGroup, Integer sortIndex, Integer maxTriggers,
                          String trigger, Activation activation, List<ModifierValue> modifiers,
                          List<Level> levels) {}
public record Activation(String type, List<Integer> ribbons, List<String> damageTypes,
                         Map<String, Double> values, List<Activation> parts) {}
public record Level(Map<String, Double> activation, List<ModifierValue> modifiers, List<ModifierValue> totals) {}
```

```jsonc
// signals.json
{ "schema": 1, "signals": [
  { "key": "…", "name": "IDS_…", "description": "IDS_…", "icon": "…", "sortOrder": 1,
    "modifiers": [ { "name": "…", "value": 0.02 } ] } ] }

// talents.json（传奇舰长天赋）
{ "schema": 1, "talents": [
  { "key": "…", "name": "IDS_TALENT_…", "description": "IDS_TALENT_…_DESCRIPTION",
    "commander": "PAW002_Jenkins", "icon": "…", "modifiers": [ … ],
    "triggers": [ { "kind": "binary", "descKey": "IDS_…" } ] } ] }

// commanders.json（精简版，取代旧 1.6MB 导出）
{ "schema": 1, "commanders": [
  { "id": 4189235152, "index": "PBW100", "key": "PBW100_Cunningham", "name": "IDS_PBW100_CUNNINGHAM",
    "personName": "IDS_CUNNINGHAM", "nation": "United_Kingdom", "nations": ["United_Kingdom"], "unique": true,
    "talents": ["PBW100_1_2", "…"], "skills": ["…"],
    "skillOverrides": [ { "key": "PlanesDefenseDamageConstant", "epic": true,
                          "modifiers": [ { "name": "AAAuraReceiveDamageCoeff", "value": 0.885 } ] } ],
    "uniqueSkills": [
      { "key": "UniqueSkillTriggerFlood1", "talent": "PBW100_2_8_15", "battleGroup": "BATTLE_GROUP_REGULAR",
        "sortIndex": 2, "maxTriggers": 2, "trigger": "RibbonActivator",
        "activation": { "type": "RibbonActivator", "ribbons": [7], "values": { "requiredCount": 1.0 } },
        "modifiers": [ { "name": "speedCoef", "value": 1.0 } ],
        "levels": [ { "activation": { "requiredCount": 2.0 }, "modifiers": [ { "name": "speedCoef", "value": 1.02 } ] },
                    { "activation": { "requiredCount": 4.0 }, "modifiers": [ { "name": "speedCoef", "value": 1.02941 } ],
                      "totals": [ { "name": "speedCoef", "value": 1.05 } ] } ] } ] } ] }
```

- `Commander.id` = GameParams 数字 id（回放里的 `commander_id`）；`personName` = 人名的 IDS key，译文先查它，查不到再查 `name`；`nations` = 能指挥的国家，空 = 不限；`peculiarity` = 联动 / 活动标识，普通舰长省略。
- `Commander.skillOverrides[]` = 和 `equipment.skills[]` 标准版不同的技能（强化技能）。列出的字段整体替换标准版，缺省 = 没有，不是「同标准版」；只有 `canBeLearned` 不同的不收；一项都没有就省略。15.11：49 位舰长、127 项。
- `talents` / `skills` 是 key 列表（非文本）；`uniqueSkills[].trigger` 是 `String`（不是 `Trigger` record），等于 `activation.type`。
- `uniqueSkills[]` 一项 = 一条天赋在一种战斗模式（`battleGroup`）下的数值，`talent` 对应 `talents.json` 的 key。`activation.values` 里为 0 的条件省略。
- `uniqueSkills[].levels[]`：第 N 项 = 第 N 档，只写这一档改掉的条件和加成，其余看外层。`modifiers` 是激活这一档时**新增**的，前面几档不会失效；`totals` 是到这一档为止的累计值（原始数据的 `<名字>UI`，客户端面板显示的就是它），只列和 `modifiers` 不同的。展示用 `modifiers` 叠上 `totals`。
- `Talent.commander` = 归属舰长 key；`talents.json` 不另做按舰长分组。

### 5.4 `skill-grid.json` — `emit.SkillGridTable`

```java
public record SkillGridTable(int schema, Map<String, Grid> grids) {}
public record Grid(List<List<Cell>> rows) {}
public record Cell(String key, Integer tier, Integer column, String group) {}
```

```jsonc
{ "schema": 1, "grids": {
  "Cruiser": { "rows": [ [ { "key": "GMTURN", "tier": 1, "column": 1, "group": "Attack" }, … ], … ] },
  "Destroyer": { … }, "Battleship": { … }, "AirCarrier": { … }, "Submarine": { … } } }
```

- 格位布局（哪门技能在哪一行 / 列 / 组）**不来自 GameParams**：现代（≥0.10）的 4×6 布局来自客户端 `SKILLS_BY_SHIP_TYPE` 表，编译模块内置一份**布局常量表**（带 `minBuild` 版本阈值，现代布局默认）；旧版（<0.10）GameParams 技能实体自带 `tier` / `column`。来源见附录。
- 列数：潜艇 5 列，其余 6 列；`group` 为 `Attack` / `Defence` / `Support` / `Acumen` 之一。
- 技能名 / 描述 / 点数 / 适用舰种 / 图标 / 修饰符在 `equipment.json.skills[]`；本表只给格位 `key`（与 `skills[].key` 对齐）。
- 未覆盖的新技能：`equipment.skills` 仍有定义，格位缺失 → 写 `warnings`（不失败）。
- **P3 ✅**：`SkillGrid` 已实现（资源 `skill-grids.json` 的 5 个布局 → `SkillGrid.table()` / `layoutFor(build)` → `SkillGridTable`）；P4 写 `skill-grid.json`。

### 5.5 `modifier-meta.json` — `emit.ModifierMetaTable`

```java
public record ModifierMetaTable(int schema, Map<String, Meta> modifiers) {}
public record Meta(String op, Double base, String measure, Integer digits, Boolean positive, String titleKey) {}
```

```jsonc
{ "schema": 1, "modifiers": {
  "GMMaxDist":            { "op": "mul", "base": 1.0, "measure": "percent", "digits": 1, "positive": true },
  "GMShotDelay":          { "op": "mul", "base": 1.0, "measure": "percent", "digits": 1, "positive": false },
  "healthPerLevel":       { "op": "add", "base": 0.0, "measure": "none", "digits": 1, "positive": true },
  "torpedoSpeedBonus":    { "op": "add", "base": 0.0, "measure": "knotsShort", "digits": 1, "positive": true },
  "GMMaxDistAbsoluteCap": { "op": "min", "base": 9999999.0 }
} }
```

- `op` ∈ `mul` / `add` / `max` / `min`（折叠类型）；`base` = 折叠恒等值（乘 1.0 / 加 0.0 / cap 默认值）。`measure` / `digits` / `positive` / `titleKey` 是**展示字段**，来自客户端 `MODIFIER_SETTINGS`（`digits` = `round_digits`；`positive` 只染色；`titleKey` 可选，界面 i18n key 不带 `@`），**只展示，不参与计算**。语义见 [04-modifiers-and-effects.md](./04-modifiers-and-effects.md) §3.2。
- **`measure` 词表**（取客户端 measure 名的小驼峰）：`percent` / `second` / `kilometer` / `knotsShort` / `degreeSecond` / `unitsSecond` / `meter` / `none` / `shipIcons`（客户端原值 `Percent` / `Second` / `Kilometer` / `KnotsShort` / `DegreeSecond` / `UnitsSecond` / `Meter` / `None` / `ShipIcons`）。新增值在 05 与 04 同步。
- 示例名取自 15.10 catalog：`GMMaxDist` 是真实名；`GMMaxDistCoeff` **不是**真实 modifier 名（只在 `ContractSerializationTest` 里作测试字符串）；`reloadFactor` 不在 `MODIFIER_SETTINGS` 表里、靠缺口清单分类（04 §2.3），因此不进展示元数据示例。
- 形态是**带 schema 的包装**（`{schema, modifiers}`，不是裸 map；P0 决策）。
- 客户端快照之后才出现的名字由 `ModifierCatalog` 补登记（15.10 起 11 个），分类依据是增益实体里写的默认值：1.0 = 乘法、0.0 = 加法；默认 False 的 6 个 `*Enabled` 是开关，只登记为已知，不进本表。
- 未在表里出现的 modifier 名**不静默丢弃**：进 `CompileReport.unknownModifiers` 与 `manifest.report.unknownModifiers`（告警，不失败）；它是版本漂移的第一道警报。
- ✅ P3 已生成内存表（`ModifierCatalog.toTable(names)` / `toTableAll()`，576 名）；P4 写 `modifier-meta.json`。初始数据（`MODIFIER_SETTINGS` 精简表 + 缺口 / caps 清单）见 04、09 §8。

### 5.6 `tech-tree.json` — `emit.TechTreeTable`

```java
public record TechTreeTable(int schema, List<Nation> nations) {}
public record Nation(String nation, String species, List<Ship> ships) {}
public record Ship(long id, String index, String name, int tier, String group, String species,
                   String nation, Cost cost, List<Long> next) {}
```

```jsonc
{ "schema": 1, "nations": [
  { "nation": "USA", "species": "Cruiser", "ships": [
    { "id": 0, "index": "…", "name": "IDS_…", "tier": 6, "group": "research",
      "species": "Cruiser", "nation": "USA",
      "cost": { "xp": 0, "cr": 0, "gold": 0 }, "next": [ 4087 ] } ] } ] }
```

- 数据全部来自 Ship 实体：`id`、`index`、`IDS_<index>`、`tier`（`level`）、`species`、`nation`、`group`、`next`（由 `nextShips` 内部名经 `GameParamsIndex.byName` 解析成 shipId 列表）、`cost`（`costXP` / `costCR` / `costGold`）。
- `next` 用 ship id 引用；前端用 `ships-index` 或本表的 `id→index` 建索引画连线。不输出 `region` / `regionID`（旧页面排序字段）；排序由前端按 `nation` 分组。
- 与旧 `gen_tech_tree.py` 输出等价，字段统一 camelCase；`nextShips` 里的 name 不直接下发（用 id）。
- ✅ P3 已生成内存表（`TechTree.build(index, warnings)`：1246 ships / 66 (nation,species) / 14 nation + 1 warning）；P4 写 `tech-tree.json`。

---

## 6. 枚举清单（wire 字符串 = 枚举名 / wire 值）

> 所有枚举都**按声明顺序**作为输出顺序（没有单独维护的 `ALL` 列表；`values()` 即顺序）。枚举名即 JSON 字符串：改 / 删枚举项 = 破坏性契约变更（`schema` +1）。

### 6.1 `ttx.TtxStat`（81）— `stats.stock.rows[].stat`

| 分组 | 常量 |
|---|---|
| Durability (2) | `Health`, `TorpedoProtection` |
| Mobility (3) | `Speed`, `TurningRadius`, `RudderTime` |
| Underwater mobility (4) | `PeriscopeSpeed`, `SubmergedSpeed`, `DivingPlaneShiftTime`, `DiveSpeed` |
| Armor (2) | `ArmorMin`, `ArmorMax` |
| Battery (2) | `BatteryCapacity`, `BatteryRegeneration` |
| Artillery (5) | `ArtilleryReloadTime`, `ArtilleryRange`, `ArtilleryDispersion`, `ArtilleryDispersionVertical`, `ArtilleryAmmoSwitchTime` |
| Main gun (5) | `GunCaliber`, `GunNumBarrels`, `GunNumGuns`, `GunRotationSpeed`, `GunRotationTime` |
| Shell (8) | `ShellDamage`, `ShellCaliber`, `ShellSpeed`, `ShellPenetration`, `ShellBurnChance`, `ShellFloodChance`, `ShellMaxAmmo`, `ShellDisabledUnderwater` |
| Secondaries (16) | `SecondaryRange`, `SecondaryReloadTime`, `SecondaryDispersion`, `SecondaryDispersionVertical`, `SecondaryGunCaliber`, `SecondaryGunNumBarrels`, `SecondaryGunNumGuns`, `SecondaryGunRotationSpeed`, `SecondaryGunRotationTime`, `SecondaryShellDamage`, `SecondaryShellCaliber`, `SecondaryShellSpeed`, `SecondaryShellPenetration`, `SecondaryShellBurnChance`, `SecondaryShellFloodChance`, `SecondaryShellMaxAmmo` |
| Torpedoes (11) | `TorpedoReloadTime`, `LauncherRotationSpeed`, `LauncherRotationTime`, `LauncherNumBarrels`, `TorpedoDamage`, `TorpedoSpeed`, `TorpedoRange`, `TorpedoVisibility`, `TorpedoDistanceOfMaxDamage`, `TorpedoIsDamageIncreasing`, `TorpedoDisabledUnderwater` |
| Fire control (1) | `FireControlMaxDist` |
| Consumables (14) | `ConsumableReloadTime`, `ConsumableWorkTime`, `ConsumableCharges`, `ConsumablePreparationTime`, `ConsumableMaxCapacity`, `ConsumableDetectionRadius`, `ConsumableRegenerationHpSpeed`, `ConsumableSmokeRadius`, `ConsumableSmokeLifetime`, `ConsumableFightersCount`, `ConsumableCallFightersRadius`, `ConsumableCallFightersTimeDelay`, `ConsumableCallFightersTimeFromHeaven`, `ConsumablePlaneRegenerationRate` |
| Visibility (8) | `SeaDetection`, `SeaDetectionOnFire`, `AirDetection`, `AirDetectionOnFire`, `DetectionInSmoke`, `MainGunRangeDetection`, `SecondaryRangeDetection`, `PeriscopeDepthDetection` |

### 6.2 `derived.DerivedStat`（51）— `stats.stock.derived[].stat`

**P2 已实现（9）**：`MainBatteryBarrels`、`MainBatterySalvoDamage`、`MainBatteryDamagePerMinute`、`MainBatteryDispersionAtStockRange`、`MainBatteryVerticalDispersionAtStockRange`、`MainBatterySigma`、`SecondaryDispersionAtStockRange`、`SecondaryVerticalDispersionAtStockRange`、`TorpedoTubes`

**P5 已实现（42）**（其中 10 个 by-bearing 项需 `spi.HullHardpointFacings` 提供 hardpoint facing，见 06 §1.1.1；无 SPI 时它们按 Rust `coverage: None` 语义不出——默认编译产出 41/51，有 SPI 可到 51/51）：`ConsumableAllChargesTime`、`BatteryRechargeTime`、`FiresPerMinuteTotal`、`FiresPerMinuteTotalAllMounts`、`FiresPerMinuteMainBattery`、`FiresPerMinuteSecondary`、`FiresPerMinuteSecondaryGroup`、`FiresPerMinuteSecondaryAllMounts`、`FiresPerMinuteAircraft`、`AircraftFireChance`、`TorpedoesPerMinute`、`TorpedoesPerMinuteAllLaunchers`、`TorpedoesPerMinuteWithReloadBooster`、`TorpedoesPerMinuteWithReloadBoosterAllLaunchers`、`TorpedoesPerMinuteWithReloadBuff`、`TorpedoesPerMinuteWithReloadBuffAllLaunchers`、`TorpedoDamagePerMinute`、`TorpedoDamagePerMinuteAllLaunchers`、`TorpedoDamagePerMinuteWithReloadBooster`、`TorpedoDamagePerMinuteWithReloadBoosterAllLaunchers`、`TorpedoDamagePerMinuteWithReloadBuff`、`TorpedoDamagePerMinuteWithReloadBuffAllLaunchers`、`FireChanceReduction`、`FireZones`、`FireDuration`、`FireDamagePerSecond`、`FireDamage`、`FloodDuration`、`FloodDamagePerSecond`、`FloodDamage`、`AaShortDps`、`AaMediumDps`、`AaLongDps`、`AaShortRange`、`AaMediumRange`、`AaLongRange`、`AaShortMounts`、`AaMediumMounts`、`AaLongMounts`、`AaFlakCount`、`AaFlakDamage`、`AaRating`

> P5 备注：默认（无 SPI）`stats.stock.derived[]` 有 41 项；10 个 by-bearing 项（`FiresPerMinuteTotal`、`FiresPerMinuteMainBattery`、`FiresPerMinuteSecondary`、`FiresPerMinuteSecondaryGroup`、`TorpedoesPerMinute`(+`WithReloadBooster`/`WithReloadBuff`)、`TorpedoDamagePerMinute`(+booster/buff)）在提供 `spi.HullHardpointFacings` 后出现。row 的 `consumable` 字段：booster/buff cadence 行为 card type（如 `torpedoReloader`/`auxTorpBooster`），其余 null（省略）。

### 6.3 `derived.DerivedUnit`（11）— `stats.stock.derived[].unit`

`Count`→`count` · `Hp`→`hp` · `DamagePerMinute`→`hp/min` · `Meters`→`m` · `Seconds`→`s` · `FiresPerMinute`→`fires/min` · `TorpedoesPerMinute`→`torpedoes/min` · `Percent`→`%` · `Ratio`→`ratio` · `DamagePerSecond`→`hp/s` · `Km`→`km`（`DerivedUnit.wire()`）。

### 6.4 `view.ViewFormat`（17）— `view.rows[].format`

`int`, `dec0`, `dec1`, `dec2`, `km1`, `km2`, `sec1`, `sec2`, `kn0`, `kn1`, `m0`, `mm0`, `pct0`, `pct1`, `ratio`, `bool`, `raw`（规则见 §3.5）。

### 6.5 引擎词表（已定义，尚未接入输出）

- `ttx.Unit`（18）：`Hp`、`HpPerMinute`、`HpPerSecond`、`FiresPerMinute`、`TorpedoesPerMinute`、`Knots`、`Seconds`、`Meters`、`MetersPerSecond`、`Km`、`Millimeters`、`Percent`、`DegreesPerSecond`、`Degrees`、`Count`、`Ratio`、`DiveCapacityPerSecond`、`Flag`；各有 `wire()`（如 `hp/min`、`percent 0-100`）与 `suffix()`（如 ` hp/min`、`%`）。`ViewBuilder` 生成 `unit` 时用它做词表（当前未接入）。
- `ttx.Direction`（2）：`HIGHER`（`higher`）/ `LOWER`（`lower`），「越大越好 / 越小越好」的内部方向；当前未接入输出（`View.Row.positive` 已直接是 bool）。

---

## 7. 契约自检（`compile.ContractCheck`，已实现）

`ShipDataCompiler.compile` 在**提交 `manifest.json` 之前**执行；任何一项失败 → `ShipDataException(Kind.COMPILE)`，staging 丢弃、不写 manifest、旧产物保持可读：

1. **文本规则**：遍历已知文本字段路径（`name` / `description` / `title` / `nextShips[].name` / …），必须为非空字符串（原始 IDS key，**不得以 `@` 开头**）；非文本字段（`key` / `icon` / 枚举 / `labelKey` / `titleKey`）也不得以 `@` 开头。
2. **`view` 合规**：行只含 `key` / `labelKey` / `labelArgs` / `value` / `format` / `unit` / `positive`，无 `path` / `formula` / `uses`；`format` ∈ `ViewFormat`；`value` 与 `format` 类型相符（`raw` 可 string、`bool` 为 boolean、其余数值）；同 block 内 `key` 唯一；`labelKey` 非 `@`；选项 / 公式引用到的 modifier 名都能在 `modifier-meta.modifiers` 中找到（未登记名只进 `unknownModifiers`，不写 meta）。
3. **枚举闭合**：`stats.stock.rows[].stat` ∈ `TtxStat`；`derived[].stat` ∈ `DerivedStat`；`derived[].unit` ∈ `DerivedUnit`；同一 `(stat, qualifier, unit, consumable)` 不重复。
4. **数值 / 空值**：无 `NaN` / `Infinity`；JSON 无 `null`（= 缺字段）；`row.value` 存在；`derived[].unit` 存在。
5. **引用完整**：`manifest.meta` 列出的每个路径文件都存在；`ships-index` 每个 `id` 都有 `ships/<id>.json`（全量时）；`tech-tree.next` 的 id 都在索引里；`skill-grid` 的 cell key 都在 `equipment.skills[].key` 里；`manifest.counts` 与文件数 / 告警数一致；`warnings` 长度 ≤ 50 且 `counts.warnings` 是总数。
6. **型号与弹药**（§3.8）：`variants` 的 key 与 `modules` 对得上、`top` 在选项里、最高配置的主炮 / 射控 / 船体能凑成一套、引用的弹药都在 `ammo` 里。
7. **审计汇总**：`unknownModifiers` / `unknownEntityTypes` / `stockFallbacks` / `missingComponents` 与报告一致（未知 modifier 不失败，只告警）。

**现状**：以上规则已由 `compile.ContractCheck` 实现，`ShipDataCompiler.compile` 在提交 manifest 前执行；负面用例见 `ContractCheckTest`。

---

## 8. TS 契约草案与字段对齐（`shipdata-contract.d.ts`）

- 类型声明：[shipdata-contract.d.ts](./shipdata-contract.d.ts)（仅类型声明，无运行时代码）。
- 约定：TS 的 `?` = 产物中可能省略（= Java null + `@JsonInclude(NON_NULL)`）；**缺失一律省略，不输出 null**。`schema: 1` 是字面量类型。
- 命名对应（容易混的地方）：

| Java（本文件） | TS 草案 |
|---|---|
| `ShipVo.Blueprint` / `ttx.ShipStats` | `ShipBlueprint` |
| `ShipVo.Stats` | `ShipStats`（⚠ TS 的 `ShipStats` 是 `{stock?}` 容器，不是 Java 的 `ttx.ShipStats`） |
| `ShipVo.Stock` | `ShipStockStats` |
| `ShipVo.StatRow` / `ShipVo.DerivedRow` | `StockStatRow` / `StockDerivedRow` |
| `ShipVo.Modules` / `Slot` / `Option` | `ShipModules` / `ModuleSlot` / `ModuleOption` |
| `View` / `View.Section` / `Block` / `Row` | `View` / `ViewSection` / `ViewBlock` / `ViewRow` |
| `TtxStat` / `DerivedStat` / `DerivedUnit` / `ViewFormat` | 同名 union（已核对：81 / 51 / 11 / 17 项，顺序与 Java 一致） |
| `Manifest` 嵌套 | `ManifestSource` / `ManifestCounts` / `ManifestMeta` / `ManifestReport` |
| `emit.*Table` | 同名 `*Table` |

- 已知小漂移（**以 Java record 为准**）：`Modernization.triggers` 在 TS 写成 `Trigger[] | null`，但 Java record 是 `List<Trigger>` + `NON_NULL`：null 会**省略**而不是输出 `null`（TS 应为 `triggers?: Trigger[]`）。`view` 的 `titleKey` / `labelArgs` / `unit` / `positive` 同理按 `?` 处理。

---

## 9. 版本与兼容

> **总则（2026-12-23 明确）：本项目不考虑版本兼容性 —— 只向前兼容，不考虑向后兼容。**

- **向前兼容（唯一承诺）**：产物与契约只保证与**本次编译所用的那一份 GameParams** 自洽（当前快照 15.10.0.0.13533378）。GameParams 更新 → 重新编译、重新生成 golden 即可；新代码只面对「新数据 + 新契约」。
- **不向后兼容**：不为旧版 `out/` / 旧版字段 / 旧版枚举 / 旧版 `schema` 保留读入分支或兼容 shim；契约字段、枚举、`view`、`schema` 随版本直接改，旧产物不保证可被新代码 / 新前端消费（旧客户端请重新拉取新 out）。
- **不做多版本共存**：`CompileOptions.version` 只是 manifest 标签（+ 少量版本阈值表，如 skill-grid）；`manifest.source.sha256` 只证同源，不做跨版本迁移。
- **golden 绑定快照**：`src/test/resources/golden/*` 是 15.10 的快照、不是跨版本规范；换版本直接重新生成覆盖（08 §3.2），不保留旧 golden 的兼容分支。
