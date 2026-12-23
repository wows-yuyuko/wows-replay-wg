# replay-dumper 输出 JSON 结构参考

> **目标受众**: 消费 `ReplayDumper` 输出的开发者 / 需要对齐 Rust `replay-dumper` 输出的对比者。
> **覆盖范围**: 单一回放与多视角合并输出的完整 JSON 结构 —— 顶层字段、`players`（含 `initial_state` / `vehicle`）、`game_events`、`minimap`、`battle_results`；§7 另含 WowsToolsModule 后端 `WowsReplayServiceV2` 二次加工追加的 `yuyuko_*` 字段。
> **入口**: `ReplayDumper.dump()` / `dumpJson()` / `dumpPrettyJson()`（主视角）、`dumpMerged()` / `dumpMergedJson()`（多视角合并，构造时 `List<ReplayFile>` 第 0 项为主视角）。
> **基准实现**: Java `wows-replay-wg` `ReplayDumper.assembleFinal`；参考 Rust `wows-toolkit` `crates/replay-dumper/src/pipeline.rs`。
> **样例输出**: `temp/compare/java_dump.json`。

---

## 1. 顶层结构

```
{
  "battle_results"      : object   # 战报 JSON（constants.json 解析为具名对象后原样输出）
  "arena_id"            : number   # 竞技场 ID
  "master_meta_id"      : number   # 主视角(self)玩家 meta_id
  "date_time"           : string   # 回放元数据时间
  "version"             : string   # "15.6.0.12830008"
  "map_id"              : number
  "map_name"            : string   # "spaces/56_AngelWings"
  "space_size"          : number   # 地图尺寸（space.settings 解析）
  "game_mode"           : string   # "domination_3point"
  "game_type"           : string   # "RandomBattle"
  "match_group"         : string   # "pvp"
  "match_result"        : string   # "WIN"/"LOSS"/"DRAW"
  "finish_type"         : string   # "Extermination"
  "players"             : array    # 玩家列表（见 §2）
  "game_events"         : array    # 时间线事件（chat/consumable/kill，见 §3）
  "capture_points"      : array    # 占领点状态
  "captured_buffs"      : array    # 已捕获 buff（军备竞赛，见 §4.4）
  "drop_events"         : array    # 军备竞赛掉落计划（--minimap；见 §4.4）
  "team_scores"         : array    # 队伍比分
  "buildings"           : array    # 建筑
  "local_weather_zones" : array    # 局部天气区
  "max_duration"        : number   # 战斗最长时长(秒)
  "played_duration"     : number   # 实际对局时长(秒)
  "extra_duration"      : number   # 结算后额外时长(秒)
  # -- 以下按 Options 条件出现 --
  "self_damage_stats"   : array    # --self-damage-stats（Options.selfDamageStats）
  "minimap"             : string|object  # --minimap（见 §4；Options.compressLevel 时是 Brotli+Base64 字符串）
  "battle_stage"        : string   # --minimap：'Waiting'/'Battle'/'Results'/'Finishing'/'Ended'
  "scoring_rules"       : object   # --minimap：{team_win_score, hold_reward, hold_period, hold_cp_indices}
}
```

---

## 2. `players` 数组元素

```
{
  "meta_id"       : number   # 战斗内 meta id（跨视角全局一致，事件流主键）
  "account_id"    : number   # 账号 ID（accountDBID）
  "username"      : string
  "team_id"       : number
  "relation"      : number   # 0=self, 1=ally, 2=enemy（相对录制者阵营；PVE/人机同样按此分类）
  "is_bot"        : boolean
  "initial_state" : object   # onArenaStateReceived 名册快照（见 §2.1）；缺失时省略
  "vehicle"       : object   # 战舰装载（见 §2.2）；缺失时省略
}
```

### 2.1 `initial_state`（对标 Rust PlayerStateData，剔除原始 `raw` 索引映射）

