package com.yourname.gunsystem.smoke;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.util.ItemUtil;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 烟雾弹管理器。
 *
 * <h3>它是什么</h3>
 * <p>一个右键使用的消耗品：在视线落点<b>瞬爆</b>生成一团浓烟，持续一段时间，
 * <b>站在烟雾范围内的玩家会持续回血</b>。因为烟雾对敌我双方都生效，
 * 它同时也是一个"占点 / 掩护 / 撤人 / 反打"的战术道具。</p>
 *
 * <h3>两种引爆方式</h3>
 * <ul>
 *   <li>{@code smoke.throw.instant: true}（默认）—— <b>瞬爆</b>：右键直接在
 *       视线落点生成烟雾云，没有飞行过程，出手即起烟。</li>
 *   <li>{@code smoke.throw.instant: false} —— <b>投掷</b>：生成一枚雪球投射物，
 *       按抛物线飞行，撞到方块/实体后起烟。</li>
 * </ul>
 *
 * <h3>⚠ 关于任务健壮性（踩过的坑）</h3>
 * <p>粒子发射与回血都在<b>同一个每 tick 的 {@link BukkitRunnable}</b> 里执行。
 * Bukkit 的调度器在任务抛出异常时会<b>永久取消该任务</b>，而且不会再报第二次错。
 * 早先的写法是先发粒子、后回血，结果粒子那一步一旦抛异常（例如某个粒子类型
 * 需要额外的 data、或参数越界），整个任务当场被取消 —— 表现就是
 * <b>"烟雾还在飘（前几帧已经发出去了），但回血永远不触发"</b>。</p>
 * <p>因此现在：</p>
 * <ol>
 *   <li><b>回血放在粒子之前</b>执行，先保证功能生效；</li>
 *   <li>回血与粒子各自包在 {@code try/catch(Throwable)} 里，
 *       任何一边出问题都不会牵连另一边，也不会让任务死掉；</li>
 *   <li>异常只打印一次，避免刷屏。</li>
 * </ol>
 *
 * <h3>回血模型</h3>
 * <p>配置写的是"每秒回多少血"（{@code smoke.heal.amount-per-second}），
 * 实际按 {@code interval-ticks} 分批结算，每批回复
 * {@code amount-per-second × interval-ticks ÷ 20} 点，
 * 这样改结算间隔不会连带改变总回复量。回血只补到最大生命值。
 * 每次回血会生成心形粒子（{@code heal.heart-particles}），让玩家看得见。</p>
 */
public class SmokeManager implements Listener {

    /**
     * 烟雾弹配方的配置键 / 名字空间键前缀。
     *
     * <p>和盾牌的 {@code tactical_shield} 一样，配方键直接复用这个常量，
     * 让 {@code ConfigManager} 与 {@code CraftListener} 不必各写一份字面量。</p>
     */
    public static final String RECIPE_KEY = "smoke_grenade";

    /**
     * 投掷模式下投射物的最长存活 tick 数。
     *
     * <p>正常情况雪球撞到东西就会触发 {@link ProjectileHitEvent}，
     * 这个上限只是兜底：万一投射物飞到未加载区块或被其它插件清掉，
     * 记录也不会一直留在内存里。</p>
     */
    private static final int PROJECTILE_EXPIRY_TICKS = 200;

    /**
     * 同时存在的烟雾云上限。
     *
     * <p>每朵云每秒都要发几十个粒子包，人数一多很容易把客户端的粒子预算打满。
     * 超过上限时丢掉最旧的一朵，避免出现"整个战场全是烟"的极端情况。</p>
     */
    private static final int MAX_CLOUDS = 32;

    private final GunSystem plugin;

    /** 投掷模式下在飞的投射物：实体 UUID → 记录。瞬爆模式不会用到。 */
    private final Map<UUID, TrackedProjectile> tracked = new ConcurrentHashMap<>();

    /** 场上所有生效中的烟雾云（按生成顺序，最旧的在最前面）。 */
    private final List<SmokeCloud> clouds = new ArrayList<>();

    /** 每 tick 的维护任务。 */
    private BukkitRunnable task;

