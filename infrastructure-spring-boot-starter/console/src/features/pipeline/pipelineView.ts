/**
 * 「接入链路」监控页的纯投影层（2026-11-27）。
 *
 * 五段链路：实例解析 → 命名空间解析 → 连接解析（聚合 parseStatus）→ 连通验证 → 资源解析。
 * 数据全部来自既有只读接口（connections 列表 + 来源扫描状态），本模块只做
 * 「每段是否解析出来 / 是否失败 / 是否适用」的判定与聚合，判定口径在这里锁死、页面只渲染。
 *
 * 三态纪律（与项目既有判例一致）：
 * - null / 缺字段 = 未知（灰），不是 0，也不是失败；
 * - 有值但值表示失败（UNREACHABLE / METADATA_ONLY / resourceCount=0）= 失败或告警；
 * - DISABLED（未启用）单列灰色，不并入失败——它是有意不扫，不是坏了。
 *
 * 不适用（na）纪律（2026-11-27 用户判词「不是每类连接都需要每个环节的匹配」）：
 * - 产品没有连通验证器（connectivityStatus=UNSUPPORTED）→ 连通验证「不适用」；
 * - 产品没有任何扫描源登记 → 资源解析「无扫描源」；产品有源但本环境没接 → 「本环境未扫描」；
 * - 产品+环境有源但这连接实例对不上 → 「未匹配来源」（真·匹配不上，不是不适用）。
 * 不适用环节不参与漏斗分母，也不算「有缺口」。
 *
 * 归因（triage）：离线 / 未解析（聚合没产出或 ERROR）/ 仅元数据 / 连通失败 / 匹配不上 /
 * 未验证 / 正常——用户排查定位先看归因，不再需要自己合成五列。
 */

export type StageKey = 'instance' | 'namespace' | 'config' | 'connect' | 'resource';
export type StageStatus = 'ok' | 'warn' | 'fail' | 'unknown' | 'na';

export interface StageVerdict {
  status: StageStatus;
  /** 行内短标签（≤8 字），表格单元格直接显示。 */
  label: string;
  /** 悬停详情：为什么是这个状态。 */
  detail: string;
}

export interface ConnectionLike {
  connectionId?: string | null;
  displayName?: string | null;
  environment?: string | null;
  productType?: string | null;
  instanceId?: string | null;
  instanceName?: string | null;
  namespaceId?: string | null;
  namespaceName?: string | null;
  dataId?: string | null;
  parseStatus?: string | null;
  connectivityStatus?: string | null;
  healthState?: string | null;
  reasonCode?: string | null;
  lastVerifiedAt?: string | null;
  resourceCount?: number | null;
  stale?: boolean | null;
  sourceUpdatedAt?: string | null;
}

export interface ScanLike {
  /** 来源目录里的 sourceId（2026-11-28）：用于「去处置」深链到该来源。 */
  sourceId?: string | null;
  scanStatus?: string | null;
  errorCode?: string | null;
  lastAttemptAt?: string | null;
  /**
   * 连续失败次数（2026-11-28）：来源扫描侧的真实计数。
   * 生产实测存在连续失败 4288 次仍在被反复调度的连接——只看「失败」二字看不出
   * 是偶发还是长期无人干预，这个数字是判断「该下线/该改配置」的直接依据。
   */
  consecutiveFailures?: number | null;
}

/** 连接生命周期标签（2026-11-27 用户判词：识别到下线就直接打标、不再匹配）。 */
export type LifecycleState = 'ok' | 'degraded' | 'unreachable' | 'offline' | 'unknown';

export interface LifecycleVerdict {
  state: LifecycleState;
  label: string;
  detail: string;
  /** 是否应从匹配/分配中排除（下线=排除；不可达=保留但告警）。 */
  excludeFromMatching: boolean;
}

