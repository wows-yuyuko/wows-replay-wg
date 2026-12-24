# 07 · 前端改造与服务端 calc 接口（wows-replays-web）

> 状态：**P6 未开始（设计稿）；P3 ✅ 已实现（2026-12-21）** · 更新 2026-12-21
> 消费方：`wows-replays-web` · 服务端：`WowsToolsModule` 的 `POST /public/wows/ship/calc`
> **主线：Java 侧契约与引擎先定，前端只消费。** 前端只做三件事：渲染后端给的 `view`、把用户选择发给 `calc`、把 IDS 文本送进语言包；不实现公式、不折叠 modifier。
> 依赖：[03 TTX 引擎](./03-ttx-engine.md) · [04 修正规则](./04-modifiers-and-effects.md) · [05 产物契约](./05-output-contract.md) · [06 库 API 与文件 I/O](./06-library-api-and-io.md)

---

## 0. 现状与边界（以代码为准）

| 层 | 状态 | 已有 / 缺什么 |
|---|---|---|
| 契约 record / 枚举 | ✅ P0 | `emit.ShipVo`（`Blueprint` / `Modules` / `Stats` / `View` 全嵌套 record）、`emit.View`、`view.ViewFormat`（17 个 format）、`emit.Manifest`、`ttx.TtxStat`(81)、`derived.DerivedStat`(51)、`derived.DerivedUnit`(11) |
| 单船计算引擎 | ✅ P2 | `ttx.Selection`、`ttx.ModifierBundle`、`ttx.Orchestrator.shipStats(...)`、`derived.Derived.core(...)`、`ttx.ShipStats.toBlueprint()`、`DerivedRow.toShipVo()` |
| `view` 生成 / 产物写出 | ⬜ P4 | `view` 包只有 `ViewFormat`；没有 `ViewBuilder`；`api.ShipDataCompiler.compile(...)` 仍是 stub → **当前没有 `view` 的生产者** |
| 选项数据源 / meta 表 | ✅ P3 → 2026-12-25 只保留数据源 | `build/` 现存 `ModifierCatalog` / `OptionExtractor` / `SkillGrid` / `TechTree`；**`Build` / `BuildEffects` / `EffectiveModifiers` 已删，折叠交外部实现**；meta 已由 P4 写出（09 §8、§10.19） |
| 消耗品 / AA / 特殊能力 / 其余 42 derived | ⬜ P5 | `ShipStats.consumables` 恒 null；`Derived` 只覆盖 9 个核心 |
| `calc` 接口、`shipdata/` 前端服务层、两个新面板 | ⬜ P6 | 本文即其设计；`wows-replays-web` 旧 `ship-data.ts` 等仍在 |

**先读这一句**：Java 类型（P0/P2）已经定了前端要消费的**形状**，选项折叠（P3）已实现；但 `view` 的生产（P4）、`calc` 服务与前端切换（P6）**都还没实现**。下文所有「前端会看到」的字段都是目标契约，不是今天就能跑的功能；开工顺序是 P4 → P6（P3 ✅ 已就绪），前端不能先于 Java 的 `view` 契约落地。

---

## 1. 删除清单（P6 执行；现状仍在）

