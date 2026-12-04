package com.adaptive_nemesis.adaptive_nemesismod.util;

import com.adaptive_nemesis.adaptive_nemesismod.Config;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 调试日志统一闸门（分类开关 + 频率限制）
 *
 * <p>背景（2026-12-04 玩家反馈）：开启 {@code enableDebugLog} 后，
 * 缩放入口/缩放结果/血量复核等热路径日志在大量刷怪时每秒输出数百条，
 * latest.log 与控制台被刷屏。本闸门提供两层限制，均可配置：
 *
 * <ol>
 *   <li><b>分类开关</b>：按日志类别（缩放/血量复核/Boss/入侵/兼容层）独立开关，
 *       默认全部跟随主开关；关闭某类别后该类日志完全静默；</li>
 *   <li><b>频率限制</b>：每类别每秒最多输出 {@code debugLogMaxPerSecond} 条
 *       （0 = 不限制），超限条目静默丢弃。窗口内配额耗尽后同类日志
 *       不再输出，直到进入下一个 1 秒窗口。</li>
 * </ol>
 *
 * <p>使用方式：热路径日志点以
 * {@code if (DebugLog.enabled(DebugLog.Category.SCALING)) { ... }}
 * 替代原先的 {@code if (Config.ENABLE_DEBUG_LOG.get()) { ... }}。
 * 主开关关闭时所有类别直接静默，频率限制不产生任何开销（短路返回）。
 *
 * <p>线程安全：计数器使用 {@link ConcurrentHashMap} + 原子窗口字段，
 * 事件回调与 tick 线程并发调用安全；限流为尽力而为语义
 * （极端并发下偶发多放行 1-2 条，可接受）。
 *
 * @author Adaptive Nemesis Team
 * @version 1.0.0
 */
public final class DebugLog {

    /**
     * 日志类别
     */
    public enum Category {
        /** 敌人属性缩放链路（缩放入口/缩放日志/缩放结果/灵魂石检测/附魔缩放/浮动层） */
        SCALING,
        /** 生成期血量补满复核（[血量复核] 系列） */
        HEALTH_FIX,
        /** Boss 识别与 Boss 增幅/限伤链路 */
        BOSS,
        /** 入侵系统 */
        INVASION,
        /** 模组兼容层（Epic Fight / Iron's Spells 等） */
        COMPAT,
        /** 其余未分类调试日志（走主开关，不受分类/频率限制） */
        GENERIC
    }

    /**
     * 频率限制窗口长度（毫秒）
     */
    static final long WINDOW_MS = 1000L;

    /**
     * 各类别的限流状态
     */
    private static final Map<Category, WindowState> STATES = new ConcurrentHashMap<>();

    private DebugLog() {
    }

    /**
     * 判定指定类别的调试日志当前是否允许输出
     *
     * 判定顺序：主开关 → 分类开关 → 频率限制。
     * 主开关关闭时直接返回 false（GENERIC 类别仅受主开关控制）。
     *
     * @param category 日志类别
     * @return 允许输出返回 true
     */
    public static boolean enabled(Category category) {
        if (!Config.ENABLE_DEBUG_LOG.get()) {
            return false;
        }
        if (category == Category.GENERIC) {
            return true;
        }
        if (!categoryEnabled(category)) {
            return false;
        }
        return withinRateLimit(category);
    }

    /**
     * 读取分类开关
     *
     * @param category 日志类别
     * @return 该类别是否开启
     */
    private static boolean categoryEnabled(Category category) {
        return switch (category) {
            case SCALING -> Config.DEBUG.LOG_CATEGORY_SCALING.get();
            case HEALTH_FIX -> Config.DEBUG.LOG_CATEGORY_HEALTH_FIXER.get();
            case BOSS -> Config.DEBUG.LOG_CATEGORY_BOSS.get();
            case INVASION -> Config.DEBUG.LOG_CATEGORY_INVASION.get();
            case COMPAT -> Config.DEBUG.LOG_CATEGORY_COMPAT.get();
            case GENERIC -> true;
        };
    }

    /**
     * 频率限制判定（包私有供测试）
     *
     * @param state 窗口状态
     * @param now 当前时间戳（毫秒）
     * @param maxPerSecond 每秒配额
     * @return 当前窗口内尚有配额返回 true
     */
    static boolean withinWindow(WindowState state, long now, int maxPerSecond) {
        long start = state.windowStart;
        if (now - start >= WINDOW_MS) {
            synchronized (state) {
                if (now - state.windowStart >= WINDOW_MS) {
                    state.windowStart = now;
                    state.count = 0;
                }
            }
        }
        if (state.count >= maxPerSecond) {
            return false;
        }
        state.count++;
        return true;
    }

    /**
     * 窗口状态（包私有供测试）
     */
    static final class WindowState {
        volatile long windowStart;
        volatile int count;
    }

    /**
     * 频率限制判定
     *
     * @param category 日志类别
     * @return 当前窗口内尚有配额返回 true
     */
    private static boolean withinRateLimit(Category category) {
        int maxPerSecond = Config.DEBUG.DEBUG_LOG_MAX_PER_SECOND.get();
        if (maxPerSecond <= 0) {
            return true;
        }
        return withinWindow(STATES.computeIfAbsent(category, k -> new WindowState()),
            System.currentTimeMillis(), maxPerSecond);
    }

    /**
     * 清空限流状态（供服务器关闭/配置重载时复位）
     */
    public static void reset() {
        STATES.clear();
    }
}
