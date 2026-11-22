package io.github.dengmeiluan.infra.mcp.key;

import io.github.dengmeiluan.infra.configcenter.ConfigSecretMasker;
import io.github.dengmeiluan.infra.vo.InfrastructureConnectionVO;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 口径试算响应（2026-11-21，POST /keys/scope-preview）：对**全合成 fixture** 跑
 * {@link McpCredentialPolicy#applyTo} 与 {@code ConfigSecretMasker} 字段感知 overload，
 * 输出连接行前后对照、配置文本前后对照、逐字段裁决与诚实边界说明。
 *
 * <p><b>为什么 fixture 必须全合成</b>：试算是「签发前的沙盘」，读真实目录等于在
 * 门禁之外先开一扇展示窗；合成 fixture 对同一入参产出确定性结果，前后对照可断言
 * （读真实数据则每次刷新都可能变，「对照」就失去了可核验性）。
 *
 * <p><b>为什么前后对照必须复用同一份裁剪代码</b>：试算的价值在「所见即所得」——
 * 若 preview 自己拼一套裁剪、签发后走另一套，签发人看到的沙盘与实际口径不符，
 * 那比没有沙盘更糟（虚假的确定感）。这里 connectionAfter 用
 * {@link McpCredentialPolicy#applyTo}、configAfter 用
 * {@link ConfigSecretMasker#mask(String, McpCredentialScope, Set)}，与出口接线
 * 是同一段代码。
 */
public final class McpKeyScopePreview {

    /** 合成配置样例：覆盖秘钥类键、账号键、连接坐标键与值内嵌凭据的 url（全为假值）。 */
    private static final String CONFIG_FIXTURE =
            "jdbc.url=jdbc:mysql://sample-mysql.internal:3306/sample_db?user=app&password=embedded-secret\n"
                    + "jdbc.username=app_rw\n"
                    + "jdbc.password=plain-secret\n"
                    + "ro_passwd=ro-only-secret\n"
                    + "redis.host=sample-redis.internal\n"
                    + "redis.port=6379\n"
                    + "accessKey=LTAI_SAMPLE_AK\n"
                    + "secretKey=sample-sk\n";

    private final McpCredentialPolicy policy;
    private final InfrastructureConnectionVO connectionBefore;
    private final InfrastructureConnectionVO connectionAfter;
    private final String configAfter;
    private final List<Map<String, Object>> fieldVerdicts;
    private final List<String> notes;

    private McpKeyScopePreview(McpCredentialPolicy policy,
                               InfrastructureConnectionVO connectionBefore,
                               InfrastructureConnectionVO connectionAfter,
                               String configAfter,
                               List<Map<String, Object>> fieldVerdicts,
                               List<String> notes) {
        this.policy = policy;
        this.connectionBefore = connectionBefore;
        this.connectionAfter = connectionAfter;
        this.configAfter = configAfter;
        this.fieldVerdicts = fieldVerdicts;
        this.notes = notes;
    }

    /**
     * 跑沙盘（入参须已过签发链同一组校验——本方法只做模拟，不再校验）。
     *
     * <p>2026-11-21 波8：scopeOverrides 参与沙盘——样例连接带确定坐标
     * （productType=MYSQL / environment=qa / connectionId=sample-conn），match 命中它时
     * connectionAfter 即按「基线 ∩ override」收窄后的口径呈现（所见即所得）；
     * 不命中时对照仍是基线口径，notes 如实说明 override 只影响命中行。
     */
    static McpKeyScopePreview simulate(McpCredentialScope scope,
                                       List<String> fieldAllowlist, List<String> namespaces,
                                       List<Map<String, Object>> scopeOverrides) {
        Set<String> allowlist = fieldAllowlist == null || fieldAllowlist.isEmpty()
                ? null : new LinkedHashSet<String>(fieldAllowlist);
        McpCredentialPolicy policy = new McpCredentialPolicy(scope, allowlist,
                namespaces == null || namespaces.isEmpty() ? null
                        : new LinkedHashSet<String>(namespaces),
                scopeOverrides, System.currentTimeMillis());

        InfrastructureConnectionVO before = sampleConnection();
        InfrastructureConnectionVO after = policy.applyTo(before);
        String maskedConfig = ConfigSecretMasker.mask(CONFIG_FIXTURE, scope, allowlist);

        List<Map<String, Object>> verdicts = new ArrayList<Map<String, Object>>();
        for (String field : McpKeyFieldCatalog.allFields()) {
            verdicts.add(verdict(policy, field));
        }

        List<String> notes = new ArrayList<String>();
        notes.add("fieldAllowlist 只收不放：可见字段 = 档允许族 ∩ fieldAllowlist，"
                + "allowlist 永远不能比所在档更宽");
        notes.add("档内明细（2026-11-22）：非 full 档的 detailFields 按档允许族裁剪"
                + "而非整档清空——endpoint-account=连接串+账号族、endpoint=连接串族、"
                + "meta=空集；fieldAllowlist 在此之上再收窄");
        notes.add("密码类字段（password/secretKey/token 等）不在字段目录内，"
                + "任何档与任何 allowlist 都不可见（出口层另有运行期双保险）");
        notes.add("namespaces 仅约束连接面与配置面：资源面（资源目录/定位）数据模型"
                + "无 namespace 列，本作用域不适用（诚实边界，不是遗漏）");
        if (policy.getNamespaces() != null) {
            notes.add("namespaces 非空：key 仅能触达所列 namespaceId 的连接与配置"
                    + "（无 namespaceId 的行不属于任何所列命名空间，将被挡住）");
        }
        if (scope != McpCredentialScope.FULL) {
            notes.add("受限档清空 allowedRevealFields/allowedCopyFormats：受限 key 不得揭示密码");
        }
        if (policy.getScopeOverrideCount() > 0) {
            notes.add("scopeOverrides " + policy.getScopeOverrideCount() + " 条：命中 match 的连接行"
                    + "按「基线 ∩ override」更窄口径（只收不放，override 不能比基线宽；"
                    + "expiresAt 已过的条目自动失效回基线）。样例连接坐标是 productType=MYSQL / "
                    + "environment=qa / connectionId=sample-conn——match 命中它时，上方对照即收窄后口径");
        }
        return new McpKeyScopePreview(policy, before, after, maskedConfig, verdicts, notes);
    }

    /** 合成连接行：detailFields 覆盖字段目录全集（值全为假样例）。 */
    private static InfrastructureConnectionVO sampleConnection() {
        Map<String, String> details = new LinkedHashMap<String, String>();
        List<String> observed = new ArrayList<String>();
        for (String field : McpKeyFieldCatalog.allFields()) {
            details.put(field, "sample-" + field);
            observed.add(field);
        }
        return InfrastructureConnectionVO.builder()
                .connectionId("sample-conn")
                .displayName("sample-mysql")
                .environment("qa")
                .productType("MYSQL")
                .namespaceId("ns-sample")
                .endpointSummary("jdbc:mysql://sample-mysql.internal:3306/sample_db")
                .principalSummary("app_rw")
                .observedFieldNames(observed)
                .detailFields(details)
                .allowedRevealFields(Arrays.asList("password"))
                .allowedCopyFormats(Arrays.asList("jdbc-url"))
                .healthState("HEALTHY")
                .build();
    }

    /** 单字段裁决：可见性 + 一句话理由（面板直接渲染，不二解释；档内明细语义 2026-11-22）。 */
    private static Map<String, Object> verdict(McpCredentialPolicy policy, String field) {
        Map<String, Object> verdict = new LinkedHashMap<String, Object>();
        verdict.put("field", field);
        verdict.put("visible", Boolean.valueOf(policy.fieldVisible(field)));
        if (policy.getCredentialScope() != McpCredentialScope.FULL) {
            String tier = policy.getCredentialScope().wireName();
            if (!policy.getCredentialScope().allowsDetailField(field)) {
                verdict.put("reason", tier + " 档允许族不含 " + field
                        + "（档内明细 = 档允许族 ∩ allowlist，allowlist 只能收不能放）");
            } else if (policy.getFieldAllowlist() == null) {
                verdict.put("reason", tier + " 档允许，未设 fieldAllowlist（不额外收窄）");
            } else if (policy.getFieldAllowlist().contains(field)) {
                verdict.put("reason", tier + " 档允许且在 fieldAllowlist 中");
            } else {
                verdict.put("reason", tier + " 档允许但不在 fieldAllowlist 中");
            }
        } else if (policy.getFieldAllowlist() == null) {
            verdict.put("reason", "full 档允许，未设 fieldAllowlist（不限制）");
        } else if (policy.getFieldAllowlist().contains(field)) {
            verdict.put("reason", "full 档允许且在 fieldAllowlist 中");
        } else {
            verdict.put("reason", "full 档允许但不在 fieldAllowlist 中");
        }
        return verdict;
    }

    /** 面板视图：凭据坐标相关字段的确定性快照（前后同构，对照才有意义）。 */
    private static Map<String, Object> view(InfrastructureConnectionVO row) {
        Map<String, Object> view = new LinkedHashMap<String, Object>();
        view.put("connectionId", row.getConnectionId());
        view.put("displayName", row.getDisplayName());
        view.put("namespaceId", row.getNamespaceId());
        view.put("endpointSummary", row.getEndpointSummary());
        view.put("principalSummary", row.getPrincipalSummary());
        view.put("detailFields", new LinkedHashMap<String, String>(row.getDetailFields()));
        view.put("observedFieldNames", new ArrayList<String>(row.getObservedFieldNames()));
        view.put("allowedRevealFields", new ArrayList<String>(row.getAllowedRevealFields()));
        view.put("allowedCopyFormats", new ArrayList<String>(row.getAllowedCopyFormats()));
        return view;
    }

    /** 响应体（Result.data 的内层形状）。 */
    public Map<String, Object> toMap() {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("credentialScope", policy.getCredentialScope().wireName());
        body.put("fieldAllowlist", policy.getFieldAllowlist() == null
                ? new ArrayList<String>() : new ArrayList<String>(policy.getFieldAllowlist()));
        body.put("namespaces", policy.getNamespaces() == null
                ? new ArrayList<String>() : new ArrayList<String>(policy.getNamespaces()));
        // 覆盖条目计数回显（2026-11-21 波8）：条目明细在签发表单里，这里给试算面板
        // 一个「本组合带几条覆盖」的读数；0 = 无覆盖（不渲染是前端的事，数据侧如实给数）
        body.put("scopeOverrideCount", Integer.valueOf(policy.getScopeOverrideCount()));
        body.put("connectionBefore", view(connectionBefore));
        body.put("connectionAfter", view(connectionAfter));
        body.put("configBefore", CONFIG_FIXTURE);
        body.put("configAfter", configAfter);
        body.put("fieldVerdicts", new ArrayList<Map<String, Object>>(fieldVerdicts));
        body.put("notes", new ArrayList<String>(notes));
        return body;
    }
}
