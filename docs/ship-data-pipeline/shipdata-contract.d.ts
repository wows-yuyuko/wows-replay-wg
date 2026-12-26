// shipdata-contract.d.ts — P0 契约草案（2026-12-21）
// 与 Java `com.shinoaki.wowsreplay.shipdata.emit.*` record 逐字段对齐；契约源 = 05-output-contract.md。
// 仅类型声明（无运行时代码），对应 Java 侧 ShipVo / meta / view 契约。
// 约定：`?` = 产物中省略（Java 侧 null + @JsonInclude(NON_NULL)）；缺失值一律省略，不输出 null。

export type ViewFormat =
  | 'int' | 'dec0' | 'dec1' | 'dec2'
  | 'km1' | 'km2' | 'sec1' | 'sec2' | 'kn0' | 'kn1' | 'm0' | 'mm0'
  | 'pct0' | 'pct1' | 'ratio' | 'bool' | 'raw';

export type TtxStat =
  | 'Health' | 'TorpedoProtection'
  | 'Speed' | 'TurningRadius' | 'RudderTime'
  | 'PeriscopeSpeed' | 'SubmergedSpeed' | 'DivingPlaneShiftTime' | 'DiveSpeed'
  | 'ArmorMin' | 'ArmorMax'
  | 'BatteryCapacity' | 'BatteryRegeneration'
  | 'ArtilleryReloadTime' | 'ArtilleryRange' | 'ArtilleryDispersion' | 'ArtilleryDispersionVertical' | 'ArtilleryAmmoSwitchTime'
  | 'GunCaliber' | 'GunNumBarrels' | 'GunNumGuns' | 'GunRotationSpeed' | 'GunRotationTime'
  | 'ShellDamage' | 'ShellCaliber' | 'ShellSpeed' | 'ShellPenetration' | 'ShellBurnChance' | 'ShellFloodChance' | 'ShellMaxAmmo' | 'ShellDisabledUnderwater'
  | 'SecondaryRange' | 'SecondaryReloadTime' | 'SecondaryDispersion' | 'SecondaryDispersionVertical'
  | 'SecondaryGunCaliber' | 'SecondaryGunNumBarrels' | 'SecondaryGunNumGuns' | 'SecondaryGunRotationSpeed' | 'SecondaryGunRotationTime'
  | 'SecondaryShellDamage' | 'SecondaryShellCaliber' | 'SecondaryShellSpeed' | 'SecondaryShellPenetration'
  | 'SecondaryShellBurnChance' | 'SecondaryShellFloodChance' | 'SecondaryShellMaxAmmo'
  | 'TorpedoReloadTime' | 'LauncherRotationSpeed' | 'LauncherRotationTime' | 'LauncherNumBarrels'
  | 'TorpedoDamage' | 'TorpedoSpeed' | 'TorpedoRange' | 'TorpedoVisibility' | 'TorpedoDistanceOfMaxDamage'
  | 'TorpedoIsDamageIncreasing' | 'TorpedoDisabledUnderwater'
  | 'FireControlMaxDist'
  | 'ConsumableReloadTime' | 'ConsumableWorkTime' | 'ConsumableCharges' | 'ConsumablePreparationTime'
  | 'ConsumableMaxCapacity' | 'ConsumableDetectionRadius' | 'ConsumableRegenerationHpSpeed'
  | 'ConsumableSmokeRadius' | 'ConsumableSmokeLifetime' | 'ConsumableFightersCount'
  | 'ConsumableCallFightersRadius' | 'ConsumableCallFightersTimeDelay'
  | 'ConsumableCallFightersTimeFromHeaven' | 'ConsumablePlaneRegenerationRate'
  | 'SeaDetection' | 'SeaDetectionOnFire' | 'AirDetection' | 'AirDetectionOnFire'
  | 'DetectionInSmoke' | 'MainGunRangeDetection' | 'SecondaryRangeDetection' | 'PeriscopeDepthDetection';

