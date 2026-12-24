# 战舰数据编译管线设计（GameParams.data → 结构化产物）

> 状态：**P0 ✅ / P1 ✅ / P2 ✅ / P3 ✅ / P4 ✅ / P5 ✅**（145 单测全绿 / 24 个测试类 / 8 船 golden + 1246 船全量 golden）· **P6 ⬜**；进度与交接见 [09-progress-and-handoff.md](./09-progress-and-handoff.md) · 日期：2026-12-23 · 版本政策：**只向前兼容，不考虑向后兼容**（05 §9）
> 目标仓库：`wows-replay-wg`（Java 25 / Maven / Jackson 3） · 消费方：`wows-replays-web`
> 文档位置：`wows-replay-wg/docs/ship-data-pipeline/`（已从 `wows-replays-web/doc/` 迁入；`docs/` 在 `.gitignore` 内）

本目录是「把 `GameParams.data` 的解析、计算和派生公式整体搬到 Java 侧」的完整设计文档。一个主文档（本文件）+ 10 个子文档（01~10），按「解码 → 实体模型 → 卡面引擎 → 修正规则 → 产物契约 → 库 API → 前端改造 → 验证迁移」展开。

> **⚠️ 参考实现定位（重要）：`wows-toolkit` 只是参考实现，不是规范，也不是必须照搬的模板。我们可以根据它的设计重新设计一套更适合 `wows-replay-wg` 的方案，不需要 1:1 复刻。**
>
> - **参考它的什么**：客户端反编译脚本的出处/行号、公式语义与常量、可对拍的 golden 输出（见 09 §6.2）。
> - **我们自己的设计**：数据模型、类划分、API、可空表达（boxed `Double`/`Integer`）、是否记录 provenance、性能/内存取舍等，按 `wows-replay-wg` 的需要决定；Rust 侧为自身目标引入的复杂度（newtype 单位包装、Recorder 泛型、过多中间层）不必带进 Java。
> - **怎么算对**：客户端语义（公式出处）正确 + 金样本/单测对拍通过；有意偏离参考实现时，在注释或文档写明「为什么更适合我们」，不必为了对齐参考实现而绕路。
> - 本目录里出现的「参考 / 对照 / 移植 / 映射」只表示**去找依据**，不是 1:1 复刻要求。
> - **我们的实际设计 / 差异 / 优化方向**见 [10-our-design.md](./10-our-design.md)。

---

## 0. 已拍板的决策（后续不再反复）

| # | 决策 | 说明 |
|---|---|---|
| D1 | **解析与计算全部放进 `wows-replay-wg`** | **删除旧模块 `wows-replay-wg-ship`（wowsinfo 解析），新建 `wows-replay-wg-shipdata`**；`wows-replays-web` 前端不再解析 GameParams / wowsinfo |
| D2 | **唯一数据源 = 客户端 `GameParams.data`** | 完全抛弃旧链路：`wowsinfo.json`、后端 `GameParamsSplitUtils` 拆分、前端 `ship-data.ts` 解析、`public/static/wows-info/**`（176MB）、`scripts/gen_*.py`、可被 GameParams 覆盖的 `public/config/*.json` |
| D3 | **输入输出 = 单文件传入 + 目录输出** | 库 API：`CompileOptions(file, out, …)`（单文件进、目录出）；不做目录轮询、不做管理端上传、不区分 PT（传哪个文件就编哪个，PT 文件同流程） |
| D4 | **文本 = 原始 IDS key（不带 `@`）** | 2026-12-25 起：产物里所有游戏内文案字段直接输出 `IDS_xxx` 原始值（旧 `@IDS_xxx` 前缀规则已废）；后端不读语言包、不做多语言；前端沿用**现成的语言包 JSON**，拿 `IDS_xxx` 去字典查 |
| D5 | **`wows-toolkit` 只是参考实现** | `landaire/wows-toolkit` 的 Rust 实现（`wowsunpack::game_params::ttx` + `wows-ship-stats`）是**参考实现之一，不是规范**：参考其公式与客户端脚本出处，用其输出做金样本对拍；Java 侧按自身需要重新设计（模型 / API / 类划分），**不要求 1:1 复刻**；常量注明客户端脚本出处 |
| D6 | **不关注 PT / 测试服** | 只处理传入的 GameParams 文件；产物版本与来源由 manifest 记录 |
| D7 | **语言包不在本设计范围** | 前端语言包沿用现有 JSON 文件；后端只负责在文本字段上打 `@` |
| D8 | **文档独立成文件夹** | 主文档 + 子文档；后续整体迁移到 `wows-replay-wg` |
| D9 | **交互修正走服务端计算（方案 B）** | 编译产物（stock 卡）由 `wows-replay-wg-shipdata` 库生成；**交互重算由 `WowsToolsModule` 引入 `wows-replay-wg-shipdata` jar 暴露 `POST /public/wows/ship/calc`**，前端选择变化时请求该接口拿回同构 `view` 行；前端**不实现**公式、不折叠 modifiers（见文档 07 §5） |
| D10 | **部位装甲（旧 `armor-summary.json`）不在本管线范围** | 舰首/舰尾/甲板部位装甲厚度**由其它项目提供**，本编译管线不产出、不解析装甲模型；前端该处接入外部来源（保持行为，不阻塞本次改造） |
| D12 | **版本兼容：只向前兼容，不考虑向后兼容** | 产物 / 契约只跟当前 GameParams 快照自洽；不为旧 out / 旧字段 / 旧 schema 留兼容分支；换版本直接重编 + 重生成 golden（05 §9） |
| D11 | **`tech-tree` / `skill-grid` / `commanders` 精简版本次一并产出** | 科技树全部来自 GameParams Ship（零额外数据）；技能网格 = 技能定义来自 GameParams + **内置布局常量表**（移植 wows-toolkit `scripts/skill_grids.json`）；`commanders` 从 `Crew` 出精简版取代 1.6MB 旧文件 |

