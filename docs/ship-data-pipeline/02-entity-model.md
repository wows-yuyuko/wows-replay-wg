# 02 · 实体模型：从 `Param` 到 `Ship`（Java 设计）

> 归属：`wows-replay-wg-shipdata` 的 `model/` 与 `gameparams/`（`ParamType`、`RawParamMapper`、`GameParamsIndex`）· 状态：**P1 ✅ 已实现**
> 全库进度：**P0 ✅ / P1 ✅ / P2 ✅ / P3 ✅ / P4 ✅ / P5 ✅**（145 单测 / 24 测试类 / 8 船 golden + 1246 船全量 golden）· **P6 ⬜**（详见 09 §11 收尾状态）
> 本文以 **Java 侧模型**为主线；`wows-toolkit` 只是参考实现（不是规范），对照集中在文末「附录 A」。
> 解码层见 [01-gameparams-decoder.md](./01-gameparams-decoder.md)，卡面引擎见 [03-ttx-engine.md](./03-ttx-engine.md)，与参考实现的差异取舍见 [10-our-design.md](./10-our-design.md)。

---

## 0. 范围与分层

`wows-replay-wg-shipdata` 作为依赖库被其他项目引入。实体层接收解码产物（基础字典 `Map<String,Object>`），产出：

- `GameParamsIndex`：**全部实体**的统一外壳 `Param`，按 id / index / 名字查询 + 类型审计；
- `Ship`：`ParamType.SHIP` 的强类型视图（15.10 共 1,246 艘）——外壳 + 5 槽升级模型 + 组件名解析；
- `ComponentUnit`：组件名 → 原始字段表的按需视图（P1 不解释字段）。

```
baseDict ──RawParamMapper.toParam──▶ Param（全部实体，统一外壳）
                                        │
                              GameParamsIndex（byId / byIndex / byName + typeCounts）
                                        │
                            ShipMapper.toShip（仅 ParamType.SHIP）
                                        ▼
   Ship{ 外壳, ShipUpgradeInfo{UpgradeSlot*{UpgradeOption*}}, fields, components: ComponentUnit* }
                                        │
                         ttx.ComponentsFactory.build（P2，按需快照）
                                        ▼
                              ttx.Components → 03 的 factories / Orchestrator
```

**已实现 vs 未开始**

| 部分 | 状态 | 说明 |
|---|---|---|
| `Param`、`ParamType`、`RawParamMapper`、`GameParamsIndex` | P1 ✅ | 全部实体统一外壳 + 索引 + 类型审计 |
| `Fields` | P1 ✅ | 类型化取值 + warnings |
| `Ship` / `ShipUpgradeInfo` / `UpgradeSlot` / `UpgradeOption` / `ComponentUnit` / `ShipMapper` | P1 ✅ | 1,246 艘 Ship 全部映射；真实样本锚点见 §5 |
| `IdsKeys` | P1 ✅ | IDS key 规则实现（原始值，不带 `@`）+ 单测；P3 的 `OptionExtractor` 已用于选项表文本；ShipVo 文本拼装 / 契约自检属 P4 |
| `ttx.ComponentsFactory`（P2 边界） | P2 ✅ | 由 `Ship` 构建 typed `ttx.Components`；规则见 03 §2 |
| 其他实体（Modernization / Crew / Ability / Exterior / Aircraft）的强类型映射与产物 | P3 ✅ / P5 ✅ | P3 的 `OptionExtractor` 已从 `Param.fields()` 读取 Modernization / Crew / Exterior 并产出 equipment / signals / talents / commanders + skill-grid / tech-tree（未加 model 强类型）；P5 完成 consumables / 机组 / 防空（`ttx.ConsumablesBuilder`、`aircraft.AircraftDetails`、`ttx.AntiAirDefense`）|
| 产物写出（emit / view）与文本接入 | P4 ✅ | `compile/` + `view/` + `api.ShipDataCompiler`（P4 已落地；收尾 145 tests）|

**设计原则**：① 缺省即 `null`（`Double` / `Integer` / `Long` / `String` 可空，不造 0 / NaN）；② 字段读取失败进 warnings，不抛异常中断整船；③ 只有 Ship 家族建强类型，其余实体保持 `Param` + 按需 `Fields`（版本字段漂移不会大面积破编译）；④ record 值对象，集合做防御性复制。

---

## 1. `Param`：统一实体外壳

```java
public record Param(long id, String index, String name, ParamType type,
                    String species, String nation, Map<String, Object> fields) {}
```

由 `RawParamMapper.toParam(entityKey, raw, fields)` 从原始实体构造：

| 字段 | 来源 |
|---|---|
| `id` | `fields.l64(m, "id", 0L)`（缺省 0） |
| `index` | `fields.str(m, "index", entityKey)`（缺省实体键） |
| `name` | `fields.str(m, "name", entityKey)`（缺省实体键） |
| `type` | `ParamType.fromTypeInfo(typeinfo.type)`；未知 / null → `OTHER` |
| `species` / `nation` | `typeinfo.species` / `typeinfo.nation`（可空） |
| `fields` | 除 `NOISE_FIELDS` 外的全部顶层字段浅拷贝（`LinkedHashMap`，保序） |

