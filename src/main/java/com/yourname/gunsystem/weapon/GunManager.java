package com.yourname.gunsystem.weapon;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.bullet.BulletManager;
import com.yourname.gunsystem.config.ConfigManager;
import com.yourname.gunsystem.util.ItemUtil;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 枪械管理器。
 *
 * <p>职责：
 * <ul>
 *   <li>持有所有已加载的 {@link Gun} 属性对象</li>
 *   <li>构建枪械物品（材质 + CustomModelData + Unbreakable + 名称/Lore + PDC）</li>
 *   <li>读写玩家手中枪械的弹匣（基于 PDC，物品本身就记住剩余子弹）</li>
 *   <li>维护开火 / 换弹冷却与换弹状态缓存，并在玩家退出时清理</li>
 * </ul>
 */
public class GunManager {

    private final GunSystem plugin;

    /** 枪械属性缓存：每种枪一个 Gun。 */
    private final Map<GunType, Gun> guns = new EnumMap<>(GunType.class);

    /**
     * 开火冷却缓存：UUID → 上次开火的时间戳（毫秒）。
     *
     * <p>玩家退出/换世界时会被清理，避免长期运行下的内存泄漏。
     */
    private final Map<java.util.UUID, Long> fireCooldowns = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 换弹状态缓存：UUID → 换弹结束的<b>服务器 tick</b>。
     *
     * <p><b>必须用 tick 而不是墙钟毫秒。</b>换弹的实际执行者是
     * {@code ReloadListener.ReloadTask}，它每 tick 累加一次 {@code elapsed}，
     * 也就是按"服务器 tick"计时。如果这里用 {@code System.currentTimeMillis()}
     * 做截止时间，两者在 TPS &lt; 20 时就会脱节：</p>
     * <pre>
     *   20 TPS：1 tick = 50ms  → 两个时钟完全对齐
     *   16 TPS：1 tick = 62.5ms → 墙钟先到期，任务却还没跑够 tick 数
     * </pre>
     * <p>旧实现里 ReloadTask 一旦发现 {@code isReloading} 变 false 就中止，
     * 于是 TPS 掉到 16~19 时换弹会"跑到一半被判定成已结束"，弹药永远填不上——
     * 表现就是换弹无效。改成 tick 计时后两个时钟同源，与 TPS 无关。</p>
     */
    private final Map<java.util.UUID, Integer> reloadUntilTick = new java.util.concurrent.ConcurrentHashMap<>();

    /** 换弹开始时记录的总时长（tick），用于计算进度条百分比。 */
    private final Map<java.util.UUID, Integer> reloadDurationTicks = new java.util.concurrent.ConcurrentHashMap<>();

