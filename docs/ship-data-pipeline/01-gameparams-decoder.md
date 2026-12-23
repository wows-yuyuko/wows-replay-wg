# 01 · GameParams.data 解码器：Java 设计

> 归属：`wows-replay-wg-shipdata` 的 `pickle/` 与 `gameparams/` · 状态：**P1 ✅ 已实现**（文件层、pickle 读取、顶层字典、索引；15.10 真实样本验证）
> 全库进度：**P0 ✅ / P1 ✅ / P2 ✅ / P3 ✅ / P4 ✅ / P5 ✅**（145 单测 / 23 测试类 / 8 船 golden + 1246 船全量 golden + 8 build golden）· **P6 ⬜**（详见 09 §11 收尾状态）
> 本文以 **Java 侧设计**为主线；`wows-toolkit` 只是参考实现（不是规范），对照集中在文末「附录 A」。
> 实体建模见 [02-entity-model.md](./02-entity-model.md)；卡面引擎见 [03-ttx-engine.md](./03-ttx-engine.md)；与参考实现的差异取舍见 [10-our-design.md](./10-our-design.md)。

---

## 0. 范围与调用链

`wows-replay-wg-shipdata` 是被其他项目**作为依赖库引入**的模块；调用方直接调用 Java 类。解码层只负责一件事：**把一个 `GameParams.data` 文件读成可查的实体集**。

```
GameParamsFile.read(Path)                     → Content(pickle, fileBytes, inflatedBytes)     §1
GameParamsPickleReader.read(Content.pickle()) → Decoded(value, protocol, opcodeCounts, …)     §3~§5
GameParamsRoot.baseDict(Decoded.value())      → Map<String,Object> 基础实体字典                §2
GameParamsIndex.build(baseDict, warnings)     → GameParamsIndex（byId / byIndex / byName）     02 §3
```

**已实现 ✅**

| 类 | 角色 |
|---|---|
| `pickle.GameParamsPickleReader` | pickle 读取器：协议 2 为主，兼容 0/1/4/5 常见 opcode；显式栈 + memo + 审计计数 |
| `pickle.RawObject` / `pickle.Tuple` / `pickle.PickleException` | 白名单类实例 / tuple 值 / 带 offset+opcode 的解码异常 |
| `gameparams.GameParamsFile` | 读文件 → 字节逆序 → zlib inflate → pickle 字节流；`Content` 带文件/解压大小 |
| `gameparams.GameParamsRoot` | 顶层形态判定 → 取基础字典 |
| `gameparams.ParamType` / `RawParamMapper` | `typeinfo.type` 归类、原始 dict → `Param`（02 §1） |
| `gameparams.GameParamsIndex` | 三张索引表 + 类型计数审计（02 §3） |
| `gameparams.GameParamsFormatException` | 文件/格式错误（checked） |

**状态**：解码层 P1 ✅；P4 产物写出（emit / view / manifest）与库 API 包装、P5 扩展卡面已在后续阶段完成（收尾 145 tests，见 09 §11）。P6 接入方/接口未开始。解码层没有全局状态：每次调用新建 reader，线程内可重入。

---

## 1. 文件层：`GameParamsFile`

### 1.1 三段式

```
bytes = Files.readAllBytes(path)
bytes = reverse(bytes)            // ① 整文件字节逆序
raw   = zlib.inflate(bytes)       // ② InflaterInputStream 整段读完
value = pickle 解析(raw)          // ③ 协议 2 的 pickle → 值树（§3）
```

- ① 在内存里反转整个数组（`reversed[i] = raw[raw.length - 1 - i]`），② 用 `InflaterInputStream` 一次 `readAllBytes()`。没有 gzip 头，就是 zlib 流。
- **文件名不参与解码**：`GameParams.data` / `GameParams_py2.data` / `GameParams_py3.data` 走同一流程，只看内容；调用方传哪个文件就解哪个。
- 入口与返回值（`gameparams/GameParamsFile.java`）：

