package com.adaptive_nemesis.adaptive_nemesismod.enemy;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.adaptive_nemesis.adaptive_nemesismod.AdaptiveNemesisMod;
import com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog;
import com.adaptive_nemesis.adaptive_nemesismod.Config;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;

/**
 * 难度影响怪物装备/附魔系统
 *
 * 基于当前难度倍率，提高怪物携带装备和附魔的概率与等级。
 * 难度越高，怪物装备越好、附魔等级越高。
 *
 * @author Adaptive Nemesis Team
 * @version 1.0.0
 */
public class EnchantmentScalingHandler {

    private static EnchantmentScalingHandler INSTANCE;

    private final Random random = new Random();

    /**
     * 延迟加载的装备数据（避免在无 Minecraft 运行时触发类加载）
     */
    private Item[][] armorByTier;
    private Item[][] weaponsByTier;

    /**
     * 模组装备与附魔候选缓存 - 在首次需要时构建，避免每次生成扫描整个注册表
     */
    private Map<EquipmentSlot, List<Item>> modEquipmentCache;
    private List<Item> modMainHandWeaponsCache;
    private List<Item> modShieldsCache;
    private List<Item> modOffHandWeaponsCache;
    private List<Holder.Reference<Enchantment>> modEnchantmentCache;
    private boolean cachesBuilt = false;

    /**
     * 禁用部位缓存 - 每次配置变更时刷新
     */
    private final Set<EquipmentSlot> disabledSlots = new HashSet<>();
    private String lastDisabledSlotsHash = "";

    /**
     * 装备黑名单正则缓存 - 每次配置变更时刷新
     */
    private final List<Pattern> equipmentBlacklistPatterns = new ArrayList<>();
    private String lastEquipmentBlacklistHash = "";

    private Item[][] getArmorByTier() {
        if (armorByTier == null) {
            armorByTier = new Item[][] {
                { Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS },
                { Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS },
                { Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS },
                { Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS },
                { Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS }
            };
        }
        return armorByTier;
    }

    private Item[][] getWeaponsByTier() {
        if (weaponsByTier == null) {
            weaponsByTier = new Item[][] {
                { Items.STONE_SWORD, Items.STONE_AXE, Items.GOLDEN_SWORD, Items.GOLDEN_AXE },
                { Items.IRON_SWORD, Items.IRON_AXE },
                { Items.IRON_SWORD, Items.IRON_AXE },
                { Items.DIAMOND_SWORD, Items.DIAMOND_AXE },
                { Items.NETHERITE_SWORD, Items.NETHERITE_AXE }
            };
        }
        return weaponsByTier;
    }