export type DerivedStat =
  | 'MainBatteryBarrels' | 'MainBatterySalvoDamage' | 'MainBatteryDamagePerMinute'
  | 'MainBatteryDispersionAtStockRange' | 'MainBatteryVerticalDispersionAtStockRange' | 'MainBatterySigma'
  | 'SecondaryDispersionAtStockRange' | 'SecondaryVerticalDispersionAtStockRange'
  | 'TorpedoTubes' | 'ConsumableAllChargesTime' | 'BatteryRechargeTime'
  | 'FiresPerMinuteTotal' | 'FiresPerMinuteTotalAllMounts' | 'FiresPerMinuteMainBattery'
  | 'FiresPerMinuteSecondary' | 'FiresPerMinuteSecondaryGroup' | 'FiresPerMinuteSecondaryAllMounts'
  | 'FiresPerMinuteAircraft' | 'AircraftFireChance'
  | 'TorpedoesPerMinute' | 'TorpedoesPerMinuteAllLaunchers'
  | 'TorpedoesPerMinuteWithReloadBooster' | 'TorpedoesPerMinuteWithReloadBoosterAllLaunchers'
  | 'TorpedoesPerMinuteWithReloadBuff' | 'TorpedoesPerMinuteWithReloadBuffAllLaunchers'
  | 'TorpedoDamagePerMinute' | 'TorpedoDamagePerMinuteAllLaunchers'
  | 'TorpedoDamagePerMinuteWithReloadBooster' | 'TorpedoDamagePerMinuteWithReloadBoosterAllLaunchers'
  | 'TorpedoDamagePerMinuteWithReloadBuff' | 'TorpedoDamagePerMinuteWithReloadBuffAllLaunchers'
  | 'FireChanceReduction' | 'FireZones' | 'FireDuration' | 'FireDamagePerSecond' | 'FireDamage'
  | 'FloodDuration' | 'FloodDamagePerSecond' | 'FloodDamage'
  | 'AaShortDps' | 'AaMediumDps' | 'AaLongDps'
  | 'AaShortRange' | 'AaMediumRange' | 'AaLongRange'
  | 'AaShortMounts' | 'AaMediumMounts' | 'AaLongMounts'
  | 'AaFlakCount' | 'AaFlakDamage' | 'AaRating';

export type DerivedUnit =
  | 'count' | 'hp' | 'hp/min' | 'm' | 's' | 'fires/min' | 'torpedoes/min' | '%' | 'ratio' | 'hp/s' | 'km';

export interface Cost { xp?: number; gold?: number; cr?: number }

export interface ModifierValue {
  name: string;
  value?: number;
  speciesValues?: Record<string, number>;
}

export interface Trigger {
  kind: 'binary' | 'stacking' | 'heat' | 'healthScaled';
  key?: string;
  descKey?: string;
}

export interface AppliesTo {
  ships?: string[];
  excludes?: string[];
  shipTypes?: string[];
  tiers?: number[];
  nations?: string[];
  /** P3: 客户端 isModApplicable 也按 group 判定（空数组 ≠ 全匹配）。 */
  groups?: string[];
}

// ── view ────────────────────────────────────────────────────────────

export interface ViewRow {
  key: string;
  labelKey: string;              // 界面 i18n key（不带 @）
  labelArgs?: Record<string, unknown>;
  value: number | string | boolean; // boolean 只配 format=bool
  format: ViewFormat;
  unit?: string;
  positive?: boolean;
}

export interface ViewBlock { key: string; titleKey?: string; rows?: ViewRow[] }

export interface ViewSection { key: string; blocks?: ViewBlock[] }

export interface View { sections: ViewSection[] }

// ── manifest.json ───────────────────────────────────────────────────

export interface ManifestSource {
  fileName: string;
  bytes: number;
  sha256: string;
  modifiedAt?: string;
  pickleProtocol: number;
}

