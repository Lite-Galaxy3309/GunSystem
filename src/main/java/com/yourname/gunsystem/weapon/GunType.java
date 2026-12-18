package com.yourname.gunsystem.weapon;

import com.yourname.gunsystem.bullet.BulletType;

import java.util.Locale;

/**
 * 枪械类型枚举。
 *
 * <p>六个枚举常量与需求表格中的六把枪一一对应，并各自绑定默认的子弹类型
 * （榴弹枪没有自定义子弹，绑定的是 null，因为它用原版 TNT 当弹药）。
 * 实际的伤害 / 射速 / 弹匣等数值全部来自 config.yml，本枚举只负责
 * "身份标识" 与 "默认值"，方便在配置缺失时优雅降级。
 */
public enum GunType {

    /**
     * 手枪：伤害 6，射速 4/s，弹匣 12，穿透 0，射程 30，换弹 1.5s，后坐力小。
     *
     * <p>变焦 1.25×（机械瞄具级别的轻微拉近），镜头抖动倍率 1.0（基准）。</p>
     */
    PISTOL("pistol", "&b手枪", 1001, BulletType.PISTOL_BULLET,
            /*damage*/ 6.0D, /*fireRate*/ 4.0D, /*magazine*/ 12, /*penetration*/ 0,
            /*range*/ 30.0D, /*reloadTime*/ 1.5D, /*falloffStart*/ 15.0D,
            /*falloffPerBlock*/ 0.05D, /*recoil*/ 1.4D,
            /*zoom*/ 1.25D, /*shakeMultiplier*/ 1.0D),

    /**
     * 步枪：伤害 8，射速 8/s，弹匣 30，穿透 1，射程 50，换弹 2.5s，后坐力中。
     *
     * <p>变焦 1.5×（红点/低倍镜），镜头抖动倍率 1.0（基准）。</p>
     */
    RIFLE("rifle", "&a步枪", 1002, BulletType.RIFLE_BULLET,
            /*damage*/ 8.0D, /*fireRate*/ 8.0D, /*magazine*/ 30, /*penetration*/ 1,
            /*range*/ 50.0D, /*reloadTime*/ 2.5D, /*falloffStart*/ 25.0D,
            /*falloffPerBlock*/ 0.03D, /*recoil*/ 2.4D,
            /*zoom*/ 1.5D, /*shakeMultiplier*/ 1.0D),

    /**
     * 狙击枪：射速 1/s，弹匣 5，穿透 3，射程 100，换弹 3.5s，后坐力大。
     *
     * <p>伤害 95（配合狙击弹 +5 = 100）：近距离一枪带走 100 血以内的目标，
     * 100 格处衰减为 ×0.8，单发仍有 80。</p>
     *
     * <p>变焦 4.0×（高倍狙击镜），镜头抖动倍率 1.6（重枪开火时镜头晃得更厉害）。</p>
     */
    SNIPER("sniper", "&c&l狙击枪", 1003, BulletType.SNIPER_BULLET,
            /*damage*/ 95.0D, /*fireRate*/ 1.0D, /*magazine*/ 5, /*penetration*/ 3,
            /*range*/ 100.0D, /*reloadTime*/ 3.5D, /*falloffStart*/ 80.0D,
            /*falloffPerBlock*/ 0.01D, /*recoil*/ 7.0D,
            /*zoom*/ 4.0D, /*shakeMultiplier*/ 1.6D),

    /**
     * 冲锋枪：伤害 6，射速 12/s，弹匣 30，穿透 0，射程 35，换弹 2.0s，后坐力小。
     *
     * <p>定位是"便宜的全自动入门枪"：合成材料是铜锭，单发伤害低但泼水快，
     * 适合近距离。射程与衰减都比步枪短，逼你贴近了打。</p>
     *
     * <p>变焦 1.3×（几乎没有倍率），镜头抖动 0.8（比手枪还轻）。</p>
     */
    SMG("smg", "&e&l冲锋枪", 1005, BulletType.SMG_BULLET,
            /*damage*/ 6.0D, /*fireRate*/ 12.0D, /*magazine*/ 30, /*penetration*/ 0,
            /*range*/ 35.0D, /*reloadTime*/ 2.0D, /*falloffStart*/ 12.0D,
            /*falloffPerBlock*/ 0.06D, /*recoil*/ 1.2D,
            /*zoom*/ 1.3D, /*shakeMultiplier*/ 0.8D),