| 路径 | 现状 | 处置 |
|---|---|---|
| `src/services/ship-data.ts`（当前约 1,280 行） | `loadShip/loadProjectile/loadAircraft/loadHullInfo/loadMainGuns/buildShipStats/pickConfig/...` | **删除**；功能由 Java 产物 + `view` 取代 |
| `public/static/wows-info/**`（当前工作区实测约 123MB：`extra` ≈85MB、`ships` ≈12MB、`pt` ≈19MB） | `ships/ projectiles/ aircrafts/ abilities/ skills/ modernizations/ extra/ pt/ ships-hull.json equipment.json ...` | **删除**（仓库不再携带；部署不再下发） |
| `src/services/ids-translate.ts` 的语言包加载 / 缓存 | 读 `/static/wows-info/wowsinfo-commit.json` + `wowsinfo-lang.zst` → IndexedDB | **保留查询/缓存逻辑**（IDS 文本还靠它）。把这两个语言包文件先迁到独立路径（如 `/static/wows-lang/`）并改 `WOWS_INFO_DIR`；语言包不属于本管线（D7） |
| `ShipDetailPage.vue` 内的解析与业务判断 | `pickConfig` / `build*` 调用 / `applyModifiers`（17-key switch） / `loadMainGuns` / `getHullArmorZones` 等 | **删除**；页面改为渲染 `view`，选择变化时调 `calc` |
| `src/services/skill-format.ts` 的 GameParams 解析 | `modifiersToEffects` 等 | 删除解析部分；展示助手按 `meta/modifier-meta.json` 重写或删除 |
| `src/services/ballistics.ts` | 穿深/弹道交互（`ShellSpec` 输入） | **保留**；输入改成 `blueprint.artillery.shells[]` 的字段，不再读原始 GameParams |
| `public/config/consumables.json`、`modifier-settings.json`、`skill-*.json` | 旧静态配置 | **删除**：消耗品参数并入单船 `blueprint.consumables[]` / 机组数据；修饰符显示改 `meta/modifier-meta.json`；技能网格改 `meta/skill-grid.json` |
| `public/config/armor-summary.json` | 舰体 hover 的舰首/舰尾/甲板部位装甲（来自装甲模型，非 GameParams） | **不归本管线（D10）**：由其它项目提供，前端继续对接外部来源；本管线不产出、不解析装甲模型 |
| `scripts/gen_*.py` 及旧生成链 | Python 生成脚本 | 不再维护（逻辑迁 Java；脚本归档删除） |
| 其它仍 `import 'ship-data'` / `fetch('/static/wows-info/...')` 的组件 | `ShipSpecSheet.vue`、`TechTreePanel.vue`、`CaptainSkillGrid.vue`、`ShipStatsPanel.vue`、`BallisticsCurve.vue`、`DataToolsPanel.vue`、`ShipSpecs.vue`、`ShipConfig.vue` 等 | 改为读 `meta/*` + `ship-data-api`；`ShipStatsPanel` 由 `ShipDataPanel` 取代。**P6 前先全仓 grep**（`/static/wows-info`、`ship-data`、`armor-summary`、`consumables.json`），以实际命中为准 |

> **保留**：`ship-type.ts`（舰种图标/名称映射）、`ship-dict.ts`、模型查看器（`ship-model-*`）、`ballistics.ts` 的公式主体、i18n `datatools.ship.*` 文案（`labelKey` 仍用它们）。

---

## 2. 新增文件与结构

```
src/services/shipdata/
├─ types.ts            // 契约类型：与 05 / Java emit.* 逐字段对照（ShipVo、ViewSection/ViewRow、Manifest、MetaTables、CalcRequest/CalcResponse）
├─ ship-data-api.ts    // 静态产物加载：loadManifest / loadShipIndex / loadShipDetail / loadMeta
├─ ship-calc-api.ts    // 交互重算：postShipCalc(req, opts) → POST /public/wows/ship/calc
└─ resolve-text.ts     // resolveText('IDS_…') + 语言包缓存
src/components/datatools/
├─ ShipDataPanel.vue       // 按 view.sections 渲染（stock 与 calc 返回的 view 同构复用）
├─ ShipModifierPanel.vue   // 模块/升级品/技能/信号旗/天赋选择 UI（选择变化 → 触发 calc 请求）
└─ ship-row-format.ts      // format 实现（int / sec2 / km1 / pct1 / ratio …）
```

- `types.ts` 是 `docs/ship-data-pipeline/shipdata-contract.d.ts`（P0 草案）的落点：P6 移到 `src/services/shipdata/types.ts`。**Java record 为源**，契约改动三处同步（05 §9）。
- `ShipDetailPage.vue` 保留外壳（英雄区、模型入口、分区容器），内部用 `ShipDataPanel` + `ShipModifierPanel`；`ShipSpecSheet` 直接吃 `meta/ships-index.json` 的条目 + 按需 `loadShipDetail`。
- **不再有** `formulas.ts` / `modifier-fold.ts`：前端不参与数值计算。
- `ship-data-api.ts` 与 `ship-calc-api.ts` 分开：前者只读静态 `out/`，后者只打服务端接口；缓存/错误/取消策略互不牵连。

