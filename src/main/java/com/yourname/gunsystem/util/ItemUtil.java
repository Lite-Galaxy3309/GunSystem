package com.yourname.gunsystem.util;

import com.yourname.gunsystem.GunSystem;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/**
 * 物品工具类：负责枪械 / 子弹的 PersistentDataContainer（PDC）读写。
 *
 * <p>本项目不使用 NBT-API、不使用 NMS、不使用反射。所有自定义数据都通过
 * Bukkit 官方的 {@link PersistentDataContainer} 存放，持久化在物品的
 * {@code minecraft:custom_data} 中，重启服务器后依然保留。
 *
 * <p>PDC 的键必须在插件启用后创建，因此本类的 Key 都是懒加载的。
 */
public final class ItemUtil {

    // ---------------------------------------------------------------
    // PDC 键名常量
    // ---------------------------------------------------------------

    /** 枪械类型键（值为 GunType 的枚举名，如 "PISTOL"）。 */
    private static final String KEY_GUN_TYPE = "gun_type";

    /** 弹匣内剩余弹药数键（Integer）。 */
    private static final String KEY_AMMO = "gun_ammo";

    /** 子弹类型键（值为 BulletType 的枚举名，如 "PISTOL_BULLET"）。 */
    private static final String KEY_BULLET_TYPE = "bullet_type";

    /**
     * 战术盾牌剩余耐久键（Integer）。
     *
     * <p>用 -1 表示"这不是战术盾牌"。0 是一个合法值（盾牌已损毁但还在），
     * 所以不能用 0 当哨兵值。</p>
     */
    private static final String KEY_SHIELD_DURABILITY = "shield_durability";

    /**
     * 烟雾弹标记键（Integer，值为 1）。
     *
     * <p>烟雾弹是一个可以堆叠的普通物品（默认雪球），靠这个键与"真雪球"区分。
     * 用 1 而不是"键存在"当判据，是为了将来能扩展成"烟雾弹剩余数量"之类的语义。</p>
     */
    private static final String KEY_SMOKE_GRENADE = "smoke_grenade";

    // 懒加载的 NamespacedKey 缓存
    private static NamespacedKey gunTypeKey;
    private static NamespacedKey ammoKey;
    private static NamespacedKey bulletTypeKey;
    private static NamespacedKey shieldDurabilityKey;
    private static NamespacedKey smokeGrenadeKey;

    /** 工具类不允许实例化。 */
    private ItemUtil() {
    }

    // ---------------------------------------------------------------
    // 键初始化
    // ---------------------------------------------------------------

    /**
     * 初始化所有 NamespacedKey。
     *
     * <p>必须在插件 onEnable() 中调用一次；重载配置时不需要重复调用，
     * 因为键本身与配置内容无关。
     *
     * @param plugin 插件主类实例
     */
    public static void init(GunSystem plugin) {
        gunTypeKey = new NamespacedKey(plugin, KEY_GUN_TYPE);
        ammoKey = new NamespacedKey(plugin, KEY_AMMO);
        bulletTypeKey = new NamespacedKey(plugin, KEY_BULLET_TYPE);
        shieldDurabilityKey = new NamespacedKey(plugin, KEY_SHIELD_DURABILITY);
        smokeGrenadeKey = new NamespacedKey(plugin, KEY_SMOKE_GRENADE);
    }

    // ---------------------------------------------------------------
    // 基础读写
    // ---------------------------------------------------------------

    /**
     * 从物品的 PDC 中读取一个字符串。
     *
     * @param item 目标物品，可以为 null
     * @param key  键，可以为 null
     * @return 读取到的值；物品为空 / 没有该键时返回 null
     */
    public static String readString(ItemStack item, NamespacedKey key) {
        if (item == null || item.getType() == Material.AIR || key == null) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return null;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        // has() 检查避免在类型不匹配时抛出异常
        if (!pdc.has(key, PersistentDataType.STRING)) {
            return null;
        }
        return pdc.get(key, PersistentDataType.STRING);
    }

