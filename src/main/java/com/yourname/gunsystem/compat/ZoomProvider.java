package com.yourname.gunsystem.compat;

import org.bukkit.entity.Player;

/**
 * 变焦提供者接口。
 *
 * <p>本接口<b>不引用任何 ProtocolLib 类型</b>，因此即使服务器没有安装 ProtocolLib，
 * 加载本接口也不会抛出 {@link NoClassDefFoundError}。真正依赖 ProtocolLib 的实现
 * 放在 {@link ProtocolZoom} 中，由 {@link ProtocolBridge} 在确认 ProtocolLib 存在后
 * 才通过 {@code new ProtocolZoom(...)} 触发类加载。</p>
 *
 * <p>所有方法都允许在 ProtocolLib 不可用时被调用（此时不会有人调用它们，
 * 但接口本身不假设调用方做了判空）。</p>
 */
public interface ZoomProvider {

    /**
     * 让指定玩家的视野（FOV）变焦到指定倍率。
     *
     * <p>实现方需要保证：同一个玩家重复调用会覆盖上一次的倍率，
     * 并且随时可以通过 {@link #clearZoom(Player)} 还原到原始视野。</p>
     *
     * @param player 目标玩家，不能为 {@code null}
     * @param zoom   变焦倍率，&gt; 1.0 表示放大（拉近），1.0 表示不变焦
     */
    void applyZoom(Player player, double zoom);

    /**
     * 取消指定玩家的变焦，把视野还原成原始状态。
     *
     * <p>对没有处于变焦状态的玩家调用应当是安全的空操作。</p>
     *
     * @param player 目标玩家，不能为 {@code null}
     */
    void clearZoom(Player player);

    /**
     * 取消所有玩家的变焦。用于插件卸载 / 重载时避免把玩家永久卡在变焦状态。
     */
    void clearAll();

    /**
     * 注销数据包监听器并清理所有缓存状态。
     *
     * <p>调用后本实例不再可用。</p>
     */
    void shutdown();
}
