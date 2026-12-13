/**
 * 配置发布流（写路径）的纯函数层（2026-11-21 K2F：草稿 → diff 预览 → 校验门 → 受控发布）。
 *
 * <h3>定位：与查看器（ConfigContentDrawer）的分界</h3>
 * 查看器侧 contentValidator 的头注释自认「抽屉是查看器不是编辑器——校验只读不阻断」。
 * 编辑器**相反**：校验是门禁——error 级问题必须拦住发布按钮。两边的纪律都成立，
 * 分界就在本文件：编辑器侧复用同一个纯函数 validateConfigContent（不复制第二套判据），
 * 但在其结果上另立「能不能发」的裁决，不动查看器与其测试。
 *
 * <h3>为什么独立纯函数文件</h3>
 * 步骤守卫 / 冲突文案 / 回执归一 / 草稿对比这四件事的判据写错时表现都是「该拦没拦」
 * 或「把冲突伪装成网络错误」——比没有这个功能更危险。组件 import 了 antd 组件树
 * 无法被 node:test 直测（contentValidator.ts 同款裁决），全部收进本模块钉单测。
 *
 * <h3>diff 计算的裁决</h3>
 * 仓内已有的 diffView.diffLinesForView 只是**行筛选**（只看差异开关），行级 diff 一直
 * 由后端 /diff 端点计算——那是「跨环境两份已发布配置」的对比。编辑器的「草稿 vs 远端」
 * 草稿只在浏览器内存里，后端看不见，所以这里补**仓内第一套（也是唯一一套）本地行级
 * diff 纯函数**；渲染复用 ConfigDiffDrawer 的 .config-center-diff-* 类名体系，
 * 行 kind 用 EQUAL/ADDED/REMOVED/CHANGED（与 diffView.DiffLineKind 同词表，
 * 后端 ConfigDiffLine 的 SAME 在前端视图层无消费差异）。
 */
import type { ContentIssue } from './contentValidator.ts';

/* ── 步骤状态机 ─────────────────────────────────────────────────────── */

/** 写路径三步：编辑草稿 → 与远端对比预览 → 受控发布（确认弹层）。 */
export type PublishFlowStep = 'edit' | 'preview' | 'publish';

/**
 * 单向转移表：edit → preview → publish。publish 是终态（确认动作本身，无后继），
 * 返回 null 表示不可再进——把「线性三步、不许跳步也不许倒退成环」钉进类型外的运行时。
 */
export function nextPublishStep(step: PublishFlowStep): PublishFlowStep | null {
  if (step === 'edit') {
    return 'preview';
  }
  if (step === 'preview') {
    return 'publish';
  }
  return null;
}

/** UI 布尔态 → 步骤名（diffOpen=对比开关，confirmOpen=发布确认弹层）。 */
export function resolvePublishStep(opts: { diffOpen: boolean; confirmOpen: boolean }): PublishFlowStep {
  if (opts.confirmOpen) {
    return 'publish';
  }
  return opts.diffOpen ? 'preview' : 'edit';
}

/* ── 校验门 ─────────────────────────────────────────────────────────── */

/**
 * 校验门：无 error 级问题才许发布（warn/info 不拦——体检结论里它们是「建议」不是「事故」，
 * 与查看器侧「只读不阻断」的档位划分一致：那边什么都不拦，这边只拦 error）。
 */
export function canPublish(issues: readonly ContentIssue[]): boolean {
  return !issues.some((issue) => issue.level === 'error');
}

/**
 * 进入发布确认（preview→publish）的双重守卫：内容已变（没改就发是无效请求，
 * 还会白白推一版历史）且过了校验门。disabled 判据与确认弹层守卫同源，不会出现
 * 「按钮亮着、点了却被拦」的两张皮。
 */
export function canEnterPublishConfirm(opts: {
  contentChanged: boolean;
  issues: readonly ContentIssue[];
}): boolean {
  return opts.contentChanged && canPublish(opts.issues);
}

/** 草稿是否与远端快照不同（textarea 不改行尾符，严格不等即语义不等）。 */
export function contentChanged(draft: string, remote: string): boolean {
  return draft !== remote;
}

/* ── ETag 持有态 ────────────────────────────────────────────────────── */

