# dumper 输出多语言处理约定（前端）

> 多语言处理已从前端接手：后端（wows-replay-wg-dumper）不再做本地化，
> JSON 输出中的名称直接给 wowsinfo 原始值（通常为 `IDS_*` 键），翻译由前端完成。

## 1. 职责划分

| 端 | 职责 |
|----|------|
| 后端（dumper） | 输出原始键/原始值；不再加载 lang.json、不再翻译 |
| 前端 | 加载 lang.json，对 `IDS_*` 键做本地化显示 |

## 2. 需要前端翻译的字段（IDS_* 键）

| JSON 路径 | 字段 | 说明 |
|-----------|------|------|
| `players[].vehicle.modernizations[].name` | 升级件名称 | IDS 键 |
| `players[].vehicle.consumables[].name` | 消耗品名称 | IDS 键 |
| `players[].vehicle.exteriors[].name` | 涂装/外观名称 | IDS 键 |
| `players[].vehicle.commander_skills[].name` | 舰长技能名 | IDS 键 |
| `game_events[]`（type=`consumable`）`.data.consumable_name` | 消耗品事件名称 | IDS 键 |

**不需要翻译**的字段：

- `icon` / `consumable_icon` —— wowsinfo 内部名（如 `PCY020_RLSSearchPremium`）
- `skillType` —— 技能数字 id
- `map_name` —— 地图内部名；原 `map_view_name`（本地化地图名）已删除，地图显示名由前端自己的地图名表处理
- `username`、`game_mode`、`game_type` 等 —— 原始值

## 3. 语言数据

- 来源：游戏数据 `app/lang/lang.json`（上游 [wowsinfo/data](https://github.com/wowsinfo/data) 提供）
- 结构：顶层为语言键 `en` / `ja` / `zh_sg` / `zh_tw`，每语言是一个扁平表 `IDS_XXX → 文本`
- 查询方式：`lang[语言键][IDS_KEY]`；未命中回退显示原始键
- 语言选择由前端决定（后端已无默认语言概念）

## 4. 附带：雷达/水听/反潜雷达距离

`players[].vehicle` 下新增三个字段（以 wowsinfo 消耗品名为字段名）：

| 字段 | 含义 |
|------|------|
| `PCY020_RLSSearchPremium` | 雷达距离 |
| `PCY016_SonarSearchPremium` | 声呐/水听距离 |
| `PCY048_SubmarineLocator` | 反潜雷达距离 |

- 值为 wowsinfo 原始 `logic.distShip`（**未换算**），换算规则 **×30 = 米**（如 `400` → 12 km）
- 该舰没有对应消耗品时输出 `0`

## 5. 后端本次改动摘要（供前端对齐）

- `GameDataCache`：删除全局语言缓存（`langCache`/`LangCache`）、`getLangProvider()`、`lang()` 加载逻辑及其孤儿方法（`loadLang`/`latestGameDataDir`/`versionOfDir`/`parseVersionParts`/`compareVersion`）
- `ReplayDumper`：删除 `Options.lang` 参数；删除 `map_view_name` 输出；升级件/消耗品/技能/`consumable_name` 改为直接输出 `info.name()`
- `LangProvider` 类仍保留在 core 中（`wows-replay-wg-ship` 模块仍用它做本地化），dumper 链路已完全不引用