---

## 1. 背景与问题

旧链路的数据来源是**三条互不相干的链**，口径和实现都不统一：

| 数据 | 旧来源 | 旧消费方 |
|---|---|---|
| 舰船/武器/弹药/飞机/技能/升级品实体 | `wowsinfo.json`（20MB）→ 后端 `GameParamsSplitUtils` 拆成 ~1.7 万个小文件 → 作为静态资源 `/static/wows-info`（176MB） | 前端 `ship-data.ts` + `ShipDetailPage.vue` |
| `ships-hull.json`、`equipment.json`、`signals.json`、`talents.json`、`tech-tree.json` | 仓库 `scripts/gen_*.py`（Python 解 pickle 直读客户端 `GameParams.data`） | 同上 |
| `modifier-settings.json`、`armor-summary.json`、`consumables.json`、`skill-<type>.json` | 生成/手工导出，来源不齐 | 同上 |

带来的问题：

1. **前端解析负担重**：`ship-data.ts` 约 1450 行、`ShipDetailPage.vue` script 约 2000 行（含 `buildShipStats` 9 个分区、`pickConfig`、`applyModifiers` 17-key switch、`skill-format.ts`、`ids-translate.ts`）。
2. **静态目录庞大**：`public/static/wows-info` 共 176MB（单船平均 10KB，外加 `extra/` 98MB、`pt/` 40MB），构建和部署都难受。
3. **派生公式分散且口径不可查**：伤害、DPM、穿深、着火、隐蔽等公式散落在 TS/Python 里，没有客户端脚本出处。
4. **Python 生成脚本 + TS 解析两套口径**：同一语义各写一遍（例如单位换算、鱼雷距离 30m 单位）。
5. **游戏更新要跑多个环节**：谁去拉数据、谁去拆、谁去跑脚本，全在仓库外面。

新方案把这一整套收拢成**一条 Java 编译管线**：`GameParams.data` 进 → 结构化 JSON 产物出；前端只做展示与轻量交互。

---

## 2. 目标架构

