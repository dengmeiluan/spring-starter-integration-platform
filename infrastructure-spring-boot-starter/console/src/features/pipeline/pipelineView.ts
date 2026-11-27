/**
 * 「接入链路」监控页的纯投影层（2026-11-27）。
 *
 * 五段链路：实例解析 → 命名空间解析 → 配置解析 → 连接解析（连通）→ 资源解析。
 * 数据全部来自既有只读接口（connections 列表 + 来源扫描状态），本模块只做
 * 「每段是否解析出来 / 是否失败」的判定与聚合，判定口径在这里锁死、页面只渲染。
 *
 * 三态纪律（与项目既有判例一致）：
 * - null / 缺字段 = 未知（灰），不是 0，也不是失败；
 * - 有值但值表示失败（UNREACHABLE / METADATA_ONLY / resourceCount=0）= 失败或告警；
 * - DISABLED（未启用）单列灰色，不并入失败——它是有意不扫，不是坏了。
 */

export type StageKey = 'instance' | 'namespace' | 'config' | 'connect' | 'resource';
export type StageStatus = 'ok' | 'warn' | 'fail' | 'unknown';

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
  scanStatus?: string | null;
  errorCode?: string | null;
  lastAttemptAt?: string | null;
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
  stages: Record<StageKey, StageVerdict>;
  lifecycle: LifecycleVerdict;
}

export const STAGE_ORDER: Array<{ key: StageKey; label: string; hint: string }> = [
  { key: 'instance', label: '实例解析', hint: '连接来自哪个实例（instanceId / instanceName）' },
  { key: 'namespace', label: '命名空间解析', hint: 'Nacos 命名空间（namespaceId / namespaceName）' },
  { key: 'config', label: '配置解析', hint: '连接配置文件是否解析成功（SUCCESS；METADATA_ONLY=仅元数据）' },
  { key: 'connect', label: '连接解析', hint: '只读连通验证（AVAILABLE / UNREACHABLE / 未验证）' },
  { key: 'resource', label: '资源解析', hint: '扫描生成的归属资源数（null=未知，0=零资源）' },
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
  if (String(scan.scanStatus || '').toUpperCase() === 'SUCCESS') return { status: 'ok', label: '已扫描' };
  if (String(scan.scanStatus || '').toUpperCase() === 'FAILED') return { status: 'fail', label: '扫描失败' };
  if (String(scan.scanStatus || '').toUpperCase() === 'PARTIAL') return { status: 'warn', label: '扫描部分' };
  return { status: 'unknown', label: '未扫描' };
};