```
{
  "username"         : string
  "clan"             : string
  "clan_id"          : number
  "clan_color"       : number
  "realm"            : string|null
  "db_id"            : number        # 账号 ID（accountDBID）
  "meta_ship_id"     : number        # 战斗内 meta id（与顶层 meta_id 同值）
  "entity_id"        : number        # Avatar 实体 id
  "team_id"          : number
  "max_health"       : number
  "is_abuser"        : boolean
  "is_hidden"        : boolean
  "is_bot"           : boolean
  "human_properties" : {             # 仅人类玩家（有 avatarId）；bot 省略
    "avatar_id"         : number,
    "prebattle_id"      : number,
    "is_client_loaded"  : boolean,
    "is_connected"      : boolean
  },
  "raw_with_names"   : {            # 原始 pickle 字段名→值（键=字段名，见 docs/replay-player-state-fixeddict-keymap.md）
    "accountDBID" : number,
    "avatarId"    : number,
    "clanTag"     : string,
    "id"          : number,        # 战斗内 meta id
    "name"        : string,
    "shipId"      : number,
    "teamId"      : number,
    "maxHealth"   : number,
    ...                              # 0.11.11+ 共 38 个字段
  }
}
```

> 值类型按 pickle 语义：数字、布尔、字符串、嵌套数组/对象；`raw_with_names` 的键与值直接来自回放里的玩家 FixedDict（整数键翻译回字段名），不解析成具名业务对象。
> 其中 `shipConfigDump`（shipConfig 二进制 blob，客户端用 BINSTRING 字节串编码）直接输出**小写 hex 字符串**（如 `"01000000fdfd..."`）。

#### `relation` 的来源与推导（PVE / 人机）

`relation` 是**相对录制者阵营**的三值分类（`0`=录制者自己, `1`=友军, `2`=敌方）：

- **meta 名册成员**（回放头部 `vehicles[]` 里的玩家，即本视角录制客户端见过的人）：直接取头部 `relation` 原值，恒有且唯一一个 `0`。
- **名册外的玩家**（PVE 剧情人机、战斗中途增援的 bot）：头部没有记录，arena/spawn 名册的 `PlayerStateData` 也**不含** `relation` 字段（只有 `teamId`）。因此由 `teamId` 相对录制者阵营推导：
  - `teamId == 录制者阵营` → `1`（友军）
  - 否则 → `2`（敌方）
  - 录制者阵营取法：meta 名册里 `relation==0` 玩家的 `teamId`；名册缺失时回退为真人玩家里出现最多的 `teamId`。
- 推导在 `BattleWorld.finish()` 收尾时还会**全量重算一次**，避免人机在 arena 名册（携带 `teamId`）之前 spawn 导致 `relation` 停在 `-1`。
- **副作用**：minimap 的 `side` 字段（`relation >= 0 ? relation : 2`）随之正确——早期实现把所有人机硬编码为 `relation=0`，使友军人机（剧情里的护航/维修舰）在 minimap 上被一律兜成敌方（`side=2`），即「敌方显示不全」的真因。

> 所以人机（`is_bot=true`）的 `relation` 分布应为：`1` = 己方 bot，`2` = 敌方 bot，绝不会出现 `0`（`0` 只属于录制者）。

### 2.2 `vehicle`（shipConfig 展平 + wowsinfo 映射 + lang 本地化 + 舰长原始 id）

```
{
  "ship_id"            : number   # shipConfig.shipParamsId（GameParams id 原值）
  "modernizations"     : [{ "id": "4290957232", "icon": "PCM003_Airplanes_Mod_I", "name": "..." }, ...]
                                  # 升级件：id（字符串）+ icon + name（lang.json 按 Options.lang 翻译）
  "consumables"        : [{ "id": "4293042096", "type": "HP", "icon": "PCY001_CrashCrew", "name": "..." }, ...]
                                  # 消耗品：id（字符串）+ type + icon + name（已本地化）
  "exteriors"          : [{ "id": "4293521392", "type": "MSkin", "icon": "PAEM001_BlackFriday_Sims", "name": "..." }, ...]
                                  # 外观：id（字符串）+ type + icon + name（已本地化）
  "ensigns"            : [number] # 舰旗原始 id（wowsinfo 未映射，原样输出）
  "ecoboosts"          : [number] # 经济加成原始 id（wowsinfo 未映射，原样输出）
  "commander_skills"   : [{ "skillType": "4", "icon": "...", "name": "..." }, ...]
                                  # 技能：skillType（字符串）+ icon + name（已本地化）
                                  #   只取与战舰类型（wowsinfo ships.type，如 "AirCarrier"）匹配的
                                  #   舰种 learnedSkills 数组 → wowsinfo skills.skillType 映射；
                                  #   未知舰种 → 空数组
  "commander_skills_id" : number  # 舰长 id（crewModifiersCompactParams.paramsId 原值）
}
```

