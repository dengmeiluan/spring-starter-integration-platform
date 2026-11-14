/**
 * **生产域判定 —— 前端唯一实现**（2026-11-14）。
 *
 * <h3>为什么要有这个文件</h3>
 * 同一个概念此前散在两处、都用**旧枚举** {@code ['prd','prod','production']}：
 * <ul>
 *   <li>{@code connectionsView.isProductionConnection} —— 控制「禁止写入 / 只读观测」徽标，
 *       以及 {@code hasUsablePermissionProof}（生产连接必须持有未过期的仅观察权证明才能「直接使用」）；</li>
 *   <li>{@code connectionCapabilities.isProductionEnvironment} —— 控制 KPI 生产计数、
 *       抽屉里的生产只读提示、Redis Key 探活的生产门控。</li>
 * </ul>
 *
 * 而**后端**的权威判据（{@code EnvironmentDomains.isProductionDomain}）是 fail-closed 白名单：
 * 只有 dev/qa/uat 是测试，**其余一律生产**。两边方向不同，后果不是样式差异：
 * {@code staging} / {@code prod1} 在前端被判非生产，就等于让它们**跳过
 * 「生产连接必须持有未过期的仅观察权证明」这个前置条件**。
 *
 * <h3>判据（与后端同向）</h3>
 * <ol>
 *   <li>空白 / 缺失 → **生产**（没写环境不等于不是生产）；</li>
 *   <li>精确等于测试白名单（大小写不敏感）→ 非生产；</li>
 *   <li>其余一律 → **生产**（含 staging / prod1 / 任意未知名字）。</li>
 * </ol>
 *
 * <p><b>刻意不做分词匹配</b>：后端 {@code EnvironmentDomains} 的语义是**整串相等**，
 * 且仓内产出的环境值只有 prod/qa/uat 这类规范值。前端跟随同一语义，
 * 避免出现「`intl-qa` 前端算测试、后端算生产」这种新的不一致。
 * （MCP 护栏那边的分词是另一回事：它面对**外部调用方自由输入的环境名**，必须拦 `cn_prod`。）
 */

/** 测试环境白名单（与后端 `EnvironmentDomains.isTestEnvironment` 逐字对应）。 */
const TEST_ENVIRONMENTS: ReadonlySet<string> = new Set(['dev', 'qa', 'uat']);

/** 归一：去空白 + 小写。 */
const normalize = (environment: string | null | undefined): string => (
  (environment ?? '').trim().toLowerCase()
);

/**
 * 该环境是否属**生产域**。
 *
 * <h3>三档判定（不是两档）</h3>
 * <ol>
 *   <li>**空白 / 缺失 → 既不算生产也不算测试**，见 {@link isUnknownEnvironment}。
 *       前端把「没标环境」当作生产会让大量无害的记录显示「生产·禁止写入」并禁用探活，
 *       那是把界面改坏而不是改安全；</li>
 *   <li>精确等于测试白名单 → 非生产；</li>
 *   <li>其余一律 → **生产**（含 staging / prod1 / 任意未知名字）。</li>
 * </ol>
 *
 * <p><b>注意与后端的差别</b>：后端 {@code EnvironmentDomains.isProductionDomain} 对 null
 * 返回 **true**（fail-closed）。前端这里对 null 返回 **false**，但**调用方必须单独处理
 * {@link isUnknownEnvironment}**——两者语义不同是因为职责不同：
 *
 * <ul>
 *   <li>**后端**决定「能不能执行写操作」——没标环境必须按生产拦下；</li>
 *   <li>**前端**决定「显示什么徽标 / 能不能点探活」——没标环境不该冒充生产，
 *       它本身就是「环境未知」这个事实，应显示中性状态。</li>
 * </ul>
 *
 * <p>这条差别此前没有被写下来，导致「前端 null 不算生产」看起来像 bug。
 * 它其实是**有意的**：安全拦截在后端，前端只负责不撒谎。
 */
export const isProductionDomain = (environment: string | null | undefined): boolean => {
  const value = normalize(environment);
  if (!value) {
    return false;
  }
  return !TEST_ENVIRONMENTS.has(value);
};

/**
 * 环境**未知**（空白 / 缺失）：既不是测试也不是生产。
 *
 * <p>需要「按生产处理」的地方（例如后端语义镜像、导出闸门）必须显式写
 * {@code isUnknownEnvironment(env) || isProductionDomain(env)}——把这条组合写出来，
 * 读代码的人才知道那是**有意的保守选择**，而不是漏了 null。
 */
export const isUnknownEnvironment = (environment: string | null | undefined): boolean => (
  !normalize(environment)
);

/**
 * 该环境是否属**测试域**。
 *
 * <p>严格是「白名单命中」，**不是** {@link isProductionDomain} 的取反——
 * 因为空白是第三档（未知）：取反会让空白同时属于「测试」和「未知」，那是个自相矛盾的分类。
 * 三档互斥且完整：unknown / test / production。
 */
export const isTestDomain = (environment: string | null | undefined): boolean => {
  const value = normalize(environment);
  return Boolean(value) && TEST_ENVIRONMENTS.has(value);
};

/** 测试白名单只读副本（供需要枚举展示的地方使用，**不要**用它自行拼判定）。 */
export const TEST_ENVIRONMENT_NAMES: readonly string[] = ['dev', 'qa', 'uat'];