export interface PipelineRow {
  id: string;
  name: string;
  env: string;
  product: string;
  instanceName: string;
  namespaceId: string;
  parseStatus: string;
  connectivityStatus: string;
  healthState: string;
  reasonCode: string | null;
  lastVerifiedAt: string | null;
  resourceCount: number | null;
  scan: ScanLike | null;
  scanContext: ScanContext | null;
  stages: Record<StageKey, StageVerdict>;
  lifecycle: LifecycleVerdict;
  triage: Triage;
}

export const STAGE_ORDER: Array<{ key: StageKey; label: string; hint: string }> = [
  { key: 'instance', label: '实例解析', hint: '连接来自哪个实例（instanceId / instanceName）' },
  { key: 'namespace', label: '命名空间解析', hint: 'Nacos 命名空间（namespaceId / namespaceName）' },
  { key: 'config', label: '连接解析', hint: '连接聚合解析结果（parseStatus：SUCCESS / METADATA_ONLY / ERROR）' },
  { key: 'connect', label: '连通验证', hint: '只读连通验证（AVAILABLE / UNREACHABLE / 不适用）' },
  { key: 'resource', label: '资源解析', hint: '扫描生成的归属资源数（null=未知，0=零资源，不适用=未接入扫描）' },
];

const present = (v: string | null | undefined): boolean => Boolean(v && String(v).trim());

/** 扫描状态码 → 资源段判定。DISABLED 单独灰色（有意不扫），PARTIAL 告警。 */
export const scanVerdict = (scan: ScanLike | null): { status: StageStatus; label: string } | null => {
  if (!scan || (!scan.scanStatus && !scan.errorCode)) return null;
  const code = String(scan.errorCode || '').toUpperCase();
  if (code === 'SOURCE_DISABLED') return { status: 'unknown', label: '未启用' };
  if (code === 'SOURCE_UNREACHABLE' || code === 'SOURCE_TIMEOUT') return { status: 'fail', label: '扫描不可达' };
  if (code === 'READONLY_VERIFICATION_FAILED' || code === 'READONLY_CREDENTIAL_REQUIRED') {
    return { status: 'fail', label: '只读校验失败' };
  }
  if (code === 'SOURCE_PARTIAL') return { status: 'warn', label: '扫描部分' };
  if (code === 'SOURCE_DISCOVERY_EMPTY') return { status: 'warn', label: '枚举为空' };
  if (String(scan.scanStatus || '').toUpperCase() === 'SUCCESS') return { status: 'ok', label: '已扫描' };
  if (String(scan.scanStatus || '').toUpperCase() === 'FAILED') return { status: 'fail', label: '扫描失败' };
  if (String(scan.scanStatus || '').toUpperCase() === 'PARTIAL') return { status: 'warn', label: '扫描部分' };
  return { status: 'unknown', label: '未扫描' };
};

export interface ScanSourceLike extends ScanLike {
  productType?: string | null;
  environment?: string | null;
  instanceName?: string | null;
  sourceLabel?: string | null;
}

/** 来源口径的匹配上下文：区分「没有扫描源（不适用）」与「有源但对不上（真匹配不上）」。 */
export interface ScanContext {
  matched: ScanLike | null;
  /** 该产品在任意环境是否登记了扫描源。 */
  productSources: boolean;
  /** 该产品 + 本环境是否登记了扫描源（不论实例是否对上）。 */
  productEnvSources: boolean;
}

export const scanContextOf = (c: ScanMatchKey, sources: ReadonlyArray<ScanSourceLike>): ScanContext => {
  const product = String(c.productType || '').toUpperCase();
  const env = String(c.environment || '').toLowerCase();
  let productSources = false;
  let productEnvSources = false;
  for (const s of sources) {
    const sp = String(s.productType || '').toUpperCase();
    if (!product || sp !== product) continue;
    productSources = true;
    if (String(s.environment || '').toLowerCase() !== env) continue;
    productEnvSources = true;
  }
  return { matched: matchScan(c, sources), productSources, productEnvSources };
};