- `raw` 必须是 dict（`Map` 或 `RawObject`，经 `Fields.asMap` 统一）；否则 `GameParamsFormatException("实体不是 dict: " + entityKey)`（checked）。
- **噪声字段**（所有实体统一剔除，`RawParamMapper.NOISE_FIELDS`）：`Cameras`、`DockCamera`、`UnderwaterCamera`、`damageDistribution`、`salvoParams`。
- `rawTypeName(raw)`：不告警地取 `typeinfo.type` 原文，供审计。
- 实测 `PZSC719_Tianjin`：id 3540956368、index `PZSC719`、name `PZSC719_Tianjin`、type `SHIP`、species `Cruiser`、nation `Pan_Asia`；`fields` 不含 3 个 Camera 键，含 `ShipUpgradeInfo`、`A_Hull`。
- `fields` 是原始值树（嵌套仍可能是 `RawObject` / `Tuple` / List / Map）；读字段一律走 `Fields`（§2）。

### 1.1 `ParamType`

| 常量 | `typeinfo.type` 原文 | 现状 |
|---|---|---|
| `SHIP` | `Ship` | P1：`ShipMapper` |
| `UNIT` | `Unit` | 组件来源；P1 随 `Ship.components` 解析 |
| `GUN` | `Gun` | P2：`ComponentsFactory` 从 `A_Artillery` / `A_ATBA` 的 `HP_*` 硬点读，不单独走 `Param` |
| `PROJECTILE` | `Projectile` | P2：`ttx.Projectile.of(Param)`（§6） |
| `AIRCRAFT` | `Aircraft` | P5 ✅（`aircraft.AircraftDetails`：机组 / 空袭 / 深弹） |
| `ABILITY` | `Ability` | P5 ✅（`ttx.ConsumablesBuilder`） |
| `MODERNIZATION` | `Modernization` | P3 ✅（equipment；`OptionExtractor` 从 `Param.fields()` 读） |
| `CREW` | `Crew` | P3 ✅（commanders / talents / skills） |
| `EXTERIOR` | `Exterior` | P3 ✅（signals） |
| `OTHER` | 其他全部 / null | 仅保留 `Param` + 计数审计 |

`ParamType.fromTypeInfo(String)` 按上表 switch，其余 → `OTHER`；`typeInfoName()` 返回原文（`OTHER` 为 null）。15.10 的 24,496 个实体中，上表 9 个具体类型共 18,752 个，剩余 5,744 个归 `OTHER`（16 种原文类型：Achievement、BattleCard、Collection、Director、DogTag、Radar、Finder、Catapult 等，明细见 01 §5.1）。**不静默丢**：`GameParamsIndex.unmappedTypeCounts()` 给出每种原文类型的计数。

> 只有 `ParamType.SHIP` 有强类型模型；`Gun` / `Unit` 等虽然枚举已定义，P1 不把它们单独映射成类，`Param` 仍是它们的通用载体。

---

## 2. `Fields`：字段读取与告警

```java
var warns = new ArrayList<String>();
var f = new Fields(warns);            // new Fields() 则不收集（丢弃）
String s = f.str(m, "name");          // 缺失 → null；类型不符 → 告警 + null
double x = f.f64(m, "health", 0.0);   // 带默认值
```

| 方法 | 返回 | 类型不符时 |
|---|---|---|
| `map(m, key)` | `Map<String,Object>` / null | 告警，null |
| `list(m, key)` | `List<Object>` / null | 告警，null |
| `strList(m, key)` | `List<String>`（**永不 null**，缺省 `List.of()`） | 非 list → 告警；元素非 String → 跳过并告警一次 |
| `str(m, key)` / `str(m, key, def)` | `String` / null / def | 告警，null（→ def） |
| `l64(m, key)` / `l64(m, key, def)`、`i32(...)` | `Long` / `long` / `Integer` / `int` | 告警，null（→ def） |
| `f64(m, key)` / `f64(m, key, def)` | `Double` / `double` | 告警，null（→ def） |
| `boolObj(m, key)` / `bool(m, key, def)` | `Boolean` / `boolean` | 告警，null（→ def） |
| `warn(String)` / `warningsCount()` / `firstWarnings(n)` | — | 追加自定义告警 / 计数 / 前 n 条 |

- **`RawObject` 与 `Map` 统一当 dict；`Tuple` 与 `List` 统一当 list**（`Fields.asMap` / `asList`）。内嵌 `GPData` 与字典在取值层无区别。
- **缺失键不算错**：`m.get(key) == null` 直接返回 null / 默认值，**不告警**。只有「有值但类型不符」才告警。
- 告警文案（固定格式）：`字段 '<key>' 类型不符：期望 <expected>，实际 <typeName>`；`strList` 的元素告警 key 是 `<key>[]`。`expected` 取值 `dict` / `list/tuple` / `str` / `number` / `bool`；`typeName` 为 `None` / `dict` / `list` / `tuple` / `<GPData>` / 类简单名。
- 数值宽松：任何 `Number` 都可读成 `long` / `double`（`numBarrels` 在鱼雷是 Double、主炮是 int 都能读）；`bool` 只认 `Boolean`。
- **告警是否保留取决于构造**：`new Fields()` 丢弃全部告警；需要审计的调用方必须传 `List<String>`。`GameParamsIndex.build(base, warnings)` 内部建 `Fields(warnings)`；`ShipMapper.toShip(param, index, fields)` 用调用方的 `Fields`；`ComponentsFactory.build(ship, warnings)` 传 list 才收集。
- 约定：读取层永不因类型不符抛异常；单个坏字段只影响该值（null）和一条告警。