> vehicle 各对象数组由 `GameDataCache.wowsInfo(replay)` 从 `<live>/app/data/wowsinfo.json`
> （外部工具生成，格式见 `core/.../data/WowsInfo.java`）映射；`name` 是 wowsinfo 条目里 `name`
> （通常为 `IDS_*` 键）经 `lang.json` 按 `Options.lang`（默认 `zh_sg`）翻译后的文本，icon 为条目
> `icon` 字段；未知 id 时 `icon`/`name`/`type` 为 null。`id` 与 `skillType` 为 Java `id.toString()`，
> 输出为**字符串**（区别于 `ship_id`/`ensigns`/`ecoboosts`/`commander_skills_id` 的原始 number id）。
> wowsinfo.json 缺失/解析失败时各字段为 null（数组长度与原始 id 数组一致）。

---

## 3. `game_events` 数组元素

统一形状：`{ "type", "clock", "data" }`，按 clock 升序。`data` 随 type 不同：

| type | data 字段 |
|---|---|
| `chat` | `meta_id`, `username`, `channel`, `message` |
| `consumable` | `meta_id`, `username`, `entity_id`(使用实体), `type`(ship/plane/other), `consumable`(consumableType), `consumable_icon`, `consumable_name`, `activated_at`, `duration` |
| `kill` | `killer`{`meta_id`,`username`}, `victim`{`meta_id`,`username`}, `cause`(死亡原因 id), `cause_name`(死亡原因名) |
| `voiceline` | `meta_id`, `username`, `global`(sendToAll), `type`(指令类型名), `data`(附加参数，仅带参类型有，见下) |

```
{ "type" : "consumable", "clock" : 120.67, "data" : {
  "meta_id":671294257, "username":"...", "entity_id":579798, "type":"ship",
  "consumable":9, "consumable_icon":"PCY004_Fighter", "consumable_name":"...", "activated_at":120.67, "duration":600.0 } }
```

> `consumable` 是 `onConsumableUsed`/`squadronConsumableUsed` 的 `consumableType` 数值（b[1]，单字节 0~255，客户端
> `_consumables` 字典的 key，**不是** shipConfig.abilities 槽位下标；普通船恰好把 consumableType 设成槽位号，
> CV 飞机用全局类型 id 如 fighter=9）。解析：b[1] 数值经 **constants.json `CONSUMABLE_IDS`** 翻译成名字
> （`JsonConstantsProvider.consumableName`），**优先在该玩家 `shipConfig.abilities` 里按 `filter` 匹配**
> 得到该玩家实际装的能力（icon/name），匹配不到再退回全局 `consumableFindFilter`；无匹配为 null。
> `consumable_name` 与 §2.2 的 `name` 一样，是 wowsinfo `name`（`IDS_*` 键）经 `lang.json` 按
> `Options.lang` 本地化后的文本。
> `type`：船体 `onConsumableUsed` → `ship`；CV 飞机 `squadronConsumableUsed` → `plane`；`entity_id` 为使用实体
> （船=Avatar/Vehicle，飞机=母舰 Avatar）。

### 3.1 `voiceline` 事件

`type` 字段是快捷指令类型名（客户端 `CommonQuickCommands.QuickCommandType` 枚举原名，如 `tactic`/
`map_point_attention`/`back`/`aye_aye`…）。`data` 只对带参命令类有值（`core/.../model/VoiceLine`）：

| 命令类 | `data` 字段 |
|---|---|
| `map_rect_attention`(1) | `row`, `column`（2×short） |
| `map_point_attention`(18) | `x`, `y`（2×float，地图坐标） |
| `tactic`(2)/`need_support`(3)/`good_game`(7)/`thank_you`(10)/`back`(12) | `target_type`(ENTITY_TYPES id), `target_type_name`(如 SHIP/PLANE/CAPTURE_POINT/EMPTY), `target_id`(目标实体 id), `target_meta_id`(仅 SHIP/PLAYER 目标解析为玩家 metaId) |
| 其余（EmptyQuickCommand） | 无 |

```
{ "type" : "voiceline", "clock" : 38.77, "data" : {
  "meta_id":671122297, "username":"colt1234", "global":false,
  "type":"tactic", "data": { "target_type":0, "target_type_name":"SHIP",
                              "target_id":312228, "target_meta_id":671261563 } } }
```

---

## 4. `minimap`（--minimap）

