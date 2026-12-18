package com.yourname.gunsystem.config;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.bullet.BulletManager;
import com.yourname.gunsystem.bullet.BulletType;
import com.yourname.gunsystem.weapon.Gun;
import com.yourname.gunsystem.weapon.GunType;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 配置管理器。
 *
 * <p>负责把 config.yml 里的内容解析成 {@link Gun} / {@link BulletManager.BulletData}
 * 数据对象，并提供带默认值的安全读取方法——即使玩家把 config.yml 改坏了，
 * 插件也只会退回默认值并打印警告，而不会抛异常崩溃。
 *
 * <p>config.yml 不存在时，Paper 会从 jar 内的默认配置自动生成一份。
 */
public class ConfigManager {

    private final GunSystem plugin;

    // 缓存的 FileConfiguration，避免反复调用 plugin.getConfig()
    private FileConfiguration config;

    // -----------------------------------------------------------------
    // 全局设置缓存
    // -----------------------------------------------------------------

    private boolean debug;
    private boolean hitParticles;
    private boolean ignoreInvulnerability;

    /**
     * 无敌帧缩短比例（0.0 = 完全原版，0.5 = 窗口减半，1.0 = 完全没有无敌帧）。
     *
     * <p>原版生物受击后有一段无敌窗口，期间同强度的再次伤害会被忽略。
     * 完全取消（旧版行为）会让高射速枪械的实际 DPS 远超设计值，因此改成
     * 可以按比例缩短。
     */
    private double invulnerabilityReduction;
    private boolean actionBarEnabled;
    private int actionBarInterval;

    /**
     * 子弹配方一次合成的默认产出数量（当某条子弹配方没写 result-amount 时使用）。
     *
     * <p>放在 settings 段而不是 recipes 段，是为了不和"配方键"混在一起
     * （recipes 段下的每个键都会被当成一条配方去解析）。
     * 取值范围被收敛到 [1, 64]——64 是单堆上限，更大的值没有意义。
     */
    private int defaultBulletAmount;
    private String reloadBarSymbol;
    private int reloadBarLength;
    private String reloadBarEmptyColor;
    private String reloadBarFillColor;

    // ---- 后坐力设置缓存（只改视角，不影响位置） ----
    private boolean recoilEnabled;
    private int recoilGrowthInterval;
    private double recoilGrowthPercent;
    private double recoilMaxMultiplier;
    private double recoilRecoveryPerTick;
    private double recoilRecoveryPercent;
    private double recoilMaxRecovery;
    private double recoilMaxTotalRaise;
    private long recoilResetMillis;

    // -----------------------------------------------------------------
    // 变焦设置缓存（zoom 段）——需要 ProtocolLib 才能生效
    // -----------------------------------------------------------------

    /** 是否启用真实 FOV 变焦（没有 ProtocolLib 时此项无效）。 */
    private boolean zoomEnabled;

    /** 变焦时是否同时施加缓慢效果（模拟端枪稳定）。 */
    private boolean zoomApplySlow;

    /** 变焦时缓慢效果的等级（0 = 缓慢 I）。 */
    private int zoomSlowAmplifier;

    /** 变焦时缓慢效果的持续时间（tick）。 */
    private int zoomSlowDurationTicks;

    /** 变焦时后坐力倍率（0.55 = 后坐力降低 45%）。 */
    private double zoomRecoilMultiplier;

    /** 变焦时射程倍率。 */
    private double zoomRangeMultiplier;

    /** 允许的最小变焦倍率。 */
    private double zoomMin;

    /** 允许的最大变焦倍率（超过 2.0 会用到负 walkSpeed，属正常现象）。 */
    private double zoomMax;

    /**
     * 变焦状态的重新下发间隔（tick）。
     *
     * <p>服务端在某些时刻（切换维度、重生、其它插件改 abilities）会下发新的
     * Abilities 包，把我们的改写覆盖掉。周期性重发一次可以保证变焦不会"掉"。
     * 设为 0 表示不主动重发。</p>
     */
    private int zoomRefreshIntervalTicks;

    /** 进入瞄准的音效名。 */
    private String zoomInSound;

    /** 退出瞄准的音效名。 */
    private String zoomOutSound;

    // -----------------------------------------------------------------
    // 镜头反馈设置缓存（camera 段）
    // -----------------------------------------------------------------

    /** 开火镜头抖动是否启用。 */
    private boolean fireShakeEnabled;
    /** 开火镜头抖动的基础强度（度）。 */
    private double fireShakeIntensity;
    /** 开火镜头抖动的持续 tick 数。 */
    private int fireShakeDurationTicks;
    /** 开火镜头抖动每 tick 的衰减量。 */
    private double fireShakeDecayPerTick;
    /** 开火镜头抖动中偏航（左右）分量占比。 */
    private double fireShakeYawRatio;
    /** 开火镜头抖动中"向上"分量占比。 */
    private double fireShakePitchUpRatio;

    /** 受击屏幕反馈是否启用。 */
    private boolean hitFeedbackEnabled;
    /** 受击反馈的基础强度（度）。 */
    private double hitFeedbackIntensity;
    /** 受击反馈的持续 tick 数。 */
    private int hitFeedbackDurationTicks;
    /** 受击反馈每 tick 的衰减量。 */
    private double hitFeedbackDecayPerTick;
    /** 受击反馈中偏航（左右）分量占比。 */
    private double hitFeedbackYawRatio;
    /** 受击反馈中"向上"分量占比。 */
    private double hitFeedbackPitchUpRatio;
    /** 受击反馈的音效名。 */
    private String hitFeedbackSound;
    /** 受击反馈音效音量。 */
    private float hitFeedbackVolume;
    /** 受击反馈音效音高。 */
    private float hitFeedbackPitch;

    // -----------------------------------------------------------------
    // 战术盾牌设置缓存（shield 段）
    // -----------------------------------------------------------------

    /** 盾牌功能总开关。 */
    private boolean shieldEnabled;

    /** 是否要求主手拿着枪才响应盾牌按键（避免影响挖矿/放置）。 */
    private boolean shieldRequireGunInMainHand;

    /** 盾牌物品材质。 */
    private Material shieldMaterial;

    /** 盾牌 CustomModelData。 */
    private int shieldCustomModelData;

    /** 盾牌显示名称。 */
    private String shieldDisplayName;

    /** 盾牌最大耐久。 */
    private int shieldMaxDurability;

    /** 举盾时的正面减伤比例。 */
    private double shieldReductionRaised;

    /** 架盾时的正面减伤比例。 */
    private double shieldReductionDeployed;

    /** 正面防护扇形的总张角（度）。 */
    private double shieldArcDegrees;

    /** 每点被挡下的伤害消耗多少耐久。 */
    private double shieldLossPerDamage;

    /** 耐久归零时的行为："disable"（保留破损盾牌）或 "destroy"（直接销毁）。 */
    private String shieldOnBreak;

    /** 是否对爆炸伤害提供减免。 */
    private boolean shieldExplosionEnabled;

    /** 举盾时的爆炸减伤比例。 */
    private double shieldExplosionReductionRaised;

    /** 架盾时的爆炸减伤比例。 */
    private double shieldExplosionReductionDeployed;

    /** 爆炸是否跳过方向判定。 */
    private boolean shieldExplosionIgnoreDirection;

    /** 举盾时的移速倍率。 */
    private double shieldSpeedRaised;

    /** 架盾时的移速倍率（0 = 完全不能移动）。 */
    private double shieldSpeedDeployed;

    /** 允许在举盾状态下开火的枪械配置键；空列表 = 不限制。 */
    private List<String> shieldAllowedGuns;

    /** 举盾时的后坐力倍率。 */
    private double shieldRecoilMultiplier;

    /** 架盾时是否允许开火。 */
    private boolean shieldDeployedAllowShooting;

    /** 是否启用盾击。 */
    private boolean shieldBashEnabled;

    /** 盾击伤害。 */
    private double shieldBashDamage;

    /** 盾击击退强度。 */
    private double shieldBashKnockback;

    /** 盾击距离（格）。 */
    private double shieldBashRange;

    /** 盾击扇形的总张角（度）。 */
    private double shieldBashArcDegrees;

    /** 盾击冷却（tick）。 */
    private int shieldBashCooldownTicks;

    /** 盾击音效名。 */
    private String shieldBashSound;

    /** 修复时恢复的耐久；-1 表示修满。 */
    private int shieldRepairAmount;

    /** 举盾 / 架盾音效名。 */
    private String shieldRaiseSound;

    /** 收盾音效名。 */
    private String shieldLowerSound;

    // -----------------------------------------------------------------
    // 爆炸投射物设置缓存（explosive 段）
    // -----------------------------------------------------------------

    /** 投射物飞行速度（格/tick）。 */
    private double explosiveSpeed;

    /** 引信时间（tick）；撞击方块会提前引爆。 */
    private int explosiveFuseTicks;

    /** 出生后的撞击检测宽限 tick 数（防止贴墙开枪时炸到自己）。 */
    private int explosiveImpactGraceTicks;

    /** 爆炸威力（原版 TNT 是 4.0）。 */
    private float explosivePower;

    /** 爆炸是否破坏方块。<b>默认 false</b>，避免玩家拿它拆家。 */
    private boolean explosiveBreakBlocks;

    /** 爆炸是否点燃方块。 */
    private boolean explosiveSetFire;

