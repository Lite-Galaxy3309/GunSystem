package com.yourname.gunsystem.listener;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.bullet.BulletType;
import com.yourname.gunsystem.config.ConfigManager;
import com.yourname.gunsystem.weapon.GunType;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.recipe.CraftingBookCategory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 合成监听器。
 *
 * <p>职责：
 * <ul>
 *   <li>插件启动时按 config.yml 注册全部 {@link ShapedRecipe} 配方</li>
 *   <li>保证产物是"属性完整的枪械 / 子弹"（Unbreakable、CustomModelData、
 *       名称、Lore、PDC 标记全部齐全）</li>
 * </ul>
 *
 * <h3>枪械配方</h3>
 * <pre>
 *   红石 材料 红石       R S R
 *   材料 弩   材料   =   S C S
 *   红石 材料 红石       R S R
 * </pre>
 * 手枪材料 = 铁锭，步枪材料 = 钻石，狙击枪材料 = 下界合金锭。
 *
 * <h3>子弹配方</h3>
 * <pre>
 *   火药 铜锭 火药       G C G
 *   材料 箭   材料   =   M A M
 *   火药 铜锭 火药       G C G
 * </pre>
 * 四角火药 + 上下铜锭 + 左右金属材料 + 中心一支箭：
 * <ul>
 *   <li>手枪弹 = 4 火药 + 2 铜锭 + 2 铁锭 + 1 箭 → 16 发</li>
 *   <li>步枪弹 = 4 火药 + 2 铜锭 + 2 钻石 + 1 箭 → 16 发</li>
 *   <li>狙击弹 = 4 火药 + 2 铜锭 + 2 下界合金锭 + 1 箭 → 16 发</li>
 * </ul>
 */
public class CraftListener implements Listener {

    private final GunSystem plugin;

    /** 已注册的配方键，重载时用于注销旧配方。 */
    private final List<NamespacedKey> registeredKeys = new ArrayList<>();

    public CraftListener(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 配方注册
    // -----------------------------------------------------------------

    /**
     * 按配置注册全部配方（枪械 + 子弹）。
     *
     * <p>会先注销上一次注册的配方，因此可以安全地在 /gun reload 时重复调用。
     */
    public void registerRecipes() {
        // 先移除旧配方，避免重载后出现重复配方
        unregisterRecipes();

        Map<String, ConfigManager.RecipeDefinition> definitions =
                plugin.getConfigManager().getRecipes();

        int gunCount = 0;
        int bulletCount = 0;
        int shieldCount = 0;
        int smokeCount = 0;

        for (Map.Entry<String, ConfigManager.RecipeDefinition> entry : definitions.entrySet()) {
            ConfigManager.RecipeDefinition definition = entry.getValue();
            try {
                if (registerSingleRecipe(definition)) {
                    if (definition.isShieldRecipe()) {
                        shieldCount++;
                    } else if (definition.isSmokeRecipe()) {
                        smokeCount++;
                    } else if (definition.isGunRecipe()) {
                        gunCount++;
                    } else {
                        bulletCount++;
                    }
                }
            } catch (RuntimeException exception) {
                plugin.getLogger().warning("注册配方 " + definition.getKey() + " 失败: "
                        + exception.getMessage());
            }
        }

        plugin.getLogger().info("已注册 " + gunCount + " 个枪械配方、"
                + bulletCount + " 个子弹配方、" + shieldCount + " 个盾牌配方、"
                + smokeCount + " 个烟雾弹配方。");

        plugin.debug("已注册的配方键: " + registeredKeys);
    }

    /**
     * 注册单条配方，产出枪械或子弹。
     *
     * @param definition 配方定义
     * @return 注册成功返回 true；定义无效返回 false
     */
    private boolean registerSingleRecipe(ConfigManager.RecipeDefinition definition) {
        String key = definition.getKey();

        // 依据配方键决定产出物：先试枪械，再试盾牌，再试烟雾弹，最后试子弹
        ItemStack result = null;
        GunType gunType = GunType.fromString(key);
        BulletType bulletType = null;
        boolean shieldRecipe = definition.isShieldRecipe();
        boolean smokeRecipe = definition.isSmokeRecipe();

        if (gunType != null) {
            result = plugin.getGunManager().createGun(gunType);
        } else if (shieldRecipe) {
            // 盾牌配方同时承担"新造"和"修复"，这里先给一个满耐久的占位产物，
            // 真正的产物（新造 or 修复）由 onPrepareCraft 按合成矩阵决定。
            result = plugin.getShieldManager().createShield();
        } else if (smokeRecipe) {
            // 烟雾弹一次合成产出 result-amount 个（默认 2）
            result = plugin.getSmokeManager().createGrenade(definition.getResultAmount());
        } else {
            bulletType = BulletType.fromString(key);
            if (bulletType != null) {
                // 子弹一次合成产出 result-amount 发（默认 16）
                result = plugin.getBulletManager().createBullet(bulletType, definition.getResultAmount());
            }
        }

        if (result == null) {
            plugin.getLogger().warning("无法为配方 " + key + " 创建产物物品，跳过该配方。");
            return false;
        }

        // 配方键必须唯一且固定，重载时才能正确注销
        NamespacedKey recipeKey = new NamespacedKey(plugin, key + "_recipe");
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, result);

        // 形状：3 行字符串，如 "RSR" / "SCS" / "RSR"
        List<String> shape = definition.getShape();
        recipe.shape(shape.get(0), shape.get(1), shape.get(2));

        // 材料映射
        for (Map.Entry<Character, org.bukkit.Material> ingredient : definition.getIngredients().entrySet()) {
            char symbol = ingredient.getKey();
            if (symbol == ' ') {
                continue; // 空格表示空槽，不设置材料
            }
            recipe.setIngredient(symbol, ingredient.getValue());
        }

        // 归入合理分类：枪械/盾牌/烟雾弹 → 装备，子弹 → 杂项
        recipe.setCategory(gunType != null || shieldRecipe || smokeRecipe
                ? CraftingBookCategory.EQUIPMENT
                : CraftingBookCategory.MISC);

        plugin.getServer().addRecipe(recipe);
        registeredKeys.add(recipeKey);

        plugin.debug("已注册配方 " + recipeKey.getKey()
                + " → " + (gunType != null ? "枪械 " + key
                        : shieldRecipe ? "战术盾牌 " + key
                        : smokeRecipe ? "烟雾弹 " + key : "子弹 " + key)
                + " x" + result.getAmount());
        return true;
    }