`Options.minimap == true` 时出现。`Options.compressLevel == null` 时 `minimap` 为对象，只含下面 5 个数组；
否则为 **Gzip + Base64** 字符串（`compressMinimapField`，解压后即该对象）。

```
{
  "minimap": {
    "frames"        : [ { "clock", "entities", "planes", "torpedoes", "smoke_screens",
                          "buildings", "active_wards", "buff_zones", "fighter_zones",
                          "weather_zones", "team_scores", "capture_points", "time_left" }, ... ],
    "firing_events" : [ { "clock", "avatar_meta_id", "owner_meta_id", "params_id",
                          "salvo_id", "fired_at", "shots": [...] }, ... ],
    "damage_events" : [ { "clock", "aggressor_meta_id", "victim_meta_id", "amount" }, ... ],
    "shot_hits"     : [ { "clock", "owner_meta_id", "victim_meta_id", "shot_id", "hit_type",
                          "position", "terminal_ballistics", "fired_at", "victim_position" }, ... ],
    "dead_ships"    : [ { "clock", "victim_meta_id", "x", "z" }, ... ]
  }
}
```

### 4.1 `frames[].entities`（船体，归一化坐标）

```
{ "meta_id", "x", "y", "heading", "visible", "visibility_flags", "is_invisible",
  "team_id", "health", "max_health", "is_alive", "side" }
```

- `x`/`y` 为**归一化坐标**（∈ [-1.5, 1.5]，`y` 对应 minimap z），渲染时结合 `space_size` 换算像素。
- `visible`（bool）= 该视角小地图上是否有位点（"点亮/可见"）；sentinel `(0,0)` → 不可见。
- `visibility_flags`（int）= 服务器权威**探测原因位掩码**（雷达/水听/目视等），**非零 = 被点亮**；
  合并多视角时判断敌舰是否被点亮用它（`visible` 是视角相关的）。
- `is_invisible`（bool）= 实体**主动隐身态**（潜艇下潜/烟雾内），与是否被探测相互独立。
- `side`：0=自己, 1=友军, 2=敌方（相对主视角；多视角合并时以主视角为基准）。

### 4.2 其余帧内实体（世界坐标）

`planes`/`torpedoes`/`smoke_screens`/`buildings`/`active_wards`/`buff_zones`/`fighter_zones`/`weather_zones`/
`capture_points` 的 `x`/`z`（ward 为 `x`/`y`/`z`）是**世界坐标**（非归一化），与 `entities` 的
`x`/`y` 是**两个不同数据域**，不能混用同一套换算。

### 4.3 伴随字段（顶层，不在 minimap 对象内）

- `battle_stage`：阶段名（Waiting/Battle/Results/Finishing/Ended）
- `scoring_rules`：`{team_win_score, hold_reward, hold_period, hold_cp_indices}`
- `drop_events`：军备竞赛掉落计划（见 §4.4）

> `MinimapOutput` 里的 `arena_id`/`winning_team`/`finish_type`/`captured_buffs` **不写进顶层 JSON**：
> 顶层 `arena_id`/`finish_type`/`captured_buffs` 来自 `BattleReport`（见 §1），`winning_team` 不输出
> （对标 Rust，见 `docs/replay-dumper-minimap.md` §7）。

### 4.4 军备竞赛数据（drop_events / buff_zones / captured_buffs / fighter_zones）

军备竞赛（Arms Race）玩法有三个配套数据，通过 `params_id` 串成「掉落 → 被拿」链路；另有易混淆的
战斗机巡逻圈 `fighter_zones`（InteractiveZone `type=12`，与 buff 无关）：

| 数据 | 位置 | 性质 | 字段 |
|---|---|---|---|
| `drop_events` | 顶层（--minimap） | 事件流（一次性） | `{id, zone_id, params_id, is_contested, start_time, x, z, clock}` |
| `buff_zones` | 帧内 `frames[].buff_zones` | 当前活跃掉落点快照 | `{entity_id, x, z, radius, team_id, is_active, clock, params_id?}` |
| `captured_buffs` | 顶层 | 事件流（一次性） | `{params_id, team_id, clock}` |
| `fighter_zones` | 帧内 `frames[].fighter_zones` | 当前活跃战斗机巡逻圈快照 | `{entity_id, x, z, radius, team_id, owner_id, left_time, clock}` |

数据流：

