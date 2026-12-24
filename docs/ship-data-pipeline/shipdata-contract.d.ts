// shipdata-contract.d.ts — P0 契约草案（2026-12-21）
// 与 Java `com.shinoaki.wowsreplay.shipdata.emit.*` record 逐字段对齐；契约源 = 05-output-contract.md。
// 仅类型声明（无运行时代码）；P6 迁移到 wows-replays-web/src/services/shipdata/types.ts。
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
  value: number | string;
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
  gun?: ShipMainGun;
  shells?: ShipShell[];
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
}

export interface ShipSecondaries { range?: number; mounts?: ShipSecondaryMount[] }

export interface ShipLauncher { rotationSpeed?: number; rotationTime?: number; numBarrels?: number }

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
  name?: string;                 // @IDS_...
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
export interface ModuleSlot { slot: ModuleSlotName | string; baseline?: string; options?: ModuleOption[] }
export interface ShipModules { slots?: ModuleSlot[] }

export interface StockStatRow { stat: TtxStat; qualifier?: string; value: number }
export interface StockDerivedRow { stat: DerivedStat; qualifier?: string; value: number; unit: DerivedUnit; consumable?: string }
export interface ShipStockStats { rows?: StockStatRow[]; derived?: StockDerivedRow[] }
export interface ShipStats { stock?: ShipStockStats }

export interface ShipHullExtras { tonnage?: number; length?: number; width?: number; height?: number }
export interface ShipModuleHp { group?: string; caliber?: number; hp?: number }
export interface ShipExtras { hull?: ShipHullExtras; moduleHp?: ShipModuleHp[] }

export interface NextShip { name?: string; index?: string; requires?: Cost }

export interface ShipVo {
  schema: 1;
  id: number;
  index: string;
  name: string;                  // @IDS_<index>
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
  tier?: number; species?: string[]; points?: number; epic?: boolean;
  modifiers?: ModifierValue[];
  triggers?: Trigger[];
  traits?: SkillTraits;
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

export interface CommanderUniqueSkill { key: string; modifiers?: ModifierValue[]; trigger?: string }

export interface Commander {
  key: string; name?: string; nation?: string; unique?: boolean;
  talents?: string[]; skills?: string[];
  skillInstances?: Record<string, number>;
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