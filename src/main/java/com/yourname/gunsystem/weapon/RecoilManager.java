package com.yourname.gunsystem.weapon;

import com.yourname.gunsystem.GunSystem;
import com.yourname.gunsystem.config.ConfigManager;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 后坐力与镜头反馈管理器。
 *
 * <p>本类是<b>玩家视角（yaw / pitch）的唯一所有者</b>。除了原有的后坐力逻辑，
 * 现在还负责两种镜头反馈：</p>
 * <ol>
 *   <li><b>抬枪</b>：开火瞬间把玩家视角向上抬一定角度</li>
 *   <li><b>连发累积</b>：连射时后坐力逐次变大（默认每 5 发 +1%）</li>
 *   <li><b>自动压枪</b>：开火后由定时任务平滑地把视角压回去</li>
 *   <li><b>开火镜头抖动</b>：开火瞬间叠加一个短暂的随机抖动（枪身震动）</li>
 *   <li><b>受击屏幕反馈</b>：被子弹命中时叠加一次抖动 + 音效</li>
 * </ol>
 *
 * <h3>为什么所有视角修改都要集中在这里</h3>
 * <p>后坐力、开火抖动、受击抖动都会写 pitch / yaw。如果分散到多个类里各写各的，
 * 它们会互相覆盖，并且"玩家自己动鼠标"的检测会彻底失效。所以本类采用
 * <b>真实角度 + 抖动偏移</b> 的分层模型：</p>
 * <pre>
 *   玩家实际看到的角度 = 真实角度（由后坐力恢复逻辑维护） + 抖动偏移
 * </pre>
 * <p>每 tick 先把抖动偏移从当前角度里减掉，得到"真实角度"，在真实角度上做
 * 后坐力恢复，最后再叠加新的抖动偏移写回去。这样两套逻辑互不干扰，
 * 玩家自己拖动鼠标也不会被误判成压枪。</p>
 *
 * <h3>为什么不直接用 teleport</h3>
 * <p>用 {@code player.teleport()} 改视角会重置玩家的移动状态：
 * 跳跃/下落时会被"定"在空中（滞空），冲刺被打断，骑乘和载具也会受影响。
 * 本类改为**只修改朝向**，通过 {@link Player#setRotation(float, float)} 实现——
 * 它只改变朝向，完全不触碰位置与移动向量。</p>
 *
 * <h3>所有数值都可配置</h3>
 * <p>后坐力参数在 {@code recoil} 段，镜头反馈参数在 {@code camera} 段，
 * 每把枪的抖动倍率在 {@code weapons.<枪>.shake-multiplier}。</p>
 */
public class RecoilManager {

    private final GunSystem plugin;

    /**
     * 每个玩家当前的后坐力 / 抖动状态。
     *
     * <p>用 ConcurrentHashMap 是因为 Bukkit 的 tick 线程与事件线程
     * 都可能访问它（虽然通常是同一线程，但保持线程安全更稳妥）。</p>
     */
    private final Map<UUID, RecoilState> states = new ConcurrentHashMap<>();

    /** 自动压枪任务。 */
    private BukkitRunnable task;

    public RecoilManager(GunSystem plugin) {
        this.plugin = plugin;
    }

    // -----------------------------------------------------------------
    // 生命周期
    // -----------------------------------------------------------------

    /**
     * 启动自动压枪的定时任务（每 tick 一次）。
     */
    public void start() {
        if (task != null) {
            return;
        }
        task = new BukkitRunnable() {
            @Override
            public void run() {
                tickAll();
            }
        };
        // 每 tick 执行，保证压枪与抖动过程平滑
        task.runTaskTimer(plugin, 1L, 1L);
    }

    /**
     * 停止定时任务（插件禁用时调用）。
     */
    public void stop() {
        if (task != null) {
            try {
                task.cancel();
            } catch (IllegalStateException ignored) {
                // 已经取消了
            }
            task = null;
        }
        states.clear();
    }

    // -----------------------------------------------------------------
    // 开火时调用
    // -----------------------------------------------------------------

    /**
     * 对一次开火应用后坐力。
     *
     * <p>由 {@link com.yourname.gunsystem.task.FireTask} 调用。</p>
     *
     * @param player 开枪的玩家
     * @param gun    枪械属性
     */
    public void applyRecoil(Player player, Gun gun) {
        if (player == null || gun == null || !player.isOnline()) {
            return;
        }
        if (!plugin.getConfigManager().isRecoilEnabled()) {
            return;
        }

        RecoilState state = states.computeIfAbsent(player.getUniqueId(), k -> new RecoilState());

        // ---- 1. 计算本次后坐力（含连发累积）----
        // 瞄准状态下后坐力减弱（模拟端枪抵肩），由 AimManager 统一决定倍率
        double base = plugin.getAimManager().modifyRecoil(player, gun.getRecoil());
        // 举盾时盾牌可以抵住枪身，进一步降低后坐力（由 ShieldManager 决定）
        base = plugin.getShieldManager().modifyRecoil(player, base);
        int interval = Math.max(1, plugin.getConfigManager().getRecoilGrowthInterval());
        double growthPercent = plugin.getConfigManager().getRecoilGrowthPercent();

        // 连发计数：每打 interval 发，后坐力多增加 growthPercent
        int steps = state.consecutiveShots / interval;
        double multiplier = 1.0D + (steps * growthPercent);

        // 上限保护：避免长时间连射后后坐力涨到离谱
        double maxMultiplier = plugin.getConfigManager().getRecoilMaxMultiplier();
        if (multiplier > maxMultiplier) {
            multiplier = maxMultiplier;
        }

        double applied = base * multiplier;
        if (applied <= 0.0D) {
            return;
        }

        // ---- 2. 记录状态 ----
        state.consecutiveShots++;
        state.lastShotTime = System.currentTimeMillis();

        // 记录"应该恢复到的基准角度"：第一次开火时玩家自己的视角。
        // 注意用的是**真实角度**（扣掉抖动偏移），否则连续开火时抖动会被
        // 当成玩家自己抬的视角，锚点会越飘越高。
        float realPitch = player.getLocation().getPitch() - state.jitterPitch;
        if (state.pendingRecovery <= 0.0F) {
            // 上一轮已经完全恢复，重新锚定基准，并重置累计抬升量
            state.anchorPitch = realPitch;
            state.totalRaised = 0.0F;
        }

        // ---- 3. 限制连射时的累计抬升 ----
        // 这是防止"扫完一梭子人已经在看天"的关键：无论射速多快，
        // 视角相对锚点最多只能被顶高这么多度，超过的部分不再生效。
        float maxRaise = (float) plugin.getConfigManager().getRecoilMaxTotalRaise();
        if (state.totalRaised >= maxRaise) {
            // 已经达到上限，本次不再抬枪（但连发累积仍在计算）
            return;
        }
        if (state.totalRaised + applied > maxRaise) {
            applied = maxRaise - state.totalRaised;
        }

        // ---- 4. 抬枪 ----
        // 注意：pitch 越小看向越上（-90 = 正上方），所以后坐力是 pitch 减去角度
        float newPitch = realPitch - (float) applied;
        if (newPitch < -90.0F) {
            // 已经顶到正上方了，把实际抬高量按真实差值算，避免恢复时过冲
            applied = realPitch - (-90.0F);
            newPitch = -90.0F;
        }
        if (applied <= 0.0D) {
            return;
        }

        // 累加待恢复量与累计抬升量
        // 注意 Math.min(float, double) 会把参数提升为 double，返回 double，
        // 直接赋值回 float 字段会触发窄化转换错误，因此这里显式转回 float。
        state.pendingRecovery += (float) applied;
        state.pendingRecovery = (float) Math.min(state.pendingRecovery,
                plugin.getConfigManager().getRecoilMaxRecovery());
        state.totalRaised += (float) applied;

        // 只改朝向，不碰位置；叠加当前抖动偏移，避免把抖动"抹掉"
        float realYaw = player.getLocation().getYaw() - state.jitterYaw;
        applyRotation(player, state, realYaw, newPitch);
    }

    /**
     * 应用一次"开火镜头抖动"。
     *
     * <p>强度 = {@code camera.fire-shake.intensity} × 枪械的 shake-multiplier，
     * 因此狙击枪开火时镜头晃得比手枪明显。与后坐力相互独立：
     * 即使把 {@code recoil.enabled} 关掉，抖动依然生效（反之亦然）。</p>
     *
     * @param player 开枪的玩家
     * @param gun    枪械属性
     */
    public void applyFireShake(Player player, Gun gun) {
        if (player == null || gun == null || !player.isOnline()) {
            return;
        }
        ConfigManager config = plugin.getConfigManager();
        if (!config.isFireShakeEnabled()) {
            return;
        }
        double intensity = config.getFireShakeIntensity() * gun.getShakeMultiplier();
        applyCameraShake(player, intensity,
                config.getFireShakeDurationTicks(),
                config.getFireShakeDecayPerTick(),
                config.getFireShakeYawRatio(),
                config.getFireShakePitchUpRatio());
    }

    /**
     * 应用一次"受击屏幕反馈"（抖动 + 音效）。
     *
     * <p>由 {@link com.yourname.gunsystem.task.FireTask} 在确认子弹真的
     * 打掉了目标血量之后调用，避免"被无敌帧挡下也算受击"的误反馈。</p>
     *
     * @param player 被命中的玩家
     */
    public void applyHitFeedback(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        ConfigManager config = plugin.getConfigManager();
        if (!config.isHitFeedbackEnabled()) {
            return;
        }

        applyCameraShake(player, config.getHitFeedbackIntensity(),
                config.getHitFeedbackDurationTicks(),
                config.getHitFeedbackDecayPerTick(),
                config.getHitFeedbackYawRatio(),
                config.getHitFeedbackPitchUpRatio());

        // 受击音效（配置写错时静默跳过）
        Sound sound = plugin.resolveSound(config.getHitFeedbackSound());
        if (sound != null) {
            player.playSound(player.getLocation(), sound,
                    config.getHitFeedbackVolume(), config.getHitFeedbackPitch());
        }
    }

    /**
     * 通用镜头抖动入口。
     *
     * <p>多次调用会叠加（取更大的强度、更长的持续时间），这样连射时抖动
     * 会连续刷新而不会互相打断。</p>
     *
     * @param player       目标玩家
     * @param intensity    强度（度）
     * @param durationTicks 持续 tick 数
     * @param decayPerTick 每 tick 衰减的强度
     * @param yawRatio     偏航（左右）分量占比 0~1
     * @param pitchUpRatio 向上分量占比 0~1
     */
    public void applyCameraShake(Player player, double intensity, int durationTicks,
                                 double decayPerTick, double yawRatio, double pitchUpRatio) {
        if (player == null || !player.isOnline() || intensity <= 0.0D || durationTicks <= 0) {
            return;
        }
        RecoilState state = states.computeIfAbsent(player.getUniqueId(), k -> new RecoilState());

        // 取较大值：连射时后一发不会削弱前一发造成的抖动
        state.jitterIntensity = Math.max(state.jitterIntensity, (float) intensity);
        state.jitterTicks = Math.max(state.jitterTicks, durationTicks);
        state.jitterDecay = (float) Math.max(0.0D, decayPerTick);
        state.jitterYawRatio = (float) Math.max(0.0D, Math.min(1.0D, yawRatio));
        state.jitterPitchUpRatio = (float) Math.max(0.0D, Math.min(1.0D, pitchUpRatio));
    }

    // -----------------------------------------------------------------
    // 每 tick 自动压枪 + 抖动
    // -----------------------------------------------------------------

    /**
     * 遍历所有有后坐力待恢复 / 抖动待衰减的玩家，更新他们的视角。
     *
     * <p>处理顺序（很重要）：</p>
     * <ol>
     *   <li>从当前角度里扣掉上一 tick 写入的抖动偏移，得到<b>真实角度</b></li>
     *   <li>在真实角度上做后坐力恢复，得到目标真实角度</li>
     *   <li>掷出这一 tick 的新抖动偏移（或让旧偏移衰减）</li>
     *   <li>把「目标真实角度 + 新抖动偏移」写回客户端</li>
     * </ol>
     */
    private void tickAll() {
        if (states.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        long resetMillis = plugin.getConfigManager().getRecoilResetMillis();
        float recoveryPerTick = (float) plugin.getConfigManager().getRecoilRecoveryPerTick();
        float recoveryPercent = (float) plugin.getConfigManager().getRecoilRecoveryPercent();

        for (Map.Entry<UUID, RecoilState> entry : states.entrySet()) {
            Player player = plugin.getServer().getPlayer(entry.getKey());
            RecoilState state = entry.getValue();

            if (player == null || !player.isOnline()) {
                // 玩家不在线，直接清掉，避免内存泄漏
                states.remove(entry.getKey());
                continue;
            }

            // ---- 连发计数重置 ----
            // 停火超过 resetMillis 后，认为这一轮连射结束，累积清零
            if (resetMillis > 0 && (now - state.lastShotTime) > resetMillis) {
                if (state.consecutiveShots != 0 && state.pendingRecovery <= 0.0F) {
                    state.consecutiveShots = 0;
                }
            }

            // ---- 1. 还原出真实角度（扣掉上一 tick 的抖动偏移）----
            float currentPitch = player.getLocation().getPitch();
            float currentYaw = player.getLocation().getYaw();
            float realPitch = currentPitch - state.jitterPitch;
            float realYaw = currentYaw - state.jitterYaw;

            boolean hasRecoil = state.pendingRecovery > 0.0F;
            boolean hasJitter = state.jitterTicks > 0
                    || state.jitterYaw != 0.0F || state.jitterPitch != 0.0F;

            // 什么都没有 → 清理状态
            if (!hasRecoil && !hasJitter) {
                if (state.consecutiveShots == 0) {
                    states.remove(entry.getKey());
                }
                continue;
            }

            float targetPitch = realPitch;

            // ---- 2. 后坐力恢复（只在真实角度上计算）----
            if (hasRecoil) {
                // 玩家主动压枪的识别：
                // 如果玩家自己把视角压得比"上次我们设置的角度"更低（更朝下），
                // 说明他在手动压枪，此时立刻清空待恢复量，把控制权交还玩家。
                // 否则插件会一直跟玩家抢视角，手感极差。
                if (realPitch > state.lastAppliedPitch + 0.01F) {
                    state.pendingRecovery = 0.0F;
                    state.anchorPitch = realPitch;
                    state.lastAppliedPitch = realPitch;
                } else {
                    // 用"比例 + 固定速度"两者取较大值：
                    //   - 比例项保证恢复速度能跟上连射速度（否则连射会一路把视角顶到天上）
                    //   - 固定速度项保证剩余量很小时也能干脆地收尾
                    float proportionalStep = state.pendingRecovery * recoveryPercent;
                    float step = Math.max(recoveryPerTick, proportionalStep);
                    step = Math.min(step, state.pendingRecovery);

                    targetPitch = realPitch + step;

                    // 不要压过头：最多压回锚定角度
                    if (targetPitch > state.anchorPitch) {
                        targetPitch = state.anchorPitch;
                        state.pendingRecovery = 0.0F;
                    } else {
                        state.pendingRecovery -= step;
                    }
                }
            }

            // ---- 3. 掷出新的抖动偏移 ----
            updateJitter(state);

            // 夹紧到合法范围（在叠加抖动之前夹紧真实角度）
            if (targetPitch > 90.0F) {
                targetPitch = 90.0F;
            }
            if (targetPitch < -90.0F) {
                targetPitch = -90.0F;
            }

            // ---- 4. 写回：真实角度 + 抖动偏移 ----
            applyRotation(player, state, realYaw, targetPitch);
        }
    }

    /**
     * 更新一个玩家的抖动偏移。
     *
     * <p>抖动还"活着"时（{@code jitterTicks > 0}）每 tick 重新掷一个随机偏移，
     * 形成真正的"晃动"；抖动结束后把偏移平滑收缩到 0，避免视角突然跳回去。</p>
     *
     * @param state 玩家状态
     */
    private void updateJitter(RecoilState state) {
        if (state.jitterTicks > 0) {
            state.jitterTicks--;

            double amplitude = state.jitterIntensity;
            ThreadLocalRandom random = ThreadLocalRandom.current();

            // 偏航：左右对称的随机偏移
            state.jitterYaw = (float) ((random.nextDouble() * 2.0D - 1.0D)
                    * amplitude * state.jitterYawRatio);
            // 俯仰：只向上（pitch 减小 = 看向更上方），模拟枪口上跳 / 受击后仰
            state.jitterPitch = (float) (-random.nextDouble()
                    * amplitude * state.jitterPitchUpRatio);

            // 强度按配置衰减，让抖动越来越小
            state.jitterIntensity = Math.max(0.0F, state.jitterIntensity - state.jitterDecay);
            return;
        }

        // 抖动结束：平滑收缩回 0
        state.jitterYaw = shrink(state.jitterYaw);
        state.jitterPitch = shrink(state.jitterPitch);
        if (state.jitterYaw == 0.0F && state.jitterPitch == 0.0F) {
            state.jitterIntensity = 0.0F;
        }
    }

    /**
     * 把抖动偏移按比例收缩，小于阈值时直接归零。
     *
     * @param value 当前偏移
     * @return 收缩后的偏移
     */
    private static float shrink(float value) {
        float next = value * 0.6F;
        return Math.abs(next) < 0.02F ? 0.0F : next;
    }

    /**
     * 写入视角：真实角度 + 当前抖动偏移。
     *
     * <p>同时把<b>未叠加抖动</b>的真实角度记录到 {@code lastAppliedPitch}，
     * 这样下一 tick 的"玩家主动压枪"检测才有正确的比较基准。</p>
     *
     * @param player 玩家
     * @param state  玩家状态
     * @param realYaw   真实偏航角
     * @param realPitch 真实俯仰角
     */
    private void applyRotation(Player player, RecoilState state, float realYaw, float realPitch) {
        player.setRotation(realYaw + state.jitterYaw, realPitch + state.jitterPitch);
        state.lastAppliedPitch = realPitch;
    }

    // -----------------------------------------------------------------
    // 状态清理
    // -----------------------------------------------------------------

    /**
     * 清理某个玩家的后坐力状态。
     *
     * <p>玩家退出或跨世界传送时调用，避免内存泄漏与状态错乱。
     * 注意清理前要先把抖动偏移从视角里扣掉，否则玩家会带着一个偏移继续游戏。</p>
     *
     * @param player 玩家
     */
    public void clearPlayer(Player player) {
        if (player == null) {
            return;
        }
        RecoilState state = states.remove(player.getUniqueId());
        if (state != null && player.isOnline()
                && (state.jitterYaw != 0.0F || state.jitterPitch != 0.0F)) {
            // 还原真实视角
            player.setRotation(player.getLocation().getYaw() - state.jitterYaw,
                    player.getLocation().getPitch() - state.jitterPitch);
        }
    }

    /**
     * 清理全部状态（插件禁用 / 重载时调用）。
     */
    public void clearAll() {
        for (Map.Entry<UUID, RecoilState> entry : states.entrySet()) {
            Player player = plugin.getServer().getPlayer(entry.getKey());
            RecoilState state = entry.getValue();
            if (player != null && player.isOnline()
                    && (state.jitterYaw != 0.0F || state.jitterPitch != 0.0F)) {
                player.setRotation(player.getLocation().getYaw() - state.jitterYaw,
                        player.getLocation().getPitch() - state.jitterPitch);
            }
        }
        states.clear();
    }

    /** @return 当前有后坐力状态的玩家数量（调试用）。 */
    public int getTrackedCount() {
        return states.size();
    }

    // -----------------------------------------------------------------
    // 内部类：单个玩家的后坐力 / 抖动状态
    // -----------------------------------------------------------------

    /**
     * 一个玩家的后坐力与镜头抖动状态。
     */
    private static class RecoilState {

        /** 本轮连射已开火次数（用于计算累积加成）。 */
        int consecutiveShots;

        /** 上次开火时间戳（毫秒），用于判断连射是否中断。 */
        long lastShotTime;

        /** 还需要"压回去"的角度总量。 */
        float pendingRecovery;

        /**
         * 恢复锚点：玩家开火前的俯仰角。
         * 自动压枪最多恢复到这个角度，不会把玩家主动压的枪顶回去。
         */
        float anchorPitch;

        /**
         * 上一次由本插件设置的<b>真实</b>俯仰角（不含抖动偏移）。
         *
         * <p>用来区分"视角变化是插件造成的"还是"玩家自己动鼠标造成的"：
         * 如果当前真实角度比这个值更朝下，说明玩家在主动压枪。</p>
         */
        float lastAppliedPitch;

        /**
         * 本轮连射中视角相对锚点被顶高的累计角度。
         *
         * <p>用于限制"连射时视角最多被顶高多少度"，防止长时间扫射后
         * 玩家被强行抬头看天。</p>
         */
        float totalRaised;

        // ---- 镜头抖动 ----

        /** 当前这一 tick 叠加的偏航偏移（度）。 */
        float jitterYaw;

        /** 当前这一 tick 叠加的俯仰偏移（度，负值 = 向上）。 */
        float jitterPitch;

        /** 剩余抖动 tick 数；归零后偏移开始平滑收缩。 */
        int jitterTicks;

        /** 当前抖动强度（度），每 tick 按 jitterDecay 递减。 */
        float jitterIntensity;

        /** 每 tick 衰减的强度。 */
        float jitterDecay;

        /** 偏航分量占比。 */
        float jitterYawRatio;

        /** 向上分量占比。 */
        float jitterPitchUpRatio;
    }
}