```
掉落点(buff_zones, type=6, radius=48, 整数坐标, team_id=-1)
   │  服务器 state.drop.data 预告
   ▼
drop_events{id, zone_id=掉落点, params_id=buff类型, is_contested, start_time=计划掉落时间}
   │  玩家在掉落点位置拾取
   ▼
captured_buffs{params_id, team_id=捕获队伍, clock=捕获时刻}

（独立，与 buff 无关）
战斗机圈(fighter_zones, type=12, radius=116.667/146.667, team_id=0/1, owner_id=拥有者实体id)
```

**字段语义**：

- `drop_events`：掉落计划（权威的「哪个点何时掉什么 buff」）。`zone_id` = 掉落点实体 id；
  `params_id` = buff 的 GameParamId；`is_contested` = 该掉落是否处于争夺中（服务器 BOOL）；
  `x`/`z` = 掉落点坐标（经 `zone_id` 关联掉落点）；`start_time` =
  计划掉落时间（**游戏内秒**，服务器下发）；`clock` = 计划被解析时的 **raw clock**（回放基准）。
- `buff_zones`：掉落点位置快照（只含 InteractiveZone `type=6`）。`radius=48`、`team_id=-1`、整数坐标；
  `params_id` 由后端经 `entity_id == drop_events.zone_id` **精确回填**（「要掉什么 buff」）。
  `clock` = 实体 `EntityCreate` 时刻（raw clock）。
- `fighter_zones`：战斗机巡逻圈（InteractiveZone `type=12`，**不是 buff**）。`team_id` = 归属队伍；
  `owner_id` = 拥有该圈的实体 id；`left_time` = 创建时剩余巡逻时间（秒）；`clock` = 实体创建时刻。
- `captured_buffs`：被拿。`params_id` = buff 类型，`team_id` = 捕获队伍（`state.drop.picked` 里第一个
  owner 的 teamId），`clock` = 捕获时刻（raw clock）。

**时间基准（重要）**：

- **raw clock（回放开始基准）**：`frames[].clock`、`buff_zones.clock`、`fighter_zones.clock`、
  `captured_buffs.clock`、`drop_events.clock` —— 同轴，前端可直接对齐。
- **游戏内秒（battle_start 基准）**：`drop_events.start_time` 是服务器下发的「计划掉落时间」，与
  raw clock **不同轴**，差一个 `battle_start` 偏移（约 33 秒量级）。

**关联**：

- `drop_events.zone_id` ↔ `buff_zones.entity_id`（掉落点）→ 拿掉落点坐标，并把 `params_id` 回填到
  `buff_zones` 掉落点条目（渲染方无需自行 join 即可查图标）。
- `drop_events.params_id` ↔ `captured_buffs.params_id`（同一 buff）→ 拿「掉了 → 被拿」链路。
- `fighter_zones` 与 buff 无关联，是独立的战斗机巡逻圈，单独渲染。

**数量差**：`drop_events`（掉落计划，如 18 条）与 `captured_buffs`（被拿，如 14 条）数量可能不等，
差值 = 掉出来但没被拿的 buff。

---

## 5. `battle_results`

`BattleReportBuilder` 用 `constants.json`（`JsonConstantsProvider`）把战报 JSON 的位置数组解析为具名对象：
- `playersPublicInfo` / `playersPrivateInfo`：玩家信息（key=账号）
- `commonList`：`{arena_id, winner_team_id, win_type_id, duration_sec, map_type_id, scenario_name, ...}`
- `buildings`、`arenaUniqueID`、`privateDataList` 等原样保留

解析失败时原样输出原始战报 JSON（不崩溃）。

---

## 6. 多视角合并差异（dumpMergedJson）

与单回放输出**形状一致**，仅数据来源不同（`ReplayMerger.mergeNormalized`）：
- 广播状态取主视角：`players`、比分、控制点、buff 区、天气区、`battle_results`、顶层元数据
- 事件流跨视角并集 + 按全局 id 去重：`game_events`（chat/consumable/kill）、minimap 各流（`MinimapMerger`）
- `master_meta_id` 恒为主视角 self 玩家

---

## 7. 后端二次处理新增字段（WowsReplayServiceV2 专用）