    /** 爆炸是否伤害开枪者自己。 */
    private boolean explosiveDamageShooter;

    // -----------------------------------------------------------------
    // 烟雾弹设置缓存（smoke 段）
    // -----------------------------------------------------------------

    /** 烟雾弹总开关。 */
    private boolean smokeEnabled;

    /** 烟雾弹物品材质（默认雪球：右键即可投掷）。 */
    private Material smokeMaterial;

    /** 烟雾弹的 CustomModelData。 */
    private int smokeCustomModelData;

    /** 烟雾弹的显示名称。 */
    private String smokeDisplayName;

    /** 投掷初速度（格/tick）。 */
    private double smokeThrowSpeed;

    /** 是否瞬爆：true = 右键直接在视线落点起烟；false = 投出雪球投射物。 */
    private boolean smokeInstant;

    /** 瞬爆时的最大落点距离（格）。 */
    private double smokeThrowRange;

    /** 投掷冷却（tick），用原版物品冷却显示。 */
    private int smokeThrowCooldownTicks;

    /** 烟雾云半径（格）。同时决定粒子范围与回血范围。 */
    private double smokeRadius;

    /** 烟雾云持续时间（tick）。 */
    private int smokeDurationTicks;

    /** 烟雾粒子类型；配置写错时为 null（只消失视觉效果，不影响回血）。 */
    private org.bukkit.Particle smokeParticle;

    /** 叠加用的第二种粒子（让烟更浓）；配置为空时关闭。 */
    private org.bukkit.Particle smokeExtraParticle;

    /** 每次发射的粒子总数（会平均分到各层）。 */
    private int smokeParticleCount;

    /** 两次粒子发射之间的间隔（tick）。 */
    private int smokeParticleIntervalTicks;

    /** 粒子初速度（让烟雾缓缓上飘）。 */
    private double smokeParticleSpeed;

    /** 粒子分几层堆叠成"半个球"的形状。 */
    private int smokeLayers;

    /** 烟雾是否回血。 */
    private boolean smokeHealEnabled;

    /** 每秒回复的生命值。 */
    private double smokeHealPerSecond;

    /** 每隔多少 tick 结算一次回血。 */
    private int smokeHealIntervalTicks;

    /** 是否治疗烟雾里的玩家。 */
    private boolean smokeAffectPlayers;

    /** 是否治疗烟雾里的非玩家生物。 */
    private boolean smokeAffectMobs;

    /** 是否治疗投掷者本人。 */
    private boolean smokeHealThrower;

    /** 回血时是否生成心形粒子（让玩家看得见在回血）。 */
    private boolean smokeHealHeartParticles;

    /** 投掷音效名。 */
    private String smokeThrowSound;

    /** 烟雾散开瞬间的音效名。 */
    private String smokeBurstSound;

    // 消息缓存：键名 → 原始消息（带 & 颜色代码）
    private final Map<String, String> messages = new LinkedHashMap<>();

    // 配方缓存：配方键（如 "pistol"、"pistol_bullet"）→ 配方定义
    private final Map<String, RecipeDefinition> recipes = new LinkedHashMap<>();

    /**
     * 本次加载是否修复过配置（旧 shape 被换成了新版默认 shape）。
     *
     * <p>为 true 时 {@link #load()} 会在最后把修复结果写回 config.yml，
     * 使修复只发生一次。</p>
     */
    private boolean configRepaired;