    /**
     * 机关枪：伤害 9，射速 10/s，弹匣 100，穿透 2，射程 60，换弹 5.0s，后坐力大。
     *
     * <p>定位是"阵地压制"：100 发弹匣 + 穿透 2 可以一路扫穿一排敌人，
     * 代价是 5 秒的换弹时间与很大的后坐力。合成材料是钻石 + 下界合金锭，
     * 是目前最贵的一把。</p>
     *
     * <p>变焦 1.5×，镜头抖动 1.4（仅次于狙击枪）。</p>
     */
    MACHINE_GUN("machine_gun", "&6&l机关枪", 1006, BulletType.MACHINE_GUN_BULLET,
            /*damage*/ 9.0D, /*fireRate*/ 10.0D, /*magazine*/ 100, /*penetration*/ 2,
            /*range*/ 60.0D, /*reloadTime*/ 5.0D, /*falloffStart*/ 30.0D,
            /*falloffPerBlock*/ 0.03D, /*recoil*/ 3.2D,
            /*zoom*/ 1.5D, /*shakeMultiplier*/ 1.4D),

    /**
     * 榴弹枪：发射真正的 TNT，弹药是<b>原版 TNT 物品</b>。
     *
     * <p>没有对应的自定义子弹——它用原版 TNT 当弹药，所以
     * {@code defaultBulletType} 是 null，并且 {@code explosive} 为 true。</p>
     *
     * <p>伤速 1 发/秒、弹匣 6 发、换弹 4 秒：射速慢、换弹久，
     * 让每一发都需要瞄准。伤害不来自 {@code damage} 字段，而是爆炸本身，
     * 具体威力在 config.yml 的 {@code explosive.power} 里配置。</p>
     *
     * <p>后坐力与镜头抖动都很大（重武器），变焦 1.6×。</p>
     */
    GRENADE_LAUNCHER("grenade_launcher", "&4&l榴弹枪", 1007, null,
            /*damage*/ 0.0D, /*fireRate*/ 1.0D, /*magazine*/ 6, /*penetration*/ 0,
            /*range*/ 60.0D, /*reloadTime*/ 4.0D, /*falloffStart*/ 60.0D,
            /*falloffPerBlock*/ 0.0D, /*recoil*/ 5.0D,
            /*zoom*/ 1.6D, /*shakeMultiplier*/ 1.8D);

    // -----------------------------------------------------------------
    // 字段
    // -----------------------------------------------------------------

    /** config.yml 中 weapons.<configKey> 的键名。 */
    private final String configKey;

    /** 默认显示名称（带颜色代码）。 */
    private final String defaultDisplayName;

    /** 默认 CustomModelData。 */
    private final int defaultCustomModelData;

    /** 默认使用的子弹类型。 */
    private final BulletType defaultBulletType;

    private final double defaultDamage;
    private final double defaultFireRate;
    private final int defaultMagazineSize;
    private final int defaultPenetration;
    private final double defaultRange;
    private final double defaultReloadTime;
    private final double defaultFalloffStart;
    private final double defaultFalloffPerBlock;
    private final double defaultRecoil;

    /**
     * 默认瞄准变焦倍率。
     *
     * <p>1.0 = 不变焦；&gt; 1.0 表示拉近。需要 ProtocolLib 才能真正生效，
     * 没有 ProtocolLib 时该项被忽略（瞄准仍然有缓慢/减后坐力/加射程的效果）。</p>
     */
    private final double defaultZoom;

    /**
     * 默认开火镜头抖动倍率（相对 config 里 camera.fire-shake.intensity 的倍数）。
     *
     * <p>用来区分轻重武器：手枪 1.0、狙击枪 1.6。</p>
     */
    private final double defaultShakeMultiplier;

