package io.github.dengmeiluan.infra.mcp;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 协议基线常量与能力矩阵（P3）。出处：{@code docs/MCP.md} §3 / §8.1，
 * {@code .recon/mcp-alignment.md} §C.1。
 *
 * <h3>版本矩阵为什么是「三个支持版本 + 一个回落目标」</h3>
 * <ul>
 *   <li>{@link #BASELINE}= {@code 2024-11-05}：**实现基线**。响应头 {@code MCP-Protocol-Version}
 *       与服务卡的 {@code protocolVersion} 都报它——那是「这个服务真的按哪版写的」，
 *       不是「最新的一版叫什么」。报最新版会让客户端以为我们实现了
 *       sampling/elicitation/tasks 这些新版本特性。</li>
 *   <li>{@link #SUPPORTED_VERSIONS}：{@code initialize} 收到其中之一就**原样回显**。
 *       我们与 2025-03-26 / 2025-06-18 的差异集中在未使用的特性上（工具面 inputSchema、
 *       错误码区间、{@code initialize} 结果形状三者同形），所以回显是安全的；
 *       回显而不是强行改写，是为了让客户端的「我按什么版本协商的」与我方的记录一致。</li>
 *   <li>{@link #FALLBACK_VERSION}：未知版本（含过旧的、拼错的、未来版的）一律回落到
 *       {@link #BASELINE}。理由：未知版本无法判断它期待什么形状，回落到**自己真的实现的那版**
 *       是唯一能确定行为的选择；而回落到更新的版本等于对一个没见过新特性的客户端
 *       承诺新特性。</li>
 * </ul>
 * 这套判定的唯一目的：把「协商」变成可预测的。客户端不需要猜，运维也不需要。
 */
public final class McpProtocol {

    /** 实现基线：响应头与服务卡都报它（见类注释）。 */
    public static final String BASELINE = "2024-11-05";

    /** 未知版本的回落目标 == 实现基线。 */
    public static final String FALLBACK_VERSION = BASELINE;

    /** 受支持版本（新→旧）：initialize 命中即原样回显。 */
    public static final List<String> SUPPORTED_VERSIONS = Collections.unmodifiableList(
            Arrays.asList("2025-06-18", "2025-03-26", BASELINE));

    /** 传输标识（streamable-HTTP，不是旧的 HTTP+SSE）。 */
    public static final String TRANSPORT = "streamable-http";

    /** 服务卡/资源的缓存提示：客户端可缓存，但没有长到「改了看不见」。 */
    public static final long TTL_MS = 60_000L;

    /**
     * 2026-11-23 v3.3：单次 MCP 请求硬上限 **3 分钟**（用户明令）。
     *
     * <p>超软预算（2s）转异步续传后，后台工作最多再跑这么久就必须被强制取消并中断，
     * 避免长时间占用生产中间件连接。声明在服务卡 {@code capabilities.cancellation}，
     * 让客户端知道无需自行设超时/重试（双重重试会叠加压垮数据面）。
     */
    public static final long HARD_CEILING_MS = 180_000L;

    /** 缓存范围：{@code private}——同一 URL 对不同 key 看到的面不同（工具白名单会收窄）。 */
    public static final String CACHE_SCOPE = "private";

    /**
     * 一句话说明本服务能做什么、不能做什么。
     *
     * <p>放在服务卡里而不是文档里：AI 客户端会把这句直接读进上下文，
     * 「生产写永不通过」这一条必须在**它决定调什么之前**看到，而不是在 403 之后。
     */
    public static final String INSTRUCTIONS =
            "本服务只读暴露基础设施三中心（连接目录 / 资源目录 / 平台链接 / 服务配置中心）的检索与读取；"
                    + "写动作（连接刷新、资源刷新、平台链接增删改）需要匹配权限 + allow-write + confirm=true，"
                    + "且**任何生产环境的写在代码层被硬禁，永不通过**。秘钥明文永不进工具面与资源面。";

    private McpProtocol() {
    }

    /** 协商：命中支持列表原样返回，否则回落基线。 */
    public static String negotiate(String requested) {
        if (requested == null || requested.trim().isEmpty()) {
            return FALLBACK_VERSION;
        }
        String value = requested.trim();
        return SUPPORTED_VERSIONS.contains(value) ? value : FALLBACK_VERSION;
    }

    public static boolean isSupported(String version) {
        return version != null && SUPPORTED_VERSIONS.contains(version.trim());
    }
}