    /** 是否已经打印过"粒子异常"警告（避免每 tick 刷屏）。 */
    private boolean particleErrorLogged;

    /** 是否已经打印过"回血异常"警告。 */
    private boolean healErrorLogged;

    public SmokeManager(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 生命周期
    // -----------------------------------------------------------------

    /** 启动每 tick 的维护任务（烟雾云粒子与回血、投掷模式下的落点检测）。 */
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

    /** 停止任务并清空全部状态。 */
    public void stop() {
        if (task != null) {
            try {
                task.cancel();
            } catch (IllegalStateException ignored) {
                // 已经取消了
            }
            task = null;
        }
        clearAll();
    }

    /**
     * 清空全部记录。
     *
     * <p><b>不会</b>移除已经在飞的投射物实体：它们会正常飞完并消失，
     * 只是落地后不再生成烟雾，避免玩家手里的东西凭空消失。</p>
     */
    public void clearAll() {
        tracked.clear();
        clouds.clear();
        particleErrorLogged = false;
        healErrorLogged = false;
    }

    // -----------------------------------------------------------------
    // 物品构建
    // -----------------------------------------------------------------

    /**
     * 创建一个烟雾弹物品。
     *
     * @param amount 数量（会被夹到 1 ~ 64）
     * @return 烟雾弹物品；配置的材质非法时返回 null
     */
    public ItemStack createGrenade(int amount) {
        Material material = plugin.getConfigManager().getSmokeMaterial();
        if (material == null || material == Material.AIR) {
            return null;
        }
        int stackSize = Math.max(1, Math.min(64, amount));
        ItemStack item = new ItemStack(material, stackSize);
        ItemUtil.markAsSmokeGrenade(item);

        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        meta.setCustomModelData(plugin.getConfigManager().getSmokeCustomModelData());

        double radius = plugin.getConfigManager().getSmokeRadius();
        int durationTicks = plugin.getConfigManager().getSmokeDurationTicks();

        List<String> lore = new ArrayList<>();
        lore.add("&8&m----------------");
        lore.add("&7半径: &f" + trim(radius) + " &7格");
        lore.add("&7持续: &f" + trim(durationTicks / 20.0D) + " &7秒");
        lore.add("&7引爆: &f"
                + (plugin.getConfigManager().isSmokeInstant() ? "落地瞬爆" : "投掷引信"));
        if (plugin.getConfigManager().isSmokeHealEnabled()) {
            lore.add("&7烟雾内回血: &a"
                    + trim(plugin.getConfigManager().getSmokeHealPerSecond()) + " &7点/秒");
        } else {
            lore.add("&7烟雾内回血: &c已关闭");
        }
        lore.add("&8&m----------------");
        lore.add("&7右键 &8» &f" + (plugin.getConfigManager().isSmokeInstant()
                ? "原地起烟" : "投掷"));
        lore.add("&8&m----------------");

        ItemUtil.applyNameAndLore(meta,
                plugin.getConfigManager().getSmokeDisplayName(), lore);
        item.setItemMeta(meta);
        return item;
    }

    /**
     * 判断一个物品是不是烟雾弹。
     *
     * @param item 目标物品
     * @return 是烟雾弹返回 true
     */
    public boolean isSmokeGrenade(ItemStack item) {
        return ItemUtil.isSmokeGrenade(item);
    }

    // -----------------------------------------------------------------
    // 引爆
    // -----------------------------------------------------------------

    /**
     * 使用一枚烟雾弹：按配置瞬爆或在视线落点投出投射物。
     *
     * <p>不负责扣物品，由监听器负责。</p>
     *
     * @param player 使用者
     * @return 成功起烟（或成功生成投射物）返回 true
     */
    public boolean detonate(Player player) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        if (plugin.getConfigManager().isSmokeInstant()) {
            // ---- 瞬爆：直接求落点，立刻起烟 ----
            Location target = resolveTarget(player);
            spawnCloud(target, player.getUniqueId());
            playSound(target, plugin.getConfigManager().getSmokeThrowSound(), 0.7F, 1.0F);
            plugin.debug(String.format("%s 瞬爆烟雾弹于 %s",
                    player.getName(), formatLocation(target)));
            return true;
        }
        return throwGrenade(player);
    }

