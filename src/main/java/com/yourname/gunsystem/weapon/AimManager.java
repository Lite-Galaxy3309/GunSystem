package com.yourname.gunsystem.weapon;

import com.yourname.gunsystem.GunSystem;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 瞄准（ADS，Aim Down Sights）管理器。
 *
 * <p>操作方式：<b>潜行 + F 键</b>切换瞄准状态。</p>
 *
 * <h3>真实 FOV 变焦</h3>
 * <p>瞄准时会把玩家的第一人称视野<b>真正拉近</b>，倍率来自每把枪独立的
 * {@code weapons.<枪>.zoom}。实现原理见
 * {@link com.yourname.gunsystem.compat.ProtocolZoom}（改写发给客户端的
 * Abilities 数据包里的 walkSpeed）。</p>
 *
 * <p>这一步<b>需要服务器安装 ProtocolLib</b>。没有安装时插件照常启动，
 * 变焦调用会变成空操作，瞄准依然保留下面这些纯 API 能做到的效果。</p>
 *
 * <h3>不依赖 ProtocolLib 的部分</h3>
 * <ol>
 *   <li><b>缓慢效果</b>：瞄准时移动速度下降（模拟端枪稳定）</li>
 *   <li><b>镜头稳定</b>：瞄准时减弱后坐力，模拟端枪抵肩</li>
 *   <li><b>射程加成</b>：瞄准时提升有效射程</li>
 *   <li><b>听觉反馈</b>：播放清脆的"上镜"音效，并在 ActionBar 显示瞄准状态</li>
 * </ol>
 *
 * <p>所有数值（缓慢等级/时长、后坐力倍率、射程倍率、音效名、变焦上下限、
 * 重发间隔）都可在 config.yml 的 {@code zoom} 段修改。</p>
 */
public class AimManager {

    private final GunSystem plugin;

    /** 当前处于瞄准状态的玩家。 */
    private final Set<UUID> aiming = ConcurrentHashMap.newKeySet();

    /**
     * 每个瞄准中的玩家上次"重新下发变焦包"的时间戳（毫秒）。
     *
     * <p>服务端在切换维度、重生等时刻会重新下发 Abilities 包，覆盖掉我们的
     * 变焦值。周期性重发一次可以让变焦稳定不掉（间隔由
     * {@code zoom.refresh-interval-ticks} 控制，0 表示不重发）。</p>
     *
     * <p>这里存时间戳而不是"剩余次数"：{@link #tick(Player)} 是由 ActionBar
     * 任务调用的，而那个任务的执行间隔本身可配置（默认 4 tick），
     * 用递减次数会把配置的 tick 数放大若干倍。按真实时间比较才与配置一致。</p>
     */
    private final Map<UUID, Long> lastZoomRefresh = new ConcurrentHashMap<>();

    public AimManager(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 状态查询
    // -----------------------------------------------------------------

    /**
     * 玩家是否正在瞄准。
     *
     * @param player 玩家
     * @return 瞄准中返回 true
     */
    public boolean isAiming(Player player) {
        return player != null && aiming.contains(player.getUniqueId());
    }

    // -----------------------------------------------------------------
    // 切换瞄准
    // -----------------------------------------------------------------

    /**
     * 切换玩家的瞄准状态。
     *
     * <p>由 <b>潜行 + F</b> 触发（见 ShootListener#onSwapHands）。</p>
     *
     * @param player 玩家
     * @param gun    当前手持的枪械（用于确认手里确实是枪）
     * @return 切换后是否处于瞄准状态
     */
    public boolean toggleAim(Player player, Gun gun) {
        if (isAiming(player)) {
            stopAiming(player);
            return false;
        }
        startAiming(player, gun);
        return true;
    }

    /**
     * 进入瞄准状态。
     *
     * @param player 玩家
     * @param gun    枪械属性，可以为 null
     */
    public void startAiming(Player player, Gun gun) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (isAiming(player)) {
            return;
        }
        aiming.add(player.getUniqueId());

        applySlow(player);
        applyFovZoom(player, gun);

        // 音效：轻微的"金属上镜"声
        playSound(player, plugin.getConfigManager().getZoomInSound(), 0.5F, 1.6F);

        plugin.debug(player.getName() + " 进入瞄准状态"
                + (gun == null ? "。" : "（变焦 " + gun.getZoom() + "×）。"));
    }