/**
 * 远端快照的持有态：原文 + 打开（或重取）时的 ETag（= 服务端内容 md5，乐观锁 baseMd5
 * 的来源）+ 拉取时刻。编辑期间它**不动**——重取远端（409 冲突后）才整体替换，
 * 避免出现「草稿对比用新原文、发布校验用旧 ETag」的错配。
 */
export interface RemoteSnapshot {
  content: string;
  /** GET /config 的 ETag 响应头（axios 归一小写 etag）；拿不到为 null（旧网关无此头）。 */
  etag: string | null;
  /** 拉取时刻（Date.now()），仅供界面说明快照多新，不参与任何判定。 */
  fetchedAtEpochMs: number;
}

export function createRemoteSnapshot(content: string, etag: string | null): RemoteSnapshot {
  return { content, etag, fetchedAtEpochMs: Date.now() };
}

/* ── 冲突/拒发文案归一 ───────────────────────────────────────────────── */

/** 发布被拒的界面文案（黄条）；refetchable=该态下「重新拉取远端」动作有意义。 */
export interface PublishBlockNotice {
  title: string;
  description: string;
  refetchable: boolean;
}

/**
 * 发布失败 errorCode → 人话文案归一。输入是 api/configCenter 判别出的 domainCode
 * （'PUBLISH_CONFLICT' | 'PRODUCTION_PUBLISH_FORBIDDEN' | 其它/null）。
 * 409 与 403 的处置完全不同（前者重取再发、后者找宿主改配置），混成一句
 * 「发布失败请重试」会让 403 用户无限重试一个永远 403 的请求。
 */
export function publishBlockNotice(errorCode: string | null | undefined): PublishBlockNotice {
  if (errorCode === 'PUBLISH_CONFLICT') {
    return {
      title: '远端配置已被修改，这次发布被拒（409 冲突）',
      description: '打开编辑器之后，别人（或其它入口）已经发布了这份配置——你的草稿没有被覆盖。'
        + '点「重新拉取远端」取回最新原文与新 ETag，再对比一次差异后重新发布。',
      refetchable: true,
    };
  }
  if (errorCode === 'PRODUCTION_PUBLISH_FORBIDDEN') {
    return {
      title: '生产命名空间默认禁止发布',
      description: '生产命名空间默认禁止发布，需宿主开启 allow-publish-production（infrastructure 配置项）。'
        + '这不是权限问题，重试与授权都没有用——请联系宿主管理员。',
      refetchable: false,
    };
  }
  if (errorCode === 'PUBLIC_WRITE_FORBIDDEN') {
    // 2026-11-21 用户红线：public 是共享命名空间，写入即对所有环境生效——
    // 无任何开关可放行（与生产拒「找宿主开配置」的处置完全不同，必须分得开）。
    return {
      title: 'public 命名空间严格禁止写入',
      description: 'public 是共享命名空间，所有环境共用，写入会即时影响全部业务——'
        + '这里无条件禁写（无任何开关可放行）。请改在业务命名空间下发布。',
      refetchable: false,
    };
  }
  if (errorCode === 'MASKED_CONFIG_WRITE_FORBIDDEN') {
    return {
      title: '含已脱敏密钥 · 控制台锁定只读',
      description: '含已脱敏密钥 · 控制台锁定只读（防 ****** 覆盖或误删真实凭据）。当前配置包含服务端打码的 ****** 密钥（默认保护生产命名空间，若宿主显式开启全环境脱敏同样生效），请通过数据面控制台或安全流水线维护真实凭据。',
      refetchable: false,
    };
  }
  return {
    title: '发布请求失败',
    description: '这次发布没有成功（网络/服务端异常），内容未发布。可以直接重试；'
      + '反复失败时先确认服务端状态，不要盲目重发。',
    refetchable: false,
  };
}

/** 脱敏徽标与只读锁提示文案（仅生产默认脱敏 + 显式 maskAllSecrets 兜底）。 */
export interface MaskedConfigBadgeMeta {
  badge: string;
  alertTitle: string;
  alertDescription: string;
}