```java
public record Content(byte[] pickle, long fileBytes, long inflatedBytes) {}
public static Content read(Path file) throws GameParamsFormatException
```

`fileBytes` / `inflatedBytes` 供调用方记录日志、核对样本；不进入 `Param` 或产物。

### 1.2 实测（15.10 live 样本）

样本：`temp/wows-data/data-15.10.0.0.13533378/live/GameParams.data`（测试里用相对模块目录的 `../temp/wows-data/...`；缺失时 `assumeTrue` 整类跳过）。实测如下；其中前三行由 `GameParamsFileTest.readsRealSample` 直接断言，顶层 13 键来自实测（README §2）：

| 项 | 值 |
|---|---:|
| 原文件 `fileBytes` | 17,424,739 B |
| 反转 + inflate 后 `inflatedBytes` | 91,641,227 B（> 90,000,000） |
| pickle 头两字节 | `80 02` → `PROTO 2` |
| 顶层 | `dict`，13 个键（§2） |

早先另测的 PT 样本（`D:/mod_ships/_cache/World_of_Warships_PT/GameParams.data`）为 17,425,143 B → 91,641,063 B：同格式，数值略有差异。所以**文件大小只作样本断言，不能写死进逻辑**。

**实测耗时**（本机 Java 25，`-Xmx6g`，15.10）：inflate ≈ 0.36 s、pickle ≈ 2.0 s；另一轮全量口径 decode+index ≈ 1.75 s（10 §5）。两轮量级一致。目标「解压 ≤ 1 s、pickle ≤ 8 s、峰值堆 ≤ 2 GB」有充分余量；峰值堆未正式测（P4）。

### 1.3 文件层错误（全部 `GameParamsFormatException`，checked）

| 条件 | 消息前缀 |
|---|---|
| `file == null` / 不存在 / 不是普通文件 | `GameParams 文件不存在或不是文件: …` |
| `Files.readAllBytes` IOException | `读取失败: …` |
| 0 字节 | `文件为空: …` |
| 反转后不是合法 zlib / 截断 / 损坏 | `inflate 失败（不是 GameParams.data 或已损坏）: …，head=<反转后前 16 字节 hex>` |
| 解压结果 0 字节 | `inflate 结果为空: …` |

「不是 zlib」由 `InflaterInputStream` 抛 `IOException` 判定，异常消息里带反转后前 16 字节 hex，便于排查传错文件。调用方把 `GameParamsFormatException` 与 `PickleException` 都当输入错误处理即可；库 API 约定见 [06-library-api-and-io.md](./06-library-api-and-io.md)。

---

## 2. 顶层结构：`GameParamsRoot.baseDict`

15.10 顶层 dict 的 13 个键：

```
''  RU  CN  PT  LOC  NA  ASIA  ST  PS  EU  CLANST  TST  XBOX
```

每个键的值都是一个 dict（区域变体；各 dict 的实体数同为 24,496）。**只取 `''` 基础字典**。`GameParamsRoot.baseDict(Object root)` 支持的形态：

| 顶层形态 | 取法 |
|---|---|
| `{"": {...}}`（现代 WG） | `root[""]`，必须是 dict（`Map` 或 `RawObject`） |
| 扁平 dict（旧 WG / Lesta） | 整个 root 当基础字典 |
| `list` 且首元素是 dict | 首元素 |
| `Tuple` 且首元素是 dict | 首元素 |
| 其他（null / 字符串 / 空 list / 首元素非 dict / `{"": 非dict}`） | `GameParamsFormatException`（如 `unsupported root: None`、`基础字典（键 ''）不是 dict: str`） |

- 实现：`Map` 含 `""` 键就按 wrapper 走（不会把名为 `""` 的实体当实体）；结果复制到新的 `LinkedHashMap<String,Object>` 并保持原顺序；实体键不是 String → `GameParamsFormatException("实体键不是 str: …")`。
- 区域 dict 只存在于 `Decoded.value` 的值树中；`baseDict` 返回后只保留基础字典，`GameParamsIndex` 不持有整棵树，区域部分可被 GC。
- 旧 WG / Lesta 的扁平、list、tuple 形态本机未实测，但有单测（`GameParamsRootTest`）；未知形态明确抛错，不猜。

