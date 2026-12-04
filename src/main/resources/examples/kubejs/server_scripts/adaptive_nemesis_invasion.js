// ================================================
// Adaptive Nemesis - KubeJS 入侵事件示例脚本
// ================================================
// 将此文件复制到你的世界存档的 kubejs/server_scripts/ 目录下即可使用
//
// KubeJS 2101.x (NeoForge 1.21.1) 正确写法说明：
// - 命令注册：ServerEvents.commandRegistry(event => { event.register(命令节点) })
//   命令节点为 Brigadier 风格：event.commands.literal(...) / event.commands.argument(...)
// - 绑定名：AdaptiveNemesis（大写 A、N，见模组 KubeJSInitializer.registerBindings）

ServerEvents.loaded(event => {
    console.log('§6[Adaptive Nemesis] §eKubeJS 入侵事件脚本已加载');
});

// ================================================
// 示例 1: 手动触发亡灵入侵（无参数）
// 使用方法: /trigger_invasion undead
// ================================================
ServerEvents.commandRegistry(event => {
    const { commands } = event;
    event.register(
        commands.literal('trigger_invasion')
            .requires(source => source.hasPermission(2))
            .then(commands.literal('undead')
                .executes(ctx => {
                    const player = ctx.source.getPlayerOrException();
                    if (typeof AdaptiveNemesis !== 'undefined') {
                        AdaptiveNemesis.triggerUndeadInvasion(player);
                        player.sendSystemMessage('§c⚔ §e亡灵入侵已触发！');
                        return 1;
                    }
                    player.sendSystemMessage('§c✖ §eAdaptive Nemesis KubeJS API 不可用');
                    return 0;
                }))
    );
});

// ================================================
// 示例 2: 带自定义参数触发入侵
// 使用方法: /trigger_custom_invasion undead <波次> <难度倍率>
// 例: /trigger_custom_invasion undead 5 2.0
// ================================================
ServerEvents.commandRegistry(event => {
    const { commands, arguments } = event;
    event.register(
        commands.literal('trigger_custom_invasion')
            .requires(source => source.hasPermission(2))
            .then(commands.literal('undead')
                .then(commands.argument('waves', arguments.INTEGER.create(event))
                    .then(commands.argument('difficulty', arguments.FLOAT.create(event))
                        .executes(ctx => {
                            const player = ctx.source.getPlayerOrException();
                            const waves = ctx.getArgument('waves', Java.type('java.lang.Integer'));
                            const difficulty = ctx.getArgument('difficulty', Java.type('java.lang.Float'));
                            if (typeof AdaptiveNemesis !== 'undefined') {
                                AdaptiveNemesis.triggerUndeadInvasion(player, waves, difficulty);
                                player.sendSystemMessage(`§c⚔ §e自定义亡灵入侵已触发！波次: ${waves}, 难度倍率: ${difficulty}`);
                                return 1;
                            }
                            player.sendSystemMessage('§c✖ §eAdaptive Nemesis KubeJS API 不可用');
                            return 0;
                        }))))
    );
});

// ================================================
// 示例 3: 检查玩家是否正在经历入侵
// 可以在其他脚本中使用此功能来限制某些行为
// ================================================
function checkInvasionStatus(player) {
    if (typeof AdaptiveNemesis !== 'undefined') {
        if (AdaptiveNemesis.isInInvasion(player)) {
            return '入侵进行中: ' + AdaptiveNemesis.getInvasionProgress(player);
        }
        return '未处于入侵中';
    }
    return 'Adaptive Nemesis KubeJS API 不可用';
}

// ================================================
// 示例 4: 入侵事件监听（开始 / 波次 / 结束）
// ================================================
adaptive_nemesis.invasion_start(event => {
    console.info(`[AN-示例] invasion_start | ${event.getPlayerName()} | 波次=${event.getTotalWaves()} 倍率=${event.getDifficultyMultiplier().toFixed(2)}`);
});

adaptive_nemesis.invasion_wave_start(event => {
    console.info(`[AN-示例] invasion_wave_start | ${event.getCurrentWave()}/${event.getTotalWaves()}`);
});

adaptive_nemesis.invasion_end(event => {
    console.info(`[AN-示例] invasion_end | ${event.isVictory() ? '胜利' : '失败'} | ${event.getWavesCompleted()}/${event.getTotalWaves()}`);
});