    /**
     * 退出瞄准状态，并清理所有临时效果（含还原视野）。
     *
     * @param player 玩家
     */
    public void stopAiming(Player player) {
        if (player == null) {
            return;
        }
        boolean wasAiming = aiming.remove(player.getUniqueId());
        lastZoomRefresh.remove(player.getUniqueId());        if (!wasAiming) {
            return;
        }

        clearSlow(player);
        clearFovZoom(player);

        if (player.isOnline()) {
            playSound(player, plugin.getConfigManager().getZoomOutSound(), 0.4F, 1.4F);
        }

        plugin.debug(player.getName() + " 退出瞄准状态。");
    }

    // -----------------------------------------------------------------
    // 真实 FOV 变焦
    // -----------------------------------------------------------------

    /**
     * 通过 ProtocolBridge 应用真实 FOV 变焦。
     *
     * <p>没有 ProtocolLib 时这是空操作，不会报错。</p>
     *
     * @param player 玩家
     * @param gun    枪械属性，可以为 null（此时不变焦）
     */
    private void applyFovZoom(Player player, Gun gun) {
        if (gun == null) {
            return;
        }
        double zoom = gun.getZoom();
        if (zoom <= 1.0D) {
            // 该枪配置为不变焦
            return;
        }
        plugin.getProtocolBridge().applyZoom(player, zoom);
        // 记录本次下发时间，供 tick() 判断何时该重发
        lastZoomRefresh.put(player.getUniqueId(), System.currentTimeMillis());
    }

    /**
     * 还原玩家的真实视野。
     *
     * @param player 玩家
     */
    private void clearFovZoom(Player player) {
        plugin.getProtocolBridge().clearZoom(player);
    }

    // -----------------------------------------------------------------
    // 缓慢效果
    // -----------------------------------------------------------------

    /**
     * 施加"端枪稳定"的缓慢效果。
     *
     * <p>持续时间很短（默认 40 tick），靠 {@link #tick(Player)} 反复续期维持，
     * 这样玩家掉线或退出瞄准后效果会自动消失，不会残留。</p>
     *
     * @param player 玩家
     */
    private void applySlow(Player player) {
        if (!plugin.getConfigManager().isZoomApplySlow()) {
            return;
        }
        int amplifier = plugin.getConfigManager().getZoomSlowAmplifier();
        // 不覆盖玩家身上来自药水/其它插件的更强缓慢效果
        PotionEffect existing = player.getPotionEffect(PotionEffectType.SLOW);
        if (existing != null && existing.getAmplifier() > amplifier) {
            return;
        }
        player.addPotionEffect(new PotionEffect(
                PotionEffectType.SLOW,
                plugin.getConfigManager().getZoomSlowDurationTicks(),
                amplifier,
                true,   // ambient：粒子更少，不干扰视野
                false,  // 不显示粒子
                false   // 不显示图标
        ));
    }

    /**
     * 移除瞄准产生的缓慢效果。
     *
     * <p>只移除"我们自己加的那一级"，不会清掉玩家身上来自药水或
     * 其它插件的更强效果。</p>
     *
     * @param player 玩家
     */
    private void clearSlow(Player player) {
        PotionEffect existing = player.getPotionEffect(PotionEffectType.SLOW);
        if (existing != null
                && existing.getAmplifier() == plugin.getConfigManager().getZoomSlowAmplifier()) {
            player.removePotionEffect(PotionEffectType.SLOW);
        }
    }

    // -----------------------------------------------------------------
    // 每 tick 维持
    // -----------------------------------------------------------------

