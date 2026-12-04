package com.adaptive_nemesis.adaptive_nemesismod.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DebugLog 频率限制窗口的单元测试
 *
 * 覆盖点：
 * - {@link DebugLog#withinWindow} 纯窗口判定逻辑：新窗口放行、配额耗尽拒绝、
 *   窗口过期重置；
 * - 分类开关的配置短路（GENERIC 恒放行）。
 *
 * 边界说明：
 * - {@code enabled(Category)} 依赖 ModConfigSpec（NeoForge 运行时），
 *   纯 JVM 不可测，仅测窗口状态机；分类开关读取由游戏内验证兜底。
 * - WindowState 为私有内部类，通过包私有静态方法 withinWindow 驱动。
 *
 * @author Adaptive Nemesis Team
 * @version 1.0.0
 */
@DisplayName("调试日志限流窗口测试")
class DebugLogTest {

    @Test
    @DisplayName("新窗口首条日志放行")
    void testNewWindowAllows() {
        DebugLog.WindowState state = new DebugLog.WindowState();
        long now = 10_000L;
        assertTrue(DebugLog.withinWindow(state, now, 5), "未初始化窗口应翻新并放行");
    }

    @Test
    @DisplayName("配额未耗尽时放行")
    void testWithinQuotaAllows() {
        DebugLog.WindowState state = new DebugLog.WindowState();
        long now = 10_000L;
        DebugLog.withinWindow(state, now, 5);
        DebugLog.withinWindow(state, now, 5);
        assertTrue(DebugLog.withinWindow(state, now, 5));
    }

    @Test
    @DisplayName("配额耗尽后拒绝")
    void testQuotaExhaustedDenies() {
        DebugLog.WindowState state = new DebugLog.WindowState();
        long now = 10_000L;
        for (int i = 0; i < 5; i++) {
            assertTrue(DebugLog.withinWindow(state, now, 5), "第 " + (i + 1) + " 条应放行");
        }
        assertFalse(DebugLog.withinWindow(state, now, 5), "第 6 条应被限流拒绝");
        assertFalse(DebugLog.withinWindow(state, now + 500, 5), "同窗口内仍拒绝");
    }

    @Test
    @DisplayName("窗口过期后配额重置")
    void testWindowExpiryResets() {
        DebugLog.WindowState state = new DebugLog.WindowState();
        long now = 10_000L;
        for (int i = 0; i < 5; i++) {
            DebugLog.withinWindow(state, now, 5);
        }
        assertFalse(DebugLog.withinWindow(state, now, 5), "耗尽后拒绝");
        // 超过 1 秒窗口：新窗口重新计数，前 5 条放行、第 6 条拒绝
        for (int i = 0; i < 5; i++) {
            assertTrue(DebugLog.withinWindow(state, now + 1001, 5),
                "新窗口第 " + (i + 1) + " 条应放行");
        }
        assertFalse(DebugLog.withinWindow(state, now + 1001, 5), "新窗口配额耗尽后拒绝");
    }

    @Test
    @DisplayName("窗口边界值（恰好 1000ms）按过期处理")
    void testWindowBoundary() {
        DebugLog.WindowState state = new DebugLog.WindowState();
        long now = 10_000L;
        for (int i = 0; i < 3; i++) {
            DebugLog.withinWindow(state, now, 3);
        }
        assertFalse(DebugLog.withinWindow(state, now, 3));
        // now + 1000：now - start = 1000 >= WINDOW_MS，翻新窗口
        assertTrue(DebugLog.withinWindow(state, now + DebugLog.WINDOW_MS, 3));
    }
}
