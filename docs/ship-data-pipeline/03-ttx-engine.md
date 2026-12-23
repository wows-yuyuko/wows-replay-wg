# 03 · 卡面（TTX）引擎：Java 设计

> 归属：`wows-replay-wg-shipdata/ttx/`、`derived/` · 状态：**P0–P5 ✅**（145 单测 / 23 测试类 / 8 船 golden + 1246 船全量 golden + 8 build golden）· P6 ⬜
> 本文以 **Java 侧设计** 为主线；`wows-toolkit` 只是参考实现（不是规范），对照集中在文末「附录 A」。
> 与参考实现的差异、优化记录见 [10-our-design.md](./10-our-design.md)。

---

## 0. 范围与原则

输入：`Ship`（P1 实体）+ `Selection`（5 槽选择）+ `ModifierBundle` + `level`（tier）+ `GameParamsIndex`
输出：`ttx.ShipStats`（港内卡面）+ `derived.DerivedRow`（9 个核心派生量）

**P2 已实现 ✅**

- 卡面分区：durability、mobility、underwaterMobility、battery、armor、artillery（含 shell / 穿深 / 起火率）、
  secondaries、torpedoes、visibility。
- derived 核心 9 项：MainBatteryBarrels、MainBatterySalvoDamage、MainBatteryDamagePerMinute、
  MainBatteryDispersionAtStockRange、MainBatteryVerticalDispersionAtStockRange、MainBatterySigma、
  SecondaryDispersionAtStockRange、SecondaryVerticalDispersionAtStockRange、TorpedoTubes。
- stock 卡 = `Selection.stock(ship)` + `ModifierBundle.identity()`；同一条装配链接受任意
  Selection / ModifierBundle（P3 / P6 复用）。

**还没做**：consumables（P5）、anti-air / 特殊能力 / 起火进水等其余 42 项 derived（P5）、
`ShipStats.rows()` / `view`（P4）。

**设计原则**（详见 10）：契约优先（`ShipStats` 字段 = `ShipVo.Blueprint`，`toBlueprint()` 一次映射）；
可空 boxed 值，**null = 缺省**，不造 0；不搬 Rust 的 newtype 单位包装、provenance `Recorder`、`MountPoint` 全量图、
`EffectCoeff`；分区工厂是静态纯函数。

---

## 1. 数据模型：`ttx.ShipStats`

`ttx.ShipStats` 是嵌套 record 树（文件名即类名，全部在 `ttx/ShipStats.java`）。**每个引用字段都可能为 null**
（缺组件 / 缺字段 / 不可算）；列表字段由 compact constructor 归一为 `List.of()`。

| 结构 | 字段 | 单位 / 说明 |
|---|---|---|
| `ShipStats` | `durability, mobility, underwaterMobility, armor, battery, artillery, secondaries, torpedoes, fireControl, visibility, consumables` | 分段；无该段 = null |
| `Durability` | `health, torpedoProtection` | hp；%（鱼雷防护减伤） |
| `Mobility` | `speed, turningRadius, rudderTime` | kn；m；s |
| `UnderwaterMobility` | `periscopeSpeed, speed, rudderTime, buoyancySpeed` | kn；kn；s；m/s（潜艇） |
| `Armor` | `min, max` | mm（只含卡面极值；详细分区是 D10 边界外） |
| `Battery` | `capacity, regeneration` | s；/s（潜航秒数/秒） |
| `Artillery` | `reloadTime, range, dispersion, dispersionVertical, ammoSwitchTime, gun, shells` | s；km；m；m；s；`MainGun`；`List<Shell>` |
| `MainGun` | `caliber, numBarrels, numGuns, rotationSpeed, rotationTime` | mm；管/座；座数；deg/s；s |
| `Shell` | `name, ammo, damage, caliber, speed, penetration, burnChance, floodChance, maxAmmo, disabledUnderwater` | `ammo`=HE/AP/CS（可空）；`maxAmmo=-1` 无限；`disabledUnderwater` P2 恒 null |
| `Secondaries` | `range, mounts` | km；`List<SecondaryMount>` |
| `SecondaryMount` | `caliber, label, reloadTime, rotationSpeed, rotationTime, numBarrels, numMounts, dispersion, dispersionVertical, shell, hardpoints` | 一组同型炮；`label`=`"127 mm"` / `"127 mm (2)"` |
| `Torpedoes` | `reloadTime, launchers, torpedoes` | s；`List<Launcher>`；`List<Torpedo>` |
| `Launcher` | `rotationSpeed, rotationTime, numBarrels` | 每具发射管一条 |
| `Torpedo` | `name, damage, speed, range, visibility, distanceOfMaxDamage, isDamageIncreasing, disabledUnderwater` | 按弹种；`name` 是 Projectile 内部名 |
| `FireControl` | `maxDist` | **P2 的 `ShipStats.fireControl` 恒 null**：没有独立卡面，火控只把 `maxDistCoef` 折进主炮射程（见 §5） |
| `Visibility` | `seaDetection, seaDetectionOnFire, airDetection, airDetectionOnFire, detectionInSmoke, mainGunRangeDetection, secondaryRangeDetection, periscopeDepthDetection` | km |
| `consumables` | `List<ShipVo.Consumable>` | P2 为 null（P5 填） |

