package io.github.dengmeiluan.infra.vo;

import io.github.dengmeiluan.infra.model.SecretState;
import lombok.Builder;
import lombok.Value;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.time.Instant;

@Value
public class InfrastructureConnectionVO {
    String connectionId;
    String regionId;
    String instanceId;
    String instanceName;
    String namespace;
    String group;
    String dataId;
    String configFormat;
    String category;
    String productType;
    String displayName;
    String endpointSummary;
    String principalSummary;
    SecretState secretState;
    String parseStatus;
    String warning;
    String parserType;
    List<String> observedFieldNames;
    Map<String, String> detailFields;
    List<String> allowedRevealFields;
    List<String> allowedCopyFormats;
    String environment;
    String providerType;
    String nacosServerAddress;
    String namespaceId;
    String namespaceName;
    String architectureType;
    String accessMode;
    String connectivityStatus;
    String permissionProofStatus;
    String platformActionProfile;
    String credentialHandoffProfile;
    String reasonCode;
    /**
     * 健康结论四态（HEALTHY/DEGRADED/BLOCKED/UNKNOWN）。
     * 前端据此决定是否渲染任何状态元素——HEALTHY 时一律不渲染（健康即沉默）。
     * 注意：这里刻意存展开后的 String 而非 InfrastructureHealthVerdict 对象——
     * 后者是 Java 8 手写值对象、访问器无 get 前缀，Jackson 会静默序列化成 {}。
     */
    String healthState;
    /** 机器可读原因码，健康时为 null。 */
    String healthReasonCode;
    /** 人话说明，健康时为 null。 */
    String healthReasonText;
    /** 下一步动作码；NONE 表示无可执行动作。 */
    String healthNextAction;
    /** 下一步按钮文案（≤6 字），由后端给出，前端不再自行拼；无动作时为 null。 */
    String healthNextActionLabel;
    Instant lastVerifiedAt;
    Long latencyMs;
    String verificationOrigin;
    Instant verificationReusableUntil;
    String snapshotVersion;
    Instant sourceUpdatedAt;
    boolean stale;
    List<String> allowedExportFormats;
    List<String> allowedActions;
    /**
     * 归属资源数（V14 物化，Task 11）——抽屉「在资源中心查看归属资源 · N 项」。
     * 随列表接口一并返回，抽屉打开无额外请求。
     *
     * <p><b>null 与 0 是两件事，前端必须区分</b>：
     * null = 「不知道」（调用者无 {@code infra:resource-locator:view}，或该连接的源
     * 还没被扫过，或计数查询降级了），此时<b>不该渲染任何数字</b>；
     * 0 = 「确实一个都没有」，该显示「暂无归属资源」。
     * 一视同仁地显示成「0 项」就是把「没查到」伪装成「没有」。</p>
     *
     * <p>可见性由资源域权限决定而非连接域，理由见
     * {@code InfrastructureConnectionResourceCountService} 类注释。</p>
     */
    Long resourceCount;

    @Builder(toBuilder = true)
    public InfrastructureConnectionVO(String connectionId,
                                      String regionId,
                                      String instanceId,
                                      String instanceName,
                                      String namespace,
                                      String group,
                                      String dataId,
                                      String configFormat,
                                      String category,
                                      String productType,
                                      String displayName,
                                      String endpointSummary,
                                      String principalSummary,
                                      SecretState secretState,
                                      String parseStatus,
                                      String warning,
                                      String parserType,
                                      List<String> observedFieldNames,
                                      Map<String, String> detailFields,
                                      List<String> allowedRevealFields,
                                      List<String> allowedCopyFormats,
                                      String environment,
                                      String providerType,
                                      String nacosServerAddress,
                                      String namespaceId,
                                      String namespaceName,
                                      String architectureType,
                                      String accessMode,
                                      String connectivityStatus,
                                      String permissionProofStatus,
                                      String platformActionProfile,
                                      String credentialHandoffProfile,
                                      String reasonCode,
                                      String healthState,
                                      String healthReasonCode,
                                      String healthReasonText,
                                      String healthNextAction,
                                      String healthNextActionLabel,
                                      Instant lastVerifiedAt,
                                      Long latencyMs,
                                      String verificationOrigin,
                                      Instant verificationReusableUntil,
                                      String snapshotVersion,
                                      Instant sourceUpdatedAt,
                                      boolean stale,
                                      List<String> allowedExportFormats,
                                      List<String> allowedActions,
                                      Long resourceCount) {
        this.connectionId = connectionId;
        this.regionId = regionId;
        this.instanceId = instanceId;
        this.instanceName = instanceName;
        this.namespace = namespace;
        this.group = group;
        this.dataId = dataId;
        this.configFormat = configFormat;
        this.category = category;
        this.productType = productType;
        this.displayName = displayName;
        this.endpointSummary = endpointSummary;
        this.principalSummary = principalSummary;
        this.secretState = secretState;
        this.parseStatus = parseStatus;
        this.warning = warning;
        this.parserType = parserType;
        this.observedFieldNames = Collections.unmodifiableList(new ArrayList<>(
                observedFieldNames == null ? Collections.emptyList() : observedFieldNames));
        this.detailFields = Collections.unmodifiableMap(new LinkedHashMap<>(
                detailFields == null ? Collections.emptyMap() : detailFields));
        this.allowedRevealFields = Collections.unmodifiableList(new ArrayList<>(
                allowedRevealFields == null ? Collections.emptyList() : allowedRevealFields));
        this.allowedCopyFormats = Collections.unmodifiableList(new ArrayList<>(
                allowedCopyFormats == null ? Collections.emptyList() : allowedCopyFormats));
        this.environment = environment;
        this.providerType = providerType;
        this.nacosServerAddress = nacosServerAddress;
        this.namespaceId = namespaceId;
        this.namespaceName = namespaceName;
        this.architectureType = architectureType;
        this.accessMode = accessMode;
        this.connectivityStatus = connectivityStatus;
        this.permissionProofStatus = permissionProofStatus;
        this.platformActionProfile = platformActionProfile;
        this.credentialHandoffProfile = credentialHandoffProfile;
        this.reasonCode = reasonCode;
        this.healthState = healthState;
        this.healthReasonCode = healthReasonCode;
        this.healthReasonText = healthReasonText;
        this.healthNextAction = healthNextAction;
        this.healthNextActionLabel = healthNextActionLabel;
        this.lastVerifiedAt = lastVerifiedAt;
        this.latencyMs = latencyMs;
        this.verificationOrigin = verificationOrigin;
        this.verificationReusableUntil = verificationReusableUntil;
        this.snapshotVersion = snapshotVersion;
        this.sourceUpdatedAt = sourceUpdatedAt;
        this.stale = stale;
        this.allowedExportFormats = Collections.unmodifiableList(new ArrayList<>(
                allowedExportFormats == null ? Collections.emptyList() : allowedExportFormats));
        this.allowedActions = Collections.unmodifiableList(new ArrayList<>(
                allowedActions == null ? Collections.emptyList() : allowedActions));
        this.resourceCount = resourceCount;
    }
}