export interface ManifestCounts {
  entities: number;
  ships: number;
  shipFiles: number;
  metaTables: number;
  warnings: number;
}

export interface ManifestMeta {
  shipsIndex?: string;
  equipment?: string;
  signals?: string;
  talents?: string;
  commanders?: string;
  skillGrid?: string;
  modifierMeta?: string;
  techTree?: string;
}

export interface ManifestReport {
  unknownEntityTypes?: Record<string, number>;
  unknownModifiers?: string[];
  stockFallbacks?: number;
  missingComponents?: number;
}

export interface Manifest {
  schema: 1;
  version: string;
  compiledAt: string;
  source: ManifestSource;
  counts: ManifestCounts;
  meta: ManifestMeta;
  warnings: string[];
  report?: ManifestReport;
  partial?: boolean;
  partialOnly?: string[];
}

// ── ships/<shipId>.json ─────────────────────────────────────────────

export interface ShipDurability { health?: number; torpedoProtection?: number }
export interface ShipMobility { speed?: number; turningRadius?: number; rudderTime?: number }
export interface ShipUnderwaterMobility { periscopeSpeed?: number; speed?: number; rudderTime?: number; buoyancySpeed?: number }
export interface ShipArmor { min?: number; max?: number }
export interface ShipBattery { capacity?: number; regeneration?: number }

export interface ShipMainGun {
  caliber?: number;
  numBarrels?: number;
  numGuns?: number;
  rotationSpeed?: number;
  rotationTime?: number;
}

export interface ShipShell {
  name?: string;
  ammo?: 'HE' | 'AP' | 'CS' | string;
  damage?: number;
  caliber?: number;
  speed?: number;
  penetration?: number;
  burnChance?: number;
  floodChance?: number;
  maxAmmo?: number;              // -1 = 无限
  disabledUnderwater?: boolean;
}

export interface ShipArtillery {
  reloadTime?: number;
  range?: number;
  dispersion?: number;
  dispersionVertical?: number;
  ammoSwitchTime?: number;
  gun?: ShipMainGun;             // 只描述第一座；混装炮塔看 mounts
  shells?: ShipShell[];
  sigma?: number;
  dispersionCurve?: DispersionCurve;
  mounts?: GunGroup[];
}

/** 散布曲线原始参数，公式见 05 §3.8。 */
export interface DispersionCurve {
  minRadius: number; idealRadius: number; idealDistance: number;
  radiusOnZero: number; radiusOnDelim: number; radiusOnMax: number; delim: number;
}

/** 参数完全相同的一组炮座；maxElevation 是仰角上限（度）；ammo 是弹药内部名。 */
export interface GunGroup {
  count: number; numBarrels?: number; caliber?: number;
  reloadTime?: number; rotationSpeed?: number; rotationTime?: number; maxElevation?: number;
  ammo?: string[];
}

export interface ShipSecondaryMount {
  caliber?: number;
  label?: string;
  reloadTime?: number;
  rotationSpeed?: number;
  rotationTime?: number;
  numBarrels?: number;
  numMounts?: number;
  dispersion?: number;
  dispersionVertical?: number;
  shell?: ShipShell;
  hardpoints?: string[];
  dispersionCurve?: DispersionCurve;
}

export interface ShipSecondaries { range?: number; mounts?: ShipSecondaryMount[]; sigma?: number }

export interface ShipLauncher {
  rotationSpeed?: number; rotationTime?: number; numBarrels?: number;
  reloadTime?: number; ammo?: string[];
}

export interface ShipTorpedo {
  name?: string;
  damage?: number;
  speed?: number;
  range?: number;
  visibility?: number;
  distanceOfMaxDamage?: number;
  isDamageIncreasing?: boolean;
  disabledUnderwater?: boolean;
}

export interface ShipTorpedoes { reloadTime?: number; launchers?: ShipLauncher[]; torpedoes?: ShipTorpedo[] }