- `ShipStats.toBlueprint()`：把本结构逐字段搬成 `emit.ShipVo.Blueprint`（同名字段、同单位）。这是 P4 输出层的唯一映射，无单位换算。
- 枚举：`TtxStat`（81，声明顺序 = P4 rows 的 stat 顺序，没有 ALL 常量）、`DerivedStat`（51）、`DerivedUnit`（11）、`Unit`、`Direction`、`ViewFormat` 在 `ttx/`、`derived/`、`view/`。
- `ShipStats.rows()`（TtxStat 展平）、`ShipStats` 的 view 模板 **P4 再做**，P2 不发。

---

## 2. 组件快照：`ttx.Components` + `ttx.ComponentsFactory`

`Components` 是 P2 的「卡面用到的源数据」快照（**不在 decode 时**挂到 `Param`；由 `ComponentsFactory.build(ship)` 按需构建）。

| 内部 record | 字段（全部可空，除注明外） |
|---|---|
| `Hull` | `health, maxSpeed, speedCoef, turningRadius, rudderTime, visibilityFactor, visibilityFactorByPlane, visibilityCoefFire, visibilityCoefFireByPlane, visibilityCoefGkInSmoke, visibilityFactorByPeriscope, floodProb, batteryCapacity, batteryRegenRate, burnNodes, floodNodes, depthSpeedCoefs, buoyancyRudderTime, maxBuoyancySpeed, armor` |
| `Engine` | `speedCoef` |
| `Gun` | `shotDelay, rotationSpeed, numBarrels, barrelDiameter, ammoSwitchCoeff, minRadius, idealRadius, idealDistance, radiusOnZero, radiusOnDelim, radiusOnMax, delim, ammo, armor, hasTraverse` |
| `Artillery` | `maxDist, sigmaCount, guns` |
| `SecondaryGun` | `hardpoint, gun` |
| `Secondaries` | `maxDist, sigmaCount, guns` |
| `TorpedoLauncher` | `shotDelay, rotationSpeed, numBarrels, ammoSwitchCoeff, ammo` |
| `FireControl` | `maxDistCoef, sigmaCountCoef` |
| 辅助 record | `BurnNode(probability, damagePerSec, duration)`、`FloodNode(torpedoDamageCoeff, damagePerSec, duration)`、`DepthSpeedCoef(BuoyancyState state, speedCoef)` |

`Components` 的查询：`hull(upgradeName)`、`engine(upgradeName)`、`artillery(upgradeName)`、`secondaries(hullUpgradeName)`、
`torpedoes(upgradeName)`、`fireControl(upgradeName)`、`fireControlMaxDistCoef(...)`、`fireControlSigmaCountCoef(...)`，
以及五张 map 的只读访问器。**键是升级项 key**（`UpgradeOption.key()`，如 `PAUH911_Gearing_1945`）。

### 2.1 ComponentsFactory 的构建规则

1. 遍历 `ship.upgradeInfo().slots()` → 每个 `UpgradeSlot.options()` → 每个 `UpgradeOption`。
   用 `option.components()` 对应槽位的组件名列表，**只取第一个**；主炮和鱼雷取选中船体挂的那个
   （`build(ship, selection)`；升级项不适配该船体时退回第一个，09 §10.18），
   再 `ship.component(name)` 拿 `ComponentUnit` → 读强类型快照。
2. 槽位 ↦ Components 表：
   - `hull` → `hulls`（key=升级项 key）；`hull option.components()["atba"]` → `secondaries`（**key=该 hull 升级项 key**）。
   - `engine` → `engines`；`artillery` → `artillery`；`torpedoes` → `torpedoes`；`fireControl` → `fireControls`。
