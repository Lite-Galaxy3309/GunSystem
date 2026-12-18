package com.yourname.gunsystem.bullet;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.config.ConfigManager;
import com.yourname.gunsystem.util.ItemUtil;
import com.yourname.gunsystem.util.MessageUtil;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 子弹管理器。
 *
 * <p>职责：
 * <ul>
 *   <li>构建子弹物品（材质 + CustomModelData + PDC 标记 + 名称/Lore）</li>
 *   <li>统计玩家背包中某种子弹的数量</li>
 *   <li>从玩家背包中扣除指定数量的子弹</li>
 *   <li>提供子弹的伤害加成与命中附加效果</li>
 * </ul>
 *
 * <p>缓存的属性数据由 {@link ConfigManager} 在启动/重载时通过
 * {@link #loadFromConfig(ConfigManager)} 注入。
 */
public class BulletManager {

    private final GunSystem plugin;

    /** 子弹显示配置缓存：每种子弹一个 {@link BulletData}。 */
    private final Map<BulletType, BulletData> bulletData = new EnumMap<>(BulletType.class);

    public BulletManager(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 配置加载
    // -----------------------------------------------------------------

    /**
     * 从配置管理器读取所有子弹属性并填充缓存。
     * 在 onEnable() 和 /gun reload 时调用。
     *
     * @param configManager 配置管理器
     */
    public void loadFromConfig(ConfigManager configManager) {
        bulletData.clear();
        for (BulletType type : BulletType.values()) {
            bulletData.put(type, configManager.loadBulletData(type));
        }
    }

    /**
     * 获取某种子弹的配置数据；若尚未加载则用枚举默认值兜底。
     *
     * @param type 子弹类型
     * @return 子弹数据，永远不为 null
     */
    public BulletData getData(BulletType type) {
        BulletData data = bulletData.get(type);
        if (data == null) {
            // 兜底：插件尚未完成初始化（理论上不会发生）
            data = BulletData.fallback(type);
            bulletData.put(type, data);
        }
        return data;
    }

    // -----------------------------------------------------------------
    // 物品构建
    // -----------------------------------------------------------------

    /**
     * 创建一颗子弹物品（数量 1）。
     *
     * @param type 子弹类型
     * @return 带 PDC 标记的子弹物品
     */
    public ItemStack createBullet(BulletType type) {
        return createBullet(type, 1);
    }

    /**
     * 创建指定数量的子弹物品。
     *
     * @param type   子弹类型
     * @param amount 数量（会被裁剪到 1 ~ 64）
     * @return 带 PDC 标记的子弹物品
     */
    public ItemStack createBullet(BulletType type, int amount) {
        BulletData data = getData(type);
        int safeAmount = Math.max(1, Math.min(64, amount));

        ItemStack item = new ItemStack(data.getMaterial(), safeAmount);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            // 通过 CustomModelData 区分三种子弹的外观
            meta.setCustomModelData(data.getCustomModelData());

            // 名称 + Lore（都支持颜色代码）
            List<String> lore = new ArrayList<>();
            lore.add("&8&m----------------");
            lore.add("&7类型: &f子弹");
            lore.add("&7伤害加成: &c+" + data.getDamageBonus());
            if (!data.getEffects().isEmpty()) {
                lore.add("&7特殊效果:");
                for (PotionEffect effect : data.getEffects()) {
                    lore.add("  &8- &d" + describeEffect(effect));
                }
            } else {
                lore.add("&7特殊效果: &8无");
            }
            lore.add("&8&m----------------");
            lore.add("&7用于: &f" + data.getGunDisplayName());
            ItemUtil.applyNameAndLore(meta, data.getDisplayName(), lore);

            // PDC 标记，用于识别子弹种类（不使用 NBT-API / NMS）
            meta.getPersistentDataContainer().set(
                    getBulletKey(), org.bukkit.persistence.PersistentDataType.STRING, type.name());

            item.setItemMeta(meta);
        }
        return item;
    }

    /**
     * 读取本插件用于标记子弹类型的 PDC 键。
     *
     * @return NamespacedKey
     */
    private org.bukkit.NamespacedKey getBulletKey() {
        return new org.bukkit.NamespacedKey(plugin, "bullet_type");
    }

    /**
     * 把药水效果转成中文描述，例如"缓慢 I（2秒）"。
     *
     * @param effect 药水效果
     * @return 描述文本
     */
    private String describeEffect(PotionEffect effect) {
        String name = effect.getType().getName();
        if (name == null) {
            name = effect.getType().getKey().getKey();
        }
        return name + " " + toRoman(effect.getAmplifier() + 1)
                + "（" + (effect.getDuration() / 20) + "秒）";
    }

    /**
     * 把 1~10 的整数转成罗马数字，用于展示药水等级。
     *
     * @param value 等级（从 1 开始）
     * @return 罗马数字字符串；超出范围时返回阿拉伯数字
     */
    private static String toRoman(int value) {
        switch (value) {
            case 1: return "I";
            case 2: return "II";
            case 3: return "III";
            case 4: return "IV";
            case 5: return "V";
            case 6: return "VI";
            case 7: return "VII";
            case 8: return "VIII";
            case 9: return "IX";
            case 10: return "X";
            default: return String.valueOf(value);
        }
    }

    // -----------------------------------------------------------------
    // 背包操作
    // -----------------------------------------------------------------

    /**
     * 统计玩家背包中某种子弹的总数量（包含快捷栏、主背包、副手）。
     *
     * @param player 玩家
     * @param type   子弹类型
     * @return 总数量，至少为 0
     */
    public int countBullets(Player player, BulletType type) {
        if (player == null || type == null) {
            return 0;
        }
        int total = 0;
        PlayerInventory inventory = player.getInventory();
        // getStorageContents() 覆盖快捷栏 + 主背包 36 格
        for (ItemStack item : inventory.getStorageContents()) {
            if (matches(item, type)) {
                total += item.getAmount();
            }
        }
        // 副手
        ItemStack offHand = inventory.getItemInOffHand();
        if (matches(offHand, type)) {
            total += offHand.getAmount();
        }
        return total;
    }

    /**
     * 判断一个物品是否是指定类型的子弹。
     *
     * @param item 物品，可以为 null
     * @param type 子弹类型
     * @return 匹配返回 true
     */
    public boolean matches(ItemStack item, BulletType type) {
        if (item == null || item.getType() == Material.AIR || type == null) {
            return false;
        }
        String name = ItemUtil.getBulletTypeName(item);
        return name != null && name.equals(type.name());
    }

    /**
     * 判断一个物品是否为本插件的任意一种子弹。
     *
     * @param item 物品，可以为 null
     * @return 是子弹返回 true
     */
    public boolean isBullet(ItemStack item) {
        return ItemUtil.isBullet(item);
    }

    /**
     * 从玩家背包中扣除指定数量的子弹。
     *
     * <p>会优先从数量最少的堆开始扣，尽量把小堆清空、减少背包碎片。
     * 调用前请先用 {@link #countBullets(Player, BulletType)} 确认数量足够，
     * 否则会尽可能扣除并返回 false。
     *
     * @param player 玩家
     * @param type   子弹类型
     * @param amount 要扣除的数量
     * @return 完全扣除成功返回 true；数量不足返回 false（但仍会扣除可用部分）
     */
    public boolean consumeBullets(Player player, BulletType type, int amount) {
        if (player == null || type == null || amount <= 0) {
            return false;
        }
        PlayerInventory inventory = player.getInventory();
        int remaining = amount;

        // 先把所有匹配的格子收集起来，按堆叠数量升序排列（先清小堆）
        List<Integer> slots = new ArrayList<>();
        ItemStack[] contents = inventory.getStorageContents();
        for (int slot = 0; slot < contents.length; slot++) {
            if (matches(contents[slot], type)) {
                slots.add(slot);
            }
        }
        slots.sort((a, b) -> Integer.compare(contents[a].getAmount(), contents[b].getAmount()));

        for (int slot : slots) {
            if (remaining <= 0) {
                break;
            }
            ItemStack item = contents[slot];
            if (item == null) {
                continue;
            }
            int take = Math.min(remaining, item.getAmount());
            int left = item.getAmount() - take;
            remaining -= take;
            if (left <= 0) {
                // 整堆扣完，直接清空该格
                inventory.setItem(slot, null);
            } else {
                item.setAmount(left);
                inventory.setItem(slot, item);
            }
        }

        // 主背包不够时再扣副手
        if (remaining > 0) {
            ItemStack offHand = inventory.getItemInOffHand();
            if (matches(offHand, type)) {
                int take = Math.min(remaining, offHand.getAmount());
                int left = offHand.getAmount() - take;
                remaining -= take;
                if (left <= 0) {
                    inventory.setItemInOffHand(null);
                } else {
                    offHand.setAmount(left);
                    inventory.setItemInOffHand(offHand);
                }
            }
        }

        return remaining <= 0;
    }

    // -----------------------------------------------------------------
    // 原版物品弹药（例如榴弹枪用的 TNT）
    // -----------------------------------------------------------------

    /**
     * 统计玩家背包中某种<b>原版物品</b>的总数量（快捷栏 + 主背包 + 副手）。
     *
     * <p>用于"用原版物品当弹药"的枪械（如榴弹枪用 TNT）。与
     * {@link #countBullets(Player, BulletType)} 的区别是这里只看材质，
     * 不要求任何 PDC 标记——因为需求就是让玩家直接用普通 TNT。</p>
     *
     * @param player   玩家
     * @param material 物品材质
     * @return 总数量，至少为 0
     */
    public int countMaterial(Player player, Material material) {
        if (player == null || material == null) {
            return 0;
        }
        int total = 0;
        PlayerInventory inventory = player.getInventory();
        for (ItemStack item : inventory.getStorageContents()) {
            if (item != null && item.getType() == material) {
                total += item.getAmount();
            }
        }
        ItemStack offHand = inventory.getItemInOffHand();
        if (offHand != null && offHand.getType() == material) {
            total += offHand.getAmount();
        }
        return total;
    }

    /**
     * 从玩家背包中扣除指定数量的<b>原版物品</b>。
     *
     * <p>与 {@link #consumeBullets} 一样优先清空小堆，减少背包碎片。</p>
     *
     * @param player   玩家
     * @param material 物品材质
     * @param amount   要扣除的数量
     * @return 完全扣除成功返回 true；数量不足返回 false（但仍会扣除可用部分）
     */
    public boolean consumeMaterial(Player player, Material material, int amount) {
        if (player == null || material == null || amount <= 0) {
            return false;
        }
        PlayerInventory inventory = player.getInventory();
        int remaining = amount;

        List<Integer> slots = new ArrayList<>();
        ItemStack[] contents = inventory.getStorageContents();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (item != null && item.getType() == material) {
                slots.add(slot);
            }
        }
        slots.sort((a, b) -> Integer.compare(contents[a].getAmount(), contents[b].getAmount()));

        for (int slot : slots) {
            if (remaining <= 0) {
                break;
            }
            ItemStack item = contents[slot];
            if (item == null) {
                continue;
            }
            int take = Math.min(remaining, item.getAmount());
            int left = item.getAmount() - take;
            remaining -= take;
            if (left <= 0) {
                inventory.setItem(slot, null);
            } else {
                item.setAmount(left);
                inventory.setItem(slot, item);
            }
        }

        if (remaining > 0) {
            ItemStack offHand = inventory.getItemInOffHand();
            if (offHand != null && offHand.getType() == material) {
                int take = Math.min(remaining, offHand.getAmount());
                int left = offHand.getAmount() - take;
                remaining -= take;
                if (left <= 0) {
                    inventory.setItemInOffHand(null);
                } else {
                    offHand.setAmount(left);
                    inventory.setItemInOffHand(offHand);
                }
            }
        }

        return remaining <= 0;
    }

    // -----------------------------------------------------------------
    // 效果
    // -----------------------------------------------------------------

    /**
     * 获取某种子弹的伤害加成。
     *
     * @param type 子弹类型
     * @return 伤害加成值
     */
    public double getDamageBonus(BulletType type) {
        return type == null ? 0.0D : getData(type).getDamageBonus();
    }

    /**
     * 获取某种子弹命中时应当施加的药水效果列表。
     *
     * @param type 子弹类型
     * @return 效果列表（可能为空，永远不为 null）
     */
    public List<PotionEffect> getHitEffects(BulletType type) {
        if (type == null) {
            return new ArrayList<>();
        }
        return getData(type).getEffects();
    }

    /**
     * 向玩家发送子弹相关消息（自动加前缀）。
     *
     * @param player  玩家
     * @param message 消息（带颜色代码）
     */
    public void sendMessage(Player player, String message) {
        if (player != null) {
            plugin.sendPrefixed(player, MessageUtil.color(message));
        }
    }

    // -----------------------------------------------------------------
    // 内部类：子弹数据
    // -----------------------------------------------------------------

    /**
     * 单种子弹的全部可变属性，由 config.yml 解析得到。
     */
    public static class BulletData {

        private final BulletType type;
        private final String displayName;
        private final int customModelData;
        private final double damageBonus;
        private final Material material;
        private final List<PotionEffect> effects;
        private final String gunDisplayName;

        public BulletData(BulletType type, String displayName, int customModelData,
                          double damageBonus, Material material, List<PotionEffect> effects,
                          String gunDisplayName) {
            this.type = type;
            this.displayName = displayName;
            this.customModelData = customModelData;
            this.damageBonus = damageBonus;
            this.material = material == null ? type.getDefaultMaterial() : material;
            this.effects = effects == null ? new ArrayList<>() : effects;
            this.gunDisplayName = gunDisplayName == null ? "" : gunDisplayName;
        }

        /**
         * 当配置尚未加载时，用枚举里的默认值构造数据。
         *
         * @param type 子弹类型
         * @return 默认数据
         */
        public static BulletData fallback(BulletType type) {
            List<PotionEffect> effects = new ArrayList<>();
            if (type.hasDefaultSpecialEffect()) {
                // 狙击弹：命中附带 2 秒缓慢 I
                PotionEffectType effectType = BulletType.SNIPER_EFFECT_TYPE;
                if (effectType != null) {
                    effects.add(new PotionEffect(effectType,
                            BulletType.SNIPER_EFFECT_DURATION_TICKS,
                            BulletType.SNIPER_EFFECT_AMPLIFIER, false, true, true));
                }
            }
            return new BulletData(type, type.getDefaultDisplayName(), type.getDefaultCustomModelData(),
                    type.getDefaultDamageBonus(), type.getDefaultMaterial(), effects, "");
        }

        public BulletType getType() {
            return type;
        }

        public String getDisplayName() {
            return displayName;
        }

        public int getCustomModelData() {
            return customModelData;
        }

        public double getDamageBonus() {
            return damageBonus;
        }

        public Material getMaterial() {
            return material;
        }

        public List<PotionEffect> getEffects() {
            return effects;
        }

        public String getGunDisplayName() {
            return gunDisplayName;
        }
    }
}