export const classify = (
  c: ConnectionLike,
  scan: ScanLike | null,
  scanContext?: ScanContext | null,
): Record<StageKey, StageVerdict> => {
  const instance: StageVerdict = present(c.instanceId) || present(c.instanceName)
    ? { status: 'ok', label: '已解析', detail: [c.instanceName, c.instanceId].filter(present).join(' / ') }
    : { status: 'unknown', label: '缺实例', detail: 'instanceId 与 instanceName 均缺失——无法回答「属于哪个实例」' };

  const namespace: StageVerdict = present(c.namespaceId) || present(c.namespaceName)
    ? { status: 'ok', label: '已解析', detail: [c.namespaceId, c.namespaceName].filter(present).join(' / ') }
    : { status: 'unknown', label: '缺命名空间', detail: 'namespaceId 与 namespaceName 均缺失' };

  const ps = String(c.parseStatus || '').toUpperCase();
  let config: StageVerdict;
  if (!ps) config = { status: 'unknown', label: '未产出', detail: '连接聚合没有产出解析状态（疑似未执行或漏解析）' };
  else if (ps === 'SUCCESS') config = { status: 'ok', label: '成功', detail: `dataId=${c.dataId || '-'}` };
  else if (ps === 'METADATA_ONLY') config = { status: 'warn', label: '仅元数据', detail: '聚合只解析出元数据（缺端点/凭据）——连接不可用' };
  else config = { status: 'fail', label: '解析失败', detail: `parseStatus=${ps}` };

  // 连通状态枚举以数据面为准（InfrastructureFacetValueRebuilder）：REACHABLE / AUTH_FAILED /
  // PERMISSION_LIMITED / NOT_VERIFIED / UNREACHABLE。此前只认 AVAILABLE（MCP 口径），
  // 169 条 REACHABLE 全落进 unknown → 显示「未验证」，用户点名的「可达但连不上」清单恒为 0。
  const cs = String(c.connectivityStatus || '').toUpperCase();
  let connect: StageVerdict;
  if (cs === 'AVAILABLE' || cs === 'REACHABLE') {
    connect = { status: 'ok', label: '可达', detail: `上次验证 ${c.lastVerifiedAt || '时间未知'}` };
  } else if (cs === 'AUTH_FAILED') {
    // 服务端已应答（TCP/TLS/HTTP 都通）但凭据被拒：与 connectionPagePresentation 同为 error 语义
    // （验证失败），但**不是网络不可达**——归入「可达但连不上」，不是「不可达」。
    connect = { status: 'fail', label: '认证失败', detail: `服务端已应答、凭据被拒${c.reasonCode ? `（${c.reasonCode}）` : ''}` };
  } else if (cs === 'PERMISSION_LIMITED') {
    connect = { status: 'warn', label: '权限受限', detail: `网络可达但只读权限受限${c.reasonCode ? `（${c.reasonCode}）` : ''}` };
  } else if (cs === 'UNREACHABLE') {
    const hs = String(c.healthState || '').toUpperCase();
    connect = {
      status: 'fail',
      label: '不可达',
      detail: `网络层连不上${c.reasonCode ? `（${c.reasonCode}）` : ''}${hs ? ` · 健康=${hs}` : ''}`,
    };
  } else if (cs === 'UNSUPPORTED') connect = { status: 'na', label: '不适用', detail: '该产品没有只读连通验证器——本环节不适用' };
  else connect = { status: 'unknown', label: '未验证', detail: '从未执行只读连通验证（生产环境不主动探测）' };

  const n = c.resourceCount;
  const sv = scanVerdict(scan);
  let resource: StageVerdict;
  if (typeof n === 'number' && n > 0) resource = { status: 'ok', label: `${n} 项`, detail: `归属资源 ${n} 项${sv ? ` · 扫描：${sv.label}` : ''}` };
  else if (typeof n === 'number' && n === 0) {
    resource = sv && sv.status === 'fail'
      ? { status: 'fail', label: '零资源', detail: `扫描失败（${scan?.errorCode || ''}），因此没有资源` }
      : { status: 'warn', label: '零资源', detail: '确实一个资源都没有（0 ≠ 未知）' };
  } else if (sv && sv.status === 'fail') {
    resource = { status: 'fail', label: sv.label, detail: `资源数未知 · 扫描失败：${scan?.errorCode || ''}` };
  } else if (sv && sv.status === 'unknown' && sv.label === '未启用') {
    resource = { status: 'unknown', label: '未启用', detail: '来源未启用，不参与扫描' };
  } else if (!sv && scanContext && !scanContext.productSources) {
    resource = { status: 'na', label: '无扫描源', detail: '该产品没有登记任何资源扫描源——本环节不适用' };
  } else if (!sv && scanContext && !scanContext.productEnvSources) {
    resource = { status: 'na', label: '本环境未扫描', detail: '该产品在其它环境有扫描源，本环境未接入扫描——本环节不适用' };
  } else if (!sv && scanContext && scanContext.productEnvSources) {
    resource = { status: 'fail', label: '未匹配来源', detail: '该产品+环境有扫描源，但没有任何来源对得上本连接的实例——真·匹配不上（不是不适用）' };
  } else {
    resource = { status: 'unknown', label: '未知', detail: '没有资源计数（源未扫描或无资源读权限）' };
  }

  return { instance, namespace, config, connect, resource };
};

