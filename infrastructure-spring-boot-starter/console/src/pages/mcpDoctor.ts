/**
 * MCP 端点体检：把「现在这个配置到底能不能用」变成可判定的结论。
 *
 * <p><b>为什么需要纯函数</b>：原来的「运行体检」只是把 overview 与 keys 两个响应
 * JSON.stringify 打印出来，然后**无条件**提示「体检通过」——零可用 key（所有请求都会 401）
 * 也照样「通过」。体检不体检，比没有体检更危险：它给出的是安心感，而不是事实。
 *
 * <p>这里只做判定，不发请求：输入是面板已经拿到的数据，输出是逐条结论 + 一句可执行的建议。
 * 纯函数便于逐字断言，也让「什么算通过」有唯一出处。
 */

/**
 * 体检 JSON 的**对外契约版本**。
 *
 * <p>巡检脚本按 `checks[].key` 断言，字段一旦增删改语义，脚本必须能判断自己读到的是哪一版。
 * 加字段（向后兼容）→ 不动版本；改字段含义或删字段 → **必须 +1**，并在 docs/MCP.md 记一句。
 */
export const DOCTOR_SCHEMA_VERSION = 1;

export type DoctorLevel = 'ok' | 'warn' | 'fail';

export interface DoctorCheck {
  /** 稳定键：便于前端渲染与测试断言。 */
  key: string;
  label: string;
  level: DoctorLevel;
  /** 事实陈述：必须能追溯到输入里的某个字段。 */
  detail: string;
  /** 不合格时该做什么（合格时缺省）。 */
  action?: string;
}

/**
 * liveCall 检查项的外部证据（2026-11-19 R40）。
 *
 * <p>为什么需要它：面板 7 项体检里 liveCall 是唯一恒 warn 的一项——面板刻意不持有
 * 明文 key，发不出真实请求；而 CLI probe 的输出原来也回不到面板，「端点真能应答」
 * 永远停在「待人工验证」。R40 打通这条回填通道，让 5/7 项就绪的最后一环闭环。
 * 安全边界：**只吃结果，不吃密钥**——证据来自粘贴的 probe 输出解析，面板永不
 * 持明文的既定设计不破。
 */
export interface ProbeEvidence {
  ok: boolean;
  detail: string;
}

export interface DoctorInput {
  enabled: boolean;
  endpoint: string;
  toolCount: number;
  actionCount: number;
  /** 台账里的 key（只读判定，不看明文）。 */
  keys: Array<{ name?: string; enabled?: boolean; revoked?: boolean; expired?: boolean; allowWrite?: boolean }>;
  /** 调用者是否持有签发权限（来自能力矩阵）；undefined = 未知，不下结论。 */
  canIssue?: boolean;
  /** 生产写口径（预期恒为 BLOCKED_BY_POLICY）。 */
  productionWrite: string;
  auditRetentionDays: number;
  /** 审计是否落库（durable）；undefined = 未知。 */
  auditDurable?: boolean;
  /**
   * liveCall 的外部证据（2026-11-19 R40）：CLI probe 输出经 parseProbeOutput 解析而来。
   * null / 缺省 = 没有证据，liveCall 维持 warn——不能凭空声称「已验证」。
   */
  liveCallEvidence?: ProbeEvidence | null;
}

export interface DoctorReport {
  verdict: DoctorLevel;
  checks: DoctorCheck[];
  /** 一眼能读的总结句，直接给提示条用。 */
  summary: string;
}

const PASS_STANCE = 'BLOCKED_BY_POLICY';

/** 可用的 key：启用、未撤销、未过期。三者缺一，请求都拿不到 200。 */
export function usableKeyCount(input: DoctorInput): number {
  return input.keys.filter((key) => key.enabled && !key.revoked && !key.expired).length;
}

