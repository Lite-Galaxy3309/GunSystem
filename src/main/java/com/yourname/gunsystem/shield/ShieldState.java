package com.yourname.gunsystem.shield;

/**
 * 战术盾牌的使用状态。
 *
 * <p>用<b>左键</b>在三个状态之间循环切换：</p>
 * <pre>
 *   收盾(LOWERED) → 举盾(RAISED) → 架盾(DEPLOYED) → 收盾(LOWERED) → ...
 * </pre>
 *
 * <p>三个状态的差异：</p>
 * <table border="1">
 *   <caption>状态对比</caption>
 *   <tr><th>状态</th><th>正面减伤</th><th>移动</th><th>可否射击</th><th>可否盾击</th></tr>
 *   <tr><td>收盾</td><td>无</td><td>正常</td><td>可以</td><td>否</td></tr>
 *   <tr><td>举盾</td><td>较高</td><td>变慢</td><td>可以</td><td>可以</td></tr>
 *   <tr><td>架盾</td><td>接近免疫</td><td>不能移动</td><td>默认不可以</td><td>否</td></tr>
 * </table>
 *
 * <p>具体数值全部来自 config.yml 的 {@code shield} 段，本枚举只负责
 * "身份"与配置键名。</p>
 */
public enum ShieldState {

    /**
     * 收盾：盾牌挂在副手但不生效。
     *
     * <p>没有减伤，移动速度正常，可以正常射击。</p>
     */
    LOWERED("lowered", "&7已收盾"),

    /**
     * 举盾：可以边打边防的机动状态。
     *
     * <p>提供正面扇形减伤、移速下降、后坐力降低，并允许盾击。
     * 这是"持盾射击"对应的状态。</p>
     */
    RAISED("raised", "&b举盾中"),

    /**
     * 架盾：把盾牌架在地上，正面几乎免疫伤害，但完全无法移动。
     *
     * <p>默认同时禁止射击——这是它的代价。可以随时用左键收回。</p>
     */
    DEPLOYED("deployed", "&6&l已架盾");

    /** config.yml 中的键名（用于调试输出与占位符）。 */
    private final String configKey;

    /** 进入该状态时 ActionBar 显示的提示（带 &amp; 颜色代码）。 */
    private final String displayText;

    ShieldState(String configKey, String displayText) {
        this.configKey = configKey;
        this.displayText = displayText;
    }

    /** @return 配置键名，如 "raised"。 */
    public String getConfigKey() {
        return configKey;
    }

    /** @return 提示文本（带颜色代码）。 */
    public String getDisplayText() {
        return displayText;
    }

    /**
     * 按"左键循环"的顺序返回下一个状态。
     *
     * <p>顺序为 收盾 → 举盾 → 架盾 → 收盾。</p>
     *
     * @return 下一个状态
     */
    public ShieldState next() {
        switch (this) {
            case LOWERED:
                return RAISED;
            case RAISED:
                return DEPLOYED;
            case DEPLOYED:
            default:
                return LOWERED;
        }
    }

    /** @return 是否处于提供减伤的状态（举盾或架盾）。 */
    public boolean isGuarding() {
        return this != LOWERED;
    }
}