---

## 3. pickle 值模型与读取 API

### 3.1 值模型

| pickle | Java 表示 |
|---|---|
| `dict` | `LinkedHashMap<Object,Object>`（保持插入序） |
| `list` | `ArrayList<Object>` |
| `tuple` | `pickle.Tuple(List<Object>)`（不可变视图，与 list 区分） |
| `None` | `null` |
| `bool` | `Boolean`（`NEWTRUE` / `NEWFALSE`） |
| 整数 | `Long`；超出 64 位 → `BigInteger` |
| 浮点 | `Double` |
| Py2 bytes / str | `String`（UTF-8 严格优先 → latin1 回退，§4.2） |
| unicode | `String`（UTF-8） |
| bytes | `byte[]` |
| 白名单类实例 | `pickle.RawObject(className, fields)`（`fields` 是可变 `LinkedHashMap`） |

`RawObject` 是 GameParams 实体（`GPData`）与 `TypeInfo` 的载体：`className()` / `fields()` / `get(key)`。`Tuple` 不可变，`values()` 返回背后列表（调用方只读）。`GLOBAL`、`_reconstructor` 在读取过程中是 reader 私有的 `ClassRef` / `FuncRef` 中间态，**不会出现在返回值里**。

### 3.2 读取 API 与审计

```java
public record Decoded(Object value, int protocol,
                      Map<String, Integer> opcodeCounts,
                      int maxMemoIndex, List<String> globals) {}

public static Object  GameParamsPickleReader.decode(byte[] data);   // 只要 value
public static Decoded GameParamsPickleReader.read(byte[] data);     // 要审计
```

- `protocol`：读到的 `PROTO` 值；未出现 `PROTO` 时为 0。
- `opcodeCounts`：按 opcode（0..255 顺序）过滤零计数后的 `LinkedHashMap<opcodeName, count>`；名字来自 `opcodeName(int)`（未知 → `0xNN`）。
- `maxMemoIndex`：写入过的最大 memo 下标（没有则 −1）。
- `globals`：遇到的白名单 GLOBAL 全名（`module.name`，按出现顺序）。

读取是**单遍、显式栈、无递归**：`byte[] data` + `int pos`，`ArrayList<Object> stack`，`ArrayList<Integer> marks`，`ArrayList<Object> memo`，`int[256] counts`。读到 `STOP` 返回栈顶（空栈返回 null）；`STOP` 之后的字节不再看；到 EOF 还没碰到 `STOP` → 报错。

---

## 4. `GameParamsPickleReader` 设计

### 4.1 opcode 覆盖

| 类别 | 已实现 opcode |
|---|---|
| 帧 / 结束 | `PROTO` `FRAME`（跳过 8 字节长度） `STOP` |
| 栈 | `MARK` `POP` `POP_MARK` `DUP` |
| 容器 | `EMPTY_TUPLE` `EMPTY_LIST` `EMPTY_DICT` `EMPTY_SET` `LIST` `DICT` `TUPLE` `TUPLE1` `TUPLE2` `TUPLE3` |
| 累加 | `APPEND` `APPENDS` `ADDITEMS` `SETITEM` `SETITEMS` |
| 标量 | `NONE` `NEWTRUE` `NEWFALSE` `BININT` `BININT1` `BININT2` `INT` `LONG` `LONG1` `LONG4` `FLOAT` `BINFLOAT` |
| 字符串 / 字节 | `BINSTRING` `SHORT_BINSTRING` `BINUNICODE` `SHORT_BINUNICODE` `BINUNICODE8` `UNICODE` `STRING` `BINBYTES` `SHORT_BINBYTES` `BINBYTES8` `BYTEARRAY8` |
| memo | `BINGET` `BINPUT` `LONG_BINGET` `LONG_BINPUT` `GET` `PUT` `MEMOIZE` |
| 对象 | `GLOBAL` `STACK_GLOBAL` `OBJ` `INST` `NEWOBJ` `NEWOBJ_EX` `REDUCE` `BUILD` |