    /**
     * 每 tick 维持瞄准状态（由 ActionBar 任务调用）。
     *
     * <p>做三件事：
     * <ol>
     *   <li>续期缓慢效果</li>
     *   <li>按配置间隔重新下发一次变焦包，防止被服务端的其它 Abilities 包覆盖</li>
     *   <li>检查玩家是否还拿着枪；没拿就自动退出瞄准</li>
     * </ol>
     *
     * @param player 玩家
     */
    public void tick(Player player) {
        if (!isAiming(player)) {
            return;
        }

        // 手里不再是枪 → 自动退出瞄准（会自动还原视野）
        Gun gun = plugin.getGunManager().resolveGun(player.getInventory().getItemInMainHand());
        if (gun == null) {
            stopAiming(player);
            return;
        }

        // 续期缓慢效果
        applySlow(player);

        // 周期性重新下发变焦，保证视野稳定。
        // 用真实时间比较，而不是"每调用一次减一"——本方法由 ActionBar 任务
        // 调用，那个任务的间隔是可配置的（默认 4 tick），递减会把实际间隔
        // 放大成 interval × actionbar-interval。
        int interval = plugin.getConfigManager().getZoomRefreshIntervalTicks();
        if (interval <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        long intervalMillis = interval * 50L;
        UUID id = player.getUniqueId();
        Long last = lastZoomRefresh.get(id);
        if (last == null || (now - last) >= intervalMillis) {
            applyFovZoom(player, gun);
        }
    }

    // -----------------------------------------------------------------
    // 对射击的影响
    // -----------------------------------------------------------------

    /**
     * 计算瞄准后的实际后坐力。
     *
     * @param player 玩家
     * @param base   基础后坐力
     * @return 瞄准时减弱后的后坐力
     */
    public double modifyRecoil(Player player, double base) {
        if (!isAiming(player)) {
            return base;
        }
        return base * plugin.getConfigManager().getZoomRecoilMultiplier();
    }

    /**
     * 计算瞄准后的实际射程。
     *
     * @param player 玩家
     * @param base   基础射程
     * @return 瞄准时提升后的射程
     */
    public double modifyRange(Player player, double base) {
        if (!isAiming(player)) {
            return base;
        }
        return base * plugin.getConfigManager().getZoomRangeMultiplier();
    }

    // -----------------------------------------------------------------
    // 清理
    // -----------------------------------------------------------------

    /**
     * 清理某个玩家的瞄准状态（退出游戏 / 跨世界时调用）。
     *
     * @param player 玩家
     */
    public void clearPlayer(Player player) {
        if (player == null) {
            return;
        }
        UUID id = player.getUniqueId();
        lastZoomRefresh.remove(id);
        if (aiming.remove(id)) {
            // 还原视野：这里不能走 stopAiming，因为玩家可能已经离线
            plugin.getProtocolBridge().clearZoom(player);
            if (player.isOnline()) {
                player.removePotionEffect(PotionEffectType.SLOW);
            }
        }
    }

    /**
     * 清理全部瞄准状态（插件禁用时调用）。
     *
     * <p>同时会把所有玩家的视野还原，避免插件卸载后玩家永久卡在变焦状态。</p>
     */
    public void clearAll() {
        for (UUID id : aiming) {
            Player player = plugin.getServer().getPlayer(id);
            if (player != null) {
                plugin.getProtocolBridge().clearZoom(player);
                if (player.isOnline()) {
                    player.removePotionEffect(PotionEffectType.SLOW);
                }
            }
        }
        aiming.clear();
        lastZoomRefresh.clear();
        // 兜底：即使某个玩家的状态没被记录，也确保没有任何人留在变焦状态
        plugin.getProtocolBridge().clearAll();
    }

    /**
     * 配置重载后刷新所有瞄准中玩家的变焦倍率。
     *
     * <p>由 {@code /gun reload} 调用：如果管理员改了某把枪的 zoom，
     * 正在瞄准的玩家应当立即用上新倍率，而不是等下次开关镜。</p>
     */
    public void refreshZoom() {
        for (UUID id : aiming) {
            Player player = plugin.getServer().getPlayer(id);
            if (player == null || !player.isOnline()) {
                continue;
            }
            Gun gun = plugin.getGunManager().resolveGun(player.getInventory().getItemInMainHand());
            if (gun == null) {
                continue;
            }
            applyFovZoom(player, gun);
        }
    }

    /** @return 当前瞄准中的玩家数量（调试用）。 */
    public int getAimingCount() {
        return aiming.size();
    }

    /**
     * 计算瞄准射线起点（玩家眼睛位置）。
     *
     * @param player 玩家
     * @return 眼睛位置向量
     */
    public Vector getAimOrigin(Player player) {
        return player.getEyeLocation().toVector();
    }

    // -----------------------------------------------------------------
    // 内部工具
    // -----------------------------------------------------------------

    /**
     * 按配置的音效名播放音效（解析失败时静默跳过）。
     *
     * @param player   玩家
     * @param soundName 配置里的音效名
     * @param volume   音量
     * @param pitch    音高
     */
    private void playSound(Player player, String soundName, float volume, float pitch) {
        Sound sound = plugin.resolveSound(soundName);
        if (sound == null) {
            return;
        }
        player.playSound(player.getLocation(), sound, volume, pitch);
    }
}
