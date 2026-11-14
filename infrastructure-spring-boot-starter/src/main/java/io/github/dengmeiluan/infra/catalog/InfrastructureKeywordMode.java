package io.github.dengmeiluan.infra.catalog;

import java.util.Locale;

/**
 * 关键字匹配模式（来源「匹配规则」的一条轴）。
 *
 * <p>这是**契约值**：JSON 里以 {@code contains} / {@code glob} / {@code regex} 传输，
 * 控制台按这三个值显示中文。三者的语义差异必须在文档里说清，否则接入方会以为可以随便选：
 *
 * <ul>
 *   <li>{@link #CONTAINS}（默认）：检索词作为**子串**命中关键词字段。中文友好，无需转义。</li>
 *   <li>{@link #GLOB}：检索词按 {@code *} / {@code ?} 通配解释。用户输入里的普通字符仍按字面匹配。</li>
 *   <li>{@link #REGEX}：检索词按正则解释。**能力最强也最危险**——坏正则会让整次检索失败，
 *       所以默认不启用，需要来源显式声明。</li>
 * </ul>
 *
 * <p>之所以单独成枚举而不裸用字符串：这三个值会成为 yml 配置项，拼错必须**启动即报错**，
 * 而不是静默回落到默认值——后者会让接入方以为配置生效了。
 */
public enum InfrastructureKeywordMode {

    CONTAINS("contains"),
    GLOB("glob"),
    REGEX("regex");

    private final String wireName;

    InfrastructureKeywordMode(String wireName) {
        this.wireName = wireName;
    }

    /** 传输/配置里的字面量（小写）。 */
    public String getWireName() {
        return wireName;
    }

    /**
     * 解析配置值。大小写不敏感，但**不认识就抛**——不做静默回落。
     *
     * @throws IllegalArgumentException 值无法识别（Spring 绑定阶段即失败，这是有意的 fail-fast）
     */
    public static InfrastructureKeywordMode fromWire(String value) {
        if (value == null) {
            throw new IllegalArgumentException("keywordMode 不能为空");
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        for (InfrastructureKeywordMode mode : values()) {
            if (mode.wireName.equals(normalized) || mode.name().equalsIgnoreCase(normalized)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("未知的 keywordMode：" + value
                + "（只接受 contains / glob / regex）");
    }
}
