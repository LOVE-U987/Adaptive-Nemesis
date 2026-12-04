package com.adaptive_nemesis.adaptive_nemesismod.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 基础难度配置
 */
public class GeneralConfig {

    /**
     * 难度系数基准 - 控制整体难度倍数
     */
    public final ModConfigSpec.DoubleValue DIFFICULTY_BASE_MULTIPLIER;

    /**
     * 生成期血量补满复核开关
     */
    public final ModConfigSpec.BooleanValue ENABLE_SPAWN_HEALTH_FIX;

    /**
     * 构造基础难度配置
     *
     * @param builder 配置构建器，由 Config 聚合类统一传入
     */
    public GeneralConfig(ModConfigSpec.Builder builder) {
        builder.push("general");
        DIFFICULTY_BASE_MULTIPLIER = builder
            .comment("难度系数基准 - 控制整体难度倍数")
            .comment("Difficulty base multiplier - controls overall difficulty scaling")
            .defineInRange("difficultyBaseMultiplier", 0.5, 0.1, 20.0);
        ENABLE_SPAWN_HEALTH_FIX = builder
            .comment("生成期血量补满复核 - 多难度模组下确保生成时血量同步到实际最大值（含第三方 modifier）")
            .comment("Spawn health fix - sync spawn health to the actual max value (including third-party modifiers) when multiple difficulty mods are installed")
            .define("enableSpawnHealthFix", true);
        builder.pop();
    }
}