3. 入表条件对齐「没有数据就不入表」：`artillery` 无 guns 不入；`torpedoes` 无 launchers 不入；`secondaries` 无 guns 不入；
   `fireControl` 读不到 `maxDistCoef` 不入（`sigmaCountCoef` 缺省 1.0）；`hull` 只要组件存在就入（字段可全 null）。
4. **HP_* 硬点**：`HP_<nation><kind>_<idx>`，`kind` 为 `GM`（主炮）/`GS`（副炮）/`GT`（鱼雷），任意国别字母。
   用 `ComponentsFactory.isMainGunHardpoint / isSecondaryGunHardpoint / isTorpedoHardpoint`。**按 key 字典序**遍历（不依赖 map 顺序）。
5. **推导字段**（不是原始键）：
   - `Hull.floodProb` = `(0.333 − floodNodes[0][0]) / 0.333`（`floodNodes` 空 → null；恰等于 0.333 → 0.0）；
   - `Gun.hasTraverse` = `horizSector` 可读出恰好两个数值（对齐 `MountPoint::traverse` 的 Some；具体扇区不参与 P2 计算）；
   - `Gun.armor` = 该硬点 `armor` 的原始 `Map<Long,Double>`（`key=(model<<16)|materialId`）。
6. **读字段的归一**：`visibilityCoefGKInSmoke` 只在 `> 0.01` 时保留；`visibilityFactorByPeriscope` 读
   `visibilityFactorsBySubmarine.PERISCOPE`；潜艇 `SubmarineBattery.capacity/regenRate`；`maxBuoyancyLevel != 0` 才读
   `buoyancyStates`（`[state, coef]` → `SURFACE/PERISCOPE/SEMI_DEEP_WATER/DEEP_WATER/DEEP_WATER_INVUL`，按枚举序）与
   `buoyancyRudderTime / maxBuoyancySpeed`；`burnNodes/floodNodes` 必须是「全有或全无」的数值三元组（任一坏 → 空列表）。
7. 缺组件：`ComponentsFactory.build(ship, warnings)` 追加 `"missingComponent: <kind> component '<name>' ... not found"`；不抛异常。

> 缓存：P2 **没有**缓存（`Orchestrator` 与 `Derived` 各 build 一次）。实测 1,246 船 `ComponentsFactory.build` 共 0.16s，
> 暂不值得加全局状态（数字见 10 §5）。

---

## 3. 常量与散布

`ttx/Constants` 集中所有常量与三个散布函数（每条带客户端出处注释）：

| 常量 | 值 | 用途 |
|---|---:|---|
| `KM_TO_M` | 1000 | km ↔ m |
| `BW_TO_METERS` | 30 | BigWorldDistance → 卡面米（**散布用这个**） |
| `BW_TO_BALLISTIC` / `BALLISTIC_TO_BW` | 30 / 1/30 | 鱼雷射程 maxDist×30/1000；散布距离换算 |
| `BW_TO_SHIP` / `SHIP_TO_BW` | 15 / 1/15 | 船模/回放距离；`BW_KNOTS_TO_MPS`（鱼雷 arming run） |
| `PORT_SHIP_TIME_SCALE` | 2.61 | 舵/潜平面时间 raw×2/2.61 |
| `HULL_HEALTH_ROUND` | 50 | 血量向上取整到 50 倍数 |
| `TORPEDO_DAMAGE_CONSTANT` | 3 | 鱼雷伤害 α/3 + damage |
| `DEFAULT_UW_DAMAGE_COEFF` | 0.333 | floodProb 推导 |
| `SMALL_SHELL_MAX_DIAMETER_M` | 0.149 | has_big_gun 门槛（127mm 小 / 152mm 大） |
| `SMALL_PROJECTILE_MAX_DIAMETER_M` | 0.16 | 起火率小/大弹系数门槛 |
| `HEAVY_CRUISER_SHELL_DIAMETER_M` | 0.19 | AP 重巡口径门槛 |
| `MAX_SMALL_CATEGORY_LEVEL` | 7 | 起火率 High/Low 分支 |

- `dispersionHorizontal(minR, idealR, idealDist, distKm, coef)`：`minR'=minR×coef; idealR'=idealR×coef`；
   返回 BW 单位 `minR' + distKm × (1/30) × 1000 × (idealR'−minR') / idealDist`。
- `clampedDispersionCoeff(r0, rDelim, rMax, delim, distKm, maxDistKm)`：两段线性插值（分界 `delim×maxDist`；factor 上限 1）。
- `dispersionEllipse(DispersionCurve, distKm, maxDistKm, idealRadiusCoef)`：dist 夹到 maxDist 后求 horizontal；vertical = horizontal × coeff；
  `DispersionEllipse.horizontalMeters()/verticalMeters()` 乘 `BW_TO_METERS`。
