package com.adaptive_nemesis.adaptive_nemesismod.boss;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.*;

/**
 * NameBasedBossIdentifier 关键词匹配测试
 *
 * 验证基于实体注册名的 Boss 识别逻辑，无需构造 Minecraft 实体。
 */
@DisplayName("基于名称的 Boss 识别测试")
class NameBasedBossIdentifierTest {

    private static final Set<String> KEYWORDS = Set.of(
        "boss", "elite", "champion", "cataclysm", "ignis", "ender_dragon"
    );

    @ParameterizedTest(name = "「{0}」→ {1}")
    @CsvSource({
        "cataclysm:ignis,            true",
        "minecraft:ender_dragon,     true",
        "some_mod:elite_zombie,      true",
        "unknown:champion_skeleton,  true",
        "minecraft:zombie,           false",
        "minecraft:skeleton,         false",
        "some_mod:creeper,           false",
    })
    @DisplayName("关键词匹配")
    void testMatchesBossKeywords(String entityKey, boolean expected) {
        assertEquals(expected, NameBasedBossIdentifier.matchesBossKeywords(entityKey, KEYWORDS));
    }

    @Test
    @DisplayName("空输入安全处理")
    void testEdgeCases() {
        assertFalse(NameBasedBossIdentifier.matchesBossKeywords(null, KEYWORDS));
        assertFalse(NameBasedBossIdentifier.matchesBossKeywords("cataclysm:ignis", null));
        assertFalse(NameBasedBossIdentifier.matchesBossKeywords("cataclysm:ignis", Set.of()));
    }

    @ParameterizedTest(name = "「{0}」→ {1}")
    @CsvSource({
        // 原版三大 Boss 走硬编码分支，与关键词排序无关
        "minecraft:ender_dragon, ender_dragon",
        "minecraft:wither,       wither",
        "minecraft:warden,       warden",
        // 关键词按长度降序（最长优先）：cataclysm(9) 先于 ignis(5) 命中
        "cataclysm:ignis,        cataclysm"
    })
    @DisplayName("Boss 类型推断")
    void testInferBossType(String entityKey, String expected) {
        assertEquals(expected, NameBasedBossIdentifier.inferBossType(entityKey, KEYWORDS));
    }

    /**
     * 排除列表构造测试（多难度模组加固，BUG-20261129）
     *
     * 覆盖点：双参构造器接受用户配置排除列表且不破坏关键词读取；
     * isExcluded 的实体匹配依赖 LivingEntity（Minecraft 运行时），
     * 纯 JVM 不可测，由游戏内验证兜底。
     */
    @Nested
    @DisplayName("配置排除列表构造（BUG-20261129 加固）")
    class ConfigExclusionConstructorTests {

        @Test
        @DisplayName("双参构造器保留关键词集合")
        void testConstructorKeepsKeywords() {
            NameBasedBossIdentifier identifier = new NameBasedBossIdentifier(
                Set.of("dragon", "boss"), Set.of("modid:robot_dragon"));
            assertEquals(Set.of("dragon", "boss"), identifier.getKeywords());
        }

        @Test
        @DisplayName("null 排除列表按空集合处理不抛异常")
        void testNullExclusionsTolerated() {
            NameBasedBossIdentifier identifier = new NameBasedBossIdentifier(Set.of("boss"), null);
            assertEquals(Set.of("boss"), identifier.getKeywords());
        }

        @Test
        @DisplayName("空排除列表等效于单参构造器")
        void testEmptyExclusionsEquivalent() {
            NameBasedBossIdentifier a = new NameBasedBossIdentifier(Set.of("boss"));
            NameBasedBossIdentifier b = new NameBasedBossIdentifier(Set.of("boss"), Set.of());
            assertEquals(a.getKeywords(), b.getKeywords());
        }
    }
}
