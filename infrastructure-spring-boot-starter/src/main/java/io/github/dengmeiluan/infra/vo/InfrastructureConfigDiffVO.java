package io.github.dengmeiluan.infra.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Value;

import java.util.List;

/**
 * 跨环境配置对比结果。
 *
 * <p><b>最关键的一条语义</b>：{@code paired=false} 表示「这两份配置没能配上对」，
 * 页面与 MCP 都必须把它说成「未配对」，<b>绝不能显示成「无差异」</b>——
 * 后者会让用户以为比对过了、两边一样，而事实是根本没比。
 *
 * <p>{@code pairingRule} 说明配对是怎么达成的：
 * <ul>
 *   <li>{@code EXACT}：Data ID 与分组严格同名</li>
 *   <li>{@code ENVIRONMENT_NORMALIZED}：去掉环境前缀/后缀后同名</li>
 *   <li>{@code MANUAL}：用户手动指认</li>
 * </ul>
 */
@Value
@Builder
public class InfrastructureConfigDiffVO {

    boolean paired;
    String pairingRule;

    String leftNamespaceId;
    String leftEnvironment;
    String leftGroup;
    String leftDataId;

    String rightNamespaceId;
    String rightEnvironment;
    String rightGroup;
    String rightDataId;

    int addedLines;
    int removedLines;
    int changedLines;
    /** 两边内容完全一致；仅在 paired=true 时有意义。 */
    boolean identical;

    /** 任一侧被截断时，对比结果只是「已取到的部分」的对比，界面必须说明。 */
    boolean truncated;

    List<DiffLineVO> lines;

    /**
     * 结构化跨环境 KV 差异（仅 .properties / .yml / .yaml / .json 配置提供；未配对或不可解析格式为 null）。
     * 所有输出值均经脱敏，不会泄露明文凭据；同时在脱敏前基于 SHA-256 比对原文，
     * 避免两侧不同密文因同被打码为 {@code ******} 而被误判为相同。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    KeyDiffVO keyDiff;

    /** 并排展示的一行。left/right 为 null 表示该侧没有这一行。 */
    @Value
    @Builder
    public static class DiffLineVO {
        /** SAME | ADDED | REMOVED | CHANGED */
        String kind;
        int leftNumber;
        int rightNumber;
        String left;
        String right;
    }

    /** 结构化 KV 对比汇总（面向控制台与 AI Agent）。 */
    @Value
    @Builder
    public static class KeyDiffVO {
        List<KeyValueEntryVO> onlyInLeft;
        List<KeyValueEntryVO> onlyInRight;
        List<ChangedKeyEntryVO> changed;
        int sameCount;
    }

    /** 单侧独有键（值已脱敏）。 */
    @Value
    @Builder
    public static class KeyValueEntryVO {
        String key;
        String value;
    }

    /** 两侧均存在但原文值不同的键（输出值已脱敏；若因脱敏遮蔽了差异，valueDiffMasked=true）。 */
    @Value
    @Builder
    public static class ChangedKeyEntryVO {
        String key;
        String leftValue;
        String rightValue;
        boolean valueDiffMasked;
    }
}