---

## 3. 静态数据加载

### 3.1 ship-data-api.ts

```ts
export interface Manifest { schema: number; version: string; compiledAt: string;
  source: { fileName: string; bytes: number; sha256: string; modifiedAt?: string; pickleProtocol?: number };
  counts: Record<string, number>; meta: Record<string, string> }

const BASE = '/shipdata'          // 可配：public/config/api.json 的 shipDataBase（默认 /shipdata）

loadManifest(): Promise<Manifest>                 // GET ${BASE}/manifest.json（ETag / no-cache）
loadShipIndex(): Promise<ShipsIndex>              // meta/ships-index.json
loadShipDetail(shipId: number): Promise<ShipVo>   // ships/${shipId}.json
loadMeta<K extends keyof MetaTables>(name: K): Promise<MetaTables[K]>  // manifest.meta 里存在的表
```

- **产物从哪来**：`out/` 由库 API `api.ShipDataCompiler.compile(CompileOptions)` 写出（06；P4 实现，当前 stub）。前端不关心谁在何时生成，只认 `manifest.version` / `sha256`。
- **基址**：`public/config/api.json` 可选 `shipDataBase`（默认 `/shipdata`）；本地开发把一次编译的 `out/` 放到 `public/shipdata`（**不进 git**，加 `.gitignore`），或走 Vite 代理。
- **首屏**：`loadManifest` → `loadShipDetail(id)` → `loadMeta(...)`（只取 `manifest.meta` 里声明的表；meta 全局只取一次）→ 直接用 `ShipVo.view` 渲染，**不先调 calc**。
- **缓存**：内存 `Map`（会话级）+ 可选 IndexedDB（按 `manifest.version` + `sha256` 前缀分区）；同船并发请求用 in-flight Promise 去重；`manifest.version` 变了整体失效并清缓存。
- **失败**：`ships/<id>.json` 404 / JSON 解析失败 → 页面「该舰数据暂缺」+ 重试；`meta` 缺省（manifest 未声明）→ 不请求、功能降级、不报错。
- `meta` 的路径一律用 `manifest.meta.*`（表可裁剪，05 §2），不要自己拼。
- `manifest.counts` / `warnings` / `report` 只做诊断展示（可选）；缓存键用 `version` + `sha256`。

### 3.2 resolve-text.ts（文本 key 的落点）

```ts
export function resolveText(v: unknown): unknown {
  if (typeof v !== 'string' || !v.startsWith('IDS_')) return v   // 2026-12-25：原始 IDS key，无 @ 前缀
  const hit = lookupLang(v)              // 现有语言包（5 语言，localeToLangKey 映射）
  return hit ?? v                        // 查不到：显示 IDS key（暴露缺失）
}
```

- 只处理**文本字段**（原始 IDS key，05 §4）；`labelKey` / `titleKey` 是界面 i18n key，直接 `t(...)`。
- 渲染前对 VO 的文本字段统一 `resolveText`；**不要把 `IDS_…` 当 i18n key 传给 `t()`**。
- 语言包：沿用现有 JSON / 缓存（D7，不新增语言包管线）。现状 `ids-translate.ts` 读 `/static/wows-info/wowsinfo-lang.zst` + `wowsinfo-commit.json` → 删 `wows-info/**` 前先迁出这两个文件并改 `WOWS_INFO_DIR`（§1）。
- 技能名：后端出 `name` 主 key 与 `nameAlt`（旧拼写 fallback，05 §4）；主 key 查不到再查 `nameAlt`（`resolveSkillName(skill)` 小工具）。
- 缺 key 时回退显示 `IDS_…`（原 key），不显示空白。

---

## 4. 页面渲染（ShipDataPanel）