    /**
     * 构建模组装备与附魔候选缓存
     *
     * 仅在服务端首次需要时执行一次（cachesBuilt 快速路径），
     * 避免每次实体生成都扫描整个注册表；缓存失效重建仅由
     * {@link #resetCaches()}（服务器关闭时调用）负责，防止重启后
     * 继续使用失效的 Holder 引用。
     *
     * @param level 服务端世界，用于获取注册表访问器
     */
    private synchronized void buildCaches(ServerLevel level) {
        // 快速路径：缓存已构建时直接返回，避免二次生成时全量扫描注册表
        if (cachesBuilt) {
            return;
        }

        Registry<Item> itemRegistry = level.registryAccess().registryOrThrow(Registries.ITEM);
        Registry<Enchantment> enchantmentRegistry = level.registryAccess().registryOrThrow(Registries.ENCHANTMENT);

        initCacheContainers();
        buildEquipmentCache(itemRegistry);
        buildEnchantmentCache(enchantmentRegistry);

        cachesBuilt = true;

        if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
            logCachesBuilt();
        }
    }

    /**
     * 初始化各缓存容器为空集合
     */
    private void initCacheContainers() {
        modEquipmentCache = new EnumMap<>(EquipmentSlot.class);
        modEquipmentCache.put(EquipmentSlot.HEAD, new ArrayList<>());
        modEquipmentCache.put(EquipmentSlot.CHEST, new ArrayList<>());
        modEquipmentCache.put(EquipmentSlot.LEGS, new ArrayList<>());
        modEquipmentCache.put(EquipmentSlot.FEET, new ArrayList<>());

        modMainHandWeaponsCache = new ArrayList<>();
        modShieldsCache = new ArrayList<>();
        modOffHandWeaponsCache = new ArrayList<>();
    }

    /**
     * 扫描物品注册表，收集模组装备（护甲、武器、盾牌）候选
     *
     * @param itemRegistry 物品注册表
     */
    private void buildEquipmentCache(Registry<Item> itemRegistry) {
        TagKey<Item> shieldTag = TagKey.create(Registries.ITEM, ResourceLocation.withDefaultNamespace("shields"));

        for (Item item : itemRegistry) {
            if (isVanillaItem(item) || !isValidEquipmentItem(item) || isEquipmentBlacklisted(item)) {
                continue;
            }

            Holder<Item> holder = item.builtInRegistryHolder();
            if (holder.is(ItemTags.HEAD_ARMOR)) modEquipmentCache.get(EquipmentSlot.HEAD).add(item);
            if (holder.is(ItemTags.CHEST_ARMOR)) modEquipmentCache.get(EquipmentSlot.CHEST).add(item);
            if (holder.is(ItemTags.LEG_ARMOR)) modEquipmentCache.get(EquipmentSlot.LEGS).add(item);
            if (holder.is(ItemTags.FOOT_ARMOR)) modEquipmentCache.get(EquipmentSlot.FEET).add(item);
            if (holder.is(ItemTags.SWORDS) || holder.is(ItemTags.AXES)) {
                modMainHandWeaponsCache.add(item);
                modOffHandWeaponsCache.add(item);
            }
            if (holder.is(shieldTag)) {
                modShieldsCache.add(item);
            }
        }
    }

    /**
     * 扫描附魔注册表，收集模组附魔候选（过滤危险附魔）
     *
     * @param enchantmentRegistry 附魔注册表
     */
    private void buildEnchantmentCache(Registry<Enchantment> enchantmentRegistry) {
        modEnchantmentCache = new ArrayList<>();
        for (Enchantment enchant : enchantmentRegistry) {
            ResourceKey<Enchantment> key = enchantmentRegistry.getResourceKey(enchant).orElse(null);
            if (key == null) continue;
            Holder.Reference<Enchantment> enchantHolder = enchantmentRegistry.getHolder(key).orElse(null);
            if (enchantHolder == null) continue;
            if (isDangerousEnchantment(enchantHolder)) continue;
            modEnchantmentCache.add(enchantHolder);
        }
    }

    /**
     * 输出缓存构建结果调试日志
     */
    private void logCachesBuilt() {
        AdaptiveNemesisMod.LOGGER.debug(
            "EnchantmentScalingHandler 缓存已构建: 护甲={}, 主手武器={}, 盾牌={}, 副手武器={}, 附魔={}",
            modEquipmentCache.values().stream().mapToInt(List::size).sum(),
            modMainHandWeaponsCache.size(),
            modShieldsCache.size(),
            modOffHandWeaponsCache.size(),
            modEnchantmentCache.size()
        );
    }
    /**
     * 武器类核心附魔候选（主手/副手）
     * 不含效率（EFFICIENCY）：效率只对挖掘工具生效，剑上效率无意义
     */
    @SuppressWarnings("unchecked")
    private static final ResourceKey<Enchantment>[] WEAPON_ENCHANTMENTS = new ResourceKey[] {
        Enchantments.SHARPNESS,
        Enchantments.SMITE,
        Enchantments.BANE_OF_ARTHROPODS,
        Enchantments.FIRE_ASPECT,
        Enchantments.KNOCKBACK,
        Enchantments.LOOTING,
        Enchantments.SWEEPING_EDGE,
        Enchantments.UNBREAKING
    };

    /**
     * 护甲类核心附魔候选（四甲位通用）
     * 不含呼吸/水下速掘/深海探索者/摔落缓冲：这些附魔仅对单一槽位生效，
     * 通用候选表只保留全甲位适用项；单槽位适用性由应用前的 canEnchant 校验兜底
     */
    @SuppressWarnings("unchecked")
    private static final ResourceKey<Enchantment>[] ARMOR_ENCHANTMENTS = new ResourceKey[] {
        Enchantments.PROTECTION,
        Enchantments.FIRE_PROTECTION,
        Enchantments.BLAST_PROTECTION,
        Enchantments.PROJECTILE_PROTECTION,
        Enchantments.THORNS,
        Enchantments.UNBREAKING
    };

    @SuppressWarnings("unchecked")
    private static final ResourceKey<Enchantment>[] BOW_ENCHANTMENTS = new ResourceKey[] {
        Enchantments.POWER,
        Enchantments.PUNCH,
        Enchantments.FLAME,
        Enchantments.INFINITY,
        Enchantments.UNBREAKING
    };

    private EnchantmentScalingHandler() {}

    public static synchronized EnchantmentScalingHandler getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new EnchantmentScalingHandler();
        }
        return INSTANCE;
    }

    /**
     * 重置所有缓存，用于服务器重启时清除可能失效的 Holder 引用
     * 这是修复"小退后第二次进存档连接中断"的关键方法
     */
    public static synchronized void resetCaches() {
        if (INSTANCE != null) {
            INSTANCE.cachesBuilt = false;
            INSTANCE.modEquipmentCache = null;
            INSTANCE.modMainHandWeaponsCache = null;
            INSTANCE.modShieldsCache = null;
            INSTANCE.modOffHandWeaponsCache = null;
            INSTANCE.modEnchantmentCache = null;
            AdaptiveNemesisMod.LOGGER.debug("EnchantmentScalingHandler 缓存已重置");
        }
    }

    /**
     * 怪物生成事件 - 应用装备/附魔强化
     */
    @SubscribeEvent
    public void onFinalizeSpawn(FinalizeSpawnEvent event) {
        if (!Config.ENABLE_ENCHANTMENT_SCALING.get()) {
            return;
        }

        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide()) {
            return;
        }

        if (!(entity instanceof Mob mob)) {
            return;
        }

        // 检查黑名单 - 被ban的实体跳过装备/附魔缩放
        if (EntityFilterHelper.getInstance().isBlocked(mob)) {
            return;
        }

        if (!(mob instanceof Enemy)) {
            return;
        }

        if (!(entity.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        // 获取当前难度倍率
        double difficultyMultiplier = getDifficultyMultiplier(mob);
        if (difficultyMultiplier <= 1.0) {
            return;
        }

        // 应用装备强化
        applyEquipmentScaling(mob, difficultyMultiplier, serverLevel);
    }

    /**
     * 获取当前难度倍率
     *
     * 统一复用 {@link EnemyScalingHandler#calculateDifficultyMultiplier(Mob)} 的同源倍率：
     * 与敌人属性缩放共享玩家强度评估、浮动层、缓动层、世界阶段加成、
     * 硬上限与配置上限以及玩家空间索引，避免装备难度与属性难度公式脱节。
     *
     * 注意：此方法在 FinalizeSpawnEvent 中调用，实体所在区块可能尚未完全生成，
     * EnemyScalingHandler 内部使用玩家空间索引 + 距离检查，不触发新的区块加载。
     *
     * @param mob 目标怪物
     * @return 难度倍率（与敌人属性缩放同源，下限 1.0）
     */
    private double getDifficultyMultiplier(Mob mob) {
        return EnemyScalingHandler.getInstance().calculateDifficultyMultiplier(mob);
    }

    /**
     * 应用装备强化
     *
     * 本方法仅负责流程编排：概率计算、槽位遍历、掉落禁用与状态验证
     * 分别拆分到各子方法中。
     *
     * @param mob 目标怪物
     * @param difficultyMultiplier 难度倍率
     * @param serverLevel 服务端世界
     */
    public void applyEquipmentScaling(Mob mob, double difficultyMultiplier, ServerLevel serverLevel) {
        float enchantChance = calculateEnchantChance(difficultyMultiplier);
        int enchantLevel = calculateEnchantLevel(difficultyMultiplier);

        // 判断该生物是否能使用装备（手持物品+盔甲）
        // 只有僵尸类、骷髅类这类有手的人形敌对生物才配发装备，
        // 苦力怕、蜘蛛、史莱姆等非人形生物不生成任何装备
        boolean canEquipGear = isHumanoidMob(mob);

        for (EquipmentSlot slot : EquipmentSlot.values()) {
            scaleEquipmentSlot(mob, slot, canEquipGear, difficultyMultiplier, enchantChance, enchantLevel, serverLevel);
        }

        applyDropChanceOverride(mob);
        validateMobState(mob);
    }

    /**
     * 处理单个装备槽位的生成与附魔
     *
     * @param mob 目标怪物
     * @param slot 装备槽位
     * @param canEquipGear 该生物是否可配发装备（人形判定）
     * @param difficultyMultiplier 难度倍率
     * @param enchantChance 附魔概率
     * @param enchantLevel 附魔等级上限
     * @param serverLevel 服务端世界
     */
    private void scaleEquipmentSlot(
        Mob mob,
        EquipmentSlot slot,
        boolean canEquipGear,
        double difficultyMultiplier,
        float enchantChance,
        int enchantLevel,
        ServerLevel serverLevel
    ) {
        boolean isArmor = slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR;
        boolean isHand = slot == EquipmentSlot.MAINHAND || slot == EquipmentSlot.OFFHAND;
        if (!isArmor && !isHand) {
            return;
        }

        // 配置禁用的部位直接跳过
        if (isSlotDisabled(slot)) {
            return;
        }

        // 非人形生物不生成任何装备（武器、盾牌、盔甲全跳过）
        if (!canEquipGear) {
            return;
        }

        ItemStack stack = mob.getItemBySlot(slot);
        if (stack.isEmpty()) {
            // 有一定概率为怪物生成装备（如果原本没有）
            if (shouldGrantEquipment(difficultyMultiplier, slot)) {
                stack = createEquipmentForSlot(mob, slot, difficultyMultiplier, serverLevel);
                if (!stack.isEmpty()) {
                    mob.setItemSlot(slot, stack);
                }
            }
        }

        // 为所有装备（自然生成或新创建）添加附魔
        if (!stack.isEmpty() && random.nextFloat() < enchantChance) {
            applyEnchantments(stack, slot, enchantLevel, serverLevel);
        }
    }

    /**
     * 应用掉落概率覆盖：配置禁用装备掉落时将所有槽位掉落概率归零
     *
     * @param mob 目标怪物
     */
    private void applyDropChanceOverride(Mob mob) {
        if (Config.DISABLE_EQUIPMENT_DROP.get()) {
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                mob.setDropChance(slot, 0.0F);
            }
        }
    }

    /**
     * 计算附魔概率 - 纯计算版本，可测试
     *
     * 使用历史默认上限 0.95（现运行时上限由配置项
     * {@code enchantmentChanceCap} 控制，见四参重载）。
     * 保留三参签名以维持既有单元测试与调用兼容。
     *
     * @param difficultyMultiplier 难度倍率
     * @param baseChance 基础概率
     * @param chancePerDifficulty 每单位难度的概率增量
     * @return 最终附魔概率（上限0.95）
     */
    static float calculateEnchantChance(double difficultyMultiplier, float baseChance, float chancePerDifficulty) {
        return calculateEnchantChance(difficultyMultiplier, baseChance, chancePerDifficulty, 0.95f);
    }

    /**
     * 计算附魔概率 - 纯计算版本（带可配置上限），可测试
     *
     * @param difficultyMultiplier 难度倍率
     * @param baseChance 基础概率
     * @param chancePerDifficulty 每单位难度的概率增量
     * @param maxChance 概率上限
     * @return 最终附魔概率（不低于 0，不超过 maxChance）
     */
    static float calculateEnchantChance(double difficultyMultiplier, float baseChance, float chancePerDifficulty, float maxChance) {
        float additionalChance = (float) ((difficultyMultiplier - 1.0) * chancePerDifficulty);
        return Math.max(0f, Math.min(baseChance + additionalChance, maxChance));
    }

    /**
     * 计算附魔概率（包装方法 - 从Config读取参数，含概率上限配置）
     */
    private float calculateEnchantChance(double difficultyMultiplier) {
        return calculateEnchantChance(
            difficultyMultiplier,
            Config.ENCHANTMENT_CHANCE_BASE.get().floatValue(),
            Config.ENCHANTMENT_CHANCE_PER_DIFFICULTY.get().floatValue(),
            Config.ENCHANTMENT_CHANCE_CAP.get().floatValue()
        );
    }

    /**
     * 计算附魔等级 - 纯计算版本，可测试
     *
     * @param difficultyMultiplier 难度倍率
     * @param levelPerDifficulty 每单位难度的等级增量
     * @param maxLevel 最高等级上限
     * @return 最终附魔等级
     */
    static int calculateEnchantLevel(double difficultyMultiplier, double levelPerDifficulty, int maxLevel) {
        int additionalLevel = (int) Math.floor((difficultyMultiplier - 1.0) * levelPerDifficulty);
        return Math.max(1, Math.min(1 + additionalLevel, maxLevel));
    }

    /**
     * 计算附魔等级（包装方法 - 从Config读取参数）
     */
    private int calculateEnchantLevel(double difficultyMultiplier) {
        return calculateEnchantLevel(
            difficultyMultiplier,
            Config.ENCHANTMENT_LEVEL_PER_DIFFICULTY.get(),
            Config.ENCHANTMENT_MAX_LEVEL.get()
        );
    }

    /**
     * 判断是否应该给怪物生成装备 - 纯计算版本，可测试
     *
     * @param difficultyMultiplier 难度倍率
     * @param isMainhand 是否为主手槽
     * @return 生成装备的概率
     */
    static float shouldGrantEquipmentChance(double difficultyMultiplier, boolean isMainhand, float baseChance, float chancePerDifficulty) {
        float additionalChance = (float) ((difficultyMultiplier - 1.0) * chancePerDifficulty);
        float totalChance = baseChance + additionalChance;
        if (isMainhand) {
            totalChance *= 2.0f;
        }
        return Math.min(totalChance, 1.0f);
    }

    /**
     * 判断是否应该给怪物生成装备（从Config读取参数）
     */
    private boolean shouldGrantEquipment(double difficultyMultiplier, EquipmentSlot slot) {
        float baseChance = Config.EQUIPMENT_BASE_CHANCE.get().floatValue();
        float chancePerDifficulty = Config.EQUIPMENT_CHANCE_PER_DIFFICULTY.get().floatValue();
        float totalChance = shouldGrantEquipmentChance(difficultyMultiplier, slot == EquipmentSlot.MAINHAND, baseChance, chancePerDifficulty);
        return random.nextFloat() < totalChance;
    }

    /**
     * 根据难度获取装备品质等级
     *
     * @param difficultyMultiplier 难度倍率
     * @return 装备品质等级 (0=皮革, 1=锁链, 2=铁, 3=钻石, 4=下界合金)
     */
    private int getEquipmentTier(double difficultyMultiplier) {
        int baseTier;
        if (difficultyMultiplier >= 6.0) baseTier = 4; // 下界合金
        else if (difficultyMultiplier >= 4.0) baseTier = 3;  // 钻石
        else if (difficultyMultiplier >= 2.5) baseTier = 2;  // 铁
        else if (difficultyMultiplier >= 1.5) baseTier = 1;  // 锁链
        else baseTier = 0; // 皮革

        // 根据配置的概率获得高一档品质的装备
        float upgradeChance = Config.EQUIPMENT_TIER_UPGRADE_CHANCE.get().floatValue();
        if (baseTier < 4 && random.nextFloat() < upgradeChance) {
            baseTier++;
        }

        return baseTier;
    }

    /**
     * 为指定槽位创建装备
     * 根据难度倍率自动选择装备品质
     * 有概率使用其他模组的装备替代原版装备
     *
     * @param mob 目标怪物
     * @param slot 装备槽位
     * @param difficultyMultiplier 难度倍率
     * @param serverLevel 服务端世界
     * @return 创建的装备物品
     */
    private ItemStack createEquipmentForSlot(Mob mob, EquipmentSlot slot, double difficultyMultiplier, ServerLevel serverLevel) {
        int tier = getEquipmentTier(difficultyMultiplier);
        double damageCap = getDynamicDamageCap(difficultyMultiplier);

        ItemStack vanillaStack = switch (slot) {
            case MAINHAND -> createSafeWeapon(tier, damageCap);
            case OFFHAND -> random.nextBoolean() && !isEquipmentBlacklisted(Items.SHIELD) ? new ItemStack(Items.SHIELD) : ItemStack.EMPTY;
            case HEAD -> createVanillaArmor(tier, 0);
            case CHEST -> createVanillaArmor(tier, 1);
            case LEGS -> createVanillaArmor(tier, 2);
            case FEET -> createVanillaArmor(tier, 3);
            default -> ItemStack.EMPTY;
        };

        // 尝试用其他模组的装备替换原版装备
        if (!vanillaStack.isEmpty()) {
            ItemStack modStack = tryGetModEquipment(serverLevel, slot, difficultyMultiplier, damageCap);
            if (!modStack.isEmpty()) {
                return modStack;
            }
        }

        return vanillaStack;
    }

    /**
     * 尝试从其他模组获取装备
     * 通过扫描物品标签注册表，找到其他模组添加的装备
     * 主手武器会检查动态伤害上限，超模武器被过滤掉
     *
     * @param level 服务端世界
     * @param slot 装备槽位
     * @param difficultyMultiplier 当前难度倍率
     * @param damageCap 动态武器伤害上限
     * @return 模组装备，如果没有合适的则返回空
     */
    private ItemStack tryGetModEquipment(ServerLevel level, EquipmentSlot slot, double difficultyMultiplier, double damageCap) {
        float modChance = Config.EQUIPMENT_MOD_COMPAT_CHANCE.get().floatValue();
        if (random.nextFloat() >= modChance) {
            return ItemStack.EMPTY;
        }

        buildCaches(level);

        List<Item> modItems = new ArrayList<>();

        if (slot == EquipmentSlot.HEAD || slot == EquipmentSlot.CHEST
            || slot == EquipmentSlot.LEGS || slot == EquipmentSlot.FEET) {
            // 护甲：直接使用预缓存的候选列表
            for (Item item : modEquipmentCache.getOrDefault(slot, List.of())) {
                if (!isEquipmentBlacklisted(item)) {
                    modItems.add(item);
                }
            }
        } else if (slot == EquipmentSlot.MAINHAND) {
            // 主手：从缓存的模组武器中按动态伤害上限过滤
            for (Item item : modMainHandWeaponsCache) {
                ItemStack testStack = new ItemStack(item);
                double weaponDamage = getWeaponDamage(testStack);
                if (weaponDamage <= damageCap && !isEquipmentBlacklisted(item)) {
                    modItems.add(item);
                } else if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                    AdaptiveNemesisMod.LOGGER.debug(
                        "过滤超模/黑名单武器: {} (伤害={}, 上限={})",
                        BuiltInRegistries.ITEM.getKey(item),
                        String.format("%.1f", weaponDamage),
                        String.format("%.1f", damageCap)
                    );
                }
            }
        } else if (slot == EquipmentSlot.OFFHAND) {
            // 副手：优先使用缓存的模组盾牌，没有则退而求其次使用单手武器
            for (Item item : modShieldsCache) {
                if (!isEquipmentBlacklisted(item)) {
                    modItems.add(item);
                }
            }
            if (modItems.isEmpty()) {
                for (Item item : modOffHandWeaponsCache) {
                    if (!isEquipmentBlacklisted(item)) {
                        modItems.add(item);
                    }
                }
            }
        }

        if (modItems.isEmpty()) {
            return ItemStack.EMPTY;
        }

        return new ItemStack(modItems.get(random.nextInt(modItems.size())));
    }

    /**
     * 判断物品是否为原版物品
     * 通过检查注册命名空间来区分模组物品和原版物品
     *
     * @param item 检查的物品
     * @return 如果是原版物品返回true
     */
    private boolean isVanillaItem(Item item) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        return id != null && id.getNamespace().equals("minecraft");
    }

    /**
     * 判断指定装备部位是否被配置禁用
     *
     * 支持别名：
     * - hand = mainhand + offhand
     * - armor = head + chest + legs + feet
     *
     * @param slot 装备部位
     * @return 如果该部位被禁用返回 true
     */
    private boolean isSlotDisabled(EquipmentSlot slot) {
        String raw = Config.DISABLED_EQUIPMENT_SLOTS.get();
        if (raw == null) {
            raw = "";
        }
        raw = raw.trim();

        // 配置未变化时使用缓存
        if (!lastDisabledSlotsHash.equals(raw)) {
            refreshDisabledSlots(raw);
        }

        return disabledSlots.contains(slot);
    }

    /**
     * 解析禁用部位配置并刷新缓存
     *
     * @param raw 已 trim 的原始配置串
     */
    private void refreshDisabledSlots(String raw) {
        lastDisabledSlotsHash = raw;
        disabledSlots.clear();

        if (!raw.isEmpty()) {
            String[] parts = raw.split(",");
            for (String part : parts) {
                String token = part.trim().toLowerCase();
                if (token.isEmpty()) {
                    continue;
                }
                switch (token) {
                    case "hand" -> {
                        disabledSlots.add(EquipmentSlot.MAINHAND);
                        disabledSlots.add(EquipmentSlot.OFFHAND);
                    }
                    case "armor" -> {
                        disabledSlots.add(EquipmentSlot.HEAD);
                        disabledSlots.add(EquipmentSlot.CHEST);
                        disabledSlots.add(EquipmentSlot.LEGS);
                        disabledSlots.add(EquipmentSlot.FEET);
                    }
                    default -> {
                        EquipmentSlot parsed = parseSlot(token);
                        if (parsed != null) {
                            disabledSlots.add(parsed);
                        } else if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                            AdaptiveNemesisMod.LOGGER.warn(
                                "未知的禁用装备部位: '{}'，有效值: mainhand, offhand, head, chest, legs, feet, hand, armor",
                                part.trim()
                            );
                        }
                    }
                }
            }
        }

        if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING) && !disabledSlots.isEmpty()) {
            AdaptiveNemesisMod.LOGGER.debug(
                "禁用的装备部位已加载: {} (原始配置='{}')",
                disabledSlots, raw
            );
        }
    }

    /**
     * 解析装备部位名称
     *
     * @param token 部位名称（小写）
     * @return 对应的 EquipmentSlot，无法识别时返回 null
     */
    private EquipmentSlot parseSlot(String token) {
        return switch (token) {
            case "mainhand" -> EquipmentSlot.MAINHAND;
            case "offhand" -> EquipmentSlot.OFFHAND;
            case "head" -> EquipmentSlot.HEAD;
            case "chest" -> EquipmentSlot.CHEST;
            case "legs" -> EquipmentSlot.LEGS;
            case "feet" -> EquipmentSlot.FEET;
            default -> null;
        };
    }

    /**
     * 判断物品是否在装备黑名单中
     *
     * 支持 * 通配符匹配（如 minecraft:diamond_sword, modid:weapon_*）。
     * 使用正则编译缓存，配置变化时自动重新解析。
     *
     * @param item 待检查的物品
     * @return 如果物品在黑名单中返回 true
     */
    private boolean isEquipmentBlacklisted(Item item) {
        String raw = Config.EQUIPMENT_BLACKLIST.get();
        if (raw == null) {
            raw = "";
        }
        raw = raw.trim();

        // 配置未变化时使用缓存
        if (!lastEquipmentBlacklistHash.equals(raw)) {
            refreshEquipmentBlacklistPatterns(raw);
        }

        if (equipmentBlacklistPatterns.isEmpty()) {
            return false;
        }

        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        if (id == null) {
            return false;
        }
        String itemId = id.toString();

        for (Pattern pattern : equipmentBlacklistPatterns) {
            if (pattern.matcher(itemId).matches()) {
                if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                    AdaptiveNemesisMod.LOGGER.debug(
                        "黑名单过滤装备: {}",
                        itemId
                    );
                }
                return true;
            }
        }

        return false;
    }

    /**
     * 解析装备黑名单配置并刷新正则缓存
     *
     * @param raw 已 trim 的原始配置串
     */
    private void refreshEquipmentBlacklistPatterns(String raw) {
        lastEquipmentBlacklistHash = raw;
        equipmentBlacklistPatterns.clear();

        if (!raw.isEmpty()) {
            String[] parts = raw.split(",");
            for (String part : parts) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                try {
                    // 将通配符 * 转换为正则 .*
                    String regex = "\\Q" + trimmed.replace("*", "\\E.*\\Q") + "\\E";
                    equipmentBlacklistPatterns.add(Pattern.compile(regex));
                } catch (PatternSyntaxException e) {
                    AdaptiveNemesisMod.LOGGER.warn(
                        "装备黑名单条目解析失败: '{}', 原因: {}",
                        trimmed, e.getMessage()
                    );
                }
            }
        }

        if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING) && !equipmentBlacklistPatterns.isEmpty()) {
            AdaptiveNemesisMod.LOGGER.debug(
                "装备黑名单已加载: {} 条规则, 原始配置='{}'",
                equipmentBlacklistPatterns.size(), raw
            );
        }
    }

    /**
     * 应用附魔到装备
     *
     * 先应用原版核心附魔，再尝试应用模组兼容附魔。
     *
     * @param stack 装备物品
     * @param slot 装备槽位
     * @param maxLevel 最高附魔等级
     * @param serverLevel 服务端世界
     */
    private void applyEnchantments(ItemStack stack, EquipmentSlot slot, int maxLevel, ServerLevel serverLevel) {
        applyCoreEnchantments(stack, slot, maxLevel, serverLevel);
        applyModCompatibleEnchantments(stack, serverLevel, maxLevel);
    }

    /**
     * 应用原版核心附魔
     *
     * 应用前对每个候选做三重过滤：
     * 1. 危险附魔过滤（伤害免疫等游戏破坏性效果）；
     * 2. 适用物品校验（附魔必须支持该物品类型，如剑不适用效率类）；
     * 3. 互斥校验（按附墨注册表的 exclusiveSet 语义，如保护系四附魔互斥）。
     *
     * @param stack 装备物品
     * @param slot 装备槽位
     * @param maxLevel 最高附魔等级
     * @param serverLevel 服务端世界
     */
    private void applyCoreEnchantments(ItemStack stack, EquipmentSlot slot, int maxLevel, ServerLevel serverLevel) {
        Registry<Enchantment> enchantmentRegistry = serverLevel.registryAccess()
            .registryOrThrow(Registries.ENCHANTMENT);

        ResourceKey<Enchantment>[] possibleEnchantments = getEnchantmentsForSlot(slot);
        int enchantCount = calculateCoreEnchantmentCount(maxLevel);

        for (int i = 0; i < enchantCount; i++) {
            ResourceKey<Enchantment> enchantKey = possibleEnchantments[random.nextInt(possibleEnchantments.length)];
            Holder.Reference<Enchantment> enchantHolder = enchantmentRegistry.getHolder(enchantKey).orElse(null);
            if (enchantHolder == null) continue;

            // 跳过危险附魔（如伤害免疫等游戏破坏性效果）
            if (isDangerousEnchantment(enchantHolder)) continue;

            // 应用单条核心附魔（含适用性与互斥校验）
            applyOneCoreEnchantment(stack, enchantHolder, enchantKey, maxLevel);
        }
    }

    /**
     * 应用单条核心附魔
     *
     * 执行适用物品校验、互斥校验与 holder 绑定校验后写入附魔。
     *
     * @param stack 装备物品
     * @param enchantHolder 附魔 holder
     * @param enchantKey 附魔注册键（用于日志）
     * @param maxLevel 最高附魔等级
     */
    private void applyOneCoreEnchantment(
        ItemStack stack,
        Holder.Reference<Enchantment> enchantHolder,
        ResourceKey<Enchantment> enchantKey,
        int maxLevel
    ) {
        // 随机附魔等级（1到maxLevel之间）
        int level = random.nextInt(maxLevel) + 1;

        try {
            // 验证 holder 是否有效
            if (!enchantHolder.isBound()) {
                if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                    AdaptiveNemesisMod.LOGGER.debug("核心附魔 holder 未关联, 跳过：{}", enchantKey.location());
                }
                return;
            }

            // 适用物品校验：附魔必须支持当前物品（如效率不适用剑、深海探索者不适用头盔）
            if (!enchantHolder.value().canEnchant(stack)) {
                if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                    AdaptiveNemesisMod.LOGGER.debug("核心附魔 {} 不适用于当前物品, 跳过", enchantKey.location());
                }
                return;
            }

            // 互斥校验：与装备已有附魔不兼容（如保护系互斥）则跳过
            if (!isCompatibleWithExisting(stack, enchantHolder)) {
                if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                    AdaptiveNemesisMod.LOGGER.debug("核心附魔 {} 与已有附魔互斥, 跳过", enchantKey.location());
                }
                return;
            }

            stack.enchant(enchantHolder, level);
        } catch (Exception e) {
            // 附魔冲突或不兼容时静默跳过
            if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                AdaptiveNemesisMod.LOGGER.debug(
                    "核心附魔应用失败：{} (level={}), 原因：{}",
                    enchantKey.location(), level, e.getMessage()
                );
            }
        }
    }

    /**
     * 检查候选附魔与装备已有附魔是否兼容
     *
     * 使用附魔注册表的 exclusiveSet 语义（{@link Enchantment#areCompatible}），
     * 覆盖保护系互斥、锋利/亡灵杀手/节肢杀手互斥等冲突关系。
     * 候选与自身同 ID 时 areCompatible 返回 false，可同时避免同附魔重复写入。
     *
     * @param stack 装备物品
     * @param candidate 候选附魔
     * @return 如果与全部已有附魔兼容返回 true
     */
    private boolean isCompatibleWithExisting(ItemStack stack, Holder<Enchantment> candidate) {
        for (Holder<Enchantment> existing : stack.getEnchantments().keySet()) {
            if (!Enchantment.areCompatible(candidate, existing)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 计算核心附魔数量
     *
     * @param maxLevel 最高附魔等级
     * @return 核心附魔数量（1-3）
     */
    private int calculateCoreEnchantmentCount(int maxLevel) {
        int enchantCount = Math.max(1, (int) Math.floor(maxLevel / 2.0));
        return Math.min(enchantCount, 3);
    }

    /**
     * 应用模组兼容附魔
     *
     * 使用预缓存的模组附魔列表，避免每次生成扫描整个注册表。
     *
     * @param stack 装备物品
     * @param serverLevel 服务端世界
     * @param maxLevel 最高附魔等级
     */
    private void applyModCompatibleEnchantments(ItemStack stack, ServerLevel serverLevel, int maxLevel) {
        buildCaches(serverLevel);

        List<Holder.Reference<Enchantment>> candidates = collectCompatibleEnchantments(stack, serverLevel);
        if (candidates.isEmpty()) {
            return;
        }

        // 额外1-2个模组附魔
        int extraCount = Math.min(1 + random.nextInt(2), candidates.size());
        for (int i = 0; i < extraCount; i++) {
            int index = random.nextInt(candidates.size());
            Holder.Reference<Enchantment> holder = candidates.remove(index);
            int level = 1 + random.nextInt(Math.max(1, maxLevel / 2));
            try {
                // 验证 holder 是否有效
                if (!holder.isBound()) {
                    if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                        AdaptiveNemesisMod.LOGGER.debug("模组附魔 holder 未关联，跳过：{}", holder.key().location());
                    }
                    continue;
                }
                
                stack.enchant(holder, level);
            } catch (Exception e) {
                if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                    AdaptiveNemesisMod.LOGGER.debug(
                        "模组附魔应用失败: {} (level={}), 原因: {}",
                        holder.key().location(), level, e.getMessage()
                    );
                }
            }
        }
    }

    /**
     * 收集与当前物品兼容且不冲突的模组附魔候选
     *
     * @param stack 装备物品
     * @return 可用附魔候选列表
     */
    private List<Holder.Reference<Enchantment>> collectCompatibleEnchantments(ItemStack stack, ServerLevel serverLevel) {
        Registry<Enchantment> enchantmentRegistry = serverLevel.registryAccess()
            .registryOrThrow(Registries.ENCHANTMENT);
        
        // 收集已有附魔用于冲突检查
        // 使用 ResourceLocation 而不是 Enchantment 对象作为 key
        // 因为 Enchantment 没有正确重写 hashCode/equals，且 Holder 可能在网络传输中失去绑定
        Set<ResourceLocation> existingEnchants = new HashSet<>();
        for (Holder<Enchantment> holder : stack.getEnchantments().keySet()) {
            if (holder.isBound()) {
                // 直接从 holder 获取 ResourceKey
                Optional<ResourceKey<Enchantment>> keyOpt = holder.unwrapKey();
                if (keyOpt.isPresent()) {
                    ResourceLocation id = keyOpt.get().location();
                    existingEnchants.add(id);
                }
            }
        }

        List<Holder.Reference<Enchantment>> candidates = new ArrayList<>();
        for (Holder.Reference<Enchantment> holder : modEnchantmentCache) {
            // 检查 holder 是否保持绑定，防止序列化解绑后导致网络编码失败
            if (!holder.isBound()) {
                if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                    AdaptiveNemesisMod.LOGGER.debug("跳过失去绑定的附魔 Holder");
                }
                continue;
            }
            
            try {
                Enchantment enchant = holder.value();
                ResourceLocation enchantId = holder.key().location();
                if (!enchant.canEnchant(stack) || existingEnchants.contains(enchantId)) {
                    continue;
                }
                candidates.add(holder);
            } catch (Exception e) {
                // 跳过有问题的附魔
                if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                    AdaptiveNemesisMod.LOGGER.debug(
                        "模组附魔候选检查失败：{}, 原因：{}",
                        holder.key().location(), e.getMessage()
                    );
                }
            }
        }
        return candidates;
    }

    /**
     * 获取指定装备槽位对应的附魔列表
     */
    @SuppressWarnings("unchecked")
    private ResourceKey<Enchantment>[] getEnchantmentsForSlot(EquipmentSlot slot) {
        return switch (slot) {
            case MAINHAND, OFFHAND -> WEAPON_ENCHANTMENTS;
            case HEAD, CHEST, LEGS, FEET -> ARMOR_ENCHANTMENTS;
            default -> new ResourceKey[0];
        };
    }

    /**
     * 判断生物是否为人形生物（有手能拿武器/穿盔甲）
     *
     * 精准判定规则：
     * - 僵尸系：僵尸、尸壳、溺尸、僵尸村民、僵尸猪灵
     * - 骷髅系：骷髅、流浪者、凋零骷髅、沼骸
     * - 灾厄村民（有手的）：卫道士、掠夺者、唤魔者、幻术师
     * - 猪灵系：猪灵、猪灵蛮兵
     * - 其他非人形生物（蜘蛛、苦力怕、女巫、末影人、幻翼等）均不配发装备
     *
     * @param mob 目标生物
     * @return 如果为人形生物返回 true
     */
    private boolean isHumanoidMob(Mob mob) {
        ResourceLocation entityId = EntityType.getKey(mob.getType());
        if (entityId == null) return false;
        String id = entityId.toString();

        // 僵尸及其变种 - 经典持械单位
        if (id.equals("minecraft:zombie") || id.equals("minecraft:husk") ||
            id.equals("minecraft:drowned") || id.equals("minecraft:zombie_villager") ||
            id.equals("minecraft:zombified_piglin")) {
            return true;
        }

        // 骷髅及其变种 - 弓箭手军团
        if (id.equals("minecraft:skeleton") || id.equals("minecraft:stray") ||
            id.equals("minecraft:wither_skeleton") || id.equals("minecraft:bogged")) {
            return true;
        }

        // 有手的灾厄村民
        if (id.equals("minecraft:vindicator") || id.equals("minecraft:pillager") ||
            id.equals("minecraft:evoker") || id.equals("minecraft:illusioner")) {
            return true;
        }

        // 猪灵系
        if (id.equals("minecraft:piglin") || id.equals("minecraft:piglin_brute")) {
            return true;
        }

        // 其余生物一律不配发装备
        return false;
    }

    /**
     * 初始化
     */
    public void initialize() {
        AdaptiveNemesisMod.LOGGER.info("怪物装备/附魔强化系统已初始化");
    }

    /**
     * 判断给定文本是否含有危险附魔关键词
     * 静态方法，用于不依赖 Minecraft 运行时的单元测试
     *
     * @param text 待检测的文本（如注册名路径、描述文本）
     * @return 如果包含危险关键词返回true
     */
    static boolean isDangerousEnchantmentKey(String text) {
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase();
        return lower.contains("immune") || lower.contains("immunity")
            || lower.contains("invulnerable") || lower.contains("invincible")
            || lower.contains("no_damage") || lower.contains("damage_immunity")
            || lower.contains("免伤") || lower.contains("无敌")
            || lower.contains("免疫") || lower.contains("damage_proof")
            || lower.contains("god") || lower.contains("divine_protection");
    }

    /**
     * 判断附魔是否为危险附魔（如伤害免疫、无敌等游戏破坏性效果）
     * 此类附魔如果被怪物装备上，会导致怪物无法被攻击
     *
     * @param holder 附魔持有者引用
     * @return 如果是危险附魔返回true，应跳过
     */
    private boolean isDangerousEnchantment(Holder.Reference<Enchantment> holder) {
        if (!holder.isBound()) return false;

        // 通过注册名检测（最可靠，不受语言影响）
        ResourceLocation enchantId = holder.key().location();
        String path = enchantId.getPath().toLowerCase();

        if (isDangerousEnchantmentKey(path)) {
            if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                AdaptiveNemesisMod.LOGGER.warn(
                    "跳过危险附魔: {} (来源模组: {})",
                    enchantId, enchantId.getNamespace()
                );
            }
            return true;
        }

        // 检查附魔描述（兜底方案）
        try {
            String descKey = holder.value().description().getString().toLowerCase();
            if (isDangerousEnchantmentKey(descKey)) {
                if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                    AdaptiveNemesisMod.LOGGER.warn(
                        "通过描述跳过危险附魔: {} (desc={})",
                        enchantId, descKey
                    );
                }
                return true;
            }
        } catch (Exception e) {
            // 忽略异常，安全优先
        }

        return false;
    }

    /**
     * 验证模组装备物品的有效性
     * 防止模组中某些被错误打上装备标签的问题物品导致怪物无法被攻击
     *
     * @param item 待验证的物品
     * @return 如果物品安全有效返回true
     */
    private boolean isValidEquipmentItem(Item item) {
        if (item == null || item == Items.AIR) {
            return false;
        }

        // 跳过已知可能产生副作用的特殊物品
        ItemStack testStack = new ItemStack(item);

        // 跳过没有最大堆叠数的特殊物品（通常是不可常规获得的物品）
        if (testStack.getMaxStackSize() <= 0) {
            return false;
        }

        // 跳过屏障、结构空位等调试物品
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        if (id != null) {
            String path = id.getPath().toLowerCase();
            if (path.contains("barrier") || path.contains("structure_void")
                || path.contains("debug") || path.contains("command")
                || path.contains("spawn_egg") || path.contains("monster_egg")) {
                return false;
            }
        }

        return true;
    }

    /**
     * 怪物生成后状态验证
     * 检查怪物是否处于可被攻击的正常状态，修复异常状态。
     * 死亡或未存活的实体直接跳过，禁止把 0 血实体拉满复活。
     *
     * @param mob 待验证的怪物
     */
    private void validateMobState(Mob mob) {
        // 0 血/死亡实体防护：不存活时禁止修复，避免把 0 血实体拉满
        if (!mob.isAlive()) {
            return;
        }

        sanitizeInvulnerableFlag(mob);
        sanitizeHealthAttribute(mob);
        ensureCurrentHealthValid(mob);
    }

    /**
     * 清除实体真正的无敌标志（isInvulnerable/setInvulnerable 操作 Entity.invulnerable 字段）
     *
     * 注意：getPersistentData().getBoolean("Invulnerable") 是模组自定义数据，和实体无敌无关
     *
     * @param mob 待修复的怪物
     */
    private void sanitizeInvulnerableFlag(Mob mob) {
        if (mob.isInvulnerable()) {
            mob.setInvulnerable(false);
            if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                AdaptiveNemesisMod.LOGGER.warn(
                    "修复怪物 {} 的 Invulnerable 标志（由装备生成导致）",
                    mob.getName().getString()
                );
            }
        }
    }

    /**
     * 修复血量上限属性的非法值（NaN/Infinity/低于 1）
     *
     * @param mob 待修复的怪物
     */
    private void sanitizeHealthAttribute(Mob mob) {
        var healthAttr = mob.getAttribute(Attributes.MAX_HEALTH);
        if (healthAttr == null) {
            return;
        }
        double health = healthAttr.getBaseValue();
        if (Double.isNaN(health) || Double.isInfinite(health)) {
            healthAttr.setBaseValue(20.0);
        } else if (health < 1.0) {
            healthAttr.setBaseValue(Math.max(20.0, health));
            if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
                AdaptiveNemesisMod.LOGGER.warn(
                    "修复怪物 {} 的无效 MaxHealth: {}",
                    mob.getName().getString(), health
                );
            }
        }
    }

    /**
     * 确保怪物当前血量有效（NaN/Infinity/非正值时拉满至最大血量）
     *
     * @param mob 待修复的怪物
     */
    private void ensureCurrentHealthValid(Mob mob) {
        float currentHealth = mob.getHealth();
        if (Double.isNaN(currentHealth) || Double.isInfinite(currentHealth) || currentHealth <= 0) {
            mob.setHealth(mob.getMaxHealth());
        }
    }

    // ==================== 武器动态伤害上限 ====================

    /**
     * 获取武器的攻击伤害值
     * 通过物品的 ATTACK_DAMAGE 属性修饰器计算实际伤害
     *
     * @param stack 武器物品
     * @return 武器总伤害（含基础空手伤害1.0）
     */
    private double getWeaponDamage(ItemStack stack) {
        var attrModifiers = stack.getAttributeModifiers();
        for (var entry : attrModifiers.modifiers()) {
            if (entry.attribute().is(Attributes.ATTACK_DAMAGE)) {
                // 1.0 是玩家空手基础伤害，加上武器修饰器得到总伤害
                return 1.0 + entry.modifier().amount();
            }
        }
        return 1.0; // 无伤害修饰器，等于空手伤害
    }

    /**
     * 计算动态武器伤害上限
     * 基于当前难度倍率，玩家越强则上限越高
     *
     * @param difficultyMultiplier 当前难度倍率
     * @return 允许的最大武器伤害值
     */
    private double getDynamicDamageCap(double difficultyMultiplier) {
        double baseCap = Config.WEAPON_DAMAGE_BASE_CAP.get();
        double perDifficulty = Config.WEAPON_DAMAGE_CAP_PER_DIFFICULTY.get();
        double maxCap = Config.WEAPON_DAMAGE_MAX_CAP.get();

        // 动态上限 = 基础值 + (倍率-1) * 每倍率增量，不超过绝对上限
        double cap = baseCap + (difficultyMultiplier - 1.0) * perDifficulty;
        return Math.min(cap, maxCap);
    }

    /**
     * 根据动态伤害上限创建安全的武器
     * 从当前品质等级向下尝试，直到找到伤害不超过上限的武器
     * 如果全都不符合就使用木剑保底
     *
     * @param tier 期望的品质等级
     * @param damageCap 动态伤害上限
     * @return 符合伤害上限的武器
     */
    private ItemStack createSafeWeapon(int tier, double damageCap) {
        for (int t = tier; t >= 0; t--) {
            Item[] weapons = getWeaponsByTier()[t];
            // 随机打乱武器顺序，避免每次都选同一把
            List<Item> shuffled = new ArrayList<>(java.util.Arrays.asList(weapons));
            java.util.Collections.shuffle(shuffled, random);
            for (Item weapon : shuffled) {
                if (isEquipmentBlacklisted(weapon)) {
                    continue;
                }
                ItemStack stack = new ItemStack(weapon);
                if (getWeaponDamage(stack) <= damageCap) {
                    return stack;
                }
            }
        }
        // 保底：木剑（1+4=5点伤害，不会超过任何合理上限），除非木剑也被拉黑
        if (com.adaptive_nemesis.adaptive_nemesismod.util.DebugLog.enabled(DebugLog.Category.SCALING)) {
            AdaptiveNemesisMod.LOGGER.warn(
                "所有品质等级的武器均超过伤害上限，使用木剑保底 (cap={})",
                String.format("%.1f", damageCap)
            );
        }
        return isEquipmentBlacklisted(Items.WOODEN_SWORD) ? ItemStack.EMPTY : new ItemStack(Items.WOODEN_SWORD);
    }

    /**
     * 创建原版护甲
     * 如果指定品质的护甲在黑名单中，则向下寻找更低品质的护甲
     *
     * @param tier 期望的品质等级
     * @param index 护甲类型索引 (0=头盔, 1=胸甲, 2=护腿, 3=靴子)
     * @return 可用的护甲，全部在黑名单时返回空
     */
    private ItemStack createVanillaArmor(int tier, int index) {
        for (int t = tier; t >= 0; t--) {
            Item armor = getArmorByTier()[t][index];
            if (!isEquipmentBlacklisted(armor)) {
                return new ItemStack(armor);
            }
        }
        return ItemStack.EMPTY;
    }
}