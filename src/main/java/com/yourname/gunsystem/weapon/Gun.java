package com.yourname.gunsystem.weapon;

import com.yourname.gunsystem.bullet.BulletType;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 枪械数据类（不可变对象）。
 *
 * <p>一个 {@code Gun} 实例代表"某一种枪的全部属性"，由
 * {@link com.yourname.gunsystem.config.ConfigManager} 从 config.yml 解析产生，
 * 由 {@link GunManager} 持有。
 *
 * <p>之所以把它和 {@link GunType} 分开：枚举负责名称/身份，
 * 本类负责可配置的数值，这样 /gun reload 时可以整体替换属性而不必改动枚举。
 */
public class Gun {

    /** 枪械类型。 */
    private final GunType type;

    /** 显示名称（带颜色代码）。 */
    private final String displayName;

    /** CustomModelData，用于区分不同枪械的外观。 */
    private final int customModelData;

    /** 基础伤害（最终伤害 = (基础伤害 + 子弹加成) × 距离衰减 × 穿透衰减）。 */
    private final double damage;

    /** 射速（发/秒）。 */
    private final double fireRate;

    /** 弹匣容量。 */
    private final int magazineSize;

    /** 可穿透的敌人数（0 = 不穿透）。 */
    private final int penetration;

    /** 最大射程（格）。射线超过这个距离就停止。 */
    private final double range;

    /** 换弹时间（秒）。 */
    private final double reloadTime;

    /** 距离衰减起始距离（格）；在此距离内为满伤害。 */
    private final double falloffStart;

    /** 超过 falloffStart 后，每格的伤害衰减比例（0.05 = 每格 -5%）。 */
    private final double falloffPerBlock;

    /** 伤害衰减的下限系数，保证远距离仍有最低伤害。 */
    private final double falloffMinMultiplier;

    /** 后坐力：开火后视角上抬的角度（度）。 */
    private final double recoil;

    /** 每穿透一个敌人，伤害衰减的比例（0.2 = 20%）。 */
    private final double penetrationDamageLoss;

    /**
     * 瞄准变焦倍率（1.0 = 不变焦，4.0 = 四倍镜）。
     *
     * <p>需要服务器安装 ProtocolLib 才能真正拉近视野；没有 ProtocolLib 时
     * 该项被静默忽略，瞄准仍然保留缓慢/减后坐力/加射程的效果。</p>
     */
    private final double zoom;

    /**
     * 开火镜头抖动倍率（乘以 config 的 camera.fire-shake.intensity）。
     *
     * <p>用于区分轻重武器：狙击枪开火时镜头晃得比手枪厉害。</p>
     */
    private final double shakeMultiplier;

    /** 使用的子弹类型；为 null 表示用原版物品当弹药（见 {@link #ammoItem}）。 */
    private final BulletType bulletType;

    /**
     * 用原版物品当弹药时的物品材质（如 TNT）；为 null 表示使用
     * {@link #bulletType} 对应的自定义子弹。
     *
     * <p>与自定义子弹的区别：原版物品<b>不带任何 PDC / CustomModelData</b>，
     * 因此可以和普通 TNT 正常堆叠、混用。</p>
     */
    private final Material ammoItem;

    /**
     * 是否发射"爆炸投射物"而不是瞬时射线。
     *
     * <p>为 true 时开火会生成一枚真正的 TNT 实体飞出去，命中方块或引信耗尽后爆炸。
     * 此时 {@link #damage} 不参与伤害计算（伤害由爆炸决定）。</p>
     */
    private final boolean explosive;

    /** 物品材质。 */
    private final Material material;

    /** 音效配置。 */
    private final Sounds sounds;

    /** 额外的 Lore 行（在自动生成属性 Lore 之后追加）。 */
    private final List<String> extraLore;