/**
 * 按服务端脱敏事实与环境语义归一脱敏提示：
 * - {@code masked !== true}：返回 {@code null}，不渲染脱敏徽标，qa/uat 保持完整编辑/发布/回滚/删除能力；
 * - 生产命名空间脱敏：展示「生产密钥脱敏」与生产只读锁说明；
 * - 非生产环境若服务端显式返回 {@code masked === true}（如宿主显式开启 {@code maskAllSecrets=true}）：
 *   展示「含脱敏密钥·只读」并同样锁定只读。
 */
export function resolveMaskedConfigBadge(opts: {
  masked?: boolean | null;
  isProduction?: boolean | null;
}): MaskedConfigBadgeMeta | null {
  if (opts.masked !== true) {
    return null;
  }
  if (opts.isProduction) {
    return {
      badge: '生产密钥脱敏',
      alertTitle: '生产密钥已脱敏 · 控制台锁定只读',
      alertDescription: '含已脱敏密钥 · 控制台锁定只读（防 ****** 覆盖或误删真实凭据）。生产命名空间下账号/密钥类配置项的值均已打码为 ******，编辑发布、一键回滚与删除均已禁用，键名与结构保持原样。',
    };
  }
  return {
    badge: '含脱敏密钥·只读',
    alertTitle: '含脱敏密钥 · 控制台锁定只读',
    alertDescription: '含已脱敏密钥 · 控制台锁定只读（防 ****** 覆盖或误删真实凭据）。当前配置包含服务端打码的 ****** 密钥，编辑发布、一键回滚与删除均已禁用，键名与结构保持原样。',
  };
}

/* ── 写侧预判（打开编辑抽屉时按命名空间属性提前示警，2026-11-21 写侧闭环） ── */

/**
 * public 命名空间判据（与服务端 DefaultInfrastructureConfigCenterService.isPublicNamespace
 * 三形态同源）：namespaceId 空串（Nacos 无 tenant 默认落 public）/ 字面 'public' /
 * 命名空间**显示名** 'public'。大小写不敏感。public 无条件禁写（用户红线）——
 * 编辑/新建入口在 public ns 一律置灰。
 */
export function isPublicNamespaceShape(
  namespaceId: string | null | undefined,
  namespaceName: string | null | undefined,
): boolean {
  const id = (namespaceId ?? '').trim().toLowerCase();
  if (id === '' || id === 'public') {
    return true;
  }
  return (namespaceName ?? '').trim().toLowerCase() === 'public';
}

/**
 * 打开编辑器前的静态预判提示：public 恒禁、生产默认禁——**不等 403 撞了才知道**。
 * 语气纪律：预判 ≠ 结论。生产开关状态前端拿不到（无暴露端点），文案必须带
 * 「以实际发布结果为准」的诚实口径；public 则是确定性禁令（服务端无条件拒）。
 * 返回 null 表示该命名空间无写侧风险提示（普通联调/测试环境，照常编辑）。
 */
export interface WritePrecheckNotice {
  title: string;
  description: string;
}

export function writePrecheckNotice(opts: {
  namespaceIsPublic: boolean;
  namespaceIsProduction: boolean;
}): WritePrecheckNotice | null {
  if (opts.namespaceIsPublic) {
    return {
      title: 'public 命名空间严格禁止写入',
      description: 'public 是共享命名空间，所有环境共用，服务端无条件拒绝发布'
        + '（无任何开关可放行）。此处编辑内容不会被允许发布，仅供查看草稿形态。',
    };
  }
  if (opts.namespaceIsProduction) {
    return {
      title: '生产命名空间：发布默认被拒',
      description: '生产命名空间默认禁写，仅当宿主显式开启 allow-publish-production 才放行'
        + '（开关状态前端不可见，以实际发布结果为准）。另外生产读侧通常开启脱敏——'
        + '脱敏内容发布恒冲突，本编辑器会直接禁发。',
    };
  }
  return null;
}

/* ── 发布回执归一 ───────────────────────────────────────────────────── */

/** 发布成功的回执（200 体 {namespaceId,group,dataId,md5,publishedAtEpochMs}）。 */
export interface PublishReceipt {
  namespaceId: string;
  group: string;
  dataId: string;
  md5: string;
  publishedAtEpochMs: number;
}

/**
 * 回体 → 回执：逐字段归一（null 容忍、数值防御），坐标缺省回落请求参数
 * （fetchConfigListeners 同款裁决——响应没回显也不至于拿到 undefined 坐标）。
 */