/**
 * 解析 CLI probe 的输出（2026-11-19 R40）：把「终端里跑成功的 probe」变成 liveCall
 * 检查项可用的证据。纯函数——同样的文本永远得到同样的判定，逐字可断言。
 *
 * <p>认三种形态（对应本仓 CLI 的真实输出）：
 * <ol>
 *   <li>JSON-RPC 成功形态：含 <code>result</code> → ok=true（initialize / tools/list
 *       的应答、`call` 子命令的成功输出都是它）；</li>
 *   <li>失败形态：含 <code>error</code> → ok=false，detail 带出 code 与 message
 *       （JSON-RPC error 对象）或 CLI 报错字符串（probe 失败信封的 error 是 message 字符串）；</li>
 *   <li>CLI probe 成功信封：`probe --json` 打的 `{ ok: true, toolCount, ... }`。</li>
 * </ol>
 *
 * <p>认不出（空串 / 坏 JSON / 别的 JSON）一律返回 null——**绝不猜**：把一段无关文本
 * 硬解成 pass/fail 会污染 7 项判定；把 key 明文粘进来也同样认不出（密钥不是 probe 输出），
 * 这是「只吃结果不吃密钥」边界在解析层的落点。
 */
export function parseProbeOutput(text: string): ProbeEvidence | null {
  const trimmed = text.trim();
  if (!trimmed) {
    return null;
  }
  let parsed: unknown;
  try {
    parsed = JSON.parse(trimmed);
  } catch {
    // 坏 JSON：shell 混进来的日志行、只复制了半截的输出——都算认不出
    return null;
  }
  if (typeof parsed !== 'object' || parsed === null || Array.isArray(parsed)) {
    return null;
  }
  const obj = parsed as Record<string, unknown>;
  if ('result' in obj) {
    return { ok: true, detail: 'JSON-RPC 应答含 result（成功形态），端点真实应答过' };
  }
  if ('error' in obj && obj.error != null) {
    const error = obj.error;
    const reason = typeof error === 'string'
      ? error
      : `code ${String((error as { code?: unknown }).code ?? '—')}：${
        typeof (error as { message?: unknown }).message === 'string' ? (error as { message: string }).message : '（无 message）'}`;
    return { ok: false, detail: reason };
  }
  if (obj.ok === true) {
    const toolCount = typeof obj.toolCount === 'number' ? `，工具面 ${obj.toolCount} 个` : '';
    const version = typeof obj.protocolVersion === 'string' && obj.protocolVersion !== 'unknown'
      ? `（协议 ${obj.protocolVersion}）`
      : '';
    return { ok: true, detail: `probe ok=true${toolCount}${version}` };
  }
  if (obj.ok === false) {
    return { ok: false, detail: 'probe ok=false（未带 error 字段）' };
  }
  return null;
}

/**
 * 执行体检。判定顺序即「严重度」顺序：先问端点有没有开，再问有没有工具，
 * 再问有没有**能过认证**的凭据——这三条任一不成立，端点对外就是不可用。
 */