---

## 3. `GameParamsIndex`：三张表 + 审计

```java
GameParamsIndex index = GameParamsIndex.build(baseDict, warnings);  // throws GameParamsFormatException
index.byId(3540956368L); index.byIndex("PZSC719"); index.byName("PZSC719_Tianjin");
index.size(); index.all(); index.typeCounts(); index.unmappedTypeCounts();
```

- `build`：按 `baseDict` 插入序遍历，`RawParamMapper.toParam(...)`，然后：
  - `byId.put(param.id(), param)`、`byIndex.put(param.index(), param)`、`byName.put(entityKey, param)`；
  - 若 `entityKey != param.name()` → `byName.putIfAbsent(param.name(), param)`（两个名字都能查）；
  - `typeCounts`：`typeinfo.type` 原文（null → `"(none)"`）→ 计数，`TreeMap`（升序、确定性）；
  - `unmappedTypeCounts`：仅 `ParamType.OTHER` 的原文 → 计数，`TreeMap`。
- 三张表是普通 `LinkedHashMap`；`all()` = `byName.values()`；`size()` = `byName.size()`。按只读使用。
- **实测 15.10**（本轮实跑）：`base=24,496`、`all=24,496`、`size=24,496`；`byId` 无重复（`dupId=0`）、`byIndex` 无重复；**entityKey 与 `name` 全部相同（`nameDiff=0`）**；`index != entityKey` 的有 23,547（index 是短码 `PZSC719`，name 是实体键 `PZSC719_Tianjin` —— 两张表不能互相替代）；`typeCounts` 合计 24,496、`unmappedTypeCounts` 合计 5,744；`build` 之后 `warnings` 为空。
- 边界 / 风险：
  - `size()` / `all()` 走 `byName`。若未来版本出现 `name != entityKey`，`byName` 会多出别名，`all()` 可能把同一个 `Param` 返回两次（15.10 `nameDiff=0`，无此情况）。
  - 缺 `id` 时默认 0，多个缺 id 实体会在 `byId` 互相覆盖；15.10 无重复 id。需要时可自行审计 `byId`。
  - `byIndex` / `byName` 同 key 后写覆盖先写（dict 键唯一，正常不会发生）。

---

## 4. `Ship` 与 `ShipMapper`

```java
public record Ship(long id, String index, String name, String species, String nation,
                   int tier, String group, boolean isPaperShip, String originShipName,
                   ShipUpgradeInfo upgradeInfo, Map<String, Object> fields,
                   Map<String, ComponentUnit> components) {
    public ComponentUnit component(String name);
    public UpgradeSlot slot(String slotName);
}
```

- 从 `Param` 复制 `id / index / name / species / nation`；compact constructor 对 `fields` / `components` 做防御性复制（`unmodifiableMap(new LinkedHashMap<>(...))`，null → `Map.of()`）。
- 其余外壳字段来自 Ship 字段：`level` → `tier`（缺省 0）、`group`、`isPaperShip`（缺省 false）、`originShipName`（空串归一为 null）。
- **nation 取 `typeinfo.nation`**：Ship 顶层 `nation` 字段在 15.10 是 null。
- `component(name)`：按组件名查 `components`（null = 没解析到）；`slot(slotName)` 是 `upgradeInfo.slot(name)` 的便捷入口。

`ShipMapper.toShip(Param param, GameParamsIndex index, Fields fields)`：

1. `param.type() != SHIP` → `IllegalArgumentException("not a Ship param: …")`（调用方传错）。
2. 读外壳字段（上）；`species` / `nation` 用 `Param` 上的值。
3. `parseUpgradeInfo(param.name(), param.fields(), fields)` → `ShipUpgradeInfo`（§5）。
4. 收集组件名：遍历 5 个槽位的**所有** `UpgradeOption.components().values()`（保序、`LinkedHashSet` 去重）→ 本船所有被槽位引用到的组件名。
5. 对每个名字 `resolveComponent(name, shipFields, index)`：
   - `shipFields.get(name)` 是 **String** → 当作引用，`index.byName(ref)` 取独立 `Unit` 的字段 → `ComponentUnit.of(name, unit.fields())`；引用的名字查不到 → 返回 null（**不再**回退 byName(name)）；
   - 否则 `ComponentUnit.of(name, raw)`（内嵌 `RawObject` / `Map`，15.10 的常见形态）；
   - 若 `raw` 不是 dict（含缺失）→ `index.byName(name)` 回退一次（组件是独立 `Unit` 实体时）；
   - 仍无 → 记 `missingComponent: <shipName> 引用不存在的组件 <name>`，不加入 `components`。
6. 返回 `Ship`，`fields` 即 `Param.fields()`（已剔噪声）。

