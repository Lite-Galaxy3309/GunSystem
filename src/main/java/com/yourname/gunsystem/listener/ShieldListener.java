package com.yourname.gunsystem.listener;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.shield.ShieldState;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * 战术盾牌的事件监听器。
 *
 * <p>职责：</p>
 * <ol>
 *   <li><b>按键</b>：左键循环切换 收盾 → 举盾 → 架盾；潜行 + 左键 盾击</li>
 *   <li><b>减伤</b>：按受击方向判断是否落在正面防护扇形内，命中才减免</li>
 *   <li><b>阻止原版举盾</b>：原版举盾是正面 100% 免疫，会完全盖过我们自己的
 *       方向性减伤与耐久机制，所以要把它的触发路径堵掉</li>
 *   <li><b>清理</b>：退出、换世界、丢弃盾牌时把状态与移速修饰符还原</li>
 * </ol>
 *
 * <h3>按键说明</h3>
 * <pre>
 *   左键           收盾 → 举盾 → 架盾 → 收盾（循环）
 *   潜行 + 左键    盾击（只有举盾状态可用）
 * </pre>
 * <p>左键只在"副手是战术盾牌"且（默认）"主手拿着枪"时才被拦截，
 * 因此不会影响正常的挖矿与放置方块。</p>
 */
public class ShieldListener implements Listener {

    private final GunSystem plugin;