- 输入：`view`（来自 `ShipVo.view`，或 `calc` 响应的 `view`，两者同构）。
- 遍历 `view.sections → blocks → rows`：
  - `block.titleKey` → `t(titleKey)`；`section.key` / `block.key` 只做图标或自定义渲染 hint（可选）。
  - `row.labelKey` → `t(row.labelKey, row.labelArgs)`（界面文案，不是 IDS 文本）。
  - `row.value` → 按 `row.format` 格式化（`ship-row-format.ts`），再拼 `row.unit`。
  - `row.positive` → 只影响「越大越好」的着色，不改数值。
- `format` 合法值来自 `view.ViewFormat`（17 个）：`int, dec0, dec1, dec2, km1, km2, sec1, sec2, kn0, kn1, m0, mm0, pct0, pct1, ratio, bool, raw`。**未知 `format` → 按 `raw` 原样输出**（防御未来新增值）。
- `row.value` 若为 IDS 文本（`raw`），先 `resolveText`。
- 页面**不做**「有鱼雷才显示 / 没主炮就隐藏」之类的业务判断：后端没数据就不生成该 block/row。
- 行节点带稳定 `data-row-key`（= `row.key`）供 E2E 断言；样式复用旧 `ShipDetailPage` 的视觉/CSS 类。
- 同一个组件复用于 stock 与 calc：**后端换 view，前端整体替换**，不在组件里做 diff 合并。

---

## 5. 交互（ShipModifierPanel → POST /public/wows/ship/calc）

### 5.1 前端状态

```ts
// 5 槽选择：字段名与 ttx.Selection 完全一致；初始值 = modules.slots[].baseline
type Slot = 'hull' | 'engine' | 'artillery' | 'torpedoes' | 'fireControl'
type Selection = Record<Slot, string | null>

// 其它多选：key 来自 meta（equipment.modernizations / equipment.skills / signals / talents）
selectedModernizations: Set<string>
selectedSkills: Set<string>
selectedSignals: Set<string>
selectedTalents: Set<string>
```

- 初始：`modules.slots[]` 每槽取 `baseline`；槽不存在 → `null`。**别按 key 名字猜 stock**（名字带 `_STOCK` 不一定是 baseline，以 `modules.slots[].baseline` 为准）。
- 可选项：`meta/equipment.json`（`modernizations` / `skills`）、`meta/signals.json`、`meta/talents.json`，按 `appliesTo`（ships/excludes/shipTypes/tiers/nations/groups）筛选；技能按 species 归属显示。
- `modifier-meta.json` 只用于渲染「+10% 射程」这类修饰说明（`measure/digits/positive`），**不参与计算**。
- 这些 meta 表由 P3 的 `build/` 产出（内存表，P4 写成 `meta/*.json`）；在 P4 写出与 calc 接通前，`ShipModifierPanel` 只能先做模块选择（`selection`），不能假装技能/升级品已经可用。
- 可选输入：`triggers`（条件型技能）、`health`（层数/血量型）在 P3 的 `Build` 中已占位（`allTriggersMet` / `healthPercent`），P5 才启用；**P6 初版不传**。

### 5.2 请求流程（无本地公式）

```
用户改变任一选择
   → 组装 CalcRequest（§5.3）
   → 120ms 防抖（连点/拖选合并）
   → postShipCalc(req, { signal })              // AbortController 取消上一个未完成请求
   → 成功：以响应的 view 整体替换当前展示（与 ShipVo.view 同构）
   → 失败：保留上次结果 + 顶部轻提示「计算失败，点击重试」；选择状态不回滚
   → 只采纳最后一次请求的响应（Abort + 递增 seq 令牌，双保险）
「恢复默认」= 把 selection 还原成 baseline、清空其它选择 → 直接显示首屏 ShipVo.view（不发请求）
```

- **结果缓存**：以规范化请求（key 排序后的 JSON）为 key 的 LRU（如 50 条）；重复选择不重复请求。
- 加载态：面板级小 spinner 或行值淡出，不阻塞输入。
- 不把 `view` 行与旧值做逐行 diff 再 patch；整棵 `view` 替换（Vue 响应式会做最小更新）。

### 5.3 接口契约：POST /public/wows/ship/calc

**请求**（`application/json`）：