```
              调用方把 GameParams.data 交给库（CompileOptions.file）
                        │
                        ▼
            GameParams.data（16~20MB，反转 + zlib + pickle 2）
                        │
        ┌───────────────┴───────────────────────────────┐
        │        wows-replay-wg-shipdata（新增模块）      │
        │                                               │
        │  ① Pickle 解码     → 原始值树（24,496 实体）     │
        │  ② 实体索引/建模   → Param 强类型（Ship/Gun/…）  │
        │  ③ 组件解析        → ShipUpgradeInfo 槽位/档位   │
        │  ④ TTX 卡面引擎    → ShipStats（stock 卡）       │
        │  ⑤ 派生公式        → DerivedStat（DPM/着火/…）   │
        │  ⑥ 修正规则        → modifiers + modifier-meta   │
        │  ⑦ 视图模板        → view(rows: labelKey/format) │
        │  ⑧ 产物写出        → out/（CompileOptions.out）  │
        └───────────────┬───────────────────────────────┘
                        ▼
      out/
       ├─ manifest.json        （版本、来源、计数）
       ├─ ships/<shipId>.json  （单船完整 VO）
       └─ meta/*.json          （全局表：装备/技能/信号旗/天赋/舰长/舰船索引/修饰符元数据/科技树）
                        │
                        ▼
   wows-replays-web 前端：取 out/ → 渲染 view 行 → 选模块/升级品/技能 → 折叠 modifiers → 重算展示行
                        │
                        └─ 文本 `IDS_xxx`（原始值，无 @）→ 现有语言包 JSON（5 语言）
```

**数据源事实**（2026-12-21 实测 `D:/mod_ships/_cache/World_of_Warships_PT/GameParams.data`）：

- 文件大小 17,425,143 字节 → 字节反转 → zlib 解压 → 91,641,063 字节 → pickle 协议 `\x80\x02`。
- 顶层是 13 个键的 dict：`''`（基础字典）+ `RU / CN / PT / LOC / NA / ASIA / ST / PS / EU / CLANST / TST / XBOX`（区域变体，实体数同为 24,496）；**只取 `''` 基础字典**。
- 基础字典 24,496 个实体；类型分布：`Unit 7437 / Projectile 3310 / Gun 2469 / Exterior 2381 / Collection 1409 / Ship 1246 / Aircraft 894 / Other 771 / Crew 670 / DogTag 634 / Director 546 / Achievement 437 / BattleCard 403 / Radar 357 / Campaign 347 / Finder 324 / Ability 209 / Modernization 136 / Reward 109 / Catapult 104`。
- pickle 只出现 2 个 `GLOBAL`：`GameParams.GPData`、`GameParams.TypeInfo`；大量 `OBJ`(24,496)、`NEWOBJ`(240,163)、`BUILD`(264,659)、`LONG_BINGET`(8,058,947)、`BINFLOAT`(3,209,961)；memo 最大下标 1,306,720。

> 对「文件里没有版本号」的说明：GameParams 根节点只有区域字典，不含版本字段。版本由 `CompileOptions.version` 可选传入；缺省用 `sha256` 前 12 位（见文档 06）。

---

## 3. 仓库与模块落点（wows-replay-wg）

### 3.1 模块图

```
wows-replay-wg-core           既有（回放解密/组帧/解码；不动它的 PickleReader）
        ▲
wows-replay-wg-shipdata       新增：本设计全部内容（包 com.shinoaki.wowsreplay.shipdata）
        ▲
其它项目（Maven 依赖）         引入 wows-replay-wg-shipdata jar，调用其 Java 库 API（无 CLI）
```

### 3.2 旧模块处置

| 旧物 | 处置 | 依据 |
|---|---|---|
| `wows-replay-wg-ship`（wowsinfo 舰船配置解析，11 个类） | **删除**（无下游模块依赖，仅自身测试引用）【已确认】 | 「完全抛弃旧版本」；新管线不再读 `wowsinfo.json`；新模块名为 `wows-replay-wg-shipdata` |
| `core` 里的 `WowsInfo` / `ShipConfig`（回放富化用 wowsinfo 映射） | **本设计不动** | 属于回放解析链路（`ReplayDumper`、`BattleReportBuilder` 等在用），与百科数据编译无关；未来可另立任务切到 GameParams，不要把两件事绑在一起 |
| `core` 的 `PickleReader`（仅支持 replay 用到的 opcode 子集） | **不改**；在 shipdata 里新增专用 `GameParamsPickleReader` | 它不支持 `GLOBAL/OBJ/NEWOBJ/BUILD/NEWTRUE/NEWFALSE`，硬改会威胁回放解析回归 |

### 3.3 新模块包结构（草案）