> 本部分由 **WowsToolsModule 后端二次处理**（`web-api` 模块 `WowsReplayServiceV2#getReplayInfo`）在
> `ReplayDumper.dump()` / `dumpMerged()` 输出基础上追加，**不属于** Rust/Java `replay-dumper` 原始输出；
> 与 `wows-replay-wg` / `wows-toolkit` 对比时需剔除 `yuyuko_*` 字段。
> 不改动 §1~§6 的任何字段，仅在顶层追加 `teamInfo`、在 `players` 数组每个元素下追加两个 `yuyuko_*` 字段。
> 入口：`WowsReplayController#uploadReplays2`（`POST /public/replay/upload/replays2`），构造 `Options(ZH_SG, true, false, 6)`。

```
{
  ...
  "teamInfo" : [ ... ],         # 后端二次处理追加：队伍信息（顶层）
  "players" : [ {
    ...                        # 原有字段（见 §2）
    "yuyuko_ship"   : object,  # 后端二次处理追加：战舰档案（全部玩家，含 bot）
    "yuyuko_avatar" : object   # 后端二次处理追加：用户自定义头像/配色（仅非 bot 玩家）
  }, ... ]
}
```

### 7.1 `teamInfo`（顶层）

数据源：`WowsReplayServiceV2` 硬编码 `List<TeamInfo>`（`TeamInfo` record：`name`/`relation`/`avatar`）。
当前固定为 Alpha / Bravo 两队的占位：
其中relation = 0是表示主视角的replay玩家 relation = 2 是主视角下的敌方
```
"teamInfo" : [ { "name" : "Alpha", "relation" : 0, "avatar" : "" },
               { "name" : "Bravo", "relation" : 2, "avatar" : "" } ]
```

### 7.2 `yuyuko_ship`（全部玩家，含 bot）

数据源：`WowsCache.getShipMap(server, shipId)`，其中 `server = WowsServer.findCode(initial_state.realm)`（
`cn`/`asia`/`eu`/`na`/`ru`，匹配不到即抛 NPE），`shipId = vehicle.ship_id`；查不到战舰时返回
`WowsShipInfo.empty(shipId)` 占位。字段为 `WowsShipInfo` record 序列化（**camelCase**，区别于 §2 的 snake_case）：

```
{
  "serverType"    : string         # WG/LESTA；同 ID 两服共用则为 ALL
  "server"        : string         # cn/asia/eu/na/ru
  "shipId"        : number
  "nameCn"        : string         # 名称-中文
  "nameCn360"     : string         # 名称-中文国服特供
  "nameEnglish"   : string         # 名称-英文
  "nameRu"        : string         # 名称-俄文
  "nameNumbers"   : string         # 名称-numbers
  "level"         : number         # 等级
  "levelStr"      : string         # 等级罗马数字，如 "X"
  "shipType"      : string         # 战舰类型，如 "Battleship"
  "shipTypeImage" : string|null
  "country"       : string|null    # 国家或地区
  "countryImage"  : string|null
  "imgSmall"      : string|null
  "imgLarge"      : string|null
  "imgMedium"     : string|null
  "groupType"     : string         # 属性分组
}
```

> 查不到战舰时输出 `WowsShipInfo.empty` 占位：`serverType`/`server`/`nameEnglish`/`nameRu`/`nameNumbers`/
> `shipType`/`groupType` = `"none"`，`nameCn`/`nameCn360` = `"未知战舰"`，`level` = `1`，`levelStr` = `"I"`，
> 图片/国家类字段为 null。

### 7.3 `yuyuko_avatar`（仅非 bot 玩家）

数据源：`UserAvatarService.getUser(account_id)`，为 `WowsUserAvatar` POJO 序列化。bot 玩家（`is_bot=true`）**不输出**该字段：

```
{
  "colorName" : { "status" : number, "data" : string },   # 是否彩色名称
  "avatar"    : { "status" : number, "data" : string },   # 头像 URL（QQ 头像为 q.qlogo.cn）
  "banner"    : { "status" : number, "data" : string },   # 背景图
  "poster"    : { "status" : number, "data" : string },   # 个人海报
  "sign"      : { "status" : number, "data" : string }    # 签名信息
}
```

> 每个子对象均为 `AvatarInfo` record：`status` 0=用户未配置、1=未审核、2=已审核；`data` 为 URL 或文本，
> 未配置为空字符串 `""`。

---

## 8. 源码索引