```jsonc
{
  "shipId": 3540956368,
  "selection": {                       // 对应 ttx.Selection；5 槽任一可 null/省略
    "hull": "PZUH819_HULL_TIANJIN",
    "engine": "PZUE819_ENG_TIANJIN",
    "artillery": "PZUA819_ART_TIANJIN",
    "torpedoes": null,
    "fireControl": "PZUS819_SUO_TIANJIN"
  },
  "modernizations": ["PCM086_Autonomy_Mod_II"],   // = equipment.modernizations[].key
  "skills": ["GMTURN"],                            // = equipment.skills[].key
  "signals": ["PCEF…"],                            // = signals[].key
  "talents": []                                    // = talents[].key
  // 可选（P5 条件/层数输入；P3 已占位，P6 初版不传）： "triggers": …, "health": 100
}
```

- `selection` 的 5 个字段名 = Java `ttx.Selection(String hull, String engine, String artillery, String torpedoes, String fireControl)` 的 record 分量。**不发明 `modules` 这层包装**（旧稿的 `modules` 改名 `selection`）；`ShipVo.modules` 是「可选模块清单」，两者不是一回事。
- **空选择的语义**（与验收一致）：
  - `selection` 整体省略 / `null` → 服务端按 `Selection.stock(ship)` 算（= stock 卡）。
  - 给了 `selection` 对象 → 逐槽照用；缺省/null 就是该槽不选；要 stock 某槽就显式传 `baseline`。
  - 前端首屏总是拿 `modules.slots[].baseline` 组满 5 槽，所以「全部 baseline」与「`selection` 省略」都是 stock；两条路径必须返回同一 view。
- `modernizations` / `skills` / `signals` / `talents`：**可选**，缺省 `[]`。字段名对齐 `meta/*` 与 04 的 `Build{ship, skills, modernizations, signals, …}`；旧稿的 `upgrades` 统一改叫 `modernizations`。
- `talents`：P3 起单列为 key 列表（不折）；注：`Build` / `BuildEffects` 2026-12-25 已删，calc 折叠交外部实现。
- `triggers` / `health`：P5 条件 / 层数型技能输入；P3 的 `Build` 已用 `allTriggersMet=false` / `healthPercent=100` 占位，形状未定，P6 初版不传。
- 未知 **top-level** 字段忽略（前向兼容）；未知 **selection** 槽位/选项 key 是非法请求（400）。

```ts
interface CalcRequest {
  shipId: number
  selection?: Partial<Selection> | null
  modernizations?: string[]
  skills?: string[]
  signals?: string[]
  talents?: string[]
}
interface CalcData {
  version: string
  shipId: number
  view: View
  ignored?: string[]
}
```

**响应成功**（`WowsToolsModule` 统一 `Result<T>` 外壳，这里只写 `data`）：

```jsonc
{
  "code": 200,
  "message": "success",
  "data": {
    "version": "15.10.0",              // 引擎所用产物 manifest.version
    "shipId": 3540956368,
    "view": { "sections": [ /* 与 ShipVo.view 完全同构，行值已按选择算好 */ ] },
    "ignored": ["PCM999_Unknown"]       // 可选：被忽略的未知升级品/技能/信号旗/天赋 key
  },
  "time": 1766, "support": [ ]          // Result<T> 既有字段，照旧
}
```

**错误与校验**（遵循 `WowsToolsModule` 既有约定：**HTTP 200 + `Result.code` 业务码**，异常走 `SystemExceptionAdvice`）：

| `code` | 场景 | 前端处理 |
|---|---|---|
| 200 | 成功 | 用 `data.view` 替换 |
| 400（`ID_400` / `ID_543`） | `shipId` 缺失/非法；`selection` 槽位或选项 key 不在该船可选清单；请求体 JSON 非法 | 提示 `message`，保留旧 view |
| 404（`ID_404`） | `shipId` 不在产物 | 提示「该舰数据不存在」 |
| 5000（`SYSTEM_ERROR`） | 引擎异常 / 产物未加载 | 通用失败提示 + 重试 |
| HTTP 非 200 | 网关、服务不可用 | 同「计算失败，点击重试」 |

