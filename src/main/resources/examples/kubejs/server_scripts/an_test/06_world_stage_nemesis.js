// ================================================
// Adaptive Nemesis 联动测试 06 - world_stage_change + nemesis_memory_update
// ================================================
// 模式: world_stage_change 改写默认关闭；两个事件观察常开。
//
// 覆盖 API:
//   world_stage_change: setStageMultiplier(x) / cancelEvent()
//                       getOldStage() / getNewStage() / getStageDelta() / getDefeatedBossCount()
//   nemesis_memory_update: getKillCount() / getDeathCount() / getKDRatio()
//                          getNemesisLevel() / isAtLeastLevel(n) / isMilestone() / 各加成
//
// 触发方式:
//   1. world_stage_change —— 击杀 Boss 推进世界阶段（/an scan 可查当前阶段）;
//   2. nemesis_memory_update —— 击杀普通怪积累宿敌档案（等级由击杀/死亡数换算）。
// 验收（ENABLE_STAGE_TWEAKS = true 时）:
//   A. 阶段推进时日志显示阶段倍率被覆盖为 2.0;
// 验收（观察模式）: 阶段推进与宿敌升级时各输出一行观察日志。

const ENABLE_STAGE_TWEAKS = false;

console.info(`[AN-TEST-06] 世界阶段/宿敌记忆测试已加载（阶段改写=${ENABLE_STAGE_TWEAKS ? '开启' : '关闭/观察'}）`);

// 4. world_stage_change - 世界阶段变化
adaptive_nemesis.world_stage_change(event => {
    if (!ENABLE_STAGE_TWEAKS) {
        console.info(
            `[AN-TEST-06] 观察 | world_stage_change | 阶段=${event.getOldStage()} -> ${event.getNewStage()}` +
            ` | 倍率=${event.getStageMultiplier().toFixed(2)} | 已击杀Boss=${event.getDefeatedBossCount()}`
        );
        return;
    }
    // A. 阶段倍率覆盖为 2.0
    event.setStageMultiplier(2.0);
    console.info(`[AN-TEST-06] A | world_stage_change | 阶段倍率覆盖为 ${event.getStageMultiplier().toFixed(2)}`);
});

// 5. nemesis_memory_update - 宿敌记忆更新
adaptive_nemesis.nemesis_memory_update(event => {
    const milestoneTag = event.isMilestone() ? '【里程碑】' : '';
    console.info(
        `[AN-TEST-06] 观察 | nemesis_memory_update${milestoneTag} | ${event.getPlayerName()}` +
        ` | K/D=${event.getKillCount()}/${event.getDeathCount()}` +
        ` | 等级=${event.getNemesisLevel()}（≥5级: ${event.isAtLeastLevel(5)}）` +
        ` | 加成 攻=${event.getAttackBonus().toFixed(3)} 速=${event.getSpeedBonus().toFixed(3)} 血=${event.getHealthBonus().toFixed(3)}` +
        ` | 合计=${event.getTotalBonus().toFixed(3)}`
    );
});