- `DispersionCurve.of(Gun)`：七字段全有才返回（`gun.hasDispersionCurve()`）。
- **易错点**：散布的 `to_meters()` 是 ×30（`BW_TO_METERS`），不是 ×15。拿 15 会正好小一半。

---

## 4. 分区 factories（`ttx/factories/*`）

全部是 static 纯函数，入参是组件快照 + 上下文（level / index / modifiers）；**没有 recorder / sources / EffectCoeff**。
`modifiers` 只有 `coef(name)`（默认 1.0）/ `bonus(name)`（默认 0.0）/ `cap(name)`（可空）；stock 卡用 `ModifierBundle.identity()`。

### 4.1 durability — `DurabilityFactory.durability(hull, level, modifiers)`
- `health` = `ceil(((hull.health + bonus("healthPerLevel")×level) × coef("healthHullCoeff")) / 50) × 50`
  （ModifiersApply.py:142-143）；health null → null。
- `torpedoProtection` = `floodProb × coef("uwCoeffMultiplier") × 100 + bonus("uwCoeffBonus")`；floodProb null → null。

### 4.2 mobility — `MobilityFactory.mobility(hull, engine, modifiers)`
- `speed` = `hull.maxSpeed × clamp(hull.speedCoef + engine.speedCoef, 0, 1) × coef("speedCoef") × coef("speedCoefBattery")`；
  engine 缺失/其 speedCoef null → 只 clamp `hull.speedCoef`。
- `turningRadius` = hull.turningRadius（无 modifier）。
- `rudderTime` = `hull.rudderTime × 2 / 2.61 × coef("SGRudderTime")`。

### 4.3 battery / 4.4 underwaterMobility
- `BatteryFactory.battery(hull, modifiers)`：`capacity × coef("batteryCapacityCoeff")`、`regen × coef("batteryRegenCoeff")`；
  capacity 或 regen 缺 / capacity==0 → null。
- `UnderwaterMobilityFactory.underwaterMobility(hull, modifiers)`：depthSpeedCoefs 空 → null；
  periscopeSpeed = maxSpeed × PERISCOPE coef × coef("speedCoef") × coef("speedCoefBattery")；
  speed = max(DEEP_WATER, DEEP_WATER_INVUL) coef × maxSpeed × coef("speedCoef") × coef("speedCoefUW")；
  rudderTime = buoyancyRudderTime × 2/2.61 × coef("buoyancyRudderTimeCoeff")；buoyancySpeed 透传。

### 4.5 armor — `ArmorFactory.armor(hullArmor, artilleryArmorMaps)`
- hullArmor 空 → null。遍历每一项：`materialId = key & 0xFF` → `ArmorMaterials.collisionMaterialName(id)` →
  `armorTypeClassifies(name)`；只计 `thickness > 0`。无任何归类板 → `min = max = 6.0`。
- 再把主炮硬点的非空 `Gun.armor` map 逐个取极值，与 hull 的合并：`min=min(hullMin, artiMin), max=max(hullMax, artiMax)`。
- `ArmorMaterials` 是客户端两张表的 Java 常量（材质名 + 类型前缀），由脚本从参考实现数据生成，勿手改。

### 4.6 visibility — `VisibilityFactory.visibility(hull, hasBigGunArtillery, mgMaxDistKm, atbaMaxDistKm, modifiers)`
- `coeff = coef("visibilityDistCoeff") × (hasBigGunArtillery ? coef("GMBigGunVisibilityCoeff") : 1)`。
- `sea = visibilityFactor × coeff`；`seaOnFire = sea + visibilityCoefFire`；`air = visibilityFactorByPlane × coeff`；`airOnFire = air + visibilityCoefFireByPlane`；
  `smoke = visibilityCoefGkInSmoke`；`mgRange = max(sea, mgMaxDistKm)`；`atbaRange = max(sea, atbaMaxDistKm)`；
  `periscope = visibilityFactorByPeriscope × coef("visibilityForSubmarineCoeff")`。任一输入缺 → 对应 null。
- `hasBigGunArtillery` 由 `Orchestrator` 算：first main gun `barrelDiameter >= 0.149`（127mm 是 small，不乘 bigGun 系数）。

