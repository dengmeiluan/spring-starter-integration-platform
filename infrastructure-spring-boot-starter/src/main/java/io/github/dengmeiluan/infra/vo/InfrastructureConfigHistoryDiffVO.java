package io.github.dengmeiluan.infra.vo;

import lombok.Builder;
import lombok.Value;

import java.util.List;

/**
 * 同一份配置任意两个历史版本的对比结果（2026-11-22 回滚安全链最后一块：
 * 回滚前先看清「滚回去会改什么」）。
 *
 * <p>行级 diff 段复用 {@link InfrastructureConfigDiffVO.DiffLineVO} 的形态
 * （kind/leftNumber/rightNumber/left/right；from 侧 = left，to 侧 = right）。
 *
 * <p><b>脱敏取舍（定案）</b>：两侧取数走 {@code getHistoryContent}（历史版）与
 * {@code getConfig}（{@code current} 哨兵侧）的**同一条读链**——生产命名空间默认打码、
 * 超长截断。因此比对发生在「两侧同链脱敏后的内容」上：两版都改过口令时，
 * {@code password=******} 对 {@code password=******} 会被判 SAME，真实差异被掩盖。
 * 这是脱敏纪律的既定代价（历史原文里的旧口令不能借 diff 出参外泄），不伪造、
 * 不静默——{@code masked=true} 时 {@link #honestNote} 非空，把这条边界说清楚。
 */
@Value
@Builder
public class InfrastructureConfigHistoryDiffVO {

    String namespaceId;
    String group;
    String dataId;

    /** 比对的 from 侧版本：数字串或 "current"（当前版哨兵，归一回显）。 */
    String fromNid;
    /** 比对的 to 侧版本：数字串或 "current"。 */
    String toNid;

    /** from 侧参与比对的出参内容（脱敏/截断后）的 MD5（hex 小写）。 */
    String fromMd5;
    /** to 侧同上。identical=true 时两值必相等。 */
    String toMd5;

    /** from 侧原文大小（截断前的数据面事实；打码改的是出参不是原文）。 */
    long fromSizeBytes;
    /** to 侧同上。 */
    long toSizeBytes;

    int addedLines;
    int removedLines;
    int changedLines;
    /** 两版（比对口径的）内容完全一致。 */
    boolean identical;

    /** 任一侧被截断时，对比结果只是「已取到的部分」的对比，界面必须说明。 */
    boolean truncated;

    /** 任一侧被脱敏（同一命名空间两侧同链，值恒同）。 */
    boolean masked;

    /**
     * 脱敏影响说明（masked=true 时非空，否则 null）：「密钥行两侧都可能是 ******，
     * 真实差异可能被掩盖；identical/md5 仅对打码后内容成立」——不伪造、不静默。
     */
    String honestNote;

    List<InfrastructureConfigDiffVO.DiffLineVO> lines;
}