- 实测 `PASD013_Gearing_1945` 的 `components.keySet()`：`A_AirDefense, A_Hull, A_Artillery, A_Torpedoes, B_Torpedoes, A_Directors, A_Radars, A_DepthChargeGuns, A_Engine, A_FireControl` —— `components` 含「所有槽位 components 列表里出现的名字」（不只 5 个主槽，还含 airDefense / directors / radars / depthCharges 等）。`Ship.fields()` 里仍保留 `ShipAbilities`、`Specials` 等未进入 `components` 的字段，供 P5 读取。
- **组件名是数据驱动的，不能硬编码**：Bogue 的引擎组件叫 `EngineDefault`（不是 `A_Engine`）；`A_Hull` / `B_Hull` 由升级项决定。组件一律从 `UpgradeOption.components()` 的名字取。
- 无缓存：每次 `toShip` 现算；全量 1,246 艘映射约 0.12 s（10 §5）。

---

## 5. 升级模型：`ShipUpgradeInfo` / `UpgradeSlot` / `UpgradeOption`

```java
public record ShipUpgradeInfo(List<UpgradeSlot> slots, Long costXp, Long costGold, Long costCr,
                              String requiredShip, List<String> nextShips) {
    static final List<String> SLOT_ORDER = ["hull","engine","artillery","torpedoes","fireControl"];
    static final Map<String,String> UC_TYPE_TO_SLOT = {_Hull→hull, _Engine→engine, _Artillery→artillery,
                                                       _Torpedoes→torpedoes, _Suo→fireControl};
}
public record UpgradeSlot(String slot, String baseline, List<UpgradeOption> options) {}
public record UpgradeOption(String key, String ucType, String prev, List<String> nextShips,
                            Map<String, List<String>> components) {}
```

**槽位与 `ucType`**（`UC_TYPE_TO_SLOT`）：

| `ucType` | 槽位 | 说明 |
|---|---|---|
| `_Hull` | `hull` | 船体；该选项的 `components.atba` 同时决定副炮归属（atba 不单独成槽） |
| `_Engine` | `engine` | 引擎 |
| `_Artillery` | `artillery` | 主炮组 |
| `_Torpedoes` | `torpedoes` | 鱼雷 |
| `_Suo` | `fireControl` | 火控（射程 / σ 系数） |
| 其他（`_Fighter` 等机队 / 特殊类型） | — | 不进 5 槽模型；但其 `nextShips` 仍并入 `ShipUpgradeInfo.nextShips` |

**`ShipMapper.parseUpgradeInfo` 的规则**（实现即规范）：

1. `Ship` 没有 `ShipUpgradeInfo` → 返回空 `ShipUpgradeInfo`（`slots=[]`、cost 全 null、`requiredShip=null`、`nextShips=[]`），不抛异常；若值存在但不是 dict，`Fields` 记一条类型告警后同样返回空模型。
2. 读顶层 `costXP` → `costXp`、`costGold` → `costGold`、`costCR` → `costCr`（`Long`，可空）、`requiredShip`（空串 → null）。
3. 遍历 `ShipUpgradeInfo` 的条目（保持 dict 原序）：
   - 值不是 dict（`costXP` 等标量 / 数组项）→ 跳过；
   - `ucType` 读不到 → 跳过；
   - 先读该条目的 `nextShips`（`strList`）并并入全局 `TreeSet` **（即使 ucType 不在 5 槽里）**；
   - `ucType` 不在 `UC_TYPE_TO_SLOT` → 跳过；
   - `prev` = `str(up, "prev", "")`（缺失 / 非字符串 → `""`）；
   - `components` = dict：每个键 → `strList`（键原样保留：`hull`、`atba`、`airDefense`、`directors`、`radars`、`depthCharges`、`pinger`、`finders`、`airSupport`… 都可能出现）；
   - 生成 `UpgradeOption(key=条目键, ucType, prev, nextShips, components)`。
4. 按 `SLOT_ORDER` 逐槽处理原始选项（**只保留有数据的槽**）：
   - `baseline` = 原序中**第一个** `prev.isEmpty()` 的选项；
   - 若一个都没有 → 取第一项并记 `stockFallback: <ship> 槽位 <slot> 无 prev=='' 的项，取 <key>`；
   - `options` = `orderChain(raw, baseline)`：从 baseline 出发，反复取「`prev == 当前.key` 的第一个未用候选」，链走完把剩余项按原序补尾（`used` 集合防环；多分支时只沿第一个后继走）；
   - `UpgradeSlot(slot, baseline.key(), options)`。
5. `nextShips` = 所有对象条目 `nextShips` 的并集，**排序去重**（`TreeSet`），值是船内部名（不是 id），如 `PASD111_Joshua_Humphreys`。
6. `ShipUpgradeInfo.slot(name)` 线性查；没有该槽 → `null`。`UpgradeSlot.baselineOption()` 按 `baseline` key 找选项；`optionKeys()` 返回 key 列表；`UpgradeOption.componentNames(slotKey)` 缺省 `List.of()`。

**不变量与实测锚点**

