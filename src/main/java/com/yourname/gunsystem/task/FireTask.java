package com.yourname.gunsystem.task;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.bullet.BulletManager;
import com.yourname.gunsystem.bullet.BulletType;
import com.yourname.gunsystem.util.MessageUtil;
import com.yourname.gunsystem.weapon.Gun;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 开火任务：负责射线检测、穿透、伤害计算与命中反馈。
 *
 * <p>本类不继承 BukkitRunnable，而是作为一次"开火动作"的纯逻辑封装。
 * 原因：射线检测必须在同一 tick 内完成才有准确的手感；如果用 BukkitRunnable
 * 每 tick 步进几格，子弹飞行会有明显延迟且难以处理穿透。
 * 这里用"手动步进 + 实体碰撞箱检测"的方式，在一个 tick 内算完整条弹道。
 *
 * <h3>射线检测算法</h3>
 * <ol>
 *   <li>从玩家眼睛位置沿视线方向，以 {@link #STEP_SIZE} 格为步长前进</li>
 *   <li>每步检查该点是否落在某个实体的碰撞箱（BoundingBox）内</li>
 *   <li>同时对玩家前方的方块做 {@link World#rayTraceBlocks}，取更近的命中点</li>
 *   <li>命中实体后按枪械穿透属性继续前进（跳过已命中的实体，避免重复伤害）</li>
 *   <li>每一步都 spawnParticle 画出弹道，视觉上形成一条弹迹</li>
 * </ol>
 */
public class FireTask {

    /** 射线步进精度（格）。越小越精确，但计算量越大；0.25 是精度与性能的平衡点。 */
    private static final double STEP_SIZE = 0.25D;

    /** 每步之间调用 rayTraceBlocks 的距离间隔（格）。避免每步都做方块检测拖慢性能。 */
    private static final double BLOCK_CHECK_INTERVAL = 1.0D;

    /** 子弹飞行轨迹粒子，玩家看到的就是"弹道"。 */
    private static final Particle TRAIL_PARTICLE = Particle.CRIT;

    /**
     * 弹道粒子之间的间隔（格）。
     *
     * <p>0.25 格的步进精度是给碰撞检测用的，但粒子不能按这个密度生成——
     * 100 格射程会产生 400 个粒子并沿视线铺开，第一人称下几乎糊满屏幕。
     * 这里单独用 2.5 格作为粒子的间隔，弹道依然清晰可见但不挡视野。
     */
    private static final double TRAIL_SPACING = 2.5D;

    /**
     * 枪口安全距离（格）：这个距离内不生成弹道粒子。
     *
     * <p>玩家眼睛就在射线上，近距离的粒子会直接糊在镜头上。
     * 超过这段距离再开始画弹道，第一人称视野就干净了。
     */
    private static final double MUZZLE_SAFE_DISTANCE = 2.0D;

    private final GunSystem plugin;
    private final Player shooter;
    private final Gun gun;
    private final BulletType bulletType;
    private final World world;

    /** 开火起点（玩家眼睛位置）。 */
    private final Location origin;

    /** 归一化后的射击方向。 */
    private final Vector direction;

    /** 已经命中过的实体，防止穿透时对同一个目标重复造成伤害。 */
    private final Set<java.util.UUID> hitEntities = new HashSet<>();

    /**
     * 记录每一次命中，供后续扩展（如击杀统计、聊天栏反馈）使用。
     */
    private final List<HitRecord> hits = new ArrayList<>();

    public FireTask(GunSystem plugin, Player shooter, Gun gun, BulletType bulletType) {
        this.plugin = plugin;
        this.shooter = shooter;
        this.gun = gun;
        this.bulletType = bulletType;
        this.world = shooter.getWorld();
        this.origin = shooter.getEyeLocation().clone();
        this.direction = shooter.getEyeLocation().getDirection().normalize();
    }

    /**
     * 执行一次完整的开火射线检测。
     *
     * <p>由 {@link com.yourname.gunsystem.listener.ShootListener} 在通过冷却与弹药
     * 检查后调用。
     *
     * @return 命中记录列表（可能为空）
     */
    public List<HitRecord> fire() {
        // 瞄准时提升有效射程（端枪更稳，打得更远）
        double maxRange = plugin.getAimManager().modifyRange(shooter, gun.getRange());
        // 允许穿透的敌人数（0 表示打中第一个就停）
        int maxPenetrations = gun.getPenetration();
        double bulletBonus = plugin.getBulletManager().getDamageBonus(bulletType);
        List<PotionEffect> hitEffects = plugin.getBulletManager().getHitEffects(bulletType);

        int hitCount = 0;          // 已命中实体数
        double traveled = 0.0D;    // 已飞行距离
        double nextBlockCheck = 0.0D;
        double nextTrailPoint = MUZZLE_SAFE_DISTANCE; // 下一个弹道粒子的位置

        // 枪口火焰：从玩家眼睛稍前方开始，避免粒子糊在自己脸上
        spawnMuzzleFlash();

        while (traveled < maxRange) {
            traveled += STEP_SIZE;

            // 当前采样点
            Location point = origin.clone().add(direction.clone().multiply(traveled));

            // ---------------- 1. 实体碰撞箱检测 ----------------
            Entity target = findEntityAt(point);

            if (target != null && !hitEntities.contains(target.getUniqueId())) {
                // 计算实际命中距离，用于距离衰减
                double hitDistance = origin.distance(target.getLocation().add(0, target.getHeight() / 2.0D, 0));
                if (hitDistance > maxRange) {
                    hitDistance = traveled;
                }

                // 记录并造成伤害（穿透衰减按 hitCount 递增）
                HitRecord record = applyHit(target, hitDistance, hitCount, bulletBonus, hitEffects);
                hits.add(record);
                hitEntities.add(target.getUniqueId());
                hitCount++;

                // 命中点粒子
                spawnHitParticles(point, true);

                // 穿透判断：已命中数 > 允许穿透数时停止
                // 穿透 0 → 命中第 1 个就停；穿透 1 → 可以再打中第 2 个
                if (hitCount > maxPenetrations) {
                    break;
                }
            }

            // ---------------- 2. 方块碰撞检测 ----------------
            if (traveled >= nextBlockCheck) {
                nextBlockCheck = traveled + BLOCK_CHECK_INTERVAL;
                RayTraceResult blockHit = world.rayTraceBlocks(origin, direction, traveled);
                if (blockHit != null && blockHit.getHitBlock() != null) {
                    Location hitLocation = blockHit.getHitPosition().toLocation(world);
                    spawnHitParticles(hitLocation, false);
                    playSound(origin, gun.getSounds().getHitBlock(), 1.0F, 1.2F);
                    // 命中方块后弹道终止（不穿透方块）
                    break;
                }
            }

            // ---------------- 3. 绘制弹道 ----------------
            // 关键：不再每个采样点都生成粒子（0.25 格一个会让百格射程产生
            // 400 个粒子，全部沿着视线方向铺开，严重遮挡摄像机视野）。
            // 改为按固定间隔生成，并且跳过玩家身边的一段距离，
            // 保证第一人称视角下"眼前是干净的"。
            if (traveled <= maxRange && traveled >= MUZZLE_SAFE_DISTANCE
                    && traveled >= nextTrailPoint) {
                nextTrailPoint = traveled + TRAIL_SPACING;
                world.spawnParticle(TRAIL_PARTICLE, point, 1, 0.0D, 0.0D, 0.0D, 0.0D);
            }
        }

        // 打空时在射程末端补一个消散烟点，方便判断射程
        if (hits.isEmpty() && traveled >= maxRange) {
            Location end = origin.clone().add(direction.clone().multiply(maxRange));
            world.spawnParticle(Particle.SMOKE_NORMAL, end, 2, 0.05D, 0.05D, 0.05D, 0.0D);
        }

        applyRecoil();
        return hits;
    }

    // -----------------------------------------------------------------
    // 实体查找
    // -----------------------------------------------------------------

    /**
     * 查找位于指定采样点内的可命中实体。
     *
     * <p>关键点：不是简单地比较"实体中心与射线的距离"，而是用
     * {@link Entity#getBoundingBox()} 的膨胀判定，因此能正确打到
     * 玩家的头、脚、以及末影龙等大型实体的任意部位。
     *
     * <p>过滤规则：
     * <ul>
     *   <li>必须是 {@link LivingEntity}（子弹只伤害生物）</li>
     *   <li>必须存活且未被移除</li>
     *   <li>不能是开枪者自己</li>
     *   <li>不能是创造模式/无敌的玩家</li>
     *   <li>不能已经在本次开火中被命中过（穿透去重）</li>
     * </ul>
     *
     * @param point 采样点
     * @return 命中的实体；没打中返回 null
     */
    private Entity findEntityAt(Location point) {
        // 碰撞箱略微膨胀，模拟子弹的体积，避免"擦边"判定过严
        double expand = STEP_SIZE;
        for (Entity entity : world.getNearbyEntities(point, expand + 0.5D, expand + 0.5D, expand + 0.5D)) {
            if (!(entity instanceof LivingEntity)) {
                continue;
            }
            if (entity.isDead() || !entity.isValid()) {
                continue;
            }
            if (entity.getUniqueId().equals(shooter.getUniqueId())) {
                continue; // 不要打到自己
            }
            if (hitEntities.contains(entity.getUniqueId())) {
                continue; // 穿透时不要重复命中同一个目标
            }
            if (entity instanceof Player) {
                Player target = (Player) entity;
                if (target.isDead() || target.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
                    continue;
                }
                // 创造模式玩家不受枪械伤害，避免误伤管理员
                if (target.getGameMode() == org.bukkit.GameMode.CREATIVE) {
                    continue;
                }
                // 尊重其它插件的无敌标记
                if (target.isInvulnerable()) {
                    continue;
                }
            }
            if (entity.isInvulnerable()) {
                continue;
            }

            // 用碰撞箱做精确判定：把采样点当成一个极小的 AABB 去和实体碰撞箱求交集
            org.bukkit.util.BoundingBox sample = org.bukkit.util.BoundingBox.of(
                    point.clone().subtract(expand / 2.0D, expand / 2.0D, expand / 2.0D),
                    expand, expand, expand);
            if (entity.getBoundingBox().overlaps(sample)) {
                return entity;
            }
        }
        return null;
    }

    // -----------------------------------------------------------------
    // 命中处理
    // -----------------------------------------------------------------

    /**
     * 对命中目标造成伤害并施加子弹效果。
     *
     * @param target          被命中的实体
     * @param distance        命中距离（格），用于距离衰减
     * @param hitIndex        命中序号（0 = 第一个目标，穿透时递增），用于穿透衰减
     * @param bulletBonus     子弹伤害加成
     * @param hitEffects      命中时施加的药水效果
     * @return 命中记录
     */
    private HitRecord applyHit(Entity target, double distance, int hitIndex,
                               double bulletBonus, List<PotionEffect> hitEffects) {
        // 最终伤害 = (基础伤害 + 子弹加成) × 距离衰减 × 穿透衰减
        double damage = gun.calculateDamage(bulletBonus, distance, hitIndex);
        double falloff = gun.getFalloffMultiplier(distance);
        double penetrationFalloff = gun.getPenetrationMultiplier(hitIndex);

        LivingEntity living = (LivingEntity) target;

        // ---- 无敌帧处理（按比例缩短，而不是彻底取消） ----
        // 原版机制：实体受伤后 invulnerableTime 被设为 20，而伤害判定要求
        // invulnerableTime <= 10 才会生效。也就是说原版的免疫窗口是 10 tick
        // （0.5 秒），期间再次受伤会被忽略。
        //
        // 旧版本直接把它清零，等于"每一发都必定生效"。步枪 8 发/秒时实际
        // DPS 会远超设计值（超模），因此改为可配置的缩短比例：
        //   免疫窗口 = (最大无敌时间 / 2) × (1 - 缩短比例)
        // 默认缩短 0.5 → 窗口从 10 tick 降到 5 tick；设为 1.0 才等价于旧版。
        //
        // 实现方式：受击后把计时器设为 "阈值 + 目标窗口"。这样当它自然衰减
        // 到阈值时刚好过了目标窗口，下一发即可生效，精确控制限流节奏。
        double reduction = plugin.getConfigManager().getInvulnerabilityReduction();
        int maximumTicks = Math.max(1, living.getMaximumNoDamageTicks());
        int threshold = maximumTicks / 2;
        int windowTicks = (int) Math.round(threshold * (1.0D - reduction));

        // 让开枪者成为伤害来源，这样击杀信息、掉落归属都正确
        // 注意：Bukkit 的 LivingEntity#damage 返回 void，无法得知伤害是否真的生效。
        // 所以这里对比伤害前后的血量（含吸收护盾），用来判断这一发是否真的打进去了。
        // 这一点很重要：被无敌帧挡下的那一发不能触发受击反馈，否则目标会"没掉血却挨了抖屏"。
        double healthBefore = living.getHealth() + living.getAbsorptionAmount();
        living.damage(damage, shooter);
        double healthAfter = living.getHealth() + living.getAbsorptionAmount();
        boolean landed = healthAfter < healthBefore - 1.0E-4D;

        if (reduction > 0.0D) {
            // threshold + windowTicks 永远不超过原版的 maximumTicks，
            // 因此绝不会比原版更"耐打"，只会更早解除免疫。
            living.setNoDamageTicks(Math.min(maximumTicks, threshold + windowTicks));
        }

        // ---- 受击屏幕反馈 ----
        // 只对"被子弹打中的其它玩家"生效：不打自己（自伤/流弹），
        // 也不给生物加（生物没有屏幕）。
        if (landed && target instanceof Player && !target.equals(shooter)) {
            plugin.getRecoilManager().applyHitFeedback((Player) target);
        }

        // 施加子弹的特殊效果（狙击弹：2 秒缓慢 I）
        if (hitEffects != null && !hitEffects.isEmpty()) {
            for (PotionEffect effect : hitEffects) {
                living.addPotionEffect(effect);
            }
        }

        // 命中音效 + 反馈
        playSound(shooter.getLocation(), gun.getSounds().getHitEntity(), 1.0F, 1.0F);

        plugin.debug(String.format(
                "%s 用 %s 命中 %s，距离 %.2f 格，衰减 %.2f，穿透衰减 %.2f，"
                        + "无敌窗口 %d tick，最终伤害 %.2f",
                shooter.getName(), gun.getType().getConfigKey(), target.getName(),
                distance, falloff, penetrationFalloff, windowTicks, damage));

        return new HitRecord(target, distance, damage, falloff, penetrationFalloff, hitIndex);
    }

    // -----------------------------------------------------------------
    // 视觉与音效反馈
    // -----------------------------------------------------------------

    /**
     * 生成枪口火焰粒子。
     *
     * <p>位置在玩家眼睛<b>前方 1.2 格</b>（而不是紧贴脸部的 0.6 格），
     * 并且把数量和扩散都压到最低——枪口特效是第一人称下最容易糊屏的东西，
     * 所以这里只保留一点点火花作为开火反馈，视野基本不受影响。
     * 想完全关掉可以把 config 的 settings.hit-particles 设为 false。
     */
    private void spawnMuzzleFlash() {
        if (!plugin.getConfigManager().isHitParticles()) {
            return;
        }
        // 推到眼睛前方足够远，避免粒子占据镜头中心
        Location muzzle = origin.clone().add(direction.clone().multiply(1.2D));
        // 只留 2 颗火焰，扩散收到很小
        world.spawnParticle(Particle.FLAME, muzzle, 2, 0.02D, 0.02D, 0.02D, 0.0D);
    }

    /**
     * 生成命中粒子。
     *
     * @param location  命中位置
     * @param onEntity  true = 命中实体（血粒子），false = 命中方块（火花粒子）
     */
    private void spawnHitParticles(Location location, boolean onEntity) {
        if (!plugin.getConfigManager().isHitParticles()) {
            return;
        }
        if (onEntity) {
            // 命中实体：用方块碎屑模拟血花
            world.spawnParticle(Particle.BLOCK_CRACK, location, 12, 0.2D, 0.2D, 0.2D, 0.1D,
                    org.bukkit.Material.REDSTONE_BLOCK.createBlockData());
        } else {
            // 命中方块：火花 + 石屑
            world.spawnParticle(Particle.CRIT, location, 15, 0.15D, 0.15D, 0.15D, 0.15D);
            world.spawnParticle(Particle.BLOCK_CRACK, location, 10, 0.2D, 0.2D, 0.2D, 0.1D,
                    org.bukkit.Material.STONE.createBlockData());
            // 1.20.1 中 playEffect 未废弃，用来播放方块破碎动画更有打击感
            world.playEffect(location, Effect.STEP_SOUND, org.bukkit.Material.STONE);
        }
    }

    /**
     * 应用后坐力：只改变玩家的**视角（俯仰角）**，绝不碰位置。
     *
     * <p>之前用 {@code shooter.teleport(location)} 实现是有严重问题的：
     * teleport 会重置玩家的移动状态，导致玩家在跳跃/下落时被"定"在空中
     * （也就是能玩滞空），而且会打断冲刺、影响骑乘与载具。
     * 正确做法是用 Paper 的视角 API 单独设置俯仰角。
     *
     * <p>后坐力模型（模拟真实压枪手感）：
     * <ol>
     *   <li><b>基础后坐力</b>：来自 config 的 weapons.&lt;枪&gt;.recoil</li>
     *   <li><b>连发累积</b>：每连续射击 {@code recoil-growth-interval} 发
     *       （默认 5 发），后坐力额外增加 {@code recoil-growth-percent}
     *       （默认 1%），模拟连射越来越难压</li>
     *   <li><b>自动压枪</b>：每次射击后记录一个"待恢复的抬枪量"，
     *       由 {@link com.yourname.gunsystem.weapon.RecoilManager} 在随后的
     *       tick 里平滑地把视角压回去，玩家看到的就是枪口上跳后自然回落</li>
     * </ol>
     */
    private void applyRecoil() {
        // ---- 开火镜头抖动 ----
        // 与后坐力相互独立：即使 recoil.enabled = false，抖动依然按
        // camera.fire-shake 的配置生效（反之亦然）。
        plugin.getRecoilManager().applyFireShake(shooter, gun);

        if (!plugin.getConfigManager().isRecoilEnabled()) {
            return;
        }
        double baseRecoil = gun.getRecoil();
        if (baseRecoil <= 0.0D) {
            return;
        }

        // 交给 RecoilManager 统一处理累积、上跳与自动压枪
        plugin.getRecoilManager().applyRecoil(shooter, gun);
    }

    /**
     * 播放音效，音效名无效时静默忽略（不影响开火流程）。
     *
     * @param location  播放位置
     * @param soundName 音效名称（来自 config.yml）
     * @param volume    音量
     * @param pitch     音调
     */
    private void playSound(Location location, String soundName, float volume, float pitch) {
        Sound sound = resolveSound(soundName);
        if (sound == null || location == null) {
            return;
        }
        location.getWorld().playSound(location, sound, volume, pitch);
    }

    /**
     * 把配置里的音效名解析成 {@link Sound}。
     *
     * <p>解析顺序：
     * <ol>
     *   <li>作为枚举名精确匹配（如 "ENTITY_ARROW_HIT"）</li>
     *   <li>作为命名空间键匹配（如 "minecraft:entity.arrow.hit"）</li>
     *   <li>作为键名匹配（如 "entity.arrow.hit" → 转大写加下划线）</li>
     * </ol>
     *
     * @param name 音效名
     * @return Sound；无法解析时返回 null
     */
    @SuppressWarnings("deprecation")
    private static Sound resolveSound(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String trimmed = name.trim();

        // 1) 枚举名精确匹配
        try {
            return Sound.valueOf(trimmed.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            // 继续尝试其它写法
        }

        // 2) 命名空间键写法：minecraft:entity.arrow.hit
        org.bukkit.NamespacedKey key = org.bukkit.NamespacedKey.fromString(trimmed.toLowerCase(java.util.Locale.ROOT));
        if (key != null) {
            Sound byKey = org.bukkit.Registry.SOUNDS.get(key);
            if (byKey != null) {
                return byKey;
            }
        }

        // 3) 键名写法：entity.arrow.hit → ENTITY_ARROW_HIT
        String asEnum = trimmed.toUpperCase(java.util.Locale.ROOT)
                .replace('.', '_')
                .replace(':', '_');
        try {
            return Sound.valueOf(asEnum);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    // -----------------------------------------------------------------
    // 命中记录
    // -----------------------------------------------------------------

    /**
     * 一次命中的详细信息，便于调试与后续扩展。
     */
    public static class HitRecord {

        private final Entity target;
        private final double distance;
        private final double damage;
        private final double falloffMultiplier;
        private final double penetrationMultiplier;
        private final int hitIndex;

        public HitRecord(Entity target, double distance, double damage,
                         double falloffMultiplier, double penetrationMultiplier, int hitIndex) {
            this.target = target;
            this.distance = distance;
            this.damage = damage;
            this.falloffMultiplier = falloffMultiplier;
            this.penetrationMultiplier = penetrationMultiplier;
            this.hitIndex = hitIndex;
        }

        public Entity getTarget() {
            return target;
        }

        public double getDistance() {
            return distance;
        }

        public double getDamage() {
            return damage;
        }

        public double getFalloffMultiplier() {
            return falloffMultiplier;
        }

        public double getPenetrationMultiplier() {
            return penetrationMultiplier;
        }

        public int getHitIndex() {
            return hitIndex;
        }

        /**
         * 生成用于调试/反馈的可读描述。
         *
         * @return 描述文本
         */
        public String describe() {
            return MessageUtil.color("&7命中 &f" + target.getName()
                    + " &7距离 &f" + String.format("%.1f", distance) + "格"
                    + " &7伤害 &c" + String.format("%.1f", damage));
        }
    }
}