### 4.7 artillery + shell — `ArtilleryFactory.artillery(arty, fcMaxDistCoef, level, index, modifiers)`
- guns 空 → null；**取 first gun** 的 shotDelay / 散布 / 转速 / 口径 等（各炮同型）。
- `reloadTime = shotDelay × coef("GMShotDelay")`；
  `range = (maxDist/1000) × fcMaxDistCoef × coef("GMMaxDist")`，再受 `cap("GMMaxDistAbsoluteCap")/1000` 夹紧；
  `dispersion / dispersionVertical`：在 **FC 调整后的 range** 上求椭圆（水平：minR/idealR/idealDist；垂直另需 r0/rDelim/rMax/delim 四字段）；
  `ammoSwitchTime = shotDelay × ammoSwitchCoeff × coef("GMShotDelay") × coef("switchAmmoReloadCoef")`；
  `rotationSpeed = rotationSpeed×coef("GMRotationSpeed") + bonus("GMRotationSpeedBonus")`；`rotationTime = 180/rotationSpeed`（0 → null）；
  `caliber = barrelDiameter×1000`；`numBarrels=(int)numBarrels`；`numGuns = guns.size()`。
- `shells`：按 @`first.ammo`（去重保序）查 `index.byName` → `Projectile.of` → `ShellStatsFactory.shellStats(name, p, level, false, modifiers)`；解析不到就跳过。

**ShellStatsFactory.shellStats(name, Projectile, level, isAtba, modifiers)**：

- `ammo` = projectile.ammoType()（可空）；`weapon` = `ammoToStatWeaponTable(ammo)`（AP→MainAp、HE→MainHe、CS→MainCs、其余→Other；isAtba 时 `.toAtba()`）。
- `caliber = bulletDiametr × 1000`；`speed = bulletSpeed × (timeFactor ?? 1.0)`。
- `damage = alphaDamage × alphaDamageCoeff × coef("controllableWeaponDamageCoeff") × artilleryDamageCoeff × (CSAP? coef("citadelDamageMultiplierCSAP"):1)`；
  `alphaDamageCoeff` = `coef("allAlphaMultiplier") × (main ? coef("GMAlphaFactor") : atba ? coef("GSAlphaFactor") : 1)`；
  `artilleryDamageCoeff` 按 MainAp/MainCs/AtbaAp/AtbaCs 的 `GM*DamageCoeff / GS*DamageCoeff` 乘（AP ≥0.19m 时还有 `GMHeavyCruiserCaliberDamageCoeff`；main HE/CS 有 `GMHECSDamageCoeff`）。
- `penetration`：HE/AtbaHe → `floor(alphaPiercingHE × coef("penetrationCoeffHE") × coef("GMPenetrationCoeffHE" | "GSPenetrationCoeffHE"))`；
  CS → `floor(alphaPiercingCS)`；AP → null（弹道模拟，无闭式）。
- `burnChance`：仅 MainHe/MainAp/AtbaHe/AtbaAp 且 burnProb!=null → `max(0, calculateBurnChance(Artillery, level, burnProb, modifiers, isSmall)) × 100`；
  `calculateBurnChance`：level>7 用 `burnChanceFactorHighLevel` 否则 Low → `× burnChanceGMGSMultiplier` → `+ artilleryBurnChanceBonus` → `× burnChanceMultiplier` → `+ burnChanceBonus` → `+ (small ? burnChanceFactorSmall : burnChanceFactorBig)`；
  `isSmallProjectile(Artillery, bulletDiametr_m, 0.16)`（null → true；PlaneBomb 恒 false）。
- `floodChance`：仅 MainHe/AtbaHe → `uwCritical × 100`。
- `maxAmmo = -1`（无限）；`disabledUnderwater = null`。

### 4.8 secondaries — `SecondariesFactory.secondaries(atba, level, index, modifiers)`
- atba.guns 空或 maxDist null → null；`range = maxDist/1000 × coef("GSMaxDist")`。
- 按 `Gun.sameGunStats` 分组（忽略 hardpoint / armor / hasTraverse），组内收集原 hardpoint，保首次出现序；
  只保留 `barrelDiameter != null` 的组；caliber=×1000。
- 标签：`(long)Math.rint(caliber) + " mm"`；同基础标签重复时第 1 个 base，其后 `"base (2)"`、`"base (3)"`…（Yamato：`155 mm / 127 mm / 127 mm (2)`）。
- 逐组：reload = shotDelay×coef("GSShotDelay")；`rotationSpeed×coef("GSRotationSpeed")+bonus("GSRotationSpeedBonus")`（<=0 跳过）；
  rotationTime=180/rot；numMounts=hardpoints.size()；numBarrels=(int)numBarrels；
  dispersion/vertical 在 `range` 上用 `GSIdealRadius` 求椭圆；shell = 组内首个 ammo → shellStats(..., isAtba=true, ...)；
  缺 shotDelay/rotation/numBarrels/minR/idealR/idealD/曲线四字段/ammo → 该组跳过。
