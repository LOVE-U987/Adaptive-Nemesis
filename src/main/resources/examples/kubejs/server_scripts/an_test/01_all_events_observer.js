// ================================================
// Adaptive Nemesis 联动测试 01 - 全事件只读观察
// ================================================
// 事件组: adaptive_nemesis（8 个 server 事件全量覆盖）
// 模式: 只读观察，不修改任何数值，可安全用于正式存档。
//
// 触发方式与预期输出:
//   1. entity_scale                —— 夜晚自然刷怪 / /an summon_nemesis
//   2. damage_calculation          —— 强化怪或宿敌攻击玩家时
//   3. player_strength_evaluation  —— 穿戴/卸下装备, /an strength
//   4. world_stage_change          —— 击杀 Boss 推进世界阶段
//   5. nemesis_memory_update       —— 击杀/被宿敌击杀后档案更新
//   6. invasion_start              —— /an invasion 触发入侵
//   7. invasion_wave_start         —— 入侵每波开始
//   8. invasion_end                —— 入侵结束（胜/败）
//
// 判定: 每个事件输出一行 [AN-TEST-01] 日志；某事件无输出 = 未注册或条件未满足。
// 日志过滤: logs/latest.log 搜索 [AN-TEST-01]

console.info('[AN-TEST-01] 全事件观察脚本已加载（8 个 server 事件，只读模式）');

// 1. entity_scale - 实体强化
adaptive_nemesis.entity_scale(event => {
    console.info(
        `[AN-TEST-01] [1/8] entity_scale | 实体=${event.getEntityId()}` +
        ` | 名称=${event.getEntityName()}` +
        ` | 倍率=${event.getMultiplier().toFixed(2)}` +
        ` | 生命=${event.getHealth().toFixed(1)}/${event.getMaxHealth().toFixed(1)}` +
        ` | 攻击=${event.getAttackDamage().toFixed(2)}` +
        ` | 护甲=${event.getArmor().toFixed(2)}`
    );
});

// 2. damage_calculation - 伤害计算（真实伤害换算）
adaptive_nemesis.damage_calculation(event => {
    console.info(
        `[AN-TEST-01] [2/8] damage_calculation | ${event.getAttackerName()} -> ${event.getTargetName()}` +
        ` | 原始=${event.getOriginalDamage().toFixed(2)}` +
        ` | 计算=${event.getCalculatedDamage().toFixed(2)}` +
        ` | 护甲倍率=${event.getArmorMultiplier().toFixed(2)}` +
        ` | 攻击者是玩家=${event.isAttackerPlayer()} | 目标是玩家=${event.isTargetPlayer()}`
    );
});

// 3. player_strength_evaluation - 玩家强度评估
adaptive_nemesis.player_strength_evaluation(event => {
    console.info(
        `[AN-TEST-01] [3/8] player_strength_evaluation | 玩家=${event.getPlayerName()}` +
        ` | 基础=${event.getBaseStrength().toFixed(2)} | 最终=${event.getFinalStrength().toFixed(2)}` +
        ` | 防/攻/魔/战=${event.getDefenseStrength().toFixed(1)}/${event.getAttackStrength().toFixed(1)}` +
        `/${event.getMagicStrength().toFixed(1)}/${event.getCombatStrength().toFixed(1)}` +
        ` | 等级=${event.getPlayerLevel()} | 血量=${event.getPlayerHealth().toFixed(1)}/${event.getPlayerMaxHealth().toFixed(1)}`
    );
});

// 4. world_stage_change - 世界阶段变化
adaptive_nemesis.world_stage_change(event => {
    console.info(
        `[AN-TEST-01] [4/8] world_stage_change | 玩家=${event.getPlayerName()}` +
        ` | 阶段=${event.getOldStage()} -> ${event.getNewStage()} (Δ=${event.getStageDelta()})` +
        ` | 阶段倍率=${event.getStageMultiplier().toFixed(2)}` +
        ` | 已击杀Boss=${event.getDefeatedBossCount()}`
    );
});

// 5. nemesis_memory_update - 宿敌记忆更新
adaptive_nemesis.nemesis_memory_update(event => {
    console.info(
        `[AN-TEST-01] [5/8] nemesis_memory_update | 玩家=${event.getPlayerName()}` +
        ` | 击杀=${event.getKillCount()} | 死亡=${event.getDeathCount()}` +
        ` | K/D=${event.getKDRatio().toFixed(2)} | 宿敌等级=${event.getNemesisLevel()}` +
        ` | 攻/速/血加成=${event.getAttackBonus().toFixed(2)}/${event.getSpeedBonus().toFixed(2)}/${event.getHealthBonus().toFixed(2)}` +
        ` | 里程碑=${event.isMilestone()}`
    );
});

// 6. invasion_start - 入侵开始
adaptive_nemesis.invasion_start(event => {
    console.info(
        `[AN-TEST-01] [6/8] invasion_start | 玩家=${event.getPlayerName()}` +
        ` | 总波次=${event.getTotalWaves()} | 难度倍率=${event.getDifficultyMultiplier().toFixed(2)}`
    );
});

// 7. invasion_wave_start - 入侵波次开始
adaptive_nemesis.invasion_wave_start(event => {
    console.info(
        `[AN-TEST-01] [7/8] invasion_wave_start | 玩家=${event.getPlayerName()}` +
        ` | 波次=${event.getCurrentWave()}/${event.getTotalWaves()}` +
        ` | 难度倍率=${event.getDifficultyMultiplier().toFixed(2)}` +
        ` | 进度=${event.getProgress()}`
    );
});

// 8. invasion_end - 入侵结束
adaptive_nemesis.invasion_end(event => {
    console.info(
        `[AN-TEST-01] [8/8] invasion_end | 玩家=${event.getPlayerName()}` +
        ` | 胜利=${event.isVictory()} | 完成波次=${event.getWavesCompleted()}/${event.getTotalWaves()}` +
        ` | 奖励启用=${event.isRewardsEnabled()}`
    );
});
