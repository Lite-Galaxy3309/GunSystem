package com.yourname.gunsystem.compat;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.reflect.StructureModifier;
import com.yourname.gunsystem.GunSystem;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 ProtocolLib 的真实 FOV 变焦实现。
 *
 * <p><b>本类是唯一引用 ProtocolLib 的类</b>，由 {@link ProtocolBridge} 在确认
 * ProtocolLib 已加载后才实例化。服务器没装 ProtocolLib 时，JVM 永远不会加载
 * 本类，因此不会出现 {@code NoClassDefFoundError}。</p>
 *
 * <h3>原理（为什么改 Abilities 数据包就能变焦）</h3>
 * <p>1.20.1 客户端计算第一人称 FOV 时，会调用
 * {@code AbstractClientPlayer#getFieldOfViewModifier()}，其逻辑等价于：</p>
 * <pre>
 *   float f = 1.0F;
 *   if (abilities.flying) f *= 1.1F;                       // 飞行时视野变大
 *   f *= (movementSpeedAttr / abilities.walkSpeed + 1.0F) / 2.0F;
 *   if (walkSpeed == 0 || NaN || Infinite) f = 1.0F;       // 只挡 0 / NaN / Inf
 *   return f;                                              // 最终 FOV = 基础FOV × f
 * </pre>
 *
 * <p>也就是说：<b>只要把发给客户端的 {@code walkSpeed} 改掉，就能线性控制视野大小</b>，
 * 而 {@code walkSpeed} 在多人客户端上除了这个公式之外没有任何其它用途
 * （服务端移动判定用的是属性 {@code generic.movement_speed}，不是 Abilities 里的值）。</p>
 *
 * <p>解出所需值：令 {@code (R + 1) / 2 = 1 / zoom}，其中
 * {@code R = movementSpeed / walkSpeed}，则</p>
 * <pre>
 *   walkSpeed = movementSpeed / (2 / zoom - 1)
 * </pre>
 *
 * <p>注意分母在 {@code zoom = 2} 处为 0（渐近线），所以 {@code zoom &gt; 2}
 * 必须使用<b>负的</b> walkSpeed——客户端的守卫只判断 0 / NaN / Infinite，
 * 负数会被原样接受，于是可以实现 3~6 倍的狙击镜。</p>
 *
 * <h3>状态安全</h3>
 * <p>我们会拦截所有发往客户端的 {@code ABILITIES} 包并<b>先缓存原始值再改写</b>，
 * 因此服务端始终认为玩家的 walkSpeed 是原版值；退出瞄准时把缓存的原值重新发一遍
 * 即可完全还原。另外还做了 Bukkit 兜底快照（万一没抓到过任何包），
 * 以及 {@link #clearAll()} 防止插件卸载时把玩家永久卡在变焦状态。</p>
 */
public class ProtocolZoom implements ZoomProvider {

    /**
     * 分母的绝对值下限。
     *
     * <p>{@code 2 / zoom - 1} 在 zoom = 2.0 时正好为 0，会导致除零得到 Infinity。
     * 这里把它夹到 ±1e-6，配合下面的 walkSpeed 上限一起保证结果始终有限。</p>
     */
    private static final double MIN_DENOMINATOR = 1.0E-6D;

    /**
     * walkSpeed 的绝对值上限。
     *
     * <p>原版 walkSpeed 是 0.1 量级；给到 1024 已经远超任何实际需求，
     * 同时又能保证不会出现 Infinity / NaN 被客户端当成异常值。</p>
     */
    private static final double MAX_WALK_SPEED = 1024.0D;

    /** 变焦倍率的合法区间，防止配置写错导致视野诡异。 */
    private static final double MIN_ZOOM = 1.0D;
    private static final double MAX_ZOOM = 16.0D;

    private final GunSystem plugin;

    /** ProtocolLib 的协议管理器。 */
    private final ProtocolManager protocolManager;

    /** 我们注册的数据包监听器，卸载时要注销。 */
    private final PacketAdapter abilitiesListener;

    /**
     * 当前处于变焦状态的玩家 → 目标倍率。
     *
     * <p>用 ConcurrentHashMap 是因为数据包监听器跑在 Netty 线程上，
     * 而 applyZoom / clearZoom 由主线程调用。</p>
     */
    private final Map<UUID, Double> activeZoom = new ConcurrentHashMap<>();

    /**
     * 玩家 → 服务端最后一次下发的原始 Abilities 值。
     *
     * <p>这是还原变焦的"真值来源"：只要抓到过一次，就用它来还原，
     * 比读 Bukkit 的 getWalkSpeed() 可靠（后者在 CraftBukkit 上的语义
     * 无法在没有服务端 jar 的情况下验证）。</p>
     */
    private final Map<UUID, AbilitiesSnapshot> snapshots = new ConcurrentHashMap<>();

    /**
     * 已经因为结构异常而报过警的标记，避免刷屏。
     */
    private boolean structureWarningLogged;

    /**
     * 创建实例并注册数据包监听器。
     *
     * <p>只应由 {@link ProtocolBridge} 在 try/catch 中调用：
     * 任何一步失败都会抛异常，由 Bridge 捕获后降级。</p>
     *
     * @param plugin 插件实例
     */
    public ProtocolZoom(GunSystem plugin) {
        this.plugin = plugin;
        // ProtocolLib 未加载时这里会抛异常，由 ProtocolBridge 捕获
        this.protocolManager = ProtocolLibrary.getProtocolManager();

        this.abilitiesListener = new PacketAdapter(plugin, ListenerPriority.NORMAL,
                PacketType.Play.Server.ABILITIES) {
            @Override
            public void onPacketSending(PacketEvent event) {
                handleAbilitiesSending(event);
            }
        };
        this.protocolManager.addPacketListener(abilitiesListener);

        plugin.getLogger().info("已启用 ProtocolLib 真实 FOV 变焦支持。");
    }

    // -----------------------------------------------------------------
    // 数据包监听
    // -----------------------------------------------------------------

    /**
     * 拦截发往客户端的 Abilities 包。
     *
     * <p>两件事，顺序很重要：</p>
     * <ol>
     *   <li><b>先缓存原始值</b>：服务端下发的永远是没有被我们改过的值
     *       （因为我们只改这个出站包的副本），所以这里读到的就是"真实状态"</li>
     *   <li><b>再按需改写</b>：如果该玩家正在变焦，把 walkSpeed 换成计算值</li>
     * </ol>
     *
     * @param event 数据包事件
     */
    private void handleAbilitiesSending(PacketEvent event) {
        Player player = event.getPlayer();
        if (player == null) {
            return;
        }
        UUID id = player.getUniqueId();
        PacketContainer packet = event.getPacket();

        // ---- 结构合法性检查（ProtocolLib 靠反射推导字段顺序，做个保险）----
        if (!checkStructure(packet)) {
            return;
        }

        StructureModifier<Boolean> booleans = packet.getBooleans();
        StructureModifier<Float> floats = packet.getFloat();

        // ---- 1. 缓存原始值 ----
        // 索引顺序来自 NMS 字段声明顺序：4 个 boolean 之后是 flySpeed、walkSpeed
        AbilitiesSnapshot snapshot = new AbilitiesSnapshot(
                booleans.read(0),
                booleans.read(1),
                booleans.read(2),
                booleans.read(3),
                floats.read(0),
                floats.read(1)
        );
        snapshots.put(id, snapshot);

        // ---- 2. 未变焦则原样放行 ----
        Double zoom = activeZoom.get(id);
        if (zoom == null) {
            return;
        }

        // ---- 3. 变焦中：改写 walkSpeed ----
        Float modified = computeWalkSpeed(player, snapshot, zoom);
        if (modified == null) {
            return;
        }
        floats.write(1, modified);

        plugin.debug(String.format(
                "已改写 %s 的 Abilities.walkSpeed: %.4f → %.4f（倍率 %.2f×）",
                player.getName(), snapshot.walkSpeed, modified, zoom));
    }

    /**
     * 检查 Abilities 包的结构是否符合预期（4 个 boolean + 2 个 float）。
     *
     * <p>ProtocolLib 的字段顺序是从 NMS 类的字段声明顺序反射推导出来的。
     * 如果某个服务端版本改了顺序或字段数量，我们宁可<b>功能失效</b>
     * 也不能写出错误的包把玩家的飞行/创造模式状态搞坏。</p>
     *
     * @param packet 数据包
     * @return 结构正常返回 true
     */
    private boolean checkStructure(PacketContainer packet) {
        int booleanCount = packet.getBooleans().size();
        int floatCount = packet.getFloat().size();
        if (booleanCount >= 4 && floatCount >= 2) {
            return true;
        }
        if (!structureWarningLogged) {
            structureWarningLogged = true;
            plugin.getLogger().warning("Abilities 数据包结构与预期不符（boolean="
                    + booleanCount + "，float=" + floatCount + "），已停用 FOV 变焦。"
                    + "枪械的其它功能不受影响。");
        }
        return false;
    }

    // -----------------------------------------------------------------
    // ZoomProvider 实现
    // -----------------------------------------------------------------

    @Override
    public void applyZoom(Player player, double zoom) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (!plugin.getConfigManager().isZoomEnabled()) {
            return;
        }

        double clamped = clampZoom(zoom);
        if (clamped <= MIN_ZOOM) {
            // 1.0 倍 = 不需要变焦
            clearZoom(player);
            return;
        }

        UUID id = player.getUniqueId();
        activeZoom.put(id, clamped);

        AbilitiesSnapshot snapshot = resolveSnapshot(player);
        Float walkSpeed = computeWalkSpeed(player, snapshot, clamped);
        if (walkSpeed == null) {
            return;
        }

        // 直接把改写后的值发给客户端。
        // 第三个参数 filters=false：不触发其它监听器（尤其是我们自己的
        // ABILITIES 监听器），否则会污染上面缓存的原值。
        sendAbilities(player, snapshot, walkSpeed);
    }

    @Override
    public void clearZoom(Player player) {
        if (player == null) {
            return;
        }
        UUID id = player.getUniqueId();
        boolean wasZoomed = activeZoom.remove(id) != null;
        if (!wasZoomed) {
            return;
        }
        if (!player.isOnline()) {
            return;
        }

        // 用缓存的原始值还原；没有缓存就退回 Bukkit 快照
        AbilitiesSnapshot snapshot = snapshots.get(id);
        if (snapshot == null) {
            snapshot = fromBukkit(player);
        }
        sendAbilities(player, snapshot, snapshot.walkSpeed);

        plugin.debug("已还原 " + player.getName() + " 的视野。");
    }

    @Override
    public void clearAll() {
        // 复制一份 key，避免遍历时 clearZoom 修改 map
        List<UUID> ids = new ArrayList<>(activeZoom.keySet());
        for (UUID id : ids) {
            Player player = plugin.getServer().getPlayer(id);
            if (player != null && player.isOnline()) {
                clearZoom(player);
            } else {
                // 玩家已离线，直接丢掉状态即可（下次上线是全新的 abilities）
                activeZoom.remove(id);
            }
        }
        activeZoom.clear();
    }

    @Override
    public void shutdown() {
        // 先把所有人还原，再注销监听器
        clearAll();
        try {
            protocolManager.removePacketListener(abilitiesListener);
        } catch (Throwable throwable) {
            // ProtocolLib 内部状态异常时不要影响插件卸载
            plugin.getLogger().warning("注销 ProtocolLib 监听器失败：" + throwable.getMessage());
        }
        snapshots.clear();
        activeZoom.clear();
    }

    // -----------------------------------------------------------------
    // 计算
    // -----------------------------------------------------------------

    /**
     * 根据目标倍率计算需要发给客户端的 walkSpeed。
     *
     * <p>公式推导见类注释。要点：</p>
     * <ul>
     *   <li>飞行时客户端会额外乘 1.1，所以要先把倍率乘上 1.1 再解方程</li>
     *   <li>分母 {@code 2 / zoom - 1} 在 zoom = 2 处为 0，需要夹紧</li>
     *   <li>zoom &gt; 2 会得到负的 walkSpeed —— 这是<b>故意的</b>，
     *       客户端只挡 0 / NaN / Inf，负数能正常工作</li>
     * </ul>
     *
     * @param player   玩家
     * @param snapshot 该玩家当前的原始 abilities 值
     * @param zoom     目标倍率
     * @return 计算出的 walkSpeed；无法计算时返回 null
     */
    private Float computeWalkSpeed(Player player, AbilitiesSnapshot snapshot, double zoom) {
        // 服务端移动速度属性（原版 0.1）；缺失时退回原版默认值
        double movementSpeed = 0.1D;
        AttributeInstance attribute = player.getAttribute(Attribute.GENERIC_MOVEMENT_SPEED);
        if (attribute != null && attribute.getValue() > 0.0D) {
            movementSpeed = attribute.getValue();
        }

        // 飞行时客户端的 modifier 会整体乘 1.1，先把这部分抵消掉
        double flyingFactor = snapshot.flying ? 1.1D : 1.0D;
        double effectiveZoom = zoom * flyingFactor;

        double denominator = 2.0D / effectiveZoom - 1.0D;
        if (Math.abs(denominator) < MIN_DENOMINATOR) {
            // zoom ≈ 2 的渐近线，靠极小分母把结果推到上限，视野变化会非常剧烈，
            // 但至少是有限的、不会崩客户端。
            denominator = denominator >= 0.0D ? MIN_DENOMINATOR : -MIN_DENOMINATOR;
        }

        double walkSpeed = movementSpeed / denominator;
        if (Double.isNaN(walkSpeed) || Double.isInfinite(walkSpeed)) {
            return null;
        }
        if (walkSpeed > MAX_WALK_SPEED) {
            walkSpeed = MAX_WALK_SPEED;
        } else if (walkSpeed < -MAX_WALK_SPEED) {
            walkSpeed = -MAX_WALK_SPEED;
        }
        return (float) walkSpeed;
    }

    /**
     * 把倍率夹到合法区间。
     *
     * @param zoom 原始倍率
     * @return 夹紧后的倍率
     */
    private double clampZoom(double zoom) {
        if (Double.isNaN(zoom)) {
            return MIN_ZOOM;
        }
        return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom));
    }

    // -----------------------------------------------------------------
    // 发送与快照
    // -----------------------------------------------------------------

    /**
     * 用给定的 abilities 值构造并发送一个 Abilities 包。
     *
     * @param player    目标玩家
     * @param snapshot  四个 boolean 与 flySpeed 的来源
     * @param walkSpeed 要写入的 walkSpeed
     */
    private void sendAbilities(Player player, AbilitiesSnapshot snapshot, float walkSpeed) {
        try {
            PacketContainer packet = protocolManager.createPacket(PacketType.Play.Server.ABILITIES);
            packet.getBooleans().write(0, snapshot.invulnerable);
            packet.getBooleans().write(1, snapshot.flying);
            packet.getBooleans().write(2, snapshot.mayFly);
            packet.getBooleans().write(3, snapshot.instabuild);
            packet.getFloat().write(0, snapshot.flySpeed);
            packet.getFloat().write(1, walkSpeed);

            // filters=false：这个包是我们自己造的，不需要再经过其它监听器，
            // 否则会重新触发上面的缓存逻辑，把改写值误当成"原始值"存起来。
            protocolManager.sendServerPacket(player, packet, false);
        } catch (Throwable throwable) {
            plugin.getLogger().warning("发送 Abilities 数据包失败（"
                    + player.getName() + "）：" + throwable.getMessage());
        }
    }

    /**
     * 取得玩家的原始 abilities 值：优先用抓到的包，其次用 Bukkit 兜底。
     *
     * @param player 玩家
     * @return 原始值快照
     */
    private AbilitiesSnapshot resolveSnapshot(Player player) {
        AbilitiesSnapshot cached = snapshots.get(player.getUniqueId());
        if (cached != null) {
            return cached;
        }
        // 还没抓到过任何 Abilities 包（比如玩家刚上线、服务端还没下发），
        // 用 Bukkit API 拼一份近似的原始状态，保证变焦仍能生效。
        AbilitiesSnapshot fallback = fromBukkit(player);
        snapshots.put(player.getUniqueId(), fallback);
        return fallback;
    }

    /**
     * 从 Bukkit API 拼出一份 Abilities 快照（兜底路径）。
     *
     * <p>四个 boolean 的语义对应原版 {@code Abilities}：
     * invulnerable / flying / mayFly / instabuild。</p>
     *
     * @param player 玩家
     * @return 快照
     */
    private AbilitiesSnapshot fromBukkit(Player player) {
        boolean invulnerable = player.isInvulnerable();
        boolean flying = player.isFlying();
        boolean mayFly = player.getAllowFlight();
        boolean instabuild = player.getGameMode() == GameMode.CREATIVE;
        float flySpeed = player.getFlySpeed();
        float walkSpeed = player.getWalkSpeed();

        // getWalkSpeed() 理论上不该是 0（原版 0.1），但一旦为 0，
        // 客户端公式里的守卫会把视野重置为 1.0，导致变焦完全失效。
        // 这里兜底成原版默认值。
        if (walkSpeed == 0.0F || Float.isNaN(walkSpeed) || Float.isInfinite(walkSpeed)) {
            walkSpeed = 0.1F;
        }
        if (flySpeed == 0.0F || Float.isNaN(flySpeed) || Float.isInfinite(flySpeed)) {
            flySpeed = 0.05F;
        }
        return new AbilitiesSnapshot(invulnerable, flying, mayFly, instabuild, flySpeed, walkSpeed);
    }

    // -----------------------------------------------------------------
    // 内部类
    // -----------------------------------------------------------------

    /**
     * 一个玩家某一时刻的原始 Abilities 值。
     *
     * <p>字段顺序与 NMS {@code ClientboundPlayerAbilitiesPacket} 一致。</p>
     */
    private static final class AbilitiesSnapshot {

        private final boolean invulnerable;
        private final boolean flying;
        private final boolean mayFly;
        private final boolean instabuild;
        private final float flySpeed;
        private final float walkSpeed;

        private AbilitiesSnapshot(boolean invulnerable, boolean flying, boolean mayFly,
                                  boolean instabuild, float flySpeed, float walkSpeed) {
            this.invulnerable = invulnerable;
            this.flying = flying;
            this.mayFly = mayFly;
            this.instabuild = instabuild;
            this.flySpeed = flySpeed;
            this.walkSpeed = walkSpeed;
        }
    }
}