- mounts 空 → null；否则 `Secondaries(range, mounts)`。

### 4.9 torpedoes — `TorpedoesFactory.torpedoes(launchers, index, modifiers)`
- launchers 空 → null；每具 → `Launcher(rotationSpeed×coef("GTRotationSpeed")+bonus("GTRotationSpeedBonus"), 180/rs, (int)numBarrels)`。
- `reloadTime` = 各 `shotDelay×coef("GTShotDelay")` 中**非零最小值**（平局取先出现）；无候选 → null。
- ammo 去重保序 → `Projectile` → `Torpedo`：
  `damage=(alphaDamage/3 + damage) × coef("torpedoDamageCoeff") × coef("controllableWeaponDamageCoeff")`；
  `speed = speed×coef("torpedoSpeedMultiplier")× (ammoType=="torpedo" ? coef("normalTorpedoSpeedMultiplier") : 1) + bonus("torpedoSpeedBonus")`；
  `range = maxDist×30/1000 × coef("torpedoRangeCoefficient")`；`visibility = visibilityFactor×coef("torpedoVisibilityFactor")`；
  `isDamageIncreasing / distanceOfMaxDamage` 来自 `distanceOfDamage`：首值保留的 min/max 系数点；armingRun = `maneuverDist>0 ? maneuverDist : speed×BW_KNOTS_TO_MPS×armingTime`；
  `distanceOfMaxDamage=(armingRun + distMax)×30/1000`；无 falloff / 无 speed → null。`disabledUnderwater=null`。

---

## 5. Orchestrator：总装配

`ttx.Orchestrator` 只有静态方法（无状态）：

- `shipStats(Ship, GameParamsIndex)` → stock 卡（`Selection.stock(ship)` + identity）；`stock(...)` 是别名。
- `shipStats(Ship, Selection, ModifierBundle, GameParamsIndex)` / `shipStats(Ship, Selection, ModifierBundle, int level, GameParamsIndex)`。
- `artilleryDispersion(Ship, Selection, ModifierBundle)` → `ArtilleryDispersion(curve, maxRangeKm, idealRadiusCoef)`（`ellipseAt(dist)` / `atMaxRange()`）。
- `artillerySigma(Ship, Selection, ModifierBundle)` → `Double`（无主炮 / sigmaCount null → null）。

`shipStats` 的流程（= 代码，不再有 `selection.resolve(components)` 这类参考实现步骤）：

```
components = ComponentsFactory.build(ship)
hull = components.hull(selection.hull); engine = components.engine(selection.engine)
fcCoef = components.fireControlMaxDistCoef(selection.fireControl) ?? 1.0

durability   = DurabilityFactory.durability(hull, level, modifiers)
mobility     = MobilityFactory.mobility(hull, engine, modifiers)
underwater   = UnderwaterMobilityFactory.underwaterMobility(hull, modifiers)
battery      = BatteryFactory.battery(hull, modifiers)
artillery    = ArtilleryFactory.artillery(components.artillery(selection.artillery), fcCoef, level, index, modifiers)
secondaries  = SecondariesFactory.secondaries(components.secondaries(selection.hull), level, index, modifiers)
torpedoes    = TorpedoesFactory.torpedoes(components.torpedoes(selection.torpedoes), index, modifiers)
armor        = ArmorFactory.armor(hull.armor(), 该主炮 guns 的非空 Gun.armor)
hasBigGun    = first gun barrelDiameter >= 0.149
visibility   = VisibilityFactory.visibility(hull, hasBigGun, artillery?.range, secondaries?.range, modifiers)
```

- `hull == null` 时 durability/mobility/underwater/battery/visibility/armor 全部 null；`fireControl` 恒 null（没有独立卡面）；
  `consumables` 恒 null（P5）。
- `artillery` / `secondaries` / `torpedoes` 各自为 null 时，依赖它的 visibility 数值（mgRange/atbaRange）也 null。

---

## 6. derived 核心（`derived.Derived` / `DerivedRow`）

