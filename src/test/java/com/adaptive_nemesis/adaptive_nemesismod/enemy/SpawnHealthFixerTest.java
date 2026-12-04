package com.adaptive_nemesis.adaptive_nemesismod.enemy;

import com.adaptive_nemesis.adaptive_nemesismod.enemy.SpawnHealthFixer.Decision;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 生成期血量补满复核决策的单元测试
 *
 * 覆盖点：
 * - {@link SpawnHealthFixer#decide} 全部分支：存活判定、掉血保护、
 *   最大值增长顺延、顺延上限后的兜底拉满；
 * - 容差边界：血量/最大值差值恰好在 {@link SpawnHealthFixer#EPSILON}
 *   附近时的判定稳定性。
 *
 * 边界说明：
 * - decide 为纯静态计算方法，无 Minecraft 运行时依赖，纯 JVM 可测；
 * - schedule/onServerTick/healToCurrentMax 依赖 ServerLevel、属性注册表
 *   与实体类型查询，无法在纯 JVM 测试中触发，由游戏内验证兜底。
 *
 * @author Adaptive Nemesis Team
 * @version 1.0.0
 */
@DisplayName("生成期血量补满复核决策测试")
class SpawnHealthFixerTest {

    /** 测试用血量快照基线（满血状态登记） */
    private static final double SNAPSHOT_HEALTH = 100.0;

    /** 测试用最大值快照基线 */
    private static final double SNAPSHOT_MAX = 100.0;

    @Nested
    @DisplayName("decide() - 复核决策")
    class DecideTests {

        @Test
        @DisplayName("实体死亡时跳过拉满")
        void testDeadEntitySkipped() {
            Decision decision = SpawnHealthFixer.decide(
                false, SNAPSHOT_HEALTH, SNAPSHOT_MAX, SNAPSHOT_HEALTH, SNAPSHOT_MAX, 0
            );
            assertEquals(Decision.SKIP_DEAD, decision);
        }

        @Test
        @DisplayName("已移除实体按死亡处理")
        void testRemovedEntitySkipped() {
            // alive 参数由调用方以 isAlive() && !isRemoved() 计算得出
            Decision decision = SpawnHealthFixer.decide(
                false, 50.0, 100.0, SNAPSHOT_HEALTH, SNAPSHOT_MAX, 0
            );
            assertEquals(Decision.SKIP_DEAD, decision);
        }

        @Test
        @DisplayName("快照后掉血时跳过拉满（尊重伤害）")
        void testDamagedEntitySkipped() {
            // 玩家已打掉 20 点血：低于快照 - 容差
            Decision decision = SpawnHealthFixer.decide(
                true, 80.0, SNAPSHOT_MAX, SNAPSHOT_HEALTH, SNAPSHOT_MAX, 0
            );
            assertEquals(Decision.SKIP_DAMAGED, decision);
        }

        @Test
        @DisplayName("容差内的微小血量抖动不视为掉血")
        void testEpsilonFluctuationNotDamaged() {
            // 差值恰好等于容差：100.0 - 99.99 = 0.01 = EPSILON，
            // 判定条件是 < snapshot - EPSILON（严格小于），边界值不算掉血
            Decision decision = SpawnHealthFixer.decide(
                true, SNAPSHOT_HEALTH - SpawnHealthFixer.EPSILON, SNAPSHOT_MAX,
                SNAPSHOT_HEALTH, SNAPSHOT_MAX, 0
            );
            assertEquals(Decision.HEAL_FULL, decision);
        }

        @Test
        @DisplayName("最大值增长且未达顺延上限时顺延")
        void testMaxGrowthExtends() {
            // 其他模组在快照之后把最大值从 100 提到 150
            Decision decision = SpawnHealthFixer.decide(
                true, 100.0, 150.0, SNAPSHOT_HEALTH, SNAPSHOT_MAX, 0
            );
            assertEquals(Decision.EXTEND, decision);
        }

        @Test
        @DisplayName("最大值增长但已达顺延上限时兜底拉满")
        void testMaxGrowthAtExtensionLimitHeals() {
            Decision decision = SpawnHealthFixer.decide(
                true, SNAPSHOT_HEALTH, 150.0, SNAPSHOT_HEALTH, SNAPSHOT_MAX,
                SpawnHealthFixer.MAX_EXTENSIONS
            );
            assertEquals(Decision.HEAL_FULL, decision);
        }

        @Test
        @DisplayName("顺延上限前一次仍顺延")
        void testMaxGrowthBelowExtensionLimitExtends() {
            Decision decision = SpawnHealthFixer.decide(
                true, SNAPSHOT_HEALTH, 150.0, SNAPSHOT_HEALTH, SNAPSHOT_MAX,
                SpawnHealthFixer.MAX_EXTENSIONS - 1
            );
            assertEquals(Decision.EXTEND, decision);
        }

        @Test
        @DisplayName("存活且无变化时直接拉满")
        void testNormalCaseHeals() {
            Decision decision = SpawnHealthFixer.decide(
                true, SNAPSHOT_HEALTH, SNAPSHOT_MAX, SNAPSHOT_HEALTH, SNAPSHOT_MAX, 0
            );
            assertEquals(Decision.HEAL_FULL, decision);
        }

        @Test
        @DisplayName("最大值被降低（如 debuff）时仍拉满到当前实际值")
        void testMaxReducedStillHeals() {
            // 最大值低于快照：不触发顺延条件，走 HEAL_FULL，
            // 由调用方 setHealth 钳制到降低后的实际最大值
            Decision decision = SpawnHealthFixer.decide(
                true, SNAPSHOT_HEALTH, 60.0, SNAPSHOT_HEALTH, SNAPSHOT_MAX, 0
            );
            assertEquals(Decision.HEAL_FULL, decision);
        }

        @Test
        @DisplayName("掉血与最大值增长同时发生时优先掉血保护")
        void testDamagePriorityOverExtend() {
            // 玩家打了实体且其他模组提高了最大值：
            // 掉血保护优先，避免把已受伤实体拉满
            Decision decision = SpawnHealthFixer.decide(
                true, 70.0, 150.0, SNAPSHOT_HEALTH, SNAPSHOT_MAX, 0
            );
            assertEquals(Decision.SKIP_DAMAGED, decision);
        }

        @Test
        @DisplayName("顺延次数不受掉血误判影响（掉血判定先于顺延判定）")
        void testDecisionOrder() {
            // 决策顺序契约：SKIP_DEAD > SKIP_DAMAGED > EXTEND > HEAL_FULL
            Decision damaged = SpawnHealthFixer.decide(
                true, 50.0, 200.0, SNAPSHOT_HEALTH, SNAPSHOT_MAX, 0
            );
            assertTrue(damaged == Decision.SKIP_DAMAGED,
                "掉血应优先于最大值增长顺延");
        }
    }

    @Nested
    @DisplayName("常量契约")
    class ConstantTests {

        @Test
        @DisplayName("观察窗口在预期范围内（约 50 tick）")
        void testObservationWindow() {
            long window = SpawnHealthFixer.INITIAL_DELAY_TICKS
                + (long) SpawnHealthFixer.EXTEND_DELAY_TICKS * SpawnHealthFixer.MAX_EXTENSIONS;
            // 窗口应覆盖大多数难度模组的延迟修改（2-3 秒），
            // 同时不至于过长导致生成后长时间不结算
            assertTrue(window >= 40 && window <= 70,
                "总观察窗口=" + window + " tick，应在 40-70 tick 之间");
        }

        @Test
        @DisplayName("容差为正且足够小")
        void testEpsilonPositive() {
            assertTrue(SpawnHealthFixer.EPSILON > 0 && SpawnHealthFixer.EPSILON < 1.0,
                "容差应在 (0, 1) 区间");
        }
    }
}
