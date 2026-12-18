package com.yourname.gunsystem.listener;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.task.FireTask;
import com.yourname.gunsystem.util.MessageUtil;
import com.yourname.gunsystem.util.TextUtil;
import com.yourname.gunsystem.weapon.Gun;
import com.yourname.gunsystem.weapon.GunType;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;

/**
 * 开火监听器。
 *
 * <p>触发方式：
 * <ul>
 *   <li><b>右键</b>（{@link PlayerInteractEvent}）—— 主要开火方式</li>
 *   <li><b>F 键</b>（{@link PlayerSwapHandItemsEvent}）—— 换弹，需求中明确要求</li>
 *   <li><b>潜行+右键</b> —— 换弹（转发给 ReloadListener 处理）</li>
 * </ul>
 *
 * <p>同时处理玩家退出、跨世界传送时的状态清理（避免内存泄漏与状态错乱），
 * 以及切换手持物品时取消进行中的换弹。
 */
public class ShootListener implements Listener {

    private final GunSystem plugin;

    public ShootListener(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 右键：开火 / 换弹
    // -----------------------------------------------------------------

    /**
     * 处理右键事件。
     *
     * <p>要点：
     * <ul>
     *   <li>只处理主手，避免副手事件导致一次点击开两枪</li>
     *   <li>取消事件，防止原版弩/弓的行为干扰（例如弩被右键上弦）</li>
     *   <li>潜行 + 右键 = 换弹，交给 ReloadListener</li>
     * </ul>
     *
     * <p><b>注意：这里绝对不能加 {@code ignoreCancelled = true}。</b>
     * 枪械的材质是弩（CROSSBOW），而玩家对着<b>空气</b>右键时，服务端会把
     * 这次交互判定为"使用物品"并<b>自行取消</b> {@link PlayerInteractEvent}
     * （原版弩的上弦逻辑接管了这次右键）。如果忽略已取消的事件，对着空气
     * 右键就会走原版弩的上弦流程，只有对着方块右键才轮到本插件开火——
     * 这正是之前的行为。因此必须监听已取消的事件，并显式处理它。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent event) {
        // 只处理右键（左键是攻击，与本插件无关）
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        // 只处理主手：一次右键会触发主手和副手两个事件
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();

        Gun gun = plugin.getGunManager().resolveGun(item);
        if (gun == null) {
            // 手里不是枪，不干预原版行为
            return;
        }

        // 阻止原版行为：既要在事件已被服务端取消时也能生效，
        // 也要防止右键方块时触发方块交互（开门、放方块等）。
        event.setCancelled(true);
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);

        // 潜行 + 右键 → 换弹
        if (player.isSneaking()) {
            plugin.getReloadListener().startReload(player, item, gun);
            return;
        }

        // 盾牌限制：架盾状态默认不能开火；举盾射击可配置枪械白名单
        if (!plugin.getShieldManager().canShoot(player, gun)) {
            return;
        }

        // 否则开火
        fire(player, item, gun);
    }

    /**
     * 阻止原版弩真正射出箭矢。
     *
     * <p>枪械的材质是弩，玩家右键会让客户端进入"蓄力"状态。即使我们取消了
     * {@link PlayerInteractEvent}，蓄力动画仍可能在客户端本地进行，蓄满后
     * 触发 {@link EntityShootBowEvent}。这里直接取消它，保证枪械永远不会
     * 射出一支原版箭（同时也顺手把"拿着枪蓄力"的视觉效果打断）。
     *
     * <p>注意 {@code clearActiveItem()} 定义在 {@link org.bukkit.entity.LivingEntity}
     * 上（不是 Player），因此这里通过 LivingEntity 调用。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onShootBow(org.bukkit.event.entity.EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getEntity();
        // 主手或副手任意一边是枪，就取消这次射击
        if (plugin.getGunManager().resolveGun(event.getBow()) == null
                && plugin.getGunManager().resolveGun(player.getInventory().getItemInMainHand()) == null
                && plugin.getGunManager().resolveGun(player.getInventory().getItemInOffHand()) == null) {
            return;
        }
        event.setCancelled(true);
        // 主动中断蓄力，避免客户端继续播放上弦动画
        player.clearActiveItem();
    }

    // -----------------------------------------------------------------
    // 开火核心流程
    // -----------------------------------------------------------------

    /**
     * 执行一次开火。
     *
     * <p>检查顺序（顺序很重要，任何一步失败都应立即返回）：
     * <ol>
     *   <li>权限：gunsystem.use</li>
     *   <li>换弹中：不能开火</li>
     *   <li>射速冷却</li>
     *   <li>弹匣是否有子弹，没有则播放空枪音效</li>
     * </ol>
     *
     * @param player 玩家
     * @param item   手中的枪械物品
     * @param gun    枪械属性
     */
    public void fire(Player player, ItemStack item, Gun gun) {
        // 1. 权限检查
        if (!player.hasPermission("gunsystem.use")) {
            return;
        }

        // 2. 换弹期间不能开火
        if (plugin.getGunManager().isReloading(player)) {
            sendActionBar(player, plugin.getRawMessageColored("reloading"));
            return;
        }

        // 3. 射速冷却（System.currentTimeMillis 时间戳比较）
        if (plugin.getGunManager().isOnFireCooldown(player, gun)) {
            return;
        }

        // 4. 弹匣检查
        int ammo = plugin.getGunManager().getAmmo(item);
        if (ammo <= 0) {
            // 空枪音效
            playSound(player.getLocation(), gun.getSounds().getEmpty(), 1.0F, 1.0F);
            sendActionBar(player, MessageUtil.color("&c弹匣已空！&7按 &eF &7换弹"));
            return;
        }

        // ---- 通过所有检查，正式开火 ----

        // 记录冷却
        plugin.getGunManager().markFired(player);

        // 扣一发子弹
        plugin.getGunManager().consumeAmmo(item);

        // 开火音效（每种枪不同）
        playSound(player.getLocation(), gun.getSounds().getShoot(), 1.0F, getShootPitch(gun.getType()));

        if (gun.isExplosive()) {
            // 榴弹枪：发射一枚真正的 TNT 投射物，而不是瞬时射线。
            // 伤害由爆炸本身产生，因此不经过 FireTask 的射线/穿透逻辑。
            plugin.getExplosiveManager().launch(player, gun);
        } else {
            // 常规枪械：执行射线检测与伤害计算
            FireTask task = new FireTask(plugin, player, gun, gun.getBulletType());
            task.fire();
        }

        // 立即刷新 ActionBar，让弹药数字即时变化
        updateActionBar(player, item, gun);

        // 空仓提示：打完最后一发后提醒换弹
        if (plugin.getGunManager().getAmmo(item) <= 0) {
            player.playSound(player.getLocation(), Sound.BLOCK_LEVER_CLICK, 0.6F, 0.6F);
        }
    }

    /**
     * 不同枪械使用不同的开火音调，让三把枪听起来有区别。
     *
     * @param type 枪械类型
     * @return 音调值
     */
    private float getShootPitch(GunType type) {
        switch (type) {
            case PISTOL:
                return 1.4F;   // 手枪：清脆
            case SMG:
                return 1.6F;   // 冲锋枪：最清脆（射速快，音调高才不会糊成一片）
            case RIFLE:
                return 1.0F;   // 步枪：标准
            case MACHINE_GUN:
                return 0.8F;   // 机关枪：低沉有力
            case SNIPER:
                return 0.6F;   // 狙击枪：低沉厚重
            case GRENADE_LAUNCHER:
                return 0.5F;   // 榴弹枪：最闷的"咚"
            default:
                return 1.0F;
        }
    }

    // -----------------------------------------------------------------
    // F 键换弹（需求：玩家按 F 键换弹）
    // -----------------------------------------------------------------

    /**
     * 处理 F 键（主副手交换）。
     *
     * <p>手里拿着枪时，F 键被拦截，不会真的交换主副手物品：
     * <ul>
     *   <li><b>潜行 + F</b> → 切换瞄准（ADS）</li>
     *   <li><b>仅 F</b> → 换弹</li>
     * </ul>
     *
     * <p>拦截 F 键意味着玩家无法用 F 把枪换到副手，这是有意为之——
     * 避免枪械跑到副手后状态混乱。
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        ItemStack mainHand = event.getMainHandItem();
        ItemStack offHand = event.getOffHandItem();

        // 主手或副手任意一边是枪，就拦截 F 键
        Gun mainGun = plugin.getGunManager().resolveGun(mainHand);
        Gun offGun = plugin.getGunManager().resolveGun(offHand);

        if (mainGun == null && offGun == null) {
            return; // 与枪无关，放行
        }

        event.setCancelled(true);

        // 优先处理主手的枪
        Gun gun = mainGun != null ? mainGun : offGun;
        ItemStack gunItem = mainGun != null ? mainHand : offHand;

        // 潜行 + F → 瞄准；否则 → 换弹
        if (player.isSneaking()) {
            boolean nowAiming = plugin.getAimManager().toggleAim(player, gun);
            sendActionBar(player, nowAiming
                    ? plugin.getRawMessageColored("aim-on")
                    : plugin.getRawMessageColored("aim-off"));
            // 瞄准状态变化后立刻刷新 ActionBar 显示
            updateActionBar(player, gunItem, gun);
            return;
        }

        // 换弹前先退出瞄准，避免"边瞄准边换弹"的状态混乱
        plugin.getAimManager().stopAiming(player);
        plugin.getReloadListener().startReload(player, gunItem, gun);
    }

    // -----------------------------------------------------------------
    // 切换手持物品
    // -----------------------------------------------------------------

    /**
     * 切换手持物品时，如果切走的是一把正在换弹的枪，则取消换弹。
     *
     * <p>同时刷新 ActionBar，让新切换到的枪立即显示弹药。
     */
    @EventHandler
    public void onItemHeld(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();

        // 切枪时取消换弹状态，防止"换弹到一半切走再切回来瞬间完成"的漏洞
        if (plugin.getGunManager().isReloading(player)) {
            plugin.getGunManager().cancelReload(player);
        }

        // 切到别的物品（包括切到另一把枪）就退出瞄准，避免缓慢效果残留
        plugin.getAimManager().stopAiming(player);

        // 延迟 1 tick 后刷新 ActionBar：切换物品的 inventory 更新发生在事件之后
        ItemStack newItem = player.getInventory().getItem(event.getNewSlot());
        Gun gun = plugin.getGunManager().resolveGun(newItem);
        if (gun != null && plugin.getConfigManager().isActionBarEnabled()) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () ->
                    updateActionBar(player, player.getInventory().getItem(event.getNewSlot()), gun), 1L);
        }
    }

    // -----------------------------------------------------------------
    // 状态清理（防止内存泄漏）
    // -----------------------------------------------------------------

    /**
     * 玩家退出时清理冷却与换弹缓存。
     *
     * <p>需求明确要求"处理玩家退出时清理冷却缓存，避免内存泄漏"。
     */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.getGunManager().clearPlayerState(event.getPlayer());
        plugin.getRecoilManager().clearPlayer(event.getPlayer());
        plugin.getAimManager().clearPlayer(event.getPlayer());
    }

    /**
     * 跨世界传送时取消换弹状态，避免带着换弹进度跨世界。
     *
     * <p>需求明确要求"处理跨世界传送时的状态重置"。
     * 后坐力与瞄准状态也一并清理，防止锚定角度或缓慢效果残留。
     */
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        plugin.getGunManager().clearPlayerState(event.getPlayer());
        plugin.getRecoilManager().clearPlayer(event.getPlayer());
        plugin.getAimManager().clearPlayer(event.getPlayer());
    }

    // -----------------------------------------------------------------
    // 工具
    // -----------------------------------------------------------------

    /**
     * 刷新 ActionBar 弹药显示。
     *
     * <p>格式：{@code [枪名] 弹药: 当前/总弹匣}
     *
     * @param player 玩家
     * @param item   枪械物品
     * @param gun    枪械属性
     */
    private void updateActionBar(Player player, ItemStack item, Gun gun) {
        if (!plugin.getConfigManager().isActionBarEnabled()) {
            return;
        }
        int current = plugin.getGunManager().getAmmo(item);
        int max = gun.getMagazineSize();
        String text = MessageUtil.color(gun.getDisplayName())
                + MessageUtil.color(" &7弹药: &e" + current + "&7/&e" + max);
        sendActionBar(player, text);
    }

    /**
     * 发送 ActionBar 文本。
     *
     * <p>1.20.1 中 {@code sendActionBar(String)} 已废弃，推荐使用 Adventure
     * {@link net.kyori.adventure.text.Component} 版本，因此这里统一转成组件。
     *
     * @param player 玩家
     * @param text   带颜色代码的文本
     */
    private void sendActionBar(Player player, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        player.sendActionBar(TextUtil.toComponent(text));
    }

    /**
     * 播放音效。
     *
     * @param location  位置
     * @param soundName 音效名（配置里的字符串）
     * @param volume    音量
     * @param pitch     音调
     */
    private void playSound(Location location, String soundName, float volume, float pitch) {
        Sound sound = plugin.resolveSound(soundName);
        if (sound != null && location != null && location.getWorld() != null) {
            location.getWorld().playSound(location, sound, volume, pitch);
        }
    }

    /**
     * 小写化工具，便于做不区分大小写的比较。
     *
     * @param value 原始字符串
     * @return 小写字符串
     */
    @SuppressWarnings("unused")
    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