`Derived.core(Ship, Selection, ShipStats, ModifierBundle, StockRanges)`（4 参重载用 `StockRanges.fromStockCard(stats)`）
返回按 `DerivedStat` 声明顺序排序的 `List<DerivedRow>`；`DerivedRow(stat, qualifier, double value, DerivedUnit unit, String consumable)`，
`toShipVo()`：`Count` → `Math.round(value)`（Long），其它 → double；`stat.name()` / `unit.wire()`；`consumable=null`。

| 派生 | 算法（P2） |
|---|---|
| MainBatteryBarrels | `components.artillery(sel.artillery)` 的 guns 非空 → `Σ (int)Math.round(gun.numBarrels)`（**任一 numBarrels==null → 整行不产出**，对齐 Rust `Option<u32>::sum` 语义） |
| MainBatterySalvoDamage | 按 `qualifier = shell.ammo ?? shell.name` 分组（首现序）；每类求和：对每个 **aiming mount**（`hasTraverse && numBarrels!=null`）：`mount_salvo(gun.ammo, round(numBarrels), shells)` = 按 ammoList 顺序找第一个「同名且 damage!=null」的 shell，`barrels×damage`；>0 才出行 |
| MainBatteryDamagePerMinute | `reload = stats.artillery.reloadTime`（需 >0）：每类 salvo → `60×salvo/reload` |
| MainBatteryDispersionAtStockRange / Vertical | 需 `stockRanges.mainBatteryKm != null`、`stats.artillery.range != null`、first gun 曲线齐 → `Constants.dispersionEllipse(curve, stockRange, stats.range, coef("GMIdealRadius"))` → `horizontalMeters()/verticalMeters()` |
| MainBatterySigma | `sigmaCount × fc.sigmaCountCoef × coef("GMSigmaCount")`（无 FC → 1.0；缺 sigmaCount → 不产出） |
| SecondaryDispersionAtStockRange / Vertical | 需 stock 副炮射程 + stats.secondaries；逐 mount 找其 hardpoints 命中的第一个 atba gun → curve；`maxRange=stats.secondaries.range`；`coef("GSIdealRadius")`；qualifier = mount.label；每个 mount 先 horizontal 后 vertical |
| TorpedoTubes | `Σ launcher.numBarrels`（null 跳过）；>0 才出行 |

- `StockRanges`: `mainBatteryKm = stock.artillery.range`、`secondaryKm = stock.secondaries?.range`。
- `mountSalvo(List<String> ammo, long barrels, List<Shell> shells)` 是 public static，可直接单测。
- stock 卡上：main dispersion at stock range == `artillery.dispersion` / `dispersionVertical`（因为 stockRange == range）。
- 这 9 项之外的 42 项（fires / 鱼雷每分钟 / AA / 电池…）是 **P5**。

---

## 7. 公式台账 `FormulaLedger` 与实现纪律

- `ttx/FormulaId`（33 个 ID）+ `ttx/FormulaLedger.ENTRIES`（33 条 `Entry(id, summary, modifiers, reference)`）：19 条 P0 老公式 + 14 条 P2 新增（armor / ammoSwitch / gun rotation / shell damage/penetration/burn / torpedo range/visibility/distance / tubes / launcher rotation / secondary dispersion / underwater / battery）。
- 仅文档/测试用，**不随产物下发**（D9：公式只有 Java 一份）；`FactoriesTest.formulaLedgerCoversAllP2FormulaIds` 保证 ID 全覆盖、无重复、reference 非空。
- 纪律：常量不自造（找客户端出处，拿不准标「待核」）；每条公式的 modifier 名写进 `modifiers` 列表；
  版本差异进 `Version`（P3/P4 再接）；Java 内部 `double`，与 golden 对拍 1e-4 相对容差；有意偏离登记到 08。
- AA_* 两条在台账里标 P5（anti_air 未搬）。

---

## 8. 边界（本引擎不覆盖 / P2 未做）

| 项 | 说明 |
|---|---|
| 详细部位装甲 / 装甲模型 | D10：由其它项目提供；本管线只出 `armor.min/max`（D10 边界） |
| 弹道 / 穿深模拟 | 前端 `ballistics.ts` 保留；读本引擎的 `Shell` 字段，不读原始 GameParams |
| consumables / anti-air / 特殊能力 / 起火进水等 42 项 derived | P5 |
| `ShipStats.rows()` / view / DerivedValue 全枚举 | P4（P2 只有 `DerivedRow.toShipVo()`） |
| 模型预览 / 剪影 / 涂装；回放 wowsinfo 富化 | 不在本管线 |
| 版本分支（CompileOptions.version / `Version`） | P3/P4 接；P2 按现代版本路径 |