    public GunManager(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 配置加载
    // -----------------------------------------------------------------

    /**
     * 从配置重新加载所有枪械属性。
     * 在 onEnable() 和 /gun reload 时调用。
     *
     * @param configManager 配置管理器
     * @param bulletManager 子弹管理器（用于取子弹显示名生成 Lore）
     */
    public void loadFromConfig(ConfigManager configManager, BulletManager bulletManager) {
        guns.clear();
        for (GunType type : GunType.values()) {
            guns.put(type, configManager.loadGun(type, bulletManager));
        }
    }

    /**
     * 获取某种枪的属性。
     *
     * @param type 枪械类型
     * @return 枪械属性；type 为 null 时返回 null
     */
    public Gun getGun(GunType type) {
        return type == null ? null : guns.get(type);
    }

    // -----------------------------------------------------------------
    // 物品构建
    // -----------------------------------------------------------------

    /**
     * 创建一把枪械物品。
     *
     * <p>包含：
     * <ul>
     *   <li>Unbreakable = true（无限耐久，需求明确要求）</li>
     *   <li>CustomModelData（手枪 1001 / 步枪 1002 / 狙击枪 1003）</li>
     *   <li>带颜色的显示名称</li>
     *   <li>包含伤害、射速、弹匣等属性的 Lore</li>
     *   <li>PDC 数据：gun_type（枪械类型）+ gun_ammo（当前弹匣）</li>
     * </ul>
     *
     * @param type 枪械类型
     * @return 构建好的枪械物品；type 非法时返回 null
     */
    public ItemStack createGun(GunType type) {
        Gun gun = getGun(type);
        if (gun == null) {
            return null;
        }

        Material material = gun.getMaterial() == null ? Material.CROSSBOW : gun.getMaterial();
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }

        // 无限耐久
        meta.setUnbreakable(true);

        // 通过 CustomModelData 区分不同枪械的外观
        meta.setCustomModelData(gun.getCustomModelData());

        // 显示名称 + Lore（Lore 中包含伤害、射速、弹匣等属性）
        List<String> lore = gun.buildLore(resolveAmmoName(gun));
        ItemUtil.applyNameAndLore(meta, gun.getDisplayName(), lore);

        // PDC：枪械类型标记 + 初始弹匣（满弹匣，方便直接开箱即用）
        meta.getPersistentDataContainer().set(
                getGunTypeKey(), org.bukkit.persistence.PersistentDataType.STRING, type.name());
        meta.getPersistentDataContainer().set(
                getAmmoKey(), org.bukkit.persistence.PersistentDataType.INTEGER, gun.getMagazineSize());

        item.setItemMeta(meta);
        return item;
    }

    /** 用于构建物品的 PDC 键（与 ItemUtil 中保持一致）。 */
    private org.bukkit.NamespacedKey getGunTypeKey() {
        return new org.bukkit.NamespacedKey(plugin, "gun_type");
    }

    /** 用于构建物品的 PDC 键（与 ItemUtil 中保持一致）。 */
    private org.bukkit.NamespacedKey getAmmoKey() {
        return new org.bukkit.NamespacedKey(plugin, "gun_ammo");
    }

    /**
     * 把枪械的名称与 Lore 写进一个已存在的 ItemMeta。
     *
     * <p>只改名称与 Lore，<b>不动 PDC</b>，因此不会影响弹匣数据。
     *
     * @param meta 物品元数据（会被就地修改）
     * @param gun  枪械属性
     */
    public void applyGunLore(ItemMeta meta, Gun gun) {
        if (meta == null || gun == null) {
            return;
        }
        List<String> lore = gun.buildLore(resolveAmmoName(gun));
        ItemUtil.applyNameAndLore(meta, gun.getDisplayName(), lore);
    }

    /**
     * 生成"这把枪用什么弹药"的显示名称，用于 Lore 的"弹药"一行。
     *
     * <p>三种情况：</p>
     * <ul>
     *   <li>用原版物品当弹药（如榴弹枪用 TNT）→ 直接用材质名，例如 {@code TNT}</li>
     *   <li>用本插件的自定义子弹 → 取子弹配置里的显示名称</li>
     *   <li>两者都没有（配置写错）→ 返回 null，Lore 会显示"未知"</li>
     * </ul>
     *
     * @param gun 枪械属性
     * @return 显示名称；无法确定时返回 null
     */
    private String resolveAmmoName(Gun gun) {
        if (gun.getAmmoItem() != null) {
            // 原版物品没有自定义名称，用材质名即可（TNT / ...）
            return "&f" + gun.getAmmoItem().name();
        }
        if (gun.getBulletType() != null) {
            return plugin.getBulletManager().getData(gun.getBulletType()).getDisplayName();
        }
        return null;
    }

    // -----------------------------------------------------------------
    // 枪械识别
    // -----------------------------------------------------------------

