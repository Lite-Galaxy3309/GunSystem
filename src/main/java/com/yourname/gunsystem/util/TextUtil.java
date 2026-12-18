package com.yourname.gunsystem.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.ArrayList;
import java.util.List;

/**
 * Adventure 文本工具类。
 *
 * <p>Paper 1.20.1 内置 Adventure API。相比已废弃的 {@code ChatColor} +
 * {@code ItemMeta#setDisplayName(String)} + {@code Player#sendActionBar(String)}
 * 组合，Adventure 的方式：
 * <ul>
 *   <li>没有弃用警告，是 1.20.1 的推荐写法</li>
 *   <li>对现代客户端（1.16+）的十六进制颜色支持更好</li>
 *   <li>自动处理旧版 '§' 与 '&amp;' 颜色代码的转换</li>
 * </ul>
 *
 * <p>本类统一负责 "配置里的字符串 → Component" 的转换，
 * 让其它类不必关心具体使用哪套序列化器。
 */
public final class TextUtil {

    /**
     * 旧版颜色代码（'§' / '&amp;'）到 Component 的序列化器。
     *
     * <p>使用 {@code SECTION} 字符：{@link MessageUtil#color(String)} 已经把
     * '&amp;' 翻译成 '§'，所以这里只需要处理 '§' 即可。
     */
    private static final LegacyComponentSerializer LEGACY =
            LegacyComponentSerializer.legacySection();

    /** 工具类不允许实例化。 */
    private TextUtil() {
    }

    /**
     * 把带颜色代码的文本转成 {@link Component}。
     *
     * @param legacyText 带 '&amp;' 或 '§' 颜色代码的文本
     * @return Component；输入为 null 时返回空组件
     */
    public static Component toComponent(String legacyText) {
        if (legacyText == null || legacyText.isEmpty()) {
            return Component.empty();
        }
        return LEGACY.deserialize(MessageUtil.color(legacyText));
    }

    /**
     * 把一组带颜色代码的文本转成 Component 列表。
     *
     * @param legacyLines 文本列表
     * @return Component 列表（永远不为 null）
     */
    public static List<Component> toComponents(List<String> legacyLines) {
        List<Component> components = new ArrayList<>();
        if (legacyLines == null) {
            return components;
        }
        for (String line : legacyLines) {
            components.add(toComponent(line));
        }
        return components;
    }

    /**
     * 把带颜色代码的文本转成带前缀的 Component（用于聊天消息）。
     *
     * @param prefix     已翻译颜色的前缀
     * @param legacyText 带颜色代码的消息正文
     * @return 前缀 + 正文的组件
     */
    public static Component withPrefix(String prefix, String legacyText) {
        return Component.text(prefix == null ? "" : prefix).append(toComponent(legacyText));
    }

    /**
     * 把带颜色代码的文本直接转成 MiniMessage 兼容字符串。
     *
     * <p>目前仅作为扩展入口保留：如果将来想切换到 MiniMessage 语法，
     * 只需要改这一个方法。当前实现保持旧版颜色代码行为不变。
     *
     * @param legacyText 带颜色代码的文本
     * @return 转换后的字符串
     */
    public static String toMiniMessage(String legacyText) {
        // MiniMessage 只用于静态导入占位，保证依赖被正确解析
        MiniMessage miniMessage = MiniMessage.miniMessage();
        return miniMessage.serialize(toComponent(legacyText));
    }
}