- 15.10 实际出现 31 种（§5.2）；上表其余是给协议 0/1/4/5 版本与生成器留的实现（如 `FRAME` / `STACK_GLOBAL` / `MEMOIZE` / `SHORT_BINUNICODE` / `NEWOBJ_EX` / `EMPTY_SET` / `LONG4` / `REDUCE`）。
- **不支持**：`EXT1` / `EXT2` / `EXT4`、`PERSID` / `BINPERSID`、`NEXT_BUFFER` / `READONLY_BUFFER`、`FROZENSET` 等 → 立即 `PickleException`，绝不静默跳过。未知 opcode 同理。
- 栈不变量：`MARK` 记录 `stack.size()`；容器收集按 mark 切段；`APPENDS` / `SETITEMS` / `ADDITEMS` 的目标在 mark 之前（`belowMark(m)`）；`DICT` / `SETITEMS` 奇数项 → 报错；目标类型不对（如对非 dict 做 `SETITEM`）→ 报错。

### 4.2 标量与字符串规则

- **整数**：`BININT` 小端有符号 4 字节；`BININT1` / `BININT2` 无符号；`LONG1` / `LONG4` 小端补码（1 字节 / 4 字节长度）。统一转 `BigInteger` 后 `normalizeLong`：`bitLength() < 64` → `long`，否则保留 `BigInteger`。
- 文本协议（0/1）：`INT` / `LONG`（去尾部 `L`）/ `FLOAT`（`inf` / `-inf` / `nan` 特判）逐行解析；`readLine` 用 ISO-8859-1 保字节。
- **`BINFLOAT` 是大端 IEEE754**（8 字节，按 `>d` 读）。
- **Py2 字节串**（`SHORT_BINSTRING` / `BINSTRING` / `STRING`）：`decodeBytes` — 全 ASCII → ISO-8859-1；含高位字节 → UTF-8 严格解码（`REPORT`，坏字节抛 `CharacterCodingException`）→ 失败回退 latin1。**全程不产生替换字符**：能 UTF-8 就 UTF-8，否则保字节。
- **Unicode 串**（`BINUNICODE` / `SHORT_BINUNICODE` / `BINUNICODE8`）直接按 UTF-8 `new String`（不做严格校验）。
- `STRING`（引号 + 反斜杠转义，支持 `\x` / 八进制）与 `UNICODE`（raw-unicode-escape）是协议 0 路径：已实现，15.10 未用。
- 长度检查：`checkedLen` 要求 `0 ≤ len ≤ 剩余字节`；`LONG1` / `LONG4` 长度上限 1,000,000；`BINUNICODE8` / `BINBYTES8` 用 64 位读长度后再 `checkedLen`。
- `BINBYTES` / `SHORT_BINBYTES` / `BINBYTES8` / `BYTEARRAY8` 保留 `byte[]`；GameParams 里未出现。

### 4.3 对象构造：白名单与 `RawObject` / `BUILD` / `REDUCE`

`GLOBAL` 只放行四类名字，其余直接抛错（**fail-closed**：不加载任意类，也不执行任意代码）：

| GLOBAL | 处理 |
|---|---|
| `GameParams.GPData` | `ClassRef("GPData")` → `RawObject("GPData")` |
| `GameParams.TypeInfo` | `ClassRef("TypeInfo")` → `RawObject("TypeInfo")` |
| `copy_reg._reconstructor` / `copyreg._reconstructor` | `FuncRef("_reconstructor")`（供 `REDUCE`） |
| `__builtin__.object` / `builtins.object` | `ClassRef("object")` → `RawObject("object")` |
| 其他 | `PickleException("unsupported GLOBAL: module.name")` |

