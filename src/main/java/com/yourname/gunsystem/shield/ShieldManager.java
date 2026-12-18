package com.yourname.gunsystem.shield;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.util.ItemUtil;
import com.yourname.gunsystem.util.TextUtil;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 战术盾牌管理器。
 *
 * <p>负责盾牌物品的构建与识别、三个使用状态的切换、耐久消耗与修复、
 * 移速修正、后坐力修正与盾击。</p>
 *
 * <h3>设计要点</h3>
 * <ul>
 *   <li><b>盾牌放在副手</b>，主手拿枪——这就是"持盾射击"。</li>
 *   <li><b>减伤由 {@link ShieldListener} 计算</b>，本类只提供数值与耐久扣减，
 *       避免把事件逻辑和状态管理混在一起。</li>
 *   <li><b>移速修正用 {@link AttributeModifier}</b> 而不是缓慢药水效果：
 *       缓慢效果会和"瞄准"的缓慢效果互相覆盖（两边都在 add/remove 同一个
 *       {@code PotionEffectType.SLOW}），用属性修饰符则完全独立。</li>
 *   <li><b>耐久存在 PDC 里</b>，所以盾牌被丢在地上、放进箱子、跨重启都不会丢耐久。</li>
 * </ul>
 *
 * <h3>与 FOV 变焦的关系</h3>
 * <p>变焦（{@link com.yourname.gunsystem.compat.ProtocolZoom}）在计算需要下发的视野参数时，
 * 会读取玩家的 {@code GENERIC_MOVEMENT_SPEED} 属性值。盾牌恰好也在改这个属性，
 * 但两边读到的都是<b>同一个</b>值（服务端改了属性后客户端也会收到同样的属性值），
 * 所以数学上仍然自洽。唯一的衔接点是状态切换时要立刻重发一次变焦参数，
 * 否则会用到切换前的旧值——见 {@link #setState}。</p>
 */
public class ShieldManager {

    /**
     * config.yml 中战术盾牌配方的键名。
     *
     * <p>这个键同时承担两个用途：合成新盾牌，以及修复破损的盾牌
     * （两者材料相同，靠矩阵里那把盾牌"是不是战术盾牌 / 是否满耐久"来区分）。</p>
     */
    public static final String RECIPE_KEY = "tactical_shield";

    /**
     * 移速修饰符的名称。
     *
     * <p>用固定的名字，切换状态或清理时才能精确地只移除我们自己加的那一个，
     * 不会动到其它插件加的移速修饰符。</p>
     */
    private static final String SPEED_MODIFIER_NAME = "gunsystem_shield_slow";

    /** 玩家当前状态；没有记录 = 收盾。 */
    private final Map<UUID, ShieldState> states = new ConcurrentHashMap<>();

    /**
     * 正在执行盾击的玩家。
     *
     * <p>盾击是通过 {@link LivingEntity#damage(double, Entity)} 打的，那会再次触发
     * {@link org.bukkit.event.entity.EntityDamageByEntityEvent}。而 {@link ShieldListener}
     * 又会把"潜行 + 左键打实体"改成盾击——如果不加这个标记，
     * 盾击打出的伤害会被自己的监听器取消掉，导致盾击永远打不出伤害。</p>
     */
    private final java.util.Set<UUID> bashing = ConcurrentHashMap.newKeySet();

    private final GunSystem plugin;

    public ShieldManager(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 物品构建与识别
    // -----------------------------------------------------------------

    /**
     * 创建一个全新的（满耐久）战术盾牌。
     *
     * @return 盾牌物品；配置的材质非法时返回 null
     */
    public ItemStack createShield() {
        return createShield(plugin.getConfigManager().getShieldMaxDurability());
    }

    /**
     * 创建一个指定耐久的战术盾牌。
     *
     * @param durability 耐久（会被夹到 0 ~ 最大值）
     * @return 盾牌物品；配置的材质非法时返回 null
     */
    public ItemStack createShield(int durability) {
        Material material = plugin.getConfigManager().getShieldMaterial();
        if (material == null || material == Material.AIR) {
            return null;
        }
        ItemStack item = new ItemStack(material);
        ItemUtil.markAsShield(item, clampDurability(durability));
        applyDisplay(item);
        return item;
    }

    /**
     * 按 PDC 里的耐久重写盾牌的名称与 Lore。
     *
     * <p>只改展示信息，不会动 PDC 里的耐久值。</p>
     *
     * @param item 盾牌物品（会被就地修改）
     */
    public void applyDisplay(ItemStack item) {
        if (!ItemUtil.isTacticalShield(item)) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }

        int max = plugin.getConfigManager().getShieldMaxDurability();
        int durability = clampDurability(ItemUtil.getShieldDurability(item, max));

        // 盾牌不消耗原版耐久（原版耐久条和我们的 PDC 耐久是两套东西，
        // 同时显示会让人困惑），所以设为 Unbreakable，只用 Lore 展示耐久。
        meta.setUnbreakable(true);
        meta.setCustomModelData(plugin.getConfigManager().getShieldCustomModelData());

        List<String> lore = new ArrayList<>();
        lore.add("&8&m----------------");
        if (durability <= 0) {
            lore.add("&7耐久: &c&l已损毁 &7(&c0&7/&f" + max + "&7)");
        } else {
            lore.add("&7耐久: " + durabilityColor(durability, max)
                    + durability + " &7/ &f" + max);
        }
        lore.add("&8&m----------------");
        lore.add("&7正面减伤 &8(举盾): &b"
                + percent(plugin.getConfigManager().getShieldReduction(ShieldState.RAISED)));
        lore.add("&7正面减伤 &8(架盾): &6"
                + percent(plugin.getConfigManager().getShieldReduction(ShieldState.DEPLOYED)));
        lore.add("&7防护角度: &f"
                + trim(plugin.getConfigManager().getShieldArcDegrees()) + "&7 度扇形");
        lore.add("&7爆炸减伤: &f"
                + percent(plugin.getConfigManager().getShieldExplosionReduction(ShieldState.RAISED))
                + " &8/ &f"
                + percent(plugin.getConfigManager().getShieldExplosionReduction(ShieldState.DEPLOYED)));
        lore.add("&8&m----------------");
        lore.add("&7装备在&f副手&7、主手拿枪时生效");
        lore.add("&7左键 &8» &f举盾 / 架盾 / 收盾");
        lore.add("&7潜行+左键 &8» &f盾击");
        lore.add("&7潜行+右键 &8» &f换弹");
        lore.add("&8&m----------------");

        ItemUtil.applyNameAndLore(meta, plugin.getConfigManager().getShieldDisplayName(), lore);
        item.setItemMeta(meta);
    }

    /**
     * 判断物品是否为战术盾牌。
     *
     * @param item 物品
     * @return 是返回 true
     */
    public boolean isTacticalShield(ItemStack item) {
        return ItemUtil.isTacticalShield(item);
    }

    /**
     * 取玩家副手上的战术盾牌。
     *
     * @param player 玩家
     * @return 盾牌物品；副手不是战术盾牌时返回 null
     */
    public ItemStack getOffHandShield(Player player) {
        if (player == null) {
            return null;
        }
        ItemStack off = player.getInventory().getItemInOffHand();
        return ItemUtil.isTacticalShield(off) ? off : null;
    }

    /**
     * 盾牌是否还能提供防护（耐久 > 0 且功能已启用）。
     *
     * @param shield 盾牌物品
     * @return 可用返回 true
     */
    public boolean isOperational(ItemStack shield) {
        if (!plugin.getConfigManager().isShieldEnabled()) {
            return false;
        }
        if (!ItemUtil.isTacticalShield(shield)) {
            return false;
        }
        return ItemUtil.getShieldDurability(shield, 0) > 0;
    }

    // -----------------------------------------------------------------
    // 状态管理
    // -----------------------------------------------------------------

    /**
     * 读取玩家当前的盾牌状态。
     *
     * @param player 玩家
     * @return 状态；未记录时返回 {@link ShieldState#LOWERED}
     */
    public ShieldState getState(Player player) {
        if (player == null) {
            return ShieldState.LOWERED;
        }
        ShieldState state = states.get(player.getUniqueId());
        return state == null ? ShieldState.LOWERED : state;
    }

    /**
     * 玩家当前是否有"生效中的"盾牌防护。
     *
     * <p>要求三个条件同时成立：功能启用、副手是战术盾牌且耐久 > 0、
     * 状态不是收盾。任何一个不成立都返回 false。</p>
     *
     * @param player 玩家
     * @return 防护生效返回 true
     */
    public boolean isGuarding(Player player) {
        if (player == null) {
            return false;
        }
        ShieldState state = getState(player);
        if (!state.isGuarding()) {
            return false;
        }
        return isOperational(getOffHandShield(player));
    }

    /**
     * 设置玩家状态，并同步所有副作用（移速、瞄准、提示、变焦刷新）。
     *
     * @param player 玩家
     * @param state  新状态
     */
    public void setState(Player player, ShieldState state) {
        if (player == null || state == null) {
            return;
        }
        UUID id = player.getUniqueId();
        ShieldState previous = getState(player);
        if (previous == state) {
            return;
        }
        states.put(id, state);

        // 移速修正
        applySpeedModifier(player, state);

        // 架盾时不能瞄准（架盾本身已经不能移动，站着开镜没有意义，
        // 而且架盾会把移速压到 0，会让 FOV 变焦的数学失去意义）
        if (state == ShieldState.DEPLOYED) {
            plugin.getAimManager().stopAiming(player);
        }

        // 移速属性变了 → 如果正在瞄准，立刻按新属性重算一次变焦
        if (plugin.getAimManager().isAiming(player)) {
            plugin.getAimManager().refreshZoom();
        }

        // 提示 + 音效
        sendActionBar(player, state.getDisplayText());
        Sound sound = plugin.resolveSound(state == ShieldState.LOWERED
                ? plugin.getConfigManager().getShieldLowerSound()
                : plugin.getConfigManager().getShieldRaiseSound());
        if (sound != null) {
            player.playSound(player.getLocation(), sound, 0.7F,
                    state == ShieldState.DEPLOYED ? 0.7F : 1.2F);
        }

        plugin.debug(player.getName()
                + " 盾牌状态 " + previous.getConfigKey() + " → " + state.getConfigKey());
    }

    /**
     * 用左键循环切换状态：收盾 → 举盾 → 架盾 → 收盾。
     *
     * @param player 玩家
     * @param shield 副手的战术盾牌
     */
    public void cycleState(Player player, ItemStack shield) {
        if (player == null) {
            return;
        }
        ShieldState next = getState(player).next();

        // 盾牌已损毁时不允许进入防护状态，提示去修复
        if (next.isGuarding() && !isOperational(shield)) {
            sendActionBar(player, plugin.getRawMessageColored("shield-broken"));
            return;
        }
        setState(player, next);
    }

    /**
     * 副手的盾牌被拿走 / 换掉时调用，把状态强制回到收盾。
     *
     * @param player 玩家
     */
    public void resetIfNoShield(Player player) {
        if (player == null) {
            return;
        }
        if (getOffHandShield(player) == null && getState(player) != ShieldState.LOWERED) {
            setState(player, ShieldState.LOWERED);
        }
    }

    // -----------------------------------------------------------------
    // 移速修正
    // -----------------------------------------------------------------

    /**
     * 按状态给玩家加减速修饰符。
     *
     * <p>用 {@code MULTIPLY_SCALAR_1}（乘法）而不是 {@code ADD_NUMBER}：
     * 乘法不会因为玩家身上有其它加速/减速修饰符而算出负数或异常值。</p>
     *
     * @param player 玩家
     * @param state  当前状态
     */
    private void applySpeedModifier(Player player, ShieldState state) {
        AttributeInstance attribute = player.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (attribute == null) {
            return;
        }
        removeSpeedModifier(attribute);

        double multiplier = plugin.getConfigManager().getShieldSpeedMultiplier(state);
        // 1.0 表示不减速，不添加多余的修饰符
        if (multiplier >= 1.0D) {
            return;
        }
        double amount = multiplier - 1.0D;
        attribute.addModifier(new AttributeModifier(
                SPEED_MODIFIER_NAME, amount, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    /**
     * 移除我们加的移速修饰符（只移除名字匹配的那一个）。
     *
     * @param attribute 移速属性
     */
    private void removeSpeedModifier(AttributeInstance attribute) {
        // 复制一份再遍历：直接在遍历中 removeModifier 可能抛并发修改异常
        for (AttributeModifier modifier : new ArrayList<>(attribute.getModifiers())) {
            if (SPEED_MODIFIER_NAME.equals(modifier.getName())) {
                attribute.removeModifier(modifier);
            }
        }
    }

    // -----------------------------------------------------------------
    // 耐久
    // -----------------------------------------------------------------

    /**
     * 扣除盾牌耐久。
     *
     * @param player   持盾玩家
     * @param absorbed 本次<b>被盾牌挡下</b>的伤害量（不是总伤害）
     * @return 盾牌是否在本 loseDurability 之后损毁
     */
    public boolean loseDurability(Player player, double absorbed) {
        if (player == null || absorbed <= 0.0D) {
            return false;
        }
        ItemStack shield = getOffHandShield(player);
        if (shield == null) {
            return false;
        }
        int loss = (int) Math.ceil(absorbed * plugin.getConfigManager().getShieldLossPerDamage());
        return damageShield(player, shield, loss);
    }

    /**
     * 对盾牌造成指定点数的耐久损失。
     *
     * @param player 持盾玩家
     * @param shield 盾牌物品
     * @param loss   耐久损失
     * @return 是否因本次损失而损毁（耐久归零）
     */
    private boolean damageShield(Player player, ItemStack shield, int loss) {
        if (loss <= 0) {
            return false;
        }
        int current = ItemUtil.getShieldDurability(shield, 0);
        if (current <= 0) {
            return false;
        }
        int updated = Math.max(0, current - loss);
        ItemUtil.setShieldDurability(shield, updated);

        boolean broke = updated == 0;
        boolean destroy = broke
                && "destroy".equalsIgnoreCase(plugin.getConfigManager().getShieldOnBreak());

        if (destroy) {
            // 直接销毁：清空副手并退出防护状态
            player.getInventory().setItemInOffHand(null);
            setState(player, ShieldState.LOWERED);
            playShieldSound(player, "ITEM_SHIELD_BREAK", 1.0F, 0.8F);
            sendActionBar(player, plugin.getRawMessageColored("shield-destroyed"));
            return true;
        }

        // 默认行为：保留破损的盾牌，方便之后修复
        applyDisplay(shield);
        player.getInventory().setItemInOffHand(shield);

        if (broke) {
            // 耐久归零 → 立刻失效，退回收盾状态
            setState(player, ShieldState.LOWERED);
            playShieldSound(player, "ITEM_SHIELD_BREAK", 1.0F, 0.8F);
            sendActionBar(player, plugin.getRawMessageColored("shield-destroyed"));
        } else {
            playShieldSound(player, "ITEM_SHIELD_BLOCK", 0.8F, 1.0F);
        }
        return broke;
    }

    /**
     * 修复盾牌。
     *
     * @param shield 盾牌物品（会被就地修改）
     * @return 是否真的修复了（满耐久时返回 false）
     */
    public boolean repair(ItemStack shield) {
        if (!ItemUtil.isTacticalShield(shield)) {
            return false;
        }
        int max = plugin.getConfigManager().getShieldMaxDurability();
        int current = ItemUtil.getShieldDurability(shield, max);
        if (current >= max) {
            return false;
        }
        int amount = plugin.getConfigManager().getShieldRepairAmount();
        int updated = amount < 0 ? max : Math.min(max, current + amount);
        ItemUtil.setShieldDurability(shield, updated);
        applyDisplay(shield);
        return true;
    }

    // -----------------------------------------------------------------
    // 合成结果
    // -----------------------------------------------------------------

    /**
     * 根据合成矩阵决定战术盾牌配方的产物。
     *
     * <p>同一个配方（默认"盾牌 + 8 钻石"）承担两件事，靠矩阵里那把盾牌区分：</p>
     * <ul>
     *   <li>矩阵里是<b>普通盾牌</b> → 产出一个全新的战术盾牌</li>
     *   <li>矩阵里是<b>已损坏的战术盾牌</b> → 产出修复后的战术盾牌</li>
     *   <li>矩阵里是<b>满耐久的战术盾牌</b> → 返回 null（不产出），
     *       避免玩家白白浪费钻石</li>
     * </ul>
     *
     * @param inventory 合成台物品栏
     * @return 产物；不应产出时返回 null
     */
    public ItemStack resolveCraftResult(CraftingInventory inventory) {
        if (inventory == null) {
            return null;
        }
        for (ItemStack slot : inventory.getMatrix()) {
            if (slot == null || slot.getType() == Material.AIR) {
                continue;
            }
            if (!ItemUtil.isTacticalShield(slot)) {
                continue;
            }
            // 已经是战术盾牌：这是一次"修复"
            int max = plugin.getConfigManager().getShieldMaxDurability();
            int current = ItemUtil.getShieldDurability(slot, max);
            if (current >= max) {
                // 满耐久，不产出，避免浪费材料
                return null;
            }
            ItemStack repaired = createShield(current);
            if (repaired != null) {
                repair(repaired);
            }
            return repaired;
        }
        // 矩阵里没有战术盾牌（只有普通盾牌）→ 这是一次"新造"
        return createShield();
    }

    // -----------------------------------------------------------------
    // 对射击的影响
    // -----------------------------------------------------------------

    /**
     * 判断玩家当前能否开火。
     *
     * <p>三种情况会被拦下：</p>
     * <ul>
     *   <li>架盾状态且配置不允许架盾射击（默认不允许）</li>
     *   <li>配置了"持盾射击"的枪械白名单，而手上的枪不在名单里</li>
     * </ul>
     *
     * @param player 玩家
     * @param gun    手上的枪
     * @return 可以开火返回 true
     */
    public boolean canShoot(Player player, com.yourname.gunsystem.weapon.Gun gun) {
        if (player == null || gun == null) {
            return true;
        }
        ShieldState state = getState(player);
        if (!state.isGuarding()) {
            return true;
        }
        // 副手盾牌已经不可用（被拿走 / 耐久耗尽）时不限制射击
        if (!isOperational(getOffHandShield(player))) {
            return true;
        }

        if (state == ShieldState.DEPLOYED
                && !plugin.getConfigManager().isShieldDeployedAllowShooting()) {
            sendActionBar(player, plugin.getRawMessageColored("shield-no-shooting"));
            return false;
        }

        // 举盾射击的枪械白名单：空列表 = 不限制
        java.util.List<String> allowed = plugin.getConfigManager().getShieldAllowedGuns();
        if (allowed != null && !allowed.isEmpty()
                && !allowed.contains(gun.getType().getConfigKey())) {
            sendActionBar(player, plugin.getRawMessageColored("shield-gun-not-allowed"));
            return false;
        }
        return true;
    }

    /**
     * 按盾牌状态修正后坐力。
     *
     * <p>举盾时盾牌可以抵住枪身，所以后坐力降低；架盾时不能开火，
     * 因此不需要修正。</p>
     *
     * @param player 玩家
     * @param base   基础后坐力（已经过瞄准修正）
     * @return 修正后的后坐力
     */
    public double modifyRecoil(Player player, double base) {
        if (player == null || base <= 0.0D) {
            return base;
        }
        if (getState(player) != ShieldState.RAISED) {
            return base;
        }
        if (!isOperational(getOffHandShield(player))) {
            return base;
        }
        return base * plugin.getConfigManager().getShieldRecoilMultiplier();
    }

    // -----------------------------------------------------------------
    // 盾击
    // -----------------------------------------------------------------

    /**
     * 执行一次盾击：对身前扇形范围内的实体造成伤害并击退。
     *
     * <p>由 <b>潜行 + 左键</b> 触发。冷却用原版物品冷却
     * （{@link org.bukkit.entity.HumanEntity#setCooldown}）实现，
     * 这样玩家能在快捷栏上看到明显的冷却动画。</p>
     *
     * <p>方法执行期间会把自己登记进 {@link #bashing}，让
     * {@link ShieldListener} 放过这次由盾击自己造成的伤害。</p>
     *
     * @param player 玩家
     */
    public void performBash(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (!plugin.getConfigManager().isShieldBashEnabled()) {
            return;
        }
        // 防止重入：盾击打出的伤害会再次触发攻击事件
        if (!bashing.add(player.getUniqueId())) {
            return;
        }
        try {
            performBashInternal(player);
        } finally {
            bashing.remove(player.getUniqueId());
        }
    }

    /**
     * 玩家是否正在执行盾击（用于放过盾击自己造成的伤害）。
     *
     * @param player 玩家
     * @return 正在盾击返回 true
     */
    public boolean isBashing(Player player) {
        return player != null && bashing.contains(player.getUniqueId());
    }

    /**
     * 盾击的实际逻辑，由 {@link #performBash} 在重入保护下调用。
     *
     * @param player 玩家
     */
    private void performBashInternal(Player player) {
        // 只有举盾状态可以盾击（架盾时人已经"钉"在地上，收盾时盾没举起来）
        if (getState(player) != ShieldState.RAISED) {
            sendActionBar(player, plugin.getRawMessageColored("shield-bash-need-raise"));
            return;
        }
        ItemStack shield = getOffHandShield(player);
        if (!isOperational(shield)) {
            sendActionBar(player, plugin.getRawMessageColored("shield-broken"));
            return;
        }

        // 冷却：用盾牌材质的原版冷却显示
        int cooldownTicks = plugin.getConfigManager().getShieldBashCooldownTicks();
        if (cooldownTicks > 0 && player.hasCooldown(shield.getType())) {
            double seconds = player.getCooldown(shield.getType()) / 20.0D;
            sendActionBar(player, plugin.getRawMessageColored("shield-bash-cooldown")
                    .replace("%time%", String.format(java.util.Locale.ROOT, "%.1f", seconds)));
            return;
        }

        double range = plugin.getConfigManager().getShieldBashRange();
        double halfArc = Math.toRadians(plugin.getConfigManager().getShieldBashArcDegrees() / 2.0D);
        Vector facing = horizontalFacing(player);
        Location eye = player.getEyeLocation();

        int hits = 0;
        for (Entity entity : player.getWorld().getNearbyEntities(
                player.getLocation(), range, range, range)) {
            if (entity.equals(player) || !(entity instanceof LivingEntity)) {
                continue;
            }
            // 只打身前的目标
            Vector toTarget = entity.getLocation().toVector()
                    .subtract(player.getLocation().toVector());
            if (toTarget.lengthSquared() < 1.0E-6D) {
                continue;
            }
            if (toTarget.length() > range) {
                continue;
            }
            if (facing.angle(toTarget.clone().setY(0).normalize()) > halfArc) {
                continue;
            }

            LivingEntity target = (LivingEntity) entity;
            target.damage(plugin.getConfigManager().getShieldBashDamage(), player);

            // 击退：水平推开 + 少量上抛
            double knockback = plugin.getConfigManager().getShieldBashKnockback();
            Vector push = toTarget.clone().setY(0).normalize().multiply(knockback);
            push.setY(knockback * 0.4D);
            target.setVelocity(push);

            hits++;
        }

        // 音效与粒子（打不打到人都给反馈）
        playShieldSound(player, plugin.getConfigManager().getShieldBashSound(), 1.0F, 0.9F);
        player.getWorld().spawnParticle(org.bukkit.Particle.SWEEP_ATTACK,
                eye.clone().add(facing.clone().multiply(1.5D)), 1,
                0.0D, 0.0D, 0.0D, 0.0D);

        if (cooldownTicks > 0) {
            player.setCooldown(shield.getType(), cooldownTicks);
        }

        plugin.debug(player.getName() + " 盾击命中 " + hits + " 个目标。");
    }

    // -----------------------------------------------------------------
    // 方向判定
    // -----------------------------------------------------------------

    /**
     * 计算玩家水平朝向的单位向量。
     *
     * <p>把 Y 分量清零，这样抬头/低头不会影响"正面"的判定。
     * 玩家正好垂直看天/看地时退化向量没有意义，此时回退到偏航角计算。</p>
     *
     * @param player 玩家
     * @return 水平朝向单位向量
     */
    public Vector horizontalFacing(Player player) {
        Vector direction = player.getLocation().getDirection().clone();
        direction.setY(0.0D);
        if (direction.lengthSquared() < 1.0E-6D) {
            // 垂直向下/向上看时 direction 的水平分量接近 0，用偏航角兜底
            double yaw = Math.toRadians(player.getLocation().getYaw());
            direction = new Vector(-Math.sin(yaw), 0.0D, Math.cos(yaw));
        }
        return direction.normalize();
    }

    /**
     * 判断伤害来源是否落在玩家的正面防护扇形内。
     *
     * @param player       玩家
     * @param source       伤害来源位置；为 null 时视为正面（无法判断方向时保守放行）
     * @return 在正面扇形内返回 true
     */
    public boolean isFrontal(Player player, Location source) {
        if (source == null) {
            return true;
        }
        Location own = player.getLocation();
        if (source.getWorld() != null && own.getWorld() != null
                && !source.getWorld().equals(own.getWorld())) {
            // 不同世界（理论上不会发生）——保守放行
            return true;
        }
        Vector toSource = source.toVector().subtract(own.toVector());
        toSource.setY(0.0D);
        if (toSource.lengthSquared() < 1.0E-6D) {
            // 来源与自己重合（例如自己脚下的爆炸），视为正面
            return true;
        }
        // Vector#angle 返回的是**弧度**，必须转成角度再和配置比较
        double degrees = Math.toDegrees(horizontalFacing(player).angle(toSource.normalize()));
        return degrees <= (plugin.getConfigManager().getShieldArcDegrees() / 2.0D);
    }

    // -----------------------------------------------------------------
    // 清理
    // -----------------------------------------------------------------

    /**
     * 清理某个玩家的盾牌状态（退出游戏 / 跨世界时调用）。
     *
     * <p><b>必须移除移速修饰符</b>，否则玩家会带着减速一直玩下去。</p>
     *
     * @param player 玩家
     */
    public void clearPlayer(Player player) {
        if (player == null) {
            return;
        }
        states.remove(player.getUniqueId());
        bashing.remove(player.getUniqueId());
        AttributeInstance attribute = player.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (attribute != null) {
            removeSpeedModifier(attribute);
        }
    }

    /**
     * 清理全部状态（插件禁用 / 重载时调用）。
     */
    public void clearAll() {
        for (UUID id : new ArrayList<>(states.keySet())) {
            Player player = plugin.getServer().getPlayer(id);
            if (player != null) {
                AttributeInstance attribute = player.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
                if (attribute != null) {
                    removeSpeedModifier(attribute);
                }
            }
        }
        states.clear();
        bashing.clear();
    }

    // -----------------------------------------------------------------
    // 内部工具
    // -----------------------------------------------------------------

    /**
     * 把耐久夹到合法区间。
     *
     * @param durability 原始耐久
     * @return 夹紧后的耐久
     */
    private int clampDurability(int durability) {
        return Math.max(0, Math.min(durability, plugin.getConfigManager().getShieldMaxDurability()));
    }

    /**
     * 按剩余比例返回耐久数字的颜色代码。
     *
     * @param durability 当前耐久
     * @param max        最大耐久
     * @return 颜色代码
     */
    private static String durabilityColor(int durability, int max) {
        if (max <= 0) {
            return "&f";
        }
        double ratio = (double) durability / (double) max;
        if (ratio > 0.6D) {
            return "&a";
        }
        if (ratio > 0.3D) {
            return "&e";
        }
        return "&c";
    }

    /**
     * 把 0.0~1.0 的减伤比例格式化成百分比文本。
     *
     * @param reduction 减伤比例
     * @return 形如 "60%" 的文本
     */
    private static String percent(double reduction) {
        return Math.round(reduction * 100.0D) + "%";
    }

    /**
     * 去掉浮点数多余的小数位（100.0 → "100"）。
     *
     * @param value 数值
     * @return 文本
     */
    private static String trim(double value) {
        if (value == Math.floor(value) && !Double.isInfinite(value)) {
            return String.valueOf((long) value);
        }
        return String.valueOf(value);
    }

    /**
     * 按名称播放音效（解析失败时静默跳过）。
     *
     * @param player    玩家
     * @param soundName 音效名
     * @param volume    音量
     * @param pitch     音高
     */
    private void playShieldSound(Player player, String soundName, float volume, float pitch) {
        Sound sound = plugin.resolveSound(soundName);
        if (sound != null) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }

    /**
     * 发送 ActionBar 提示（Adventure 版，避免使用已废弃的 String 重载）。
     *
     * @param player 玩家
     * @param text   文本（支持 &amp; 颜色代码）
     */
    private void sendActionBar(Player player, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        player.sendActionBar(TextUtil.toComponent(
                com.yourname.gunsystem.util.MessageUtil.color(text)));
    }

    /** @return 当前处于防护状态的玩家数量（调试用）。 */
    public int getGuardingCount() {
        int count = 0;
        for (ShieldState state : states.values()) {
            if (state.isGuarding()) {
                count++;
            }
        }
        return count;
    }
}