    /**
     * 计算瞬爆烟雾的落点。
     *
     * <p>用 {@link World#rayTraceBlocks} 从眼睛沿视线找第一个方块：
     * 命中就把落点贴到<b>被撞面外侧</b>，这样贴在墙上引爆时烟雾不会埋进墙里；
     * 没命中（对着天空扔）就退到最大射程处。</p>
     *
     * @param player 使用者
     * @return 落点
     */
    private Location resolveTarget(Player player) {
        World world = player.getWorld();
        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection().normalize();
        double range = plugin.getConfigManager().getSmokeThrowRange();

        RayTraceResult hit = world.rayTraceBlocks(eye, direction, range);
        if (hit != null && hit.getHitPosition() != null) {
            Location location = hit.getHitPosition().toLocation(world);
            BlockFace face = hit.getHitBlockFace();
            if (face != null) {
                // 贴到被撞面外侧半格，避免烟雾中心卡在方块里
                location.add(face.getModX() * 0.5D,
                        face.getModY() * 0.5D,
                        face.getModZ() * 0.5D);
            }
            return location;
        }
        // 没打到方块：退到最大射程
        return eye.clone().add(direction.multiply(range));
    }

    /**
     * 投掷模式：生成一枚雪球投射物，落地后起烟。
     *
     * @param player 投掷者
     * @return 成功生成投射物返回 true
     */
    private boolean throwGrenade(Player player) {
        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection().normalize();
        Location spawn = eye.clone().add(direction.clone().multiply(0.6D));

        Snowball projectile;
        try {
            projectile = player.getWorld().spawn(spawn, Snowball.class);
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("生成烟雾弹投射物失败：" + exception.getMessage());
            return false;
        }

        projectile.setShooter(player);
        projectile.setVelocity(direction.multiply(
                plugin.getConfigManager().getSmokeThrowSpeed()));

        tracked.put(projectile.getUniqueId(),
                new TrackedProjectile(player.getUniqueId(),
                        projectile.getLocation().clone()));

        playSound(spawn, plugin.getConfigManager().getSmokeThrowSound(), 0.7F, 1.0F);
        plugin.debug(String.format("%s 投出烟雾弹（速度 %.2f）",
                player.getName(), plugin.getConfigManager().getSmokeThrowSpeed()));
        return true;
    }

    // -----------------------------------------------------------------
    // 事件：拦截右键
    // -----------------------------------------------------------------

