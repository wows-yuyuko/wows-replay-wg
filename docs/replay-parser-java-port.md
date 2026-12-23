# World of Warships Replay Parser — 完整技术参考文档

> **目标受众**: 需要从零实现 Java 版 replay 解析器的 AI/开发者。
> **覆盖范围**: WG (World of Warships) `.wowsreplay` 文件格式、加密解密、包帧解析、实体类型系统、语义解码、版本差异。
> **不包含**: Lesta (Mir Korabley) `.korablireplay` 格式。
> **基准实现**: Rust crate `wows-replays` + `wows-battle-world`。
> **本地参考仓库**: Rust 基准实现位于本地 `C:\Users\uuz\Documents\GitHub\wows-toolkit`（`crates/wows-replays`、`crates/wows-battle-world`、`crates/wows-toolkit`、`crates/wowsunpack`）。
> **兼容版本**: 仅需考虑15.x及后续版本 Java版本最低JDK25`。
---

## 目录

1. [架构总览](#1-架构总览)
2. [Replay 文件格式](#2-replay-文件格式)
3. [加密与解密](#3-加密与解密)
4. [包帧解析层 (Packet Framing)](#4-包帧解析层-packet-framing)
5. [实体类型系统 (Entity Specs)](#5-实体类型系统-entity-specs)
6. [类型系统 (ArgType & ArgValue)](#6-类型系统-argtype--argvalue)
7. [语义解码层 (PacketDecoder)](#7-语义解码层-packetdecoder)
8. [关键解码负载详解](#8-关键解码负载详解)
9. [ECS 摄入层 (Ingest)](#9-ecs-摄入层-ingest)
10. [版本差异处理](#10-版本差异处理)
11. [Java 实现建议](#11-java-实现建议)

---

## 1. 架构总览

整个 replay 解析管线分为 4 层：

```
┌──────────────────────────────────────────────────┐
│  Layer 0: ReplayFile                             │
│  文件读取 → 解密(Blowfish-CBC) → zlib解压 → 字节流  │
│  crates: wows-replays/src/wowsreplay.rs          │
├──────────────────────────────────────────────────┤
│  Layer 1: Parser (packet framing)               │
│  字节流 → 逐包切分 → Packet { type, clock, payload }│
│  crates: wows-replays/src/packet2.rs             │
├──────────────────────────────────────────────────┤
│  Layer 2: PacketDecoder (semantic decode)        │
│  Packet → 识别EntityMethod/Property → 结构化事件   │
│  crates: wows-replays/src/analyzer/decoder/      │
├──────────────────────────────────────────────────┤
│  Layer 3: Ingest (ECS population)                │
│  结构化事件 → ECS World (实体/组件/资源)            │
│  crates: wows-battle-world/src/ingest/           │
└──────────────────────────────────────────────────┘
```

**如果你只需要 JSON 输出**（如现有的 `replay_dump`），只需要实现 Layer 0-2，Layer 3 可以跳过。

---

## 2. Replay 文件格式

### 2.1 文件格式

文件后缀: `.wowsreplay`

```
┌─────────────────────────────────────┐
│  magic:          u32 (固定值 0x1234) │  ← little-endian
│  block_count:    u32                │
│  meta_len:       u32                │
│  meta_json:      [meta_len] bytes   │  ← UTF-8 JSON
├─────────────────────────────────────┤
│  extra_blocks:   (block_count - 1)个│
│    每个block:                        │
│      block_size: u32                │
│      block_data: [block_size] bytes │
├─────────────────────────────────────┤
│  decompressed_size: u32             │
│  compressed_size:   u32             │
├─────────────────────────────────────┤
│  encrypted_zlib_data: [剩余所有字节]  │
│   → Blowfish-CBC解密                │
│   → zlib解压                        │
│   → packet_data (Vec<u8>)           │
└─────────────────────────────────────┘
```

### 2.2 ReplayMeta 结构 (JSON)

关键字段:

| 字段 | 类型 | 说明 |
|---|---|---|
| `playerName` | String | 录制者名称 |
| `playerID` | i64 | 录制者 AccountId |
| `playerVehicle` | String | 录制者船名 |
| `mapName` / `mapDisplayName` | String | 地图名称 |
| `mapId` | u32 | 地图ID |
| `gameMode` | u32 | 游戏模式 |
| `gameType` | String? | 游戏类型 (RandomBattle等) |
| `clientVersionFromExe` | String | 版本号，逗号分隔: "12,6,0,1234" |
| `clientVersionFromXml` | String | XML版本号 |
| `dateTime` | String | 时间戳 |
| `duration` | u32 | 游戏时长(秒) |
| `scenario` | String | 场景配置名 |
| `playersPerTeam` | u32 | 每队人数 |
| `teamsCount` | u32 | 队伍数(通常为2) |
| `vehicles` | Array | 所有玩家战舰信息 |
| `battleDuration` | u32? | 实际战斗时长 |

每个 `VehicleInfoMeta`:
```json
{
  "shipId": 123456789,    // GameParamId (u64)
  "relation": 0,           // 0=自己, 1=同队, 2=敌方
  "id": 500123456,         // MetaId —— 战斗内 meta id（= 竞技场玩家状态 `id` 字段 / meta_ship_id），
                           // 不是账号 ID；真正的账号 ID 是 accountDBID 与 ReplayMeta.playerID
  "name": "PlayerName"     // 玩家名
}
```

---

## 3. 加密与解密

**算法**: Blowfish-CBC

```java
// 密钥 (固定, 硬编码)
byte[] key = {
    0x29, 0xB7, 0xC9, 0x09, 0x38, 0x3F, 0x84, 0x88,
    0xFA, 0x98, 0xEC, 0x4E, 0x13, 0x19, 0x79, 0xFB
};

