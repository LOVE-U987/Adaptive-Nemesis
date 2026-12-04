// ================================================
// Adaptive Nemesis 联动测试 03 - damage_calculation 改写测试
// ================================================
// 模式: 改写型测试（真实伤害金额改写 / 取消真实伤害转换）。
// 默认 ENABLE_MODIFY_TESTS = false（观察模式）。
//
// 覆盖 API:
//   event.setCalculatedDamage(x) / addDamage(x)
//   event.cancelEvent() —— 取消后本次攻击不转化为真实伤害
//   event.getAttackerName() / getTargetName() / getOriginalDamage() / getCalculatedDamage()
//
// 触发方式: 强化怪 / 宿敌攻击玩家（真实伤害换算路径）。
// 验收（开启时）:
//   A. 强化怪攻击玩家的真实伤害应为原计算的 50%（日志出现 "减半"）;
//   B. 苦力怕造成的真实伤害转换被取消（日志出现 "已取消"）。
// 注意: 改写会实际改变游戏数值，仅建议测试服开启。

// 作用域说明：KubeJS 所有 server 脚本共享同一作用域，
// 常量名必须带文件后缀避免与其他测试脚本重复声明
const ENABLE_MODIFY_TESTS_DC = false;

console.info(`[AN-TEST-03] damage_calculation 改写测试已加载（改写=${ENABLE_MODIFY_TESTS_DC ? '开启' : '关闭/观察'}）`);

adaptive_nemesis.damage_calculation(event => {
    if (!ENABLE_MODIFY_TESTS_DC) {
        console.info(
            `[AN-TEST-03] 观察 | ${event.getAttackerName()} -> ${event.getTargetName()}` +
            ` | 真实伤害=${event.getCalculatedDamage().toFixed(2)}`
        );
        return;
    }

    // B. 苦力怕: 取消真实伤害转换（优先级高于金额改写）
    if (event.getAttackerName().indexOf('苦力怕') !== -1
        || event.getAttackerName().toLowerCase().indexOf('creeper') !== -1) {
        event.cancelEvent();
        console.info('[AN-TEST-03] B | 苦力怕真实伤害转换已取消');
        return;
    }

    // A. 其余攻击: 真实伤害减半（验证 setCalculatedDamage）
    const before = event.getCalculatedDamage();
    event.setCalculatedDamage(before * 0.5);
    console.info(`[AN-TEST-03] A | ${event.getAttackerName()} 真实伤害 ${before.toFixed(2)} -> ${event.getCalculatedDamage().toFixed(2)}（减半）`);
});
