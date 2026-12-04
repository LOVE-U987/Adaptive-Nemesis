// ================================================
// Adaptive Nemesis 联动测试 04 - player_strength_evaluation 改写测试
// ================================================
// 模式: 改写型测试（玩家强度覆盖 / 加成 / 倍乘）。
// 默认 ENABLE_MODIFY_TESTS = false（观察模式）。
//
// 覆盖 API:
//   event.setFinalStrength(x) / addStrength(x) / multiplyStrength(x)
//   event.hasItem("modid:item") —— 检查玩家背包物品（条件化强度的构建基元）
//   event.getBaseStrength() / getFinalStrength() / 各分项强度
//
// 触发方式: /an strength 查询、穿戴装备、登录。
// 验收（开启时）:
//   A. 持有钻石剑的玩家最终强度 x2（日志出现 "钻石剑加成"）;
//   B. 其余玩家最终强度 +50（日志出现 "固定加成"）。
// 验收（观察模式）: 仅输出强度分项。

// 作用域说明：KubeJS 所有 server 脚本共享同一作用域，
// 常量名必须带文件后缀避免与其他测试脚本重复声明
const ENABLE_MODIFY_TESTS_PS = false;

console.info(`[AN-TEST-04] player_strength_evaluation 改写测试已加载（改写=${ENABLE_MODIFY_TESTS_PS ? '开启' : '关闭/观察'}）`);

adaptive_nemesis.player_strength_evaluation(event => {
    if (!ENABLE_MODIFY_TESTS_PS) {
        console.info(
            `[AN-TEST-04] 观察 | ${event.getPlayerName()}` +
            ` | 最终强度=${event.getFinalStrength().toFixed(2)}` +
            `（基础=${event.getBaseStrength().toFixed(2)}）`
        );
        return;
    }

    // A. 条件化强度: 持有钻石剑 x2（验证 hasItem + multiplyStrength）
    if (event.hasItem('minecraft:diamond_sword')) {
        const before = event.getFinalStrength();
        event.multiplyStrength(2.0);
        console.info(`[AN-TEST-04] A | ${event.getPlayerName()} 持有钻石剑，强度 ${before.toFixed(2)} -> ${event.getFinalStrength().toFixed(2)}（钻石剑加成）`);
        return;
    }

    // B. 固定加成: +50（验证 addStrength）
    const before = event.getFinalStrength();
    event.addStrength(50);
    console.info(`[AN-TEST-04] B | ${event.getPlayerName()} 强度 ${before.toFixed(2)} -> ${event.getFinalStrength().toFixed(2)}（固定加成）`);
});