export interface ScanMatchKey {
  productType?: string | null;
  environment?: string | null;
  instanceName?: string | null;
}

/**
 * 连接 ↔ 来源扫描状态匹配：来源规则里只有 product+environment（+实例名可空），
 * 按「产品 + 环境 + 实例名（都非空才参与）」匹配；同产品同环境多来源时取
 * 最近一次尝试的那条（lastAttemptAt 最大）。匹配不到返回 null（未知，不编造）。
 *
 * <p>2026-11-28 修：来源的 {@code instanceName} 来自 sourceLabel 第三段时是**注册别名**
 * （{@code tencent-qa}），与连接 {@code instanceName}（{@code qa2-config-nacos}）不同源，
 * 导致可达连接全被误判「未匹配来源」。现在优先用服务端下发的 {@code instanceNames}
 * （注册表行真实实例名集合）；命中任一即算匹配；集合为空时才回退旧字段。</p>
 */
export const matchScan = (
  c: ScanMatchKey,
  sources: ReadonlyArray<ScanLike & {
    productType?: string | null; environment?: string | null; instanceName?: string | null;
    instanceNames?: ReadonlyArray<string> | null;
    sourceLabel?: string | null; lastAttemptAt?: string | null;
  }>,
): ScanLike | null => {
  const product = String(c.productType || '').toUpperCase();
  const env = String(c.environment || '').toLowerCase();
  if (!product || !env) return null;
  const ci = String(c.instanceName || '');
  let best: (ScanLike & { lastAttemptAt?: string | null }) | null = null;
  for (const s of sources) {
    const sp = String(s.productType || '').toUpperCase();
    const se = String(s.environment || '').toLowerCase();
    if (sp !== product || se !== env) continue;
    const declared = Array.isArray(s.instanceNames)
      ? s.instanceNames.map((v) => String(v || '')).filter((v) => v.length > 0)
      : [];
    if (declared.length > 0) {
      // 有权威实例名集合：连接实例名必须在集合内（连接没写实例名时不排除）
      if (ci && !declared.includes(ci)) continue;
    } else {
      const si = String(s.instanceName || '');
      if (si && ci && si !== ci) continue;
    }
    if (!best || String(s.lastAttemptAt || '') > String(best.lastAttemptAt || '')) best = s;
  }
  return best;
};

export interface StageSummary {
  key: StageKey;
  label: string;
  /** 适用连接数（不适用 na 不计入分母）。 */
  total: number;
  ok: number;
  warn: number;
  fail: number;
  unknown: number;
  na: number;
}

