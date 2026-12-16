package io.github.dengmeiluan.infra.dto;

import lombok.Data;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 陈旧来源定向刷新请求（2026-11-25，2.0.159）。
 *
 * <p>只接受 dev/qa/uat——生产写禁令在 scheduler 侧再兜一道（本 DTO 不假装能表达生产）。
 * {@code dryRun=true} 只给计划不扫中间件。</p>
 */
@Data
public class InfrastructureStaleRefreshRequest extends StrictInfrastructureRequest {

    /** 缺省=dev/qa/uat 全集；显式给出 prod 会被拒（SCOPE_FORBIDDEN）。 */
    @Size(max = 3)
    private Set<String> environments = new LinkedHashSet<>();

    /** 陈旧阈值（秒）：lastSuccessAt 早于 now-该值才入选；60–86400，缺省 1800。 */
    @Min(60)
    @Max(86400)
    private Integer olderThanSeconds = 1800;

    /** 本次最多重扫来源数：1–20，缺省 5（最旧优先截断）。 */
    @Min(1)
    @Max(20)
    private Integer maxSources = 5;

    /** 来源键白名单（缺省=授权来源全集）。 */
    @Size(max = 50)
    private Set<String> sourceIds = new LinkedHashSet<>();

    /** 只给计划不执行。 */
    private boolean dryRun = false;
}