// CBC 模式，IV = 全零 (8字节)
byte[] iv = new byte[8]; // 全0

// 每个8字节块:
//   1. Blowfish ECB 解密该块
//   2. 与前一块"解密后的明文" XOR（注意：不是标准 CBC 的密文块）
//   3. 用当前明文块作为下一个块的链值

// 解密后 → zlib deflate 解压 → 得到 packet_data
```

伪代码（WG 实测为明文块链式，区别于标准 CBC）:
```
block_size = 8  // Blowfish块大小
previous_plaintext = [0; 8]  // IV

for chunk_idx in 0..(encrypted.len() / 8):
    block = encrypted[chunk_idx*8 .. (chunk_idx+1)*8]
    decrypted_block = blowfish_ecb_decrypt(key, block)
    plaintext[chunk_idx*8 .. ] = decrypted_block XOR previous_plaintext
    previous_plaintext = plaintext[chunk_idx*8 ..]  // ★ 链值取明文块，不是密文块
```

> **注意**: WG 回放实际使用"明文反馈"变体（`P[i] = D(C[i]) XOR P[i-1]`），
> 与标准 CBC（`P[i] = D(C[i]) XOR C[i-1]`）不同。已用 15.6.0 真实回放验证：
> 明文链式可正确解出全部包（zlib 校验通过），密文链式则解压失败。

---
## 4. 包帧解析层 (Packet Framing)

### 4.1 包结构

解压后的 `packet_data` 是一个连续的包序列，每个包的格式：

```
┌────────────────────────────────────┐
│  packet_size:   u32               │  ← 载荷字节数
│  packet_type:   u32               │  ← 包类型ID
│  clock:         f32               │  ← 游戏时钟(秒)
│  payload:       [packet_size] bytes│  ← 可变长度载荷
└────────────────────────────────────┘
```

解析器逐包迭代，每解析一个包就从字节流中消费相应字节。

### 4.2 包类型 ID 映射

包类型ID 是一个 u32，映射关系因版本而异：

```
PacketTypeId 枚举 — WG 实际线格式（以 15.6.0 回放验证）：

