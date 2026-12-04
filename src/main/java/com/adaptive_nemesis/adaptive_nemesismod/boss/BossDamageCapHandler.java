package com.adaptive_nemesis.adaptive_nemesismod.boss;

import com.adaptive_nemesis.adaptive_nemesismod.AdaptiveNemesisMod;
import com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog;
import com.adaptive_nemesis.adaptive_nemesismod.Config;
import com.adaptive_nemesis.adaptive_nemesismod.enemy.EnemyScalingHandler;
import com.adaptive_nemesis.adaptive_nemesismod.enemy.SpawnHealthFixer;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Boss伤害上限处理器
 *
 * 防止玩家秒杀Boss的特殊机制：
 * - 伤害上限：玩家对Boss的单次伤害存在上限（随Boss血量百分比动态放宽）
 * - 属性增幅：Boss生命与伤害获得额外倍率加成
 *
 * 限伤归因（F-58）：直接伤害源为玩家时归因该玩家；宠物/召唤物等可拥有实体
 * 经 getOwnerUUID 归因到玩家后同样纳入限伤，防止借宠物绕过上限。
 *
 * @author Adaptive Nemesis Team
 * @version 1.1.0
 */
public class BossDamageCapHandler {

    /**
     * Boss Buff已应用标记 - 防止EntityJoinLevelEvent重复触发导致HP爆炸
     * Boss的EntityJoinLevelEvent可能在区块重新加载、玩家传送、维度切换时多次触发，
     * 该标记确保Boss Buff只应用一次
     */
    public static final String BOSS_BUFF_APPLIED_TAG = "adaptive_nemesis_boss_buff_applied";

    /**
     * Boss原始生命值NBT标签键 - 存储未经任何缩放修改的原始基础生命值
     * 用于与EnemyScalingHandler的缩放倍率叠加，确保计算始终基于同一原始值
     */
    public static final String BOSS_ORIGINAL_HEALTH_TAG = "adaptive_nemesis_boss_original_health";

    /**
     * Boss原始伤害NBT标签键 - 存储未经任何缩放修改的原始基础伤害
     */
    public static final String BOSS_ORIGINAL_DAMAGE_TAG = "adaptive_nemesis_boss_original_damage";

    /**
     * 缓存的排除实体ID集合
     */
    private Set<String> cachedExclusions = null;

    /**
     * 上次缓存更新的配置值
     */
    private String cachedExclusionConfigValue = "";

    /**
     * Boss 识别结果缓存
     *
     * 高并发伤害事件下，每次调用责任链进行 Boss 识别会产生重复开销。
     * 使用 UUID 作为键、WeakHashMap 作为存储，实体被垃圾回收后缓存条目自动释放，
     * 避免内存泄漏。结果用 synchronizedMap 包装以保证线程安全。
     */
    private final Map<UUID, Boolean> bossResultCache = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * 单例实例
     */
    private static BossDamageCapHandler INSTANCE;

    /**
     * 私有构造函数 - 单例模式
     */
    private BossDamageCapHandler() {}