export interface ShipFireControl { maxDist?: number }

export interface ShipVisibility {
  seaDetection?: number;
  seaDetectionOnFire?: number;
  airDetection?: number;
  airDetectionOnFire?: number;
  detectionInSmoke?: number;
  mainGunRangeDetection?: number;
  secondaryRangeDetection?: number;
  periscopeDepthDetection?: number;
}

export interface ShipConsumable {
  key?: string;
  name?: string;                 // IDS_...
  type?: string;                 // 枚举标识，不带 @
  reloadTime?: number;
  workTime?: number;
  preparationTime?: number;
  charges?: number;              // -1 = 无限
  maxCapacity?: number;
  minWorkTime?: number;
  capacityRegen?: number;
  detectionRadius?: number;
  regenerationHpSpeed?: number;
  smokeRadius?: number;
  smokeLifetime?: number;
  fightersCount?: number;
  callFightersRadius?: number;
  callFightersTimeDelay?: number;
  callFightersTimeFromHeaven?: number;
  planeRegenerationRate?: number;
  group?: 'ship' | 'squadron';   // 决定吃哪组通用加成
  slot?: number;
  variant?: string;
  torpedoDetectionRadius?: number; // m
  speedBoost?: number;           // 以下系数都是 GameParams 原值
  artilleryRangeCoeff?: number;
  reloadCoeff?: number;
  torpedoReloadTime?: number;    // s
  aaDamageCoeff?: number;
  aaFlakCoeff?: number;
  /** 叫飞机的消耗品；半径 km，时间 s，不含加成。 */
  airSupport?: { planes?: number; radius?: number; attackDelay?: number; arrivalTime?: number };
  modifiers?: Record<string, number>;
}

export interface ShipBlueprint {
  durability?: ShipDurability;
  mobility?: ShipMobility;
  underwaterMobility?: ShipUnderwaterMobility;
  armor?: ShipArmor;
  battery?: ShipBattery;
  artillery?: ShipArtillery;
  secondaries?: ShipSecondaries;
  torpedoes?: ShipTorpedoes;
  fireControl?: ShipFireControl;
  visibility?: ShipVisibility;
  consumables?: ShipConsumable[];
}

export type ModuleSlotName = 'hull' | 'engine' | 'artillery' | 'torpedoes' | 'fireControl';

export interface ModuleOption { key: string; name?: string; cost?: Cost }
export interface ModuleSlot { slot: ModuleSlotName | string; baseline?: string; top?: string; options?: ModuleOption[] }
export interface ShipModules { slots?: ModuleSlot[] }

export interface StockStatRow { stat: TtxStat; qualifier?: string; value: number }
export interface StockDerivedRow { stat: DerivedStat; qualifier?: string; value: number; unit: DerivedUnit; consumable?: string }
export interface ShipStockStats { rows?: StockStatRow[]; derived?: StockDerivedRow[] }
export interface ShipStats { stock?: ShipStockStats }

export interface ShipHullExtras {
  tonnage?: number; length?: number; width?: number; height?: number;
  deckHeight?: number; draft?: number; enginePower?: number;
}
export interface ShipModuleHp {
  group?: 'artillery' | 'secondary' | 'aa' | 'torpedoes' | string;
  caliber?: number; hp?: number; reloadTime?: number; count?: number;
}
export interface ShipExtras { hull?: ShipHullExtras; moduleHp?: ShipModuleHp[] }

export interface PrioritySector { instantDamage?: number; strength?: number; duration?: number; cooldown?: number }

// ── variants / ammo（05 §3.8）：各型号的数值与弹药原始参数，都不含加成 ──

export interface ShipVariants { hulls: HullVariant[]; artillery: ArtilleryVariant[]; torpedoes: TorpedoesVariant[] }