export const summarizeStages = (rows: ReadonlyArray<PipelineRow>): StageSummary[] => STAGE_ORDER.map(({ key, label }) => {
  let ok = 0; let warn = 0; let fail = 0; let unknown = 0; let na = 0;
  for (const r of rows) {
    const s = r.stages[key].status;
    if (s === 'ok') ok += 1;
    else if (s === 'warn') warn += 1;
    else if (s === 'fail') fail += 1;
    else if (s === 'na') na += 1;
    else unknown += 1;
  }
  return { key, label, total: ok + warn + fail + unknown, ok, warn, fail, unknown, na };
});

/** 归因（排查定位的第一层）：用户不需要自己合成五列。 */
export type TriageKey = 'offline' | 'unparsed' | 'incomplete' | 'unreachable' | 'denied' | 'mismatch' | 'unverified' | 'ok';

export interface Triage {
  key: TriageKey;
  label: string;
  detail: string;
}

export const TRIAGE_ORDER: Array<{ key: TriageKey; label: string }> = [
  { key: 'offline', label: '已下线' },
  { key: 'unparsed', label: '未解析' },
  { key: 'incomplete', label: '仅元数据' },
  { key: 'unreachable', label: '连通失败' },
  { key: 'denied', label: '认证/权限受限' },
  { key: 'mismatch', label: '匹配不上' },
  { key: 'unverified', label: '未验证' },
  { key: 'ok', label: '正常' },
];

/**
 * 用户点名的两张清单（2026-11-27，用户判词「给我输出一个完整的连接可达但无法连接上的列表，
 * 然后还有连接不可达的」）。归因是「按为什么」分档，这两张是「按用户要什么」聚合：
 * - 可达但连不上：连通验证成功（connect=ok），但解析/结构/匹配阶段失败或仅元数据；
 * - 不可达：连通验证失败（triage=unreachable）或双证据已下线（该清单显式包含已下线行）。
 */
export type UserListKey = 'reachable-broken' | 'unreachable';

export const USER_LISTS: Array<{ key: UserListKey; label: string; hint: string }> = [
  {
    key: 'reachable-broken',
    label: '可达但连不上',
    hint: '网络到得了服务端、但拿不到可用数据：认证被拒/权限受限，或解析/结构/匹配失败、仅元数据',
  },
  {
    key: 'unreachable',
    label: '不可达',
    hint: '网络层连不上（TARGET_UNREACHABLE/超时），或连通+扫描双证据判定已下线（此清单包含已下线行）',
  },
];

export const matchesUserList = (
  row: { stages: Record<StageKey, StageVerdict>; lifecycle: LifecycleVerdict; triage: Triage },
  key: UserListKey,
): boolean => {
  if (key === 'unreachable') {
    return row.triage.key === 'unreachable' || row.lifecycle.state === 'offline';
  }
  if (row.lifecycle.state === 'offline') {
    return false;
  }
  // 「可达但连不上」= 网络到得了服务端、但拿不到可用数据：既含纯成功但解析/匹配坏
  // （connect=ok → unparsed/incomplete/mismatch），也含认证被拒/权限受限（connect=warn →
  // denied：服务端已应答）。后者此前被排除，导致 ES 等 AUTH_FAILED 行两边清单都不落。
  if (row.triage.key === 'denied') {
    return true;
  }
  if (row.stages.connect.status !== 'ok') {
    return false;
  }
  return row.triage.key === 'unparsed' || row.triage.key === 'incomplete' || row.triage.key === 'mismatch';
};

export const userListCounts = (
  rows: ReadonlyArray<{ stages: Record<StageKey, StageVerdict>; lifecycle: LifecycleVerdict; triage: Triage }>,
): Record<UserListKey, number> => {
  const counts: Record<UserListKey, number> = { 'reachable-broken': 0, unreachable: 0 };
  for (const row of rows) {
    for (const { key } of USER_LISTS) {
      if (matchesUserList(row, key)) {
        counts[key] += 1;
      }
    }
  }
  return counts;
};