export function normalizePublishReceipt(
  raw: unknown,
  coords: { namespaceId: string; group: string; dataId: string },
): PublishReceipt {
  const body = (raw ?? {}) as Partial<PublishReceipt>;
  return {
    namespaceId: body.namespaceId ?? coords.namespaceId,
    group: body.group ?? coords.group,
    dataId: body.dataId ?? coords.dataId,
    md5: body.md5 ?? '',
    publishedAtEpochMs: Number(body.publishedAtEpochMs ?? 0),
  };
}

/* ── 灰度（beta）发布（2026-11-22 betaIps 全链）───────────────────────── */

/** 灰度 IP 上限（与服务端 BETA_IPS_MAX 同值钉死；v1 协议无上限，护栏防整网灰度）。 */
export const BETA_IPS_MAX = 20;

/**
 * 单个 IPv4 点分十进制判据（与服务端 normalizeBetaIps 同口径）：4 段、每段数字
 * 0-255、不许前导零（010 非规范形态）。IPv6/CIDR 不收——v1 betaIps 的语义是
 * 「客户端 IP 列表」，不是网段。
 */
export function isValidIPv4(value: string): boolean {
  const parts = value.split('.');
  if (parts.length !== 4) {
    return false;
  }
  return parts.every((part) => {
    if (!/^\d{1,3}$/.test(part)) {
      return false;
    }
    if (part.length > 1 && part.startsWith('0')) {
      return false;
    }
    return Number(part) <= 255;
  });
}

/** 灰度 IP tags 的裁决结果：可发布形态、非法项、去重后的合法列表。 */
export interface BetaIpsVerdict {
  /** 全部合法、非空、去重后 ≤BETA_IPS_MAX——可以携带 betaIps 发布。 */
  ok: boolean;
  /** 非法条目（原样保留，界面标红用）。 */
  invalid: string[];
  /** 合法条目去重保序。 */
  valid: string[];
  /** ok=false 的人话原因（按钮 title 用；ok=true 时为 null）。 */
  reason: string | null;
}

/**
 * 灰度 IP 列表裁决（纯函数，抽屉的 tags 输入直接喂）：逐条 trim、空串剔除（输入法
 * 残留）、合法 IPv4 收进 valid（去重保序）、非法收进 invalid。裁决口径与服务端
 * normalizeBetaIps 一致（两端契约：服务端还会再拒一遍——纵深）。
 */
export function verdictBetaIps(tags: readonly string[]): BetaIpsVerdict {
  const invalid: string[] = [];
  const valid: string[] = [];
  for (const raw of tags) {
    const tag = raw.trim();
    if (!tag) {
      continue;
    }
    if (isValidIPv4(tag)) {
      if (!valid.includes(tag)) {
        valid.push(tag);
      }
    } else {
      invalid.push(tag);
    }
  }
  if (invalid.length > 0) {
    return { ok: false, invalid, valid, reason: `存在 ${invalid.length} 个非法 IP（期望 IPv4 点分形态，如 10.0.0.1）` };
  }
  if (valid.length === 0) {
    return { ok: false, invalid, valid, reason: '灰度发布至少需要一个目标 IP' };
  }
  if (valid.length > BETA_IPS_MAX) {
    return { ok: false, invalid, valid, reason: `灰度 IP 超上限（${valid.length} > ${BETA_IPS_MAX}）` };
  }
  return { ok: true, invalid, valid, reason: null };
}

/**
 * 灰度门禁（与服务端守卫链同一判据，只是前端提前置灰——「红线对灰度同样生效」的
 * 前端面）：public 命名空间无条件拒（写红线，无开关）；生产命名空间默认拒
 * （allow-publish-production 同一门开关对灰度一体）。返回 null = 可灰度。
 *
 * <p>注意口径：这是**灰度入口**的置灰判据（提前示警），正式发布按钮维持既有行为
 * （服务端裁决 + precheck 示警）——灰度是新增能力，从第一天就按红线置灰；
 * 正式路径的交互改动不在本刀范围。
 */
