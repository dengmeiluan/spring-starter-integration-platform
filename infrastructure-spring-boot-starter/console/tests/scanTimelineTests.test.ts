// 扫描态势区（2026-11-21，工蚁 W-SCAN）：定时扫描从黑箱到可见的契约与纯函数锁。
//
// 三块断言面：
// 1) 纯函数直跑（node --test）：徽标映射 / 态势行 join / 聚合 / 降级判定 /
//    快照归约 / localStorage 存取（mock storage 注入）；
// 2) 源码断言（仓库守卫范式，readFileSync + stripComments）：SourcesPage 接线、
//    相对时间/WS 订阅/落盘/诚实态文案在组件里真实存在（tsx 不能进 node runner，
//    只能锁源码）；
// 3) 词面同源：新徽标词面必须与 SourcesPage.scanLabel 同词——两套词迟早漂成
//    「图例说成功、态势说正常」的双真相。
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import {
  SCAN_SNAPSHOT_STORAGE_KEY,
  clearScanSnapshot,
  hasScanSignal,
  isScanSnapshotTerminal,
  loadScanSnapshot,
  reduceScanSnapshotEvent,
  saveScanSnapshot,
  scanPostureRows,
  scanPostureRowsOrdered,
  scanPostureSummary,
  scanSnapshotCounts,
  scanSnapshotStatusPresentation,
  scanStatusPresentation,
} from '../src/features/resource-locator/scanTimelineView.ts';
import type { ScanRefreshSnapshot } from '../src/features/resource-locator/scanTimelineView.ts';
import type {
  InfrastructureResourceScanCoverageVO,
  ResourceSourceDescriptor,
} from '../src/api/infrastructure.ts';