```
com.shinoaki.wowsreplay.shipdata
├── pickle/        GameParamsPickleReader、RawObject、PickleException
├── gameparams/    GameParamsFile（反转+inflate）、GameParamsRoot、GameParamsIndex、ParamType
├── model/         Param、Ship、ComponentUnit、Artillery、Projectile、Aircraft、Ability、
│                  Modernization、CrewSkill、Exterior、ModifierValue…
├── ttx/           ShipStats、Components、ComponentsFactory、Selection、Orchestrator、Constants、
│                  ModifierBundle、FormulaLedger + factories/ 11 个分区工厂（P2 已落地；TtxStat rows/Consumables 待 P5）
├── derived/       Derived、DerivedRow、DerivedStat、DerivedUnit（P2 核心 9 项；其余 42 项 P5）
├── build/         P3 ✅ → 2026-12-25 删计算层（Build / BuildEffects / EffectiveModifiers）；现存 6 类 + 3 资源：
│                  ModifierCatalog / OptionExtractor / SkillGrid / TechTree / ModifierOp / ModifierMeta
├── view/          ViewBuilder：ShipStats + Derived → view.sections/blocks/rows
├── emit/          ShipVo、MetaTable、Manifest、JsonWriter（Jackson 3）
└── api/           CompileOptions、CompileReport、ShipDataException、ShipDataCompiler（库入口；无 CLI）
```

> 上表是目标包结构；P2 / P3 实际落地的文件清单见 [10-our-design.md](./10-our-design.md) §3。

---

## 4. 输出包速览（`out/`）

```
out/
├─ manifest.json              版本、来源（文件名/大小/sha256/mtime）、编译时间、计数
├─ ships/
│  └─ <shipId>.json           单船 VO：基础字段 + blueprint + modules + stats + derived + view + extras
└─ meta/
   ├─ ships-index.json        全船轻量索引（列表页/科技树/搜索用）
   ├─ equipment.json          升级品 + 舰长技能（含槽位/适用船/修饰符）
   ├─ signals.json            信号旗
   ├─ talents.json            传奇舰长天赋
   ├─ commanders.json         舰长
   ├─ skill-grid.json         各舰种 4×6 技能网格
   ├─ modifier-meta.json      修饰符名 → 折叠方式/单位/正负/显示格式
   └─ tech-tree.json          科技树（由 Ship 的 nextShips / 造价 / 前置生成）
```

字段细节与 `@` 文本规则见 **05-output-contract.md**。`armor-summary`（舰体 hover 的部位装甲）由其它项目提供，不在本管线产出（D10）；`consumables.json`（消耗品参数覆盖表）被单船 `blueprint.consumables[]` 与机组数据吸收，不再单独保留。

---

## 5. 子文档索引

| 文档 | 内容 |
|---|---|
| [01-gameparams-decoder.md](./01-gameparams-decoder.md) | `GameParams.data` 文件格式、pickle 协议实测、Java 解码器设计（opcode 清单、类桩、memo、性能、错误处理） |
| [02-entity-model.md](./02-entity-model.md) | 实体分类与建模：`Param` 模型、`Ship`/`ShipUpgradeInfo`/组件（`A_Hull` 等）、单位归一、缺失容错、索引与内存 |
| [03-ttx-engine.md](./03-ttx-engine.md) | **卡面（TTX）引擎（Java 设计）**：`ShipStats` 模型、`ComponentsFactory`、9 分区 factories、`Orchestrator`、derived 核心、`FormulaLedger`、边界；Rust 对照在附录 |
| [04-modifiers-and-effects.md](./04-modifiers-and-effects.md) | **修正规则（P3 设计；2026-12-25 计算层已移出）**：`ModifierBundle`、modifier 折叠设计（历史）、来源提取、meta 契约；`Build`/`BuildEffects` 已删，shipdata 仅数据源（09 §10.19） |
| [05-output-contract.md](./05-output-contract.md) | 产物契约：`manifest.json`、`ShipVo`、`view` 行/公式枚举、`@` 前缀与 IDS 规则、`meta/*.json` 字段、格式化约定 |
| [06-library-api-and-io.md](./06-library-api-and-io.md) | **库 API 与文件 I/O**：`CompileOptions` / `ShipDataCompiler` / `CompileReport`、输出目录、原子写、幂等/确定性、错误与诊断、性能 |
| [07-frontend-refactor.md](./07-frontend-refactor.md) | **前端改造与 calc 接口（P6 设计）**：删/增/改清单、`ship-data-api.ts`、`resolveText`、`view` 渲染器、`POST /public/wows/ship/calc`、科技树/技能网格接线 |
| [08-testing-and-migration.md](./08-testing-and-migration.md) | 验证与迁移：旧版基线导出对照、单元/金样本/契约/端到端测试、特殊船样本、性能预算、阶段清单、风险登记 |
| [09-progress-and-handoff.md](./09-progress-and-handoff.md) | **实施进度与交接**：P0~P3 进度、契约决策、实测数据事实、P2 完成清单/金样本、P3 实现与交接、坑 |
| [10-our-design.md](./10-our-design.md) | **我们自己的设计**：与参考实现的逐项差异、已做/候选优化、P3/P5 判断标准 |

