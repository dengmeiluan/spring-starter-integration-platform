package io.github.dengmeiluan.infra.core;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * 健康结论的人话与下一步。
 *
 * 文案此前住在前端 console/src/pages/connectionCapabilities.ts 的 REASON_TEXT，
 * 导致「同一个 reasonCode 在不同页面被解释成不同说法」成为可能。此处收为唯一来源，
 * 既有条目逐字保留（用户已熟悉），新增 CREDENTIAL_FIELD_MISSING 与 7 条通用解析失败码。
 *
 * nextActionLabel 短于 6 字，因为它直接渲染成行内按钮——
 * 原则：系统知道下一步，就做成按钮，不做成句子。
 *
 * Java 8：不可变映射用静态块填 HashMap 后 unmodifiableMap 包装；
 * HashMap 允许 get(null)，未知与 null code 一律返回 null 而非抛异常。
 */
public final class InfrastructureHealthNarrative {

    private static final Map<String, String> REASON_TEXT;
    private static final Map<String, String> NEXT_ACTION_LABEL;

    static {
        Map<String, String> reasonText = new HashMap<String, String>();
        reasonText.put("ENVIRONMENT_NOT_CONFIGURED", "该环境可能未采购、已停用或尚未初始化，请环境维护人确认");
        reasonText.put("SOURCE_METADATA_NOT_CONFIGURED", "来源尚未配置安全连接元数据，请联系管理员补充来源登记");
        reasonText.put("SOURCE_METADATA_AMBIGUOUS", "来源匹配到多条登记，请联系管理员清理重复配置");
        reasonText.put("SOURCE_METADATA_INVALID", "来源登记不完整或地址不安全，请联系管理员修正");
        reasonText.put("CREDENTIAL_CAPABILITY_NOT_AVAILABLE", "当前来源未授予凭据能力，可继续使用安全元数据与查询能力");
        reasonText.put("CREDENTIAL_FIELD_MISSING", "凭据里缺 password 字段，连接串拼不出来");
        reasonText.put("UNSUPPORTED_PRODUCT", "当前产品类型尚未接入连接解析与验证");
        reasonText.put("REQUIRED_FIELDS_MISSING", "连接配置缺少必要字段，请检查来源配置结构");
        reasonText.put("PRODUCTION_READ_ONLY_APPROVAL_REQUIRED", "生产只读能力需要完成预检与二次确认");
        reasonText.put("PRODUCTION_SECRET_BLOCKED", "生产写权限或未知权限凭据禁止展示与导出");
        reasonText.put("WRITABLE_SECRET_UI_FORBIDDEN", "生产环境可写连接凭据受安全隔离保护：控制台（含超级管理员）不可查看、复制或导出明文密码，仅允许已登记生产服务器通过受控内部通道使用");
        reasonText.put("SOURCE_UNREACHABLE", "来源当前不可达，可保留最近成功快照并稍后重试");
        reasonText.put("SOURCE_ACCESS_DENIED", "来源拒绝访问，请核对只读权限范围");
        reasonText.put("NAMESPACE_NOT_FOUND", "未找到登记的命名空间，请核对 Namespace ID");
        reasonText.put("DATA_ID_READ_FAILED", "配置项读取失败，可重试或检查 Data ID 权限");
        reasonText.put("UNSUPPORTED_LAYOUT", "配置结构暂不支持解析，可查看安全来源坐标辅助排查");
        reasonText.put("TARGET_UNREACHABLE", "目标连接不可达，请检查网络与安全组");
        reasonText.put("AUTH_FAILED", "目标认证失败，请核对只读账号状态");
        reasonText.put("AUTH_PERMISSION_LIMITED", "目标可连接但查询权限受限，请补充只读权限");
        // 20260921 校准：只读凭据形态不完整（探针根本没连上）与真实权限失败分化，
        // 叙事必须与事实一致——说「权限受限」会让用户去补权限，永远无法自愈。
        reasonText.put("READONLY_CREDENTIAL_INCOMPLETE", "只读凭据形态不完整，无法执行只读验证");
        reasonText.put("VERIFICATION_PRODUCT_UNSUPPORTED", "该产品尚未接入只读验证，可继续使用安全元数据与资源查询");
        reasonText.put("VERIFICATION_POLICY_BLOCKED", "当前来源或环境不在只读验证范围内，请检查 Provider 登记与权限策略");
        reasonText.put("VERIFICATION_FAILED", "只读验证任务未完成，已保留最近一次安全诊断");
        reasonText.put("ENDPOINT_REACHABLE_AUTH_NOT_VERIFIED", "端点可达；本次仅探测 TCP 连接，未执行登录、查询或权限校验");
        reasonText.put("VERIFICATION_NOT_APPLICABLE", "该类型不执行自动验证，避免产生外部写入、消息或未知权限操作");
        reasonText.put("VERIFICATION_COORDINATES_INVALID", "缺少可安全探测的主机或端口，请检查来源配置字段");

        // 解析失败码（InfrastructureConnectionParseException.ALLOWED_REASON_CODES）经
        // InfrastructureConnectionHealth.evaluate() 原样透传成 healthReasonCode，因此必须逐条有文案。
        // 覆盖度由 InfrastructureHealthNarrativeTest 遍历白名单守卫。
        // 以下 20 条与前端 REASON_TEXT 逐字一致。
        reasonText.put("SOURCE_RETIRED_OR_UNAVAILABLE", "来源已下架或登记为不可用；保留安全坐标，不要求补账号");
        reasonText.put("ROCKETMQ_NAMESERVER_EMPTY", "缺少 RocketMQ NameServer，请由配置维护人补齐地址后刷新来源");
        reasonText.put("ROCKETMQ_NAMESERVER_FORMAT_UNSUPPORTED", "RocketMQ NameServer 格式不受支持，请使用 host:port 列表");
        reasonText.put("MILVUS_HOST_EMPTY", "缺少 Milvus 主机地址，请由配置维护人补齐 host");
        reasonText.put("MILVUS_HOST_FORMAT_INVALID", "Milvus 主机地址格式不正确，请核对 host 值（期望 host 或 host:端口）");
        reasonText.put("MILVUS_PROXY_PORT_INVALID", "Milvus proxy_port 为空或格式无效，请填写 1-65535 的端口");
        reasonText.put("MILVUS_ACCOUNT_EMPTY", "Milvus 未提供 ro_user 或 rw_user，请补齐测试/只读账号");
        reasonText.put("MILVUS_CREDENTIAL_EMPTY", "Milvus 已有账号但缺少对应凭据，请在来源配置中补齐");
        reasonText.put("DINGTALK_TOKEN_EMPTY", "钉钉机器人 Token 为空；该配置不能用于通知，请由配置维护人补齐");
        reasonText.put("CANAL_ENDPOINT_EMPTY", "缺少 Canal 主机地址，请补齐 host 后刷新来源");
        reasonText.put("CANAL_PORT_INVALID", "Canal port 为空或格式无效，请填写 1-65535 的端口");
        reasonText.put("KETTLEPACK_ENDPOINT_EMPTY", "KettlePack URL 为空或不是安全的 HTTP(S) 地址，请核对来源配置");
        reasonText.put("KETTLEPACK_EXTERNAL_REFERENCE", "KettlePack URL 引用了外部变量，请到实际注入源核对地址");
        reasonText.put("ORACLE_ENDPOINT_EMPTY", "缺少 Oracle 主机或端口，请补齐安全连接坐标");
        reasonText.put("ORACLE_SERVICE_NAME_EMPTY", "Oracle 已有主机和账号，但缺少 Service Name 或 SID");
        reasonText.put("SQLSERVER_ENDPOINT_EMPTY", "缺少 SQL Server 主机或端口，请补齐安全连接坐标");
        reasonText.put("SQLSERVER_DATABASE_EMPTY", "SQL Server 已有主机和账号，但缺少数据库名");
        reasonText.put("ELASTICSEARCH_ENDPOINT_EMPTY", "缺少 Elasticsearch 节点地址，请补齐 host 或 uris");
        reasonText.put("ELASTICSEARCH_ENDPOINT_FORMAT_UNSUPPORTED", "Elasticsearch 节点格式不受支持，请使用 HTTP(S) URI 或 host:port");
        reasonText.put("OSS_ENDPOINT_EMPTY", "OSS 配置缺少 endpoint；已有 AccessKey 也不能据此推断存储地址");
        reasonText.put("OSS_BUCKET_EMPTY", "OSS 已有 endpoint，但缺少 Bucket 名称");

        // 以下 7 条为产品类型无关的通用解析失败码，前后端此前均无文案。
        // CONFIG_VALUE_INVALID 是白名单外一切码的兜底，措辞不指认具体字段——后端本身也不知道是哪个。
        reasonText.put("CONFIG_VALUE_INVALID", "连接配置存在无法识别的问题，后端未能定位到具体字段，请配置维护人对照来源原始配置排查");
        reasonText.put("ENDPOINT_FIELD_MISSING", "来源配置里没有连接地址字段，请配置维护人按该产品的配置结构补齐");
        reasonText.put("ENDPOINT_VALUE_MISSING", "连接地址字段存在但值为空，请配置维护人补齐地址");
        reasonText.put("ENDPOINT_FORMAT_UNSUPPORTED", "连接地址格式不受支持，请配置维护人核对该产品要求的地址写法");
        reasonText.put("PORT_VALUE_INVALID", "端口为空或不在 1-65535 范围内，请配置维护人填写有效端口");
        reasonText.put("PRINCIPAL_VALUE_MISSING", "缺少账号，请配置维护人补齐只读账号");
        reasonText.put("CREDENTIAL_VALUE_MISSING", "缺少账号对应的凭据，请配置维护人在来源配置中补齐");
        REASON_TEXT = Collections.unmodifiableMap(reasonText);

        Map<String, String> nextActionLabel = new HashMap<String, String>();
        nextActionLabel.put("VIEW_SOURCE_CONFIG", "查看配置");
        nextActionLabel.put("COMPLETE_CREDENTIAL", "补全凭据");
        nextActionLabel.put("READONLY_PRECHECK", "只读预检");
        nextActionLabel.put("RETRY_VERIFY", "重试连通");
        nextActionLabel.put("RUN_VERIFY", "立即验证");
        NEXT_ACTION_LABEL = Collections.unmodifiableMap(nextActionLabel);
    }

    private InfrastructureHealthNarrative() {
    }

    public static InfrastructureHealthNarration narrate(InfrastructureHealthVerdict verdict) {
        return new InfrastructureHealthNarration(
                reasonText(verdict.reasonCode()),
                verdict.nextActionCode(),
                nextActionLabel(verdict.nextActionCode()));
    }

    public static String reasonText(String reasonCode) {
        return reasonCode == null ? null : REASON_TEXT.get(reasonCode);
    }

    public static String nextActionLabel(String nextActionCode) {
        return nextActionCode == null ? null : NEXT_ACTION_LABEL.get(nextActionCode);
    }
}
