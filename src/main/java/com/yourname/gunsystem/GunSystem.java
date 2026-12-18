package com.yourname.gunsystem;

import com.yourname.gunsystem.bullet.BulletManager;
import com.yourname.gunsystem.command.GunCommand;
import com.yourname.gunsystem.compat.ProtocolBridge;
import com.yourname.gunsystem.config.ConfigManager;
import com.yourname.gunsystem.listener.CraftListener;
import com.yourname.gunsystem.listener.ReloadListener;
import com.yourname.gunsystem.listener.ShootListener;
import com.yourname.gunsystem.util.ItemUtil;
import com.yourname.gunsystem.util.MessageUtil;
import com.yourname.gunsystem.weapon.GunManager;
import org.bukkit.Sound;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;

/**
 * GunSystem 主类。
 *
 * <p>一个枪械系统，适用于 Paper 1.20.1：
 * <ul>
 *   <li>使用 {@link org.bukkit.persistence.PersistentDataContainer} 存储枪械与子弹数据</li>
 *   <li>使用 CustomModelData 区分外观</li>
 *   <li>使用 {@link org.bukkit.event.player.PlayerInteractEvent} / PlayerItemHeldEvent 处理开火</li>
 *   <li>全部属性（武器、子弹、配方、后坐力、变焦、镜头反馈）可从 config.yml 配置</li>
 * </ul>
 *
 * <h3>关于 ProtocolLib（可选依赖）</h3>
 * <p>插件<b>不需要</b>任何前置就能运行。安装 ProtocolLib 后会额外启用
 * "真实 FOV 变焦"（瞄准时真正拉近视野）；没有安装时插件照常启动，
 * 只是变焦这一项失效。详见 {@link com.yourname.gunsystem.compat.ProtocolBridge}。</p>
 *
 * <h3>初始化顺序（很重要）</h3>
 * <ol>
 *   <li>初始化 PDC 键（{@link ItemUtil#init}）—— 必须先于任何物品构建</li>
 *   <li>加载配置（ConfigManager）</li>
 *   <li>加载子弹数据（BulletManager，依赖配置）</li>
 *   <li>加载枪械数据（GunManager，依赖配置和子弹数据，因为 Lore 里要写子弹名）</li>
 *   <li>注册监听器与命令</li>
 *   <li>注册配方（依赖已加载的枪械数据）</li>
 *   <li>启动 ActionBar 刷新任务</li>
 * </ol>
 */
public class GunSystem extends JavaPlugin {

    // ---- 管理器 ----
    private ConfigManager configManager;
    private GunManager gunManager;
    private BulletManager bulletManager;
    private com.yourname.gunsystem.weapon.RecoilManager recoilManager;
    private com.yourname.gunsystem.weapon.AimManager aimManager;
    private com.yourname.gunsystem.shield.ShieldManager shieldManager;
    private com.yourname.gunsystem.explosive.ExplosiveManager explosiveManager;
    private com.yourname.gunsystem.smoke.SmokeManager smokeManager;

    /**
     * ProtocolLib 软依赖桥接层。
     *
     * <p>ProtocolLib 是<b>可选</b>依赖：装了就有真实 FOV 变焦，
     * 没装插件照常工作（变焦调用变成空操作）。详见
     * {@link com.yourname.gunsystem.compat.ProtocolBridge}。</p>
     */
    private ProtocolBridge protocolBridge;

    // ---- 监听器 ----
    private ShootListener shootListener;
    private ReloadListener reloadListener;
    private CraftListener craftListener;
    private com.yourname.gunsystem.listener.ShieldListener shieldListener;

    // ---- 缓存的消息前缀 ----
    private String prefix = "";

    // -----------------------------------------------------------------
    // 生命周期
    // -----------------------------------------------------------------