- `NEWOBJ`：`cls, argsTuple` → `instantiate(cls, args)`；`NEWOBJ_EX` 额外一个 kwargs（弹出忽略）。
- `OBJ`：mark 之后第一个元素是类，其余是 args；`INST`：先读 module/name，再取 mark 之后的 args。
- `instantiate`：只接受 `GPData` / `TypeInfo` / `object`；若恰好一个参数且是 Map，直接合并进 `fields`（个别版本的 `GPData({...})` 构造形态），其余构造参数不保存。
- `REDUCE`：`_reconstructor(cls, base, state)` → `instantiate(cls, [])` 再合并 `state`（Map 或 `(dict, slotState)` 二元组）；`func` 是白名单 `ClassRef` 时按 `instantiate(func, args)`；其他 callable → 报错。
- `BUILD`：栈顶 `state`，下一层 `target` 必须是 `RawObject`（`state == null` 时 no-op）。`state` 为 Map → 按 `fields.put` 合并（同 key 后者覆盖）；`state` 为 `Tuple` → 必须 2 元 `(dict, slotState)`，两部分各合并 Map（非 Map 部分跳过）；其他 state → 报错。state 的 key 非 String → 报错。
- **`TypeInfo` 不会转成普通 Map**：保持 `RawObject("TypeInfo")`，下游 `Fields.asMap` 统一按 dict 读（`type` / `species` / `nation`）。
- `RawObject.fields` 是可变 `LinkedHashMap`（`BUILD` 阶段就地合并）；读出后按只读使用。

### 4.4 memo

- 存储：`ArrayList<Object> memo`。`BINPUT` / `LONG_BINPUT` / `PUT` 写 `peek()`；`BINGET` / `LONG_BINGET` / `GET` 读；`MEMOIZE` 写 `memo.size()`。
- 写入允许跳号：`memoSet` 用 `null` 补齐到 `idx` 再 set。因此**读到的 null 可能是没写过的占位**。
- 读：`idx < 0 || idx >= memo.size()` → `PickleException("memo index out of range: …")`；写：`idx > 100_000_000` → 报错。
- `maxMemoIndex` 记录最大写入下标；15.10 实测 **1,306,729**（`LONG_BINGET` 805 万次 → memo 查表是最热路径，直接用数组下标）。
- 读入用 `byte[]` + `pos` 指针，不用 `DataInputStream` 逐字节；`LONG_BINGET` 读 4 字节小端后直接索引。

---

## 5. 15.10 实测 pickle 特征

### 5.1 顶层与类型分布

顶层 13 键（§2）；基础字典 **24,496** 实体。`typeinfo.type` 原始计数（`GameParamsIndex.typeCounts()`，升序）：

已归入 `ParamType` 的 9 类：`Ship 1,246`、`Unit 7,437`、`Projectile 3,310`、`Gun 2,469`、`Exterior 2,381`、`Aircraft 894`、`Crew 670`、`Ability 209`、`Modernization 136`。

其余 16 类共 5,744 个 → `ParamType.OTHER`（`unmappedTypeCounts()`）：
`Achievement 437, BattleCard 403, BattleScript 85, Building 99, Campaign 347, Catapult 104, ClanSupply 93, Collection 1,409, Component 16, Director 546, DogTag 634, Finder 324, Other 771, Radar 357, Reward 109, Sfx 10`。

两类计数合计 24,496。`GameParamsRealDataTest` 断言 24,496 及其中 Ship / Unit / Projectile / Gun / Exterior / Aircraft / Crew / Ability / Modernization 九类计数，且 index 之后 warnings 为空。

### 5.2 opcode 频次（15.10，`Decoded.opcodeCounts`）