export interface HullVariant {
  key: string;
  durability?: ShipDurability;
  mobility: MobilityVariant[];
  underwaterMobility?: ShipUnderwaterMobility;
  armor?: ShipArmor;
  battery?: ShipBattery;
  secondaries?: ShipSecondaries;
  /** 不含 mainGunRangeDetection：= max(seaDetection, 当前主炮射程) */
  visibility?: ShipVisibility;
  submarineVisibility?: Record<string, number>; // 潜艇深度状态 → km
  survivability?: Survivability;
  antiAir: AntiAir[];
  airStrikes: ShipAirStrike[];
  depthCharges?: ShipDepthCharges;
  hull?: ShipHullExtras;
  moduleHp: ShipModuleHp[];      // 副炮、防空炮
}

/** engine 缺失 = 没有引擎选项。reverseSpeed 是经验式。 */
export interface MobilityVariant {
  engine?: string; speed?: number; reverseSpeed?: number; turningRadius?: number; rudderTime?: number;
}

export interface ArtilleryVariant {
  key: string; fireControl?: string; hulls: string[]; card: ShipArtillery; moduleHp: ShipModuleHp[];
}

export interface TorpedoesVariant {
  key: string; hulls: string[]; singleShot?: boolean; card: ShipTorpedoes; moduleHp: ShipModuleHp[];
}

export interface Survivability { sections: HullSection[]; fire: DamageNode[]; flood: DamageNode[] }

/** hp 缺失 = 没有上限（占位值）。regenRatio 0..1。 */
export interface HullSection {
  key: 'citadel' | 'casemate' | 'bow' | 'stern' | 'superstructure' | 'auxiliaryRooms' | 'hull';
  hp?: number; regenRatio?: number;
}

/** 一个起火点 / 进水点；damagePerSec 是每秒扣最大血量的百分比。 */
export interface DamageNode { coeff?: number; damagePerSec?: number; duration?: number }

/** artillery 缺失 = 装哪种主炮都一样；否则只对列出的主炮成立。 */
export interface AntiAir { artillery?: string[]; bands: AntiAirBand[]; flak: Flak[]; prioritySector?: PrioritySector }
export interface AntiAirBand {
  band: 'short' | 'medium' | 'long';
  auras: { damage?: number; dps?: number; hitChance?: number; minRange?: number; maxRange?: number }[];
  mounts: { name?: string; titleKey?: string; caliber?: number; numBarrels?: number; count?: number }[];
}
export interface Flak { band: string; bursts?: number; damage?: number; hitChance?: number; minRange?: number; maxRange?: number }

export interface Ammo {
  titleKey?: string;
  species?: 'Artillery' | 'Torpedo' | 'Bomb' | 'SkipBomb' | 'Rocket' | 'DepthCharge' | string;
  ammoType?: string;
  alphaDamage?: number; damage?: number;
  caliber?: number;              // mm
  speed?: number;                // 炮弹初速 m/s；鱼雷 kn
  /** 只在不是 1 时有：弹道按 speed 算，飞行时间除以它 */
  timeFactor?: number;
  mass?: number; airDrag?: number; krupp?: number;
  penetration?: number;          // HE / SAP 固定穿深；AP 不给
  fuseTime?: number; armingThreshold?: number;
  ricochetAngle?: number; alwaysRicochetAngle?: number;
  isCapped?: boolean; capNormalizeMaxAngle?: number;
  burnChance?: number; floodChance?: number; // 0..1 原值，可能是负数
  range?: number;                // km
  visibility?: number;           // km
  armingTime?: number; armingDistance?: number; // s / m
  isDeepWater?: boolean; torpedoType?: number;
  damageByDistance?: { distance: number; coeff: number }[]; // m，从引信解除处算起
}

// ── aircraft（05 §3.7）────────────────────────────────────────────────

export interface ShipOrdnance {
  name?: string; kind?: string; species?: string; ammoType?: string;
  alphaDamage?: number; damage?: number; burnProb?: number; floodChance?: number; hePenetration?: number;
  bulletDiameter?: number; bulletMass?: number; bulletSpeed?: number; speed?: number; maxDist?: number;
  fallingTimeCoef?: number;
}

