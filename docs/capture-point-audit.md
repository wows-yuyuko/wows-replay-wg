# 占领点（CapturePoint）实现对照与修复记录

> **范围**: Java 占领点实现 vs Rust 参考（`wows-replays/src/analyzer/battle_controller/state.rs` 的 `CapturePointState`、`wows-battle-world` 的 `CapturePointOrder`）。
> **本地参考仓库**: Rust 基准实现在本地 `C:\Users\uuz\Documents\GitHub\wows-toolkit`（`crates/wows-replays`、`crates/wows-battle-world`）；本文引用的 `wows-replays/...`、`wows-battle-world/...` 均指该仓库下的相对路径。
> **更新**: 2026-08；2026-12-24（§2.4）
> **关联文档**: `docs/replay-parser-java-port.md` §8.6（PropertyUpdate）、`docs/replay-parser-battle-report.md` §7.4/§437（CapturePointOrder）、`docs/replay-dumper-minimap.md` §4.2（帧内 capture_points）。

---

## 1. 总体对照

| 维度 | Rust 参考 | Java 实现 | 状态 |
|---|---|---|---|
| 数据源 | InteractiveZone(EntityCreate) + controlPoints/teamsScore PropertyUpdate | `ingestInteractiveZone` + `ingestStatePropertyUpdate`/`ingestComponentsStateUpdate` | ✅ 结构对齐 |
| 存储 | `CapturePointOrder` 索引数组 + 缺位默认占位（`list.size() == maxIndex+1`） | `List<CapturePointState>` + `ensureCpIndex` + `report.CapturePointState.empty(index)` | ✅ |
| 字段 | index/teamId/invaderTeam/hasInvaders/bothInside/isEnabled/progress/x/z/radius | 一致（`BattleWorld.CapturePointState` → `report.CapturePointState`） | ✅ |
| `team_id` 捕获 | - | 0/1/-1 正常（真实回放验证） | ✅ |
| **`progress` 捕获** | - | **恒 0（中途更新丢失）** | ❌ |
| 中途更新（PropertyUpdate 0x23） | 位流路径走查 + 叶子类型化值 | **已接入（§3.5 实现）** | ✅ |

---

## 2. 已修复

### 2.1 `progress` 是二元组（java-port.md §8.6）

游戏下发 `progress` 为 `(value, pointsPerSecond)` 二元组，旧代码只认 `Double` 标量 → 恒 0。

- 新增 `BattleWorld.progressOf(Object)`：`Number` 直接取，`List` 取第一项。
- 应用到 `ingestStatePropertyUpdate`（controlPoints SetKey）与 `ingestComponentsStateUpdate`（captureLogic SetKey）的 `progress` 分支。
- `applyCpDict`（traverseStateDict 路径）原本已处理 `ArrayVal`。

### 2.2 `ingestComponentsStateUpdate` 多占领点串数据

`componentsState → captureLogic → SetKey` 旧代码对**所有**占领点生效（`entityId` 参数未用），多占领点地图互相污染。

- `CapturePointState` 新增 `entityId` 字段（对应 InteractiveZone 实体）。
- `ingestInteractiveZone` 创建时写入 `cpState.entityId = eid`。
- `ingestComponentsStateUpdate` 按 `entityId` 定位目标占领点，未匹配 `log.debug` 跳过（fail-visible）。

### 2.3 `parseNestedPropertyUpdate` bitWidth 公式（关键修复）

`NestedPropertyUpdate`（0x23）载荷头部是位流路径：`cont(1bit) + propIdx(ceil(log2(numProps)) bit)`。

旧公式：
```java
int bitWidth = Integer.SIZE - Integer.numberOfLeadingZeros(
    Integer.highestOneBit(numProps - 1) << 1);   // 多算 1~2 位
```
→ propIdx 越界（如 BattleLogic numProps=12 读出 15）→ 属性名恒 `"nested"` → 所有 PropertyUpdate 被丢弃。

新公式：
```java
int bitWidth = numProps > 1
    ? Integer.SIZE - Integer.numberOfLeadingZeros(numProps - 1)   // ceil(log2(numProps))
    : 0;
```

**验证（真实 15.6.0 回放）**：修复前 `property='nested'`；修复后 `property='state'`（BattleLogic）、`'airDefenseTargetIds'`（Vehicle）等正确解析。

### 2.4 占领点易主后归属队伍不更新（2026-12-24，commit `56eebd7`）

`InteractiveZone` 的 `teamId` 变更原来只更新了玩家归属，没同步到 `CapturePointState.teamId` → 占领点易主后一直停在开局归属。

- `BattleWorld.ingestPropertyChange` 的 `TEAM_ID` 分支：同步 `capturePointOf(eid).teamId = tid`（不是控制点则不动）。
- 抽 `BattleWorld.capturePointOf(int entityId)`，`ingestComponentsStateUpdate` 的 `captureLogic` 查找也复用它。
- 测试：`ingest/CapturePointOwnerTest`（新增，易主后 `teamId` 跟随）。