- **stock 由 `prev == ""` 决定，不看名字**：Gearing 鱼雷槽 `baseline=PAUT902_D10_NEW_STOCK`，`options=[PAUT902_D10_NEW_STOCK, PAUT901_D10_TORP_STOCK]`（`A_Torpedoes` → `B_Torpedoes`）；名字带 `_STOCK` 的 `PAUT901…` 不是 stock。hull baseline `PAUH911_Gearing_1945`。
- `PZSC719_Tianjin`：槽位 `[hull, engine, artillery, fireControl]`（无 torpedoes → `slot("torpedoes")==null`）；baseline 依次 `PZUH819_HULL_TIANJIN` / `PZUE819_ENG_TIANJIN` / `PZUA819_ART_TIANJIN` / `PZUS819_SUO_TIANJIN`；`costXp=0`、`costGold=18000`、`costCr=0`；hull 选项 `components.hull=[A_Hull]`、`artillery=[A_Artillery]`、`atba=[A_ATBA]`；`A_Hull.health=50500.0`、`A_Artillery.sigmaCount=2.05`、`A_FireControl.maxDistCoef=1.0`。
- `PASA002_Bogue_1942`（航母）：槽位 `[hull, engine]`；hull 选项 `[PAUH431_Bogue_1942, PAUH432_Bogue_1943]`；A 档 `hull=[A_Hull]`、`atba=[A_ATBA]`，B 档 `hull=[B_Hull]`、`atba=[B_ATBA]`；`A_Hull`、`B_Hull`、`B_ATBA` 都在 `components`。
- `B_Hull` 多档样本：`PASA002_Bogue_1942`、`PWSD907_Pirate_Grom`、`PGSD105_T_22`；金样本用 Nagato：hull 选项 `PJUH611_Nagato_1941`（A_Hull）→ `PJUH612_Nagato_1944`（B_Hull）。
- `UpgradeOption.components` 的观察键：`hull / engine / artillery / atba / torpedoes / airDefense / airSupport / fireControl / depthCharges / pinger / finders / directors / radars / airArmament / visualCustomizations / specials / abilities / innateSkills …`（版本间可能增减，读取时按 key 取、缺省空）。

---

## 6. `ComponentUnit` 与 P2 边界：`ttx.ComponentsFactory`

**P1 交出的组件是「命名的原始字段表」**：

```java
public record ComponentUnit(String name, Map<String, Object> fields) {
    public static ComponentUnit of(String name, Object raw); // Fields.asMap(raw) == null → null
}
```

- 不解释字段、不做单位换算、不建 `Hull` / `Gun` 类型 —— 纯视图。名字就是 `UpgradeOption.components()` 里的组件名（`A_Hull`、`B_Hull`、`A_Artillery`、`EngineDefault`…）。
- `Ship.components` 只包含被 5 槽升级项引用的名字；组件本体若为字符串引用，已解析为独立 `Unit` 的字段（§4）。

**P2 起：`ttx.ComponentsFactory.build(Ship[, warnings])` → `ttx.Components`** 是实体模型到卡面引擎的**唯一桥**。`Components`（在 `ttx/`，字段表见 03 §2）只留卡面要用的值：不挂到 `Param` 上、不随 `Ship` 持久化、每次按需 build（不缓存；实测 1,246 船 0.16 s）。规则详见 03 §2.1，这里只列边界：

| `Components` 表 | key | 从 `Ship` 的哪里来 |
|---|---|---|
| `hulls` | hull 升级项 key | hull 选项 `components["hull"][0]` → `Ship.component(name)` → `Hull` 字段 |
| `secondaries` | **hull 升级项 key** | hull 选项 `components["atba"][0]` → `Secondaries`（`maxDist`、`sigmaCount`、`HP_*GS_*`）；无 GS 硬点则不入表 |
| `engines` | engine 升级项 key | `components["engine"][0]` → `speedCoef` |
| `artillery` | artillery 升级项 key | `components["artillery"][0]` → `maxDist`、`sigmaCount`、`HP_*GM_*` 硬点；无 GM 硬点则不入表 |
| `torpedoes` | torpedoes 升级项 key | `components["torpedoes"][0]` → `HP_*GT_*` 发射器；空则不入表 |
| `fireControls` | fireControl 升级项 key | `components["fireControl"][0]` → `maxDistCoef` + `sigmaCountCoef`（缺省 1.0）；无 `maxDistCoef` 不入表 |

边界上的关键约定：

