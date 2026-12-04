package com.adaptive_nemesis.adaptive_nemesismod.enemy;

import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;

import com.adaptive_nemesis.adaptive_nemesismod.AdaptiveNemesisMod;
import com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog;
import com.adaptive_nemesis.adaptive_nemesismod.Config;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 生成期血量补满调度器（多难度模组共存加固）
 *
 * <p>解决的问题：在多个难度修改模组（Apotheosis / Champions / L2Hostility /
 * Scaling Health 等）共存时，Boss 与怪物刚生成时血量不是满的。根因是各模组
 * 修改 {@link Attributes#MAX_HEALTH} 的时序不确定：
 *
 * <ul>
 *   <li>本模组在 {@code EntityJoinLevelEvent} 中设置基础值并立即拉满血量；</li>
 *   <li>其他模组可能在此之前或之后通过 attribute modifier（不改基础值）或
 *       直接改基础值的方式再次提高最大生命值；</li>
 *   <li>原版语义下提高 MAX_HEALTH 不会同步提升当前血量，于是血量停留在
 *       旧的最大值上，表现为"刚出来就不是满血"。</li>
 * </ul>
 *
 * <p>此前 {@code EnemyScalingHandler.applyHealthBonus} 与
 * {@code BossDamageCapHandler.scheduleHealthSync} 各自只有一次
 * {@code getServer().execute()} 延迟修复，无法覆盖"修复之后又有模组
 * 继续提高最大值"的时序，也无法感知期间实体是否已被攻击。
 *
 * <p>本调度器统一替代上述两处延迟修复，策略为：
 *
 * <ol>
 *   <li>登记：血量修改完成后记录一次快照（当前血量、当前最大值），
 *       安排在 {@link #INITIAL_DELAY_TICKS} tick 后复核；</li>
 *   <li>复核：到期时按 {@link #decide} 决策——
 *       实体存活且期间未掉血才允许拉满；</li>
 *   <li>顺延：若复核时最大值比快照更高（说明还有模组在提升最大值），
 *       刷新快照并顺延 {@link #EXTEND_DELAY_TICKS} tick 再复核，
 *       最多顺延 {@link #MAX_EXTENSIONS} 次，最终仍会执行一次兜底拉满。</li>
 * </ol>
 *
 * <p>"未掉血"判定以登记/顺延时记录的血量快照为准：快照之后血量降低
 * 说明玩家或环境已造成伤害，此时放弃拉满，尊重既有伤害进度。
 *
 * <p>线程安全说明：登记发生在事件回调（主线程），复核发生在
 * {@code ServerTickEvent.Post}（主线程），全程无并发访问，
 * 使用 {@link WeakHashMap} 依赖实体被服务端实体列表强引用的特性自动清理。
 *
 * @author Adaptive Nemesis Team
 * @version 1.0.0
 */
public final class SpawnHealthFixer {

    /** 单例实例 */
    private static SpawnHealthFixer INSTANCE;

    /**
     * 首次复核延迟（tick）
     * 覆盖同一生成时序内晚于本模组执行的其他模组修改
     */
    static final int INITIAL_DELAY_TICKS = 2;

    /**
     * 每次顺延的延迟（tick）
     * 覆盖其他难度模组在自己的 tick 逻辑中延迟提升最大值的场景
     */
    static final int EXTEND_DELAY_TICKS = 10;

    /**
     * 最大顺延次数
     * 5 次 x 10 tick + 首次 2 tick ≈ 52 tick（约 2.6 秒）的观察窗口，
     * 窗口结束后无论最大值是否仍在增长都执行最终拉满
     */
    static final int MAX_EXTENSIONS = 5;

    /**
     * 血量比较容差
     * 浮点血量经伤害/回血/属性重算后有微小抖动，低于该差值视为"未变化"
     */
    static final double EPSILON = 0.01;

    /**
     * 待复核条目
     *
     * @param dueTick 到期 tick（基于调度器内部 tick 计数）
     * @param healthSnapshot 登记时的当前血量（"未掉血"基线）
     * @param maxSnapshot 登记时的最大血量（"最大值是否仍在增长"基线）
     * @param extensions 已顺延次数
     */
    private record PendingFix(long dueTick, float healthSnapshot, double maxSnapshot, int extensions) {
    }

    /**
     * 复核决策结果
     */
    enum Decision {
        /** 拉满到当前实际最大值（含 modifier），并移除条目 */
        HEAL_FULL,
        /** 最大值仍在增长，刷新快照并顺延 */
        EXTEND,
        /** 期间已掉血，放弃拉满并移除条目 */
        SKIP_DAMAGED,
        /** 实体已死亡或已被移除，放弃并移除条目 */
        SKIP_DEAD
    }

    /**
     * 待复核实体队列
     * WeakHashMap 键：实体被世界卸载且无其他强引用后条目自动释放
     */
    private final Map<LivingEntity, PendingFix> pending = new WeakHashMap<>();

    /**
     * 调度器内部 tick 计数
     * 由 {@link #onServerTick()} 每服务端 tick 递增，避免依赖维度 gameTime
     */
    private long tickCounter;

    /**
     * 私有构造函数 - 单例模式
     */
    private SpawnHealthFixer() {
    }

    /**
     * 获取单例实例
     *
     * @return SpawnHealthFixer 实例
     */
    public static synchronized SpawnHealthFixer getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new SpawnHealthFixer();
        }
        return INSTANCE;
    }

    /**
     * 登记一次生成期血量补满复核
     *
     * <p>重复登记同一实体时以最新快照覆盖旧条目（幂等）。
     * 配置开关关闭或实体不在服务端世界时静默忽略。
     *
     * @param entity 完成血量修改的实体
     */
    public void schedule(LivingEntity entity) {
        if (!Config.ENABLE_SPAWN_HEALTH_FIX.get()) {
            return;
        }
        if (entity == null || entity.level().isClientSide()
            || !(entity.level() instanceof ServerLevel)) {
            return;
        }
        pending.put(entity, new PendingFix(
            tickCounter + INITIAL_DELAY_TICKS,
            entity.getHealth(),
            getMaxHealthValue(entity),
            0
        ));
        if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.HEALTH_FIX)) {
            AdaptiveNemesisMod.LOGGER.debug(
                "[血量复核] 已登记实体 {} (类型: {})，延迟 {} tick，" +
                "血量快照={}, 最大值快照={}",
                entity.getName().getString(),
                entity.getType().getDescriptionId(),
                INITIAL_DELAY_TICKS,
                String.format("%.2f", entity.getHealth()),
                String.format("%.2f", getMaxHealthValue(entity))
            );
        }
    }

    /**
     * 服务端 tick 驱动的复核入口
     *
     * <p>由 {@code ModEventHandler.onServerTick} 在
     * {@code ServerTickEvent.Post} 中调用，每服务端 tick 一次。
     * 配置开关关闭时清空队列（运行中关闭配置立即生效）。
     */
    public void onServerTick() {
        tickCounter++;

        if (!Config.ENABLE_SPAWN_HEALTH_FIX.get()) {
            if (!pending.isEmpty()) {
                pending.clear();
            }
            return;
        }
        if (pending.isEmpty()) {
            return;
        }

        int healed = 0;
        int extended = 0;
        int skipped = 0;

        Iterator<Map.Entry<LivingEntity, PendingFix>> iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<LivingEntity, PendingFix> entry = iterator.next();
            LivingEntity entity = entry.getKey();
            PendingFix fix = entry.getValue();

            if (tickCounter < fix.dueTick()) {
                continue;
            }

            Decision decision = decide(
                entity.isAlive() && !entity.isRemoved(),
                entity.getHealth(),
                getMaxHealthValue(entity),
                fix.healthSnapshot(),
                fix.maxSnapshot(),
                fix.extensions()
            );

            switch (decision) {
                case HEAL_FULL -> {
                    healToCurrentMax(entity);
                    healed++;
                    iterator.remove();
                }
                case EXTEND -> {
                    entry.setValue(new PendingFix(
                        tickCounter + EXTEND_DELAY_TICKS,
                        entity.getHealth(),
                        getMaxHealthValue(entity),
                        fix.extensions() + 1
                    ));
                    extended++;
                    if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.HEALTH_FIX)) {
                        AdaptiveNemesisMod.LOGGER.debug(
                            "[血量复核] 实体 {} 最大值仍在增长 (快照={}, 当前={})，" +
                            "顺延 {}/{} 次",
                            entity.getName().getString(),
                            String.format("%.2f", fix.maxSnapshot()),
                            String.format("%.2f", getMaxHealthValue(entity)),
                            fix.extensions() + 1,
                            MAX_EXTENSIONS
                        );
                    }
                }
                case SKIP_DAMAGED, SKIP_DEAD -> {
                    skipped++;
                    iterator.remove();
                }
            }
        }

        if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.HEALTH_FIX) && (healed > 0 || extended > 0 || skipped > 0)) {
            AdaptiveNemesisMod.LOGGER.debug(
                "[血量复核] 本轮处理完成: 拉满={}, 顺延={}, 跳过={}, 队列剩余={}",
                healed, extended, skipped, pending.size()
            );
        }
    }

    /**
     * 复核决策 - 纯计算版本，可测试
     *
     * 决策顺序：
     * 1. 实体已死亡/移除 → {@link Decision#SKIP_DEAD}
     * 2. 快照之后掉血（被玩家或环境伤害）→ {@link Decision#SKIP_DAMAGED}
     * 3. 最大值比快照高且未达顺延上限（还有模组在提升最大值）→ {@link Decision#EXTEND}
     * 4. 其余情况 → {@link Decision#HEAL_FULL}
     *
     * @param alive 实体是否存活且未被移除
     * @param currentHealth 当前血量
     * @param currentMax 当前最大血量（含 modifier）
     * @param snapshotHealth 快照血量
     * @param snapshotMax 快照最大血量
     * @param extensions 已顺延次数
     * @return 决策结果
     */
    static Decision decide(
        boolean alive,
        double currentHealth,
        double currentMax,
        double snapshotHealth,
        double snapshotMax,
        int extensions
    ) {
        if (!alive) {
            return Decision.SKIP_DEAD;
        }
        if (currentHealth < snapshotHealth - EPSILON) {
            return Decision.SKIP_DAMAGED;
        }
        if (currentMax > snapshotMax + EPSILON && extensions < MAX_EXTENSIONS) {
            return Decision.EXTEND;
        }
        return Decision.HEAL_FULL;
    }

    /**
     * 将实体血量拉满到当前实际最大值（含第三方模组 modifier）
     *
     * <p>血量已不低于实际最大值（容差内）时不做任何写入。
     * {@code setHealth} 自身会钳制到最大值，此处读取
     * {@link AttributeInstance#getValue()} 而非基础值，
     * 保证 Champions 等词条模组的 modifier 参与目标值计算。
     *
     * @param entity 目标实体
     */
    private void healToCurrentMax(LivingEntity entity) {
        AttributeInstance healthAttr = entity.getAttribute(Attributes.MAX_HEALTH);
        if (healthAttr == null) {
            return;
        }
        float target = (float) healthAttr.getValue();
        if (entity.getHealth() < target - EPSILON) {
            entity.setHealth(target);
            if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.HEALTH_FIX)) {
                AdaptiveNemesisMod.LOGGER.debug(
                    "[血量复核] 已将 {} 血量从 {} 拉满到 {}",
                    entity.getName().getString(),
                    String.format("%.2f", entity.getHealth()),
                    String.format("%.2f", target)
                );
            }
        }
    }

    /**
     * 读取实体含 modifier 的最大血量
     *
     * @param entity 目标实体
     * @return 最大血量，属性缺失时返回 -1
     */
    private static double getMaxHealthValue(LivingEntity entity) {
        AttributeInstance healthAttr = entity.getAttribute(Attributes.MAX_HEALTH);
        return healthAttr != null ? healthAttr.getValue() : -1.0;
    }

    /**
     * 清空待复核队列
     *
     * <p>供服务器关闭等场景主动释放实体引用，避免跨存档残留。
     *
     * @return 被清除的条目数
     */
    public int clearAll() {
        int size = pending.size();
        pending.clear();
        return size;
    }

    /**
     * 查询当前待复核条目数（诊断用）
     *
     * @return 队列大小
     */
    public int pendingCount() {
        return pending.size();
    }

    /**
     * 归零内部 tick 计数
     *
     * <p>供服务器关闭时重置相位，避免下一轮服务端沿用旧计数。
     * 顺带清空队列，防止旧存档实体跨存档引用。
     */
    public void resetTickCounter() {
        clearAll();
        tickCounter = 0;
    }
}