    public ShieldListener(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 按键
    // -----------------------------------------------------------------

    /**
     * 处理左键（切换状态 / 盾击），以及阻止原版举盾。
     *
     * <p>用 {@code ignoreCancelled = false}：即使事件已经被其它插件取消，
     * 我们也要保证战术盾牌不会走原版举盾流程。</p>
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();

        // ---- 1. 堵掉原版举盾 ----
        // 副手事件且物品是战术盾牌 → 直接取消。
        // 原版举盾是正面 100% 免疫，会完全盖过我们的方向性减伤与耐久消耗。
        if (event.getHand() == EquipmentSlot.OFF_HAND
                && plugin.getShieldManager().isTacticalShield(event.getItem())) {
            event.setCancelled(true);
            return;
        }

        // ---- 2. 只处理左键 ----
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_AIR && action != Action.LEFT_CLICK_BLOCK) {
            return;
        }

        // ---- 3. 必须副手有战术盾牌 ----
        ItemStack offHand = player.getInventory().getItemInOffHand();
        if (!plugin.getShieldManager().isTacticalShield(offHand)) {
            return;
        }

        // ---- 4. 默认要求主手拿着枪 ----
        // 否则拿着盾牌就没法挖矿/放方块了，会很烦人。
        if (plugin.getConfigManager().isShieldRequireGunInMainHand()
                && plugin.getGunManager().resolveGun(
                        player.getInventory().getItemInMainHand()) == null) {
            return;
        }

        // 到这里说明这次左键是"盾牌操作"，不再让它去挖方块
        event.setCancelled(true);

        if (player.isSneaking()) {
            plugin.getShieldManager().performBash(player);
        } else {
            plugin.getShieldManager().cycleState(player, offHand);
        }
    }

    /**
     * 潜行 + 左键点实体 = 盾击（而不是普通近战）。
     *
     * <p>{@link PlayerInteractEvent} 在"左键点实体"时不会触发，所以需要在这里
     * 单独处理一次。</p>
     *
     * <p>注意必须跳过"盾击自己造成的那次伤害"，否则会自我取消，盾击就打不出伤害了。</p>
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onAttackEntity(EntityDamageByEntityEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
            return;
        }
        if (!(event.getDamager() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getDamager();

        // 盾击自己打出的伤害，放行
        if (plugin.getShieldManager().isBashing(player)) {
            return;
        }
        if (!player.isSneaking()) {
            return;
        }
        ItemStack offHand = player.getInventory().getItemInOffHand();
        if (!plugin.getShieldManager().isTacticalShield(offHand)) {
            return;
        }
        if (plugin.getConfigManager().isShieldRequireGunInMainHand()
                && plugin.getGunManager().resolveGun(
                        player.getInventory().getItemInMainHand()) == null) {
            return;
        }

        // 取消普通近战，改由盾击处理
        event.setCancelled(true);
        plugin.getShieldManager().performBash(player);
    }

    // -----------------------------------------------------------------
    // 减伤
    // -----------------------------------------------------------------

    /**
     * 按状态与受击方向减免伤害，并扣除盾牌耐久。
     *
     * <p>用 {@link EventPriority#HIGH}：比普通插件晚一点，但仍然在
     * {@code MONITOR}（只读）之前，这样我们改完的伤害才是最终生效值。</p>
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();

        ShieldState state = plugin.getShieldManager().getState(player);
        if (!state.isGuarding()) {
            return;
        }
        ItemStack shield = plugin.getShieldManager().getOffHandShield(player);
        if (!plugin.getShieldManager().isOperational(shield)) {
            return;
        }

        double damage = event.getDamage();
        if (damage <= 0.0D) {
            return;
        }

        EntityDamageEvent.DamageCause cause = event.getCause();
        boolean explosion = cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION
                || cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION;

        double reduction;
        if (explosion) {
            if (!plugin.getConfigManager().isShieldExplosionEnabled()) {
                return;
            }
            reduction = plugin.getConfigManager().getShieldExplosionReduction(state);
            // 方块爆炸拿不到明确的来源方向，默认不做方向判定
            if (!plugin.getConfigManager().isShieldExplosionIgnoreDirection()
                    && !plugin.getShieldManager().isFrontal(player, resolveSourceLocation(event))) {
                return;
            }
        } else {
            // 普通伤害（子弹 / 近战 / 箭）：必须来自正面才减免
            if (!plugin.getShieldManager().isFrontal(player, resolveSourceLocation(event))) {
                return;
            }
            reduction = plugin.getConfigManager().getShieldReduction(state);
        }

        if (reduction <= 0.0D) {
            return;
        }

        double absorbed = damage * reduction;
        event.setDamage(damage - absorbed);

        // 按"实际挡下的伤害"扣耐久
        plugin.getShieldManager().loseDurability(player, absorbed);

        plugin.debug(String.format(
                "%s 的战术盾牌(%s)挡下 %.2f 点伤害（减免 %.0f%%），剩余耐久 %d",
                player.getName(), state.getConfigKey(), absorbed, reduction * 100.0D,
                com.yourname.gunsystem.util.ItemUtil.getShieldDurability(shield, 0)));
    }

    /**
     * 兜底：如果战术盾牌还是被原版举了起来，立刻中断。
     *
     * <p>放在 {@code MONITOR} 且 {@code ignoreCancelled = false}：即使这次伤害
     * 已经被原版举盾吃掉了，也要把"举盾"这个状态清掉，避免它继续生效。</p>
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onDamageMonitor(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        if (!player.isBlocking()) {
            return;
        }
        // 只有"战术盾牌"才需要中断；普通原版盾牌不管
        if (!plugin.getShieldManager().isTacticalShield(
                player.getInventory().getItemInOffHand())) {
            return;
        }
        player.clearActiveItem();
    }

    /**
     * 解析伤害来源的位置，用于方向判定。
     *
     * <p>本项目自己的子弹是<b>瞬时射线</b>而不是实体，所以
     * {@code living.damage(damage, shooter)} 触发的
     * {@link EntityDamageByEntityEvent} 里 {@code getDamager()} 直接就是开枪的玩家。</p>
     *
     * @param event 伤害事件
     * @return 来源位置；无法判断时返回 null
     */
    private Location resolveSourceLocation(EntityDamageEvent event) {
        if (!(event instanceof EntityDamageByEntityEvent)) {
            return null;
        }
        Entity damager = ((EntityDamageByEntityEvent) event).getDamager();

        // 抛射物：取"谁射的"作为来源，否则会被判成箭本身的位置
        if (damager instanceof Projectile) {
            Projectile projectile = (Projectile) damager;
            if (projectile.getShooter() instanceof Entity) {
                return ((Entity) projectile.getShooter()).getLocation();
            }
        }
        return damager.getLocation();
    }

    // -----------------------------------------------------------------
    // 清理
    // -----------------------------------------------------------------

    /**
     * 玩家退出时清理状态与移速修饰符。
     *
     * <p>不移除修饰符的话，玩家重新上线会带着减速继续玩。</p>
     */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.getShieldManager().clearPlayer(event.getPlayer());
    }

    /**
     * 跨世界时清理：属性修饰符在换世界后不保证保留，重新计算更稳妥。
     */
    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        plugin.getShieldManager().clearPlayer(event.getPlayer());
    }

    /**
     * 丢弃副手盾牌时退出防护状态。
     */
    @EventHandler
    public void onDropItem(PlayerDropItemEvent event) {
        plugin.getShieldManager().resetIfNoShield(event.getPlayer());
    }
}