export function runMcpDoctor(input: DoctorInput): DoctorReport {
  const checks: DoctorCheck[] = [];

  checks.push({
    key: 'enabled',
    label: '端点已启用',
    level: input.enabled ? 'ok' : 'fail',
    detail: input.enabled ? `已启用，路径 ${input.endpoint}` : '端点未启用：MCP 相关接口全部 404',
    action: input.enabled ? undefined : '在宿主置 infrastructure.mcp.enabled=true 后重启',
  });

  checks.push({
    key: 'tools',
    label: '工具面非空',
    level: input.toolCount > 0 ? 'ok' : 'fail',
    detail: input.toolCount > 0
      ? `${input.toolCount} 组工具 / ${input.actionCount} 个动作`
      : '工具面为空：客户端连上也调不到任何能力',
    action: input.toolCount > 0 ? undefined : '确认 starter 版本与宿主扫描路径；空工具面通常是装配问题',
  });

  const usable = usableKeyCount(input);
  checks.push({
    key: 'credentials',
    label: '至少一把可用 key',
    level: usable > 0 ? 'ok' : 'fail',
    detail: usable > 0
      ? `${usable} 把可用（启用、未撤销、未过期）`
      : `台账 ${input.keys.length} 把，但没有一把可用——任何请求都会 401`,
    action: usable > 0 ? undefined : '签发一把 key；若台账本来为空，先确认宿主角色里有 infra:mcp:key:issue',
  });

  checks.push({
    key: 'productionWrite',
    label: '生产写禁令生效',
    level: input.productionWrite === PASS_STANCE ? 'ok' : 'fail',
    detail: `当前口径 ${input.productionWrite}`,
    action: input.productionWrite === PASS_STANCE ? undefined : '口径异常：生产写禁令是代码层硬约束，不应被配置改变',
  });

  if (input.canIssue === undefined) {
    checks.push({
      key: 'issuePermission',
      label: '签发权限',
      level: 'warn',
      detail: '无法判定（能力矩阵未返回调用者权限）',
    });
  } else {
    checks.push({
      key: 'issuePermission',
      label: '签发权限',
      level: input.canIssue ? 'ok' : 'warn',
      detail: input.canIssue
        ? '已授 infra:mcp:key:issue'
        : '未授 infra:mcp:key:issue：能看，但不能发新凭据',
      action: input.canIssue ? undefined : '让管理员在宿主角色里授予该权限串（先确认权限点本身已建）',
    });
  }

  checks.push({
    key: 'audit',
    label: '留档可追溯',
    level: input.auditRetentionDays >= 7 ? 'ok' : 'warn',
    detail: `保留 ${input.auditRetentionDays} 天${input.auditDurable === true
      ? '，已落库（重启不丢）'
      : input.auditDurable === false ? '，仅内存档（重启即丢）' : ''}`,
    action: input.auditRetentionDays >= 7 ? undefined : '保留期低于 7 天：事故复盘窗口不够',
  });

  // 2026-11-19 R40：liveCall 支持外部证据。为什么原来恒 warn：面板无法用真实 key 发一次
  // 请求（它刻意不持有明文），「端点真能应答」只能由 CLI probe 证明——没有回填通道时
  // 写成 ok 就是给了「已验证」的错觉。现在证据（粘贴的 probe 输出经 parseProbeOutput
  // 解析）在场时按证据判 pass/fail，detail 引用证据原文；无证据维持 warn 不变。
  // 这是面板 7 项体检最后一环的闭环，安全边界 = 只吃结果不吃密钥。
  const liveCallEvidence = input.liveCallEvidence ?? null;
  checks.push(liveCallEvidence
    ? {
      key: 'liveCall',
      label: '真实调用验证',
      level: liveCallEvidence.ok ? 'ok' : 'fail',
      detail: `按粘贴的 probe 结果判定：${liveCallEvidence.detail}`,
      action: liveCallEvidence.ok
        ? undefined
        : '按报错修正后重跑 probe，把新输出再粘贴回来更新这项判定',
    }
    : {
      key: 'liveCall',
      label: '真实调用验证',
      level: 'warn',
      detail: '面板不持有明文 key，无法代替客户端发一次真实请求',
      action: '用 mcp/infra-mcp-cli.mjs probe --url <endpoint> --token <key> --json 验证握手与工具面',
    });

  const verdict: DoctorLevel = checks.some((check) => check.level === 'fail')
    ? 'fail'
    : checks.some((check) => check.level === 'warn') ? 'warn' : 'ok';

  const failed = checks.filter((check) => check.level === 'fail').length;
  const warned = checks.filter((check) => check.level === 'warn').length;
  const summary = verdict === 'fail'
    ? `体检未通过：${failed} 项不合格${warned ? `，${warned} 项需注意` : ''}`
    : verdict === 'warn'
      ? `体检通过（${warned} 项需人工确认）`
      : '体检通过：端点、工具面、凭据与禁令均正常';

  return { verdict, checks, summary };
}