- 未知 **升级品/技能/信号旗/天赋 key**：**忽略并照常返回 200**，在 `data.ignored[]` 列出（前向兼容新版本 key）；未知 `selection` 选项 key 不忽略（400）——那是选错了模块，不能悄悄换成 stock。
- 版本不一致：响应带 `version`；前端与本地 `manifest.version` 比较，不一致时清缓存并刷新 manifest 后重试一次（或只记日志，按 P6 实施定）。
- 响应只带 `view`（及 version/ignored），不带整份 `ShipVo`（几 KB～几十 KB）。
- 路由登记：`src/services/api-config.ts` + `public/config/api.json` 加 `shipCalc: '/public/wows/ship/calc'`（或按后端实际 controller 前缀）。
- 并发/幂等：纯读、同请求同结果；无需事务。

### 5.4 WowsToolsModule 侧实现（P6）

**依赖与数据源**

- 在 `WowsToolsModule` 的 `web-api` 里把 `wows-replay-wg-shipdata` 作为普通 Maven 依赖引入（连带 `wows-replay-wg-core`）。**本模块是被其它项目作为 Maven 依赖引入的库，不存在可执行入口**：`out/` 由调用方直接调 `api.ShipDataCompiler.compile(new CompileOptions(file, out, ...))` 写出（06；P4 实现），calc 直接调 Java 类。
- calc 需要**两份同版本输入，缺一不可**：
  1. 产物目录 `out/`（配置项建议 `wows.shipdata.dir`）：`manifest.json`、`meta/*`、`ships/<id>.json` —— 也是前端静态托管的同一份；
  2. 进程内的 `GameParamsIndex`：P2 引擎入口的入参是 `Ship` + `GameParamsIndex`
     （`Orchestrator.shipStats(Ship, Selection, ModifierBundle, int level, GameParamsIndex)`、`Derived.core(Ship, Selection, ShipStats, ModifierBundle, StockRanges)`）。`out/` 的 `blueprint` 只是 stock 结果、`modules` 只有 key/name/cost，**从 `out/` 反演不出 `Ship` / `Components`**。所以「只加载 out/ 就能重算」不成立（旧稿此处与代码不一致）。
     推荐：启动时读同一份 `GameParams.data` → `GameParamsFile.read` → `GameParamsPickleReader.read` → `GameParamsRoot.baseDict` → `GameParamsIndex.build` → 需要时 `ShipMapper.toShip`（实测 decode+index 1.75s，见 08 §4）；校验 `sha256(GameParams.data) == manifest.source.sha256`（并可校 `source.bytes`），不一致拒绝加载。
     备选：P4 在 `out/` 里增加可反序列化的引擎快照（当前没有这个契约/代码，P6 不做首选）。
- 启动装载：`manifest` → `meta/*` → `ships-index` 进内存；`ships/<id>.json` 按需读 + LRU。`manifest.source.sha256` 变化需整体重载（文件监听或定时检查；P6 最简：重启生效，并校验 index 与 manifest 同源）。
- 不要出现「静态 out 是新版、内存 index 是旧版」：`version` / `sha256` 必须来自同一次编译。

**`ShipCalcService`（薄封装，同一引擎）**

```text
calc(req):
  p = index.byId(req.shipId)                           // null 或 type != SHIP → 404
  ship = ShipMapper.toShip(p, index, new Fields(warnings))
  selection = req.selection == null ? Selection.stock(ship) : validate(req.selection, ship)  // 非法 → 400
  // ⚠ 2026-12-25：Build / BuildEffects 已从 shipdata 删除（shipdata 只提供数据源）
  //   选项 → ModifierBundle 的折叠是「外部实现」：读 equipment.json（modifiers/traits）+ modifier-meta.json（op/base）
  modifiers = externalFold(equipment, modifierMeta, ship, selection, req)   // 外部实现；shipdata 不提供
  stats = Orchestrator.shipStats(ship, selection, modifiers, ship.tier(), index)
  derived = Derived.core(ship, selection, stats, modifiers, Derived.StockRanges.fromStockCard(stats))
  view = ViewBuilder.build(stats, derived, ...)        // P4；与编译产物同一实现
  return { version: manifest.version, shipId: req.shipId, view, ignored }
```

