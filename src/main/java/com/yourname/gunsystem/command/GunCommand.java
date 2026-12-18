package com.yourname.gunsystem.command;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.bullet.BulletType;
import com.yourname.gunsystem.util.MessageUtil;
import com.yourname.gunsystem.weapon.GunType;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * /gun 命令处理器。
 *
 * <p>子命令：
 * <ul>
 *   <li>{@code /gun give <玩家> <枪械>} —— 给予枪械（权限 gunsystem.admin）</li>
 *   <li>{@code /gun ammo <玩家> <子弹> <数量>} —— 给予子弹（权限 gunsystem.admin）</li>
 *   <li>{@code /gun shield <玩家>} —— 给予战术盾牌（权限 gunsystem.admin）</li>
 *   <li>{@code /gun smoke <玩家> [数量]} —— 给予烟雾弹（权限 gunsystem.admin）</li>
 *   <li>{@code /gun reload} —— 重载配置（权限 gunsystem.admin）</li>
 * </ul>
 *
 * <p>同时实现 {@link TabCompleter}，为所有子命令提供补全。
 */
public class GunCommand implements CommandExecutor, TabCompleter {

    private final GunSystem plugin;

    public GunCommand(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 命令执行
    // -----------------------------------------------------------------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // 无参数：输出用法
        if (args.length == 0) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("usage-gun"));
            return true;
        }

        String subCommand = args[0].toLowerCase(Locale.ROOT);
        switch (subCommand) {
            case "give":
                return handleGive(sender, args);
            case "ammo":
                return handleAmmo(sender, args);
            case "shield":
                return handleShield(sender, args);
            case "smoke":
                return handleSmoke(sender, args);
            case "reload":
                return handleReload(sender);
            default:
                plugin.sendPrefixed(sender, plugin.getRawMessageColored("usage-gun"));
                return true;
        }
    }

    // -----------------------------------------------------------------
    // /gun give <玩家> <枪械>
    // -----------------------------------------------------------------

    /**
     * 给予玩家一把枪。
     */
    private boolean handleGive(CommandSender sender, String[] args) {
        // 权限检查
        if (!sender.hasPermission("gunsystem.admin")) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("no-permission"));
            return true;
        }

        if (args.length < 3) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("usage-give"));
            return true;
        }

        // 解析目标玩家（支持离线玩家，物品会在其上线的放入背包）
        String targetName = args[1];
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            String message = plugin.getRawMessageColored("player-not-found");
            plugin.sendPrefixed(sender, MessageUtil.replace(message, "%player%", targetName));
            return true;
        }

        // 解析枪械类型
        GunType gunType = GunType.fromString(args[2]);
        if (gunType == null) {
            String message = plugin.getRawMessageColored("unknown-gun");
            plugin.sendPrefixed(sender, MessageUtil.replace(message, "%gun%", args[2]));
            return true;
        }

        // 构建枪械物品并给予
        ItemStack gunItem = plugin.getGunManager().createGun(gunType);
        if (gunItem == null) {
            plugin.sendPrefixed(sender, MessageUtil.color("&c创建枪械物品失败。"));
            return true;
        }

        // 背包放不下就掉落到脚下，避免物品凭空消失
        java.util.Map<Integer, ItemStack> leftover = target.getInventory().addItem(gunItem);
        for (ItemStack drop : leftover.values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), drop);
        }

        // 成功提示（发给执行者，如果执行者就是目标玩家则只发一次）
        String message = MessageUtil.replace(plugin.getRawMessageColored("give-gun"),
                "%player%", target.getName(),
                "%gun%", MessageUtil.color(plugin.getGunManager().getGun(gunType).getDisplayName()));
        plugin.sendPrefixed(sender, message);
        if (!sender.equals(target)) {
            plugin.sendPrefixed(target, MessageUtil.color("&a你获得了一把枪械。"));
        }
        return true;
    }

    // -----------------------------------------------------------------
    // /gun ammo <玩家> <子弹> <数量>
    // -----------------------------------------------------------------

    /**
     * 给予玩家子弹。
     */
    private boolean handleAmmo(CommandSender sender, String[] args) {
        if (!sender.hasPermission("gunsystem.admin")) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("no-permission"));
            return true;
        }

        if (args.length < 4) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("usage-ammo"));
            return true;
        }

        // 解析目标玩家
        String targetName = args[1];
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            String message = plugin.getRawMessageColored("player-not-found");
            plugin.sendPrefixed(sender, MessageUtil.replace(message, "%player%", targetName));
            return true;
        }

        // 解析子弹类型
        BulletType bulletType = BulletType.fromString(args[2]);
        if (bulletType == null) {
            String message = plugin.getRawMessageColored("unknown-bullet");
            plugin.sendPrefixed(sender, MessageUtil.replace(message, "%bullet%", args[2]));
            return true;
        }

        // 解析数量
        int amount;
        try {
            amount = Integer.parseInt(args[3]);
        } catch (NumberFormatException exception) {
            plugin.sendPrefixed(sender, MessageUtil.color("&c数量必须是数字。"));
            return true;
        }
        if (amount <= 0) {
            plugin.sendPrefixed(sender, MessageUtil.color("&c数量必须大于 0。"));
            return true;
        }
        // 单次最多给 2304 发（36 组），防止刷出天量物品把服务器卡死
        if (amount > 2304) {
            amount = 2304;
            plugin.sendPrefixed(sender, MessageUtil.color("&e数量已限制为 2304。"));
        }

        // 分堆给予：每堆最多 64
        int remaining = amount;
        while (remaining > 0) {
            int stackSize = Math.min(64, remaining);
            ItemStack bullets = plugin.getBulletManager().createBullet(bulletType, stackSize);
            java.util.Map<Integer, ItemStack> leftover = target.getInventory().addItem(bullets);
            for (ItemStack drop : leftover.values()) {
                target.getWorld().dropItemNaturally(target.getLocation(), drop);
            }
            remaining -= stackSize;
        }

        String message = MessageUtil.replace(plugin.getRawMessageColored("give-ammo"),
                "%player%", target.getName(),
                "%bullet%", MessageUtil.color(plugin.getBulletManager().getData(bulletType).getDisplayName()),
                "%amount%", String.valueOf(amount));
        plugin.sendPrefixed(sender, message);
        return true;
    }

    // -----------------------------------------------------------------
    // /gun shield <玩家>
    // -----------------------------------------------------------------

    /**
     * 给予玩家一面满耐久的战术盾牌。
     *
     * <p>正常获取途径是合成（配方 {@code recipes.tactical_shield}），
     * 这个子命令只是方便管理员发放与测试。</p>
     */
    private boolean handleShield(CommandSender sender, String[] args) {
        if (!sender.hasPermission("gunsystem.admin")) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("no-permission"));
            return true;
        }

        if (args.length < 2) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("usage-shield"));
            return true;
        }

        String targetName = args[1];
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            String message = plugin.getRawMessageColored("player-not-found");
            plugin.sendPrefixed(sender, MessageUtil.replace(message, "%player%", targetName));
            return true;
        }

        ItemStack shield = plugin.getShieldManager().createShield();
        if (shield == null) {
            plugin.sendPrefixed(sender, MessageUtil.color(
                    "&c创建盾牌失败，请检查 shield.item.material 配置。"));
            return true;
        }

        // 背包放不下就掉落到脚下，避免物品凭空消失
        java.util.Map<Integer, ItemStack> leftover = target.getInventory().addItem(shield);
        for (ItemStack drop : leftover.values()) {
            target.getWorld().dropItemNaturally(target.getLocation(), drop);
        }

        String message = MessageUtil.replace(plugin.getRawMessageColored("give-shield"),
                "%player%", target.getName());
        plugin.sendPrefixed(sender, message);
        if (!sender.equals(target)) {
            plugin.sendPrefixed(target, MessageUtil.color("&a你获得了一面战术盾牌。"));
        }
        return true;
    }

    // -----------------------------------------------------------------
    // /gun smoke <玩家> [数量]
    // -----------------------------------------------------------------

    /**
     * 给予玩家若干个烟雾弹。
     *
     * <p>正常获取途径是合成（配方 {@code recipes.smoke_grenade}），
     * 这个子命令只是方便管理员发放与测试。</p>
     */
    private boolean handleSmoke(CommandSender sender, String[] args) {
        if (!sender.hasPermission("gunsystem.admin")) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("no-permission"));
            return true;
        }

        if (args.length < 2) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("usage-smoke"));
            return true;
        }

        String targetName = args[1];
        Player target = Bukkit.getPlayerExact(targetName);
        if (target == null) {
            String message = plugin.getRawMessageColored("player-not-found");
            plugin.sendPrefixed(sender, MessageUtil.replace(message, "%player%", targetName));
            return true;
        }

        // 数量可选，默认给 1 组（64）
        int amount = 64;
        if (args.length >= 3) {
            try {
                amount = Integer.parseInt(args[2]);
            } catch (NumberFormatException exception) {
                plugin.sendPrefixed(sender, MessageUtil.color("&c数量必须是数字。"));
                return true;
            }
        }
        if (amount <= 0) {
            plugin.sendPrefixed(sender, MessageUtil.color("&c数量必须大于 0。"));
            return true;
        }
        // 与 /gun ammo 一致：单次最多 2304 个（36 组），防止刷出天量物品
        if (amount > 2304) {
            amount = 2304;
            plugin.sendPrefixed(sender, MessageUtil.color("&e数量已限制为 2304。"));
        }

        // 分堆给予：每堆最多 64
        int remaining = amount;
        while (remaining > 0) {
            int stackSize = Math.min(64, remaining);
            ItemStack grenades = plugin.getSmokeManager().createGrenade(stackSize);
            if (grenades == null) {
                plugin.sendPrefixed(sender, MessageUtil.color(
                        "&c创建烟雾弹失败，请检查 smoke.item.material 配置。"));
                return true;
            }
            java.util.Map<Integer, ItemStack> leftover = target.getInventory().addItem(grenades);
            for (ItemStack drop : leftover.values()) {
                target.getWorld().dropItemNaturally(target.getLocation(), drop);
            }
            remaining -= stackSize;
        }

        String message = MessageUtil.replace(plugin.getRawMessageColored("give-smoke"),
                "%player%", target.getName(),
                "%amount%", String.valueOf(amount));
        plugin.sendPrefixed(sender, message);
        if (!sender.equals(target)) {
            plugin.sendPrefixed(target, MessageUtil.color("&a你获得了一些烟雾弹。"));
        }
        return true;
    }

    // -----------------------------------------------------------------
    // /gun reload
    // -----------------------------------------------------------------

    /**
     * 重载配置文件与配方。
     */
    private boolean handleReload(CommandSender sender) {
        if (!sender.hasPermission("gunsystem.admin")) {
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("no-permission"));
            return true;
        }

        try {
            plugin.reloadEverything();
            plugin.sendPrefixed(sender, plugin.getRawMessageColored("reload-config"));
        } catch (RuntimeException exception) {
            plugin.sendPrefixed(sender, MessageUtil.color("&c重载失败: " + exception.getMessage()));
            plugin.getLogger().severe("重载配置失败: " + exception.getMessage());
        }
        return true;
    }

    // -----------------------------------------------------------------
    // Tab 补全
    // -----------------------------------------------------------------

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> result = new ArrayList<>();

        // 没有 admin 权限就不提供补全（避免泄露命令结构）
        if (!sender.hasPermission("gunsystem.admin")) {
            return Collections.emptyList();
        }

        if (args.length == 1) {
            result.add("give");
            result.add("ammo");
            result.add("shield");
            result.add("smoke");
            result.add("reload");
            return filter(result, args[0]);
        }

        String subCommand = args[0].toLowerCase(Locale.ROOT);

        if ("shield".equals(subCommand) && args.length == 2) {
            return filter(onlinePlayerNames(), args[1]);
        }

        if ("smoke".equals(subCommand)) {
            if (args.length == 2) {
                return filter(onlinePlayerNames(), args[1]);
            }
            if (args.length == 3) {
                result.add("16");
                result.add("64");
                result.add("128");
                return filter(result, args[2]);
            }
        }

        if ("give".equals(subCommand)) {
            if (args.length == 2) {
                return filter(onlinePlayerNames(), args[1]);
            }
            if (args.length == 3) {
                for (GunType type : GunType.values()) {
                    result.add(type.getConfigKey());
                }
                return filter(result, args[2]);
            }
        }

        if ("ammo".equals(subCommand)) {
            if (args.length == 2) {
                return filter(onlinePlayerNames(), args[1]);
            }
            if (args.length == 3) {
                for (BulletType type : BulletType.values()) {
                    result.add(type.getConfigKey());
                }
                return filter(result, args[2]);
            }
            if (args.length == 4) {
                result.add("64");
                result.add("128");
                result.add("256");
                return filter(result, args[3]);
            }
        }

        return Collections.emptyList();
    }

    /**
     * 获取在线玩家名列表。
     *
     * @return 玩家名列表
     */
    private List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    /**
     * 按前缀过滤补全候选（不区分大小写）。
     *
     * @param candidates 候选列表
     * @param prefix     用户已输入的前缀
     * @return 过滤后的结果
     */
    private List<String> filter(List<String> candidates, String prefix) {
        String lowerPrefix = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> filtered = new ArrayList<>();
        for (String candidate : candidates) {
            if (candidate.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                filtered.add(candidate);
            }
        }
        return filtered;
    }
}
