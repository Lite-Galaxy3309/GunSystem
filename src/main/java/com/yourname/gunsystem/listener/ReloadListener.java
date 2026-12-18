package com.yourname.gunsystem.listener;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.bullet.BulletManager;
import com.yourname.gunsystem.bullet.BulletType;
import com.yourname.gunsystem.util.MessageUtil;
import com.yourname.gunsystem.util.TextUtil;
import com.yourname.gunsystem.weapon.Gun;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 换弹监听器。
 *
 * <p>触发方式（两种，都指向本类的 {@link #startReload}）：
 * <ul>
 *   <li><b>潜行 + 右键</b> —— 由 {@link ShootListener#onInteract} 转发</li>
 *   <li><b>F 键</b> —— 由 {@link ShootListener#onSwapHands} 转发</li>
 * </ul>
 *
 * <h3>换弹流程</h3>
 * <ol>
 *   <li>检查是否已在换弹、弹匣是否已满</li>
 *   <li>检查背包里是否有对应类型的子弹</li>
 *   <li>播放换弹音效，进入"换弹中"状态（此期间不能开火）</li>
 *   <li>每 tick 用 ActionBar 显示进度条</li>
 *   <li>时间到：再次确认玩家仍手持同一把枪，然后扣除子弹并填满弹匣</li>
 * </ol>
 *
 * <p>计时用 {@link BukkitRunnable}；"换弹期间不能开火"同时由
 * {@link com.yourname.gunsystem.weapon.GunManager} 的时间戳缓存保证，
 * 双保险可以避免任务因异常中断而让玩家永久卡在"换弹中"。
 */
public class ReloadListener implements Listener {

    private final GunSystem plugin;

    /** 每个玩家当前正在运行的换弹任务，便于在新换弹/退出时取消。 */
    private final Map<UUID, ReloadTask> activeTasks = new HashMap<>();

    public ReloadListener(GunSystem plugin) {
        this.plugin = plugin;
    }

    /**
     * 玩家退出时取消其换弹任务并清理状态。
     *
     * @param event 退出事件
     */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        cancelTask(player.getUniqueId());
        plugin.getGunManager().cancelReload(player);
    }

    // -----------------------------------------------------------------
    // 换弹入口
    // -----------------------------------------------------------------

    /**
     * 开始换弹。
     *
     * <p>这是换弹的唯一入口，被 ShootListener 的两种触发方式共用。
     *
     * @param player 玩家
     * @param item   手中的枪械物品
     * @param gun    枪械属性
     */
    public void startReload(Player player, ItemStack item, Gun gun) {
        if (player == null || item == null || gun == null) {
            return;
        }
        // 权限检查
        if (!player.hasPermission("gunsystem.use")) {
            return;
        }

        // 1. 已经在换弹中
        if (plugin.getGunManager().isReloading(player)) {
            sendMessage(player, "reloading");
            return;
        }

        // 2. 弹匣已满
        int currentAmmo = plugin.getGunManager().getAmmo(item);
        if (currentAmmo >= gun.getMagazineSize()) {
            sendMessage(player, "magazine-full");
            playSound(player.getLocation(), gun.getSounds().getEmpty(), 0.6F, 0.8F);
            return;
        }

        // 3. 背包里是否有对应弹药
        //    有两种可能：本插件的自定义子弹，或原版物品（如榴弹枪用的 TNT）
        BulletType bulletType = gun.getBulletType();
        Material ammoItem = gun.getAmmoItem();
        if (bulletType == null && ammoItem == null) {
            return;
        }
        BulletManager bulletManager = plugin.getBulletManager();
        int available = countAmmo(player, bulletType, ammoItem);
        if (available <= 0) {
            String bulletName = describeAmmo(bulletType, ammoItem);
            String message = plugin.getRawMessageColored("no-bullet-item");
            plugin.sendPrefixed(player, MessageUtil.replace(message, "%bullet%", bulletName));
            playSound(player.getLocation(), gun.getSounds().getEmpty(), 1.0F, 0.6F);
            return;
        }

        // ---- 正式开始换弹 ----

        // 记录状态：换弹期间不能开火
        plugin.getGunManager().startReload(player, gun);

        // 换弹音效
        playSound(player.getLocation(), gun.getSounds().getReload(), 1.0F, 1.0F);

        // 启动计时任务
        ReloadTask task = new ReloadTask(player, item, gun, bulletType, ammoItem, gun.getReloadTicks());
        activeTasks.put(player.getUniqueId(), task);
        task.runTaskTimer(plugin, 1L, 1L);

        plugin.debug(player.getName() + " 开始换弹：需要 "
                + gun.getReloadTicks() + " tick，起始 tick="
                + org.bukkit.Bukkit.getCurrentTick()
                + "（换弹按 tick 计时，与 TPS 无关）");
    }

    /**
     * 统计玩家背包里的可用弹药数量（自定义子弹或原版物品）。
     *
     * @param player     玩家
     * @param bulletType 自定义子弹类型；null 表示用原版物品
     * @param ammoItem   原版物品材质；null 表示用自定义子弹
     * @return 可用数量
     */
    private int countAmmo(Player player, BulletType bulletType, Material ammoItem) {
        BulletManager bulletManager = plugin.getBulletManager();
        if (ammoItem != null) {
            return bulletManager.countMaterial(player, ammoItem);
        }
        if (bulletType != null) {
            return bulletManager.countBullets(player, bulletType);
        }
        return 0;
    }

    /**
     * 扣除玩家背包里的弹药。
     *
     * @param player     玩家
     * @param bulletType 自定义子弹类型；null 表示用原版物品
     * @param ammoItem   原版物品材质；null 表示用自定义子弹
     * @param amount     数量
     */
    private void consumeAmmo(Player player, BulletType bulletType, Material ammoItem, int amount) {
        BulletManager bulletManager = plugin.getBulletManager();
        if (ammoItem != null) {
            bulletManager.consumeMaterial(player, ammoItem, amount);
        } else if (bulletType != null) {
            bulletManager.consumeBullets(player, bulletType, amount);
        }
    }

    /**
     * 生成弹药的显示名称，用于"背包里没有 XX"这类提示。
     *
     * @param bulletType 自定义子弹类型；可以为 null
     * @param ammoItem   原版物品材质；可以为 null
     * @return 显示名称
     */
    private String describeAmmo(BulletType bulletType, Material ammoItem) {
        if (ammoItem != null) {
            // 原版物品没有自定义名称，直接用材质名（TNT / ...）
            return "&f" + ammoItem.name();
        }
        if (bulletType != null) {
            return plugin.getBulletManager().getData(bulletType).getDisplayName();
        }
        return "&7未知";
    }

    /**
     * 取消某个玩家正在运行的换弹任务（如果存在）。
     *
     * @param playerId 玩家 UUID
     */
    private void cancelTask(UUID playerId) {
        ReloadTask task = activeTasks.remove(playerId);
        if (task != null) {
            task.stop();
        }
    }

    // -----------------------------------------------------------------
    // 换弹计时任务
    // -----------------------------------------------------------------

    /**
     * 换弹计时任务：负责进度条显示与最终填充弹匣。
     */
    private class ReloadTask extends BukkitRunnable {

        private final Player player;
        private final ItemStack gunItem;
        private final Gun gun;
        private final BulletType bulletType;
        private final Material ammoItem;
        private final long totalTicks;

        /** 已经过去的 tick 数。 */
        private long elapsed;

        /** 防止 complete() 与 cancel() 重入。 */
        private boolean finished;

        ReloadTask(Player player, ItemStack gunItem, Gun gun, BulletType bulletType,
                   Material ammoItem, long totalTicks) {
            this.player = player;
            this.gunItem = gunItem;
            this.gun = gun;
            this.bulletType = bulletType;
            this.ammoItem = ammoItem;
            this.totalTicks = Math.max(1L, totalTicks);
        }

        @Override
        public void run() {
            // ---- 硬中断：这些情况下必须放弃换弹 ----

            // 玩家下线
            if (!player.isOnline()) {
                debugAbort("玩家已离线");
                stop();
                plugin.getGunManager().cancelReload(player);
                return;
            }

            // 玩家换手 / 换枪：取消换弹
            if (!isStillHoldingGun()) {
                debugAbort("枪已不在手上（切换物品 / 被拿走）");
                stop();
                plugin.getGunManager().cancelReload(player);
                return;
            }

            elapsed++;

            // ---- 结束判定 ----
            // 以**本任务的 tick 计数**为主，而不是墙钟时间。
            // 旧实现把 isReloading 的无条件检查放在累加之前，而 isReloading 当时
            // 用的是 System.currentTimeMillis()，两者在 TPS < 20 时会脱节：
            //   16 TPS 时 1 tick = 62.5ms，墙钟比 tick 计数先到期，
            //   任务就被判定成"已被外部取消"而中止 → 换弹白做。
            // 现在 isReloading 也改成 tick 计时，且只在**还没跑到终点**时才把它
            // 当作"外部取消"的信号；跑满 totalTicks 一律结算。
            boolean finalTick = elapsed >= totalTicks;
            if (!finalTick && !plugin.getGunManager().isReloading(player)) {
                // 换弹状态被外部清除（换世界 / 死亡 / 插件重载）
                debugAbort("换弹状态被外部清除");
                stop();
                return;
            }

            if (finalTick) {
                complete();
                stop();
                return;
            }

            // ---- 进度条 ----
            double progress = Math.min(1.0D, (double) elapsed / (double) totalTicks);
            if (plugin.getConfigManager().isActionBarEnabled()) {
                String bar = MessageUtil.progressBar(progress,
                        plugin.getConfigManager().getReloadBarLength(),
                        plugin.getConfigManager().getReloadBarSymbol(),
                        plugin.getConfigManager().getReloadBarFillColor(),
                        plugin.getConfigManager().getReloadBarEmptyColor());
                String text = MessageUtil.color(gun.getDisplayName())
                        + MessageUtil.color(" &7换弹中 ")
                        + bar
                        + MessageUtil.color(" &e" + (int) Math.round(progress * 100.0D) + "%");
                // Adventure 版 ActionBar（String 版在 1.20.1 已废弃）
                player.sendActionBar(TextUtil.toComponent(text));
            }

            // 换弹途中的"咔哒"音效（每 1/3 进度响一次，增强节奏感）
            long interval = Math.max(1L, totalTicks / 3L);
            if (elapsed % interval == 0L && elapsed < totalTicks) {
                playSoundDirect(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 0.5F, 1.6F);
            }
            // 结束判定已经移到方法开头（见那里的注释），这里不再重复处理
        }

        /**
         * 判断玩家是否仍然手持这把枪（主手或副手）。
         *
         * @return 仍然手持返回 true
         */
        private boolean isStillHoldingGun() {
            ItemStack inHand = player.getInventory().getItemInMainHand();
            if (inHand != null && inHand.equals(gunItem)) {
                return true;
            }
            ItemStack offHand = player.getInventory().getItemInOffHand();
            return offHand != null && offHand.equals(gunItem);
        }

        /**
         * 完成换弹：扣除背包中的子弹并填满弹匣。
         */
        private void complete() {
            if (finished) {
                return;
            }
            finished = true;

            plugin.getGunManager().cancelReload(player);

            // 再次确认玩家还拿着这把枪（可能中途死亡、被清背包等）
            ItemStack target = null;
            ItemStack inHand = player.getInventory().getItemInMainHand();
            if (inHand != null && inHand.equals(gunItem)) {
                target = inHand;
            } else {
                ItemStack offHand = player.getInventory().getItemInOffHand();
                if (offHand != null && offHand.equals(gunItem)) {
                    target = offHand;
                }
            }
            if (target == null) {
                // 枪已经不在手上，放弃换弹
                debugAbort("结算时枪已不在手上");
                return;
            }

            // 弹匣当前缺多少发
            int current = plugin.getGunManager().getAmmo(target);
            int needed = gun.getMagazineSize() - current;
            if (needed <= 0) {
                debugAbort("弹匣已满（当前 " + current + "）");
                return;
            }

            // 再次统计弹药（玩家可能在换弹过程中把子弹丢掉了）
            int available = countAmmo(player, bulletType, ammoItem);
            if (available <= 0) {
                String bulletName = describeAmmo(bulletType, ammoItem);
                String message = plugin.getRawMessageColored("no-bullet-item");
                plugin.sendPrefixed(player, MessageUtil.replace(message, "%bullet%", bulletName));
                return;
            }

            // 实际装填数量 = min(需要的, 背包里有的)
            int toLoad = Math.min(needed, available);
            consumeAmmo(player, bulletType, ammoItem, toLoad);

            // 填充弹匣
            plugin.getGunManager().setAmmo(target, current + toLoad);

            // 完成反馈
            sendMessage(player, "reload-done");
            playSoundDirect(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_NETHERITE, 0.8F, 1.2F);

            // 刷新 ActionBar 显示新的弹药数
            if (plugin.getConfigManager().isActionBarEnabled()) {
                int newAmmo = plugin.getGunManager().getAmmo(target);
                player.sendActionBar(TextUtil.toComponent(MessageUtil.color(gun.getDisplayName())
                        + MessageUtil.color(" &7弹药: &e" + newAmmo + "&7/&e" + gun.getMagazineSize())));
            }

            plugin.debug(player.getName() + " 换弹完成，装填 "
                    + toLoad + " 发（背包可用 "
                    + (ammoItem != null ? ammoItem.name() : bulletType.getConfigKey())
                    + "：" + available + "）。");
        }

        /**
         * 记录一次"换弹被中止"的调试日志。
         *
         * <p>换弹有多条中止分支，出问题时光看"换弹没生效"根本分不清是哪一条。
         * 打开 {@code settings.debug} 后，每条分支都会打印具体原因与进度，
         * 例如"第 23/80 tick 时枪已不在手上"，可以一眼定位。</p>
         *
         * @param reason 中止原因
         */
        private void debugAbort(String reason) {
            plugin.debug(player.getName() + " 换弹中止于第 "
                    + elapsed + "/" + totalTicks + " tick：" + reason
                    + "（当前 tick=" + org.bukkit.Bukkit.getCurrentTick() + "）");
        }

        /**
         * 停止任务并清理注册表。
         */
        private void stop() {
            activeTasks.remove(player.getUniqueId());
            try {
                cancel();
            } catch (IllegalStateException ignored) {
                // 任务已经取消，忽略
            }
        }
    }

    // -----------------------------------------------------------------
    // 工具
    // -----------------------------------------------------------------

    /**
     * 发送一条预定义消息（带前缀）。
     *
     * <p>使用 Adventure {@link net.kyori.adventure.text.Component} 发送，
     * 避免 1.20.1 中已废弃的 String 版 {@code sendMessage}。
     *
     * @param player 玩家
     * @param key    消息键名（config.yml 的 messages 段）
     */
    private void sendMessage(Player player, String key) {
        String raw = plugin.getRawMessageColored(key);
        if (!raw.isEmpty()) {
            plugin.sendPrefixed(player, raw);
        }
    }

    /**
     * 播放音效（音效名来自配置，解析失败时静默忽略）。
     *
     * @param location  位置
     * @param soundName 音效名
     * @param volume    音量
     * @param pitch     音调
     */
    private void playSound(Location location, String soundName, float volume, float pitch) {
        Sound sound = plugin.resolveSound(soundName);
        playSoundDirect(location, sound, volume, pitch);
    }

    /**
     * 播放音效（直接使用已解析的 {@link Sound} 常量）。
     *
     * @param location 位置
     * @param sound    音效；为 null 时忽略
     * @param volume   音量
     * @param pitch    音调
     */
    private void playSoundDirect(Location location, Sound sound, float volume, float pitch) {
        if (sound != null && location != null && location.getWorld() != null) {
            location.getWorld().playSound(location, sound, volume, pitch);
        }
    }
}
