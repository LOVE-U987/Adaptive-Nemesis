# BUG-2026-11-29 生成期血量/伤害异常三联反馈（玩家实测）

状态：待复现定位（debug 日志已开启，等待游戏内复现）
报告人：MOLU（2026-11-29 对话）

## 联动测试进度（2026-12-04 runClient 实测）

- KubeJS 8/8 事件全部实测触发，测试脚本加载零报错（旧示例脚本语法错误与 const 重声明两处已修复）
- 数据包加载验收通过：4 世界阶段 / 3 入侵 / 宿敌 caps 收紧生效（0.2/0.15/0.3）/ 3 战利品表
- D3 test_invasion 游戏内通过：类型 Tab 补全命中、2 波完整事件链（start→1/2→2/2→end 胜利）、奖励追加成功
- D1 stage 倍率数值待验证（server 端 enableDebugLog=false，无缩放日志；需开启后复验）
- 本轮 bug 复现仍未进行：需开 server 端 debug 后召 dragon / 触发袭击，抓 [缩放入口] originalHealth= 定案

## 症状

1. **所有怪打玩家只掉 0.几血**——疑似怪物 ATTACK_DAMAGE 被重置（`sanitizeDamageAttribute` 的 1.0 兜底？）或真伤换算链路异常。
2. **萌化机器人 dragon 变成 1 滴血**——其实体注册名含 `dragon`，命中 `bossIdentificationKeywords = "boss,dragon,wither,warden"` 的 NameBasedBossIdentifier，被识别为 Boss 后走 `BossDamageCapHandler.applyBossBuffs`。关键词非本轮新增（上一版已存在），但 1 HP 的具体写入源未定位。
3. **"灾厄溢出"三名袭击 Boss 血量只有 1-2 颗心**——入侵/袭击生成 Boss 的 `applyInvasionEnhancements` 与 Boss buff、AN 缩放、第三方难度模组的时序竞态嫌疑最大。

## 初步排查记录（静态分析）

- 本轮（SpawnHealthFixer）改动只做 `setHealth` 拉满，不写任何 baseValue，与"血量变小"症状方向相反；但 `applyHealthBonus` 中 `getDefaultAttributeBase` 的 fallback=当前 baseValue，若第三方模组实体在 EntityJoinLevel 之后才初始化属性，`ORIGINAL_*_TAG` 可能记录到未初始化的低值（如 1.0/2.0），此后所有幂等缩放都基于该错误原始值 → **高度怀疑此为 1-2 心根因**。
- `HealthThresholdBossIdentifier` 用 DefaultAttributes 默认值判断，不会误判；误判源在 NameBased 关键词 `dragon`。
- 玩家护甲较高时 1.0 基础伤害打出来即 0.x，与症状 1 吻合 → `ORIGINAL_DAMAGE_TAG` 记录错误原始值同样可致此。

## 待办

- [x] 2026-12-04 22:00-22:14 runClient 实测（debug.log）：459 只怪缩放全部正常（multiplier 1.0-2.78，avg 1.95），originalHealth 零异常值（<5 无命中），错误原始值假设在原版怪路径未发生
- [x] SpawnHealthFixer 实测健康：拉满=459、顺延=8、跳过=0；836 次登记 = 每怪正常登记 + 宿敌 healthBonus(0.30) 二次登记（幂等覆盖，非 bug，日志验证第二快照 = 第一快照 ×1.30）
- [x] **加固 1（2026-12-04）**：原始值防线——`getOrStoreOriginalBase` 对 NaN/Inf/<=0 候选值不入库；`applyHealthBonus`/`applyAttributeBonus` 检测到非法原始值时跳过本次缩放且不写标记（待属性初始化后重试）；`BossDamageCapHandler` 同款防线（非法原始血量跳过 Buff 且不写 BOSS_BUFF_APPLIED，保留重试）→ 针对"袭警 Boss 1-2 心 / dragon 1 HP / 怪打人 0.x"的根因候选闭环
- [x] **加固 2（2026-12-04）**：`bossNameIdentificationExclusions` 配置（默认空），NameBasedBossIdentifier 双参构造器支持用户排除列表（完整 ID 或短名），与内置 wither_skeleton 默认排除合并 → dragon 误判宠物机器人可即时配置止血
- [x] 测试：202 用例全绿（新增非法原始值不入库 7 例 + isValidOriginalHealth 3 例 + 排除列表构造 3 例）
- [ ] run 环境无法复现三个 bug：dragon 模组与灾厄溢出均不在 run/mods。需用户提供实际游玩实例的 logs/latest.log + logs/debug.log，或把灾厄溢出装进 run 复现
- [ ] `isExcluded` 的实体匹配依赖 LivingEntity（Minecraft 运行时），配置排除列表的命中行为由游戏内验证兑底
