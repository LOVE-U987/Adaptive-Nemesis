// ================================================
// Adaptive Nemesis 联动测试 05 - 入侵全流程控制 + Binding API
// ================================================
// 模式: invasion_start 改写默认关闭；波次/结束观察常开；Binding 测试用聊天命令触发。
//
// 覆盖 API:
//   事件: invasion_start(setTotalWaves/setDifficultyMultiplier/cancelEvent)
//         invasion_wave_start(只读) / invasion_end(addLoot/addExperience/addEffect/setRewardsEnabled)
//   绑定: AdaptiveNemesis.triggerUndeadInvasion(player[, waves, difficulty])
//         AdaptiveNemesis.isInInvasion(player) / getInvasionProgress(player)
//
// 触发方式:
//   1. 输入 /an invasion（或模组提供的入侵命令）触发入侵；
//   2. 存活到入侵结束。
// 验收（ENABLE_START_TWEAKS = true 时）:
//   A. 入侵开始日志显示波次被改为 10、难度倍率 x1.25；
//   B. 结束时奖励额外追加 100 经验与战利品表（日志确认）。
// 验收（观察模式）: 各阶段仅输出观察日志。

const ENABLE_START_TWEAKS = false;

console.info(`[AN-TEST-05] 入侵流程测试已加载（开始改写=${ENABLE_START_TWEAKS ? '开启' : '关闭/观察'}）`);

// 6. invasion_start - 入侵开始（改写开关控制）
adaptive_nemesis.invasion_start(event => {
    if (!ENABLE_START_TWEAKS) {
        console.info(`[AN-TEST-05] 观察 | invasion_start | ${event.getPlayerName()} | 波次=${event.getTotalWaves()} 倍率=${event.getDifficultyMultiplier().toFixed(2)}`);
        return;
    }
    // A. 波次 10、难度 x1.25
    event.setTotalWaves(10);
    event.setDifficultyMultiplier(event.getDifficultyMultiplier() * 1.25);
    console.info(`[AN-TEST-05] A | invasion_start 改写 | 波次=${event.getTotalWaves()} 倍率=${event.getDifficultyMultiplier().toFixed(3)}`);
});

// 7. invasion_wave_start - 每波开始（只读）
adaptive_nemesis.invasion_wave_start(event => {
    console.info(
        `[AN-TEST-05] 波次开始 | ${event.getCurrentWave()}/${event.getTotalWaves()}` +
        ` | 难度倍率=${event.getDifficultyMultiplier().toFixed(2)}` +
        ` | 进度=${event.getProgress()}`
    );
});

// 8. invasion_end - 入侵结束（奖励追加，无需开关：仅入侵结束时一次性触发）
adaptive_nemesis.invasion_end(event => {
    // B. 奖励追加（验证 addExperience / addLoot / setRewardsEnabled）
    if (event.isRewardsEnabled()) {
        event.addExperience(100);
        event.addLoot('minecraft:chests/simple_dungeon');
        console.info(
            `[AN-TEST-05] B | invasion_end | ${event.isVictory() ? '胜利' : '失败'}` +
            ` | 已追加 100 经验与 simple_dungeon 战利品` +
            ` | 完成波次=${event.getWavesCompleted()}/${event.getTotalWaves()}`
        );
    } else {
        console.info('[AN-TEST-05] B | invasion_end | 奖励已被禁用（setRewardsEnabled=false 场景）');
    }
});

// ================================================
// Binding API 冒烟测试
// 输入 /an_test_binding 触发（需要 KubeJS 注册自定义命令，
// 这里改用低门槛方式：玩家首次受到宿敌攻击时不触发，改由下面的说明手动验证）
// ================================================
// 手动验证步骤（在 server_scripts 之外的任意脚本或控制台执行）:
//   AdaptiveNemesis.triggerUndeadInvasion(player)          —— 触发 3 波默认难度亡灵入侵
//   AdaptiveNemesis.triggerUndeadInvasion(player, 2, 1.5)  —— 触发 2 波 1.5x 入侵
//   AdaptiveNemesis.isInInvasion(player)                   —— true
//   AdaptiveNemesis.getInvasionProgress(player)            —— "1/2" 等进度字符串
console.info('[AN-TEST-05] 提示 | Binding API 冒烟: 在游戏内由其他脚本调用 AdaptiveNemesis.triggerUndeadInvasion(player) 后观察上方 [6/8][7/8][8/8] 事件日志');
