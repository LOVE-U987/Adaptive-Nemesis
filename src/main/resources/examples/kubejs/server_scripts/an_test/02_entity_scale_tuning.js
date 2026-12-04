// ================================================
// Adaptive Nemesis 联动测试 02 - entity_scale 改写测试
// ================================================
// 模式: 改写型测试（修改强化倍率 / 定向取消）。
// 默认 ENABLE_MODIFY_TESTS = false（观察模式）；测试服改为 true 后 /reload 生效。
//
// 覆盖 API:
//   event.setMultiplier(x) / addMultiplier(x) / multiplyMultiplier(x)
//   event.cancelEvent()
//   event.getEntityId() / getMaxHealth() 等
//
// 验收（ENABLE_MODIFY_TESTS = true 时）:
//   A. 僵尸生成后血量应为默认的 3 倍加成结果（倍率 x3 上限内）；
//   B. 苦力怕生成后血量保持默认（未强化），日志出现 "已取消"；
//   C. 骷髅生成后日志出现倍率 1.50。
// 验收（观察模式）: 仅输出当前倍率，不改数值。

// 作用域说明：KubeJS 所有 server 脚本共享同一作用域，
// 常量名必须带文件后缀避免与其他测试脚本重复声明
const ENABLE_MODIFY_TESTS_ES = false;

console.info(`[AN-TEST-02] entity_scale 改写测试已加载（改写=${ENABLE_MODIFY_TESTS_ES ? '开启' : '关闭/观察'}）`);

adaptive_nemesis.entity_scale(event => {
    if (!ENABLE_MODIFY_TESTS_ES) {
        console.info(`[AN-TEST-02] 观察 | ${event.getEntityId()} 倍率=${event.getMultiplier().toFixed(2)}`);
        return;
    }

    // A. 僵尸: 倍率 x3（验证 setMultiplier）
    if (event.getEntityId() === 'minecraft:zombie') {
        const before = event.getMultiplier();
        event.setMultiplier(before * 3);
        console.info(`[AN-TEST-02] A | zombie 倍率 ${before.toFixed(2)} -> ${event.getMultiplier().toFixed(2)}`);
        return;
    }

    // B. 苦力怕: 取消强化（验证 cancelEvent -> 模组收到 -1 并标记跳过）
    if (event.getEntityId() === 'minecraft:creeper') {
        event.cancelEvent();
        console.info('[AN-TEST-02] B | creeper 强化已取消');
        return;
    }

    // C. 骷髅: 固定 1.5 倍（验证 setMultiplier 下限钳制语义）
    if (event.getEntityId() === 'minecraft:skeleton') {
        event.setMultiplier(1.5);
        console.info(`[AN-TEST-02] C | skeleton 倍率固定为 ${event.getMultiplier().toFixed(2)}`);
    }
});