- 每个槽位 / 选项的组件列表**只取第一个名字**（`firstComponent(option, key)`）；例外是主炮和鱼雷：它们的列表是「每种船体一个」，取选中船体挂的那个（`ComponentResolution.componentOnHull`，09 §10.18）。没有该键 → 不入表、不告警；有名字但 `ship.component(name) == null` → `missingComponent: <kind> component '<name>' (upgrade <key>) not found` 告警（`build(ship, warnings)` 传了 list 才收）。
- 硬点：`HP_<nation><kind>_<idx>`，`kind ∈ {GM, GS, GT}`（任意国别字母）；`ComponentsFactory.isMainGunHardpoint / isSecondaryGunHardpoint / isTorpedoHardpoint`；同类硬点**按 key 字典序**遍历（结果与 map 实现无关）。Gun 字段、`hasTraverse`（`horizSector` 可读出恰好 2 个数值）、`floodProb`（由 `floodNodes[0][0]` 推导，**原始没有 `floodProb` 键**）等见 03 §2.1。
- P2 从 `Ship` 读的原始字段（卡面用到的）：Hull 的 `health / maxSpeed / speedCoef / turningRadius / rudderTime / visibility* / floodNodes / burnNodes / armor / SubmarineBattery / maxBuoyancyLevel / buoyancyStates / buoyancyRudderTime / maxBuoyancySpeed`；Gun / Artillery 的 `shotDelay / rotationSpeed / numBarrels / barrelDiameter / ammoSwitchCoeff / 散布七字段 / ammoList / armor / horizSector / maxDist / sigmaCount`；Engine 的 `speedCoef`；FireControl 的 `maxDistCoef / sigmaCountCoef`。**P2 不读 AA / 机组 / 消耗品**（P5）。
- `Ship` 上的其它字段（`ShipAbilities`、`Specials`、`A_AirDefense` 等）P2 不解析：`components` 里可能有对应的 `ComponentUnit`（若被某选项 components 引用），但 `ComponentsFactory` 不读，留给 P5。
- P2 还有一个**直接读 `Param`** 的例外：`ttx.Projectile.of(Param)` —— `ArtilleryFactory` / `SecondariesFactory` / `TorpedoesFactory` 用 `index.byName(ammoName)` 拿到 `Param` 再 `Projectile.of(param)`（要求 `ParamType.PROJECTILE`）。**没有** `model.Projectile` 映射器；P1 也不建 `Gun` / `Unit` 强类型模型。
- 单位：P1 / P2 的 `ComponentUnit`、`Components` 仍是**原始游戏单位**（BigWorld 单位、秒、mm、kn…），不换算、不叠 modifier；换算与公式在 factories / `ShipStats` 层做一次（03）。`ttx.Unit` 只是单位标记枚举（`wire()` / `suffix()`）。

---

## 7. 单位与 IDS 规则

### 7.1 单位

- 实体层保留原始数值（`maxDist` 是 BigWorld 单位、`barrelDiameter` 是米、`burnNodes` 三元组 `[概率, 每秒伤害, 持续秒]`…）。**换算只在卡面层做一次**；`ShipStats` / `DerivedRow` 输出标准单位（km、s、mm、hp…）。例：散布用 `BW_TO_METERS=30`，鱼雷射程 `maxDist × 30 / 1000`（03 §3）。
- 数值统一 `double`（不是 `float`）；可空值 `Double` / `Integer` 表示缺省；**不做 newtype 包装**，单位靠字段名 / 注释 + 单位枚举表达。
- `ttx.Unit`（18 个，`wire()` / `suffix()`）：`Hp`、`HpPerMinute`、`HpPerSecond`、`FiresPerMinute`、`TorpedoesPerMinute`、`Knots`、`Seconds`、`Meters`、`MetersPerSecond`、`Km`、`Millimeters`、`Percent`（0–100）、`DegreesPerSecond`、`Degrees`、`Count`、`Ratio`、`DiveCapacityPerSecond`、`Flag`。`derived.DerivedUnit`（11）同理；`Unit` 是 P0 契约枚举，供 P4 的 view / derived 行标注单位。
- 输出契约里的单位口径见 05；P2 的 `ShipStats` 字段单位见 03 §1。

### 7.2 IDS key：`model.IdsKeys`

后端不读语言包；文本字段统一输出**原始 IDS key**（不带 `@` 前缀），由前端查字典（05 §4）。规则集中在 `IdsKeys`（静态纯函数，不做存在性校验）：

| 对象 | 方法 | 规则 / 例子 |
|---|---|---|
| 舰船 | `ship(index)` | `IDS_<index>` → `IDS_PZSC719` |
| 组件 / 模块 | `unit(name)` | `IDS_<UPPER(name)>` → `IDS_PZUH819_HULL_TIANJIN` |
| 升级品 | `modernizationName(name)` / `modernizationDesc(name)` | `IDS_TITLE_<UPPER>` / `IDS_DESC_<UPPER>` → `IDS_TITLE_PCM086_AUTONOMY_MOD_II` / `IDS_DESC_PCM086_AUTONOMY_MOD_II` |
| 消耗品 | `consumableName(name)` / `consumableDesc(name)` | `IDS_DOCK_CONSUME_TITLE_<UPPER>` / `IDS_DOCK_CONSUME_DESCRIPTION_<UPPER>` → `IDS_DOCK_CONSUME_TITLE_PCY001` / `…_DESCRIPTION_PCY001` |
| 技能 | `skillName(name)` / `skillDesc(name)`；`skillNameAlt` / `skillDescAlt` | `IDS_SKILL_<UPPER_SNAKE>` / `IDS_SKILL_DESC_<UPPER_SNAKE>` → `IDS_SKILL_HE_FIRE_PROBABILITY`；旧拼写 `IDS_SKILL_<UPPER>`（`IDS_SKILL_HEFIREPROBABILITY`，前端 fallback） |
| 舰长 | `commander(person)` | `IDS_<UPPER(person)>` |
| 天赋 | `talent(key)` | `IDS_TALENT_<UPPER(key)>` |
| 信号旗 / 外观 | `exteriorName(name)` / `exteriorDesc(name)` | `IDS_<UPPER(name)>` / `IDS_<UPPER(name)>_DESCRIPTION` |

