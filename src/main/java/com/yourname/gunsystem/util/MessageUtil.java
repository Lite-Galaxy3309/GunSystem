package com.yourname.gunsystem.util;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.ArrayList;
import java.util.List;

/**
 * 消息与颜色工具类。
 *
 * <p>所有面向玩家的文本都应当经过本类处理，这样 config.yml 里既可以写
 * '&amp;' 也可以写 '§'，两种颜色代码都能正确渲染。
 *
 * <p>内部使用 Paper 1.20.1 内置的 Adventure
 * {@link LegacyComponentSerializer}，而不是已废弃的 {@code ChatColor}，
 * 因此不会有弃用警告。
 */
public final class MessageUtil {

    /** 旧版 '§' 颜色代码序列化器。 */
    private static final LegacyComponentSerializer LEGACY =
            LegacyComponentSerializer.legacySection();

    /** '§' 字符（Minecraft 原生的颜色代码前缀）。 */
    public static final char SECTION = '\u00A7';

    /** 工具类不允许实例化。 */
    private MessageUtil() {
    }

    /**
     * 把 '&amp;' 颜色代码翻译成 Minecraft 原生的 '§' 颜色代码。
     *
     * <p>自己逐字符扫描而不是调用 {@code ChatColor#translateAlternateColorCodes}：
     * 后者在 1.20.1 中已废弃，且这种"仅替换颜色代码"的语义用几行代码就能精确表达。
     * 只有在 '&amp;' 后面跟着合法的颜色/格式字符时才会替换，避免误伤
     * "A&amp;B" 这类正常文本。
     *
     * @param text 原始文本，可以为 null
     * @return 翻译后的文本；输入为 null 时返回空字符串
     */
    public static String color(String text) {
        if (text == null) {
            return "";
        }
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length - 1; i++) {
            if (chars[i] == '&' && isColorCode(chars[i + 1])) {
                chars[i] = SECTION;
                chars[i + 1] = Character.toLowerCase(chars[i + 1]);
            }
        }
        return new String(chars);
    }

    /**
     * 判断某个字符是否是合法的颜色 / 格式代码。
     *
     * @param c 待判断字符
     * @return 是颜色代码返回 true
     */
    private static boolean isColorCode(char c) {
        char lower = Character.toLowerCase(c);
        return (lower >= '0' && lower <= '9')
                || (lower >= 'a' && lower <= 'f')
                || lower == 'k' || lower == 'l' || lower == 'm'
                || lower == 'n' || lower == 'o' || lower == 'r'
                || lower == 'x'; // 'x' 用于 &#RRGGBB 十六进制写法
    }

    /**
     * 去掉文本中的所有颜色代码，得到纯文本。
     * 主要用于日志输出和比较。
     *
     * @param text 原始文本
     * @return 不含颜色代码的文本
     */
    public static String stripColor(String text) {
        if (text == null) {
            return "";
        }
        // 用 Adventure 的反序列化 → 纯文本序列化，得到去掉颜色代码的结果
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                .plainText()
                .serialize(LEGACY.deserialize(color(text)));
    }

    /**
     * 批量翻译一组文本的颜色代码。
     *
     * @param lines 原始文本列表，可以为 null
     * @return 翻译后的新列表（永远不为 null）
     */
    public static List<String> color(List<String> lines) {
        List<String> result = new ArrayList<>();
        if (lines == null) {
            return result;
        }
        for (String line : lines) {
            result.add(color(line));
        }
        return result;
    }

    /**
     * 把 '&amp;' 代码翻译成 '§' 并转换成小写，用于做不区分颜色代码的比较。
     *
     * @param text 原始文本
     * @return 小写且带原生颜色代码的文本
     */
    public static String colorLower(String text) {
        return color(text).toLowerCase();
    }

    /**
     * 生成一条换弹进度条，例如 {@code [|||||||             ]}。
     *
     * @param progress  进度，0.0 ~ 1.0（超出范围会被裁剪）
     * @param length    进度条总长度（字符数）
     * @param symbol    填充字符
     * @param fillColor 填充部分的颜色代码（如 "&amp;a"）
     * @param emptyColor 空白部分的颜色代码（如 "&amp;8"）
     * @return 带颜色的进度条字符串
     */
    public static String progressBar(double progress, int length,
                                     String symbol, String fillColor, String emptyColor) {
        if (length <= 0) {
            length = 1;
        }
        double clamped = Math.max(0.0D, Math.min(1.0D, progress));
        int filled = (int) Math.round(clamped * length);
        if (filled > length) {
            filled = length;
        }
        String ch = (symbol == null || symbol.isEmpty()) ? "|" : symbol;

        StringBuilder builder = new StringBuilder();
        builder.append(color(fillColor));
        for (int i = 0; i < filled; i++) {
            builder.append(ch);
        }
        builder.append(color(emptyColor));
        for (int i = filled; i < length; i++) {
            builder.append(ch);
        }
        return builder.toString();
    }

    /**
     * 替换消息里的占位符，例如 {@code %player%}。
     *
     * <p>用法：{@code MessageUtil.replace(msg, "%player%", name, "%amount%", "5")}，
     * 参数必须成对出现，多余的键会被忽略。
     *
     * @param message    原始消息
     * @param replacements 键值对（键, 值, 键, 值 ...）
     * @return 替换后的消息
     */
    public static String replace(String message, String... replacements) {
        if (message == null) {
            return "";
        }
        String result = message;
        if (replacements == null) {
            return result;
        }
        for (int i = 0; i + 1 < replacements.length; i += 2) {
            String key = replacements[i];
            String value = replacements[i + 1];
            if (key != null) {
                result = result.replace(key, value == null ? "" : value);
            }
        }
        return result;
    }
}
