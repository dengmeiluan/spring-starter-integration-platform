package io.github.dengmeiluan.infra.vo;

import lombok.Value;

/**
 * 位置级连接健康随行载荷。以 registrationAlias 为出参键——前端的
 * InfrastructureConnectionVO 不含该字段，配对只能在服务端完成。
 *
 * <p>healthState 原样透传四态（HEALTHY/DEGRADED/BLOCKED/UNKNOWN），不折叠成
 * 布尔：UNKNOWN 是「没验过」，与「没问题」必须可区分。
 *
 * <p>healthNextActionLabel 不落库，由文案层从动作码现算（与 toConnectionVO 同款），
 * 这样改文案不必回刷快照。
 */
@Value
public class InfrastructureResourceLocationHealthVO {
    String registrationAlias;
    String healthState;
    String healthReasonText;
    String healthNextActionLabel;
}