    GunType(String configKey, String defaultDisplayName, int defaultCustomModelData,
            BulletType defaultBulletType, double defaultDamage, double defaultFireRate,
            int defaultMagazineSize, int defaultPenetration, double defaultRange,
            double defaultReloadTime, double defaultFalloffStart,
            double defaultFalloffPerBlock, double defaultRecoil,
            double defaultZoom, double defaultShakeMultiplier) {
        this.configKey = configKey;
        this.defaultDisplayName = defaultDisplayName;
        this.defaultCustomModelData = defaultCustomModelData;
        this.defaultBulletType = defaultBulletType;
        this.defaultDamage = defaultDamage;
        this.defaultFireRate = defaultFireRate;
        this.defaultMagazineSize = defaultMagazineSize;
        this.defaultPenetration = defaultPenetration;
        this.defaultRange = defaultRange;
        this.defaultReloadTime = defaultReloadTime;
        this.defaultFalloffStart = defaultFalloffStart;
        this.defaultFalloffPerBlock = defaultFalloffPerBlock;
        this.defaultRecoil = defaultRecoil;
        this.defaultZoom = defaultZoom;
        this.defaultShakeMultiplier = defaultShakeMultiplier;
    }

    // -----------------------------------------------------------------
    // 查找
    // -----------------------------------------------------------------

    /**
     * 按名称查找枪械类型，大小写不敏感，同时支持配置键名和枚举名。
     *
     * <p>可接受的写法：{@code pistol}、{@code PISTOL}、{@code Pistol}。
     *
     * @param name 名称，可以为 null
     * @return 匹配的枚举；找不到时返回 null
     */
    public static GunType fromString(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String normalized = name.trim().toLowerCase(Locale.ROOT);
        for (GunType type : values()) {
            if (type.configKey.equals(normalized) || type.name().toLowerCase(Locale.ROOT).equals(normalized)) {
                return type;
            }
        }
        return null;
    }

    // -----------------------------------------------------------------
    // Getter
    // -----------------------------------------------------------------

    /** @return config.yml 中的配置键名，如 "pistol"。 */
    public String getConfigKey() {
        return configKey;
    }

    /** @return 默认显示名称（带颜色代码）。 */
    public String getDefaultDisplayName() {
        return defaultDisplayName;
    }

    /** @return 默认 CustomModelData。 */
    public int getDefaultCustomModelData() {
        return defaultCustomModelData;
    }

    /** @return 默认子弹类型。 */
    public BulletType getDefaultBulletType() {
        return defaultBulletType;
    }

    public double getDefaultDamage() {
        return defaultDamage;
    }

    public double getDefaultFireRate() {
        return defaultFireRate;
    }

    public int getDefaultMagazineSize() {
        return defaultMagazineSize;
    }

    public int getDefaultPenetration() {
        return defaultPenetration;
    }

    public double getDefaultRange() {
        return defaultRange;
    }

    public double getDefaultReloadTime() {
        return defaultReloadTime;
    }

    public double getDefaultFalloffStart() {
        return defaultFalloffStart;
    }

    public double getDefaultFalloffPerBlock() {
        return defaultFalloffPerBlock;
    }

    public double getDefaultRecoil() {
        return defaultRecoil;
    }

    /** @return 默认瞄准变焦倍率（1.0 = 不变焦）。 */
    public double getDefaultZoom() {
        return defaultZoom;
    }

    /** @return 默认开火镜头抖动倍率。 */
    public double getDefaultShakeMultiplier() {
        return defaultShakeMultiplier;
    }

    /**
     * 计算两次开火之间的冷却时间（毫秒）。
     *
     * <p>射速单位是"发/秒"，因此冷却 = 1000 / 射速。
     * 例如射速 4/s → 250ms；射速 8/s → 125ms。
     *
     * @return 冷却毫秒数，至少为 1ms，避免射速异常导致除零
     */
    public long getDefaultFireCooldownMillis() {
        if (defaultFireRate <= 0.0D) {
            return 1000L;
        }
        return Math.max(1L, Math.round(1000.0D / defaultFireRate));
    }
}