---

## 6. 阶段计划

| 阶段 | 内容 | 交付物 | 验收 |
|---|---|---|---|
| **P0** 契约与骨架 | 冻结 `ShipVo` / `meta` / `view` / `@` 规则 / 公式 ID；建模块 `wows-replay-wg-shipdata`、`api/` 库入口空壳 | 本目录文档定稿 + Java record/TS 类型草案 | 类型互相对齐，文档评审通过 |
| **P1** 解码与实体 | `GameParamsPickleReader`、根字典、`Param` 索引、`Ship`/`ShipUpgradeInfo`/组件解析 | `pickle/` + `gameparams/` + `model/` + 单测 | 实测文件解码成功：24,496 实体 / 1,246 Ship；抽样字段正确 |
| **P2** 卡面引擎（核心） | 实现 TTX 卡面 9 分区：durability / mobility / underwaterMobility / battery / armor / artillery（含 shell/穿深/起火）/ secondaries / torpedoes / visibility + 9 个核心派生（齐射/DPM/散布/sigma/鱼雷管数）；consumables/AA/其余 42 derived → P5 | `ttx/` + `derived/` + 单测 | stock 卡与参考金样本数值一致（容差内，有意偏离需登记）；特殊船不崩 |
| **P3** 修正规则与全局表 ✅（2026-12-21；2026-12-25 删计算层） | 升级品/技能/信号旗/天赋 modifiers 提取 + `modifier-meta`；`equipment` / `signals` / `talents` / `commanders`（精简版）/ `skill-grid`（内存表）；`tech-tree`；**`Build` / `BuildEffects` 已删，shipdata 只留数据源** | `build/`（6 类 + 3 资源）+ P4 写 `meta/*` | 48 个 P3 新测试全绿（总 101 / 15 类）；`ModifierCatalog` 565 名；`OptionExtractor` 136/82/14/33/670 + unknown 17；`BuildEffects` 手算锚点（已删）；`SkillGrid` 5 布局；`TechTree` 1246/66/14 + 1 warning（09 §8） |
| **P4** 产物与库入口 | `ShipVo` 写出、`view` 模板、`manifest`、原子写/回滚、`ShipDataCompiler.compile(CompileOptions)` 库入口 | `emit/` + `view/` + `api/` | 一次库调用产出完整 `out/`；重复运行幂等 |
| **P5** 扩展卡面 | anti-air / fires / resistance / battery / underwater / 特殊能力 | 扩展模块 + 对应 `view` 行与派生 | 分区渲染所需行全部有数据 |
| **P6** 计算接口与前端切换 | `WowsToolsModule` 引 `wows-replay-wg-shipdata` jar、加载 `out/`、暴露 `POST /public/wows/ship/calc`；前端 `ship-data-api.ts`、`resolveText`、`ShipDataPanel`/`ShipModifierPanel`（选择变化 → 请求 calc 拿 `view` 行）；删旧解析与静态目录 | calc 接口 + 新页面 | 旧版基线 diff 审阅完成；calc 结果与编译产物的 stock 卡一致；5 语言文本正常；无 176MB 依赖 |

> 阶段状态（2026-12-23）：**P0 ✅ / P1 ✅ / P2 ✅ / P3 ✅ / P4 ✅ / P5 ✅**；**P6 ⬜**。P5 结果详见 [09 §10](./09-progress-and-handoff.md)（含 3 项契约未定的延后）。

> 详细工作量、样本与风险见 `08-testing-and-migration.md`。

---

## 7. 验收总览

