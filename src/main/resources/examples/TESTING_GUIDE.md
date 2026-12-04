# Adaptive Nemesis 1.21.1 DataPack + KubeJS 联动测试指南

适用版本：NeoForge 21.1.x / Minecraft 1.21.1 / KubeJS 2101.x
本目录包含两套测试资源：**数据包测试包**（`datapack/`）与 **KubeJS 测试脚本**（`kubejs/`），
覆盖 AN 全部 4 个数据包目录与全部 8 个 KubeJS server 事件。

---

## 一、数据包测试包

### 安装

将 `datapack/` 整个目录复制为世界存档的数据包：

```
<存档目录>/datapacks/an-test-datapack/
├── pack.mcmeta
└── data/adaptive_nemesis/
    ├── invasions/test_invasion.json
    ├── nemesis/test_profile.json
    ├── nemesis_loot/test_loot.json
    └── world_stages/
        ├── test_stage_1_override.json
        └── test_stage_4.json
```

单人游戏：选中存档 → 更多选项 → 数据包 → 拖入 `datapack/` 目录。
服务器：直接放入 `<世界>/datapacks/` 后 `/reload`。

### 测试项与验收标准

| # | 文件 | 测试点 | 验收标准 |
|---|------|--------|----------|
| D1 | `world_stages/test_stage_4.json` | 新增第 4 阶段高倍率配置 | `/an scan` 显示世界阶段 4 时，日志 `[缩放日志] worldStageMultiplier≈3.0` |
| D2 | `world_stages/test_stage_1_override.json` | 多数据包覆盖已有阶段 | 阶段 1 的倍率从内置 1.5 变为 1.2（覆盖生效） |
| D3 | `invasions/test_invasion.json` | 自定义入侵（2 波小型） | `/an invasion` 触发后总波次=2、第 2 波难度 1.5、结束发 100 经验 |
| D4 | `nemesis/test_profile.json` | 宿敌档案 caps 收紧 | 宿敌血量/攻速加成不超过 0.3/0.15，20 级封顶 |
| D5 | `nemesis_loot/test_loot.json` | 宿敌战利品表追加 | 击杀宿敌掉落 `nemesis_example_loot` + 埋藏宝藏表内容 |

日志确认：`logs/latest.log` 搜索 `已加载`，应出现：
`已加载 X 个世界阶段数据包配置`（X ≥ 3：内置 3 + 测试包覆盖）。

---

## 二、KubeJS 测试脚本

### 安装

将 `kubejs/server_scripts/an_test/` 整个目录复制到
`<存档目录>/kubejs/server_scripts/`（服务器为 `kubejs/server_scripts/`），执行 `/reload`。

### 文件清单

| 文件 | 模式 | 覆盖事件 / API |
|------|------|----------------|
| `01_all_events_observer.js` | 只读 | 全部 8 个事件的全部 getter |
| `02_entity_scale_tuning.js` | 改写（默认关） | `setMultiplier` / `multiplyMultiplier` / `cancelEvent` |
| `03_damage_calculation_tuning.js` | 改写（默认关） | `setCalculatedDamage` / `cancelEvent` |
| `04_player_strength_tuning.js` | 改写（默认关） | `hasItem` / `setFinalStrength` / `addStrength` / `multiplyStrength` |
| `05_invasion_control.js` | 半改写 | `invasion_start` 改写默认关；`addLoot` / `addExperience` 常开 |
| `06_world_stage_nemesis.js` | 半改写 | `setStageMultiplier` 默认关；两事件观察常开 |

改写开关：编辑脚本顶部 `ENABLE_MODIFY_TESTS` / `ENABLE_START_TWEAKS` / `ENABLE_STAGE_TWEAKS`
改为 `true` 后 `/reload`。**改写测试只建议在测试服开启。**

### 事件触发矩阵

| # | 事件 | 触发方式 |
|---|------|----------|
| 1 | `entity_scale` | 夜晚自然刷怪、`/an summon_nemesis` |
| 2 | `damage_calculation` | 强化怪/宿敌攻击玩家 |
| 3 | `player_strength_evaluation` | 穿戴装备、`/an strength`、登录 |
| 4 | `world_stage_change` | 击杀 Boss 推进阶段 |
| 5 | `nemesis_memory_update` | 击杀/死亡后宿敌档案更新 |
| 6 | `invasion_start` | `/an invasion` 或 Binding 触发 |
| 7 | `invasion_wave_start` | 入侵每波开始 |
| 8 | `invasion_end` | 入侵结束 |

### Binding API 冒烟（`AdaptiveNemesis` 全局绑定）

在任意 server_scripts 中调用：

```js
AdaptiveNemesis.triggerUndeadInvasion(player)          // 默认波次
AdaptiveNemesis.triggerUndeadInvasion(player, 2, 1.5)  // 2 波 1.5x
AdaptiveNemesis.isInInvasion(player)                   // -> true/false
AdaptiveNemesis.getInvasionProgress(player)            // -> "1/2"
```

### 日志过滤

所有测试输出统一带 `[AN-TEST-0x]` 前缀：

```
logs/latest.log | grep "AN-TEST"
```

---

## 三、血量补满复核（SpawnHealthFixer）游戏内验证

本次修复配套验证步骤（多难度模组场景）：

1. 开启 `enableSpawnHealthFix`（默认开启，位于 config `general` 分区）；
2. 安装至少一个会修改怪物最大生命的模组（Apotheosis / Champions / L2Hostility 任一）；
3. 召唤/等待 Boss 与普通怪生成，`F3+B` 或用 `/an scan` 观察生成瞬间血条；
4. **预期**：生成后约 1-3 秒内血条到达 100%（含其他模组 modifier 后的实际最大值）；
5. **对照**：关闭 `enableSpawnHealthFix` 后重复，可复现"刚出来不是满血"；
6. 攻击生成中的怪物后立即查看：血量**不会**被复核拉回满血（掉血快照保护生效）。

日志：`logs/latest.log` 搜索 `[血量复核]`（需 `enableDebugLog = true`）：
`已登记` → `本轮处理完成: 拉满=…` / `最大值仍在增长…顺延`。

---

## 四、已知边界

- 数据包 JSON 字段名以 `WorldStageDataLoader` / `InvasionDataLoader` /
  `NemesisDataLoader` / `NemesisLootDataLoader` 解析为准，未知字段被忽略，
  非法类型抛 `JsonParseException` 并跳过该文件（容错，不崩服）。
- `nemesis` 目录多个 JSON 按加载顺序合并，后加载的同名字段覆盖先加载的。
- KubeJS 改写测试与数据包测试叠加时，倍率=「数据包阶段倍率 × KubeJS 改写」，
  验收时注意分层归因。
