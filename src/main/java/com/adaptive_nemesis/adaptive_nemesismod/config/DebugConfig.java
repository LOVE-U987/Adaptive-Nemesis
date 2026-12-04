package com.adaptive_nemesis.adaptive_nemesismod.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 调试配置
 */
public class DebugConfig {

    /**
     * 是否启用调试日志
     */
    public final ModConfigSpec.BooleanValue ENABLE_DEBUG_LOG;

    /**
     * 是否启用详细调试模式（输出更多信息）
     */
    public final ModConfigSpec.BooleanValue ENABLE_VERBOSE_DEBUG;

    /**
     * 是否将调试日志输出到文件
     */
    public final ModConfigSpec.BooleanValue DEBUG_LOG_TO_FILE;

    /**
     * 调试日志文件路径
     */
    public final ModConfigSpec.ConfigValue<String> DEBUG_LOG_FILE_PATH;

    /**
     * 日志输出级别 (OFF, ERROR, WARN, INFO, DEBUG)
     */
    public final ModConfigSpec.ConfigValue<String> LOG_OUTPUT_LEVEL;

    /**
     * 分类开关：缩放链路
     */
    public final ModConfigSpec.BooleanValue LOG_CATEGORY_SCALING;

    /**
     * 分类开关：血量复核
     */
    public final ModConfigSpec.BooleanValue LOG_CATEGORY_HEALTH_FIXER;

    /**
     * 分类开关：Boss 链路
     */
    public final ModConfigSpec.BooleanValue LOG_CATEGORY_BOSS;

    /**
     * 分类开关：入侵
     */
    public final ModConfigSpec.BooleanValue LOG_CATEGORY_INVASION;

    /**
     * 分类开关：模组兼容层
     */
    public final ModConfigSpec.BooleanValue LOG_CATEGORY_COMPAT;

    /**
     * 每类日志每秒最大输出条数（0 = 不限制）
     */
    public final ModConfigSpec.IntValue DEBUG_LOG_MAX_PER_SECOND;

    /**
     * 构造调试日志配置
     *
     * @param builder 配置构建器，由 Config 聚合类统一传入
     */
    public DebugConfig(ModConfigSpec.Builder builder) {
        builder.push("debug");
        ENABLE_DEBUG_LOG = builder
            .comment("是否启用调试日志输出")
            .define("enableDebugLog", false);
        ENABLE_VERBOSE_DEBUG = builder
            .comment("是否启用详细调试模式 - 输出更多详细信息")
            .comment("Enable verbose debug mode - outputs more detailed information")
            .define("enableVerboseDebug", false);
        DEBUG_LOG_TO_FILE = builder
            .comment("是否将调试日志输出到文件")
            .comment("Enable debug log output to file")
            .define("debugLogToFile", false);
        DEBUG_LOG_FILE_PATH = builder
            .comment("调试日志文件路径（相对于游戏目录）")
            .comment("Debug log file path (relative to game directory)")
            .define("debugLogFilePath", "logs/adaptive_nemesis_debug.log");
        LOG_OUTPUT_LEVEL = builder
            .comment("日志输出级别: OFF(关闭), ERROR(错误), WARN(警告), INFO(信息), DEBUG(调试)")
            .comment("Log output level: OFF, ERROR, WARN, INFO, DEBUG")
            .define("logOutputLevel", "INFO");
        builder.push("debugLogCategories");
        LOG_CATEGORY_SCALING = builder
            .comment("缩放链路日志（缩放入口/缩放结果/血量/伤害加成明细等）")
            .comment("Scaling pipeline debug logs")
            .define("logCategoryScaling", true);
        LOG_CATEGORY_HEALTH_FIXER = builder
            .comment("血量补满复核日志（[血量复核] 系列）")
            .comment("Spawn health fixer debug logs")
            .define("logCategoryHealthFixer", true);
        LOG_CATEGORY_BOSS = builder
            .comment("Boss 识别与增幅/限伤链路日志")
            .comment("Boss identification and buff/cap debug logs")
            .define("logCategoryBoss", true);
        LOG_CATEGORY_INVASION = builder
            .comment("入侵系统调试日志")
            .comment("Invasion system debug logs")
            .define("logCategoryInvasion", true);
        LOG_CATEGORY_COMPAT = builder
            .comment("模组兼容层调试日志（Epic Fight / Iron's Spells 等）")
            .comment("Mod compat layer debug logs")
            .define("logCategoryCompat", true);
        builder.pop();
        DEBUG_LOG_MAX_PER_SECOND = builder
            .comment("每类调试日志每秒最大输出条数（0 = 不限制），超限静默丢弃防刷屏")
            .comment("Max debug log lines per category per second (0 = unlimited)")
            .defineInRange("debugLogMaxPerSecond", 30, 0, 10000);
        builder.pop();
    }
}