```
LONG_BINGET 8,058,895   BINFLOAT 3,209,982      LONG_BINPUT 1,306,474   BINGET 743,757
SHORT_BINSTRING 482,295 BININT1 404,817         TUPLE2 397,462          MARK 376,499
EMPTY_TUPLE 322,435     EMPTY_DICT 298,513      SETITEMS 279,511        BUILD 264,660
NEWFALSE 253,105        NEWOBJ 240,164          NEWTRUE 172,725         EMPTY_LIST 154,651
NONE 140,521            BININT 128,558          LONG1 83,413            APPENDS 63,924
TUPLE3 60,965           APPEND 47,911           OBJ 24,496              TUPLE1 17,333
BININT2 16,497          SETITEM 14,368          TUPLE 8,568             BINPUT 255
GLOBAL 2                PROTO 1                 STOP 1
```

- `GLOBAL` 只有两个：`GameParams.GPData`、`GameParams.TypeInfo`（`Decoded.globals` 顺序也是这个）。
- `OBJ` 24,496 次 = 每个顶层实体一次；`NEWOBJ` 24 万次（内嵌对象 / TypeInfo 等）。
- 本样本没有 `REDUCE` / `INST` / `FRAME` / `STACK_GLOBAL` / `MEMOIZE`；这些是兼容其他版本/生成器的实现。

### 5.3 样本值形态

- 实体值为 `RawObject("GPData")`；`typeinfo` 为 `RawObject("TypeInfo"){type, species, nation}`。
- Ship 的顶层 `nation` 字段为 null —— nation 要取 `typeinfo.nation`（`RawParamMapper` 从 typeinfo 读）。
- 例：`PZSC719_Tianjin` 的 `typeinfo` = `{type: Ship, species: Cruiser, nation: Pan_Asia}`。

---

## 6. 错误处理、不变量与取舍

### 6.1 异常边界

| 异常 | 来源 | 语义 |
|---|---|---|
| `GameParamsFormatException`（checked） | `GameParamsFile.read`、`GameParamsRoot.baseDict`、`RawParamMapper.toParam`、`GameParamsIndex.build` | 输入文件 / 格式错误 |
| `PickleException`（runtime） | `GameParamsPickleReader` | pickle 流非法；`offset()` / `opcode()` 可定位 |
| `IllegalArgumentException` | `ShipMapper.toShip` 传了非 SHIP | 调用方误用（02 §4） |

`PickleException` 消息统一追加 `(offset=<byte 偏移>, opcode=0x<hex>)`；`offset` 取当前 `pos - 1`（出错 opcode 的位置）。常见触发：

| 场景 | 消息示例 |
|---|---|
| 空流 | `empty pickle stream` |
| 截断 / 越界读 | `truncated pickle stream (need N bytes)` |
| EOF 前没有 STOP | `pickle stream ended without STOP` |
| 未知 opcode | `unknown/unsupported opcode 0xfe` |
| 非白名单 GLOBAL | `unsupported GLOBAL: os.system` |
| 栈下溢 / 空栈 / MARK 缺失 | `stack underflow` / `stack is empty` / `MARK missing` |
| 容器目标类型不对 / 奇数项 | `SETITEM target is not dict` / `DICT odd item count` |
| memo 越界 | `memo index out of range: N` |
| `BUILD` 目标非 RawObject | `BUILD target is not RawObject: …` |
| 超长长度 / 非法 memo 下标 | `invalid length N` / `invalid memo index N` |

- 未知 opcode 的 offset 有单测断言（`GameParamsPickleReaderTest.rejectsUnknownGlobalUnknownOpcodeAndTruncated`：偏移 2、opcode `0xFE`）。
- 诊断从 `Decoded` 直接拿：协议、opcode 频次、memo 最大下标、GLOBAL 列表；调用方打日志即可，不需要额外开关或落盘。

### 6.2 不变量（调用方可以依赖）

1. 输入 `byte[]` 不被修改；`read` 每次新建 reader（静态方法、无共享状态）。
2. 读到 `STOP` 就停；`STOP` 之后的字节被忽略。
3. 容器保序：dict → 插入序 `LinkedHashMap`；list → 原序；tuple 与 list 区分（`Tuple`）。
4. 字符串解码无损：ASCII 快路径，非 ASCII 走严格 UTF-8，坏字节回退 latin1（不插 U+FFFD）。
5. `GLOBAL` 白名单 fail-closed；未知类/函数 → 异常，不加载类。
6. 失败即抛：任一损坏点都抛 `PickleException`，不存在「部分成功」或静默跳过。
7. 成功解码的顶层只有一个值；`Decoded.value` 可能是 null（顶层为 `None` 的 pickle）。