export const triageOf = (row: {
  stages: Record<StageKey, StageVerdict>;
  lifecycle: LifecycleVerdict;
  parseStatus: string;
}): Triage => {
  const { stages, lifecycle } = row;
  if (lifecycle.state === 'offline') {
    return { key: 'offline', label: '已下线', detail: lifecycle.detail };
  }
  const ps = String(row.parseStatus || '').toUpperCase();
  if (!ps) {
    return { key: 'unparsed', label: '未解析', detail: '连接聚合没有产出解析状态（疑似未执行或漏解析）' };
  }
  if (stages.config.status === 'fail') {
    return { key: 'unparsed', label: '未解析', detail: stages.config.detail };
  }
  if (stages.config.status === 'warn') {
    return { key: 'incomplete', label: '仅元数据', detail: stages.config.detail };
  }
  // 网络可达但数据拿不到：认证被拒 / 只读权限受限——服务端已回答（握手到了）但拿不到数据，
  // 属用户清单「可达但连不上」，不是「连不上网络」。必须在 connect=fail 判定之前拦下：
  // AUTH_FAILED 是 fail 语义（验证失败），但绝不能归成「连通失败/不可达」。
  if (stages.connect.label === '认证失败' || stages.connect.label === '权限受限') {
    return { key: 'denied', label: stages.connect.label, detail: stages.connect.detail };
  }
  if (stages.connect.status === 'fail') {
    return { key: 'unreachable', label: '连通失败', detail: stages.connect.detail };
  }
  if (stages.resource.status === 'fail' && stages.resource.label === '未匹配来源') {
    return { key: 'mismatch', label: '匹配不上', detail: stages.resource.detail };
  }
  if (stages.resource.status === 'fail') {
    return { key: 'unreachable', label: '扫描失败', detail: stages.resource.detail };
  }
  if (stages.resource.status === 'warn' && stages.resource.label === '零资源') {
    return { key: 'mismatch', label: '零资源', detail: stages.resource.detail };
  }
  const applicable = Object.values(stages).filter((s) => s.status !== 'na');
  if (applicable.length && applicable.every((s) => s.status === 'ok')) {
    return { key: 'ok', label: '正常', detail: '所有适用环节均正常' };
  }
  return { key: 'unverified', label: '未验证', detail: '尚无连通/扫描证据（生产环境不主动探测）' };
};

export interface PipelineFilters {
  environments?: string[];
  productTypes?: string[];
  keyword?: string;
  /** 只看有缺口（warn/fail/unknown 任一；不适用 na 不算缺口）。 */
  onlyGaps?: boolean;
  /** 只看某一阶段出问题的行（不适用行不算）。 */
  stage?: StageKey | null;
  /** 只看这些归因（empty=全部）。 */
  attributions?: TriageKey[];
  /** 只看「已下线」（默认排除下线行）。 */
  onlyOffline?: boolean;
  /** 显示已下线行（默认 false=下线即不参与当前视图/匹配）。 */
  includeOffline?: boolean;
  /** 用户点名清单（2026-11-27）：可达但连不上 / 不可达；与归因筛选互不替代。 */
  userList?: UserListKey | null;
}

export const applyFilters = (rows: ReadonlyArray<PipelineRow>, f: PipelineFilters): PipelineRow[] => {
  const kw = (f.keyword || '').trim().toLowerCase();
  return rows.filter((r) => {
    if (f.userList) {
      // 清单显式包含「已下线」（不可达清单靠双证据识别），不受 includeOffline 默认排除影响
      if (!matchesUserList(r, f.userList)) return false;
    } else {
      if (f.onlyOffline) return r.lifecycle.state === 'offline';
      if (!f.includeOffline && r.lifecycle.state === 'offline') return false;
    }
    if (f.environments?.length && !f.environments.includes(r.env)) return false;
    if (f.productTypes?.length && !f.productTypes.includes(r.product)) return false;
    if (kw && !(`${r.name} ${r.instanceName} ${r.namespaceId}`.toLowerCase().includes(kw))) return false;
    if (f.attributions?.length && !f.attributions.includes(r.triage.key)) return false;
    if (f.stage) {
      const s = r.stages[f.stage].status;
      if (s !== 'warn' && s !== 'fail' && s !== 'unknown') return false;
    }
    if (f.onlyGaps) {
      const any = STAGE_ORDER.some(({ key }) => {
        const s = r.stages[key].status;
        return s === 'warn' || s === 'fail' || s === 'unknown';
      });
      if (!any) return false;
    }
    return true;
  });
};