---

## 3. 已解决：NestedPropertyUpdate 值解码

### 3.1 现象

修复 bitWidth 后，属性名能解析出来，但 `ingestPropertyUpdate` 仍把**整段载荷**当 pickle 解码，首字节是路径位（如 `0xBC`）非 pickle opcode → 提前 `return`，`ingestStatePropertyUpdate` 从未被调用。

### 3.2 证据

对真实回放的 `state` PropertyUpdate 做诊断：
- 载荷示例：`bc b4 80 01 b0 c7 a4 ff b0 c7 a4 ff 00 00 d0 07`
- 路径 = `cont(1) + propIdx(4bit,=7,state)` = 5 bit
- 对字节偏移 0..6、位偏移 3..8 分别打包后 `PickleReader.decode`，**均未得到 `{levels, action}` 结构**（得到 PickleObject/String/Long 等垃圾）。

### 3.3 结论（2026-08 已用真实回放 + 本地 Rust 参考验证）

**`ingestStatePropertyUpdate` 的"载荷是 `{levels, action}` pickle"假设与实际线格式不符** —— 已证实。

实际格式（java-port.md §8.6 + 本地 `wows-toolkit/crates/wows-replays/src/nested_property_path.rs`）：
载荷 = `[位流路径][字节对齐叶子类型化值]`——
1. **顶层**：`cont(1 bit，恒 1)` + `propIdx(ceil(log2(numClientProps)) bit)`；
2. 递归读 `cont` 位（1=继续深入，0=终点到达更新层），每层按容器类型读索引位：
   - FixedDict → `ceil(log2(属性数))` bit（静态，来自 def schema）；
   - Array → `ceil(log2(当前数组长度))` bit（**依赖当前属性值**，需维护值树）；
3. 走到底后，**补位到字节边界**，剩余字节就是该叶子属性的类型化值，按 def schema（BigWorld RPC，little-endian）解码；
4. 标量叶子（如 `teamsScore[*].score`）没有额外 `cont` 位：在容器层读完索引后直接字节对齐读值（新版 Rust `read_aligned_scalar`）。

**验证数据**（`NestedPropertyUpdateDiagIT`，15.6.0 真实回放，9259 个 NestedPropertyUpdate）：
- 按上述语义解码成功 **7309 (79%)**，全为路径走查 + 叶子值，**无一是 pickle**；
- `InteractiveZone.componentsState.captureLogic.progress`（FLOAT）：解出 `1/60 → 20/60` 连续占领进度（`0.0166 → 0.3333`）；
- `captureLogic.invaderTeam/teamId`（INT8）：解出 `0 / 1 / -1`（中立/队伍1/队伍2）；
- `BattleLogic.state.missions.teamsScore[N].score`（UINT16）：解出 `100~266` 队伍比分；
- 失败 1950 个均为 `Vehicle.airDefenseTargetIds`（`ARRAY<ARRAY<PLANE_ID>>`）——诊断未维护当前值，嵌套数组索引位宽拿不到，属**值追踪缺口而非格式错误**。

**本地 Rust 参考版本注意**：本地 `wows-toolkit` 的 `nested_property_path.rs` 是旧版（无 scalar 叶子分支）；真实载荷含 scalar 叶子（`score`/`progress` 等），须按新版（0.44+ `read_aligned_scalar`）语义实现。

### 3.4 影响（修复前）

- `controlPoints[].progress` 中途变化：丢失（恒 0）
- `teamsScore` 中途变化：丢失
- `timeLeft` 更新：丢失

修复前只剩 BattleLogic EntityCreate（`ingestBattleLogic`）的初始快照。§3.5 实现后这些中途更新已能应用（progress/比分），`timeLeft` 为顶层 UINT16 标量、走 EntityProperty 更新（`BattleWorld.handlePropertyUpdate` TIME_LEFT 分支），不受嵌套更新影响。

### 3.5 实现（2026-08 已完成）

**Parser（core）**：
1. `parseNestedPropertyUpdate` 用 spec 的 ArgType（`clientProperties[i].propType()`）递归走路径，产出 `(path, NestedUpdate)`；从剩余位流按 `leafArgType` 解码成 `ArgValue`，随 `PropertyUpdatePacket` 传递。
   - `EntityState.properties` 改为**名字键值**（`Map<String, ArgValue>`）并随 EntityCreate/EntityProperty/PropertyUpdate 应用回写——Array 索引位宽（`ceil(log2(当前长度))`）依赖它；
   - 未物化容器（NullVal）用默认空容器替换返回（对标新版 Rust `default_arg_value` + 父层写回）；
   - 标量叶子走 `parseAlignedScalar`（字节对齐后读值，对标新版 Rust `read_aligned_scalar`），不再递归进 primitive。