    @Override
    public void onEnable() {
        // 打印启动横幅
        getLogger().info("==========================================");
        getLogger().info(" GunSystem 正在启动... (Paper 1.20.1)");
        getLogger().info("==========================================");

        // 1. 初始化 PDC 键。必须在构建任何物品之前完成。
        ItemUtil.init(this);

        // 2. 创建管理器实例
        this.configManager = new ConfigManager(this);
        this.gunManager = new GunManager(this);
        this.bulletManager = new BulletManager(this);
        this.recoilManager = new com.yourname.gunsystem.weapon.RecoilManager(this);
        this.aimManager = new com.yourname.gunsystem.weapon.AimManager(this);
        this.shieldManager = new com.yourname.gunsystem.shield.ShieldManager(this);
        this.explosiveManager = new com.yourname.gunsystem.explosive.ExplosiveManager(this);
        this.smokeManager = new com.yourname.gunsystem.smoke.SmokeManager(this);

        // 2.5 建立 ProtocolLib 软依赖桥接（可选功能：真实 FOV 变焦）。
        //     必须在 configManager.load() 之前创建，因为数据包监听器的回调
        //     会读取配置（debug / zoom.enabled）。plugin.yml 里声明了
        //     softdepend: [ProtocolLib]，所以 ProtocolLib 一定已经启用。
        this.protocolBridge = new ProtocolBridge(this);

        // 3. 加载配置（config.yml 不存在时 Paper 会自动生成默认配置）
        this.configManager.load();

        // 4. 加载子弹与枪械数据
        this.bulletManager.loadFromConfig(configManager);
        this.gunManager.loadFromConfig(configManager, bulletManager);

        // 5. 缓存消息前缀
        refreshPrefix();

        // 6. 注册监听器
        this.shootListener = new ShootListener(this);
        this.reloadListener = new ReloadListener(this);
        this.craftListener = new CraftListener(this);
        this.shieldListener = new com.yourname.gunsystem.listener.ShieldListener(this);

        getServer().getPluginManager().registerEvents(shootListener, this);
        getServer().getPluginManager().registerEvents(reloadListener, this);
        getServer().getPluginManager().registerEvents(craftListener, this);
        getServer().getPluginManager().registerEvents(shieldListener, this);
        getServer().getPluginManager().registerEvents(explosiveManager, this);
        // 烟雾弹自己就是监听器（拦截右键投掷 + 投射物命中）
        getServer().getPluginManager().registerEvents(smokeManager, this);

        // 7. 注册命令（含 Tab 补全）
        registerCommand();

        // 8. 注册合成配方（枪械 + 子弹）
        craftListener.registerRecipes();

        // 9. 启动 ActionBar 刷新任务（手持枪械时持续显示弹药）
        startActionBarTask();

        // 10. 启动后坐力的自动压枪任务
        recoilManager.start();

        // 11. 启动爆炸投射物的撞击检测任务（榴弹枪）
        explosiveManager.start();

        // 12. 启动烟雾弹的投射物 / 烟雾云维护任务
        smokeManager.start();

        // 分别统计枪械 / 子弹 / 盾牌配方，方便确认配置是否被正确读取
        long gunRecipes = configManager.getRecipes().values().stream()
                .filter(com.yourname.gunsystem.config.ConfigManager.RecipeDefinition::isGunRecipe)
                .count();
        long bulletRecipes = configManager.getRecipes().values().stream()
                .filter(com.yourname.gunsystem.config.ConfigManager.RecipeDefinition::isBulletRecipe)
                .count();
        long shieldRecipes = configManager.getRecipes().values().stream()
                .filter(com.yourname.gunsystem.config.ConfigManager.RecipeDefinition::isShieldRecipe)
                .count();
        long smokeRecipes = configManager.getRecipes().values().stream()
                .filter(com.yourname.gunsystem.config.ConfigManager.RecipeDefinition::isSmokeRecipe)
                .count();

        getLogger().info("GunSystem 启动完成！已加载 "
                + com.yourname.gunsystem.weapon.GunType.values().length + " 种枪械，"
                + com.yourname.gunsystem.bullet.BulletType.values().length + " 种子弹，"
                + gunRecipes + " 条枪械配方，"
                + bulletRecipes + " 条子弹配方，"
                + shieldRecipes + " 条盾牌配方，"
                + smokeRecipes + " 条烟雾弹配方。");
    }

