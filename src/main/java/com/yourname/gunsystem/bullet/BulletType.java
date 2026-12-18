package com.yourname.gunsystem.bullet;

import org.bukkit.Material;
import org.bukkit.potion.PotionEffectType;

import java.util.Locale;

/**
 * 子弹类型枚举。
 *
 * <p>五种枪使用五种不同的子弹，通过 CustomModelData 区分外观。
 * 与 {@link com.yourname.gunsystem.weapon.GunType} 一样，具体数值以
 * config.yml 为准，这里只提供默认值。
 */
public enum BulletType {

    /** 手枪弹：伤害加成 +0，无特殊效果。 */
    PISTOL_BULLET("pistol_bullet", "&7手枪弹", 2001, 0.0D),

    /** 步枪弹：伤害加成 +2，无特殊效果。 */
    RIFLE_BULLET("rifle_bullet", "&a步枪弹", 2002, 2.0D),

    /** 狙击弹：伤害加成 +5，命中时附带 2 秒缓慢 I。 */
    SNIPER_BULLET("sniper_bullet", "&c狙击弹", 2003, 5.0D),

    /** 冲锋弹：伤害加成 +1，无特殊效果。射速高，靠数量取胜。 */
    SMG_BULLET("smg_bullet", "&e冲锋弹", 2004, 1.0D),

    /** 机关枪弹：伤害加成 +3，无特殊效果。成本最高（下界合金 + 钻石）。 */
    MACHINE_GUN_BULLET("machine_gun_bullet", "&6机关枪弹", 2005, 3.0D);

    /** 狙击弹特殊效果：缓慢 I，持续 2 秒（40 tick），amplifier 0 = I 级。 */
    public static final PotionEffectType SNIPER_EFFECT_TYPE = PotionEffectType.SLOW;
    public static final int SNIPER_EFFECT_DURATION_TICKS = 40;
    public static final int SNIPER_EFFECT_AMPLIFIER = 0;

    // -----------------------------------------------------------------
    // 字段
    // -----------------------------------------------------------------

    /** config.yml 中 bullets.<configKey> 的键名。 */
    private final String configKey;

    /** 默认显示名称（带颜色代码）。 */
    private final String defaultDisplayName;

    /** 默认 CustomModelData。 */
    private final int defaultCustomModelData;

    /** 默认伤害加成。 */
    private final double defaultDamageBonus;

    BulletType(String configKey, String defaultDisplayName,
               int defaultCustomModelData, double defaultDamageBonus) {
        this.configKey = configKey;
        this.defaultDisplayName = defaultDisplayName;
        this.defaultCustomModelData = defaultCustomModelData;
        this.defaultDamageBonus = defaultDamageBonus;
    }

    // -----------------------------------------------------------------
    // 查找
    // -----------------------------------------------------------------

    /**
     * 按名称查找子弹类型，大小写不敏感，同时支持配置键名和枚举名。
     *
     * <p>可接受的写法：{@code pistol_bullet}、{@code PISTOL_BULLET}、
     * {@code pistolbullet}（下划线可省略）。
     *
     * @param name 名称，可以为 null
     * @return 匹配的枚举；找不到时返回 null
     */
    public static BulletType fromString(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String normalized = name.trim().toLowerCase(Locale.ROOT);
        // 去掉下划线 / 连字符，让 pistol-bullet、pistolbullet 也能匹配
        String compact = normalized.replace("_", "").replace("-", "");
        for (BulletType type : values()) {
            String enumLower = type.name().toLowerCase(Locale.ROOT);
            if (type.configKey.equals(normalized)
                    || enumLower.equals(normalized)
                    || enumLower.replace("_", "").equals(compact)) {
                return type;
            }
        }
        return null;
    }

    // -----------------------------------------------------------------
    // Getter
    // -----------------------------------------------------------------

    /** @return config.yml 中的配置键名，如 "pistol_bullet"。 */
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

    /** @return 默认伤害加成。 */
    public double getDefaultDamageBonus() {
        return defaultDamageBonus;
    }

    /** @return 默认材质（萤石粉 / FLINT，配合 CustomModelData 做子弹外观）。 */
    public Material getDefaultMaterial() {
        return Material.FLINT;
    }

    /**
     * 该种子弹是否带有"命中时施加缓慢效果"的特殊能力。
     * 目前只有狙击弹带有；配置文件可通过 effects 列表覆盖。
     *
     * @return 带特殊效果返回 true
     */
    public boolean hasDefaultSpecialEffect() {
        return this == SNIPER_BULLET;
    }
}