    public ConfigManager(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 加载
    // -----------------------------------------------------------------

    /**
     * 加载（或重载）配置。
     *
     * <p>流程：
     * <ol>
     *   <li>如果 data 目录下没有 config.yml，则由 Paper 从 jar 内释放默认配置</li>
     *   <li>读取全局设置与消息</li>
     *   <li>解析配方（在枪械之前解析，因为配方的结果物品就是枪械）</li>
     * </ol>
     * 枪械与子弹的实际数据由 GunManager / BulletManager 调用
     * {@link #loadGun} / {@link #loadBulletData} 获取。
     */
    public void load() {
        // 保存默认配置：plugins/GunSystem/config.yml 不存在时会自动生成
        plugin.saveDefaultConfig();

        // 重载磁盘上的内容（/gun reload 会走到这里）
        plugin.reloadConfig();
        this.config = plugin.getConfig();

        // 先判断磁盘上的文件是不是旧版本（必须在 copyDefaults 之前做判断，
        // 否则新键会被补进来，就再也看不出"原本缺了什么"）
        warnIfConfigOutdated();

        // 老版本配置文件可能缺少新键，补齐默认值
        this.config.options().copyDefaults(true);
        plugin.saveConfig();

        loadSettings();
        loadMessages();
        loadRecipes();

        // 如果配方形状被自动修复过，把结果落盘，避免每次启动都重复这一轮
        if (configRepaired) {
            configRepaired = false;
            plugin.saveConfig();
            plugin.getLogger().info("已把修复后的配方形状写回 plugins/GunSystem/config.yml。");
        }

        plugin.debug("配置加载完成，已解析 " + recipes.size() + " 个配方。");
    }

    /**
     * 检查磁盘上的 config.yml 是否缺少新版才有的配置项，并给出可操作的提示。
     *
     * <p>为什么需要这个：{@code copyDefaults(true)} 只会"补齐缺失的键"，
     * 它<b>不会</b>覆盖文件里已经存在的值。所以升级插件后，
     * 旧 config.yml 里已存在的键（尤其是 {@code shape} 这种列表）会一直保持旧值，
     * 而新键会被悄悄补上，最终得到一份"半新半旧"的配置——
     * 表现就是某些功能"看起来配置对了但就是不生效"，
     * 甚至像配方那样直接注册失败。</p>
     *
     * <p>用 {@code contains(path, true)} 只看磁盘文件本身（忽略默认值），
     * 因此能准确判断出哪些键是这次才被补上的。</p>
     */
    private void warnIfConfigOutdated() {
        org.bukkit.configuration.Configuration defaults = config.getDefaults();
        if (defaults == null) {
            return;
        }
        List<String> missing = new ArrayList<>();
        for (String key : defaults.getKeys(true)) {
            // 段落本身不算，只看叶子键
            if (defaults.isConfigurationSection(key)) {
                continue;
            }
            if (!config.contains(key, true)) {
                missing.add(key);
            }
        }
        if (missing.isEmpty()) {
            return;
        }

        int shown = Math.min(8, missing.size());
        plugin.getLogger().warning("plugins/GunSystem/config.yml 是旧版本，缺少 "
                + missing.size() + " 个新版的配置项（本次已自动补上默认值）。");
        plugin.getLogger().warning("  例如: " + String.join("、", missing.subList(0, shown))
                + (missing.size() > shown ? " 等" : ""));
        plugin.getLogger().warning("  注意：插件只会补齐【缺失】的键，"
                + "不会覆盖文件里已存在的值。");
        plugin.getLogger().warning("  因此像 recipes.*.shape 这种【旧值】会一直保留，"
                + "可能与新增的材料对不上。");
        plugin.getLogger().warning("  建议删除该文件后重启服务器，"
                + "让插件重新生成完整的最新配置。");
    }

    /** 读取 settings 段与 recoil 段。 */
    private void loadSettings() {
        debug = config.getBoolean("settings.debug", false);
        hitParticles = config.getBoolean("settings.hit-particles", true);
        ignoreInvulnerability = config.getBoolean("settings.ignore-invulnerability", false);
        // 默认 0.5：无敌窗口减半。完全取消（1.0）会让高射速枪械 DPS 过强。
        invulnerabilityReduction = Math.max(0.0D, Math.min(1.0D,
                config.getDouble("settings.invulnerability-reduction", 0.5D)));
        actionBarEnabled = config.getBoolean("settings.actionbar-enabled", true);
        actionBarInterval = Math.max(1, config.getInt("settings.actionbar-interval", 4));

        // 子弹配方的默认产出数量（单堆上限 64，越界会被 clampAmount 修正并警告）
        defaultBulletAmount = config.getInt("settings.default-bullet-amount", 16);

        reloadBarSymbol = config.getString("settings.reload-bar.symbol", "|");
        reloadBarLength = Math.max(1, config.getInt("settings.reload-bar.length", 20));
        reloadBarEmptyColor = config.getString("settings.reload-bar.empty-color", "&8");
        reloadBarFillColor = config.getString("settings.reload-bar.fill-color", "&a");

        // ---- 后坐力 ----
        recoilEnabled = config.getBoolean("recoil.enabled", true);
        recoilGrowthInterval = Math.max(1, config.getInt("recoil.growth-interval", 5));
        recoilGrowthPercent = Math.max(0.0D, config.getDouble("recoil.growth-percent", 0.01D));
        // 上限倍率至少为 1，否则连发会变成"后坐力越来越小"
        recoilMaxMultiplier = Math.max(1.0D, config.getDouble("recoil.max-multiplier", 2.0D));
        recoilRecoveryPerTick = Math.max(0.0D, config.getDouble("recoil.recovery-per-tick", 0.4D));
        // 比例恢复：每 tick 压回"剩余待恢复量"的百分之几。
        // 这一项保证恢复速度能跟上连射速度，否则连射会把视角一路顶到天上。
        recoilRecoveryPercent = Math.max(0.0D,
                Math.min(1.0D, config.getDouble("recoil.recovery-percent", 0.35D)));
        recoilMaxRecovery = Math.max(1.0D, config.getDouble("recoil.max-recovery", 30.0D));
        // 连射时视角相对开火前最多被顶高多少度（防止扫射完在看天）
        recoilMaxTotalRaise = Math.max(1.0D, config.getDouble("recoil.max-total-raise", 25.0D));
        recoilResetMillis = Math.max(0L, config.getLong("recoil.reset-millis", 500L));

        // ---- 变焦（需要 ProtocolLib）----
        zoomEnabled = config.getBoolean("zoom.enabled", true);
        zoomApplySlow = config.getBoolean("zoom.apply-slow", true);
        zoomSlowAmplifier = Math.max(0, Math.min(4, config.getInt("zoom.slow-amplifier", 0)));
        zoomSlowDurationTicks = Math.max(1, config.getInt("zoom.slow-duration-ticks", 40));
        zoomRecoilMultiplier = Math.max(0.0D, Math.min(1.0D,
                config.getDouble("zoom.recoil-multiplier", 0.55D)));
        zoomRangeMultiplier = Math.max(1.0D, config.getDouble("zoom.range-multiplier", 1.25D));
        zoomMin = Math.max(1.0D, config.getDouble("zoom.min", 1.0D));
        // 上限 16 是 ProtocolZoom 内部的硬上限，这里再夹一次保证配置一致性
        zoomMax = Math.max(zoomMin, Math.min(16.0D, config.getDouble("zoom.max", 6.0D)));
        zoomRefreshIntervalTicks = Math.max(0, config.getInt("zoom.refresh-interval-ticks", 20));
        zoomInSound = config.getString("zoom.in-sound", "ITEM_ARMOR_EQUIP_IRON");
        zoomOutSound = config.getString("zoom.out-sound", "ITEM_ARMOR_EQUIP_LEATHER");

        // ---- 镜头反馈：开火抖动 ----
        fireShakeEnabled = config.getBoolean("camera.fire-shake.enabled", true);
        fireShakeIntensity = Math.max(0.0D,
                config.getDouble("camera.fire-shake.intensity", 0.55D));
        fireShakeDurationTicks = Math.max(0,
                config.getInt("camera.fire-shake.duration-ticks", 4));
        fireShakeDecayPerTick = Math.max(0.0D,
                config.getDouble("camera.fire-shake.decay-per-tick", 0.22D));
        fireShakeYawRatio = Math.max(0.0D, Math.min(1.0D,
                config.getDouble("camera.fire-shake.yaw-ratio", 0.6D)));
        fireShakePitchUpRatio = Math.max(0.0D, Math.min(1.0D,
                config.getDouble("camera.fire-shake.pitch-up-ratio", 1.0D)));

        // ---- 镜头反馈：受击 ----
        hitFeedbackEnabled = config.getBoolean("camera.hit-feedback.enabled", true);
        hitFeedbackIntensity = Math.max(0.0D,
                config.getDouble("camera.hit-feedback.intensity", 0.9D));
        hitFeedbackDurationTicks = Math.max(0,
                config.getInt("camera.hit-feedback.duration-ticks", 6));
        hitFeedbackDecayPerTick = Math.max(0.0D,
                config.getDouble("camera.hit-feedback.decay-per-tick", 0.18D));
        hitFeedbackYawRatio = Math.max(0.0D, Math.min(1.0D,
                config.getDouble("camera.hit-feedback.yaw-ratio", 0.8D)));
        hitFeedbackPitchUpRatio = Math.max(0.0D, Math.min(1.0D,
                config.getDouble("camera.hit-feedback.pitch-up-ratio", 0.7D)));
        hitFeedbackSound = config.getString("camera.hit-feedback.sound", "ENTITY_PLAYER_HURT");
        hitFeedbackVolume = (float) Math.max(0.0D,
                config.getDouble("camera.hit-feedback.volume", 0.6D));
        hitFeedbackPitch = (float) Math.max(0.1D,
                config.getDouble("camera.hit-feedback.pitch", 1.2D));

        // ---- 战术盾牌 ----
        shieldEnabled = config.getBoolean("shield.enabled", true);
        shieldRequireGunInMainHand =
                config.getBoolean("shield.require-gun-in-main-hand", true);

        shieldMaterial = parseMaterial(config.getString("shield.item.material", "SHIELD"));
        if (shieldMaterial == null) {
            plugin.getLogger().warning("盾牌材质 shield.item.material 无效，已回退到 SHIELD。");
            shieldMaterial = Material.SHIELD;
        }
        shieldCustomModelData = config.getInt("shield.item.custom-model-data", 1004);
        shieldDisplayName = config.getString("shield.item.display-name", "&b&l战术盾牌");
        shieldMaxDurability = Math.max(1, config.getInt("shield.item.max-durability", 300));

        shieldReductionRaised = clamp01(config.getDouble("shield.damage-reduction.raised", 0.6D));
        shieldReductionDeployed = clamp01(config.getDouble("shield.damage-reduction.deployed", 0.95D));
        shieldArcDegrees = Math.max(10.0D, Math.min(360.0D,
                config.getDouble("shield.damage-reduction.arc-degrees", 100.0D)));
        shieldLossPerDamage = Math.max(0.0D,
                config.getDouble("shield.damage-reduction.loss-per-damage", 1.0D));
        shieldOnBreak = config.getString("shield.damage-reduction.on-break", "disable");
        if (!"destroy".equalsIgnoreCase(shieldOnBreak)) {
            // 只接受 disable / destroy 两种写法，其它一律当 disable
            shieldOnBreak = "disable";
        }

        shieldExplosionEnabled = config.getBoolean("shield.explosion.enabled", true);
        shieldExplosionReductionRaised = clamp01(
                config.getDouble("shield.explosion.reduction-raised", 0.35D));
        shieldExplosionReductionDeployed = clamp01(
                config.getDouble("shield.explosion.reduction-deployed", 0.7D));
        shieldExplosionIgnoreDirection =
                config.getBoolean("shield.explosion.ignore-direction", true);

        shieldSpeedRaised = clamp01(config.getDouble("shield.movement.raised-multiplier", 0.55D));
        shieldSpeedDeployed = clamp01(config.getDouble("shield.movement.deployed-multiplier", 0.0D));

        shieldAllowedGuns = config.getStringList("shield.shooting.allowed-guns");
        shieldRecoilMultiplier = Math.max(0.0D,
                config.getDouble("shield.shooting.recoil-multiplier", 0.6D));
        shieldDeployedAllowShooting =
                config.getBoolean("shield.shooting.deployed-allow-shooting", false);

        shieldBashEnabled = config.getBoolean("shield.bash.enabled", true);
        shieldBashDamage = Math.max(0.0D, config.getDouble("shield.bash.damage", 5.0D));
        shieldBashKnockback = Math.max(0.0D, config.getDouble("shield.bash.knockback", 1.1D));
        shieldBashRange = Math.max(0.5D, config.getDouble("shield.bash.range", 3.0D));
        shieldBashArcDegrees = Math.max(10.0D, Math.min(360.0D,
                config.getDouble("shield.bash.arc-degrees", 90.0D)));
        shieldBashCooldownTicks = Math.max(0, config.getInt("shield.bash.cooldown-ticks", 30));
        shieldBashSound = config.getString("shield.bash.sound", "ITEM_SHIELD_BLOCK");

        shieldRepairAmount = config.getInt("shield.repair-amount", -1);

        shieldRaiseSound = config.getString("shield.raise-sound", "ITEM_ARMOR_EQUIP_IRON");
        shieldLowerSound = config.getString("shield.lower-sound", "ITEM_ARMOR_EQUIP_LEATHER");

        // ---- 爆炸投射物（榴弹枪）----
        explosiveSpeed = Math.max(0.1D, config.getDouble("explosive.speed", 1.4D));
        explosiveFuseTicks = Math.max(1, config.getInt("explosive.fuse-ticks", 60));
        explosiveImpactGraceTicks = Math.max(0,
                config.getInt("explosive.impact-grace-ticks", 3));
        explosivePower = (float) Math.max(0.0D, config.getDouble("explosive.power", 4.0D));
        explosiveBreakBlocks = config.getBoolean("explosive.break-blocks", false);
        explosiveSetFire = config.getBoolean("explosive.set-fire", false);
        explosiveDamageShooter = config.getBoolean("explosive.damage-shooter", true);

        // ---- 烟雾弹 ----
        smokeEnabled = config.getBoolean("smoke.enabled", true);

        smokeMaterial = parseMaterial(config.getString("smoke.item.material", "SNOWBALL"));
        if (smokeMaterial == null) {
            plugin.getLogger().warning("烟雾弹材质 smoke.item.material 无效，已回退到 SNOWBALL。");
            smokeMaterial = Material.SNOWBALL;
        }
        smokeCustomModelData = config.getInt("smoke.item.custom-model-data", 3001);
        smokeDisplayName = config.getString("smoke.item.display-name", "&7&l烟雾弹");

        smokeThrowSpeed = Math.max(0.1D, config.getDouble("smoke.throw.speed", 1.3D));
        // 默认瞬爆：右键直接在视线落点起烟，没有飞行过程
        smokeInstant = config.getBoolean("smoke.throw.instant", true);
        smokeThrowRange = Math.max(1.0D, config.getDouble("smoke.throw.range", 15.0D));
        smokeThrowCooldownTicks = Math.max(0,
                config.getInt("smoke.throw.cooldown-ticks", 10));

        // 半径下限 1.0：半径太小时烟雾完全看不见，也几乎没人能被覆盖到
        smokeRadius = Math.max(1.0D, config.getDouble("smoke.cloud.radius", 8.0D));
        smokeDurationTicks = Math.max(1, config.getInt("smoke.cloud.duration-ticks", 240));

        smokeParticle = parseParticle(
                config.getString("smoke.cloud.particle", "CAMPFIRE_COSY_SMOKE"));
        if (smokeParticle == null) {
            plugin.getLogger().warning("烟雾粒子 smoke.cloud.particle 无效，"
                    + "已回退到 CAMPFIRE_COSY_SMOKE。");
            smokeParticle = org.bukkit.Particle.CAMPFIRE_COSY_SMOKE;
        }
        // 叠加用的第二种粒子：留空字符串表示不要，用于让烟更浓
        String extraName = config.getString("smoke.cloud.extra-particle", "SMOKE_LARGE");
        if (extraName == null || extraName.trim().isEmpty()) {
            smokeExtraParticle = null;
        } else {
            smokeExtraParticle = parseParticle(extraName);
            if (smokeExtraParticle == null) {
                plugin.getLogger().warning("叠加粒子 smoke.cloud.extra-particle 无效，已关闭该项："
                        + extraName);
            }
        }
        smokeParticleCount = Math.max(1, config.getInt("smoke.cloud.particle-count", 120));
        smokeParticleIntervalTicks = Math.max(1,
                config.getInt("smoke.cloud.particle-interval-ticks", 2));
        smokeParticleSpeed = Math.max(0.0D,
                config.getDouble("smoke.cloud.particle-speed", 0.02D));
        smokeLayers = Math.max(1, Math.min(8, config.getInt("smoke.cloud.layers", 5)));

        smokeHealEnabled = config.getBoolean("smoke.heal.enabled", true);
        smokeHealPerSecond = Math.max(0.0D,
                config.getDouble("smoke.heal.amount-per-second", 2.0D));
        smokeHealIntervalTicks = Math.max(1,
                config.getInt("smoke.heal.interval-ticks", 10));
        smokeAffectPlayers = config.getBoolean("smoke.heal.affect-players", true);
        smokeAffectMobs = config.getBoolean("smoke.heal.affect-mobs", false);
        smokeHealThrower = config.getBoolean("smoke.heal.heal-thrower", true);
        smokeHealHeartParticles = config.getBoolean("smoke.heal.heart-particles", true);

        smokeThrowSound = config.getString("smoke.sounds.throw", "ENTITY_SNOWBALL_THROW");
        smokeBurstSound = config.getString("smoke.sounds.burst", "BLOCK_FIRE_EXTINGUISH");
    }

    /**
     * 把配置里的粒子名解析成 {@link org.bukkit.Particle}。
     *
     * <p>与 {@code GunSystem#resolveSound} 一样支持三种写法，避免管理员
     * 因为大小写或命名空间前缀写错就整段功能失效：</p>
     * <ol>
     *   <li>枚举名：{@code CAMPFIRE_COSY_SMOKE}</li>
     *   <li>命名空间键：{@code minecraft:campfire_cosy_smoke}</li>
     *   <li>点号键名：{@code campfire_cosy_smoke}</li>
     * </ol>
     *
     * @param name 粒子名
     * @return Particle；无法识别时返回 null
     */
    private static org.bukkit.Particle parseParticle(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String trimmed = name.trim();

        // 1) 枚举名精确匹配
        try {
            return org.bukkit.Particle.valueOf(trimmed.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            // 继续尝试其它写法
        }

        // 2) 下划线 / 点号 / 命名空间键 → 枚举名
        String asEnum = trimmed.toUpperCase(Locale.ROOT)
                .replace('.', '_')
                .replace(':', '_')
                .replace("MINECRAFT_", "");
        try {
            return org.bukkit.Particle.valueOf(asEnum);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * 把数值夹到 [0, 1]。
     *
     * @param value 原始值
     * @return 夹紧后的值
     */
    private static double clamp01(double value) {
        return Math.max(0.0D, Math.min(1.0D, value));
    }

    /** 读取 messages 段。 */
    private void loadMessages() {
        messages.clear();
        ConfigurationSection section = config.getConfigurationSection("messages");
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            messages.put(key, section.getString(key, ""));
        }
    }

    /** 读取 recipes 段（枪械配方与子弹配方共用同一套解析逻辑）。 */
    private void loadRecipes() {
        recipes.clear();
        ConfigurationSection section = config.getConfigurationSection("recipes");
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            // 配方键可以是枪械（pistol）、子弹（pistol_bullet）、
            // 战术盾牌（tactical_shield）或烟雾弹（smoke_grenade）
            boolean isGun = GunType.fromString(key) != null;
            boolean isBullet = BulletType.fromString(key) != null;
            boolean isShield = com.yourname.gunsystem.shield.ShieldManager.RECIPE_KEY.equals(key);
            boolean isSmoke = com.yourname.gunsystem.smoke.SmokeManager.RECIPE_KEY.equals(key);
            if (!isGun && !isBullet && !isShield && !isSmoke) {
                plugin.getLogger().warning("config.yml 中的配方 '" + key
                        + "' 既不是已知枪械、已知子弹，也不是战术盾牌或烟雾弹，已跳过。");
                continue;
            }
            ConfigurationSection recipeSection = section.getConfigurationSection(key);
            if (recipeSection == null) {
                continue;
            }
            RecipeDefinition definition = parseRecipe(key, recipeSection);
            if (definition != null) {
                recipes.put(key, definition);
            }
        }
    }

    /**
     * 解析单个配方定义。
     *
     * @param key     配方键（枪械或子弹的配置键名）
     * @param section recipes.&lt;key&gt; 段落
     * @return 配方定义；解析失败返回 null
     */
    private RecipeDefinition parseRecipe(String key, ConfigurationSection section) {
        boolean enabled = section.getBoolean("enabled", true);
        if (!enabled) {
            return null;
        }

        List<String> shape = section.getStringList("shape");
        if (shape.size() != 3) {
            plugin.getLogger().warning("配方 " + key + " 的 shape 必须是 3 行，已跳过该配方。");
            return null;
        }
        for (String row : shape) {
            if (row.length() != 3) {
                plugin.getLogger().warning("配方 " + key + " 的每行必须是 3 个字符，已跳过该配方。");
                return null;
            }
        }

        // 解析字符 → 材质映射
        ConfigurationSection ingredientSection = section.getConfigurationSection("ingredients");
        if (ingredientSection == null) {
            plugin.getLogger().warning("配方 " + key + " 缺少 ingredients，已跳过该配方。");
            return null;
        }

        Map<Character, Material> ingredients = new LinkedHashMap<>();
        for (String symbol : ingredientSection.getKeys(false)) {
            if (symbol.isEmpty()) {
                continue;
            }
            String materialName = ingredientSection.getString(symbol);
            Material material = parseMaterial(materialName);
            if (material == null) {
                plugin.getLogger().warning("配方 " + key
                        + " 的材料 '" + materialName + "' 不是合法材质，已跳过该配方。");
                return null;
            }
            ingredients.put(symbol.charAt(0), material);
        }

        // 校验 shape 中用到的所有字符都已定义
        for (String row : shape) {
            for (char c : row.toCharArray()) {
                if (c == ' ') {
                    continue; // 空格表示空槽
                }
                if (!ingredients.containsKey(c)) {
                    plugin.getLogger().warning("配方 " + key
                            + " 的字符 '" + c + "' 没有对应材料，已跳过该配方。");
                    return null;
                }
            }
        }

        // -----------------------------------------------------------------
        // 反向校验：ingredients 里定义的材料符号必须都出现在 shape 里
        // -----------------------------------------------------------------
        // 这一条是"升级插件后子弹配方全部注册失败"的根因，必须做。
        //
        // ConfigManager.load() 用了 copyDefaults(true)，它会把新版 jar 里的
        // **缺失键**补进旧的 config.yml。但 shape 是一个"列表"——旧文件里
        // 已经有 recipes.<配方>.shape 这个键了，所以旧形状不会被新版覆盖；
        // 而 ingredients 里**新增的**符号（例如后来才加进去的 C: COPPER_INGOT）
        // 却会被补上。结果就是磁盘上出现"新 materials + 旧 shape"的混合体。
        //
        // 这时 Bukkit 的 ShapedRecipe#setIngredient 会抛出
        //   "Symbol does not appear in the shape: [C]"
        // 导致整条配方注册失败——玩家就再也合不出子弹了。
        Set<Character> shapeSymbols = collectShapeSymbols(shape);
        List<Character> unusedSymbols = new ArrayList<>();
        for (Character symbol : ingredients.keySet()) {
            if (!shapeSymbols.contains(symbol)) {
                unusedSymbols.add(symbol);
            }
        }

        if (!unusedSymbols.isEmpty()) {
            List<String> repaired = repairShapeFromDefaults(key, ingredients, unusedSymbols);
            if (repaired == null) {
                return null;
            }
            shape = repaired;

            // 用修好的形状重新做一次正向校验，保证两边一致
            for (String row : shape) {
                for (char c : row.toCharArray()) {
                    if (c == ' ' || c == 0) {
                        continue;
                    }
                    if (!ingredients.containsKey(c)) {
                        plugin.getLogger().warning("配方 " + key + " 自动修复后仍不一致"
                                + "（字符 '" + c + "' 没有材料），已跳过该配方。");
                        return null;
                    }
                }
            }
        }

        // 产出数量：枪械固定 1；子弹用全局默认值（子弹配方可单独覆盖）
        boolean isGunRecipe = GunType.fromString(key) != null;
        int fallback = isGunRecipe ? 1 : defaultBulletAmount;
        int resultAmount = clampAmount(key, section.getInt("result-amount", fallback));

        return new RecipeDefinition(key, shape, ingredients, resultAmount);
    }

    /**
     * 收集形状里用到的所有符号（空格表示空槽，不算）。
     *
     * @param shape 3 行形状
     * @return 符号集合
     */
    private static Set<Character> collectShapeSymbols(List<String> shape) {
        Set<Character> symbols = new HashSet<>();
        for (String row : shape) {
            if (row == null) {
                continue;
            }
            for (char c : row.toCharArray()) {
                if (c != ' ') {
                    symbols.add(c);
                }
            }
        }
        return symbols;
    }

    /**
     * 尝试用 jar 内的新版默认形状修复"旧 shape + 新 materials"的混合配置。
     *
     * <p>只有默认形状确实能覆盖当前 materials 的全部符号时才会采用，
     * 否则返回 null（调用方会跳过该配方并给出提示），
     * 绝不会因为修复而把配方改成一个材料对不上的错误配方。</p>
     *
     * @param key           配方键
     * @param ingredients   已解析的材料表
     * @param unusedSymbols 出现在 materials 里但不在当前 shape 里的符号（仅用于日志）
     * @return 可用的形状；无法修复时返回 null
     */
    private List<String> repairShapeFromDefaults(String key,
                                                 Map<Character, Material> ingredients,
                                                 List<Character> unusedSymbols) {
        List<String> defaultShape = new ArrayList<>();
        org.bukkit.configuration.Configuration defaults = config.getDefaults();
        if (defaults != null) {
            defaultShape = defaults.getStringList("recipes." + key + ".shape");
        }

        boolean usable = defaultShape.size() == 3;
        if (usable) {
            for (String row : defaultShape) {
                if (row == null || row.length() != 3) {
                    usable = false;
                    break;
                }
            }
        }
        if (usable && !collectShapeSymbols(defaultShape).containsAll(ingredients.keySet())) {
            usable = false;
        }

        if (!usable) {
            plugin.getLogger().warning("配方 " + key + " 的 materials 里有多余符号 "
                    + unusedSymbols + " 没有出现在 shape 中，且无法自动修复。已跳过该配方。");
            plugin.getLogger().warning("  → 这几乎总是因为 plugins/GunSystem/config.yml "
                    + "是旧版本。请删除该文件后重启服务器，让插件重新生成完整配置。");
            return null;
        }

        plugin.getLogger().warning("配方 " + key + " 的 shape 与 materials 来自不同版本的 config.yml"
                + "（升级插件后没有更新配置文件）。已自动改用新版默认形状 " + defaultShape
                + " 代替旧形状 " + config.getStringList("recipes." + key + ".shape") + "。");

        // 把修好的形状写回内存中的配置，load() 结尾会统一落盘。
        // 这样"旧 shape + 新 materials"的混合体只会出现一次，之后就是干净的了。
        config.set("recipes." + key + ".shape", defaultShape);
        configRepaired = true;
        return defaultShape;
    }

    /**
     * 把产出数量收敛到合法范围 [1, 64]，并在越界时打印警告。
     *
     * <p>64 是单堆上限：填更大的值没有任何意义，物品依然只会给一整堆。
     * 填 0 或负数则退回 1，避免"合成出来是空气"。
     *
     * @param key    配方键（仅用于日志）
     * @param amount 配置里读到的原始值
     * @return 收敛后的数量
     */
    private int clampAmount(String key, int amount) {
        if (amount < 1) {
            plugin.getLogger().warning("配方 " + key
                    + " 的 result-amount 为 " + amount + "，已修正为 1。");
            return 1;
        }
        if (amount > 64) {
            plugin.getLogger().warning("配方 " + key + " 的 result-amount 为 " + amount
                    + "，超过单堆上限 64，已修正为 64。");
            return 64;
        }
        return amount;
    }

    // -----------------------------------------------------------------
    // 枪械数据
    // -----------------------------------------------------------------

    /**
     * 从配置解析一把枪的全部属性。
     *
     * <p>任何一项缺失都会退回 {@link GunType} 中的默认值（即需求表格里的数值），
     * 因此即使 config.yml 被删掉一半，枪械属性依然是正确的。
     *
     * @param type          枪械类型
     * @param bulletManager 子弹管理器，用于生成 Lore 中的子弹名称
     * @return 枪械属性对象
     */
    public Gun loadGun(GunType type, BulletManager bulletManager) {
        String path = "weapons." + type.getConfigKey() + ".";

        String displayName = config.getString(path + "display-name", type.getDefaultDisplayName());
        int customModelData = config.getInt(path + "custom-model-data", type.getDefaultCustomModelData());
        double damage = config.getDouble(path + "damage", type.getDefaultDamage());
        double fireRate = config.getDouble(path + "fire-rate", type.getDefaultFireRate());
        int magazineSize = config.getInt(path + "magazine-size", type.getDefaultMagazineSize());
        int penetration = config.getInt(path + "penetration", type.getDefaultPenetration());
        double range = config.getDouble(path + "range", type.getDefaultRange());
        double reloadTime = config.getDouble(path + "reload-time", type.getDefaultReloadTime());
        double falloffStart = config.getDouble(path + "falloff-start", type.getDefaultFalloffStart());
        double falloffPerBlock = config.getDouble(path + "falloff-per-block", type.getDefaultFalloffPerBlock());
        double falloffMin = config.getDouble(path + "falloff-min-multiplier", 0.1D);
        double recoil = config.getDouble(path + "recoil", type.getDefaultRecoil());
        double penetrationLoss = config.getDouble(path + "penetration-damage-loss", 0.2D);

        // 每把枪独立的变焦倍率与镜头抖动倍率
        double zoom = config.getDouble(path + "zoom", type.getDefaultZoom());
        double shakeMultiplier = config.getDouble(path + "shake-multiplier",
                type.getDefaultShakeMultiplier());

        // 合法性校验：避免配置写错导致除零 / 负数弹匣等异常
        fireRate = Math.max(0.1D, fireRate);
        magazineSize = Math.max(1, magazineSize);
        penetration = Math.max(0, penetration);
        range = Math.max(1.0D, range);
        reloadTime = Math.max(0.0D, reloadTime);
        recoil = Math.max(0.0D, recoil);
        penetrationLoss = Math.max(0.0D, Math.min(1.0D, penetrationLoss));
        falloffMin = Math.max(0.0D, Math.min(1.0D, falloffMin));

        // 变焦夹到 [zoom.min, zoom.max]：配置写 0 或 100 都不会出问题。
        // 注意 zoom.min 允许是 1.0（= 不变焦），所以这里用 max/min 而不是
        // Math.max(1.0, ...)，让服务器可以整体关掉某把枪的变焦。
        if (Double.isNaN(zoom)) {
            zoom = 1.0D;
        }
        zoom = Math.max(zoomMin, Math.min(zoomMax, zoom));
        shakeMultiplier = Math.max(0.0D, Math.min(10.0D, shakeMultiplier));

        // ---- 弹药：二选一 ----
        //   1) ammo-item: TNT    → 用原版物品当弹药（不带 PDC/CMD，可正常堆叠）
        //   2) bullet: xxx       → 用本插件的自定义子弹
        // ammo-item 优先；两者都写时给出提醒，避免配置意图不明。
        Material ammoItem = null;
        String ammoItemName = config.getString(path + "ammo-item", "");
        if (ammoItemName != null && !ammoItemName.isEmpty()) {
            ammoItem = parseMaterial(ammoItemName);
            if (ammoItem == null) {
                plugin.getLogger().warning("枪械 " + type.getConfigKey()
                        + " 的 ammo-item '" + ammoItemName + "' 不是合法材质，已忽略。");
            } else if (config.contains(path + "bullet")) {
                plugin.getLogger().warning("枪械 " + type.getConfigKey()
                        + " 同时配置了 bullet 与 ammo-item，将以 ammo-item（原版物品）为准。");
            }
        }

        // 子弹类型（仅在不使用原版物品弹药时才有意义）
        BulletType bulletType = null;
        if (ammoItem == null) {
            BulletType defaultBullet = type.getDefaultBulletType();
            // 榴弹枪这类的 defaultBulletType 是 null，必须防住 NPE
            String fallbackName = defaultBullet == null ? "" : defaultBullet.getConfigKey();
            String bulletName = config.getString(path + "bullet", fallbackName);
            bulletType = BulletType.fromString(bulletName);
            if (bulletType == null && defaultBullet != null) {
                plugin.getLogger().warning("枪械 " + type.getConfigKey() + " 配置的子弹 '"
                        + bulletName + "' 无效，已回退到默认子弹。");
                bulletType = defaultBullet;
            }
            if (bulletType == null) {
                plugin.getLogger().warning("枪械 " + type.getConfigKey()
                        + " 既没有有效的 bullet，也没有 ammo-item，将无法换弹！");
            }
        }

        // 是否发射爆炸投射物（TNT）
        boolean explosive = config.getBoolean(path + "explosive", false);

        // 材质
        Material material = parseMaterial(config.getString(path + "material", "CROSSBOW"));
        if (material == null) {
            material = Material.CROSSBOW;
        }

        // 音效
        Gun.Sounds defaultSounds = Gun.Sounds.defaults();
        Gun.Sounds sounds = new Gun.Sounds(
                config.getString(path + "sounds.shoot", defaultSounds.getShoot()),
                config.getString(path + "sounds.empty", defaultSounds.getEmpty()),
                config.getString(path + "sounds.reload", defaultSounds.getReload()),
                config.getString(path + "sounds.hit-entity", defaultSounds.getHitEntity()),
                config.getString(path + "sounds.hit-block", defaultSounds.getHitBlock())
        );

        // 额外的 Lore 行
        List<String> extraLore = config.getStringList(path + "extra-lore");

        return new Gun(type, displayName, customModelData, damage, fireRate, magazineSize,
                penetration, range, reloadTime, falloffStart, falloffPerBlock, falloffMin,
                recoil, penetrationLoss, zoom, shakeMultiplier,
                bulletType, ammoItem, explosive,
                material, sounds, extraLore);
    }

    // -----------------------------------------------------------------
    // 子弹数据
    // -----------------------------------------------------------------

    /**
     * 从配置解析一种子弹的属性。
     *
     * @param type 子弹类型
     * @return 子弹数据对象
     */
    public BulletManager.BulletData loadBulletData(BulletType type) {
        String path = "bullets." + type.getConfigKey() + ".";

        String displayName = config.getString(path + "display-name", type.getDefaultDisplayName());
        int customModelData = config.getInt(path + "custom-model-data", type.getDefaultCustomModelData());
        double damageBonus = config.getDouble(path + "damage-bonus", type.getDefaultDamageBonus());

        Material material = parseMaterial(config.getString(path + "material",
                type.getDefaultMaterial().name()));
        if (material == null) {
            material = type.getDefaultMaterial();
        }

        // 解析命中附加效果
        List<PotionEffect> effects = parseEffects(type, path);

        // 该子弹对应的枪械显示名（用于子弹 Lore 的"用于"一行）
        String gunDisplayName = "";
        for (GunType gunType : GunType.values()) {
            if (gunType.getDefaultBulletType() == type) {
                String gunPath = "weapons." + gunType.getConfigKey() + ".display-name";
                // 用本插件自己的颜色工具，避免直接依赖已废弃的 ChatColor
                gunDisplayName = com.yourname.gunsystem.util.MessageUtil.color(
                        config.getString(gunPath, gunType.getDefaultDisplayName()));
                break;
            }
        }

        return new BulletManager.BulletData(type, displayName, customModelData,
                damageBonus, material, effects, gunDisplayName);
    }

    /**
     * 解析子弹的 effects 列表。
     *
     * <p>如果配置里没有 effects 段，则使用枚举里的默认效果
     * （即狙击弹命中附带 2 秒缓慢 I）。
     *
     * @param type 子弹类型
     * @param path 配置路径前缀
     * @return 药水效果列表
     */
    private List<PotionEffect> parseEffects(BulletType type, String path) {
        List<PotionEffect> effects = new ArrayList<>();
        List<Map<?, ?>> rawList = config.getMapList(path + "effects");

        if (rawList == null || rawList.isEmpty()) {
            // 配置里没有写 effects —— 使用默认效果
            if (type.hasDefaultSpecialEffect() && BulletType.SNIPER_EFFECT_TYPE != null) {
                effects.add(new PotionEffect(BulletType.SNIPER_EFFECT_TYPE,
                        BulletType.SNIPER_EFFECT_DURATION_TICKS,
                        BulletType.SNIPER_EFFECT_AMPLIFIER, false, true, true));
            }
            return effects;
        }

        for (Map<?, ?> raw : rawList) {
            Object typeName = raw.get("type");
            if (typeName == null) {
                continue;
            }
            PotionEffectType effectType = parsePotionEffectType(String.valueOf(typeName));
            if (effectType == null) {
                plugin.getLogger().warning("子弹 " + type.getConfigKey()
                        + " 的效果 '" + typeName + "' 无效，已跳过。");
                continue;
            }
            int duration = toInt(raw.get("duration"), 40);
            int amplifier = toInt(raw.get("amplifier"), 0);
            // 时长至少 1 tick，等级不能为负
            effects.add(new PotionEffect(effectType, Math.max(1, duration),
                    Math.max(0, amplifier), false, true, true));
        }
        return effects;
    }

    /**
     * 把配置里的任意对象安全地转成 int。
     *
     * @param value        原始对象（可能是 Integer / String / null）
     * @param defaultValue 转换失败时的默认值
     * @return 转换结果
     */
    private static int toInt(Object value, int defaultValue) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
                // 落到默认值
            }
        }
        return defaultValue;
    }

    // -----------------------------------------------------------------
    // 通用工具
    // -----------------------------------------------------------------

    /**
     * 安全地解析材质名。
     *
     * <p>使用 {@link Material#matchMaterial(String)}（1.20.1 中未废弃的 API），
     * 避免使用已废弃的 {@code Material.getMaterial(int)}。
     *
     * @param name 材质名，大小写不敏感
     * @return 材质；非法时返回 null
     */
    private Material parseMaterial(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        return Material.matchMaterial(name.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * 安全地解析药水效果类型。
     *
     * <p>优先用 {@link PotionEffectType#getByName(String)}，它为兼容老配置
     * 保留了对 "SLOW"、"SLOWNESS" 等旧名称的支持；失败时再用 Registry 查找。
     *
     * @param name 效果名
     * @return 效果类型；非法时返回 null
     */
    @SuppressWarnings("deprecation")
    private PotionEffectType parsePotionEffectType(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String trimmed = name.trim();
        PotionEffectType byName = PotionEffectType.getByName(trimmed.toUpperCase(Locale.ROOT));
        if (byName != null) {
            return byName;
        }
        // 再尝试命名空间键写法，如 "minecraft:slowness"
        org.bukkit.NamespacedKey key = org.bukkit.NamespacedKey.fromString(trimmed.toLowerCase(Locale.ROOT));
        if (key != null) {
            // 1.20.1 中该字段名为 POTION_EFFECT_TYPE（不是 EFFECT）
            return org.bukkit.Registry.POTION_EFFECT_TYPE.get(key);
        }
        return null;
    }

    // -----------------------------------------------------------------
    // Getter
    // -----------------------------------------------------------------

    /**
     * 读取一条消息（带 & 颜色代码），并自动加上前缀占位。
     *
     * <p>键名不存在时返回带颜色的兜底文本，保证不会给玩家发空白消息。
     *
     * @param key 消息键名，如 "no-ammo"
     * @return 原始消息文本（未翻译颜色代码）
     */
    public String getRawMessage(String key) {
        String value = messages.get(key);
        if (value == null || value.isEmpty()) {
            return "";
        }
        // %prefix% 由调用方决定是否替换，这里只做原样返回
        return value;
    }

    /**
     * 读取 settings 下的任意布尔值。
     *
     * @param path         路径
     * @param defaultValue 默认值
     * @return 读取结果
     */
    public boolean getBoolean(String path, boolean defaultValue) {
        return config.getBoolean(path, defaultValue);
    }

    public boolean isDebug() {
        return debug;
    }

    public boolean isRecoilEnabled() {
        return recoilEnabled;
    }

    /** @return 每连续射击多少发，后坐力增长一次。 */
    public int getRecoilGrowthInterval() {
        return recoilGrowthInterval;
    }

    /** @return 每次增长的比例（0.01 = 1%）。 */
    public double getRecoilGrowthPercent() {
        return recoilGrowthPercent;
    }

    /** @return 连发累积的上限倍率。 */
    public double getRecoilMaxMultiplier() {
        return recoilMaxMultiplier;
    }

    /** @return 自动压枪速度（每 tick 压回多少度）。 */
    public double getRecoilRecoveryPerTick() {
        return recoilRecoveryPerTick;
    }

    /** @return 自动压枪的比例速度（每 tick 压回剩余量的比例）。 */
    public double getRecoilRecoveryPercent() {
        return recoilRecoveryPercent;
    }

    /** @return 连射时视角相对开火前最多被顶高的角度。 */
    public double getRecoilMaxTotalRaise() {
        return recoilMaxTotalRaise;
    }

    /** @return 单次开火最多累计多少度待恢复量。 */
    public double getRecoilMaxRecovery() {
        return recoilMaxRecovery;
    }

    /** @return 停火多少毫秒后连发计数清零。 */
    public long getRecoilResetMillis() {
        return recoilResetMillis;
    }

    // -----------------------------------------------------------------
    // 变焦 Getter（zoom 段）
    // -----------------------------------------------------------------

    /**
     * 是否启用真实 FOV 变焦。
     *
     * <p>注意：即使这里是 true，没有安装 ProtocolLib 时变焦依然不会生效
     * （由 {@link com.yourname.gunsystem.compat.ProtocolBridge} 决定）。</p>
     *
     * @return 启用返回 true
     */
    public boolean isZoomEnabled() {
        return zoomEnabled;
    }

    /** @return 变焦时是否施加缓慢效果。 */
    public boolean isZoomApplySlow() {
        return zoomApplySlow;
    }

    /** @return 变焦时缓慢效果的等级。 */
    public int getZoomSlowAmplifier() {
        return zoomSlowAmplifier;
    }

    /** @return 变焦时缓慢效果的持续时间（tick）。 */
    public int getZoomSlowDurationTicks() {
        return zoomSlowDurationTicks;
    }

    /** @return 变焦时的后坐力倍率。 */
    public double getZoomRecoilMultiplier() {
        return zoomRecoilMultiplier;
    }

    /** @return 变焦时的射程倍率。 */
    public double getZoomRangeMultiplier() {
        return zoomRangeMultiplier;
    }

    /** @return 允许的最小变焦倍率。 */
    public double getZoomMin() {
        return zoomMin;
    }

    /** @return 允许的最大变焦倍率。 */
    public double getZoomMax() {
        return zoomMax;
    }

    /** @return 变焦状态的重新下发间隔（tick），0 = 不主动重发。 */
    public int getZoomRefreshIntervalTicks() {
        return zoomRefreshIntervalTicks;
    }

    /** @return 进入瞄准的音效名。 */
    public String getZoomInSound() {
        return zoomInSound;
    }

    /** @return 退出瞄准的音效名。 */
    public String getZoomOutSound() {
        return zoomOutSound;
    }

    // -----------------------------------------------------------------
    // 镜头反馈 Getter（camera 段）
    // -----------------------------------------------------------------

    /** @return 是否启用开火镜头抖动。 */
    public boolean isFireShakeEnabled() {
        return fireShakeEnabled;
    }

    /** @return 开火镜头抖动的基础强度（度）。 */
    public double getFireShakeIntensity() {
        return fireShakeIntensity;
    }

    /** @return 开火镜头抖动的持续 tick 数。 */
    public int getFireShakeDurationTicks() {
        return fireShakeDurationTicks;
    }

    /** @return 开火镜头抖动每 tick 的衰减量。 */
    public double getFireShakeDecayPerTick() {
        return fireShakeDecayPerTick;
    }

    /** @return 开火镜头抖动的偏航分量占比。 */
    public double getFireShakeYawRatio() {
        return fireShakeYawRatio;
    }

    /** @return 开火镜头抖动的向上分量占比。 */
    public double getFireShakePitchUpRatio() {
        return fireShakePitchUpRatio;
    }

    /** @return 是否启用受击屏幕反馈。 */
    public boolean isHitFeedbackEnabled() {
        return hitFeedbackEnabled;
    }

    /** @return 受击反馈的基础强度（度）。 */
    public double getHitFeedbackIntensity() {
        return hitFeedbackIntensity;
    }

    /** @return 受击反馈的持续 tick 数。 */
    public int getHitFeedbackDurationTicks() {
        return hitFeedbackDurationTicks;
    }

    /** @return 受击反馈每 tick 的衰减量。 */
    public double getHitFeedbackDecayPerTick() {
        return hitFeedbackDecayPerTick;
    }

    /** @return 受击反馈的偏航分量占比。 */
    public double getHitFeedbackYawRatio() {
        return hitFeedbackYawRatio;
    }

    /** @return 受击反馈的向上分量占比。 */
    public double getHitFeedbackPitchUpRatio() {
        return hitFeedbackPitchUpRatio;
    }

    /** @return 受击反馈的音效名。 */
    public String getHitFeedbackSound() {
        return hitFeedbackSound;
    }

    /** @return 受击反馈音效音量。 */
    public float getHitFeedbackVolume() {
        return hitFeedbackVolume;
    }

    /** @return 受击反馈音效音高。 */
    public float getHitFeedbackPitch() {
        return hitFeedbackPitch;
    }

    // -----------------------------------------------------------------
    // 战术盾牌 Getter（shield 段）
    // -----------------------------------------------------------------

    /** @return 盾牌功能是否启用。 */
    public boolean isShieldEnabled() {
        return shieldEnabled;
    }

    /** @return 是否要求主手拿着枪才响应盾牌按键。 */
    public boolean isShieldRequireGunInMainHand() {
        return shieldRequireGunInMainHand;
    }

    /** @return 盾牌物品材质。 */
    public Material getShieldMaterial() {
        return shieldMaterial;
    }

    /** @return 盾牌 CustomModelData。 */
    public int getShieldCustomModelData() {
        return shieldCustomModelData;
    }

    /** @return 盾牌显示名称（带颜色代码）。 */
    public String getShieldDisplayName() {
        return shieldDisplayName;
    }

    /** @return 盾牌最大耐久。 */
    public int getShieldMaxDurability() {
        return shieldMaxDurability;
    }

    /**
     * 取某个状态的正面减伤比例。
     *
     * @param state 盾牌状态
     * @return 减伤比例 0.0 ~ 1.0；收盾状态返回 0
     */
    public double getShieldReduction(com.yourname.gunsystem.shield.ShieldState state) {
        if (state == com.yourname.gunsystem.shield.ShieldState.DEPLOYED) {
            return shieldReductionDeployed;
        }
        if (state == com.yourname.gunsystem.shield.ShieldState.RAISED) {
            return shieldReductionRaised;
        }
        return 0.0D;
    }

    /** @return 正面防护扇形的总张角（度）。 */
    public double getShieldArcDegrees() {
        return shieldArcDegrees;
    }

    /** @return 每点被挡下的伤害消耗多少耐久。 */
    public double getShieldLossPerDamage() {
        return shieldLossPerDamage;
    }

    /** @return 耐久归零时的行为（"disable" 或 "destroy"）。 */
    public String getShieldOnBreak() {
        return shieldOnBreak;
    }

    /** @return 是否对爆炸伤害提供减免。 */
    public boolean isShieldExplosionEnabled() {
        return shieldExplosionEnabled;
    }

    /**
     * 取某个状态的爆炸减伤比例。
     *
     * @param state 盾牌状态
     * @return 减伤比例 0.0 ~ 1.0；收盾状态返回 0
     */
    public double getShieldExplosionReduction(com.yourname.gunsystem.shield.ShieldState state) {
        if (state == com.yourname.gunsystem.shield.ShieldState.DEPLOYED) {
            return shieldExplosionReductionDeployed;
        }
        if (state == com.yourname.gunsystem.shield.ShieldState.RAISED) {
            return shieldExplosionReductionRaised;
        }
        return 0.0D;
    }

    /** @return 爆炸是否跳过方向判定。 */
    public boolean isShieldExplosionIgnoreDirection() {
        return shieldExplosionIgnoreDirection;
    }

    /**
     * 取某个状态的移速倍率。
     *
     * @param state 盾牌状态
     * @return 移速倍率（1.0 = 不减速，0.0 = 不能移动）
     */
    public double getShieldSpeedMultiplier(com.yourname.gunsystem.shield.ShieldState state) {
        if (state == com.yourname.gunsystem.shield.ShieldState.DEPLOYED) {
            return shieldSpeedDeployed;
        }
        if (state == com.yourname.gunsystem.shield.ShieldState.RAISED) {
            return shieldSpeedRaised;
        }
        return 1.0D;
    }

    /** @return 允许在举盾状态下开火的枪械配置键；空列表表示不限制。 */
    public List<String> getShieldAllowedGuns() {
        return shieldAllowedGuns;
    }

    /** @return 举盾时的后坐力倍率。 */
    public double getShieldRecoilMultiplier() {
        return shieldRecoilMultiplier;
    }

    /** @return 架盾时是否允许开火。 */
    public boolean isShieldDeployedAllowShooting() {
        return shieldDeployedAllowShooting;
    }

    /** @return 是否启用盾击。 */
    public boolean isShieldBashEnabled() {
        return shieldBashEnabled;
    }

    /** @return 盾击伤害。 */
    public double getShieldBashDamage() {
        return shieldBashDamage;
    }

    /** @return 盾击击退强度。 */
    public double getShieldBashKnockback() {
        return shieldBashKnockback;
    }

    /** @return 盾击距离（格）。 */
    public double getShieldBashRange() {
        return shieldBashRange;
    }

    /** @return 盾击扇形的总张角（度）。 */
    public double getShieldBashArcDegrees() {
        return shieldBashArcDegrees;
    }

    /** @return 盾击冷却（tick）。 */
    public int getShieldBashCooldownTicks() {
        return shieldBashCooldownTicks;
    }

    /** @return 盾击音效名。 */
    public String getShieldBashSound() {
        return shieldBashSound;
    }

    /** @return 修复时恢复的耐久；-1 表示修满。 */
    public int getShieldRepairAmount() {
        return shieldRepairAmount;
    }

    /** @return 举盾 / 架盾音效名。 */
    public String getShieldRaiseSound() {
        return shieldRaiseSound;
    }

    /** @return 收盾音效名。 */
    public String getShieldLowerSound() {
        return shieldLowerSound;
    }

    // -----------------------------------------------------------------
    // 爆炸投射物 Getter（explosive 段）
    // -----------------------------------------------------------------

    /** @return 投射物飞行速度（格/tick）。 */
    public double getExplosiveSpeed() {
        return explosiveSpeed;
    }

    /** @return 引信时间（tick）；撞击方块会提前引爆。 */
    public int getExplosiveFuseTicks() {
        return explosiveFuseTicks;
    }

    /** @return 出生后的撞击检测宽限 tick 数。 */
    public int getExplosiveImpactGraceTicks() {
        return explosiveImpactGraceTicks;
    }

    /** @return 爆炸威力（原版 TNT 是 4.0）。 */
    public float getExplosivePower() {
        return explosivePower;
    }

    /** @return 爆炸是否破坏方块。 */
    public boolean isExplosiveBreakBlocks() {
        return explosiveBreakBlocks;
    }

    /** @return 爆炸是否点燃方块。 */
    public boolean isExplosiveSetFire() {
        return explosiveSetFire;
    }

    /** @return 爆炸是否伤害开枪者自己。 */
    public boolean isExplosiveDamageShooter() {
        return explosiveDamageShooter;
    }

    // -----------------------------------------------------------------
    // 烟雾弹（smoke 段）
    // -----------------------------------------------------------------

    /**
     * 烟雾弹是否启用。
     *
     * <p>关掉后烟雾弹物品仍然可以被 /gun smoke 发出、配方也照常存在，
     * 只是右键不再投掷（避免管理员关功能后玩家囤了一堆能用的东西）。</p>
     *
     * @return 启用返回 true
     */
    public boolean isSmokeEnabled() {
        return smokeEnabled;
    }

    public Material getSmokeMaterial() {
        return smokeMaterial;
    }

    public int getSmokeCustomModelData() {
        return smokeCustomModelData;
    }

    public String getSmokeDisplayName() {
        return smokeDisplayName;
    }

    public double getSmokeThrowSpeed() {
        return smokeThrowSpeed;
    }

    /**
     * 是否瞬爆。
     *
     * <p>true = 右键直接在视线落点起烟，没有飞行过程；
     * false = 投出一枚雪球投射物，落地后起烟。</p>
     *
     * @return 瞬爆返回 true
     */
    public boolean isSmokeInstant() {
        return smokeInstant;
    }

    /** 瞬爆时的最大落点距离（格）。 */
    public double getSmokeThrowRange() {
        return smokeThrowRange;
    }

    public int getSmokeThrowCooldownTicks() {
        return smokeThrowCooldownTicks;
    }

    public double getSmokeRadius() {
        return smokeRadius;
    }

    public int getSmokeDurationTicks() {
        return smokeDurationTicks;
    }

    /**
     * 烟雾粒子类型。
     *
     * @return 粒子；配置无效时是回退后的 CAMPFIRE_COSY_SMOKE，不会是 null
     */
    public org.bukkit.Particle getSmokeParticle() {
        return smokeParticle != null
                ? smokeParticle
                : org.bukkit.Particle.CAMPFIRE_COSY_SMOKE;
    }

    public int getSmokeParticleCount() {
        return smokeParticleCount;
    }

    /**
     * 叠加用的第二种粒子（让烟更浓）。
     *
     * @return 粒子；配置为空或无效时返回 null，表示不叠加
     */
    public org.bukkit.Particle getSmokeExtraParticle() {
        return smokeExtraParticle;
    }

    public int getSmokeParticleIntervalTicks() {
        return smokeParticleIntervalTicks;
    }

    public double getSmokeParticleSpeed() {
        return smokeParticleSpeed;
    }

    public int getSmokeLayers() {
        return smokeLayers;
    }

    public boolean isSmokeHealEnabled() {
        return smokeHealEnabled;
    }

    public double getSmokeHealPerSecond() {
        return smokeHealPerSecond;
    }

    public int getSmokeHealIntervalTicks() {
        return smokeHealIntervalTicks;
    }

    public boolean isSmokeAffectPlayers() {
        return smokeAffectPlayers;
    }

    public boolean isSmokeAffectMobs() {
        return smokeAffectMobs;
    }

    public boolean isSmokeHealThrower() {
        return smokeHealThrower;
    }

    /** 回血时是否生成心形粒子（让玩家看得见在回血）。 */
    public boolean isSmokeHealHeartParticles() {
        return smokeHealHeartParticles;
    }

    public String getSmokeThrowSound() {
        return smokeThrowSound;
    }

    public String getSmokeBurstSound() {
        return smokeBurstSound;
    }

    /**
     * 计算每个回血结算周期应该回复的生命值。
     *
     * <p>{@code amount-per-second} 是"每秒回多少血"，而实际结算按
     * {@code interval-ticks} 分批进行，所以这里要按比例折算，
     * 否则改了 interval 就会连带改变总回血量。</p>
     *
     * @return 单次结算回复的生命值
     */
    public double getSmokeHealPerInterval() {
        return smokeHealPerSecond * smokeHealIntervalTicks / 20.0D;
    }

    public boolean isHitParticles() {
        return hitParticles;
    }

    /**
     * 是否完全取消生物受枪击后的无敌帧（兼容旧的布尔开关）。
     *
     * @return true = 无敌帧完全取消
     */
    public boolean isIgnoreInvulnerability() {
        return ignoreInvulnerability;
    }

    /**
     * 无敌帧缩短比例。
     *
     * <p>语义：
     * <ul>
     *   <li>{@code 0.0} —— 完全原版行为，不做任何处理</li>
     *   <li>{@code 0.5} —— 无敌窗口减半（默认值）</li>
     *   <li>{@code 1.0} —— 完全没有无敌帧（等同于旧版的
     *       {@code ignore-invulnerability: true}）</li>
     * </ul>
     *
     * <p>之所以不再默认"完全取消"：原版 10 tick 的无敌窗口本来就是
     * 用来限制高射速武器的实际 DPS 的。把它彻底清零会让步枪的实战
     * 输出远超设计值（超模），减半则在"连发手感"与"数值平衡"之间取中。
     *
     * @return 缩短比例，范围 [0.0, 1.0]
     */
    public double getInvulnerabilityReduction() {
        // 兼容旧配置：ignore-invulnerability: true 等价于缩短比例 1.0
        if (ignoreInvulnerability) {
            return 1.0D;
        }
        return invulnerabilityReduction;
    }

    public boolean isActionBarEnabled() {
        return actionBarEnabled;
    }

    /**
     * 子弹配方一次合成的默认产出数量。
     *
     * <p>某条子弹配方若没写 {@code result-amount}，就用这个值。
     * 想让所有子弹一次多出一点，只改这一处即可。
     *
     * @return 默认产出数量（可能未经范围收敛，实际使用时会被 clamp 到 [1, 64]）
     */
    public int getDefaultBulletAmount() {
        return defaultBulletAmount;
    }

    public int getActionBarInterval() {
        return actionBarInterval;
    }

    public String getReloadBarSymbol() {
        return reloadBarSymbol;
    }

    public int getReloadBarLength() {
        return reloadBarLength;
    }

    public String getReloadBarEmptyColor() {
        return reloadBarEmptyColor;
    }

    public String getReloadBarFillColor() {
        return reloadBarFillColor;
    }

    /**
     * 获取全部配方定义。
     *
     * @return 配方键（枪械或子弹的配置键名）→ 配方定义（按配置顺序）
     */
    public Map<String, RecipeDefinition> getRecipes() {
        return recipes;
    }

    /** @return 底层 FileConfiguration（只读用途）。 */
    public FileConfiguration getConfig() {
        return config;
    }

    // -----------------------------------------------------------------
    // 内部类：配方定义
    // -----------------------------------------------------------------

    /**
     * 一条合成配方的定义（形状 + 材料映射 + 产出数量）。
     *
     * <p>枪械配方与子弹配方共用本类：{@link #getKey()} 既可能是枪械的配置键
     * （如 "pistol"），也可能是子弹的配置键（如 "pistol_bullet"），
     * 由 {@code CraftListener} 在注册时判断产出什么物品。
     */
    public static class RecipeDefinition {

        private final String key;
        private final List<String> shape;
        private final Map<Character, Material> ingredients;
        private final int resultAmount;

        public RecipeDefinition(String key, List<String> shape,
                                Map<Character, Material> ingredients, int resultAmount) {
            this.key = key;
            this.shape = new ArrayList<>(shape);
            this.ingredients = new LinkedHashMap<>(ingredients);
            this.resultAmount = Math.max(1, resultAmount);
        }

        /** @return 配方键（枪械或子弹的配置键名）。 */
        public String getKey() {
            return key;
        }

        /** @return 该配方是枪械配方还是子弹配方。 */
        public boolean isGunRecipe() {
            return GunType.fromString(key) != null;
        }

        /** @return 该配方是子弹配方还是枪械配方。 */
        public boolean isBulletRecipe() {
            return !isGunRecipe() && BulletType.fromString(key) != null;
        }

        /** @return 该配方是不是战术盾牌配方（新造 + 修复共用同一条配方）。 */
        public boolean isShieldRecipe() {
            return com.yourname.gunsystem.shield.ShieldManager.RECIPE_KEY.equals(key);
        }

        /** @return 该配方是不是烟雾弹配方。 */
        public boolean isSmokeRecipe() {
            return com.yourname.gunsystem.smoke.SmokeManager.RECIPE_KEY.equals(key);
        }

        /** @return 3 行配方形状。 */
        public List<String> getShape() {
            return shape;
        }

        /** @return 字符 → 材质 的映射。 */
        public Map<Character, Material> getIngredients() {
            return ingredients;
        }

        /** @return 一次合成产出的物品数量。 */
        public int getResultAmount() {
            return resultAmount;
        }
    }
}