export function betaGateBlocked(opts: {
  namespaceIsPublic?: boolean;
  namespaceIsProduction?: boolean;
}): string | null {
  if (opts.namespaceIsPublic === true) {
    return 'public 命名空间严格禁止写入——灰度同样是写，服务端无条件拒绝（无任何开关可放行）';
  }
  if (opts.namespaceIsProduction === true) {
    return '生产命名空间默认禁止发布——灰度同样是写，与正式发布同一门开关（allow-publish-production）';
  }
  return null;
}

/**
 * 审计 reason_code 是否灰度行：**精确等于** PUBLISH_BETA（与后端
 * REASON_CODE_PUBLISH_BETA 标记字面量逐字约定，成功灰度行只落这一个值）。
 * 此前用含式匹配（includes('BETA')）——未来新增含 BETA 字样的其它语义码
 * （如 BETA_DISABLED 之类的失败/撤销短码）会误亮灰度徽标，精确匹配防未来误亮。
 */
export function isBetaAuditReason(reasonCode: string | null | undefined): boolean {
  return reasonCode === 'PUBLISH_BETA';
}

/* ── 草稿 vs 远端的本地行级 diff ────────────────────────────────────── */

/** 与视图层 diffView.DiffLineKind 同词表（EQUAL 而非后端的 SAME——diffLinesForView 按它筛）。 */
export type DraftDiffKind = 'EQUAL' | 'ADDED' | 'REMOVED' | 'CHANGED';

/** 对比的一行（并排形态，与后端 ConfigDiffLine 同构；left/right 为 null 表示该侧没有这行）。 */
export interface DraftDiffLine {
  kind: DraftDiffKind;
  /** 1-based；该侧没有这行时为 0（渲染层 `leftNumber || ''` 同 ConfigDiffDrawer）。 */
  leftNumber: number;
  rightNumber: number;
  left: string | null;
  right: string | null;
}

/**
 * LCS 矩阵的行数上限：超过它的配置（两侧各 >4000 行）走朴素逐行对齐。
 * 4000² = 1600 万格 Int32Array（64MB 边缘）不值得——超长配置多是机器生成的大 JSON，
 * 逐行对齐的读法（同位行 EQUAL/CHANGED + 尾差 ADDED/REMOVED）足够人眼核对。
 * 阈值与查看器 STRUCTURED_LINE_LIMIT 同档（4000）。
 */
export const DIFF_LCS_LINE_LIMIT = 4000;

export function diffDraftAgainstRemote(remote: string, draft: string): DraftDiffLine[] {
  // CRLF 归一（contentValidator.contentLinesOf 同口径）：对比判定不受行尾符干扰
  const left = remote.split('\n').map((line) => line.replace(/\r$/, ''));
  const right = draft.split('\n').map((line) => line.replace(/\r$/, ''));
  if (left.length > DIFF_LCS_LINE_LIMIT || right.length > DIFF_LCS_LINE_LIMIT) {
    return naiveAlign(left, right);
  }
  return lcsAlign(left, right);
}

/** 草稿对比摘要：+N −N ~N 计数与「是否一处没动」（发布按钮的内容未变判据用 identical）。 */
export function summarizeDraftDiff(lines: readonly DraftDiffLine[]): {
  added: number;
  removed: number;
  changed: number;
  identical: boolean;
} {
  let added = 0;
  let removed = 0;
  let changed = 0;
  for (const line of lines) {
    if (line.kind === 'ADDED') {
      added += 1;
    } else if (line.kind === 'REMOVED') {
      removed += 1;
    } else if (line.kind === 'CHANGED') {
      changed += 1;
    }
  }
  return { added, removed, changed, identical: added + removed + changed === 0 };
}

/**
 * LCS 对齐（经典 DP + 回溯）：先产出 equal/del/ins 操作序列，再把相邻 del 块与 ins 块
 * 按位配对成 CHANGED（与后端 /diff 的行形态一致：改一行 = 一行并排而不是一删一增）。
 */