0x00  基础玩家创建 (BasePlayerCreate) ★
0x01  坐标单元格玩家创建 (CellPlayerCreate)
0x02  实体控制 (EntityControl)
0x03  实体进入 (EntityEnter)
0x04  实体离开 (EntityLeave)
0x05  实体创建 (EntityCreate)
0x07  实体属性更新 (EntityProperty) ★
0x08  实体方法调用 (EntityMethod) ★ ← 包含90%的游戏事件
0x0A  位置包 (Position) ★ ← 最重要的包之一
0x0E  服务器tick (ServerTick) - 固定值 1/7
0x0F  服务器时间戳 (ServerTimestamp)
0x10  初始化标志 (InitFlag) - 总是0
0x13  初始化标记 (InitMarker) - 空包
0x16  版本包 (Version)
0x18  枪标状态 (GunMarker)
0x1D  玩家网络统计 (PlayerNetStats)
0x20  己方船只 (OwnShip)
0x22  BattleResults (战报 JSON) / 旧版为 NestedPropertyUpdate
0x23  NestedPropertyUpdate (嵌套属性更新)
0x25  相机 (Camera)
0x26  基础玩家创建桩 (BasePlayerCreateStub)
0x27  相机模式 (CameraMode)
0x28  地图数据 (Map) ★
0x2A  不可变位置 (NonVolatilePosition)
0x2C  玩家朝向 (PlayerOrientation)
0x2E  未知包 (WG 15.0+ 新增，8字节: [entity_id u32][value u32])
0x2F  相机自由视角 (CameraFreeLook)
0x30  设置武器锁定 (SetWeaponLock)
0x31  潜水艇控制器 (SubController)
0x32  巡航状态 (CruiseState)
0x33  弹道追踪 (ShotTracking)
```

**版本分界: 12.6.0**

从 12.6.0 开始，`BattleResults` 插入到 0x22，0x22 之后的所有包类型 ID +1：

| Raw ID | < 12.6.0 (Legacy) | >= 12.6.0 (Modern) |
|---|---|---|
| 0x22 | NestedPropertyUpdate | **BattleResults** |
| 0x23 | — | NestedPropertyUpdate |
| 0x24 | Camera | — |
| 0x25 | — | Camera (旧0x24) |
| 0x29 | NonVolatilePosition | — |
| 0x2A | — | NonVolatilePosition (旧0x29) |
| 0x2B | PlayerOrientation | — |
| 0x2C | — | PlayerOrientation (旧0x2B) |
| 0x2E | CameraFreeLook | (见下方注) |
| 0x2F | SetWeaponLock | CameraFreeLook |
| 0x30 | SubController | SetWeaponLock |
| 0x31 | CruiseState | SubController |
| 0x32 | ShotTracking | CruiseState |
| 0x33 | — | ShotTracking |

**0x00–0x21 在两个布局中完全相同，不受影响。** 0x26/0x27 仅存在于新版布局。

### 4.3 包载荷解析 (按类型)

每种包类型有固定的二进制布局：

#### Position (0x0A) — 共45字节（实测 15.6.0）

```
offset  size  field
0       4     entity_id (u32)
4       4     space_id (u32) — 通常为0
8       4     position.x (f32)
12      4     position.y (f32)
16      4     position.z (f32)
20      4     direction.x (f32) — 用于dead-reckoning插值
24      4     direction.y (f32)
28      4     direction.z (f32)
32      4     yaw (f32)         ← 线序为 (yaw, pitch, roll)
36      4     pitch (f32)
40      4     roll (f32)
44      1     is_on_ground (u8 → bool)
```

> 已用 15.6.0 回放验证：Position 载荷固定 45 字节（非 53 字节），`is_on_ground` 为 1 字节；
> 旋转分量线序为 (yaw, pitch, roll)（对 24 艘船的航向/横摇分析确认）。

#### EntityMethod (0x08) — 核心事件包

```
offset  size  field
0       4     entity_id (u32)
4       4     method_id (u32) — 在entity type的client_methods数组中的索引
8       4     payload_length (u32)
12      N     方法参数 (需根据entity spec解析)
```

#### EntityProperty (0x07) — 属性变更

```
offset  size  field
0       4     entity_id (u32)
4       4     property_id (u32) — 在entity type的properties数组中的索引
8       4     payload_length (u32)
12      N     属性值 (需根据property type解析)
```

#### BasePlayerCreate (0x00) — 玩家实体初始化

```
offset  size  field
0       4     entity_id (u32)
4       2     entity_type (u16)
6       N     基础属性值序列
```

#### Map (0x28) — 地图数据

```
offset  size  field
0       4     space_id (u32)
4       8     arena_id (i64)
12      4     unknown1 (u32)
16      4     unknown2 (u32)
20      128   固定 128 字节 blob
148     4     map_name 长度 (u32)
...     N     map_name (UTF-8 字节)
...     64    matrix (4×4 f32, 单位矩阵)
...     1     unknown (u8)
```

> 已用 15.6.0 回放验证：Map 载荷 237 字节，blob 固定 128 字节（与 Rust `take(128)` 一致）。

---

## 5. 实体类型系统 (Entity Specs)

### 5.1 概念

BigWorld 引擎使用 **schema-driven** 协议。每个实体有预定义的类型，类型定义了：
- **属性 (Properties)**: 客户端可见的状态字段
- **方法 (Client Methods)**: 服务器→客户端的 RPC 调用

Entity Specs 从游戏脚本目录加载：
```
scripts/
  entities.xml          — 实体类型列表
  entity_defs/
    alias.xml           — 类型别名
    Avatar.def          — 玩家Avatar定义
    Vehicle.def         — 船只定义
    BattleManager.def   — 战斗管理器定义
    interfaces/         — 接口继承
```

### 5.2 EntitySpec 结构

```java
class EntitySpec {
    String name;                          // 类型名, e.g. "Avatar"
    List<Method> baseMethods;             // Base方法
    List<Method> cellMethods;             // Cell方法
    List<Method> clientMethods;           // ★ Client方法 (按 sort_size 排序)
    List<Property> properties;            // ★ 属性列表 (按 sort_size 排序)
    List<Property> baseProperties;        // BasePlayerCreate 使用的属性
    List<Property> internalProperties;    // CellPlayerCreate 使用的内部属性
}

class Property {
    String name;           // 属性名
    ArgType propType;      // 属性类型
    PropertyFlags flags;   // BASE / INTERNAL / ALL_CLIENTS / etc.
}