- `upperSnake(name)`：CamelCase → `UPPER_SNAKE`。分隔符 `_` / `-` / 空格 → 一个 `_`（不重复）；大写字母若「前一个字符是小写字母或数字」或「后一个字符是小写」则前插 `_`；结果全大写。例：`HeFireProbability` → `HE_FIRE_PROBABILITY`、`AaDamageConstantBonus` → `AA_DAMAGE_CONSTANT_BONUS`。`upper` 用 `Locale.ROOT`。
- **状态**：P1 ✅ 已实现并有单测（`FieldsAndIdsKeysTest.idsKeysFollowDocRules`）；P3 的 `OptionExtractor` 已用于选项表（modernization / skill / signal / talent / commander）文本；ShipVo 的文本拼装 / 契约自检仍属 P4。没有语言包校验 —— P4 写产物时按 05 §4 的字段表调用这些方法。
- 约定（P4）：实体若自带 IDS 键（如 `Exterior.title`），保留原键直接输出（**不加 `@`**）；非游戏文本（图标路径、枚举、内部 key）同样不带 `@`。

---

## 8. 容错、告警与边界

**告警（非致命）** —— 字符串集中：

| 来源 | 触发 | 文案 |
|---|---|---|
| `Fields` | 字段有值但类型不符 | `字段 '<key>' 类型不符：期望 <expected>，实际 <type>` |
| `Fields.strList` | 列表元素非 String | `字段 '<key>[]' 类型不符：期望 str，实际 <type>` |
| `ShipMapper` | 槽位无 `prev==""` | `stockFallback: <ship> 槽位 <slot> 无 prev=='' 的项，取 <key>` |
| `ShipMapper` | 组件名解析不到 | `missingComponent: <ship> 引用不存在的组件 <name>` |
| `ComponentsFactory` | 组件表里缺组件 | `missingComponent: <kind> component '<name>' (upgrade <key>) not found` |

**不致命**：`typeinfo.type` 未知 → `OTHER` + `unmappedTypeCounts`；缺字段 → null / 默认值，不告警；槽位缺失 → `slot()==null`；`ShipUpgradeInfo` 缺失 → 空模型；非 5 槽 ucType → 跳过（不算错）；组件缺失 → 跳过 + 告警；无 stock → 取第一项 + 告警。

**致命**：实体不是 dict → `GameParamsFormatException`（`RawParamMapper.toParam`）；实体键非 String / 顶层非法 → `GameParamsFormatException`（`GameParamsRoot`）；`toShip` 传了非 SHIP → `IllegalArgumentException`；pickle 层 → `PickleException`（01 §6）。

**15.10 实测**：`GameParamsIndex.build` 后 warnings 为空；1,246 艘 `ShipMapper.toShip` 全部成功，`GameParamsRealDataTest` 打印 `ship map warnings: 0 first: []`（**该测试只打印、未断言**）。真实数据中未触发 `stockFallback` / `missingComponent`。告警如何写进 manifest 是 P4 的事（目前只有 `Fields` 的 list 输出；`firstWarnings(n)` 只有测试调用）。

**已知边界 / 风险**

- `GameParamsIndex.size()` / `all()` 以 `byName` 为口径；`name != entityKey` 的别名可能让 `all()` 重复（15.10 实测 `nameDiff=0`）。缺 id 默认 0 会让 `byId` 冲突（15.10 未发生）。
- 只有 Ship 家族是强类型；`Modernization` / `Crew` / `Ability` / `Exterior` / `Aircraft` 从 `Param.fields()` 自己读。P3 的 `OptionExtractor` 已读 Modernization / Crew / Exterior 并产出选项表（未新增 model 类）；Ability / Aircraft 属 P5。
- `Ship.components` 只包含被 5 槽 upgrade option 引用的组件名；`Ship.fields()` 里还有 `ShipAbilities`、`Specials`、未被引用的 `A_*` 等，P5 再用。
- 5 槽模型固定（`SLOT_ORDER`）；`_Fighter` 等机队 / 特殊升级类型不进槽位，仅贡献 `nextShips`。若以后要展示机队升级，需要扩模型（P5）。
- 字段名 / 结构随版本漂移：缺字段静默为 null（不告警）；只有「有值但类型不对」才告警。P2 的 `ComponentsFactory` 对关键缺字段以「不入表 / null」表达（03 §8）。
- `Fields` 的宽松数值转换（如 `Double → long` 截断）不做范围校验；当前字段来源可信。

---

## 9. 测试锚点

全库 101 单测 / 15 测试类 / 8 船 golden 全绿（2026-12-21 实跑）。实体层直接相关：

