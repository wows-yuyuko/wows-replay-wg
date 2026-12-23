# wows-replay-wg 性能优化记录

> 针对 core 缓存架构与 dumper 管线的一次性能审查与优化总结，以 15.6.0 真实回放
> （`temp/wows-data`）与 `ReplayDumperMeTest` 端到端验证。
> 相关提交：`96f452b`、`141cab2`、`edab54a`、`e45c84d`。

## 1. 缓存架构优化（core 模块）

### 1.1 双重缓存：EntityRegistry 内层缓存收归 GameDataCache

**问题**（审查发现）：

- `EntityRegistry` 自带 `Map<Version, List<EntitySpec>>` 内层缓存，而 `GameDataCache`
  已按 `VersionKey(major, minor, patch)` 缓存了整个 `EntityRegistry` 实例——两层缓存同一份数据。
- 内层缓存键用**完整 `Version`（含 build）**，外层键忽略 build，且每个 `EntityRegistry`
  的 loader 已绑定单一游戏数据目录（`SpecLoader.parseAll(version)` 根本不使用 version 参数）：
  同一 patch 不同 build 的回放解析同一目录时，内层缓存必然 miss，**同一份 def 被重复完整解析**。
- 内层 `ConcurrentHashMap` 无淘汰，绕过外层 `maxSize` LRU 上限。
- 全项目 `new EntityRegistry(` 仅 `GameDataCache` 一处，内层缓存无任何独立用途。

**修复**（`96f452b`）：缓存职责唯一化。

- `EntityRegistry` 删缓存，退化为纯解析器；
- `GameDataCache` 缓存**解析结果 `List<EntitySpec>`**（而非提供者实例），返回版本无关的
  `EntitySpecProvider`，同一数据目录所有 build 共享一份列表。

### 1.2 store 值类型演进：Object → sealed → 单 record

**第一版**（`141cab2`）：`Map<VersionKey, Object>` 改为 `Map<VersionKey, Cached>`，

- `sealed interface Cached permits ConstantsEntry, EntitySpecsEntry, WowsInfoEntry`，
  编译器保证 store 不会出现三种之外的条目，替换裸 `Object` + 强转；
- 实现坑：接口名 `Entry` 会与匿名 `LinkedHashMap` 子类作用域内的
  `java.util.LinkedHashMap.Entry` 撞名（`removeEldestEntry` 覆写签名解析错类型），改名 `Cached` 解决。

**第二版**（`edab54a`）：按"一个版本一个键"收敛为单入口。

- 新增顶层 `public record GameDataEntry(JsonConstantsProvider constants,
  EntitySpecProvider entitySpecs, WowsInfo wowsInfo)`，整版本急切加载；
- `GameDataCache` 只保留唯一入口 `GameDataEntry gameData(ReplayFile)`，
  删除 `constants/entitySpecs/wowsInfo` 的 ReplayFile 与 `(VersionKey, Path)` 全部旧入口；
- `VersionKey` 去掉 `subKey` 字符串维度；store 类型 `Map<VersionKey, GameDataEntry>`，
  零强转、零 `Object`；
- 调用方 `ReplayDumper` 构造函数一次 `cache.gameData(primary)`，后续从 `gameData` 字段取值。

**设计取舍**（方案 A 急切加载）：

- 生产路径（`ReplayDumper`）三个数据本来就全部需要，急切加载零额外成本；
- 代价：只取 `entitySpecs` 的调用方（3 个 IT 测试）会多解析 constants/wowsinfo——接受；
- 已验证方案 B（record 包三个 Memoized 惰性组件）保留按需加载语义，但需新增工具类与
  可变状态，复杂度对收益不划算，未采用。

## 2. ReplayDumper 性能审查

### 2.1 已修复：消耗品事件匹配 O(事件数 × 全表) → O(1)（`e45c84d`）

**问题**：`buildGameEvents` 中每个 consumable 事件做流式匹配——先扫玩家自己的能力列表，
未命中再调 `WowsInfo.consumableFindFilter` 对 wowsinfo consumables **全表线性扫描**
（每事件最坏数千次 `equalsIgnoreCase`）。