export interface ShipPlane {
  name?: string; role?: string; subtypes?: string[];
  squadronSize?: number; attackFlightSize?: number; attackCount?: number; projectilesPerAttack?: number;
  attackCooldown?: number; speedWithOrdnance?: number; angleOfDive?: number;
  hangarRestore?: { planes?: number; time?: number };
  ordnance?: ShipOrdnance;
  titleKey?: string; health?: number; minSpeed?: number; maxSpeed?: number;
  boostTime?: number; boostReload?: number; visibility?: number;
  preparationTime?: number; aimingTime?: number; attackInterval?: number;
  maxOnDeck?: number; startOnDeck?: number;
  damageTakenCoeff?: number; attackerDamageTakenCoeff?: number;
  consumables?: ShipConsumable[];
}

export interface ShipSquadron { slot: string; upgrade?: string; stock: boolean; planes?: ShipPlane[] }

export interface ShipAirStrike {
  planes?: string[]; aircraft?: ShipPlane[]; charges?: number; reloadTime?: number;
  maxDist?: number; minDist?: number; maxFlightDist?: number;
  timeBetweenShots?: number; timeFromHeaven?: number; flyAwayTime?: number; climbAngle?: number;
}

export interface ShipDepthCharges {
  maxPacks?: number; reloadTime?: number; numShots?: number;
  launchers?: { hardpoint?: string; numBombs?: number; ammo?: string[] }[];
}

export interface ShipAircraft { squadrons?: ShipSquadron[]; airStrikes?: ShipAirStrike[]; depthCharges?: ShipDepthCharges }

export interface NextShip { name?: string; index?: string; requires?: Cost }

export interface ShipVo {
  schema: 1;
  id: number;
  index: string;
  name: string;                  // IDS_<index>
  tier: number;
  group?: string;
  type?: string;
  species?: string;
  nation?: string;
  isPaperShip?: boolean;
  cost?: Cost;
  nextShips?: NextShip[];
  blueprint?: ShipBlueprint;
  modules?: ShipModules;
  stats?: ShipStats;
  view?: View;
  extras?: ShipExtras;
  aircraft?: ShipAircraft;
  specialAbilities?: Record<string, unknown>; // 形状见 05 §3.7
  prioritySector?: PrioritySector;
  variants?: ShipVariants;
  ammo?: Record<string, Ammo>;   // 键 = 弹药内部名
}

// ── meta/*.json ─────────────────────────────────────────────────────

export interface ShipsIndexEntry {
  id: number; index: string; name: string; tier: number;
  species?: string; nation?: string; group?: string;
}

export interface ShipsIndex { schema: 1; ships: ShipsIndexEntry[] }

export interface Modernization {
  key: string; name?: string; description?: string; icon?: string;
  slot?: number; unique?: boolean;
  appliesTo?: AppliesTo;
  modifiers?: ModifierValue[];
  triggers?: Trigger[] | null;
}

export interface SkillTraits {
  /** 技能 excludedConsumables：reloadFactor 不作用的消耗品类型 */
  reloadExcludedConsumables?: string[];
  /** 技能 fireResistanceEnabled：防火专家，起火点减 1 */
  mergesFireZones?: boolean;
}

export interface Skill {
  key: string; name?: string; nameAlt?: string; description?: string; icon?: string;
  tier?: number; species?: string[]; epic?: boolean;
  /** 各舰种里最高的点数；各舰种不一样时看 pointsBySpecies */
  points?: number; pointsBySpecies?: Record<string, number>;
  modifiers?: ModifierValue[];
  triggers?: Trigger[];
  /** 客户端把它当触发型技能展示（uiTreatAsTrigger） */
  uiTrigger?: boolean;
  triggered?: TriggeredEffects;
  traits?: SkillTraits;
}