function lcsAlign(a: readonly string[], b: readonly string[]): DraftDiffLine[] {
  const n = a.length;
  const m = b.length;
  const width = m + 1;
  // dp[i*width+j] = a[i..] 与 b[j..] 的 LCS 长度；倒序填表。Int32Array 避免 1600 万个
  // 普通数组的双精度槽位（V8 下普通 number 数组按双精度存储，内存翻倍且更慢）。
  const dp = new Int32Array((n + 1) * width);
  for (let i = n - 1; i >= 0; i -= 1) {
    for (let j = m - 1; j >= 0; j -= 1) {
      dp[i * width + j] = a[i] === b[j]
        ? dp[(i + 1) * width + j + 1] + 1
        : Math.max(dp[(i + 1) * width + j], dp[i * width + j + 1]);
    }
  }
  type Op = { t: 'eq' | 'del' | 'ins'; i: number; j: number };
  const ops: Op[] = [];
  let i = 0;
  let j = 0;
  while (i < n && j < m) {
    if (a[i] === b[j]) {
      ops.push({ t: 'eq', i, j });
      i += 1;
      j += 1;
    } else if (dp[(i + 1) * width + j] >= dp[i * width + j + 1]) {
      ops.push({ t: 'del', i, j: 0 });
      i += 1;
    } else {
      ops.push({ t: 'ins', i: 0, j });
      j += 1;
    }
  }
  while (i < n) {
    ops.push({ t: 'del', i, j: 0 });
    i += 1;
  }
  while (j < m) {
    ops.push({ t: 'ins', i: 0, j });
    j += 1;
  }
  return assemble(ops, a, b);
}

/** 朴素对齐（超长配置降级）：同位行 EQUAL/CHANGED，长的尾巴整段 ADDED/REMOVED。 */
function naiveAlign(a: readonly string[], b: readonly string[]): DraftDiffLine[] {
  const out: DraftDiffLine[] = [];
  const shared = Math.min(a.length, b.length);
  for (let i = 0; i < shared; i += 1) {
    if (a[i] === b[i]) {
      out.push({ kind: 'EQUAL', leftNumber: i + 1, rightNumber: i + 1, left: a[i], right: b[i] });
    } else {
      out.push({ kind: 'CHANGED', leftNumber: i + 1, rightNumber: i + 1, left: a[i], right: b[i] });
    }
  }
  for (let i = shared; i < a.length; i += 1) {
    out.push({ kind: 'REMOVED', leftNumber: i + 1, rightNumber: 0, left: a[i], right: null });
  }
  for (let j = shared; j < b.length; j += 1) {
    out.push({ kind: 'ADDED', leftNumber: 0, rightNumber: j + 1, left: null, right: b[j] });
  }
  return out;
}

/** 操作序列 → 并排行：相邻的 del/ins 连续块按 min(长度) 配对为 CHANGED，余量落 ADDED/REMOVED。 */
function assemble(ops: ReadonlyArray<{ t: 'eq' | 'del' | 'ins'; i: number; j: number }>, a: readonly string[], b: readonly string[]): DraftDiffLine[] {
  const out: DraftDiffLine[] = [];
  let cursor = 0;
  while (cursor < ops.length) {
    const op = ops[cursor];
    if (op.t === 'eq') {
      out.push({ kind: 'EQUAL', leftNumber: op.i + 1, rightNumber: op.j + 1, left: a[op.i], right: b[op.j] });
      cursor += 1;
      continue;
    }
    // 收集连续的 del 块与紧随的 ins 块（LCS 回溯输出里 del 与 ins 只会以连续块交替出现）
    const dels: number[] = [];
    const ins: number[] = [];
    while (cursor < ops.length && ops[cursor].t === 'del') {
      dels.push(ops[cursor].i);
      cursor += 1;
    }
    while (cursor < ops.length && ops[cursor].t === 'ins') {
      ins.push(ops[cursor].j);
      cursor += 1;
    }
    const pairs = Math.min(dels.length, ins.length);
    for (let k = 0; k < pairs; k += 1) {
      out.push({ kind: 'CHANGED', leftNumber: dels[k] + 1, rightNumber: ins[k] + 1, left: a[dels[k]], right: b[ins[k]] });
    }
    for (let k = pairs; k < dels.length; k += 1) {
      out.push({ kind: 'REMOVED', leftNumber: dels[k] + 1, rightNumber: 0, left: a[dels[k]], right: null });
    }
    for (let k = pairs; k < ins.length; k += 1) {
      out.push({ kind: 'ADDED', leftNumber: 0, rightNumber: ins[k] + 1, left: null, right: b[ins[k]] });
    }
  }
  return out;
}