| 测试类 | 数 | 锚点 |
|---|---:|---|
| `gameparams/GameParamsRealDataTest` | 7 | 类型分布与 24,496；Tianjin Param（id / index / type / species / nation、噪声过滤、`ShipUpgradeInfo` / `A_Hull` 存在）；Tianjin 槽位与 stock 及组件值；Bogue 槽位只有 hull / engine；Bogue 多档 hull 顺序与 atba；Gearing 鱼雷链与 `nextShips`；1,246 艘全部映射无异常 |
| `model/FieldsAndIdsKeysTest` | 3 | `Fields` 取值 / 类型告警（含 `Tuple` strList、缺失 default）；`RawParamMapper` 未知类型 → OTHER、噪声字段过滤、索引三表、`typeCounts` / `unmappedTypeCounts`、非 dict → `GameParamsFormatException`；`IdsKeys` 全规则 + `upperSnake` |
| `ttx/ComponentsFactoryTest` | 6 | P2 边界：Gearing 快照 / 推导、Tuple ammoList、hasTraverse、armor、Bogue `EngineDefault` / 无 artillery、Nagato A/B_Hull、Balao 水下 / 电池、硬点谓词（详见 03 §9） |
| `gameparams/GameParamsFileTest` / `GameParamsRootTest` / `GameParamsPickleReaderTest` | 13 | 解码层，见 01 §7 |

**真实样本测试夹具**：`GameParamsRealDataTest.SAMPLE = ../temp/wows-data/data-15.10.0.0.13533378/live/GameParams.data`（相对 `wows-replay-wg-shipdata` 模块目录），文件不存在时 `assumeTrue` 整类跳过。

---

## 10. 待办

- **P3 ✅**：`Modernization` / `Crew` / `Exterior` 的提取已由 `build.OptionExtractor` 完成（equipment / signals / talents / commanders + skill-grid / tech-tree；09 §8）；读 modifier 字段（04）。
- **P4 ✅**（收尾）：emit 接 `IdsKeys`（IDS key 规则，原始值不带 `@`）、`Ship` → `ShipVo` 的基础字段、warnings → manifest；`view` 模板。
- **P5 ✅**（收尾）：`Ability`（consumables）、`Aircraft`、`A_AirDefense`（AA）、特殊能力等 —— 部分可在 `Ship.fields()` / `Ship.components` 上直接读，部分需新增 `Param` 映射（如 Aircraft）。
- 小改进候选：`GameParamsIndex.size() / all()` 的 byName 别名口径（当前实测无影响）；为 `GameParamsIndex` 增加 byId 唯一性审计（可选）。

---

## 附录 A：参考实现对照（非规范）

> `wows-toolkit` 是**参考实现**，不是规范。这里只列「参考了什么 / 没采用什么」；Java 的类、字段、API 以正文为准。

| 参考（wowsunpack） | 我们参考了什么 | Java 对应 / 差异 |
|---|---|---|
| `game_params/types.rs` 的 `Param` / `ParamData` / `Species` / `GameParams` | 实体外壳字段名（`id / index / name / typeinfo`）、按类型分派的思路、`Ship` 概念 | `Param` 是单一外壳 record，`ParamType` 枚举 + 原始 `fields`；**不**为每个 type 建 enum variant / 全量强类型树 |
| `provider.rs:1993` `build_ship`、`:2978` `params_from_data` | `ShipUpgradeInfo` 读取：`ucType` → 5 槽、`prev` 链 stock、`components` 名字列表、`nextShips` 汇总；组件名到字段的提取 | `ShipMapper.parseUpgradeInfo`、`orderChain`、`resolveComponent` |
| `ttx/components.rs` 的 `ShipTtxComponents`、`provider.rs:1491` `read_flood_prob` 等 | 卡面组件字段来源（Hull / Gun / Artillery / …）、`floodProb` 推导、`HP_*` 硬点判定、`atba` 归属 hull | `ttx.Components`、`ttx.ComponentsFactory`（改为**按需 build**，不挂到 `Param`；规则见 03 §2） |
| `ttx/selection.rs` 的 `ShipUpgradeSelection` | 5 槽选择与 stock 选择概念 | 没有 5 个 `Option<String>` 的 selection 结构：`ShipUpgradeInfo.slot(name).baseline()` 直接给 stock；P2 的 `ttx.Selection` 只是 5 个槽名（03） |
| `game_params/keys.rs` 的 hardpoint 匹配（`:283` 起） | `HP_<nation><kind>_<idx>`、GM / GS / GT 分类 | `ComponentsFactory.hardpointKindMatches` 等（03 §2.1） |
| `game_params/translations.rs` 的 `translate_*`、`types.rs:2773` `skill_translation_keys_for` | IDS key 的命名规则（ship / unit / modernization / consumable / skill 的 `UPPER_SNAKE` 与旧 `UPPER` 拼写） | `model.IdsKeys`（纯函数；P4 接入） |

**有意没采用**（详见 10）：

- 全量 `ParamData` 强类型枚举树 / 每类实体 POJO：只有 `Ship` 家族强类型，其余 `Param` + `Fields` 按需读；字段漂移代价小。
- 解析期把 `ShipTtxComponents` 挂到 `Vehicle`：`Ship` 只留 `ComponentUnit` 原始字段，P2 的 `ComponentsFactory` 按需构建快照（P3 / P5 也只扩展需要的部分）。
- `ShipUpgradeSelection`（5 个 `Option<String>`）、`MountPoint` 全量图、`EffectCoeff` 等：P2 不需要（10 §2）。
- `Param` 上的 provenance、全字段 `Option` 的 newtype 单位包装：不做；可空 boxed + warnings。