/** 满足触发条件后才有的加成；不能和 Skill.modifiers 一起折叠 */
export interface TriggeredEffects {
  modifiers?: ModifierValue[];
  /** 仅第一次触发 */
  firstTimeModifiers?: ModifierValue[];
  /** 按次数分档，每一档是这一次新增的 */
  stages?: { count: number; modifiers: ModifierValue[] }[];
}

export interface EquipmentTable { schema: 1; modernizations: Modernization[]; skills: Skill[] }

export interface Signal {
  key: string; name?: string; description?: string; icon?: string;
  sortOrder?: number; modifiers?: ModifierValue[];
}
export interface SignalsTable { schema: 1; signals: Signal[] }

export interface Talent {
  key: string; name?: string; description?: string; commander?: string; icon?: string;
  modifiers?: ModifierValue[]; triggers?: Trigger[];
}
export interface TalentsTable { schema: 1; talents: Talent[] }

/** 天赋触发条件，字段名沿用 GameParams */
export interface TalentActivation {
  type: string;
  ribbons?: number[]; damageTypes?: string[];
  /** requiredCount / damageIncrement / thresholdPerMaxHealth…；为 0 的省略 */
  values?: Record<string, number>;
  /** 要同时满足的子条件（AllInGroupActivator） */
  parts?: TalentActivation[];
}

/** 分档天赋的一档。展示用 modifiers 叠上 totals */
export interface TalentLevel {
  /** 这一档改掉的条件数值 */
  activation?: Record<string, number>;
  /** 激活这一档时新增的加成 */
  modifiers?: ModifierValue[];
  /** 到这一档为止的累计值，只列和 modifiers 不同的 */
  totals?: ModifierValue[];
}

export interface CommanderUniqueSkill {
  key: string;
  /** 对应 talents.json 的 key */
  talent?: string;
  battleGroup?: string; sortIndex?: number; maxTriggers?: number;
  trigger?: string; activation?: TalentActivation;
  modifiers?: ModifierValue[];
  /** 第 N 项 = 第 N 档 */
  levels?: TalentLevel[];
}

/** 和 equipment.skills[] 标准版不同的技能；整体替换同名字段，缺省 = 没有 */
export interface SkillOverride {
  key: string; epic?: boolean;
  modifiers?: ModifierValue[]; triggered?: TriggeredEffects; traits?: SkillTraits;
}

export interface Commander {
  /** GameParams 数字 id，回放里的 commander_id */
  id: number; index: string;
  key: string; name?: string;
  /** 人名的 IDS key，译文优先查它，查不到再查 name */
  personName?: string;
  nation?: string;
  /** 能指挥的国家；空 = 不限 */
  nations?: string[];
  unique?: boolean;
  /** 联动 / 活动标识；普通舰长省略 */
  peculiarity?: string;
  talents?: string[]; skills?: string[];
  skillOverrides?: SkillOverride[];
  uniqueSkills?: CommanderUniqueSkill[];
  icon?: string;
}
export interface CommandersTable { schema: 1; commanders: Commander[] }

export interface SkillGridCell { key: string; tier?: number; column?: number; group?: string }
export interface SkillGrid { rows: SkillGridCell[][] }
export interface SkillGridTable { schema: 1; grids: Record<string, SkillGrid> }

export interface ModifierMeta {
  op: 'mul' | 'add' | 'max' | 'min';
  base: number;
  measure?: string;
  digits?: number;
  positive?: boolean;
  titleKey?: string;
}
export interface ModifierMetaTable { schema: 1; modifiers: Record<string, ModifierMeta> }

export interface TechTreeShip {
  id: number; index?: string; name?: string; tier?: number;
  group?: string; species?: string; nation?: string;
  cost?: Cost; next?: number[];
}
export interface TechTreeNode { nation?: string; species?: string; ships?: TechTreeShip[] }
export interface TechTreeTable { schema: 1; nations: TechTreeNode[] }