### 6.3 设计取舍

- **为什么不复用 core 的 `PickleReader`**：它只支持回放用到的子集，缺 `GLOBAL` / `OBJ` / `NEWOBJ` / `BUILD` / `NEWTRUE` / `NEWFALSE`，还与回放解析共享静态审计状态；新写专用 reader、不改回放链路（README §3.2 的决策）。
- **全量解码，不在解码期按类型过滤**：类型藏在 `typeinfo` 里，过滤要先读对象；整棵树先解出来，之后 `GameParamsIndex` 只留 `Param`，原始树可回收。若内存吃紧再考虑折叠非目标类型，P1 不做。
- **显式栈、不递归**：深嵌套不会 `StackOverflowError`，也便于按 opcode 统计与定位 offset。
- **白名单 + 抛错**：GameParams 是外部输入；不为「多兼容」放开任意 GLOBAL / opcode，宁可明确失败。
- **不追求协议 3 全支持**：15.10 是协议 2；4/5 常见 opcode 有实现 + 单测，样本以外未实测。
- **数值保真**：解码层保留原始 `Double` / `Long` / `BigInteger`，不做数值换算；数值计算在 ttx 层用 double（10 §2）。

---

## 7. 单测锚点

全库 **101 个单测 / 15 个测试类 / 8 船 golden** 全绿（2026-12-21 实跑 `mvn -o -pl wows-replay-wg-shipdata test`；**P5 收尾后：145 个单测 / 23 个测试类 / 全量 golden**）。解码层直接相关 20 个（P3 新增的 48 个测试见 08 §3.1 / 09 §8.3）；`FieldsAndIdsKeysTest` 3 个覆盖 `RawParamMapper` / `GameParamsIndex`（02 §9）。

| 测试类 | 数 | 锚点 |
|---|---:|---|
| `pickle/GameParamsPickleReaderTest` | 9 | ① 协议 2 dict + 标量（BININT1 / BINFLOAT / LONG1 / NONE；计数 PROTO=1 / SETITEM=4 / SHORT_BINSTRING=4）；② NEWOBJ + BUILD → `RawObject(GPData)`；③ tuple / mark / append；④ OBJ `TypeInfo` + REDUCE（`copy_reg._reconstructor` + `__builtin__.object`）；⑤ proto 4：FRAME + SHORT_BINUNICODE + STACK_GLOBAL + MEMOIZE；⑥ Py2 字节串 UTF-8 优先 / 0xE9 → latin1；⑦ LONG1 负数 −1；⑧ 未知 GLOBAL / 未知 opcode（offset=2）/ 截断 / 空流；⑨ `GPData({...})` 单 dict 构造参数 + BUILD `(dict, slotState)` 两元组 |
| `gameparams/GameParamsFileTest` | 3 | 真实样本：`fileBytes==17,424,739`、`inflatedBytes>90,000,000`、头 `80 02`；缺失 / 空 / 非 zlib 抛错；反转 + zlib 往返 |
| `gameparams/GameParamsRootTest` | 1 | `{"":{…}}` / 扁平 dict / list 首元素 / tuple 首元素 + 5 种非法形态 |
| `gameparams/GameParamsRealDataTest` | 7 | 协议 2、memo > 1,000,000、globals 恰为两个、24,496、类型分布、warnings 空；Tianjin Param 与噪声过滤；Tianjin 槽位与组件；Bogue 无主炮槽；Bogue 多档 hull 与 atba 跟随；Gearing 鱼雷链；1,246 艘 Ship 全部映射无异常（打印 `ship map warnings: 0`） |