class Method {
    String name;           // 方法名
    List<ArgType> args;    // 参数类型列表
}
```

### 5.3 实体类型索引

实体类型用 u16 标识，**1-based**（从1开始）。

在解析包时：
```
entity_type = 1 → specs[0] (第一个实体类型)
entity_type = 2 → specs[1]
...
```

关键实体类型 (名称可能因版本而异):
- **Avatar** (≈ type 1): 玩家化身，发送 onArenaStateReceived, onRibbon, receiveDamageStat 等
- **Vehicle** / **Ship**: 船只实体，有位置、血量、朝向等属性
- **BattleManager** / **Arena**: 战斗管理器，有控制点、天气等属性
- **Plane**: 飞机/中队
- **Projectile**: 炮弹
- **Smoke**: 烟幕

### 5.4 Client Methods (重要方法列表)

Avatar 实体的关键方法:

| 方法名 | 参数 | 说明 |
|---|---|---|
| `onArenaStateReceived` | i64, i8, Blob, Blob, Blob? | 竞技场状态初始化 |
| `onRibbon` | i8 | 获得勋带 |
| `receiveDamageStat` | Blob | 累积伤害统计 |
| `receiveVehicleDeath` | i32, i32, u32 | 击杀通知 |
| `receiveDamagesOnShip` | Array<FixedDict> | 船只受伤详情 |
| `onChatMessage` | i32, String, String, Blob? | 聊天消息 |
| `receive_CommonCMD` | i32, Blob | 语音指令 |
| `updateMinimapVisionInfo` | Array<FixedDict> | 小地图视野更新 |
| `setConsumable` | i32, u8, f32, ... | 消耗品使用 |
| `receive_artilleryShots` | Blob | 炮弹发射 |
| `receive_torpedoesReceived` | Blob | 鱼雷发射 |
| `receive_shotKills` | Blob | 炮弹命中 |
| `receive_torpedoDirection` | ... | 制导鱼雷更新 |
| `receive_planeAdded` | ... | 飞机出现 |
| `receive_planePosition` | ... | 飞机位置更新 |
| `receive_planeRemoved` | ... | 飞机消失 |
| `receive_wardAdded` | ... | 巡逻战斗机放置 |
| `receive_wardRemoved` | ... | 巡逻战斗机移除 |
| `onGameRoomStateChanged` | Blob | 房间状态变更 |
| `onNewPlayerSpawnedInBattle` | Blob, Blob, Blob | 中途加入玩家 |
| `receive_battleEnd` | ... | 战斗结束 |
| `onSetWeaponLock` | ... | 武器锁定 |
| `receive_CommonCMD_15_4` | ... | 15.4+版本的语音指令 |
| `receive_syncShipCracks` | ... | 沉船裂缝动画 |
| `onCheckGamePing` | u64 | 延迟检测 |

---

## 6. 类型系统 (ArgType & ArgValue)

### 6.1 PrimitiveType（基本类型）

```java
enum PrimitiveType {
    UINT8, UINT16, UINT32, UINT64,
    INT8, INT16, INT32, INT64,
    FLOAT32, FLOAT64,
    VECTOR2,    // 2×f32
    VECTOR3,    // 3×f32
    STRING,     // 长度前缀 (u8 → bytes)
    UNICODE_STRING,
    BLOB,       // 长度前缀字节数组
}
```

### 6.2 ArgType（复合类型）

```java
sealed interface ArgType {
    record Primitive(PrimitiveType type) {}
    record Array(OptionalInt fixedSize, ArgType elementType) {}
    record FixedDict(boolean allowNone, List<FixedDictProperty> properties) {}
    record Tuple(ArgType elementType, int count) {}
    record Named(String name, ArgType inner) {}  // 透明包装
}
```

### 6.3 ArgValue（解析后的值）

```java
sealed interface ArgValue {
    record Uint8Val(int v) {}
    record Uint16Val(int v) {}
    record Uint32Val(long v) {}
    record Uint64Val(long v) {}
    record Int8Val(byte v) {}
    record Int16Val(short v) {}
    record Int32Val(int v) {}
    record Int64Val(long v) {}
    record Float32Val(float v) {}
    record Float64Val(double v) {}
    record Vector2Val(float x, float y) {}
    record Vector3Val(float x, float y, float z) {}
    record StringVal(byte[] bytes) {}     // Latin-1 编码
    record UnicodeStringVal(byte[] bytes) {}
    record BlobVal(byte[] bytes) {}
    record ArrayVal(List<ArgValue> elements) {}
    record FixedDictVal(Map<String, ArgValue> props) {}
    record NullableFixedDictVal(Optional<Map<String, ArgValue>> props) {}
    record TupleVal(List<ArgValue> elements) {}
}
```

### 6.4 字符串/Blob 长度编码

```
读取 u8 size:
  if size < 0xFF: 数据 = 接下来 size 字节
  if size == 0xFF:
    读取 u16 actual_size
    读取 u8 unknown (通常为0)
    数据 = 接下来 actual_size 字节
```

### 6.5 解析流程

```
Given: ArgType + byte[]
  1. match ArgType:
     Primitive(t) → 读对应字节数, 构造 ArgValue
     Array(size, elemType) → 
       if size.isPresent(): 读固定size个elemType
       else: 先读u8获取count, 再读count个elemType
     FixedDict(allowNone, props) →
       先读u8: 0=null(仅allowNone=true), 否则是count
       逐个读props[i].type
     Tuple(elemType, count) → 读count个elemType
     Named(name, inner) → 按inner解析 (透明)
```

---

## 7. 语义解码层 (PacketDecoder)

### 7.1 入口

```java
class PacketDecoder {
    Version version;
    BattleConstants battleConstants;
    CommonConstants commonConstants;
    ShipsConstants shipsConstants;