    @Override
    public void onDisable() {
        // 注销配方，避免在世界数据里留下悬空配方
        if (craftListener != null) {
            craftListener.unregisterRecipes();
        }

        // 清理所有玩家的冷却/换弹缓存，防止内存泄漏
        if (gunManager != null) {
            gunManager.clearAllState();
        }

        // 停止后坐力任务并清理状态
        if (recoilManager != null) {
            recoilManager.stop();
        }

        // 停止爆炸投射物任务并清理记录
        if (explosiveManager != null) {
            explosiveManager.stop();
        }

        // 停止烟雾弹任务并清理投射物 / 烟雾云记录
        if (smokeManager != null) {
            smokeManager.stop();
        }

        // 清理瞄准状态（把缓慢效果还给玩家，并还原真实视野）
        if (aimManager != null) {
            aimManager.clearAll();
        }

        // 清理盾牌状态。
        // 必须在 aimManager.clearAll() 之前无所谓顺序，但一定要在
        // protocolBridge.shutdown() 之前——盾牌会改移速属性，而移速属性
        // 参与 FOV 变焦的计算。
        if (shieldManager != null) {
            shieldManager.clearAll();
        }

        // 注销 ProtocolLib 数据包监听器。
        // 必须放在最后：先让 AimManager / ShieldManager 把所有人的视野与
        // 移速还原，再拆掉 bridge 本身。
        if (protocolBridge != null) {
            protocolBridge.shutdown();
        }

        getLogger().info("GunSystem 已关闭。");
    }

    // -----------------------------------------------------------------
    // 初始化辅助
    // -----------------------------------------------------------------