**修复**：事件循环前建两个 filter 索引（各一次 O(N)）：

- `allByFilter`：全局 `filter → Abilities` 兜底索引；
- `playerByFilter`：每玩家 `filter → Abilities` 偏好索引（空槽 id=0 直接跳过）。

事件处理变为两次 `HashMap.get`。行为等价：

- 忽略大小写用 `toLowerCase(Locale.ROOT)` 归一化键（等价 `equalsIgnoreCase`）；
- 首匹配语义用 `putIfAbsent` 保留（与 `findFirst` 同迭代顺序结果一致）；
- `ctName == null` 时仍返回 null。

**数据佐证**（15.6.0 `wowsinfo.json` 实测）：201 个能力、50 个 filter，
**31 个 filter 对应多个不同 id**（如 `CRASHCREW` 12 个 id、`SPEEDBOOSTERS` 15 个 id）。
因此"按能力 id 去重合并所有玩家消耗品 + 一次过滤"的备选方案**不可行**——会丢掉
"玩家自己的能力优先"语义，同 filter 不同 id 时可能选错能力导致 `consumable_id/name` 输出错误。

### 2.2 审查过、未修改（按当前使用模式无影响）

| # | 发现 | 结论 |
|---|---|---|
| 2.2.1 | `parseSpaceSize` 每次 `dump()` 都重读文件 + 重建 DOM | `ReplayDumper` 一次性调用即销毁（不重复调 `dumpJson`+`dumpPrettyJson`），无影响，不改 |
| 2.2.2 | `out.put("players", JsonMapper.toTree(players))` 双重序列化 | 可删 `toTree` 直接放 `List`（输出不变），收益微小，未改 |
| 2.2.3 | `this.cache.getLangProvider(this.options.lang(), ...)` 每项重复调用 | 可提局部变量，收益微小，未改 |
| 2.2.4 | 空 minimap map 无条件分配 | 可移入 if，收益微小，未改 |

### 2.3 非问题项（固有成本，不建议动）

**game_events 排序**（`buildGameEvents` 末尾 `events.sort(...)`）：

- 四个事件流（consumable/kill/chat/voiceline）各自按时间有序，但互相乱序；
  `game_events` 语义是全局时间线，下游按数组顺序回放，不排序会变成按类型分块的乱序输出；
- 排序为 O(N log N)、N 为数千、亚毫秒级，开销可忽略；同 clock 稳定排序保持
  消耗品→击杀→聊天→语音 的插入顺序（有定义）；
- 理论上可改 4 路归并（各流已有序）省掉排序，收益趋零，不值得。

**mmFrames / 事件全量驻内存**：

- minimap 输出格式本身就是全量帧时间线（且 `compressLevel>0` 是对整个 minimap 对象
  拼完后再 Brotli，压缩前数据必须全在内存）；单场约 2400 帧 × 几 KB ≈ 几 MB~十几 MB；
- game_events 列表就是最终 JSON 字段本体，必然驻内存；
- 单场无压力；仅多场并行/超长对局时内存线性增长需关注（此时优先考虑流水线复用或
  Jackson 流式输出，而非改这两处逻辑）。

### 2.4 设计注意

- `dumpJson()` / `dumpPrettyJson()` / `dumpMerged()` 各自独立完整跑一遍管线
  （整包遍历 + BattleWorld 重建）；当前按一次性调用设计，若外层需多方法连调会重复解析。

## 3. 结论

- 缓存层：缓存职责唯一（`GameDataCache` 单入口）、值类型自文档化（`GameDataEntry`）、
  键一致（按 major.minor.patch 去重，消除 build 差异重复解析）；
- dumper 层：唯一算法热点（消耗品匹配）已消除，其余为语义必需或固有成本；
- 当前单场解析无性能瓶颈；遗留项 2.2.2~2.2.4 为可选微优化，多场并行时才需重新评估内存模型。