    /**
     * 拦截右键，用我们自己的逻辑替代原版雪球投掷。
     *
     * <p>用 {@link EventPriority#LOWEST}：比其它插件都早拿到事件，
     * 保证"手里拿着烟雾弹时右键"一定是我们说了算。</p>
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (!plugin.getConfigManager().isSmokeEnabled()) {
            return;
        }
        // 只处理主手，避免副手同一次点击重复触发
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        if (!player.hasPermission("gunsystem.use")) {
            return;
        }

        ItemStack item = player.getInventory().getItemInMainHand();
        if (!isSmokeGrenade(item)) {
            return;
        }

        // 无论后面做什么都必须取消：否则原版会再吐出一个真雪球
        event.setCancelled(true);

        int cooldownTicks = plugin.getConfigManager().getSmokeThrowCooldownTicks();
        if (cooldownTicks > 0 && player.hasCooldown(item.getType())) {
            // 冷却中：静默忽略（原版物品冷却条已经在提示了）
            return;
        }

        if (!detonate(player)) {
            return;
        }
        consumeOne(player, item);
        if (cooldownTicks > 0) {
            player.setCooldown(item.getType(), cooldownTicks);
        }
    }

    /**
     * 扣掉一个烟雾弹（创造模式不扣，方便测试）。
     *
     * @param player 使用者
     * @param item   手上的物品栈（会被就地修改）
     */
    private void consumeOne(Player player, ItemStack item) {
        if (player.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        int amount = item.getAmount();
        if (amount <= 1) {
            // 用 null 而不是 setAmount(0)，后者会留下一个空物品栈
            player.getInventory().setItemInMainHand(null);
        } else {
            item.setAmount(amount - 1);
        }
    }

    /**
     * 投掷模式：投射物命中方块或实体时，在落点生成烟雾云。
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        Projectile projectile = event.getEntity();
        if (projectile == null) {
            return;
        }
        TrackedProjectile record = tracked.remove(projectile.getUniqueId());
        if (record == null) {
            return; // 不是我们投的雪球
        }
        spawnCloud(resolveLandingLocation(event, projectile), record.ownerId);
    }

    /**
     * 计算投射物的落点（撞方块 → 被撞面外侧；撞实体 → 其位置）。
     *
     * @param event      命中事件
     * @param projectile 投射物实体
     * @return 落点（世界可能为 null，调用方需判断）
     */
    private Location resolveLandingLocation(ProjectileHitEvent event, Projectile projectile) {
        if (event.getHitBlock() != null) {
            Location landing = event.getHitBlock().getLocation().add(0.5D, 0.5D, 0.5D);
            BlockFace face = event.getHitBlockFace();
            if (face != null) {
                landing.add(face.getModX() * 0.5D, face.getModY() * 0.5D, face.getModZ() * 0.5D);
            }
            return landing;
        }
        if (event.getHitEntity() != null) {
            return event.getHitEntity().getLocation().add(0.0D, 0.5D, 0.0D);
        }
        return projectile.getLocation();
    }

    /**
     * 在指定位置生成一团烟雾。
     *
     * @param location 落点
     * @param ownerId  使用者 UUID（用于"不回血给自己"的判定）
     */
    private void spawnCloud(Location location, UUID ownerId) {
        if (location == null || location.getWorld() == null) {
            return;
        }
        // 超出上限时丢掉最旧的一朵，防止粒子无限堆积
        while (clouds.size() >= MAX_CLOUDS) {
            clouds.remove(0);
        }
        SmokeCloud cloud = new SmokeCloud(location.clone(), ownerId);
        clouds.add(cloud);

        playSound(location, plugin.getConfigManager().getSmokeBurstSound(), 0.9F, 0.9F);

        // 瞬爆要有视觉冲击：立刻补一帧浓烟，不等下一个 tick
        emitParticlesSafely(cloud);

        plugin.debug("烟雾云生成于 " + formatLocation(location)
                + "（当前 " + clouds.size() + " 朵）");
    }

    // -----------------------------------------------------------------
    // 每 tick 维护
    // -----------------------------------------------------------------

    /**
     * 每 tick 的维护逻辑：投掷模式下的投射物兜底 + 所有烟雾云的粒子与回血。
     */
    private void tick() {
        tickProjectiles();
        tickClouds();
    }

    /**
     * 维护在飞的投射物（仅投掷模式）。
     */
    private void tickProjectiles() {
        if (tracked.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, TrackedProjectile>> iterator = tracked.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, TrackedProjectile> entry = iterator.next();
            TrackedProjectile record = entry.getValue();

            Entity entity = plugin.getServer().getEntity(entry.getKey());
            if (entity == null || !entity.isValid()) {
                // 实体已经没了：被撞击事件消费掉的情况记录早就 remove 了，
                // 走不到这里；这里只处理被外部清掉的，不补烟雾。
                iterator.remove();
                plugin.debug("烟雾弹投射物提前消失（未命中任何方块）");
                continue;
            }

            record.ageTicks++;
            record.lastLocation = entity.getLocation().clone();

            if (record.ageTicks > PROJECTILE_EXPIRY_TICKS) {
                entity.remove();
                iterator.remove();
                spawnCloud(record.lastLocation, record.ownerId);
            }
        }
    }

    /**
     * 维护所有烟雾云：<b>先回血、后粒子</b>，各自独立捕获异常。
     *
     * <p>顺序与 try/catch 都是刻意的，见类注释里的"任务健壮性"说明：
     * 只有这样才能保证"粒子出问题时回血照常生效"，
     * 并且任何异常都不会让这个每 tick 的任务被 Bukkit 永久取消。</p>
     */
    private void tickClouds() {
        if (clouds.isEmpty()) {
            return;
        }
        int durationTicks = plugin.getConfigManager().getSmokeDurationTicks();
        int particleInterval = plugin.getConfigManager().getSmokeParticleIntervalTicks();
        int healInterval = plugin.getConfigManager().getSmokeHealIntervalTicks();
        boolean healEnabled = plugin.getConfigManager().isSmokeHealEnabled();

        Iterator<SmokeCloud> iterator = clouds.iterator();
        while (iterator.hasNext()) {
            SmokeCloud cloud = iterator.next();

            // 世界被卸载了 → 直接丢弃
            if (cloud.center.getWorld() == null) {
                iterator.remove();
                continue;
            }
            if (cloud.ageTicks >= durationTicks) {
                iterator.remove();
                continue;
            }

            cloud.ageTicks++;

            // ---- 1) 回血（最重要，放最前面）----
            if (healEnabled && cloud.ageTicks % healInterval == 0) {
                try {
                    healInside(cloud);
                } catch (Throwable throwable) {
                    if (!healErrorLogged) {
                        healErrorLogged = true;
                        plugin.getLogger().warning("烟雾弹回血出现异常（后续会继续尝试）："
                                + throwable);
                    }
                }
            }

            // ---- 2) 粒子 ----
            if (cloud.ageTicks % particleInterval == 0) {
                emitParticlesSafely(cloud);
            }
        }
    }

    // -----------------------------------------------------------------
    // 粒子
    // -----------------------------------------------------------------

    /**
     * 带异常保护的粒子发射。
     *
     * <p>粒子涉及客户端资源，是最容易"因为一个参数不对就抛异常"的地方，
     * 因此单独包一层，绝不让它影响到回血或整个 tick 任务。</p>
     *
     * @param cloud 目标烟雾云
     */
    private void emitParticlesSafely(SmokeCloud cloud) {
        try {
            emitParticles(cloud);
        } catch (Throwable throwable) {
            if (!particleErrorLogged) {
                particleErrorLogged = true;
                plugin.getLogger().warning("烟雾弹粒子出现异常（已改用简化发射）："
                        + throwable);
            }
            // 退化方案：只在一个点撒一把主粒子，保证"看得见烟"
            try {
                World world = cloud.center.getWorld();
                if (world != null) {
                    world.spawnParticle(plugin.getConfigManager().getSmokeParticle(),
                            cloud.center, 20, 0.5D, 0.5D, 0.5D, 0.01D);
                }
            } catch (Throwable ignored) {
                // 连退化方案都失败就彻底放弃粒子，但回血不受影响
            }
        }
    }

    /**
     * 在烟雾云范围内发射浓烟粒子。
     *
     * <p>按 {@code smoke.cloud.layers} 分几层，越往上半径越小，
     * 堆成"上小下大的半球"；每层可以再叠一层 {@code extra-particle}
     * （默认 {@code SMOKE_LARGE}）让烟更实、更浓。</p>
     *
     * <p><b>每次发射只发几个数据包</b>，比"每个粒子一次 spawnParticle"省得多。</p>
     *
     * @param cloud 目标烟雾云
     */
    private void emitParticles(SmokeCloud cloud) {
        World world = cloud.center.getWorld();
        if (world == null) {
            return;
        }
        Particle particle = plugin.getConfigManager().getSmokeParticle();
        Particle extra = plugin.getConfigManager().getSmokeExtraParticle();
        double radius = plugin.getConfigManager().getSmokeRadius();
        int layers = plugin.getConfigManager().getSmokeLayers();
        int total = plugin.getConfigManager().getSmokeParticleCount();
        double speed = plugin.getConfigManager().getSmokeParticleSpeed();

        int perLayer = Math.max(1, total / layers);
        for (int layer = 0; layer < layers; layer++) {
            // t: 0（贴地）→ 1（顶部）
            double t = layers <= 1 ? 0.0D : layer / (double) (layers - 1);
            double yOffset = t * radius * 0.9D;
            // sqrt 让底部半径保持得久、顶部快速收缩，更像真实烟团
            double layerRadius = radius * Math.sqrt(Math.max(0.05D, 1.0D - t * 0.8D));

            world.spawnParticle(particle,
                    cloud.center.getX(),
                    cloud.center.getY() + yOffset,
                    cloud.center.getZ(),
                    perLayer,
                    layerRadius, 0.3D, layerRadius,
                    speed);

            // 第二层大烟：只取一半数量、更小的扩散，用来压实观感
            if (extra != null) {
                world.spawnParticle(extra,
                        cloud.center.getX(),
                        cloud.center.getY() + yOffset,
                        cloud.center.getZ(),
                        Math.max(1, perLayer / 2),
                        layerRadius * 0.7D, 0.25D, layerRadius * 0.7D,
                        speed);
            }
        }
    }

    // -----------------------------------------------------------------
    // 回血
    // -----------------------------------------------------------------

    /**
     * 给烟雾云范围内的生物回血。
     *
     * <p>玩家与非玩家生物分两条路径，<b>玩家直接遍历 {@code world.getPlayers()}</b>：
     * 这比依赖"附近实体查询"的边界计算可靠得多，也是之前回血不生效时
     * 首先要排除的环节。</p>
     *
     * @param cloud 目标烟雾云
     */
    private void healInside(SmokeCloud cloud) {
        World world = cloud.center.getWorld();
        if (world == null) {
            return;
        }
        double amount = plugin.getConfigManager().getSmokeHealPerInterval();
        if (amount <= 0.0D) {
            return;
        }
        double radius = plugin.getConfigManager().getSmokeRadius();
        double radiusSquared = radius * radius;
        boolean healThrower = plugin.getConfigManager().isSmokeHealThrower();
        boolean heartParticles = plugin.getConfigManager().isSmokeHealHeartParticles();

        // ---- 玩家：直接遍历在线玩家 ----
        if (plugin.getConfigManager().isSmokeAffectPlayers()) {
            for (Player player : world.getPlayers()) {
                healOne(player, cloud, radius, radiusSquared, amount,
                        healThrower, heartParticles);
            }
        }

        // ---- 非玩家生物 ----
        if (plugin.getConfigManager().isSmokeAffectMobs()) {
            for (Entity entity : world.getNearbyEntities(cloud.center, radius, radius, radius)) {
                if (entity instanceof Player || !(entity instanceof LivingEntity)) {
                    continue;
                }
                healOne((LivingEntity) entity, cloud, radius, radiusSquared, amount,
                        true, heartParticles);
            }
        }
    }

    /**
     * 治疗单个生物（如果它在烟雾范围内且没满血）。
     *
     * <h3>为什么用"圆柱体"而不是"球体"判定</h3>
     * <p>早先用的是 3D 球体（`躯干中心.distanceSquared(云心) &lt;= 半径²`），
     * 结果出现了一个很别扭的现象：<b>只有把烟雾弹扔在自己脚下才回血</b>。
     * 原因是球体判定对<b>高度差</b>同样敏感——烟雾落点和玩家之间只要有几格
     * 高低差（站在坡上/台阶上、烟雾落在地面而人在上方，或者反过来），
     * 水平方向明明就在烟里，3D 距离却超了半径，于是判不到。</p>
     * <p>现在改成圆柱体：</p>
     * <ul>
     *   <li>水平方向（X/Z）距离 ≤ 半径 —— 决定"在不在烟里"</li>
     *   <li>垂直方向（Y）偏差 ≤ 半径 —— 宽松的容差，不会因为几格高低差就失效</li>
     * </ul>
     * <p>这符合玩家的直觉：<b>站在烟柱里就该回血</b>，不管脚底和烟雾落点是否完全同高。</p>
     *
     * @param living        目标生物
     * @param cloud         烟雾云
     * @param radius        半径（同时作为垂直容差）
     * @param radiusSquared 半径的平方
     * @param amount        本次回复量
     * @param allowThrower  是否允许治疗使用者自己
     * @param heartFx       是否生成心形粒子
     */
    private void healOne(LivingEntity living, SmokeCloud cloud, double radius,
                         double radiusSquared, double amount,
                         boolean allowThrower, boolean heartFx) {
        if (living == null || living.isDead() || !living.isValid()) {
            return;
        }
        if (!allowThrower && living.getUniqueId().equals(cloud.ownerId)) {
            return;
        }

        // 用躯干中心做水平判定：站在云边缘、身体探进烟里的玩家也算
        Location torso = living.getLocation()
                .add(0.0D, living.getHeight() * 0.5D, 0.0D);

        double dx = torso.getX() - cloud.center.getX();
        double dz = torso.getZ() - cloud.center.getZ();
        if (dx * dx + dz * dz > radiusSquared) {
            return; // 水平方向就不在烟里
        }
        if (Math.abs(torso.getY() - cloud.center.getY()) > radius) {
            return; // 垂直方向偏得太远（比如烟雾在头顶 10 格处）
        }

        double maxHealth = resolveMaxHealth(living);
        double currentHealth = living.getHealth();
        // 已经满血 / 已经倒地就不处理（setHealth(0) 会直接把生物杀死）
        if (currentHealth <= 0.0D || currentHealth >= maxHealth) {
            return;
        }

        living.setHealth(Math.min(maxHealth, currentHealth + amount));

        // 让玩家看得见"在回血"
        if (heartFx && living.getWorld() != null) {
            living.getWorld().spawnParticle(Particle.HEART,
                    living.getLocation().add(0.0D, living.getHeight() * 0.8D, 0.0D),
                    1, 0.35D, 0.35D, 0.35D, 0.0D);
        }
    }

    /**
     * 读取生物的最大生命值。
     *
     * <p>用 {@link Attribute#GENERIC_MAX_HEALTH} 而不是已废弃的
     * {@code Damageable#getMaxHealth()}，这样被服务器加过血量的 Boss
     * 也能正确补满。</p>
     *
     * @param living 目标生物
     * @return 最大生命值；拿不到属性时退回原版默认的 20
     */
    private static double resolveMaxHealth(LivingEntity living) {
        AttributeInstance attribute = living.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        if (attribute != null) {
            double value = attribute.getValue();
            if (value > 0.0D) {
                return value;
            }
        }
        return 20.0D;
    }

    // -----------------------------------------------------------------
    // 工具
    // -----------------------------------------------------------------

    /**
     * 播放音效（解析失败静默跳过）。
     *
     * @param location 播放位置
     * @param soundId  配置里的音效名
     * @param volume   音量
     * @param pitch    音高
     */
    private void playSound(Location location, String soundId, float volume, float pitch) {
        if (location == null || location.getWorld() == null) {
            return;
        }
        Sound sound = plugin.resolveSound(soundId);
        if (sound == null) {
            return;
        }
        location.getWorld().playSound(location, sound, volume, pitch);
    }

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

    /**
     * 去掉小数末尾的 0（12.0 → 12，12.5 保持 12.5），用于 Lore 展示。
     *
     * @param value 数值
     * @return 紧凑的文本
     */
    private static String trim(double value) {
        if (Math.abs(value - Math.rint(value)) < 1.0E-6D) {
            return String.valueOf((long) Math.rint(value));
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /** @return 当前在飞的烟雾弹数量（调试用）。 */
    public int getTrackedCount() {
        return tracked.size();
    }

    /** @return 当前生效中的烟雾云数量（调试用）。 */
    public int getActiveCloudCount() {
        return clouds.size();
    }

    // -----------------------------------------------------------------
    // 内部类
    // -----------------------------------------------------------------

    /** 一枚在飞的烟雾弹记录（仅投掷模式）。 */
    private static class TrackedProjectile {

        /** 投掷者 UUID。 */
        private final UUID ownerId;

        /** 出生后经过的 tick 数，用于超时兜底。 */
        private int ageTicks;

        /** 最后已知位置，超时时用来补烟雾。 */
        private Location lastLocation;

        private TrackedProjectile(UUID ownerId, Location lastLocation) {
            this.ownerId = ownerId;
            this.lastLocation = lastLocation;
        }
    }

    /** 一朵生效中的烟雾云。 */
    private static class SmokeCloud {

        /** 云心（落点），固定不变。 */
        private final Location center;

        /** 使用者 UUID，用于"是否治疗自己"的判定。 */
        private final UUID ownerId;

        /** 已经存在的 tick 数。 */
        private int ageTicks;

        private SmokeCloud(Location center, UUID ownerId) {
            this.center = center;
            this.ownerId = ownerId;
        }
    }
}