- **与编译管线共用**：同一个 `Orchestrator`、`Derived`、`ViewBuilder`，同一份 `out/` 与同一个 `GameParamsIndex`；没有第二份公式。
- **一致性硬断言（P6 单测）**：`selection` 省略（stock）→ 返回的 `view` 与 `ships/<id>.json` 的 `view` **逐行相等**。
- **P6 最小可用**：`BuildEffects` 已于 2026-12-25 删除；折叠由外部实现（读 meta 数据源）完成。在外部折叠未接入前，只接受 `selection`、`modifiers = ModifierBundle.identity()`，先把「切 `B_Hull` 等模块」跑通。
- **性能/并发**：每次请求整卡重算（不做分区增量）；全量 1,246 船 `Orchestrator.shipStats` 0.24s、`stats+derived` 0.19s → 单船毫秒级（08 §4）。请求间无共享可变状态；`ShipMapper.toShip` 每次 new 一份 `Ship`，`Fields` 的 warnings 是请求内的。可选请求级 LRU（key = 规范化请求）。
- **鉴权**：走既有 `/public/wows/...` public 路由约定，无需登录。
- **错误映射**：非法请求 → 400 业务码；ship 不存在 → 404；引擎异常 → 5000；数据未加载 → 503/5000（P6 定）；日志带 `shipId` / `version`。
- **路由**：`WowsToolsModule` 的 `web-api` 里加 controller（如 `...controller.wows.ship`，`@RequestMapping("/public/wows/ship")` + `@PostMapping("/calc")`）。响应沿用 `Result<T>` + `SystemExceptionAdvice` 的 HTTP 200 + 业务码约定。

---

## 6. 其他组件接线

| 组件 | 新数据源 | 说明 |
|---|---|---|
| `TechTreePanel.vue` | `meta/tech-tree.json` + `meta/ships-index.json` | 不再遍历 `/static/wows-info`；悬浮预览 `ShipSpecSheet` 用 `loadShipDetail` |
| `ShipSpecSheet.vue` | `loadShipDetail` → `ShipVo.view` | 只展示几行关键值：复用 `ShipDataPanel` 的行渲染（或取 `view` 的前 N 行） |
| `CaptainSkillGrid.vue` | `meta/skill-grid.json` + `meta/equipment.json.skills` + `meta/commanders.json` + `meta/modifier-meta.json` | 网格布局与技能文案都来自 meta；技能名 `resolveSkillName(skill)` |
| `ShipDetailPage` 消耗品/升级品下拉 | `meta/equipment.json` / 单船 `blueprint.consumables` | 名称全部走 `resolveText` |
| `ballistics.ts` | `blueprint.artillery.shells[]` → `ShellSpec` | 保留原弹道公式；字段映射放在 `ShipDetailPage` 的转换函数里 |
| `ShipStatsPanel.vue`（旧） | — | 由 `ShipDataPanel` 取代；确认无引用后删除 |
| `DataToolsPanel.vue` / `BallisticsCurve.vue` | 原先 `fetch /static/wows-info/...`、`loadShip` / `loadMainGuns` | 改为 `loadShipDetail` + `blueprint`；P6 时按 07 §1 的 grep 清单处理 |

---

## 7. 部署与配置

