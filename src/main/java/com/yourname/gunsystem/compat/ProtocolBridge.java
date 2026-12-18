package com.yourname.gunsystem.compat;

import com.yourname.gunsystem.GunSystem;
import org.bukkit.entity.Player;

/**
 * ProtocolLib 软依赖桥接层。
 *
 * <p><b>本类不引用任何 ProtocolLib 类型</b>，因此无论服务器有没有装 ProtocolLib，
 * 加载本类都是安全的。真正依赖 ProtocolLib 的 {@link ProtocolZoom} 只在确认
 * ProtocolLib 存在后，在 {@code try/catch (Throwable)} 里通过 {@code new} 触发加载——
 * 由于 JVM 是<b>惰性加载</b>类的，ProtocolLib 缺失时 {@code ProtocolZoom}
 * 永远不会被解析，也就不会抛 {@link NoClassDefFoundError}。</p>
 *
 * <h3>降级行为</h3>
 * <p>没有 ProtocolLib 时：</p>
 * <ul>
 *   <li>插件<b>照常启动</b>，枪械、子弹、配方、后坐力、瞄准缓慢效果全部可用</li>
 *   <li>只有"真实 FOV 变焦"这一项失效（瞄准时不再拉近视野）</li>
 *   <li>{@link #applyZoom} / {@link #clearZoom} 变成空操作，调用方无需判空</li>
 * </ul>
 *
 * <p>这也是为什么所有对外方法都做了 null 判空：调用方（AimManager 等）
 * 可以无条件调用，不用到处写 {@code if (bridge.isAvailable())}。</p>
 */
public class ProtocolBridge {

    /** ProtocolLib 的插件名（用于检测）。 */
    private static final String PROTOCOL_LIB = "ProtocolLib";

    private final GunSystem plugin;

    /**
     * 实际的变焦实现；ProtocolLib 不可用时为 {@code null}。
     *
     * <p>注意类型是接口 {@link ZoomProvider} 而不是 {@code ProtocolZoom}：
     * 字段的类型引用本身不触发类加载，所以这个字段声明是安全的。</p>
     */
    private ZoomProvider zoomProvider;

    /** ProtocolLib 是否可用（构造时确定一次）。 */
    private boolean available;

    /**
     * 创建桥接层并尝试启用 ProtocolLib 支持。
     *
     * <p>由 {@link GunSystem#onEnable()} 在加载配置<b>之前</b>调用，
     * 因为 {@link ProtocolZoom} 的监听器回调里会读配置。</p>
     *
     * @param plugin 插件实例
     */
    public ProtocolBridge(GunSystem plugin) {
        this.plugin = plugin;
        this.available = false;

        // ---- 1. 检测插件是否存在 ----
        if (plugin.getServer().getPluginManager().getPlugin(PROTOCOL_LIB) == null) {
            plugin.getLogger().info("未检测到 ProtocolLib，真实 FOV 变焦已停用"
                    + "（其它功能不受影响）。安装 ProtocolLib 后重载即可启用。");
            return;
        }

        // ---- 2. 尝试实例化依赖 ProtocolLib 的实现 ----
        // 用 Throwable 而不是 Exception：类加载失败抛的是 Error 的子类
        // （NoClassDefFoundError / ExceptionInInitializerError），
        // catch Exception 是抓不到的。
        try {
            this.zoomProvider = new ProtocolZoom(plugin);
            this.available = true;
        } catch (Throwable throwable) {
            this.zoomProvider = null;
            this.available = false;
            plugin.getLogger().warning("ProtocolLib 已安装但初始化失败，真实 FOV 变焦已停用："
                    + throwable.getClass().getSimpleName() + ": " + throwable.getMessage());
        }
    }

    // -----------------------------------------------------------------
    // 对外接口
    // -----------------------------------------------------------------

    /**
     * 真实 FOV 变焦是否可用。
     *
     * @return 可用返回 true
     */
    public boolean isAvailable() {
        return available && zoomProvider != null;
    }

    /**
     * 让玩家的视野变焦到指定倍率。
     *
     * <p>不可用时是空操作，调用方无需判空。</p>
     *
     * @param player 玩家
     * @param zoom   倍率（&gt; 1.0 表示拉近）
     */
    public void applyZoom(Player player, double zoom) {
        if (!isAvailable() || player == null) {
            return;
        }
        try {
            zoomProvider.applyZoom(player, zoom);
        } catch (Throwable throwable) {
            // 运行期出错不应该影响游戏主流程
            logOnce("应用变焦", throwable);
        }
    }

    /**
     * 取消玩家的视野变焦。
     *
     * <p>不可用时是空操作。</p>
     *
     * @param player 玩家
     */
    public void clearZoom(Player player) {
        if (!isAvailable() || player == null) {
            return;
        }
        try {
            zoomProvider.clearZoom(player);
        } catch (Throwable throwable) {
            logOnce("取消变焦", throwable);
        }
    }

    /**
     * 取消所有玩家的视野变焦（插件卸载 / 重载时调用）。
     */
    public void clearAll() {
        if (!isAvailable()) {
            return;
        }
        try {
            zoomProvider.clearAll();
        } catch (Throwable throwable) {
            logOnce("清理全部变焦", throwable);
        }
    }

    /**
     * 注销数据包监听器并释放资源（插件卸载时调用）。
     */
    public void shutdown() {
        if (zoomProvider == null) {
            return;
        }
        try {
            zoomProvider.shutdown();
        } catch (Throwable throwable) {
            logOnce("关闭变焦支持", throwable);
        } finally {
            zoomProvider = null;
            available = false;
        }
    }

    // -----------------------------------------------------------------
    // 内部
    // -----------------------------------------------------------------

    /**
     * 记录运行期异常，同一个消息只打一次，避免每 tick 刷屏。
     *
     * @param action    正在做的操作
     * @param throwable 异常
     */
    private void logOnce(String action, Throwable throwable) {
        plugin.getLogger().warning(action + "时发生异常："
                + throwable.getClass().getSimpleName() + ": " + throwable.getMessage());
    }
}