    /**
     * 从物品解析出枪械属性。
     *
     * <p>返回 null 的情况：物品为空、不是本插件的枪、或枪械类型在配置里被删除。
     *
     * @param item 物品
     * @return 枪械属性或 null
     */
    public Gun resolveGun(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return null;
        }
        String typeName = ItemUtil.getGunTypeName(item);
        if (typeName == null) {
            return null;
        }
        GunType type = GunType.fromString(typeName);
        return getGun(type);
    }

    /**
     * 判断物品是否为本插件的枪械。
     *
     * @param item 物品
     * @return 是枪械返回 true
     */
    public boolean isGun(ItemStack item) {
        return resolveGun(item) != null;
    }

    // -----------------------------------------------------------------
    // 弹匣读写（PDC）
    // -----------------------------------------------------------------

    /**
     * 读取枪械当前弹匣内的弹药数。
     *
     * <p>如果物品上没有该 PDC 键（例如用命令刷出的旧物品），会自动
     * 初始化为满弹匣并写回物品，保证后续逻辑一致。
     *
     * @param item 枪械物品
     * @return 当前弹药数；不是枪械时返回 0
     */
    public int getAmmo(ItemStack item) {
        Gun gun = resolveGun(item);
        if (gun == null) {
            return 0;
        }
        int ammo = ItemUtil.getAmmo(item);
        if (ammo < 0) {
            // 未初始化：填满弹匣并写回
            ammo = gun.getMagazineSize();
            ItemUtil.setAmmo(item, ammo);
        }
        return Math.min(ammo, gun.getMagazineSize());
    }

    /**
     * 设置枪械弹匣内的弹药数（会裁剪到 0 ~ 弹匣容量）。
     *
     * @param item 枪械物品
     * @param ammo 新的弹药数
     */
    public void setAmmo(ItemStack item, int ammo) {
        Gun gun = resolveGun(item);
        if (gun == null) {
            return;
        }
        int clamped = Math.max(0, Math.min(ammo, gun.getMagazineSize()));
        ItemUtil.setAmmo(item, clamped);
    }

    /**
     * 消耗一发子弹。
     *
     * @param item 枪械物品
     * @return 消耗成功返回 true；弹匣为空返回 false
     */
    public boolean consumeAmmo(ItemStack item) {
        int current = getAmmo(item);
        if (current <= 0) {
            return false;
        }
        setAmmo(item, current - 1);
        return true;
    }

    /**
     * 把弹匣填满。
     *
     * @param item 枪械物品
     * @return 实际填充的数量
     */
    public int fillMagazine(ItemStack item) {
        Gun gun = resolveGun(item);
        if (gun == null) {
            return 0;
        }
        int before = getAmmo(item);
        setAmmo(item, gun.getMagazineSize());
        return gun.getMagazineSize() - before;
    }

    // -----------------------------------------------------------------
    // 冷却与换弹状态
    // -----------------------------------------------------------------

    /**
     * 判断玩家是否处于开火冷却中。
     *
     * <p>使用 {@code System.currentTimeMillis()} 做时间戳比较，
     * 符合需求中"用 System.currentTimeMillis() 或 BukkitRunnable"的要求。
     *
     * @param player 玩家
     * @param gun    枪械
     * @return 冷却中返回 true
     */
    public boolean isOnFireCooldown(Player player, Gun gun) {
        if (player == null || gun == null) {
            return false;
        }
        Long last = fireCooldowns.get(player.getUniqueId());
        if (last == null) {
            return false;
        }
        return (System.currentTimeMillis() - last) < gun.getFireCooldownMillis();
    }

    /**
     * 剩余开火冷却时间（毫秒）。
     *
     * @param player 玩家
     * @param gun    枪械
     * @return 剩余毫秒数，0 表示可以立即开火
     */
    public long getRemainingFireCooldown(Player player, Gun gun) {
        if (player == null || gun == null) {
            return 0L;
        }
        Long last = fireCooldowns.get(player.getUniqueId());
        if (last == null) {
            return 0L;
        }
        long remaining = gun.getFireCooldownMillis() - (System.currentTimeMillis() - last);
        return Math.max(0L, remaining);
    }

    /**
     * 记录一次开火，开始冷却计时。
     *
     * @param player 玩家
     */
    public void markFired(Player player) {
        if (player != null) {
            fireCooldowns.put(player.getUniqueId(), System.currentTimeMillis());
        }
    }

    /**
     * 判断玩家是否正在换弹。
     *
     * <p>用服务器 tick 比较，因此与 {@code ReloadTask} 的计时完全同源，
     * 不受 TPS 波动影响。</p>
     *
     * @param player 玩家
     * @return 换弹中返回 true
     */
    public boolean isReloading(Player player) {
        if (player == null) {
            return false;
        }
        java.util.UUID id = player.getUniqueId();
        Integer until = reloadUntilTick.get(id);
        if (until == null) {
            return false;
        }
        if (org.bukkit.Bukkit.getCurrentTick() >= until) {
            // 已经结束了，顺手清理，避免缓存无限增长
            reloadUntilTick.remove(id);
            reloadDurationTicks.remove(id);
            return false;
        }
        return true;
    }

    /**
     * 开始换弹计时。
     *
     * <p>截止 tick 故意多留 1 tick 的余量：换弹的结束由
     * {@code ReloadTask} 自己的 tick 计数决定，这里只是"窗口"。留出余量后，
     * 即使任务比预期晚启动一个 tick，"窗口到期"也不会抢在"跑满 tick"之前
     * 把换弹判死（低 TPS 下曾经就是被这个问题搞坏）。</p>
     *
     * @param player   玩家
     * @param gun      枪械（用于取换弹时间）
     */
    public void startReload(Player player, Gun gun) {
        if (player == null || gun == null) {
            return;
        }
        int ticks = (int) Math.max(1L, gun.getReloadTicks());
        reloadUntilTick.put(player.getUniqueId(),
                org.bukkit.Bukkit.getCurrentTick() + ticks + 1);
        reloadDurationTicks.put(player.getUniqueId(), ticks);
    }

    /**
     * 取消玩家的换弹状态（例如退出、换世界、切枪）。
     *
     * @param player 玩家
     */
    public void cancelReload(Player player) {
        if (player == null) {
            return;
        }
        reloadUntilTick.remove(player.getUniqueId());
        reloadDurationTicks.remove(player.getUniqueId());
    }

    /**
     * 换弹进度，0.0 ~ 1.0。用于绘制进度条。
     *
     * @param player 玩家
     * @return 进度值；未在换弹时返回 0
     */
    public double getReloadProgress(Player player) {
        if (player == null) {
            return 0.0D;
        }
        java.util.UUID id = player.getUniqueId();
        Integer until = reloadUntilTick.get(id);
        Integer total = reloadDurationTicks.get(id);
        if (until == null || total == null || total <= 0) {
            return 0.0D;
        }
        int remaining = until - org.bukkit.Bukkit.getCurrentTick();
        if (remaining <= 0) {
            return 1.0D;
        }
        double progress = 1.0D - ((double) remaining / (double) total);
        return Math.max(0.0D, Math.min(1.0D, progress));
    }

    /**
     * 清理某个玩家的所有缓存状态。
     *
     * <p>在玩家退出、被踢出、或跨世界传送时调用，避免内存泄漏和状态错乱。
     *
     * @param player 玩家
     */
    public void clearPlayerState(Player player) {
        if (player == null) {
            return;
        }
        java.util.UUID id = player.getUniqueId();
        fireCooldowns.remove(id);
        reloadUntilTick.remove(id);
        reloadDurationTicks.remove(id);
    }

    /**
     * 清理所有玩家缓存（插件禁用时调用）。
     */
    public void clearAllState() {
        fireCooldowns.clear();
        reloadUntilTick.clear();
        reloadDurationTicks.clear();
    }

    /** @return 当前处于开火冷却缓存的玩家数量（调试用）。 */
    public int getCachedCooldownCount() {
        return fireCooldowns.size();
    }
}