1. **库可被依赖调用**：其他项目加 Maven 依赖后，`ShipDataCompiler.compile(new CompileOptions(file, out, ...))` 一次调用完成；失败不动旧产物（抛 `ShipDataException`）。**不提供 CLI。**
2. **数据完整性**：1,246 艘 Ship 全部出 VO；`Unit/Projectile/Aircraft/Ability/Modernization/Crew` 等实体计数与实测一致；无法识别类型有审计计数。
3. **数值可信**：核心卡面 + 派生值在抽样船（含航母/潜艇/混合/深弹/无消耗品/`B_Hull` 多档）上与客户端语义/参考金样本口径一致（`wows-toolkit` 只作参考，不要求 1:1 复刻）；每条公式有客户端脚本出处注释。
4. **文本规范**：所有游戏内文案字段均为原始 `IDS_...` key（不带 `@`）；无漏标、无误标（自动扫描+人工抽查）；前端 5 语言可解析，缺 key 回退不崩。
5. **产物可托管**：总大小受控（目标 ≤ 100MB），结构固定，重复编译结果字节级稳定（除 manifest 时间戳）。
6. **前端脱旧**：`wows-replays-web` 不再请求 `/static/wows-info`、不再加载 `wowsinfo.json`、不再有 `ship-data.ts` 解析；旧 `public/config` 中可被 GameParams 覆盖的表全部移除。
7. **性能**：单机解码 ≤ 10s；全量编译 ≤ 60s（目标 30s）；峰值堆 ≤ 2GB。
8. **交互接口**：`POST /public/wows/ship/calc` 与编译管线共用同一引擎与同一份 `out/`；空选择返回的 `view` 与 `ships/<id>.json` 的 stock `view` 逐行一致。

---

## 8. 风险与未决项

| 项 | 说明 | 处置 |
|---|---|---|
| 公式复刻量大 | 参考实现规模：`wowsunpack ttx` ≈ 16k 行 Rust + `wows-ship-stats` ≈ 3.3k 行；其中 `factories.rs` 3.9k、`effects.rs` 2.1k、`orchestration.rs` 2.0k | 按「卡面必需」裁剪分期（P2 核心 → P5 扩展）；每条公式带出处；先出公式台账（03 文档 §7）再动手 |
| 超出 TTX 的展示数据 | 旧页面有「舰载机 / 空袭 / 深弹」分区，`ttx` 模型只含 `consumables`、不含机组/空袭/深弹明细 | 参考 `wows-query/src/aircraft.rs`、`armament.rs`、`special_abilities.rs` 另建 `aircraft/` 解析（P5）；或在页面分期收起，不做假数据 |
| `armor-summary`（部位装甲） | 舰体 hover 的舰首/舰尾/甲板厚度来自装甲模型，不在 GameParams | **已定（D10）**：由其它项目提供，本管线不产出、不解析装甲模型；前端该处对接外部来源，不改行为 |
| `consumables override`（旧 `consumables.json`） | 旧静态表：PCY 消耗品参数（装填/持续/数量/`regen`/`regenPercent`，按变体） | 由单船 `blueprint.consumables[]`（P2）与机组消耗品数据（P5）吸收；删除旧表，不单独产出 |
| 旧前端口径差异 | 旧 TS 公式可能有简化/误差；新实现以客户端脚本语义（反编译出处）为准，`wows-toolkit` 只作参考 | 基线 diff 只作参考，差异逐条登记为「有意修正」，不强行对齐旧 bug |
| 交互重算 | 已定**方案 B**：`WowsToolsModule` 引 shipdata jar 暴露 `calc` 接口，公式只有 Java 一份、零口径漂移；代价是 web 后端需部署并加载同一份 `out/` 产物（原方案 A「前端公式登记表」作废，仅留档） | P6 先做接口契约与最小实现，前端交互统一走接口，不再本地重算 |
| pickle 版本差异 | 本机样本为协议 2；`GameParams_py3.data` 等命名可能对应不同协议 | 解码器探测 PROTO，支持协议 0–2 必备 opcode 并对 4/5 常见 opcode 留实现；不支持则明确报错 |
| 语言包 key 覆盖 | 旧语言包 JSON 可能缺部分 IDS key（新版本新增船/技能） | 前端查不到回退显示 IDS key 原文；语言包更新沿用现有流程（不在本设计内） |
| 版本号缺失 | 文件内无版本字段 | `CompileOptions.version` 可选标签 + manifest 记录 sha256；前端以 sha/version 做缓存失效 |

**小项确认结果**（本轮已全部落定，无待确认项）：D1 删除旧 `wows-replay-wg-ship` 并新建 `wows-replay-wg-shipdata`；D9 交互走服务端 `calc` 接口；D10 部位装甲由其它项目提供、本管线不管；D11 `tech-tree` / `skill-grid` / `commanders` 精简版本次一并产出。