    /**
     * 获取单例实例
     *
     * @return BossDamageCapHandler 实例
     */
    public static synchronized BossDamageCapHandler getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new BossDamageCapHandler();
        }
        return INSTANCE;
    }

    /**
     * 处理实体受到伤害事件
     *
     * 守卫链依次过滤：识别服务初始化、配置开关、Boss 目标、限伤排除列表、
     * 归因玩家，全部通过后应用动态伤害上限。
     *
     * @param event 实体受到伤害事件
     */
    @SubscribeEvent
    public void onLivingIncomingDamage(LivingIncomingDamageEvent event) {
        // 检查 Boss 识别服务是否已初始化 (配置可能还未加载完成)
        if (!BossIdentificationService.isInitialized()) {
            return;
        }

        // 检查是否启用Boss伤害上限
        if (!Config.ENABLE_BOSS_DAMAGE_CAP.get()) {
            return;
        }

        LivingEntity target = event.getEntity();

        // 检查目标是否是Boss
        if (!isBoss(target)) {
            return;
        }

        // 检查该Boss是否在排除列表中（配置中指定的实体不受限伤影响）
        if (isExcludedFromCap(target)) {
            if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.BOSS)) {
                AdaptiveNemesisMod.LOGGER.debug(
                    "Boss {} 在限伤排除列表中，跳过伤害限制",
                    target.getName().getString()
                );
            }
            return;
        }

        // 伤害必须可归因到玩家（直接攻击或宠物/召唤物主人）才纳入限伤
        if (resolveAttributingPlayerId(event.getSource()) == null) {
            return;
        }

        applyDamageCapToEvent(event, target);
    }

    /**
     * 解析伤害源归因到的玩家 UUID（F-58）
     *
     * 归因顺序：直接伤害源为玩家时取该玩家；否则对可拥有实体
     * （狼等宠物、召唤物）经 getOwnerUUID 归因到主人玩家。
     * 主人离线时同样返回其 UUID，宠物伤害依然受限。
     *
     * @param source 伤害源
     * @return 归因玩家的 UUID，无法归因到玩家时返回 null
     */
    private UUID resolveAttributingPlayerId(DamageSource source) {
        if (source == null) {
            return null;
        }
        if (source.getEntity() instanceof Player player) {
            return player.getUUID();
        }
        if (source.getEntity() instanceof OwnableEntity ownable) {
            return ownable.getOwnerUUID();
        }
        return null;
    }

    /**
     * 对 Boss 受击事件应用伤害上限
     *
     * @param event 实体受到伤害事件
     * @param boss  Boss实体
     */
    private void applyDamageCapToEvent(LivingIncomingDamageEvent event, LivingEntity boss) {
        float originalDamage = event.getAmount();
        float cappedDamage = applyDamageCap(boss, originalDamage);

        if (cappedDamage < originalDamage) {
            event.setAmount(cappedDamage);

            if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.BOSS)) {
                AdaptiveNemesisMod.LOGGER.debug(
                    "Boss {} 伤害被限制: 原始={}, 限制后={}, 上限={}",
                    boss.getName().getString(),
                    String.format("%.2f", originalDamage),
                    String.format("%.2f", cappedDamage),
                    String.format("%.2f", Config.BOSS_DAMAGE_CAP.get())
                );
            }
        }
    }

    /**
     * 检查实体是否是Boss
     *
     * 委托给 BossIdentificationService 进行统一判断，
     * 采用策略模式组合多种识别方式（类型识别、名称识别、血量阈值识别）。
     *
     * 使用 WeakHashMap 缓存识别结果，避免高并发伤害事件下重复遍历责任链。
     *
     * @param entity 目标实体
     * @return 如果是Boss返回true
     */
    public boolean isBoss(LivingEntity entity) {
        UUID uuid = entity.getUUID();
        Boolean cached = bossResultCache.get(uuid);
        if (cached != null) {
            return cached;
        }

        boolean result = BossIdentificationService.getInstance().isBoss(entity);
        bossResultCache.put(uuid, result);
        return result;
    }

    /**
     * 清空 Boss 识别缓存
     *
     * 配置热重载时由主类 ModConfigEvent.Reloading 调用，
     * 避免旧配置下的识别结果残留到新配置生效后。
     */
    public void clearBossCache() {
        bossResultCache.clear();
    }

    /**
     * 检查实体是否在限伤排除列表中
     *
     * @param entity 目标实体
     * @return 如果在排除列表中返回true，跳过限伤
     */
    public boolean isExcludedFromCap(LivingEntity entity) {
        String configValue = Config.BOSS_DAMAGE_CAP_EXCLUSIONS.get();
        if (configValue == null || configValue.trim().isEmpty()) {
            return false;
        }

        // 更新缓存
        if (cachedExclusions == null || !configValue.equals(cachedExclusionConfigValue)) {
            cachedExclusions = new HashSet<>();
            for (String id : configValue.split(",")) {
                String trimmed = id.trim();
                if (!trimmed.isEmpty()) {
                    cachedExclusions.add(trimmed);
                }
            }
            cachedExclusionConfigValue = configValue;
        }

        // 获取实体的注册ID
        EntityType<?> entityType = entity.getType();
        ResourceLocation entityId = EntityType.getKey(entityType);
        String fullId = entityId.toString();

        if (cachedExclusions.contains(fullId)) {
            return true;
        }

        // 也检查短名称（不含命名空间）
        String shortId = entityId.getPath();
        return cachedExclusions.contains(shortId);
    }

    /**
     * 应用伤害上限
     *
     * 动态上限规则：Boss 血量百分比越低，允许的单次伤害上限越高，
     * 以在战斗后期允许玩家适当加速击杀。
     * dynamicCap = damageCap * (1.0 + (1.0 - healthPercent))
     * 因此上限范围为 [damageCap, 2 * damageCap]。
     *
     * @param boss Boss实体
     * @param originalDamage 原始伤害值
     * @return 限制后的伤害值
     */
    private float applyDamageCap(LivingEntity boss, float originalDamage) {
        double damageCap = Config.BOSS_DAMAGE_CAP.get();

        // 根据 Boss 当前血量百分比动态调整上限
        double healthPercent = boss.getHealth() / boss.getMaxHealth();
        double dynamicCap = damageCap * (1.0 + (1.0 - healthPercent));

        return Math.min(originalDamage, (float) dynamicCap);
    }

    /**
     * 应用Boss属性增幅
     * 在Boss生成时由 ModEventHandler.onEntityJoinLevel() 调用
     *
     * 防HP爆炸机制：
     * 1. BOSS_BUFF_APPLIED_TAG 标记确保Buff只应用一次
     *    防止 EntityJoinLevelEvent 在区块重新加载/玩家传送/维度切换时重复触发
     * 2. 存储原始血量/伤害值在 NBT 中，始终从原始值计算
     *    防止与 EnemyScalingHandler 的缩放倍率产生乘法叠加
     *
     * @param boss Boss实体
     */
    public void applyBossBuffs(LivingEntity boss) {
        if (!isBoss(boss)) {
            return;
        }

        var data = boss.getPersistentData();

        // 防HP爆炸：Boss Buff 已应用过则跳过
        // EntityJoinLevelEvent 可能在以下场景多次触发同一实体：
        //   - 玩家传送离开后区块卸载，返回后区块重新加载
        //   - 玩家切换维度后实体重新加载
        //   - 服务器重启后实体从磁盘加载
        // 没有此检查，血量会在每次重新加载时乘以 BOSS_HEALTH_MULTIPLIER，指数级爆炸
        if (data.getBoolean(BOSS_BUFF_APPLIED_TAG)) {
            if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.BOSS)) {
                AdaptiveNemesisMod.LOGGER.debug(
                    "Boss {} Buff已应用，跳过重复增幅（防HP爆炸）",
                    boss.getName().getString()
                );
            }
            return;
        }

        // 读取 EnemyScalingHandler 已应用的缩放倍率（如果存在）
        // 确保 Boss 属性增幅与自适应缩放正确叠加
        double existingScaleMultiplier = Math.max(1.0, data.getDouble(EnemyScalingHandler.SCALE_MULTIPLIER_TAG));

        double originalHealth = resolveOriginalHealth(boss);
        double originalDamage = resolveOriginalDamage(boss);

        // 多难度模组加固（BUG-20261129）：原始血量非法说明实体属性尚未初始化
        // （第三方模组 Boss 常在生成后延迟设置属性），此时跳过 Buff 且不写
        // BOSS_BUFF_APPLIED 标记，待属性初始化完成后下次加入世界重试，
        // 避免“Boss 1-2 心”类问题被一次性标记锁定
        if (!isValidOriginalHealth(originalHealth)) {
            AdaptiveNemesisMod.LOGGER.warn(
                "Boss {} (类型: {}) 的原始血量非法: {}，跳过属性增幅待属性初始化后重试",
                boss.getName().getString(),
                boss.getType().getDescriptionId(),
                String.format("%.2f", originalHealth)
            );
            return;
        }

        applyHealthBuff(boss, originalHealth, existingScaleMultiplier);
        applyDamageBuff(boss, originalDamage, existingScaleMultiplier);

        // 标记为已应用，防止后续 EntityJoinLevelEvent 重复触发
        data.putBoolean(BOSS_BUFF_APPLIED_TAG, true);

        // 登记生成期血量补满复核（替代旧的单一 getServer().execute() 延迟同步：
        // 带未掉血快照保护与最大值持续增长顺延，覆盖多难度模组时序）
        SpawnHealthFixer.getInstance().schedule(boss);

        if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.BOSS)) {
            AdaptiveNemesisMod.LOGGER.debug(
                "Boss {} 已获得属性增幅: 原始血量={}, 原始伤害={}, " +
                "自适应倍率={}, 最终倍率={}",
                boss.getName().getString(),
                String.format("%.2f", originalHealth),
                String.format("%.2f", originalDamage),
                String.format("%.2f", existingScaleMultiplier),
                String.format("%.2f", Config.BOSS_HEALTH_MULTIPLIER.get())
            );
        }
    }

    /**
     * 获取或记录 Boss 原始基础生命值
     *
     * 判定优先级（修复倍率双重叠加）：
     * 1. BOSS_ORIGINAL_HEALTH_TAG —— 此前记录的值（兼容旧存档）
     * 2. EnemyScalingHandler.ORIGINAL_HEALTH_TAG —— 自适应缩放记录的真原始值
     * 3. DefaultAttributes 查询实体类型默认值（前两者都缺失时）
     * 4. 当前基础值兜底
     * 此前直接读取当前 baseValue，而 EnemyScalingHandler 可能已先执行并把基础值改为
     * 缩放后的值，再乘 existingScaleMultiplier 会导致 AN 倍率被应用两次（数值爆炸）
     *
     * @param boss Boss实体
     * @return 原始基础生命值
     */
    private double resolveOriginalHealth(LivingEntity boss) {
        var data = boss.getPersistentData();
        if (data.contains(BOSS_ORIGINAL_HEALTH_TAG)) {
            return data.getDouble(BOSS_ORIGINAL_HEALTH_TAG);
        }

        double originalHealth;
        if (data.contains(EnemyScalingHandler.ORIGINAL_HEALTH_TAG)) {
            originalHealth = data.getDouble(EnemyScalingHandler.ORIGINAL_HEALTH_TAG);
        } else {
            var healthAttr = boss.getAttribute(Attributes.MAX_HEALTH);
            double fallback = (healthAttr != null) ? healthAttr.getBaseValue() : 20.0;
            originalHealth = EnemyScalingHandler.getDefaultAttributeBase(boss, Attributes.MAX_HEALTH, fallback);
        }
        // 多难度模组加固（BUG-20261129）：非法候选原始值（NaN/Inf/低于 1.0）不入库，
        // 由调用方跳过本次 Buff 并保留重试机会，避免把未初始化属性锁定为原始值
        if (isValidOriginalHealth(originalHealth)) {
            data.putDouble(BOSS_ORIGINAL_HEALTH_TAG, originalHealth);
        }
        return originalHealth;
    }

    /**
     * 原始血量有效性判定（多难度模组加固，BUG-20261129）
     *
     * @param originalHealth 待判定的候选原始血量
     * @return 有限且 >= 1.0 视为有效
     */
    private static boolean isValidOriginalHealth(double originalHealth) {
        return !Double.isNaN(originalHealth) && !Double.isInfinite(originalHealth) && originalHealth >= 1.0;
    }

    /**
     * 获取或记录 Boss 原始基础伤害值（判定优先级同原始生命值，修复伤害倍率双重叠加）
     *
     * @param boss Boss实体
     * @return 原始基础伤害值
     */
    private double resolveOriginalDamage(LivingEntity boss) {
        var data = boss.getPersistentData();
        if (data.contains(BOSS_ORIGINAL_DAMAGE_TAG)) {
            return data.getDouble(BOSS_ORIGINAL_DAMAGE_TAG);
        }

        double originalDamage;
        if (data.contains(EnemyScalingHandler.ORIGINAL_DAMAGE_TAG)) {
            originalDamage = data.getDouble(EnemyScalingHandler.ORIGINAL_DAMAGE_TAG);
        } else {
            var damageAttr = boss.getAttribute(Attributes.ATTACK_DAMAGE);
            originalDamage = (damageAttr != null) ? damageAttr.getBaseValue() : 1.0;
        }
        // 多难度模组加固（BUG-20261129）：非法候选原始值不入库，由调用方重试
        if (!Double.isNaN(originalDamage) && !Double.isInfinite(originalDamage) && originalDamage >= 0) {
            data.putDouble(BOSS_ORIGINAL_DAMAGE_TAG, originalDamage);
        }
        return originalDamage;
    }

    /**
     * 应用生命值倍率
     *
     * 修复血条比例失衡（Champions 等词条模组兼容）：
     * 使用 getValue()（基础值 + 第三方模组 permanent modifier）设置当前血量。
     * 此前 setHealth((float) newMaxHealth) 不含 modifier —— Champions 2.10.1.2
     * 会通过 MULTIPLY_TOTAL modifier（数据包 modifier_setting，0.35×等级）放大
     * 最大生命值，而血量只有基础值，血条比例 = 1/(1+modifier)，
     * 末影龙等高等级词条 Boss 的血条会 <10%
     *
     * @param boss                    Boss实体
     * @param originalHealth          原始基础生命值
     * @param existingScaleMultiplier 已应用的自适应缩放倍率
     */
    private void applyHealthBuff(LivingEntity boss, double originalHealth, double existingScaleMultiplier) {
        double healthMultiplier = Config.BOSS_HEALTH_MULTIPLIER.get();
        double newMaxHealth = originalHealth * existingScaleMultiplier * healthMultiplier;
        var healthAttr = boss.getAttribute(Attributes.MAX_HEALTH);
        if (healthAttr != null) {
            healthAttr.setBaseValue(newMaxHealth);
            boss.setHealth((float) healthAttr.getValue());
        }
    }

    /**
     * 应用伤害倍率
     *
     * @param boss                    Boss实体
     * @param originalDamage          原始基础伤害值
     * @param existingScaleMultiplier 已应用的自适应缩放倍率
     */
    private void applyDamageBuff(LivingEntity boss, double originalDamage, double existingScaleMultiplier) {
        double damageMultiplier = Config.BOSS_DAMAGE_MULTIPLIER.get();
        AttributeInstance damageAttr = boss.getAttribute(Attributes.ATTACK_DAMAGE);
        if (damageAttr != null) {
            double newDamage = originalDamage * existingScaleMultiplier * damageMultiplier;
            damageAttr.setBaseValue(newDamage);
        }
    }
}