    /**
     * 完整构造器。
     *
     * <p>参数较多，但都是不可变字段；实际调用方是 ConfigManager，
     * 其它代码通过 {@link GunManager#getGun(GunType)} 获取实例。
     */
    public Gun(GunType type, String displayName, int customModelData, double damage,
               double fireRate, int magazineSize, int penetration, double range,
               double reloadTime, double falloffStart, double falloffPerBlock,
               double falloffMinMultiplier, double recoil, double penetrationDamageLoss,
               double zoom, double shakeMultiplier,
               BulletType bulletType, Material ammoItem, boolean explosive,
               Material material, Sounds sounds, List<String> extraLore) {
        this.type = type;
        this.displayName = displayName;
        this.customModelData = customModelData;
        this.damage = damage;
        this.fireRate = fireRate;
        this.magazineSize = magazineSize;
        this.penetration = penetration;
        this.range = range;
        this.reloadTime = reloadTime;
        this.falloffStart = falloffStart;
        this.falloffPerBlock = falloffPerBlock;
        this.falloffMinMultiplier = falloffMinMultiplier;
        this.recoil = recoil;
        this.penetrationDamageLoss = penetrationDamageLoss;
        this.zoom = zoom;
        this.shakeMultiplier = shakeMultiplier;
        this.bulletType = bulletType;
        this.ammoItem = ammoItem;
        this.explosive = explosive;
        this.material = material;
        this.sounds = sounds == null ? Sounds.defaults() : sounds;
        this.extraLore = extraLore == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(extraLore));
    }

    // -----------------------------------------------------------------
    // 计算逻辑
    // -----------------------------------------------------------------

    /**
     * 计算两次开火之间的冷却时间（毫秒）。
     *
     * <p>射速单位是"发/秒"：射速 4/s → 1000/4 = 250ms；射速 8/s → 125ms；
     * 射速 1/s → 1000ms。
     *
     * @return 冷却毫秒数，最少 1ms
     */
    public long getFireCooldownMillis() {
        if (fireRate <= 0.0D) {
            return 1000L;
        }
        return Math.max(1L, Math.round(1000.0D / fireRate));
    }

    /**
     * 计算换弹时间对应的 tick 数（1 秒 = 20 tick）。
     *
     * @return 换弹所需 tick，最少 1 tick
     */
    public long getReloadTicks() {
        return Math.max(1L, Math.round(reloadTime * 20.0D));
    }

    /**
     * 计算距离衰减系数。
     *
     * <p>规则（来自需求）：
     * <ul>
     *   <li>手枪：15 格内满伤害，超过后每格 -5%</li>
     *   <li>步枪：25 格内满伤害，超过后每格 -3%</li>
     *   <li>狙击枪：80 格内满伤害，超过后每格 -1%</li>
     * </ul>
     * 公式：{@code 系数 = 1 - (距离 - falloffStart) × falloffPerBlock}，
     * 并限制在 [falloffMinMultiplier, 1.0] 之间。
     *
     * @param distance 命中距离（格）
     * @return 衰减系数，范围 {@code [falloffMinMultiplier, 1.0]}
     */
    public double getFalloffMultiplier(double distance) {
        if (distance <= falloffStart) {
            return 1.0D;
        }
        double excess = distance - falloffStart;
        double multiplier = 1.0D - (excess * falloffPerBlock);
        if (multiplier < falloffMinMultiplier) {
            multiplier = falloffMinMultiplier;
        }
        if (multiplier > 1.0D) {
            multiplier = 1.0D;
        }
        return multiplier;
    }

    /**
     * 计算第 N 个命中目标的穿透衰减系数。
     *
     * <p>第一个命中目标（index = 0）不衰减，返回 1.0；
     * 每往后一个目标衰减 {@code penetrationDamageLoss}（默认 20%）。
     * 例如默认值下：1.0 → 0.8 → 0.64 → 0.512。
     *
     * @param index 命中序号，从 0 开始
     * @return 穿透衰减系数
     */
    public double getPenetrationMultiplier(int index) {
        if (index <= 0) {
            return 1.0D;
        }
        return Math.pow(1.0D - penetrationDamageLoss, index);
    }

    /**
     * 计算最终伤害。
     *
     * <p>公式：{@code (基础伤害 + 子弹加成) × 距离衰减 × 穿透衰减}。
     * 结果至少为 1.0，避免高衰减下出现 0 伤害的无效命中。
     *
     * @param bulletBonus      子弹伤害加成
     * @param distance         命中距离（格）
     * @param hitIndex         命中序号（穿透时递增，从 0 开始）
     * @return 最终伤害值
     */
    public double calculateDamage(double bulletBonus, double distance, int hitIndex) {
        double base = damage + bulletBonus;
        double result = base * getFalloffMultiplier(distance) * getPenetrationMultiplier(hitIndex);
        return Math.max(1.0D, result);
    }

    /**
     * 生成物品 Lore（包含伤害、射速、弹匣等属性）。
     *
     * @param bulletName 对应子弹的显示名称（已带颜色代码），用于展示"使用弹药"
     * @return Lore 行列表
     */
    public List<String> buildLore(String bulletName) {
        List<String> lore = new ArrayList<>();
        lore.add("&8&m----------------");
        // 爆炸投射物的伤害来自爆炸本身，武器自己的 damage 不参与计算，
        // 显示成数字会误导玩家
        lore.add(explosive
                ? "&7伤害: &c爆炸（威力见 explosive.power）"
                : "&7伤害: &c" + trimNumber(damage));
        lore.add("&7射速: &e" + trimNumber(fireRate) + " &7发/秒");
        lore.add("&7弹匣容量: &b" + magazineSize + " &7发");
        lore.add("&7穿透: &d" + (penetration <= 0 ? "无" : penetration + " 个敌人"));
        lore.add("&7射程: &a" + trimNumber(range) + " &7格");
        lore.add("&7换弹时间: &6" + trimNumber(reloadTime) + " &7秒");
        lore.add("&7后坐力: &f" + getRecoilDescription());
        lore.add("&7瞄准变焦: &f" + getZoomDescription());
        lore.add("&8&m----------------");
        lore.add("&7弹药: &f" + (bulletName == null ? "未知" : bulletName));
        if (explosive) {
            lore.add("&7开火 &8» &c发射 TNT，命中或引信耗尽后爆炸");
        }
        lore.add("&7右键 &8» &f开火");
        lore.add("&7潜行+右键 / F &8» &f换弹");
        lore.add("&8&m----------------");
        lore.addAll(extraLore);
        return lore;
    }

    /**
     * 根据变焦倍率返回描述文字。
     *
     * @return 变焦描述，如 "1.5x"；1.0 时返回 "无"
     */
    public String getZoomDescription() {
        if (zoom <= 1.0D) {
            return "无";
        }
        return trimNumber(round2(zoom)) + "x";
    }

    /**
     * 根据后坐力数值返回"小 / 中 / 大"的描述文字。
     *
     * @return 后坐力描述
     */
    public String getRecoilDescription() {
        if (recoil <= 3.0D) {
            return "小";
        }
        if (recoil <= 5.0D) {
            return "中";
        }
        return "大";
    }

    /**
     * 把 double 格式化得更干净：整数不显示小数点（8.0 → "8"，1.5 → "1.5"）。
     *
     * @param value 数值
     * @return 格式化后的字符串
     */
    private static String trimNumber(double value) {
        if (value == Math.floor(value) && !Double.isInfinite(value)) {
            return String.valueOf((long) value);
        }
        return String.valueOf(round2(value));
    }

    /**
     * 把数值保留两位小数，避免换弹时间出现 2.7499999999 这种浮点噪声。
     *
     * @param value 原始数值
     * @return 四舍五入到两位小数后的值
     */
    private static double round2(double value) {
        return Math.round(value * 100.0D) / 100.0D;
    }

    // -----------------------------------------------------------------
    // Getter
    // -----------------------------------------------------------------

    public GunType getType() {
        return type;
    }

    public String getDisplayName() {
        return displayName;
    }

    public int getCustomModelData() {
        return customModelData;
    }

    public double getDamage() {
        return damage;
    }

    public double getFireRate() {
        return fireRate;
    }

    public int getMagazineSize() {
        return magazineSize;
    }

    public int getPenetration() {
        return penetration;
    }

    public double getRange() {
        return range;
    }

    public double getReloadTime() {
        return reloadTime;
    }

    public double getFalloffStart() {
        return falloffStart;
    }

    public double getFalloffPerBlock() {
        return falloffPerBlock;
    }

    public double getFalloffMinMultiplier() {
        return falloffMinMultiplier;
    }

    public double getRecoil() {
        return recoil;
    }

    public double getPenetrationDamageLoss() {
        return penetrationDamageLoss;
    }

    /** @return 瞄准变焦倍率（1.0 = 不变焦）。 */
    public double getZoom() {
        return zoom;
    }

    /** @return 开火镜头抖动倍率。 */
    public double getShakeMultiplier() {
        return shakeMultiplier;
    }

    public BulletType getBulletType() {
        return bulletType;
    }

    /**
     * 取"用原版物品当弹药"时的物品材质。
     *
     * @return 材质；使用自定义子弹时返回 null
     */
    public Material getAmmoItem() {
        return ammoItem;
    }

    /** @return 是否使用原版物品当弹药（而不是自定义子弹）。 */
    public boolean usesVanillaAmmo() {
        return ammoItem != null;
    }

    /** @return 是否发射爆炸投射物（TNT）。 */
    public boolean isExplosive() {
        return explosive;
    }

    public Material getMaterial() {
        return material;
    }

    public Sounds getSounds() {
        return sounds;
    }

    public List<String> getExtraLore() {
        return extraLore;
    }

    // -----------------------------------------------------------------
    // 内部类：音效配置
    // -----------------------------------------------------------------

    /**
     * 一把枪的整套音效配置（名称字符串，运行时解析成 {@code org.bukkit.Sound}）。
     *
     * <p>存字符串而不是直接存 {@code Sound} 枚举，是为了让 config.yml 里
     * 写错音效名时不会导致插件崩溃——解析失败时会回退到默认音效。
     */
    public static class Sounds {

        private final String shoot;
        private final String empty;
        private final String reload;
        private final String hitEntity;
        private final String hitBlock;

        public Sounds(String shoot, String empty, String reload, String hitEntity, String hitBlock) {
            this.shoot = shoot;
            this.empty = empty;
            this.reload = reload;
            this.hitEntity = hitEntity;
            this.hitBlock = hitBlock;
        }

        /**
         * 兜底默认音效（当配置缺失时使用）。
         *
         * @return 默认音效配置
         */
        public static Sounds defaults() {
            return new Sounds("ITEM_CROSSBOW_SHOOT", "BLOCK_LEVER_CLICK",
                    "ITEM_ARMOR_EQUIP_IRON", "ENTITY_ARROW_HIT", "BLOCK_STONE_BREAK");
        }

        public String getShoot() {
            return shoot;
        }

        public String getEmpty() {
            return empty;
        }

        public String getReload() {
            return reload;
        }

        public String getHitEntity() {
            return hitEntity;
        }

        public String getHitBlock() {
            return hitBlock;
        }
    }
}