    /**
     * 注销本插件注册过的所有配方。
     */
    public void unregisterRecipes() {
        for (NamespacedKey key : registeredKeys) {
            plugin.getServer().removeRecipe(key);
        }
        registeredKeys.clear();
    }

    // -----------------------------------------------------------------
    // 合成事件
    // -----------------------------------------------------------------

    /**
     * 合成前的兜底校验。
     *
     * <p>如果合成结果被其它插件改坏（例如掉落插件把 PDC 抹掉），
     * 这里把它修正成正确的枪械 / 子弹物品，保证玩家拿到的东西一定能用。
     */
    /**
     * 合成前设置产物。
     *
     * <p><b>为什么必须在这里设置数量：</b>
     * Bukkit 的 {@link ShapedRecipe} 在把配方变成合成结果时，会按"配方的
     * 产出物品"重建产物，但服务端对 {@code result} 的数量处理并不可靠
     * （单堆默认按 1 处理），这就是"配方出来只有一个子弹"的原因。
     * {@link PrepareItemCraftEvent} 是服务端每次摆放材料后、把结果放进
     * 输出槽之前触发的权威时机，在这里显式 {@code setResult} 才能稳定
     * 控制产出数量。因此本方法不再"只在产物损坏时修正"，而是每次都设置。
     */
    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        org.bukkit.inventory.Recipe recipe = event.getRecipe();
        if (!(recipe instanceof ShapedRecipe)) {
            return;
        }
        NamespacedKey recipeKey = ((ShapedRecipe) recipe).getKey();
        if (!registeredKeys.contains(recipeKey)) {
            return; // 不是本插件的配方
        }