    /**
     * 往物品的 PDC 中写入一个字符串。
     *
     * @param item  目标物品（会被就地修改）
     * @param key   键
     * @param value 值
     */
    public static void writeString(ItemStack item, NamespacedKey key, String value) {
        if (item == null || item.getType() == Material.AIR || key == null) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, value);
        item.setItemMeta(meta);
    }

    /**
     * 从物品的 PDC 中读取一个整数。
     *
     * @param item         目标物品
     * @param key          键
     * @param defaultValue 没有该键时返回的默认值
     * @return 读取到的整数，或默认值
     */
    public static int readInt(ItemStack item, NamespacedKey key, int defaultValue) {
        if (item == null || item.getType() == Material.AIR || key == null) {
            return defaultValue;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return defaultValue;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        if (!pdc.has(key, PersistentDataType.INTEGER)) {
            return defaultValue;
        }
        Integer value = pdc.get(key, PersistentDataType.INTEGER);
        return value == null ? defaultValue : value;
    }

    /**
     * 往物品的 PDC 中写入一个整数。
     *
     * @param item  目标物品（会被就地修改）
     * @param key   键
     * @param value 值
     */
    public static void writeInt(ItemStack item, NamespacedKey key, int value) {
        if (item == null || item.getType() == Material.AIR || key == null) {
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return;
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, value);
        item.setItemMeta(meta);
    }

    // ---------------------------------------------------------------
    // 枪械：类型标记
    // ---------------------------------------------------------------

    /**
     * 写入枪械类型标记，使该物品被识别为一把枪。
     *
     * @param item    目标物品
     * @param typeName GunType 的枚举名
     */
    public static void markAsGun(ItemStack item, String typeName) {
        writeString(item, gunTypeKey, typeName);
    }

    /**
     * 读取物品上的枪械类型标记。
     *
     * @param item 目标物品
     * @return GunType 枚举名；不是枪械时返回 null
     */
    public static String getGunTypeName(ItemStack item) {
        return readString(item, gunTypeKey);
    }

    /**
     * 判断该物品是否为 GunSystem 的枪械。
     *
     * @param item 目标物品
     * @return 是枪械返回 true
     */
    public static boolean isGun(ItemStack item) {
        String typeName = getGunTypeName(item);
        return typeName != null && !typeName.isEmpty();
    }

    // ---------------------------------------------------------------
    // 枪械：弹匣
    // ---------------------------------------------------------------

    /**
     * 写入枪械当前弹匣内剩余弹药数。
     *
     * @param item  枪械物品
     * @param ammo  剩余弹药数（负数会被修正为 0）
     */
    public static void setAmmo(ItemStack item, int ammo) {
        writeInt(item, ammoKey, Math.max(0, ammo));
    }

    /**
     * 读取枪械当前弹匣内剩余弹药数。
     *
     * @param item 枪械物品
     * @return 剩余弹药数；没有该键时返回 -1，表示"尚未初始化"
     */
    public static int getAmmo(ItemStack item) {
        return readInt(item, ammoKey, -1);
    }

    // ---------------------------------------------------------------
    // 子弹
    // ---------------------------------------------------------------

    /**
     * 写入子弹类型标记，使该物品被识别为一种子弹。
     *
     * @param item     目标物品
     * @param typeName BulletType 的枚举名
     */
    public static void markAsBullet(ItemStack item, String typeName) {
        writeString(item, bulletTypeKey, typeName);
    }

    /**
     * 读取物品上的子弹类型标记。
     *
     * @param item 目标物品
     * @return BulletType 枚举名；不是子弹时返回 null
     */
    public static String getBulletTypeName(ItemStack item) {
        return readString(item, bulletTypeKey);
    }

    /**
     * 判断该物品是否为 GunSystem 的子弹。
     *
     * @param item 目标物品
     * @return 是子弹返回 true
     */
    public static boolean isBullet(ItemStack item) {
        String typeName = getBulletTypeName(item);
        return typeName != null && !typeName.isEmpty();
    }

    // ---------------------------------------------------------------
    // 战术盾牌
    // ---------------------------------------------------------------

    /**
     * 把物品标记成战术盾牌，并写入初始耐久。
     *
     * @param item          目标物品
     * @param maxDurability 初始（满）耐久
     */
    public static void markAsShield(ItemStack item, int maxDurability) {
        writeInt(item, shieldDurabilityKey, Math.max(0, maxDurability));
    }

    /**
     * 判断该物品是否为 GunSystem 的战术盾牌。
     *
     * <p>判据是 PDC 里存在耐久键。<b>0 耐久也算战术盾牌</b>
     * （已损毁但还能修复），因此不能用 0 当"不是盾牌"的判据。</p>
     *
     * @param item 目标物品
     * @return 是战术盾牌返回 true
     */
    public static boolean isTacticalShield(ItemStack item) {
        return item != null
                && item.getType() != Material.AIR
                && readInt(item, shieldDurabilityKey, -1) >= 0;
    }

    /**
     * 读取战术盾牌的剩余耐久。
     *
     * @param item         目标物品
     * @param defaultValue 不是战术盾牌时返回的值
     * @return 剩余耐久
     */
    public static int getShieldDurability(ItemStack item, int defaultValue) {
        return readInt(item, shieldDurabilityKey, defaultValue);
    }

    /**
     * 写入战术盾牌的剩余耐久。
     *
     * @param item       目标物品
     * @param durability 剩余耐久（负数会被修正为 0）
     */
    public static void setShieldDurability(ItemStack item, int durability) {
        writeInt(item, shieldDurabilityKey, Math.max(0, durability));
    }

    // ---------------------------------------------------------------
    // 烟雾弹
    // ---------------------------------------------------------------

    /**
     * 把物品标记成烟雾弹。
     *
     * @param item 目标物品
     */
    public static void markAsSmokeGrenade(ItemStack item) {
        writeInt(item, smokeGrenadeKey, 1);
    }

    /**
     * 判断该物品是否为 GunSystem 的烟雾弹。
     *
     * @param item 目标物品
     * @return 是烟雾弹返回 true
     */
    public static boolean isSmokeGrenade(ItemStack item) {
        return item != null
                && item.getType() != Material.AIR
                && readInt(item, smokeGrenadeKey, 0) > 0;
    }

    // ---------------------------------------------------------------
    // 便捷方法：物品构建
    // ---------------------------------------------------------------

    /**
     * 应用显示名称与 Lore，自动处理颜色代码。
     *
     * <p>使用 Paper 1.20.1 内置的 Adventure API（{@code displayName(Component)} /
     * {@code lore(List&lt;Component&gt;)}），而不是已废弃的
     * {@code setDisplayName(String)} 与 {@code setLore(List&lt;String&gt;)}，
     * 因此不会有弃用警告，且客户端支持更好。
     *
     * @param meta        物品元数据
     * @param displayName 显示名称（支持 &amp; 颜色代码），为 null 时不修改
     * @param lore        Lore 列表（支持 &amp; 颜色代码），为 null 或空时不修改
     */
    public static void applyNameAndLore(ItemMeta meta, String displayName, List<String> lore) {
        if (meta == null) {
            return;
        }
        if (displayName != null && !displayName.isEmpty()) {
            meta.displayName(TextUtil.toComponent(displayName));
        }
        if (lore != null && !lore.isEmpty()) {
            meta.lore(TextUtil.toComponents(lore));
        }
    }

    /**
     * 判断两个物品是否为"同一种"可堆叠物品（材质、PDC 标记、CustomModelData 都相同）。
     * 用于统计背包中某种子弹的总数。
     *
     * @param a 物品 A
     * @param b 物品 B
     * @return 同类返回 true
     */
    public static boolean isSameCustomItem(ItemStack a, ItemStack b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.getType() != b.getType()) {
            return false;
        }
        String bulletA = getBulletTypeName(a);
        String bulletB = getBulletTypeName(b);
        if (bulletA == null || bulletB == null) {
            return false;
        }
        if (!bulletA.equals(bulletB)) {
            return false;
        }
        ItemMeta metaA = a.getItemMeta();
        ItemMeta metaB = b.getItemMeta();
        if (metaA == null || metaB == null) {
            return false;
        }
        return metaA.getCustomModelData() == metaB.getCustomModelData();
    }
}
