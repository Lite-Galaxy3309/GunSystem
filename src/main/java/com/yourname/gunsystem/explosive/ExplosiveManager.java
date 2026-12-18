package com.yourname.gunsystem.explosive;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.weapon.Gun;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 爆炸投射物管理器（榴弹枪）。
 *
 * <p>负责把"开火"变成一枚真正飞出去的 TNT，并接管它的爆炸行为。</p>
 *
 * <h3>为什么用实体而不是瞬时爆炸</h3>
 * <p>需求是"发射 TNT"。用 {@code World#createExplosion} 虽然更简单，但玩家看不到
 * 飞行过程，也没有弹道与抛物线，手感上更接近"手雷瞬移"。这里改成生成
 * {@link TNTPrimed} 实体：它会被客户端正常渲染成一枚闪烁的 TNT，受重力影响走抛物线，
 * 撞到方块或引信耗尽后爆炸。</p>
 *
 * <h3>撞击引爆</h3>
 * <p>原版 TNT 只有引信倒计时，不会因为撞墙而提前爆炸。本类用一个每 tick 的任务
 * 检查投射物所在方块是否可穿过，不可穿过就把引信设为 0 立刻引爆。
 * 出生后的前 {@code explosive.impact-grace-ticks} 个 tick 不做检查，
 * 否则贴着墙开枪会当场炸死自己。</p>
 *
 * <h3>爆炸控制</h3>
 * <ul>
 *   <li>{@code explosive.break-blocks}（默认 <b>false</b>）—— 是否破坏方块。
 *       默认关闭，避免玩家拿它拆家；想还原原版 TNT 行为就改成 true。</li>
 *   <li>{@code explosive.set-fire} —— 是否点燃方块。</li>
 *   <li>{@code explosive.power} —— 爆炸威力（原版 TNT 是 4.0），同时决定伤害范围。</li>
 *   <li>{@code explosive.damage-shooter} —— 是否伤害开枪者自己。</li>
 * </ul>
 *
 * <p>投射物用 UUID 集合标记，只处理"我们自己发射的"TNT；玩家自己点燃的
 * 原版 TNT 完全不受影响。</p>
 */
public class ExplosiveManager implements Listener {

    /** 投射物记录保留时长（毫秒）。爆炸后还要靠它识别伤害来源，所以不能立刻删。 */
    private static final long TRACK_EXPIRY_MILLIS = 10_000L;

    private final GunSystem plugin;

    /**
     * 本插件发射的投射物：UUID → 记录。
     *
     * <p>用"发射时间 + 超时清理"而不是"爆炸时立即移除"：爆炸事件
     * （{@link EntityExplodeEvent}）之后才会产生伤害事件
     * （{@link EntityDamageEvent}），如果爆炸时就删掉记录，
     * 伤害阶段就认不出这枚 TNT 是不是我们的了。</p>
     */
    private final Map<UUID, TrackedProjectile> tracked = new ConcurrentHashMap<>();

    /** 撞击检测与超时清理任务。 */
    private BukkitRunnable task;

    public ExplosiveManager(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 生命周期
    // -----------------------------------------------------------------

    /**
     * 启动撞击检测任务（每 tick 一次）。
     */
    public void start() {
        if (task != null) {
            return;
        }
        task = new BukkitRunnable() {
            @Override
            public void run() {
                tick();
            }
        };
        task.runTaskTimer(plugin, 1L, 1L);
    }

    /**
     * 停止任务并清理全部记录。
     */
    public void stop() {
        if (task != null) {
            try {
                task.cancel();
            } catch (IllegalStateException ignored) {
                // 已经取消了
            }
            task = null;
        }
        tracked.clear();
    }

    // -----------------------------------------------------------------
    // 发射
    // -----------------------------------------------------------------

    /**
     * 发射一枚爆炸投射物。
     *
     * <p>由 {@link com.yourname.gunsystem.listener.ShootListener} 在确认
     * 弹药充足后调用。</p>
     *
     * @param player 开枪的玩家
     * @param gun    枪械属性（必须 {@code isExplosive()} 为 true）
     * @return 发射成功返回 true
     */
    public boolean launch(Player player, Gun gun) {
        if (player == null || gun == null || !player.isOnline()) {
            return false;
        }
        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection().normalize();

        // 出膛位置：眼睛前方 1.0 格，避免一出生就卡在玩家身体里
        Location spawn = eye.clone().add(direction.clone().multiply(1.0D));

        double speed = plugin.getConfigManager().getExplosiveSpeed();
        TNTPrimed tnt;
        try {
            tnt = player.getWorld().spawn(spawn, TNTPrimed.class);
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("生成爆炸投射物失败：" + exception.getMessage());
            return false;
        }

        // 初速度沿视线方向；TNT 自带重力，所以会走抛物线
        tnt.setVelocity(direction.multiply(speed));
        // 引信：到时间就炸；撞到方块会由 tick() 提前设为 0
        tnt.setFuseTicks(plugin.getConfigManager().getExplosiveFuseTicks());
        // 把开枪者记为来源，这样击杀信息 / 掉落归属正确
        tnt.setSource(player);
        tnt.setYield(plugin.getConfigManager().getExplosivePower());
        tnt.setIsIncendiary(plugin.getConfigManager().isExplosiveSetFire());

        tracked.put(tnt.getUniqueId(), new TrackedProjectile(player.getUniqueId(),
                System.currentTimeMillis()));

        plugin.debug(String.format(
                "%s 发射爆炸投射物（速度 %.2f，引信 %d tick，威力 %.1f）",
                player.getName(), speed, tnt.getFuseTicks(),
                plugin.getConfigManager().getExplosivePower()));
        return true;
    }

    // -----------------------------------------------------------------
    // 每 tick：撞击引爆 + 超时清理
    // -----------------------------------------------------------------

    /**
     * 检查所有在飞的投射物：撞到方块就提前引爆，过期的记录清掉。
     */
    private void tick() {
        if (tracked.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        int graceTicks = plugin.getConfigManager().getExplosiveImpactGraceTicks();

        for (Map.Entry<UUID, TrackedProjectile> entry : tracked.entrySet()) {
            TrackedProjectile record = entry.getValue();

            // ---- 超时清理：爆炸后记录还要留一会儿给伤害事件用 ----
            if (now - record.launchedAt > TRACK_EXPIRY_MILLIS) {
                tracked.remove(entry.getKey());
                continue;
            }

            Entity entity = plugin.getServer().getEntity(entry.getKey());
            if (!(entity instanceof TNTPrimed) || !entity.isValid()) {
                // 实体已经没了（已经爆炸或所在区块被卸载）。
                // 不能立刻删记录：爆炸同 tick 内还有伤害事件要认它，
                // 所以留给上面的超时逻辑收尾。
                record.entityGone = true;
                continue;
            }

            TNTPrimed tnt = (TNTPrimed) entity;
            record.ageTicks++;

            // 已经进入引爆倒计时了，不用再管
            if (tnt.getFuseTicks() <= 0) {
                continue;
            }
            // 刚出膛的几 tick 不检测，否则贴墙开枪会当场炸自己
            if (record.ageTicks <= graceTicks) {
                continue;
            }
            if (hasHitBlock(tnt.getLocation())) {
                tnt.setFuseTicks(0);
            }
        }
    }

    /**
     * 判断投射物当前位置是否撞到了方块。
     *
     * <p>除了所在方块，还检查脚下一格：TNT 落地后会"站"在方块顶上，
     * 它自己所在的那一格仍然是空气，只看当前格会漏判落地。</p>
     *
     * @param location 投射物位置
     * @return 撞到不可穿过的方块返回 true
     */
    private boolean hasHitBlock(Location location) {
        if (location.getWorld() == null) {
            return false;
        }
        if (!location.getBlock().isPassable()) {
            return true;
        }
        Location below = location.clone().subtract(0.0D, 0.2D, 0.0D);
        return !below.getBlock().isPassable();
    }

    // -----------------------------------------------------------------
    // 爆炸控制
    // -----------------------------------------------------------------

    /**
     * 接管爆炸：控制是否破坏方块、点燃方块，并应用配置的威力。
     *
     * <p>用 {@link EventPriority#HIGH}：比普通插件晚一点，但仍然在
     * {@code MONITOR}（只读）之前，这样我们改的值才是最终生效的。</p>
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        if (!(event.getEntity() instanceof TNTPrimed)) {
            return;
        }
        if (!tracked.containsKey(event.getEntity().getUniqueId())) {
            return; // 不是我们发射的 TNT（玩家自己点的），不干预
        }

        // 威力（同时决定伤害范围与强度）
        event.setYield(plugin.getConfigManager().getExplosivePower());

        if (!plugin.getConfigManager().isExplosiveBreakBlocks()) {
            // 清空方块列表 = 不破坏地形。
            // 注意这**不影响**对实体的伤害，爆炸伤害是另外算的。
            event.blockList().clear();
        }

        plugin.debug("榴弹爆炸于 "
                + formatLocation(event.getLocation())
                + "，威力 " + plugin.getConfigManager().getExplosivePower()
                + (plugin.getConfigManager().isExplosiveBreakBlocks()
                        ? "，破坏方块" : "，不破坏方块"));
    }

    /**
     * 受击处理：可选地取消"炸到自己"的伤害。
     *
     * <p>榴弹枪贴脸开火会把自己一起送走，很多服务器不希望这样。
     * {@code explosive.damage-shooter: false} 时只屏蔽"开枪者本人被自己的投射物炸到"，
     * 其它玩家照常吃伤害。</p>
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.ENTITY_EXPLOSION) {
            return;
        }
        if (plugin.getConfigManager().isExplosiveDamageShooter()) {
            return;
        }
        if (!(event.getEntity() instanceof Player)) {
            return;
        }
        Entity damager = event.getDamager();
        if (damager == null) {
            return;
        }
        TrackedProjectile record = tracked.get(damager.getUniqueId());
        if (record == null) {
            return; // 不是我们的投射物
        }
        // 只放过"开枪者自己"，其它人被炸照常掉血
        if (record.shooterId.equals(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    // -----------------------------------------------------------------
    // 工具
    // -----------------------------------------------------------------

    /**
     * 格式化坐标，仅用于调试日志。
     *
     * @param location 位置
     * @return 形如 "world (12, 64, -30)" 的文本
     */
    private static String formatLocation(Location location) {
        if (location == null || location.getWorld() == null) {
            return "未知位置";
        }
        return location.getWorld().getName()
                + " (" + location.getBlockX() + ", "
                + location.getBlockY() + ", " + location.getBlockZ() + ")";
    }

    /** @return 当前在飞的投射物数量（调试用）。 */
    public int getTrackedCount() {
        return tracked.size();
    }

    /**
     * 清理所有记录（插件禁用时调用）。
     *
     * <p>注意<b>不会</b>移除已经生成的 TNT 实体：它们会在引信走完后正常爆炸，
     * 只是不再受本插件的方块保护/威力控制。强行移除反而会让玩家手里的枪"吞弹"。</p>
     */
    public void clearAll() {
        tracked.clear();
    }

    // -----------------------------------------------------------------
    // 内部类：投射物记录
    // -----------------------------------------------------------------

    /**
     * 一枚在飞的投射物的记录。
     */
    private static class TrackedProjectile {

        /** 开枪者的 UUID，用于判断"是否炸到自己"。 */
        private final UUID shooterId;

        /** 发射时间戳（毫秒），用于超时清理。 */
        private final long launchedAt;

        /** 出生后经过的 tick 数，用于撞击检测的宽限期。 */
        private int ageTicks;

        /** 实体是否已经消失（爆炸/区块卸载），仅作状态标记。 */
        private boolean entityGone;

        private TrackedProjectile(UUID shooterId, long launchedAt) {
            this.shooterId = shooterId;
            this.launchedAt = launchedAt;
        }
    }
}