    DecodedPacketPayload decode(Packet packet) {
        return switch (packet.type()) {
            case POSITION ->
                new PositionPayload(packet.parsePosition());
            case ENTITY_METHOD ->
                decodeEntityMethod(packet);
            case ENTITY_PROPERTY ->
                decodeEntityProperty(packet);
            case MAP ->
                new MapPayload(packet.parseMap());
            case PLAYER_ORIENTATION ->
                new PlayerOrientationPayload(packet.parsePlayerOrientation());
            case BASE_PLAYER_CREATE ->
                new BasePlayerCreatePayload(packet.parseBasePlayerCreate());
            case ENTITY_CREATE ->
                new EntityCreatePayload(packet.parseEntityCreate());
            case ENTITY_LEAVE ->
                new EntityLeavePayload(packet.parseEntityLeave());
            // ... 其他类型
        };
    }
}
```

### 7.2 DecodedPacketPayload 类型 (全部变体)

```java
sealed interface DecodedPacketPayload {
    // ── 聊天/通信 ──
    record Chat(EntityId entityId, AccountId senderId, String audience,
                String message, ChatMessageExtra extra) {}
    record VoiceLine(AccountId senderId, boolean isGlobal, VoiceLine message) {}

    // ── 位置/朝向 ──
    record Position(PositionPacket packet) {}
    record PlayerOrientation(PlayerOrientationPacket packet) {}
    record NonVolatilePosition(NonVolatilePositionPacket packet) {}

    // ── 战斗事件 ──
    record Ribbon(Ribbon ribbon) {}
    record DamageStat(List<DamageStatEntry> entries) {}
    record ShipDestroyed(EntityId killer, EntityId victim, DeathCause cause) {}
    record DamageReceived(EntityId victim, List<DamageReceived> aggressors) {}
    record BattleEnd(OptionalInt winningTeam, FinishType finishType) {}

    // ── 实体管理 ──
    record EntityCreate(EntityCreatePacket packet) {}
    record EntityLeave(EntityLeavePacket packet) {}
    record EntityEnter(EntityEnterPacket packet) {}
    record BasePlayerCreate(BasePlayerCreatePacket packet) {}
    record CellPlayerCreate(CellPlayerCreatePacket packet) {}

    // ── 实体事件 ──
    record EntityProperty(EntityPropertyPacket packet) {}
    record EntityMethod(EntityMethodPacket packet) {}

    // ── 竞技场/匹配状态 ──
    record OnArenaStateReceived(
        long arenaId, byte teamBuildTypeId,
        Map<Long, List<Map<String,String>>> preBattlesInfo,
        List<PlayerStateData> players,
        List<PlayerStateData> bots) {}
    record OnGameRoomStateChanged(List<Map<String, Object>> playerStates) {}
    record NewPlayerSpawnedInBattle(
        List<PlayerStateData> players, List<PlayerStateData> bots) {}

    // ── 武器/弹药/弹道 ──
    record ArtilleryShots(AvatarId avatarId, List<ArtillerySalvo> salvos) {}
    record TorpedoesReceived(AvatarId avatar, List<TorpedoData> torpedoes) {}
    record TorpedoDirection(EntityId ownerId, long shotId, 
                             WorldPos pos, float targetYaw, float speedCoef) {}
    record ShotKills(AvatarId avatar, List<ShotHit> hits) {}
    record GunSync(EntityId entityId, int weaponType, int gunId,
                   float yaw, float pitch) {}
    record SetAmmoForWeapon(EntityId entityId, int weaponType,
                            GameParamId ammoParamId, boolean isReload) {}

    // ── 消耗品 ──
    record Consumable(EntityId entity, Consumable consumable,
                      float duration, ConsumableUsageParams usageParams) {}

    // ── 航空 ──
    record PlaneAdded(EntityId entityId, PlaneId planeId, int teamId,
                      GameParamId paramsId, WorldPos2D position) {}
    record PlanePosition(EntityId entityId, PlaneId planeId, WorldPos2D pos) {}
    record PlaneRemoved(EntityId entityId, PlaneId planeId) {}
    record WardAdded(EntityId entityId, PlaneId wardId, WorldPos pos,
                     float radius, EntityId ownerId) {}
    record WardRemoved(EntityId entityId, PlaneId wardId) {}

    // ── 地图/环境 ──
    record Map(MapPacket packet) {}
    record PropertyUpdate(PropertyUpdatePacket packet) {}
    record MinimapUpdate(List<MinimapUpdate> updates, Object arg1) {}

    // ── 相机/UI ──
    record Version(String version) {}
    record Camera(CameraPacket packet) {}
    record CameraMode(CameraMode mode) {}
    record CameraFreeLook(boolean enabled) {}

    // ── 其他 ──
    record CheckPing(long ping) {}
    record CruiseState(CruiseState state, int value) {}
    record PlayerNetStats(PlayerNetStatsPacket packet) {}
    record ServerTimestamp(double ts) {}
    record OwnShip(OwnShipPacket packet) {}
    record SetWeaponLock(SetWeaponLockPacket packet) {}
    record ServerTick(double tick) {}         // 通常 1/7
    record SubController(SubControllerPacket packet) {}
    record ShotTracking(ShotTrackingPacket packet) {}
    record GunMarker(GunMarkerPacket packet) {}
    record SyncShipCracks(EntityId entityId, PhysicsBodyState state1, PhysicsBodyState state2) {}
    record InitFlag(byte v) {}
    record InitMarker() {}
    record BattleResults(String json) {}       // 战报JSON