    /**
     * 注册 /gun 命令及其 Tab 补全。
     */
    private void registerCommand() {
        PluginCommand command = getCommand("gun");
        if (command == null) {
            getLogger().severe("无法注册命令 'gun'，请检查 plugin.yml！");
            return;
        }
        GunCommand executor = new GunCommand(this);
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    /**
     * 刷新缓存的消息前缀。
     */
    private void refreshPrefix() {
        String raw = configManager.getRawMessage("prefix");
        if (raw == null || raw.isEmpty()) {
            raw = "&8[&6GunSystem&8] &r";
        }
        this.prefix = MessageUtil.color(raw);
    }

    /**
     * 启动周期任务：维护瞄准 / 盾牌状态，并在手持枪械时持续显示弹药数量。
     *
     * <p>间隔由 config.yml 的 settings.actionbar-interval 控制（单位 tick）。
     * 用 BukkitRunnable 周期性刷新，而不是每 tick 刷新，避免不必要的网络包。</p>
     *
     * <p><b>注意维护逻辑不能放进 {@code actionbar-enabled} 的判断里。</b>
     * 早先的写法是"关掉 ActionBar 就整个 return"，结果管理员一关 ActionBar，
     * 瞄准的缓慢续期与盾牌的"盾牌被拿走就自动收盾"也一起停摆了。
     * 显示归显示，状态维护归状态维护，两者必须分开。</p>
     */
    private void startActionBarTask() {
        int interval = configManager.getActionBarInterval();
        getServer().getScheduler().runTaskTimer(this, () -> {
            boolean showActionBar = configManager.isActionBarEnabled();

            for (org.bukkit.entity.Player player : getServer().getOnlinePlayers()) {
                // ---- 状态维护（与 ActionBar 开关无关）----
                // 维持瞄准状态：续期缓慢效果，手里没枪时自动退出
                aimManager.tick(player);
                // 副手盾牌被拿走/换掉时自动收盾，并还原移速
                shieldManager.resetIfNoShield(player);

                if (!showActionBar) {
                    continue;
                }

                // 换弹中由 ReloadListener 自己画进度条，这里不要覆盖
                if (gunManager.isReloading(player)) {
                    continue;
                }
                org.bukkit.inventory.ItemStack item = player.getInventory().getItemInMainHand();
                com.yourname.gunsystem.weapon.Gun gun = gunManager.resolveGun(item);
                if (gun == null) {
                    continue;
                }
                int current = gunManager.getAmmo(item);
                String text = MessageUtil.color(gun.getDisplayName())
                        + MessageUtil.color(" &7弹药: &e" + current + "&7/&e" + gun.getMagazineSize());
                // 瞄准中时在前面加上醒目的瞄准标记
                if (aimManager.isAiming(player)) {
                    text = getRawMessageColored("aim-prefix") + text;
                }
                // 举盾/架盾时也加一个标记
                com.yourname.gunsystem.shield.ShieldState shieldState =
                        shieldManager.getState(player);
                if (shieldState.isGuarding()) {
                    text = MessageUtil.color(shieldState.getDisplayText()) + " &r" + text;
                }
                // Adventure 版 ActionBar（String 版在 1.20.1 已废弃）
                player.sendActionBar(com.yourname.gunsystem.util.TextUtil.toComponent(text));
            }
        }, interval, interval);
    }

    // -----------------------------------------------------------------
    // 重载
    // -----------------------------------------------------------------

    /**
     * 重载全部内容：配置、枪械属性、子弹属性、消息与配方。
     *
     * <p>由 {@code /gun reload} 调用。注意 PDC 键不需要重新初始化。
     */
    public void reloadEverything() {
        // 重载磁盘配置
        configManager.load();
        refreshPrefix();

        // 重新解析属性（配方也会跟着刷新，配方产物用的是最新的枪械属性）
        bulletManager.loadFromConfig(configManager);
        gunManager.loadFromConfig(configManager, bulletManager);

        // 重新注册配方
        craftListener.registerRecipes();

        // ActionBar 任务与后坐力任务的参数（间隔/速度）可能变了：
        // 先全部取消，再重新启动。
        //
        // ⚠ 这里必须用 stop() 而不是 clearAll()：三个 manager 的 start() 都有
        //   "task != null 就直接 return" 的防重复启动判断，而 cancelTasks()
        //   只是取消了定时器，并不会把 manager 内部的 task 字段置空。
        //   先用 clearAll() 再 start() 会导致 start() 直接返回，
        //   重载之后压枪 / 榴弹撞击检测 / 烟雾云全部静默失效。
        //   stop() 会把 task 字段置空并清理状态，所以 stop() + start() 才是对的。
        getServer().getScheduler().cancelTasks(this);
        recoilManager.stop();
        explosiveManager.stop();
        smokeManager.stop();
        // 盾牌的减伤/减速率可能被改了：先解除所有人的移速修饰符与防护状态，
        // 避免旧的修饰符残留（重载后玩家会带着老数值继续玩）
        shieldManager.clearAll();

        startActionBarTask();
        recoilManager.start();
        explosiveManager.start();
        smokeManager.start();

        // 盾牌会改移速属性，而移速属性参与 FOV 变焦的数学：
        // 先刷新变焦再让玩家继续瞄准，避免用到重载前的旧数值
        aimManager.refreshZoom();

        getLogger().info("配置已重载。");
    }

    // -----------------------------------------------------------------
    // 工具方法（供各监听器调用）
    // -----------------------------------------------------------------

    /**
     * 把配置里的音效名解析成 {@link Sound}。
     *
     * <p>支持三种写法，都失败则返回 null（调用方静默跳过，不影响游戏逻辑）：
     * <ol>
     *   <li>枚举名：{@code ENTITY_ARROW_HIT}</li>
     *   <li>命名空间键：{@code minecraft:entity.arrow.hit}</li>
     *   <li>点号键名：{@code entity.arrow.hit}</li>
     * </ol>
     *
     * @param name 音效名
     * @return Sound 或 null
     */
    public Sound resolveSound(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String trimmed = name.trim();

        // 1) 枚举名精确匹配
        try {
            return Sound.valueOf(trimmed.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            // 继续尝试其它写法
        }

        // 2) 命名空间键
        org.bukkit.NamespacedKey key = org.bukkit.NamespacedKey.fromString(trimmed.toLowerCase(Locale.ROOT));
        if (key != null) {
            Sound byKey = org.bukkit.Registry.SOUNDS.get(key);
            if (byKey != null) {
                return byKey;
            }
        }

        // 3) entity.arrow.hit → ENTITY_ARROW_HIT
        String asEnum = trimmed.toUpperCase(Locale.ROOT).replace('.', '_').replace(':', '_');
        try {
            return Sound.valueOf(asEnum);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * 读取一条配置消息并翻译颜色代码。
     *
     * @param key messages 段的键名
     * @return 已翻译颜色的消息；键不存在时返回空字符串
     */
    public String getRawMessageColored(String key) {
        String raw = configManager.getRawMessage(key);
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return MessageUtil.color(raw);
    }

    /**
     * 向命令发送者发送一条带前缀的消息。
     *
     * <p>统一走 Adventure {@link net.kyori.adventure.text.Component}，
     * 避免使用 1.20.1 中已废弃的 {@code sendMessage(String)}。
     *
     * @param sender  接收者（玩家或控制台）
     * @param message 带颜色代码的消息正文
     */
    public void sendPrefixed(org.bukkit.command.CommandSender sender, String message) {
        if (sender == null || message == null || message.isEmpty()) {
            return;
        }
        sender.sendMessage(com.yourname.gunsystem.util.TextUtil.withPrefix(prefix, message));
    }

    // -----------------------------------------------------------------
    // 调试日志
    // -----------------------------------------------------------------

    /**
     * 输出一条调试日志。
     *
     * <p>这是全插件<b>唯一</b>的调试输出出口。它做两件事：</p>
     * <ol>
     *   <li>写一条到服务器控制台（方便事后翻日志）</li>
     *   <li>发给所有在线且拥有 <b>{@code gunsystem.admin}</b> 权限的玩家
     *       （方便管理员在游戏里直接看到，不用切控制台）</li>
     * </ol>
     *
     * <p><b>普通玩家永远看不到这些信息</b>——既不会发到公共聊天，
     * 也不会以 ActionBar 等形式出现。未安装任何额外的调试插件时，
     * 普通玩家对调试内容是零可见的。</p>
     *
     * <p>{@code settings.debug: false} 时整个方法直接返回，连字符串拼接都省掉。</p>
     *
     * @param message 调试内容（不带 {@code [Debug]} 前缀，方法会自己加）
     */
    public void debug(String message) {
        if (message == null
                || configManager == null
                || !configManager.isDebug()) {
            return;
        }

        // 1) 控制台
        getLogger().info("[Debug] " + message);

        // 2) 在线管理员
        //    这里用 Adventure 的 Component，避免 1.20.1 已废弃的 String 版 sendMessage
        org.bukkit.Bukkit.getOnlinePlayers().stream()
                .filter(player -> player.hasPermission("gunsystem.admin"))
                .forEach(player -> player.sendMessage(
                        com.yourname.gunsystem.util.TextUtil.toComponent(
                                "&8[&bDebug&8] &7" + message)));
    }

    // -----------------------------------------------------------------
    // Getter
    // -----------------------------------------------------------------

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public GunManager getGunManager() {
        return gunManager;
    }

    public BulletManager getBulletManager() {
        return bulletManager;
    }

    public com.yourname.gunsystem.weapon.RecoilManager getRecoilManager() {
        return recoilManager;
    }

    public com.yourname.gunsystem.weapon.AimManager getAimManager() {
        return aimManager;
    }

    /**
     * 获取战术盾牌管理器。
     *
     * @return 盾牌管理器实例
     */
    public com.yourname.gunsystem.shield.ShieldManager getShieldManager() {
        return shieldManager;
    }

    /**
     * 获取爆炸投射物管理器（榴弹枪）。
     *
     * @return 爆炸投射物管理器实例
     */
    public com.yourname.gunsystem.explosive.ExplosiveManager getExplosiveManager() {
        return explosiveManager;
    }

    /**
     * 获取烟雾弹管理器。
     *
     * @return 烟雾弹管理器实例
     */
    public com.yourname.gunsystem.smoke.SmokeManager getSmokeManager() {
        return smokeManager;
    }

    /**
     * 获取 ProtocolLib 软依赖桥接层。
     *
     * <p>所有方法在 ProtocolLib 不可用时都是安全的空操作，调用方无需判空。</p>
     *
     * @return 桥接层实例
     */
    public ProtocolBridge getProtocolBridge() {
        return protocolBridge;
    }

    public ShootListener getShootListener() {
        return shootListener;
    }

    public ReloadListener getReloadListener() {
        return reloadListener;
    }

    public CraftListener getCraftListener() {
        return craftListener;
    }

    /**
     * 获取带颜色的消息前缀。
     *
     * @return 前缀字符串
     */
    public String getPrefix() {
        return prefix;
    }
}