| 输出字段 | 装配处 |
|---|---|
| 顶层 + `space_size`/`battle_stage`/`scoring_rules` | `dumper/.../ReplayDumper.assembleFinal` |
| `players` / `initial_state` / `vehicle` | `ReplayDumper.buildPlayers` / `buildInitialState` |
| vehicle 名称映射 | `GameDataCache.wowsInfo(ReplayFile)` + `core/.../data/WowsInfo`（`<live>/app/data/wowsinfo.json`） |
| `game_events` | `ReplayDumper.buildGameEvents` |
| minimap | `minimap/MinimapExtractor`（单）/ `MinimapMerger`（多）+ `ReplayDumper.compressMinimapField` |
| `battle_results` 具名解析 | `core/.../data/BattleResultsResolver` + `core/JsonConstantsProvider` |
| `initial_state` 数据源 | `core/.../decode/PlayerStateData` + `ingest/BattleWorld.arenaPlayers` |
| 合并策略 | `merge/ReplayMerger.mergeNormalized` |
| `yuyuko_ship` / `yuyuko_avatar`（后端二次处理） | WowsToolsModule `WowsReplayServiceV2#getReplayInfo`（`WowsCache.getShipMap` + `UserAvatarService.getUser`） |
| `teamInfo`（后端二次处理） | WowsToolsModule `WowsReplayServiceV2#getReplayInfo`（`TeamInfo` record，硬编码 Alpha/Bravo） |

---

## 9. shipConfig blob 逆向诊断 dump（--ship-config-dump）

用于把**所有玩家战舰的 shipConfig 原始二进制 blob** 导出给外部逆向项目（对照 `ship_params_id`
对应的游戏脚本 XML 还原 blob 布局）。只走解析管线（`ReplayDumper.parseWorld`），不装配战报/不跑 minimap。

```
DumperMain <REPLAY> -b <game-data-base> --ship-config-dump shipconfig.json
```

输出结构（`ReplayDumper.dumpShipConfigs()` / `buildShipConfigDump`）：

```
{
  "version" : "15.6.0.12830008",   "client_version_from_exe" : "15,6,0,12830008",
  "date_time" : "...", "map_name" : "...", "arena_id" : "...",
  "count" : 24,
  "ships" : [ {
    "meta_id" : 671404547,  "username" : "...", "account_id" : ...,
    "entity_id" : 579778,   "owner_entity_id" : 579777,
    "blob" : {
      "size" : 220,  "hex" : "01000000febfb7f0...",
      "header_version" : 1, "ship_params_id" : 4273977328, "element_count" : 52,
      "element_count_expected" : 52,          # 校验：总 u32 − 3
      "unit_count" : 14, "units" : [ ... ],
      "applied_external" : 0,                 # 外部配置 id（EMPTY_EXTERNAL_CONFIG_ID=0），v13.2+ 才有
      "modernization" : [ ... ], "exteriors" : [ ... ], "supply_state" : 0,
      "color_scheme_count" : 0, "color_schemes" : [ [itemId, scheme], ... ],
      "abilities" : [ ... ], "ensigns" : [ ... ], "ecoboosts" : [ ... ],
      "naval_flag" : 24, "is_owned" : 0, "exp" : 0, "last_boarded_crew" : 58,
      "tail" : { "slots" : [ ... ], "count" : 16 },   # 尾部前向兼容段（8×u32=7 槽+count），仅部分船只
      "consumed_bytes" : 220, "unparsed_size" : 0, "unparsed_hex" : "",
      "u32s" : [ { "off" : 0, "hex" : "00000001", "val" : 1 }, ... ]   # 原始 4 字节序列（逆推布局用）
    }
  }, ... ]
}
```

> 玩家→战舰关联对标 `BattleReportBuilder#buildVehicleEntity`（players 表 Avatar 实体 id → `vehicleToOwner`
> 反查；复用 Avatar id 时即自身）；无法关联到玩家（无 roster）的 Vehicle 也照常输出，身份字段缺省。
> 布局见 `core/.../data/ShipConfig.java` 类注释（对标 WG `ShipConfigFullConverter`）。`element_count`
> 恒等于总 u32 − 3，解析后校验、不一致时 WARN。尾部 `tail` 段（正好 8 个 u32 时）结构化输出为
> 7 个槽位 id + count（客户端「容忍但不读」，疑似 battle cards / visual customization）；非 8 倍数
> 的剩余字节仍在 `unparsed_size`/`unparsed_hex`。`blob.u32s` 给出逐 u32 偏移以便外部项目独立逆推。