    // ── 错误处理 ──
    record Unknown(byte[] raw) {}
    record Invalid(byte[] raw, String error) {}
    record Audit(String message) {}
}
```

### 7.3 EntityMethod 解码流程

最重要的解码分支。收到 `EntityMethod` 包后：

```
1. 从 parser.entities 查找 entity_id → 获得 entity_type (u16)
2. 从 specs[entity_type - 1].client_methods[method_id] 获取方法定义
3. 得到方法名 (String) 和参数类型列表 (List<ArgType>)
4. 对每个参数，按 ArgType 解析字节流 → ArgValue
5. 根据 method_name 做语义识别:
   "onArenaStateReceived" → 解析pickle格式的玩家/机器人数据
   "onRibbon"            → 勋带类型映射
   "receiveVehicleDeath" → 死亡原因映射
   "onChatMessage"       → 聊天消息字段
   "receiveDamageStat"   → 伤害统计
   ... (约30+个已知方法)
   其他                  → 保留为通用 EntityMethod
```

### 7.4 EntityProperty 解码流程

```
1. 从 parser.entities 查找 entity_id → 获得 entity_type
2. 从 specs[entity_type - 1].properties[prop_id] 获取属性定义
3. 得到属性名和类型
4. 按类型解析值 → ArgValue
5. 如果属性值是简单类型 → 解码为具体类型 (血量/速度/位置...)
   如果是复杂类型 → 保留为通用 EntityProperty
```

---

## 8. 关键解码负载详解

### 8.1 onArenaStateReceived (最重要的初始化包)

这是战斗开始时发送的包，包含所有玩家和机器人的初始状态、竞技场配置。

**二进制参数 (4或5个, 取决于版本)**:

```
arg0: i64  arena_id      — 竞技场ID
arg1: i8   team_build_type_id — 队伍构建类型
arg2: Blob pre_battles_info   — Pickle格式的预战斗信息
arg3: Blob player_states      — Pickle格式的玩家列表
arg4: Blob bot_states (可选)   — Pickle格式的机器人列表
```

**Pickle 格式解析**:
- `player_states` Blob 用 pickle 反序列化 (Python pickle protocol)
- 结果为 `Dict<accountId, List<Dict>>` 结构
- 每个玩家的 Dict 包含: name, teamId, shipParamsId, avatarId 等

**关键字段映射** (PlayerStateData):
```
name                 → 玩家名
teamId               → 队伍ID (1或2)
avatarId             → 玩家Avatar的 EntityId
shipParamsId         → 船只的 GameParamId
preBattleSign        → 预战斗标记
clanTag              → 公会标签
shipConfigDolphinId  → 船只配置ID
```

### 8.2 伤害系统

#### receiveDamageStat
```
arg0: Blob → Pickle: Dict<(weaponId, categoryId), (count, totalDamage)>
解码为: List<DamageStatEntry { weapon, category, count, total }>
```

#### receiveVehicleDeath
```
arg0: i32  victimId   — 被击杀者 shipId
arg1: i32  killerId   — 击杀者 shipId
arg2: u32  causeRaw   — 死亡原因ID
cause: 查 BattleConstants.death_reason → "ramming"/"artillery"/"flooding"...
```

#### receiveDamagesOnShip
```
arg0: Array<{vehicleID: i32, damage: f32}>
```

### 8.3 消耗品 (setConsumable)

```
agentId:   从 args[0] 获取 (i32)   — 使用者 entityId
consumable: 从 args[1] 获取 (u8)   — 消耗品槽位号或类型
duration:  从 args[2] 获取 (f32?)  — 持续时间
```

消耗品类型通过 `CommonConstants.consumable_type(id)` 解析为:
```
airCarrierRecon, rls, fighter, smoke, engine_boost, 
heal, defensiveAA, hydrophone, radar, speedBoost, 
submarineLocator, airstrike, ...
```

### 8.4 弹道系统

#### receive_artilleryShots (炮弹发射)
```
Blob → pickle → List<ArtillerySalvo>
每个Salvo: shots: List<ShotData { shotId, position, direction }>
```

#### receive_shotKills (炮弹命中)
```
Blob → pickle → List<ShotHit>
每个Hit: victimId, shotId, hitType, damage, moduleDamaged, ...
```

#### receive_torpedoesReceived (鱼雷发射)
```
Blob → pickle → TorpedoData { shotId, position, direction, speed, ... }
```

### 8.5 小地图 (updateMinimapVisionInfo)

```
arg0: Array<FixedDict<{vehicleID: i32, packedData: u32}>>

packedData 是位打包结构:
  bits 0-10:   heading   (0-2047, 转换为角度: value/256 * 360 - 180)
  bits 11-22:  x坐标      (归一化, 0-4095)
  bits 23-34:  y坐标      (归一化, 0-4095)
  bit 35:      isVisible  (0/1)
  其余:       未知