**BattleWorld（ingest）**：
2. `ingestPropertyUpdate` 改为按解码后的 `path`/`action` 直接应用：
   - `InteractiveZone.componentsState.captureLogic.{field}` → 定位占领点并更新 `progress`/`invaderTeam`/`hasInvaders`/`bothInside`/`isEnabled`；
   - `BattleLogic.state.missions.teamsScore`（全量 SetKey / 元素 SetKey / SetElement）→ 更新 `teamScores`；
   - `state.weather.localWeather[N].{...}` → 更新 `weatherZones`；
   - 替代原 `{levels, action}` pickle 假设。

**验证**：`MinimapExtractorIT` 断言占领点 progress 出现非零值；真实回放输出 `temp/compare/java_minimap.json` 现含 799 个非零 `progress`（如 `0.1 → 0.15` 连续占领进度），修复前全为 `0.0`。

3. 位流读取器支持任意位偏移取值（`BitReader`，MSB-first，对标 Rust `read_u8` + 字节对齐 `read_u8_slice`）。

> 注意：本地 `wows-toolkit` 的 `nested_property_path.rs` 是旧版（无 scalar 叶子分支）；实现按新版（0.44+ `read_aligned_scalar`/`default_arg_value`）语义。

---

## 4. 验证方法

### 4.1 回归验证（已通过）

```bash
mvn -pl wows-replay-wg-dumper,wows-replay-wg-ingest -am test \
  -Dtest=MinimapExtractorIT,ReplayAnalyzerIT,ReplayAnalyzerTest,BattleWorldIT \
  -Dsurefire.failIfNoSpecifiedTests=false
```
期望 13/13 通过。`MinimapExtractorIT` 已断言帧含船位/伤害/齐射/命中/沉船/比分/占领点。

### 4.2 bitWidth 修复验证

在 `MinimapExtractorIT`（或新测试）中处理真实回放，断言 `BattleWorld` 收到的 `PropertyUpdate` 属性名非 `nested`：
- 修复前：`ingestPropertyUpdate` 全收到 `property='nested'`。
- 修复后：BattleLogic 收到 `'state'`，Vehicle 收到具体属性名。
（可用 `logback` 观察 `PropertyUpdate: entity=... property='state'`。）

### 4.3 NestedPropertyUpdate 值解码验证（已通过，2026-08）

`NestedPropertyUpdateDiagIT`（wows-replay-wg-dumper 测试）镜像 Rust 位流路径 + 叶子值解码跑真实回放：
- 9259 个 NestedPropertyUpdate，7309 (79%) 按位流路径+叶子值解码成功（非 pickle）；
- 断言 `captureLogic.progress` 解出 `[0,1]` 占领进度、`teamsScore.score` 解出队伍比分。

```bash
mvn -pl wows-replay-wg-dumper -am test -Dtest=NestedPropertyUpdateDiagIT \
  -Dsurefire.failIfNoSpecifiedTests=false
```

### 4.4 占领点 progress 验证（已通过，2026-08）

`MinimapExtractorIT` 新增断言：帧内 capture_points 出现 `progress() > 0`。跑完检查输出：

```bash
Get-Content temp/compare/java_minimap.json | Select-String '"progress" : 0\.[1-9]'
```
期望 799 个非零 progress（如 `"progress" : 0.15`）。修复前为全 `0.0`。

```java
assertTrue(out.frames().stream().flatMap(f -> f.capturePoints().stream())
        .anyMatch(cp -> cp.progress() > 0), "占领点 progress 应被捕获");
```

### 4.5 端到端对照

`temp/compare/java_minimap.json`（minimap 帧，含 capture_points/progress）与 Rust `replay-dumper` 输出 diff，逐帧对齐 `progress`/`team_id`。

---

## 5. 变更文件

- `core/.../packet/Parser.java`：bitWidth 公式修复（§2.3）；NestedPropertyUpdate 值解码实现（§3.5）——`walkNested`/`terminalCommand`/`parseAlignedScalar`，`EntityState.properties` 改名字键值并维护当前值树
- `core/.../packet/NestedUpdate.java`：解码后的更新命令类型（SetKey/SetElement/SetRange/RemoveRange）
- `core/.../packet/PropertyUpdatePacket.java`：增加解码后的 `path`/`update` 字段
- `ingest/.../BattleWorld.java`：`progressOf`（§2.1）、`CapturePointState.entityId` + `ingestComponentsStateUpdate` 定位（§2.2）；`ingestPropertyUpdate` 改按解码 path/action 直接应用（§3.5）
- `dumper/.../minimap/NestedPropertyUpdateDiagIT.java`：值解码验证（§3.3，镜像 Rust 位流路径+叶子值语义）
- `dumper/.../minimap/MinimapExtractorIT.java`：占领点 progress 非零断言（§4.4）
- 文档：本文
