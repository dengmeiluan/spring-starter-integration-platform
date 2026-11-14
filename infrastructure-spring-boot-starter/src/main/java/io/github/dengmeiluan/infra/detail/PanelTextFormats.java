package io.github.dengmeiluan.infra.detail;

import java.util.Locale;

/**
 * 面板值格式化单一炮位（2026-09-04 元信息产品化）：字节数二进制进位、整数千分位。
 * 服务端格式化纪律的公共实现——ES/DB/RocketMQ 等面板一律引用此处，禁止各自再写一份
 * （口径漂移是历史上反复付出过排查成本的老病）。
 */
public final class PanelTextFormats {

    private PanelTextFormats() {
    }

    /** 千分位；非数字返回 null（调用方决定缺省展示）。 */
    public static String formatCount(String raw) {
        if (raw == null || !raw.matches("\\d+")) {
            return null;
        }
        StringBuilder formatted = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            if (i > 0 && (raw.length() - i) % 3 == 0) {
                formatted.append(',');
            }
            formatted.append(raw.charAt(i));
        }
        return formatted.toString();
    }

    /** 字节数二进制进位（B→PiB，1 位小数）；非数字返回 null。 */
    public static String formatBytes(String raw) {
        if (raw == null || !raw.matches("\\d+")) {
            return null;
        }
        return formatBytes(Long.parseLong(raw));
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) {
            return null;
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double value = bytes;
        String[] units = {"KiB", "MiB", "GiB", "TiB", "PiB"};
        int unit = -1;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(Locale.ROOT, "%.1f %s", value, units[unit]);
    }
}