```

### 8.6 PropertyUpdate (嵌套属性更新)

用于更新复杂状态的特定子字段，例如:
```
state["controlPoints"][0]["progress"] = (0.5, 120.0)
state["missions"]["teamsScore"][1]["score"] = 500
```

编码使用 **位读取器 (BitReader)**: u8 大小的顺序位流，不使用字节对齐（路径部分）。

> 语义已对照本地 Rust 参考 `wows-toolkit/crates/wows-replays/src/nested_property_path.rs`
> 与 `packet2.rs parse_nested_property_update` 核实，并由真实回放验证（见 `docs/capture-point-audit.md` §3.3）。

> **Java 落地（2026-08）**：`core/.../packet/Parser.java` 的 `parseNestedPropertyUpdate`(:499) 已实现
> 位流路径走查（`walkNested`:572 / `terminalCommand`:617）+ 字节对齐叶子解码（`parseAlignedScalar`:674），
> 产出 `packet/NestedUpdate.java`（SetKey/SetElement/SetRange/RemoveRange）随 `PropertyUpdatePacket` 传递；
> 摄入层按 path 直接应用（capture-point-audit.md §3.5）。

遍历路径:
1. 读 1 bit: 0=终点到达（进入更新命令），1=继续深入
2. 如果是 FixedDict → 读 `ceil(log2(属性数))` bit 获取属性索引（属性数来自 def schema）
3. 如果是 Array → 读 `ceil(log2(当前数组长度))` bit 获取数组索引（**当前长度**，需维护属性值树）
4. 标量叶子（primitive 子属性/元素）**没有**额外的 cont 位：容器层读完索引后，补位到字节边界，剩余字节即该叶子的值（BigWorld RPC 编码，little-endian）

顶层载荷头（包体第一字节起）：`cont(1 bit，恒 1)` + `propIdx(ceil(log2(客户端属性数)) bit)`。

终端更新命令（cont==0 到达更新层）：
- FixedDict → 读字段索引 + 补位 + 整个剩余为值（`SetKey`);
- Array → 读索引（slice 用 len+1 位宽，读两个索引） + 补位 + 剩余为元素序列（`SetElement` / `SetRange` / `RemoveRange`）。

### 8.7 BattleResults (战报)

包类型ID 0x22 (>=12.6.0)，载荷是完整的 UTF-8 JSON 字符串。

---

## 9. ECS 摄入层 (Ingest)

当你解码完包后，可以选择将数据组织成更高级别的结构。Rust 实现使用 ECS (Entity-Component-System)：

```
dispatch(DecodedPacketPayload) 分发到:
  ├── entities.rs      → EntityCreate/Leave/Spawn
  ├── vehicles.rs      → 船只属性 (血量、隐蔽等)
  ├── positions.rs     → 位置/朝向/小地图
  ├── combat.rs        → 勋带/伤害/击杀
  ├── projectiles.rs   → 炮弹/鱼雷
  ├── aviation.rs      → 飞机/中队/巡逻
  ├── consumables.rs   → 消耗品
  ├── chat.rs          → 聊天消息
  ├── zones.rs         → 占领点/天气区域
  └── match_state.rs   → 竞技场状态/战斗结果
```

**Java 实现建议**: 如果只需要输出 JSON，跳过此层。如果需要更高级的查询能力（如按实体ID查询路线、战斗统计），可以实现一个简化的实体管理器：

```java
class EntityManager {
    Map<EntityId, EntityState> entities;  // 所有活跃实体

    void handlePosition(PositionPacket p) {
        entities.get(p.entityId).setPosition(p.x, p.y, p.z);
    }

    void handleEntityCreate(EntityCreatePacket p) {
        EntityState state = new EntityState(p.entityType, p.properties);
        entities.put(p.entityId, state);
    }

    void handleEntityLeave(EntityLeavePacket p) {
        entities.remove(p.entityId);  // 或标记为消失
    }
}
```

---

## 10. 版本差异处理

### 10.1 版本号解析

`clientVersionFromExe` 格式: `"12,6,0,8854215"` → `(major=12, minor=6, patch=0, build=8854215)`

### 10.2 已知版本断点

| 版本 | 变更 |
|---|---|
| < 12.6.0 | Legacy 包ID布局 (BattleResults不在0x22) |
| >= 12.6.0 | Modern 包ID布局 |
| ~0.12.8.0 | `receive_CommonCMD` 参数格式变化 (Uint32 代替 Int32) |
| >= 13.0? | `onChatMessage` 额外参数 `extraData` |
| >= 15.2 | `setConsumable` 增加 `usageParams` |
| >= 15.4 | `receive_CommonCMD_15_4` 新方法 |

### 10.3 兼容策略

1. **包ID映射**: `PacketTypeId.fromRawForVersion(raw, version)`
2. **方法参数**: 当方法参数不足时，使用可选参数避免崩溃
3. **未知包/方法**: 记录为 `Unknown` 或 `Audit` 而非崩溃
4. **GameConstants 回退**: 如果版本对应的常量不可用，使用 `DEFAULT_GAME_CONSTANTS`

---

## 11. Java 实现建议

### 11.1 模块划分

```
com.wows.replay/
  ├── ReplayFile.java          — 文件读取、解密、解压
  ├── ReplayMeta.java          — 元数据 POJO
  ├── packet/
  │   ├── Parser.java          — 包帧解析器
  │   ├── Packet.java          — 包结构
  │   ├── PacketTypeId.java    — 包类型枚举 + 版本映射
  │   └── RawPacket.java       — 原始包 (仅头)
  ├── spec/
  │   ├── EntitySpec.java      — 实体类型定义
  │   ├── Property.java        — 属性定义
  │   ├── Method.java          — 方法定义
  │   ├── SpecLoader.java      — 从.def文件加载
  │   └── EntityRegistry.java  — 类型索引
  ├── types/
  │   ├── PrimitiveType.java   — 基本类型枚举
  │   ├── ArgType.java         — 复合类型
  │   ├── ArgValue.java        — 解析后的值
  │   └── TypeParser.java      — 类型→字节解析器
  ├── decode/
  │   ├── PacketDecoder.java   — 包→语义负载
  │   ├── DecodedPayload.java  — 负载 sealed interface
  │   ├── MethodDecoder.java   — EntityMethod 解码
  │   └── PropertyDecoder.java — EntityProperty 解码
  ├── pickle/
  │   └── PickleReader.java    — Python pickle 解析器 ★
  └── model/
      ├── EntityId.java
      ├── GameClock.java
      ├── WorldPos.java
      ├── Ribbon.java
      ├── DeathCause.java
      └── ... (各种数据类)
