package io.github.dengmeiluan.infra.entity;

import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

@Data
public class InfrastructureConnectionSnapshotRecord {

    private Long id;
    private Long snapshotId;
    @ToString.Exclude
    private String connectionId;
    @ToString.Exclude
    private String connectionSourceKey;
    private String environment;
    private String providerType;
    private String productType;
    private String category;
    private String parseStatus;
    private String connectivityStatus;
    private String reasonCode;
    private LocalDateTime lastVerifiedAt;
    private Long latencyMs;
    private String verificationOrigin;
    private LocalDateTime verificationReusableUntil;
    @ToString.Exclude
    private String regionId;
    @ToString.Exclude
    private String instanceId;
    @ToString.Exclude
    private String instanceName;
    @ToString.Exclude
    private String namespaceId;
    @ToString.Exclude
    private String namespaceName;
    @ToString.Exclude
    private String configGroup;
    @ToString.Exclude
    private String dataId;
    private String configFormat;
    /** 健康结论四态，由 InfrastructureConnectionHealth 在轮转时派生（见 V8 迁移）。 */
    private String healthState;
    /** 机器可读原因码，健康时为 null。 */
    private String healthReasonCode;
    /** 人话说明，健康时为 null——健康即沉默。 */
    private String healthReasonText;
    /** 下一步动作码，NONE 表示无可执行动作。 */
    private String healthNextAction;
    @ToString.Exclude
    private String recordJson;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