/**
 * 生命周期判定（保守，只用既有事实）：
 * - 下线：连通验证不可达 **且** 扫描同样不可达/超时（两条独立证据同时指向环境消失）；
 *   资源段「未匹配来源（真·匹配不上）」「零资源」是归属问题，不是环境消失，不升级下线；
 * - 未验证但扫描已不可达/超时：标「不可达」（单证据，不升级为下线）；
 * - 仅连通不可达：标「降级」；两者都正常：ok；全程未验证且无扫描失败：unknown。
 */
export const lifecycleOf = (row: { stages: Record<StageKey, StageVerdict>; scan: ScanLike | null }): LifecycleVerdict => {
  // 「网络层不可达」才升级降级/下线；AUTH_FAILED（服务端已应答、凭据被拒）虽 connect=fail，
  // 但主机活着，不能当环境消失——否则会误判 offline 并从匹配中剔除。
  const connectUnreachable = row.stages.connect.status === 'fail' && row.stages.connect.label === '不可达';
  const scanCode = String(row.scan?.errorCode || '').toUpperCase();
  const resourceFail = row.stages.resource.status === 'fail';
  const resourceLabel = row.stages.resource.label;
  const scanFail = scanCode === 'SOURCE_UNREACHABLE' || scanCode === 'SOURCE_TIMEOUT'
    || (resourceFail && resourceLabel !== '未匹配来源' && resourceLabel !== '零资源');
  if (connectUnreachable && scanFail) {
    return { state: 'offline', label: '已下线', excludeFromMatching: true, detail: `连通不可达且扫描失败（${scanCode || row.stages.resource.label}）——两条独立证据指向该环境已消失，默认不参与本页链路匹配（扫描/来源匹配规则不受影响）` };
  }
  if (connectUnreachable) {
    return { state: 'degraded', label: '不可达', excludeFromMatching: false, detail: '连通验证不可达（扫描尚未失败）——排查中，仍保留匹配' };
  }
  if (scanFail) {
    return { state: 'unreachable', label: '扫描失败', excludeFromMatching: false, detail: `扫描失败（${scanCode || row.stages.resource.label}），连通尚未验证` };
  }
  if (row.stages.connect.status === 'ok' || row.stages.resource.status === 'ok') {
    return { state: 'ok', label: '在役', excludeFromMatching: false, detail: '连通或资源证据正常' };
  }
  return { state: 'unknown', label: '未验证', excludeFromMatching: false, detail: '尚无连通/扫描证据' };
};

export const toPipelineRow = (
  c: ConnectionLike,
  scan: ScanLike | null,
  scanContext?: ScanContext | null,
): PipelineRow => {
  const stages = classify(c, scan, scanContext);
  const lifecycle = lifecycleOf({ stages, scan });
  const parseStatus = String(c.parseStatus || '');
  return {
    id: String(c.connectionId || c.displayName || ''),
    name: String(c.displayName || c.connectionId || ''),
    env: String(c.environment || ''),
    product: String(c.productType || ''),
    instanceName: String(c.instanceName || ''),
    namespaceId: String(c.namespaceId || c.namespaceName || ''),
    parseStatus,
    connectivityStatus: String(c.connectivityStatus || ''),
    healthState: String(c.healthState || ''),
    reasonCode: c.reasonCode || null,
    lastVerifiedAt: c.lastVerifiedAt || null,
    resourceCount: typeof c.resourceCount === 'number' ? c.resourceCount : null,
    scan,
    scanContext: scanContext ?? null,
    stages,
    lifecycle,
    triage: triageOf({ stages, lifecycle, parseStatus }),
  };
};