```

### 11.2 关键依赖

| 功能 | Java 库建议 |
|---|---|
| Blowfish-CBC 解密 | BouncyCastle (`org.bouncycastle:bcprov-jdk18on`) |
| zlib 解压 | `java.util.zip.Inflater` (JDK内置) |
| Pickle 反序列化 | 需自己实现或找第三方库 |
| 二进制解析 | `java.nio.ByteBuffer` + `java.io.DataInputStream` |
| JSON 解析 | Jackson 或 Gson |
| XML 解析 (.def文件) | `javax.xml.parsers` (JDK内置) |

### 11.3 实现顺序建议

1. **Phase 1 — 读取文件**
   - `ReplayFile.open()`: 解析头 + Blowfish解密 + zlib解压
   - 验证: 能正确读取 meta JSON

2. **Phase 2 — 包帧解析**
   - `Parser.parsePacket()`: 逐包切分，识别包类型
   - 需要: EntitySpecs (从.def文件加载)
   - 验证: 能遍历所有包，输出类型统计

3. **Phase 3 — 简单包解码**
   - Position、Map、Version 等固定格式的包
   - 验证: 能输出所有位置轨迹

4. **Phase 4 — EntityProperty 解码**
   - 需要完整的 ArgType 解析系统
   - 验证: 能解码船只属性变更

5. **Phase 5 — EntityMethod 解码**
   - **实现 Pickle 解析器** (这是最复杂的部分)
   - 逐个实现已知方法: onArenaStateReceived, onRibbon, receiveDamageStat...
   - 验证: 能输出完整的战斗事件流

6. **Phase 6 — JSON 输出**
   - 将所有解码结果序列化为 JSON
   - 可选: 实现简化的实体状态管理

### 11.4 Pickle 解析器要点

Python Pickle 是战斗初始化数据 (`onArenaStateReceived`) 和许多事件负载的序列化格式。需要在 Java 中实现一个受限的 pickle 反序列化器：

- 支持的基本操作码: `INT`, `NONE`, `STRING`, `UNICODE`, `FLOAT`, `TUPLE`, `LIST`, `DICT`, `SETITEMS`, `MARK`, `STOP` 等
- **不需要**支持: 任意对象反序列化、reduce、global 等
- 可能需要处理 Protocol 2 的二进制格式

### 11.5 注意事项

1. **所有多字节整数都是 little-endian** (x86 架构)
2. **浮点数**: IEEE 754 32-bit/64-bit, little-endian
3. **EntityType 是 1-based**, 访问 specs 数组时需要 `specs[type - 1]`
4. **方法/属性索引从 0 开始**，按 sort_size 排序后进行
5. **包解析不能崩溃**: 未知的包类型/方法/属性应该记录警告并跳过，不要中断整个 replay 解析
6. **Blowfish 块大小是 8 字节**: CBC 模式和一般 AES-128 的 16 字节不同
7. **字符串编码**: ArgValue::String 是 Latin-1 (ISO 8859-1), ArgValue::UnicodeString 是 UTF-16
8. **Pickle 中的字符串**: 可能被编码为 bytes 而非 str，需要尝试 UTF-8 解码，失败则保留原始 bytes

---

## 附录 A: 源码文件索引

| 功能 | 源文件 |
|---|---|
| Replay文件读取 | `crates/wows-replays/src/wowsreplay.rs` |
| 包帧解析 | `crates/wows-replays/src/packet2.rs` |
| 语义解码 | `crates/wows-replays/src/analyzer/decoder/decode.rs` |
| EntitySpec定义 | `crates/wowsunpack/src/rpc/entitydefs.rs` |
| 类型系统 | `crates/wowsunpack/src/rpc/typedefs.rs` |
| 嵌套属性路径 | `crates/wows-replays/src/nested_property_path.rs` |
| ECS摄入调度 | `crates/wows-battle-world/src/ingest/mod.rs` |
| BattleWorld | `crates/wows-battle-world/src/world.rs` |
| 游戏常量 | `crates/wows-core/src/game_constants.rs` |
| 游戏类型 | `crates/wows-core/src/game_types.rs` |

## 附录 B: 加密密钥

```
WG 固定密钥 (16字节, hex):
29 B7 C9 09 38 3F 84 88 FA 98 EC 4E 13 19 79 FB
```