export const classify = (c: ConnectionLike, scan: ScanLike | null): Record<StageKey, StageVerdict> => {
  const instance: StageVerdict = present(c.instanceId) || present(c.instanceName)
    ? { status: 'ok', label: '已解析', detail: [c.instanceName, c.instanceId].filter(present).join(' / ') }
    : { status: 'unknown', label: '缺实例', detail: 'instanceId 与 instanceName 均缺失——无法回答「属于哪个实例」' };

  const namespace: StageVerdict = present(c.namespaceId) || present(c.namespaceName)
    ? { status: 'ok', label: '已解析', detail: [c.namespaceId, c.namespaceName].filter(present).join(' / ') }
    : { status: 'unknown', label: '缺命名空间', detail: 'namespaceId 与 namespaceName 均缺失' };

  const ps = String(c.parseStatus || '').toUpperCase();
  let config: StageVerdict;
  if (!ps) config = { status: 'unknown', label: '未知', detail: '没有解析状态' };
  else if (ps === 'SUCCESS') config = { status: 'ok', label: '成功', detail: `dataId=${c.dataId || '-'}` };
  else if (ps === 'METADATA_ONLY') config = { status: 'warn', label: '仅元数据', detail: '配置文件只能解析出元数据（缺端点/凭据）——连接不可用' };
  else config = { status: 'fail', label: '解析失败', detail: `parseStatus=${ps}` };

  const cs = String(c.connectivityStatus || '').toUpperCase();
  let connect: StageVerdict;
  if (cs === 'AVAILABLE') connect = { status: 'ok', label: '可达', detail: `上次验证 ${c.lastVerifiedAt || '时间未知'}` };
  else if (cs === 'UNREACHABLE') {
    const hs = String(c.healthState || '').toUpperCase();
    connect = {
      status: 'fail',
      label: '不可达',
      detail: `连通验证失败${c.reasonCode ? `（${c.reasonCode}）` : ''}${hs ? ` · 健康=${hs}` : ''}`,
    };
  } else if (cs === 'UNSUPPORTED') connect = { status: 'unknown', label: '不适用', detail: '该产品没有连通验证器' };
  else connect = { status: 'unknown', label: '未验证', detail: '从未执行只读连通验证（NOT_VERIFIED）' };

  const n = c.resourceCount;
  const sv = scanVerdict(scan);
  let resource: StageVerdict;
  if (typeof n === 'number' && n > 0) resource = { status: 'ok', label: `${n} 项`, detail: `归属资源 ${n} 项${sv ? ` · 扫描：${sv.label}` : ''}` };
  else if (typeof n === 'number' && n === 0) {
    resource = sv && sv.status === 'fail'
      ? { status: 'fail', label: '零资源', detail: `扫描失败（${scan?.errorCode || ''}），因此没有资源` }
      : { status: 'warn', label: '零资源', detail: '确实一个资源都没有（0 ≠ 未知）' };
  } else {
    resource = sv && sv.status === 'fail'
      ? { status: 'fail', label: sv.label, detail: `资源数未知 · 扫描失败：${scan?.errorCode || ''}` }
      : sv && sv.status === 'unknown' && sv.label === '未启用'
        ? { status: 'unknown', label: '未启用', detail: '来源未启用，不参与扫描' }
        : { status: 'unknown', label: '未知', detail: '没有资源计数（源未扫描或无资源读权限）' };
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
 */
export const matchScan = (
  c: ScanMatchKey,
  sources: ReadonlyArray<ScanLike & { productType?: string | null; environment?: string | null; instanceName?: string | null; sourceLabel?: string | null; lastAttemptAt?: string | null }>,
): ScanLike | null => {
  const product = String(c.productType || '').toUpperCase();
  const env = String(c.environment || '').toLowerCase();
  if (!product || !env) return null;
  let best: (ScanLike & { lastAttemptAt?: string | null }) | null = null;
  for (const s of sources) {
    const sp = String(s.productType || '').toUpperCase();
    const se = String(s.environment || '').toLowerCase();
    if (sp !== product || se !== env) continue;
    const si = String(s.instanceName || '');
    const ci = String(c.instanceName || '');
    if (si && ci && si !== ci) continue;
    if (!best || String(s.lastAttemptAt || '') > String(best.lastAttemptAt || '')) best = s;
  }
  return best;
};

export interface StageSummary {
  key: StageKey;
  label: string;
  total: number;
  ok: number;
  warn: number;
  fail: number;
  unknown: number;
}

export const summarizeStages = (rows: ReadonlyArray<PipelineRow>): StageSummary[] => STAGE_ORDER.map(({ key, label }) => {
  let ok = 0; let warn = 0; let fail = 0; let unknown = 0;
  for (const r of rows) {
    const s = r.stages[key].status;
    if (s === 'ok') ok += 1;
    else if (s === 'warn') warn += 1;
    else if (s === 'fail') fail += 1;
    else unknown += 1;
  }
  return { key, label, total: rows.length, ok, warn, fail, unknown };
});

export interface PipelineFilters {
  environments?: string[];
  productTypes?: string[];
  keyword?: string;
  /** 只看有缺口（warn/fail/unknown 任一）的行。 */
  onlyGaps?: boolean;
  /** 只看某一阶段出问题的行。 */
  stage?: StageKey | null;
  /** 只看「已下线」（默认排除下线行）。 */
  onlyOffline?: boolean;
  /** 显示已下线行（默认 false=下线即不参与当前视图/匹配）。 */
  includeOffline?: boolean;
}

export const applyFilters = (rows: ReadonlyArray<PipelineRow>, f: PipelineFilters): PipelineRow[] => {
  const kw = (f.keyword || '').trim().toLowerCase();
  return rows.filter((r) => {
    if (f.onlyOffline) return r.lifecycle.state === 'offline';
    if (!f.includeOffline && r.lifecycle.state === 'offline') return false;
    if (f.environments?.length && !f.environments.includes(r.env)) return false;
    if (f.productTypes?.length && !f.productTypes.includes(r.product)) return false;
    if (kw && !(`${r.name} ${r.instanceName} ${r.namespaceId}`.toLowerCase().includes(kw))) return false;
    if (f.stage) {
      const s = r.stages[f.stage].status;
      if (s === 'ok') return false;
    }
    if (f.onlyGaps) {
      const any = STAGE_ORDER.some(({ key }) => r.stages[key].status !== 'ok');
      if (!any) return false;
    }
    return true;
  });
};

/**
 * 生命周期判定（保守，只用既有事实）：
 * - 下线：连通验证不可达 **且** 扫描同样不可达/超时（两条独立证据同时指向环境消失）；
 * - 未验证但扫描已不可达/超时：标「不可达」（单证据，不升级为下线）；
 * - 仅连通不可达：标「降级」；两者都正常：ok；全程未验证且无扫描失败：unknown。
 */
export const lifecycleOf = (row: { stages: Record<StageKey, StageVerdict>; scan: ScanLike | null }): LifecycleVerdict => {
  const connectFail = row.stages.connect.status === 'fail';
  const scanCode = String(row.scan?.errorCode || '').toUpperCase();
  const scanFail = scanCode === 'SOURCE_UNREACHABLE' || scanCode === 'SOURCE_TIMEOUT' || row.stages.resource.status === 'fail';
  if (connectFail && scanFail) {
    return { state: 'offline', label: '已下线', excludeFromMatching: true, detail: `连通不可达且扫描失败（${scanCode || row.stages.resource.label}）——两条独立证据指向该环境已消失，默认不参与匹配` };
  }
  if (connectFail) {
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
): PipelineRow => ({
  id: String(c.connectionId || c.displayName || ''),
  name: String(c.displayName || c.connectionId || ''),
  env: String(c.environment || ''),
  product: String(c.productType || ''),
  instanceName: String(c.instanceName || ''),
  namespaceId: String(c.namespaceId || c.namespaceName || ''),
  parseStatus: String(c.parseStatus || ''),
  connectivityStatus: String(c.connectivityStatus || ''),
  healthState: String(c.healthState || ''),
  reasonCode: c.reasonCode || null,
  lastVerifiedAt: c.lastVerifiedAt || null,
  resourceCount: typeof c.resourceCount === 'number' ? c.resourceCount : null,
  scan,
  stages: classify(c, scan),
  lifecycle: lifecycleOf({ stages: classify(c, scan), scan }),
});