const sourceOf = (relative: string) => stripComments(readFileSync(
  new URL(relative, import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n'));

const timelineSource = sourceOf('../src/features/resource-locator/ScanTimeline.tsx');
const resourceQueriesSource = sourceOf('../src/features/resource-locator/resourceQueries.ts');
const badgeSource = sourceOf('../src/components/SemanticTag.tsx');
const sourcesPageSource = sourceOf('../src/pages/SourcesPage.tsx');

// ── 1. 徽标映射 ───────────────────────────────────────────────────────────

test('scanStatusPresentation：后端枚举四态映射，未知值落灰档不猜色', () => {
  assert.deepEqual(scanStatusPresentation('SUCCESS'), { tone: 'ok', label: '扫描成功' });
  assert.deepEqual(scanStatusPresentation('PARTIAL'), { tone: 'warn', label: '部分成功' });
  assert.deepEqual(scanStatusPresentation('FAILED'), { tone: 'error', label: '扫描失败' });
  // 未扫描（null）落灰档「尚未扫描」；后端将来新增枚举（如 'WEIRD'）灰档回显词面
  // （2026-12-02 与 locator 旧版合并：吞词面会伪装成「没扫过」，且不猜色）。
  assert.deepEqual(scanStatusPresentation(null), { tone: 'unknown', label: '尚未扫描' });
  assert.deepEqual(scanStatusPresentation(undefined), { tone: 'unknown', label: '尚未扫描' });
  assert.deepEqual(scanStatusPresentation('WEIRD'), { tone: 'unknown', label: 'WEIRD' });
});

test('徽标词面与 SourcesPage.scanLabel 同源同词（防双真相）', () => {
  for (const word of ['扫描成功', '部分成功', '扫描失败', '尚未扫描']) {
    assert.ok(
      sourcesPageSource.includes(`'${word}'`),
      `SourcesPage.scanLabel 词面缺「${word}」——被改动时两处词面会漂移`,
    );
    const inPresentation = Object.values({
      SUCCESS: scanStatusPresentation('SUCCESS'),
      PARTIAL: scanStatusPresentation('PARTIAL'),
      FAILED: scanStatusPresentation('FAILED'),
      NONE: scanStatusPresentation(null),
    }).some((item) => item.label === word);
    assert.ok(inPresentation, `scanStatusPresentation 词面缺「${word}」`);
  }
});

test('ScanStatusBadge 悬停：FAILED/PARTIAL 才出 Tooltip，errorCode 系细节如实拼装', () => {
  // 点形态走通用件（2026-12-02 单源）：tone→档位（error→err、unknown→灰）留在徽标侧，
  // 类名拼装与 <i> 渲染统一在 components/infraDot + components/StatusDot。
  assert.match(badgeSource, /function scanBadgeDotTone\(tone: ScanStatusTone\): string/, '徽标点档位映射缺失');
  assert.match(badgeSource, /tone === 'error' \? 'err' : tone === 'unknown' \? '' : tone/, 'error/unknown 档位映射被改');
  assert.match(badgeSource, /<StatusDot tone=\{scanBadgeDotTone\(presentation\.tone\)\} \/>/, '徽标点未走共享 StatusDot');
  const dotModule = readFileSync(new URL('../src/components/infraDot.ts', import.meta.url), 'utf8');
  assert.match(dotModule, /return modifier \? `infra-dot infra-dot-\$\{modifier\}` : 'infra-dot';/, '共享件的类名拼装不是 infra-dot 族');
  assert.match(
    badgeSource,
    /status === 'FAILED' \|\| status === 'PARTIAL'/,
    '失败细节悬停必须限定 FAILED/PARTIAL——SUCCESS 悬停是噪音',
  );
  assert.match(badgeSource, /错误码：\{errorCode\}/, 'errorCode 悬停缺失');
  // 后端没给的细节不编造：三细节全空时不得渲染 Tooltip（有 title 才包）
  assert.match(badgeSource, /if \(!detail\)/, '无细节时仍包 Tooltip——空悬停是不诚实的暗示');
});

// ── 2. 态势行模型与聚合 ────────────────────────────────────────────────────

const descriptor = (over: Partial<ResourceSourceDescriptor>): ResourceSourceDescriptor => ({
  sourceId: 'src-1',
  sourceLabel: '来源一',
  priority: 10,
  itemCount: 3,
  keywordFields: ['resourceName'],
  keywordMode: 'contains',
  rules: [],
  contract: '',
  ...over,
});

const coverage = (failureSources: InfrastructureResourceScanCoverageVO['failureSources']): InfrastructureResourceScanCoverageVO => ({
  registeredSourceCount: 2,
  successCount: 1,
  partialCount: 0,
  failedCount: 1,
  unscheduledCount: 0,
  failureSources,
});

test('scanPostureRows：failureSources 按 locatorConnectionId join 到来源行，无命中不编造', () => {
  const sources = [
    descriptor({ sourceId: 'alpha', sourceLabel: '甲源', scanStatus: 'FAILED', lastSuccessAt: '2026-11-20T10:00:00' }),
    descriptor({ sourceId: 'beta', sourceLabel: '乙源', scanStatus: 'SUCCESS' }),
  ];
  const rows = scanPostureRows(sources, coverage([{
    locatorConnectionId: 'alpha',
    status: 'FAILED',
    errorCode: 'CREDENTIAL_REJECTED',
    errorSummary: '只读凭据被回收',
    consecutiveFailures: 4,
  }]));
  assert.equal(rows.length, 2);
  assert.deepEqual(
    rows[0],
    {
      sourceId: 'alpha',
      sourceLabel: '甲源',
      status: 'FAILED',
      lastSuccessAt: '2026-11-20T10:00:00',
      lastAttemptAt: null,
      nextAttemptAt: null,
      errorCode: 'CREDENTIAL_REJECTED',
      errorSummary: '只读凭据被回收',
      consecutiveFailures: 4,
    },
  );
  // coverage 没命中乙源：细节字段全 null，不残留假值
  assert.equal(rows[1].errorCode, null);
  assert.equal(rows[1].errorSummary, null);
  assert.equal(rows[1].consecutiveFailures, null);
  // 无 coverage（options 失败/单源后端）时主数据仍在——细节是增强不是依赖
  const bare = scanPostureRows(sources, null);
  assert.equal(bare[0].status, 'FAILED');
  assert.equal(bare[0].errorCode, null);
  // scanStatus undefined（旧后端不下发该字段）归一为 null（未扫描档）
  const legacy = scanPostureRows([descriptor({ sourceId: 'gamma', scanStatus: undefined })], null);
  assert.equal(legacy[0].status, null);
});

test('scanPostureSummary：四档计数，null/未知值归「尚未扫描」', () => {
  const rows = scanPostureRows([
    descriptor({ sourceId: 'a', scanStatus: 'SUCCESS' }),
    descriptor({ sourceId: 'b', scanStatus: 'SUCCESS' }),
    descriptor({ sourceId: 'c', scanStatus: 'PARTIAL' }),
    descriptor({ sourceId: 'd', scanStatus: 'FAILED' }),
    descriptor({ sourceId: 'e' }),
  ], null);
  assert.deepEqual(scanPostureSummary(rows), {
    total: 5,
    success: 2,
    partial: 1,
    failed: 1,
    unscheduled: 1,
    stale: 0,
  });
});

test('scanPostureSummary：陈旧按「成功优先、否则最近尝试」算窗口；未扫/无时刻不计', () => {
  const now = Date.parse('2026-11-25T12:00:00Z');
  const rows = scanPostureRows([
    descriptor({ sourceId: 'old-success', scanStatus: 'SUCCESS', lastSuccessAt: '2026-11-25T11:00:00Z' }),
    descriptor({ sourceId: 'fresh-success', scanStatus: 'SUCCESS', lastSuccessAt: '2026-11-25T11:45:00Z' }),
    descriptor({ sourceId: 'partial-old', scanStatus: 'PARTIAL', lastAttemptAt: '2026-11-25T11:00:00Z' }),
    descriptor({ sourceId: 'partial-fresh', scanStatus: 'PARTIAL', lastAttemptAt: '2026-11-25T11:55:00Z' }),
    // 2.0.169：PARTIAL 参考时刻必须优先最近尝试——旧 last_success_at 不得把它判旧
    descriptor({ sourceId: 'partial-oldsuccess-recentattempt', scanStatus: 'PARTIAL',
      lastSuccessAt: '2026-11-25T10:00:00Z', lastAttemptAt: '2026-11-25T11:58:00Z' }),
    descriptor({ sourceId: 'failed-unknown', scanStatus: 'FAILED' }),
    descriptor({ sourceId: 'unscanned' }),
  ], null);
  const summary = scanPostureSummary(rows, now, 1800);
  assert.equal(summary.stale, 2, '60min 成功 + 60min 部分尝试=陈旧；PARTIAL 有近期尝试不算（即使旧成功）；无时刻不计');
  assert.equal(summary.partial, 3);
  assert.equal(summary.failed, 1);
  assert.equal(summary.unscheduled, 1);
  assert.equal(scanPostureSummary(rows, now, 7200).stale, 0, '窗口放大到 2h 后同一批不再算旧');
});

// ── 2b. 失败优先排序（波14 W-A7 任务2） ───────────────────────────────────

test('scanPostureRowsOrdered：失败优先 FAILED 提前、PARTIAL 次之，同档保序（稳定排序）', () => {
  const rows = scanPostureRows([
    descriptor({ sourceId: 's1', scanStatus: 'SUCCESS' }),
    descriptor({ sourceId: 'f1', scanStatus: 'FAILED' }),
    descriptor({ sourceId: 'p1', scanStatus: 'PARTIAL' }),
    descriptor({ sourceId: 's2', scanStatus: 'SUCCESS' }),
    descriptor({ sourceId: 'f2', scanStatus: 'FAILED' }),
    descriptor({ sourceId: 'u1' }), // 未扫描
  ], null);
  const ordered = scanPostureRowsOrdered(rows, true);
  // FAILED 最前、PARTIAL 次之；其余（SUCCESS/未扫描）保持目录相对顺序
  assert.deepEqual(ordered.map((row) => row.sourceId), ['f1', 'f2', 'p1', 's1', 's2', 'u1']);
  // 排序是拷贝：原数组不被原地改动（保序口径不被切换开关污染）
  assert.deepEqual(rows.map((row) => row.sourceId), ['s1', 'f1', 'p1', 's2', 'f2', 'u1']);
});

test('scanPostureRowsOrdered：failedFirst=false 引用原样返回（memo 依赖不因关闭而失效）', () => {
  const rows = scanPostureRows([descriptor({ sourceId: 'a' })], null);
  assert.equal(scanPostureRowsOrdered(rows, false), rows);
});

test('hasScanSignal：null=未扫描是有效信号；字段全缺且无 coverage 才降级', () => {
  // 旧后端：scanStatus/lastSuccessAt 两个字段都没下发 → 无信号（诚实态）
  assert.equal(hasScanSignal([descriptor({ scanStatus: undefined, lastSuccessAt: undefined })], null), false);
  assert.equal(hasScanSignal([], null), false);
  // 后端装配了扫描面：哪怕全部未扫描（null）也有信号
  assert.equal(hasScanSignal([descriptor({ scanStatus: null })], null), true);
  assert.equal(hasScanSignal([descriptor({ lastSuccessAt: '2026-11-20T10:00:00' })], null), true);
  // coverage 非 null 直接有信号（options 端点聚合成功）
  assert.equal(hasScanSignal([descriptor({ scanStatus: undefined })], coverage([])), true);
});

// ── 3. 快照归约 ───────────────────────────────────────────────────────────

const scanSourceEvent = (over: Partial<Parameters<typeof reduceScanSnapshotEvent>[1]>) => ({
  jobId: 'job-1',
  stage: 'SCAN_SOURCE',
  status: 'COMPLETED',
  sourceKey: 'alpha',
  sourceDisplayName: '甲源',
  elapsedMs: 1200,
  reasonCode: null,
  ...over,
});

test('reduceScanSnapshotEvent：以 SCAN_SOURCE 逐源事件为锚，连接任务事件不建锚', () => {
  // 连接刷新/验证任务没有 SCAN_SOURCE：无 current 时不建锚（返回 null）
  assert.equal(
    reduceScanSnapshotEvent(null, scanSourceEvent({ stage: 'DISCOVER_SOURCES', sourceKey: null })),
    null,
  );
  // 首个 SCAN_SOURCE 事件建锚并记 outcome
  const started = reduceScanSnapshotEvent(null, scanSourceEvent({ sourceKey: 'alpha' }));
  assert.ok(started);
  assert.equal(started.jobId, 'job-1');
  assert.equal(started.status, 'RUNNING');
  assert.deepEqual(started.sourceOutcomes, [{
    sourceKey: 'alpha',
    sourceDisplayName: '甲源',
    status: 'COMPLETED',
    reasonCode: null,
  }]);
  assert.deepEqual(scanSnapshotCounts(started), { success: 1, failed: 0 });
});

test('reduceScanSnapshotEvent：逐源失败记 outcome，job 终态落定 status/reasonCode/耗时', () => {
  let snapshot = reduceScanSnapshotEvent(null, scanSourceEvent({ sourceKey: 'alpha' }));
  snapshot = reduceScanSnapshotEvent(snapshot, scanSourceEvent({
    sourceKey: 'beta',
    sourceDisplayName: '乙源',
    status: 'FAILED',
    reasonCode: 'CREDENTIAL_REJECTED',
    elapsedMs: 3400,
  }));
  assert.deepEqual(scanSnapshotCounts(snapshot), { success: 1, failed: 1 });
  // job 级终态（sourceKey 空）：落定终态 + reasonCode + 最大耗时；stage 跟随 job 级事件
  const done = reduceScanSnapshotEvent(snapshot, scanSourceEvent({
    stage: 'RECONCILE_CATALOG',
    sourceKey: null,
    status: 'PARTIAL',
    reasonCode: 'PARTIAL_SOURCES_FAILED',
    elapsedMs: 5000,
  }));
  assert.equal(done.status, 'PARTIAL');
  assert.equal(done.reasonCode, 'PARTIAL_SOURCES_FAILED');
  assert.equal(done.elapsedMs, 5000);
  assert.equal(done.stage, 'RECONCILE_CATALOG');
  assert.ok(isScanSnapshotTerminal(done));
  // 终态快照不可再变：迟到的同 job 事件被丢弃（防终态被旧事件翻回进行中）
  const late = reduceScanSnapshotEvent(done, scanSourceEvent({ sourceKey: 'gamma', elapsedMs: 9999 }));
  assert.equal(late, done);
});

test('reduceScanSnapshotEvent：jobId 不匹配的并行事件忽略；终态后新任务重新锚定', () => {
  let snapshot = reduceScanSnapshotEvent(null, scanSourceEvent({ jobId: 'job-1', sourceKey: 'alpha' }));
  // 并行连接任务的进度事件（不同 jobId）：不推进快照
  const ignored = reduceScanSnapshotEvent(snapshot, scanSourceEvent({ jobId: 'job-2', sourceKey: null, stage: 'DISCOVER_SOURCES' }));
  assert.equal(ignored, snapshot);
  // job-1 终态 → 新一轮手动刷新（job-3）的首个 SCAN_SOURCE 事件重新锚定
  snapshot = reduceScanSnapshotEvent(snapshot, scanSourceEvent({
    jobId: 'job-1', stage: 'RECONCILE_CATALOG', sourceKey: null, status: 'COMPLETED', elapsedMs: 6000,
  }));
  assert.ok(isScanSnapshotTerminal(snapshot));
  const nextJob = reduceScanSnapshotEvent(snapshot, scanSourceEvent({
    jobId: 'job-3', sourceKey: 'alpha', elapsedMs: 100,
  }));
  assert.ok(nextJob);
  assert.equal(nextJob.jobId, 'job-3');
  assert.equal(nextJob.status, 'RUNNING');
  assert.deepEqual(nextJob.sourceOutcomes.length, 1);
});

test('scanSnapshotStatusPresentation：终态词面与连接任务终态视图同词', () => {
  assert.deepEqual(scanSnapshotStatusPresentation('COMPLETED'), { tone: 'success', label: '已完成' });
  assert.deepEqual(scanSnapshotStatusPresentation('PARTIAL'), { tone: 'warning', label: '部分完成' });
  assert.deepEqual(scanSnapshotStatusPresentation('CANCELLED'), { tone: 'warning', label: '已取消' });
  assert.deepEqual(scanSnapshotStatusPresentation('FAILED'), { tone: 'error', label: '未完成' });
  assert.deepEqual(scanSnapshotStatusPresentation('RUNNING'), { tone: 'info', label: '进行中' });
});

// ── 4. 本地快照存取（mock storage 注入，node 下无 window.localStorage） ────

/** 最小 storage 模拟：可注入预设内容/故障。 */
function mockStorage(initial: Record<string, string> = {}) {
  const store = new Map(Object.entries(initial));
  return {
    getItem: (key: string) => (store.has(key) ? (store.get(key) as string) : null),
    setItem: (key: string, value: string) => { store.set(key, value); },
    removeItem: (key: string) => { store.delete(key); },
    dump: () => store,
  };
}

const terminalSnapshot: ScanRefreshSnapshot = {
  jobId: 'job-1',
  capturedAt: '2026-11-21T09:30:00.000Z',
  status: 'COMPLETED',
  stage: 'RECONCILE_CATALOG',
  elapsedMs: 5230,
  reasonCode: null,
  sourceOutcomes: [
    { sourceKey: 'alpha', sourceDisplayName: '甲源', status: 'COMPLETED', reasonCode: null },
  ],
};

test('快照存取往返：save → load 结构相等；键为 infra.sources.scanSnapshot.v1', () => {
  const storage = mockStorage();
  saveScanSnapshot(terminalSnapshot, storage);
  assert.equal(storage.dump().size, 1);
  assert.ok(storage.dump().has(SCAN_SNAPSHOT_STORAGE_KEY));
  assert.deepEqual(loadScanSnapshot(storage), terminalSnapshot);
  clearScanSnapshot(storage);
  assert.equal(loadScanSnapshot(storage), null);
});

test('loadScanSnapshot 诚实降级：无数据/损坏 JSON/结构不符/读抛异常一律 null', () => {
  assert.equal(loadScanSnapshot(mockStorage()), null);
  assert.equal(loadScanSnapshot(mockStorage({ [SCAN_SNAPSHOT_STORAGE_KEY]: '{oops' })), null);
  // JSON 合法但不是快照结构（如被别的功能误写同键）：不得冒充快照
  assert.equal(loadScanSnapshot(mockStorage({ [SCAN_SNAPSHOT_STORAGE_KEY]: '{"foo":1}' })), null);
  const throwing = {
    getItem: () => { throw new Error('privacy mode'); },
    setItem: () => { throw new Error('quota'); },
    removeItem: () => { throw new Error('nope'); },
  };
  assert.equal(loadScanSnapshot(throwing), null);
  // 隐私模式写/清不炸：快照是增强，失去记忆不影响本次会话
  saveScanSnapshot(terminalSnapshot, throwing);
  clearScanSnapshot(throwing);
});

// ── 5. 源码断言：组件接线（tsx 进不了 node runner，只能锁源码） ────────────

test('SourcesPage 接线：态势区挂载在有来源目录的门内', () => {
  assert.match(
    sourcesPageSource,
    /import ScanTimeline from '\.\.\/features\/resource-locator\/ScanTimeline';/,
    'SourcesPage 缺 ScanTimeline import',
  );
  assert.match(
    sourcesPageSource,
    // 2026-12-02：态势区是**全量**来源的扫描汇总，判据改用 allOrdered（ordered 是筛选后的目录）。
    /allOrdered\.length \? \(\s*<ScanTimeline[\s\S]*?sources=\{allOrdered\}[\s\S]*?\/>\s*\) : null/,
    '态势区未挂载，或不在「有来源目录」门内（单源降级态不渲染态势）',
  );
  // 2026-11-25（2.0.161）：刷新陈旧是测试域重扫动作——入口只在持 refresh 权限的会话露出。
  assert.match(
    sourcesPageSource,
    /canRefresh=\{canRefresh\}/,
    '刷新陈旧入口必须按 infra:resource-locator:refresh 权限装配（不能对无权重放）',
  );
});

test('ScanTimeline：上次成功走 RelativeTime（相对时间主文案），WS 订阅→归约→终态落盘链路齐全', () => {
  // 相对时间：排障第一问是「多久没扫成」——RelativeTime 是全站口径（绝对时间进 Tooltip）
  assert.match(timelineSource, /<RelativeTime value=\{row\.lastSuccessAt\} \/>/, '上次成功未走 RelativeTime');
  assert.match(timelineSource, /title: '最近成功时间'/, '缺「最近成功时间」列标题');
  // WS 订阅：事件面过滤 + 复用连接页解析器（不抄第二份字段校验）
  assert.match(timelineSource, /event\.type !== 'INFRA_CONNECTION_PROGRESS'/, '未过滤 WS 事件类型');
  assert.match(
    timelineSource,
    /import \{ parseConnectionProgressEvent \} from '\.\.\/connections\/connectionProgress';/,
    '未复用 connectionProgress 解析器（第二真相源风险）',
  );
  assert.match(timelineSource, /reduceScanSnapshotEvent\(current, parsed\)/, 'WS 事件未接快照归约');
  // 终态落盘 + 初值读盘（页面重进可看的两条腿）
  assert.match(timelineSource, /saveScanSnapshot\(snapshot\)/, '终态快照未落盘 localStorage');
  assert.match(timelineSource, /useState<ScanRefreshSnapshot \| null>\(\(\) => loadScanSnapshot\(\)\)/, '初始快照未从 localStorage 读');
  // 口径标注：本地快照不是服务端事实，必须带时间戳口径
  assert.match(timelineSource, /本地快照 · \$\{formatDateTime\(snapshot\.capturedAt\)\}/, '缺「本地快照 · {时间}」口径标注');
  // 逐源 outcome / 阶段 / 耗时三要素回看
  assert.match(timelineSource, /sourceOutcomeStatusText\(outcome\.status\)/, '逐源 outcome 未渲染状态词');
  assert.match(timelineSource, /resourceScanStageLabel\(snapshot\.stage\)/, '阶段未按 stage label 渲染');
  assert.match(timelineSource, /formatDuration\(snapshot\.elapsedMs\)/, '耗时未走 formatDuration');
});

test('ScanTimeline 诚实降级：无扫描信号一句话说明，不摆空壳；不造轮扫倒计时', () => {
  assert.match(
    timelineSource,
    /定时扫描状态未下发/,
    '缺「定时扫描状态未下发」诚实态文案（后端未装配 Scheduler/字段缺失时的降级面）',
  );
  // 「下次扫描」的轮扫节奏时刻后端任何 VO 都不下发（scan_state 只有失败退避的
  // next_attempt_after）：不得出现轮扫倒计时**计算**（2026-11-22 波14 起失败退避的
  // 重试时刻是记录事实、随徽标悬停展示，不在「造倒计时」禁止之列——文案里说明
  // 「为什么不显示轮扫倒计时」也是诚实的）
  assert.doesNotMatch(
    timelineSource,
    /距下次扫描还有|countdown|nextScanAt|backoffUntil/,
    '出现了倒计时计算——后端无该字段，属虚构',
  );
  assert.match(timelineSource, /不展示轮扫倒计时/, '缺「为什么不显示轮扫倒计时」的诚实说明');
});

// ── 6. 波14 W-A7：读数常新（双通道重拉）+ 失败优先 ─────────────────────────

test('ScanTimeline 读数常新：Query 60s 可见态轮询 + 刷新任务锚定/终态事件触发重拉', () => {
  // 页面 KeepAlive 常驻，挂载拉一次 = 徽标陈旧数小时还像实时——双通道重拉是
  // 本页诚实纪律的硬约束。定时通道：60s interval（与后端 options 服务端缓存同节拍）
  assert.match(timelineSource, /useResourceOptions\(active, 60_000\)/, '缺 Query 60s 定时重拉配置');
  assert.match(resourceQueriesSource, /refetchIntervalInBackground:\s*false/, '隐藏页面仍在后台轮询');
  assert.match(resourceQueriesSource, /refetchInterval:\s*enabled \? refetchInterval : false/, 'KeepAlive 隐藏时未停止轮询');
  // 事件通道：coverage 只在资源刷新任务推进中变化——锚定（jobId 变化）与落终态
  // 两个时刻重拉，逐源事件不拉（308 源任务=308 次 GET 无意义）
  assert.match(timelineSource, /snapshot\.jobId !== mark\.jobId \|\| \(terminal && !mark\.terminal\)/, '缺事件触发重拉判据（锚定/终态）');
  // 数据时刻如实展示：头部「最后更新 HH:mm:ss」——读数是某个时刻的快照，不是实时流。
  // 2026-12-02 时间单源：墙钟组装收进 utils/datetime 的 formatClock（HH:mm:ss），
  // 这里锁「最后更新」标注仍在且经单源格式化。
  assert.match(timelineSource, /最后更新 \{formatClock\(coverageUpdatedAt\)\}/, '缺「最后更新 {HH:mm:ss}」（formatClock 单源）数据时刻标注');
});

test('ScanTimeline 失败优先：切换钮 + 计数徽标 + 偏好键 infra.scan.failedFirst.v1', () => {
  assert.match(timelineSource, /scanPostureRowsOrdered\(scanPostureRows\(sources, coverage\), failedFirst\)/, '态势行未走失败优先排序投影');
  assert.match(timelineSource, /aria-pressed=\{failedFirst\}/, '切换钮缺 aria-pressed（排序开关语义）');
  assert.match(timelineSource, /失败优先/, '缺「失败优先」切换钮');
  assert.match(timelineSource, /\{summary\.failed\.toLocaleString\(\)\} 失败/, '缺「N 失败」计数徽标（读数带同数）');
  assert.match(timelineSource, /'infra\.scan\.failedFirst\.v1'/, '偏好键字面量缺失（prefsKeys 已登记，此处锁消费）');
});

// ── 7. 波14 W-F11 任务3：失败源退避重试时刻（sources 端点波9 nextAttemptAt） ─

test('scanPostureRows：nextAttemptAt 从 sources 端点透传，undefined 归一 null', () => {
  // 波9 起 sources VO 下发 next_attempt_after（退避到期）；coverage.failureSources
  // 只有 errorCode 族——重试时刻与失败细节不同源，行模型两路合并、各自缺席不编造。
  const rows = scanPostureRows([
    descriptor({ sourceId: 'f1', scanStatus: 'FAILED', nextAttemptAt: '2026-11-22T10:30:00' }),
    descriptor({ sourceId: 's1', scanStatus: 'SUCCESS' }), // 旧后端不下发该字段=undefined
  ], null);
  assert.equal(rows[0].nextAttemptAt, '2026-11-22T10:30:00');
  assert.equal(rows[1].nextAttemptAt, null);
});

test('ScanStatusBadge 悬停补重试时刻：scanNextAttemptText 单源消费，无值不出行', () => {
  assert.match(badgeSource, /import \{ scanNextAttemptText \} from '\.\.\/features\/resource-locator\/resourceLocatorView';/, '未复用 scanNextAttemptText（重试文案第二真相源风险——资源详情扫描 tab 同函数）');
  assert.match(badgeSource, /scanNextAttemptText\(nextAttemptAt\)/, 'nextAttemptAt 未走人话文案');
  // 无值（null/过期/非法串→null）不渲染行：文案函数返回 null 时整行不进悬停
  assert.match(badgeSource, /if \(retryText\)/, '重试行不受 null 门控');
  // props 面：nextAttemptAt 是可选细节，默认 null（缺省即不出行）
  assert.match(badgeSource, /nextAttemptAt\?: string \| null;/);
});

test('ScanTimeline 接线：态势行把 nextAttemptAt 传给徽标（失败源悬停可见重试时刻）', () => {
  assert.match(timelineSource, /nextAttemptAt=\{row\.nextAttemptAt\}/, '徽标未收到退避到期时间');
});
