# 回放解码覆盖清单

本文梳理当前 replay 解码链路（`PacketDecoder` → `BattleWorld`）的覆盖情况：
哪些已解码、哪些已解码但未消费、哪些 EntityMethod 尚未解码。
供后续判断「要不要补解包 / 哪些可以清理」时参考。

## 1. 已解码但未消费（decoded but unused）

这些字段已经解码、甚至写进了状态，但当前输出链路没有读取。**都不是 bug，不用删**，标注为未来扩展点或渲染用途。

| 项 | 来源 | 现状 | 重要性 |
|----|------|------|--------|
| `OnGameRoomStateChangedPayload` | `onGameRoomStateChanged` | 解码但 `process` 不处理 | ❌ 冗余（玩家列表已由 `onArenaStateReceived` 摄入） |
| `EntityMethodPayload` | 未解码方法的兜底 | 解码成直通包，process 里丢弃 | ⚠️ 本身不重要，但它吞掉了 §2 的所有方法 |
| `ammoByWeapon` | `setAmmoForWeapon` | 写但**从没读** | 🟡 记录各武器类型（主炮/副炮/鱼雷）当前装弹（AP/HE id），未来判断弹种有用 |
| `turrets`（yaw/pitch） | `syncGun` | 写但**从没读** | ❌ 炮塔朝向，纯渲染用途 |
| `shotsFired` | `receiveArtilleryShots` | 自增但**从没读** | 🟡 开火数统计，次要 |
| `GunSyncPayload.weaponType` | `syncGun` | 解了但 `handleGunSync` 只用 yaw/pitch | 🟡 即主炮/副炮区分（0=ARTILLERY, 1=SECONDARIES），暂不输出 |

## 2. 未解码的 EntityMethod（落 default 丢弃）

以下方法未进入 `decodeEntityMethod` 的 case，全部落到 `default → EntityMethodPayload` 被丢弃。

### 2.1 有点价值（非必须）

- `receive_planeDeath`（`PLANE_ID, ARRAY<UINT8>, UINT8, INT64`）—— 中队内具体哪些飞机被击落。
  可补全精确的「飞机损失」事件流；但现有 `num_planes` + `receive_squadronPlanesHealth` 已覆盖结果，战报里也有服务器统计的击落数。
- `receive_squadronDamage`（`PLANE_ID, FLOAT, UINT8`）—— 中队单次受伤害。
  可算 AA 伤害事件；`receive_squadronHealth`（健康度）已覆盖结果。

### 2.2 次要（完整版中队生命周期，minimap 版已够）

- `receive_deactivateSquadron`（`PLANE_ID, UINT8`）/ `receive_removeSquadron`（`PLANE_ID`）—— 完整版停用/移除（minimap 的 `receive_removeMinimapSquadron` 已够）。
- `receive_changeState`（`PLANE_ID, UINT8, UINT8`）—— 中队状态切换（`current_state_id` 目前只从 `receive_addSquadron` 拿初值）。

### 2.3 不重要（机动/渲染细节，可永久忽略）

- `receive_updateSquadron` / `receive_resetWaypoints`（AERIAL_PATH 航线）
- `receive_startManeuvering` / `receive_stopManeuvering`
- `receive_changeThrottleMode` / `receive_changeTurnMode` / `receive_changeTurnDirection`
- `receive_squadronOutOfFuel` / `receive_squadronOutOfBounds` / `receive_squadronNotify`
- `receive_squadronVisibilityChanged` / `receive_refresh` / `receive_missileStateChanged`

### 2.4 packet 层（Ignored by design，代码注释已标注）

`Camera / Cruise / OwnShip / ServerTick / ServerTimestamp / GunMarker / PlayerNetStats /
InitFlag / InitMarker / SetWeaponLock / SubController / ShotTracking / Version`

## 3. 结论

- **已解码未消费的**：都无需处理，`ammoByWeapon` / `shotsFired` / `GunSyncPayload.weaponType` 留作未来扩展点（主炮/副炮区分、弹种判断、开火统计）。
- **未解码的**：**没有必须立刻解的重要数据**。将来若要做「精确的飞机损失 / AA 伤害事件流」，再补 `receive_planeDeath` + `receive_squadronDamage` 即可；
  现阶段 `receive_addSquadron`（完整血量/状态）+ `receive_squadronHealth` + `receive_squadronPlanesHealth` 已把中队血量/状态这条线覆盖完整。