        // ---- 战术盾牌配方：产物取决于矩阵里的盾牌 ----
        // 同一条配方既要能"新造"（普通盾牌 + 8 钻石）又要能"修复"
        // （破损的战术盾牌 + 8 钻石），只能在这里按矩阵实际内容决定产物。
        if (isShieldRecipe(recipeKey)) {
            ItemStack shieldResult =
                    plugin.getShieldManager().resolveCraftResult(event.getInventory());
            // 满耐久的战术盾牌再次合成时不产出（返回 null），
            // 避免玩家白白浪费钻石
            ItemStack shieldCurrent = event.getInventory().getResult();
            if (shieldResult == null) {
                if (shieldCurrent != null) {
                    event.getInventory().setResult(null);
                }
                return;
            }
            event.getInventory().setResult(shieldResult);
            return;
        }

        // 每次都按配方定义重建产物，保证数量与属性都正确
        ItemStack expected = rebuildResult(recipeKey.getKey());
        if (expected == null) {
            return;
        }

        ItemStack current = event.getInventory().getResult();

        // 当前产物已经和期望完全一致（数量 + 内容）就不用重复设置，
        // 避免每次事件都重建对象造成不必要的开销。
        if (current != null && current.isSimilar(expected)
                && current.getAmount() == expected.getAmount()) {
            return;
        }

        event.getInventory().setResult(expected);
    }

    /**
     * 判断一个配方键是不是战术盾牌配方。
     *
     * @param recipeKey 完整的配方键（形如 {@code tactical_shield_recipe}）
     * @return 是盾牌配方返回 true
     */
    private boolean isShieldRecipe(NamespacedKey recipeKey) {
        return recipeKey != null
                && (com.yourname.gunsystem.shield.ShieldManager.RECIPE_KEY + "_recipe")
                        .equals(recipeKey.getKey());
    }

    /**
     * 按配方键重建产物物品（数量取自配置的 result-amount）。
     *
     * @param rawKey 配方键名（形如 "pistol_recipe"）
     * @return 重建的物品；无法识别时返回 null
     */
    private ItemStack rebuildResult(String rawKey) {
        String base = rawKey.endsWith("_recipe")
                ? rawKey.substring(0, rawKey.length() - "_recipe".length())
                : rawKey;

        if (com.yourname.gunsystem.shield.ShieldManager.RECIPE_KEY.equals(base)) {
            // 盾牌的最终产物由 onPrepareCraft 按矩阵决定，这里只给满耐久占位
            return plugin.getShieldManager().createShield();
        }

        if (com.yourname.gunsystem.smoke.SmokeManager.RECIPE_KEY.equals(base)) {
            ConfigManager.RecipeDefinition definition =
                    plugin.getConfigManager().getRecipes().get(base);
            int amount = definition != null ? definition.getResultAmount() : 2;
            return plugin.getSmokeManager().createGrenade(amount);
        }

        GunType gunType = GunType.fromString(base);
        if (gunType != null) {
            ItemStack gun = plugin.getGunManager().createGun(gunType);
            if (gun != null) {
                gun.setAmount(1); // 枪械一次合成一把
            }
            return gun;
        }

        BulletType bulletType = BulletType.fromString(base);
        if (bulletType != null) {
            // 产出数量：优先用该配方自己的 result-amount；
            // 配方不存在（或没写这一项）时退回全局默认值 settings.default-bullet-amount
            ConfigManager.RecipeDefinition definition =
                    plugin.getConfigManager().getRecipes().get(base);
            int amount = definition != null
                    ? definition.getResultAmount()
                    : plugin.getConfigManager().getDefaultBulletAmount();
            // createBullet 内部会裁剪到 1~64，正好是单堆上限
            return plugin.getBulletManager().createBullet(bulletType, amount);
        }
        return null;
    }

    /**
     * 合成完成后的处理（仅用于调试日志）。
     *
     * <p>产物在 {@link #registerSingleRecipe} 时就已经构建好了完整的
     * PDC / CustomModelData / Unbreakable，因此正常情况下无需在此修改。
     */
    @EventHandler
    public void onCraft(CraftItemEvent event) {
        // debug() 内部已经判断过开关，这里不必再提前 return
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }
        org.bukkit.inventory.Recipe recipe = event.getRecipe();
        if (!(recipe instanceof ShapedRecipe)) {
            return;
        }
        NamespacedKey key = ((ShapedRecipe) recipe).getKey();
        if (!registeredKeys.contains(key)) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        plugin.debug(player.getName() + " 合成了 " + key.getKey());
    }
}