- 产物目录：库 API 写出的 `out/` 作为静态资源部署到站点 `/shipdata/`（nginx/CDN 直接托管）。`manifest.json` 短缓存或 `no-cache`；`ships/<id>.json` 可长缓存 + 版本 query，或由 `manifest.version` 失效；`meta/*` 短缓存。
- **`WowsToolsModule` 必须能读到同一份 `out/`**（`wows.shipdata.dir`）**并且**加载同一份 `GameParams.data`（`wows.shipdata.gameParams`，用于建 `GameParamsIndex`）；两者都按 `manifest.source.sha256` 校验同源，避免「详情页新版、calc 旧版」（§5.4）。
- `public/config/api.json` 可加可选键 `shipDataBase: "/shipdata"`（本地开发指向 Vite 代理/静态目录）；`shipCalc` 按后端路由配置（`api-config.ts` 同步加字段）。
- 构建：`vite build` 不再复制 `wows-info`（当前 123MB）；删前确认没有其它页面引用。`wowsinfo-lang.zst` / `wowsinfo-commit.json` 先迁到独立路径（§1）。
- 产物生成与版本发布：不经任何可执行入口；由运维任务/应用启动任务调用 `api.ShipDataCompiler.compile(CompileOptions)`（P4）写到 `out/`，与静态发布用同一次产物（06）。回滚 = 切回上一份 `out/` 并让服务端加载同版本 index。
- 缓存失效：`manifest.version` + `sha256` 前缀；前端清 IndexedDB；CDN 用版本 query 或新目录。

---

## 8. 原方案 A（已作废，仅留档）

原备选方案 A：后端只下发 `blueprint` + modifiers + `modifier-meta` + 行公式 ID，前端用 TS 公式登记表按选择本地重算。D9 已否决：公式会存在 Java / TS 两套口径（与 D1「计算全部在 Java」冲突），前端还要重写公式与 modifier 折叠。只有在「必须纯静态、没有后端」时才值得重启评估；当前项目已有 `WowsToolsModule`，不采用。旧稿的 `formulas.ts` / `modifier-fold.ts` 不再设计。

---

## 9. 验收清单（P6）

**前置**（不满足则不能开始验收）：P4 的 `ViewBuilder` 能产出 stock `view` 且 `ShipVo.view` 已写入产物；meta 表需由 P4 写出；技能/升级品折叠需由**外部实现**完成（`BuildEffects` 2026-12-25 已删）。

1. 页面加载不请求 `/static/wows-info/*`（若外部项目仍按原路径提供 `armor-summary`，该请求保留）、不请求旧 `/config/{consumables,modifier-settings,skill-*}.json`（浏览器网络面板 / 探针确认）。
2. 抽样 5 艘船（驱逐 / 巡洋 / 战列 / 航母 / 潜艇）`ShipDataPanel` 渲染出后端提供的全部 blocks/rows，`format` 正确。
3. 切换 `B_Hull` 档位、升级品、技能、信号旗：发出 `POST /public/wows/ship/calc`（请求体与选择一致），响应 `view` 替换后受影响行变化、其余行不变；快速连点只应用最后一次响应（Abort + seq 生效）；失败保留旧值并可重试。
4. 空 selection 的 `calc`（`selection` 省略，或 5 槽 = baseline）返回的 `view` 与 `ships/<id>.json` 的 stock `view` 逐行一致（服务端单测断言 + 前端抽查）。
5. 5 语言切换：`@` 文本全部落到语言包对应文案；缺失 key 回退显示 `IDS_...`，不出现空白或 `@`。
6. 科技树悬浮、技能网格、消耗品列表、弹道交互（`ballistics.ts`）正常。
7. 旧代码删除后 `npm run typecheck`、生产构建通过；本地 dev 用假 `out/`（或直接放 `public/shipdata` 的本地产物）可跑；`WowsToolsModule` 能加载同一产物并响应 calc。
8. 错误路径符合 §5.3：非法 `selection` → 400 业务码并保留旧 view；未知升级品/技能 key → 200 + `ignored`；ship 不存在 → 404。
9. 版本不一致（响应 `version` ≠ 本地 `manifest.version`）时能刷新 manifest 重取或记日志，不展示错版数据。


---

## 附录：参考实现对照（非规范）

本文是前端/接口设计，**不直接依赖 wows-toolkit 的实现**：`calc` 与编译管线共用同一套 Java 引擎（`ttx.Orchestrator` / `derived.Derived` / 未来 `ViewBuilder`），不另写第二套公式。

- 参考只体现在 Java 侧的公式语义与金样本（见 03 附录 A、08 §3.2）；前端不参与公式，不关心 Rust 结构。
- `view` 的行/格式契约以 05 为准；`calc` 响应里 `view` 的生成在 Java（P4/P6）。
