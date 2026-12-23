# 小地图飞机类型（plane_types）前端对接文档

`MinimapOutput` 顶层的 `plane_types` 字段，是对局中出现过的所有飞机的 `params_id` 去重汇总，
供前端把小地图飞机条目（`frames[].planes[]`）映射成对应图标。

## 1. 输出结构

每个 `PlaneType` 条目：

```json
{
  "params_id": 3296362288,
  "type": "Skip",
  "ammoType": "HE",
  "nation": "Germany",
  "bombName": "PGPS952_M_IMMELMANN_STOCK",
  "weapon": "PS"
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `params_id` | long | 飞机 GameParams id，与 `frames[].planes[].params_id` 对应 |
| `type` | string/null | 飞机机型（见 §2） |
| `ammoType` | string/null | 弹种 AP/HE（鱼雷机/侦察机等为空或 null） |
| `nation` | string/null | 飞机所属国家（如 Germany/Japan/USA/Netherlands） |
| `bombName` | string/null | 挂载武器名（弹种/鱼雷/跳弹的 GameParams 内部名） |
| `weapon` | string/null | **武器代码**（2 位，从 bombName 提取，见 §3）—— 选图标主要看它 |

## 2. `type`（飞机机型，8 种）

| type | 含义 | 备注 |
|------|------|------|
| `Bomber` | 鱼雷轰炸机 | **不是丢炸弹**，挂的是鱼雷（weapon=PT） |
| `Dive` | 俯冲轰炸机 | 丢 AP/HE 炸弹（weapon=PB），个别是深弹（weapon=PD） |
| `Skip` | 跳弹轰炸机 | 打水漂 AP/HE（weapon=PS） |
| `Fighter` | 战斗机 | 机炮/火箭 AP/HE（weapon=PR） |
| `Scout` | 侦察机 | 无武器（bombName 为空，weapon=null） |
| `Smoke` | 烟雾机 | 无武器（weapon=null） |
| `Auxiliary` | 辅助机 | 空投（weapon 常为 PB 或 null） |
| `Airship` | 飞艇 | 特殊活动（无武器） |

> ⚠️ `type` 会骗人：`Bomber` 实际是鱼雷机。选图标请以 `weapon` 为准，`type` 只作兜底。

## 3. `weapon`（武器代码，选图标核心）

由 `bombName.substring(2, 4)` 得到（bombName 命名规律 = `P + 国家2位 + 武器2位 + 序号 + 变体`）。

| weapon | 含义 | bombName 示例 |
|--------|------|---------------|
| `PT` | 鱼雷 | `PAPT006_...` `PGPT950_...` `PJPT210_...` |
| `PB` | 炸弹 | `PJPB210_Hakuryu_top` `PHPB028_..._HE_...` |
| `PS` | 跳弹 | `PGPS952_M_IMMELMANN_STOCK` |
| `PR` | 火箭/机炮 | `PAPR104_Langley_stock` `PAPR009_KEARSARGE` |
| `PD` | 深弹 | `PIPD107_depth_T10` |
| `null` | 无武器 | Scout/Smoke（bombName 为空） |

## 4. 图标映射

解包出来的图标目录（`minimap-type/plane`）分三层：**部署方式 / 武器 / 阵营**。

```
plane/
├─ controllable/   CV 手动操控的主战中队
├─ consumables/    消耗品放出的飞机（自动巡逻/定点）
└─ airsupport/     空袭/空中支援（点地图指定区域轰炸）
```

### 4.1 weapon → 图标 base

| weapon | ammoType | 图标 base |
|--------|----------|-----------|
| `PT` | — | `torpedo_regular`（深水雷则 `torpedo_deepwater`） |
| `PB` | HE / 空 | `bomber_he` |
| `PB` | AP | `bomber_ap` |
| `PS` | HE | `skip_he` |
| `PS` | AP | `skip_ap` |
| `PR` | HE | `fighter_he` |
| `PR` | AP | `fighter_ap` |
| `PD` | — | `bomber_depth_charge` |
| `null` + type=Scout | — | `scout` |
| `null` + type=Smoke | — | `smoke` |

### 4.2 部署目录（controllable / consumables / airsupport）

- 主战中队（PT/PB/PS/PR 的 CV 飞机）→ **controllable/**
- 侦察机 `Scout`、烟雾机 `Smoke` → **consumables/**
- 深弹 `PD`、荷兰带 `AS` 的炸弹 → **airsupport/**
- 消耗品战斗机（bombName 带 `WARD` 后缀）→ **consumables/fighter**（而非 controllable）

### 4.3 阵营后缀

渲染时按每条 `PlaneEntry` 的 `team_id` + 与自己的关系动态拼接：

| 关系 | 后缀 |
|------|------|
| 自己 | `_own` |
| 友军 | `_ally` |
| 组队 | `_division` |
| 敌军 | `_enemy` |
| 误伤(紫名) | `_teamkiller` |

完整路径示例：

```
minimap-type/plane/controllable/skip_he_ally.png
minimap-type/plane/consumables/scout_enemy.png
minimap-type/plane/airsupport/bomber_depth_charge_own.png
```

## 5. 前端拼接（伪代码）

```js
function planeIcon(entry, planeTypes, relation) {
  const pt = planeTypes.find(p => p.params_id === entry.params_id);
  if (!pt) return null;
  const side = {own:'_own', ally:'_ally', enemy:'_enemy', division:'_division', teamkiller:'_teamkiller'}[relation];

  let dir = 'controllable', base = null;
  const w = pt.weapon;
  if (w === 'PT') base = 'torpedo_regular';              // 深水雷判断 bombName 含 deepwater
  else if (w === 'PB') { base = pt.ammoType === 'AP' ? 'bomber_ap' : 'bomber_he'; dir = isAirstrike(pt) ? 'airsupport' : 'controllable'; }
  else if (w === 'PS') base = pt.ammoType === 'AP' ? 'skip_ap' : 'skip_he';
  else if (w === 'PR') base = pt.ammoType === 'AP' ? 'fighter_ap' : 'fighter_he';
  else if (w === 'PD') { base = 'bomber_depth_charge'; dir = 'airsupport'; }
  else if (pt.type === 'Scout') { base = 'scout'; dir = 'consumables'; }
  else if (pt.type === 'Smoke') { base = 'smoke'; dir = 'consumables'; }
  else if (pt.type === 'Auxiliary') { base = 'auxiliary'; }
  if (!base) return null;

  return `minimap-type/plane/${dir}/${base}${side}.png`;
}
```

## 6. 注意（踩过的坑）

1. `type=Bomber` 是鱼雷机（weapon=PT），别落到 `bomber_*`。
2. `type=Dive` 里可能有深弹（`PIPD107_depth_T10`，weapon=PD），要落到 `airsupport/bomber_depth_charge`。
3. `ammoType` 对鱼雷机/深弹/侦察机是空或 null，只有 `weapon`（bombName）能稳定区分。
4. `nation` 是飞机的国家，`bombName` 前缀的国家可能不同（共享武器，如 `PAPR104_Langley_stock` 被德国战斗机复用）——选图标不要用 nation。
5. 相同 `weapon` 可能有多个 `params_id`（不同国家各自一份同款武器），图标相同。