---

## 9. P2 测试（摘要；完整清单在 08）

| 测试类 | 数 | 看什么 |
|---|---:|---|
| `ttx/ComponentsFactoryTest` | 6 | Gearing 快照/推导、Tuple ammoList、hasTraverse、armor、Bogue EngineDefault、Nagato A/B_Hull、Balao 水下/电池 |
| `ttx/FactoriesTest` | 10 | 六分区锚点、modifier 折叠、散布 ×30 / NC 271m、range cap、shell 穿深/起火、副炮 label、鱼雷、空分区 null、ledger |
| `ttx/GoldenSamplesTest` | 4 | 8 船 golden 全字段（除 consumables）1e-4 相对 + derived 核心 + 结构锚点 |
| `derived/DerivedCoreTest` | 6 | Gearing 手算派生、modifier 缩放、Bogue 仅副炮散布、潜艇/重巡、mountSalvo、StockRanges |

- golden：`src/test/resources/golden/*.json`（Gearing / Tianjin / Bogue / Nagato(B_Hull) / Louisiana / Hindenburg / Balao / Yamato）。
  生成器 `temp/golden-gen`（Rust，调 wowsunpack `ship_stats_stock` + wows-ship-stats `Derivation`）；**只是回归快照**，见 08 §3.2。
- 全量实测（15.10）：decode+index 1.75s、shipMap 0.12s、Components 0.16s、Orchestrator 0.24s、stats+derived 0.19s（11,008 行）≈ **2.3s**。

---

## 附录 A：参考实现对照（非规范）

> wows-toolkit 是参考实现，不是规范；下列用途只是告诉我们「去哪找语义、去哪找客户端出处、怎么生成对拍金样本」。
> Rust 行号会随上游变化，以注释里的客户端脚本出行为准。

| 参考（wows-toolkit / 客户端） | 我们参考了什么 | Java 对应 / 说明 |
|---|---|---|
| `ttx/components.rs`、`provider.rs` 的 TTX 解析段 | 字段来源、floodProb/traverse/armor/submarine 等推导、HP 硬点规则 | `ttx/Components`、`ComponentsFactory`（但改为按需构建，不挂 Param） |
| `ttx/constants.rs`、`md938aab1.py` | 常量值、散布椭圆/clamped 语义、客户端出处行号 | `ttx/Constants`（新增 DispersionCurve/DispersionEllipse） |
| `ttx/model.rs` | 卡面分段/字段集合（语义参考） | `ttx/ShipStats`（字段/单位改为以 05 契约 & ShipVo.Blueprint 为准） |
| `ttx/factories.rs` 94-143 / 161-232 / 241-345 / 350-435 / 1471-1604 | durability / mobility / battery / underwater / armor / visibility 公式 | `Durability/Mobility/Battery/UnderwaterMobility/Armor/VisibilityFactory` |
| `ttx/factories.rs` 437-1439、`weapon_tables.rs` | shell/artillery/secondaries/torpedoes 公式与 weapon 分类表 | `ArtilleryFactory`、`ShellStatsFactory`、`WeaponTables`、`SecondariesFactory`、`TorpedoesFactory` |
| `ttx/orchestration.rs` 143-324、100-113 | 装配顺序、射程/σ/散布 helper | `Orchestrator`（无 provenance `ship_stats_with` 重载；+artilleryDispersion/Sigma） |
| `wows-ship-stats/src/derived.rs` 885-980、1288-1365 | 9 项核心派生语义与行序 | `derived/Derived`、`DerivedRow` |
| `wows-ship-stats/src/{fires,torpedoes,bearing,resistance,anti_air,stat,mounts}.rs` | P5 派生参考（未搬） | P5 |
| `ttx/modifiers.rs` / `effects.rs` | modifier 折叠语义（P3 参考） | P3 已实现 `build.ModifierCatalog` / `BuildEffects` 折叠（见 04、09 §8）；不搬 effects 状态机（P5） |

**有意没照搬的**（详见 10）：newtype 单位包装、`Option` 类型、`Recorder`/provenance、`MountPoint` 全量图、`EffectCoeff`/`ReloadCoeffs`、
51 项派生、parse-time `Vehicle.ttx_components`。

**对拍时对齐参考实现的三处细节**：散布米 ×30（`BW_TO_METERS`）；HP 硬点按 key 字典序；
`MainBatteryBarrels` 的 `Option<u32>::sum` 语义（任一 numBarrels null → 整行不出）。