- 真实数据测试的 `SAMPLE` 是相对模块目录的 `../temp/wows-data/data-15.10.0.0.13533378/live/GameParams.data`；不存在则整类 `assumeTrue` 跳过 —— 不能把 skip 当通过。
- 没有专门压测；性能数字来自全量实测（§1.2、10 §5）。
- **实现有、单测没有的**（可补）：`INST` / `LONG4` / `BINUNICODE8` / `BINBYTES*` / `EMPTY_SET` / `ADDITEMS` / `STRING` / `UNICODE` 的逐项手工用例；`GameParamsIndex` 的重复 id 行为。别把「已实现」当「已覆盖」。

---

## 8. 待办

- **P4 ✅**（已落地）：把解码层接进产物管线（emit / manifest / 库 API），让 `Decoded` 的审计字段与 warnings 有落点。
- **P3 ✅ / P5 ✅**：实体建模与扩展卡面（02 / 03）；解码层自身不需要大改。P3 的选项提取、P5 的扩展卡面均已完成。
- 可补：§7 列出的协议 0/1/4/5 分支单测；更多版本 GameParams 的回归样本（目前只锁 15.10 一个）。
- 若后续出现新协议文件：先看 `PROTO` 与 opcode 频次，再按「未知 opcode 立即报错」的策略补实现与单测。

---

## 附录 A：参考实现对照（非规范）

> `wows-toolkit`（Rust）是**参考实现**，不是规范；下面只说明我们参考了它的什么。上游路径 / 行号可能随版本漂移。

| 参考 | 位置（wows-toolkit） | 我们参考了什么 | Java 对应 |
|---|---|---|---|
| `game_params_to_pickle` | `crates/wowsunpack/src/game_params/convert/mod.rs:47` | 文件格式语义：整文件 reverse → zlib inflate → pickle；`decode_strings()` 的 UTF-8 → latin1 回退思路 | `GameParamsFile.read`、`GameParamsPickleReader.decodeBytes` |
| `base_params_dict` | 同文件 `:72` | 顶层四种形态：`{"":{…}}` / 扁平 / list 首元素 / tuple 首元素 | `GameParamsRoot.baseDict` |
| `pickled` 的 `DeOptions`（`replace_unresolved_globals` / `replace_recursive_structures` / `replace_reconstructor_objects_structures` / `decode_strings`） | `wowsunpack` 依赖 | 它确认 `copy_reg._reconstructor` 会出现在部分构建里、必须处理；我们改用**白名单 + 自己实现 `_reconstructor` 的 `REDUCE`**，不依赖第三方 pickle 库，也不做「未解析 GLOBAL → None」的静默降级 | `GameParamsPickleReader` 的 GLOBAL 白名单、`REDUCE`、`RawObject` |
| `params_from_data` / `Param` 等 | `crates/wowsunpack/src/game_params/provider.rs:2978`、`types.rs:650` | 值树 → 实体的字段名（`id` / `index` / `name` / `typeinfo`） | `RawParamMapper`、`GameParamsIndex`（02） |
| Python 解包脚本 | `Wows_Paragrams_Unpack/services/processor_service.py`、`services/GameParams.py` | 早期行为对照 | 仅作了解，未进代码路径 |

**与参考实现的实现差异（有意）**

- 不依赖 `pickled` crate / 任何第三方 pickle 库：协议 2 + 4/5 常见 opcode 自己实现，行为可测、失败可定位 offset；不引入「未解析 GLOBAL 静默变 None」的隐式容错。
- 不做类型化反序列化：先得到通用值树，再由 P1 的 `Param` / P2 的 `ComponentsFactory` 按需读取。类名、结构、API 都是我们自己的。
- `FRAME` 只跳长度、不校验帧边界；`EXT*`、`PERSID`、`FROZENSET` 等不支持（遇到即报错）——15.10 的 GameParams 不需要，也收窄了反序列化面。
- `RawObject` 只保留 `className` + `fields`（GameParams 只需要这两个），不建 Python 对象模型。
