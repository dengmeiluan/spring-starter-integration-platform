// 资源分布可视化三件套（2026-11-21 波7 K5，用户令「聚合识别做到极致」）的 spec。
//
// 覆盖：
// ① 规模直方图桶归一（固定桶序重排 / 缺席→null 诚实 / 非法行剔除 / 同桶合并 /
//    share+barPercent 归一 / 未知桶缀尾）；
// ② 矩阵 pivot（稀疏 cells→行列矩阵+双侧合计+排序 / 非法格剔除 / 枢轴不变量）；
// ③ 矩阵格 tone 分档阈值（空/低/中/高）；
// ④ 跨源收养视图模型（单源组过滤 / sourceCount 排序 / memberTotal / provider 徽标 tone）；
// ⑤ 孤儿 tone 判定（FAILED 或活跃资源>0 = error，否则 warning）；
// ⑥ 缺席降级判定三件（histogram/matrix/audit）；
// ⑦ 页面与组件接线的源码契约锁（环境列漏斗全量升级 / 规模条隐藏纪律 / 工具栏
//    两入口 / 点格回写主筛选 / 表结构 panelCellTone 分层 / 抽屉诚实空态与 truncated
//    标注 / SourcesPage 收起接线 / prefsKeys 新键登记）——node:test 无浏览器环境，
//    按本仓惯例（configCenterDrawerContract 判例）锁源码文本，一律 stripComments。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { register } from 'node:module';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

// resourceDistributionView.ts 运行时引 connectionPagePresentation（vite 风格无扩展名
// 模块）——测试进程内补解析（resourceLocatorColumnFunnel.test.ts 同款判例）。
register('./helpers/ts-extension-resolver.mjs', import.meta.url);
const {
  MEMBER_HISTOGRAM_BUCKET_ORDER,
  accumulateAdoptionAudit,
  adoptionAuditAbsent,
  adoptionGroupViews,
  filterSourceReconcileRows,
  instanceTypeMatrixAbsent,
  matrixCellTone,
  memberHistogramAbsent,
  normalizeMemberHistogram,
  normalizeShardPatternCounts,
  normalizeSourceReconcile,
  orphanSuspectTone,
  pivotInstanceTypeMatrix,
  providerCountViews,
  reconcileStatusPresentation,
  summarizeSourceReconcile,
} = await import('../src/features/resource-locator/resourceDistributionView.ts');

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const locatorPage = resourceLocatorImplementationSource();
const drawersTsx = read('../src/features/resource-locator/ResourceDistributionDrawers.tsx');
const apiSource = read('../src/api/infrastructure.ts');
const sourcesPage = read('../src/pages/SourcesPage.tsx');
const prefsKeys = read('../src/features/prefsKeys.ts');

/* ═══ ① 规模直方图桶归一 ═══ */

test('normalizeMemberHistogram：缺席（undefined/null/空数组）→ null，memberHistogramAbsent 同判', () => {
  assert.equal(normalizeMemberHistogram(undefined), null);
  assert.equal(normalizeMemberHistogram(null), null);
  assert.equal(normalizeMemberHistogram([]), null);
  assert.equal(memberHistogramAbsent({ logicalCount: 1, physicalCount: 1, typeCounts: [], structureCounts: [], productTypeCounts: [] }), true);
  assert.equal(memberHistogramAbsent(null), true, 'stats 整体缺席同样算缺席');
});

test('normalizeMemberHistogram：后端乱序输入按固定桶序重排（对数桶可读序不依赖后端排序）', () => {
  const buckets = normalizeMemberHistogram([
    { label: '257+', groupCount: 3, memberSum: 900 },
    { label: '1', groupCount: 50, memberSum: 50 },
    { label: '5-16', groupCount: 20, memberSum: 150 },
    { label: '2-4', groupCount: 30, memberSum: 90 },
    { label: '17-64', groupCount: 10, memberSum: 300 },
    { label: '65-256', groupCount: 5, memberSum: 500 },
  ])!;
  assert.deepEqual(buckets.map((bucket) => bucket.key), [...MEMBER_HISTOGRAM_BUCKET_ORDER]);
});

test('normalizeMemberHistogram：share 按 total、barPercent 按最大值（最长满格、下限 2% 防零宽）', () => {
  const buckets = normalizeMemberHistogram([
    { label: '1', groupCount: 100, memberSum: 100 },
    { label: '2-4', groupCount: 50, memberSum: 150 },
    { label: '257+', groupCount: 1, memberSum: 300 },
  ])!;
  const byKey = new Map(buckets.map((bucket) => [bucket.key, bucket]));
  assert.equal(byKey.get('1')!.barPercent, 100, '最长桶满格');
  assert.equal(byKey.get('2-4')!.barPercent, 50);
  assert.equal(byKey.get('257+')!.barPercent, 2, '1/100 按下限钳到 2% 防零宽');
  assert.equal(byKey.get('1')!.share, 100 / 151, 'share 分母是全桶组数合计');
  assert.equal(byKey.get('257+')!.share, 1 / 151);
});

test('normalizeMemberHistogram：非法行剔除（空标签/负计数）、同桶重复合并（累加不覆盖）', () => {
  const buckets = normalizeMemberHistogram([
    { label: '  ', groupCount: 9, memberSum: 9 },
    { label: '1', groupCount: -5, memberSum: 0 },
    { label: '1', groupCount: 10, memberSum: 10 },
    { label: '1', groupCount: 5, memberSum: 5 },
  ])!;
  assert.equal(buckets.length, 1, '空标签与负计数行不得成为桶');
  assert.equal(buckets[0].groupCount, 15, '同桶重复必须累加（覆盖会静默丢组）');
  assert.equal(buckets[0].memberSum, 15);
});

test('normalizeMemberHistogram：后端自定义桶按到达序缀尾（未知桶不丢）', () => {
  const buckets = normalizeMemberHistogram([
    { label: '2-4', groupCount: 2, memberSum: 6 },
    { label: 'custom-x', groupCount: 1, memberSum: 1 },
    { label: '1', groupCount: 4, memberSum: 4 },
  ])!;
  assert.deepEqual(buckets.map((bucket) => bucket.key), ['1', '2-4', 'custom-x']);
});

/* ═══ ② 矩阵 pivot ═══ */

test('pivotInstanceTypeMatrix：稀疏 cells → 行=实例/列=类型，双侧合计与 grandTotal 枢轴不变量', () => {
  const view = pivotInstanceTypeMatrix([
    { instanceId: 'i1', instanceName: 'MySQL-A', resourceType: 'TABLE', count: 10 },
    { instanceId: 'i1', instanceName: 'MySQL-A', resourceType: 'DATABASE', count: 2 },
    { instanceId: 'i2', instanceName: 'Kafka-B', resourceType: 'TOPIC', count: 7 },
  ]);
  assert.equal(view.rows.length, 2);
  assert.equal(view.types.length, 3);
  assert.equal(view.grandTotal, 19);
  // 行按合计降序：MySQL-A(12) 在前
  assert.equal(view.rows[0].instanceName, 'MySQL-A');
  assert.equal(view.rows[0].total, 12);
  // 列按合计降序：TABLE(10) > TOPIC(7) > DATABASE(2)
  assert.deepEqual(view.types.map((type) => type.resourceType), ['TABLE', 'TOPIC', 'DATABASE']);
  // 枢轴不变量：行合计和 = 列合计和 = grandTotal
  assert.equal(view.types.reduce((sum, type) => sum + type.total, 0), view.grandTotal);
  // 缺格=0 的稀疏语义：Kafka-B 行没有 TABLE 格
  assert.equal(view.rows[1].cells['TABLE'] ?? 0, 0);
});

test('pivotInstanceTypeMatrix：同合计按名字典序稳定；instanceName 缺席回退 instanceId', () => {
  const view = pivotInstanceTypeMatrix([
    { instanceId: 'b', instanceName: '', resourceType: 'TABLE', count: 5 },
    { instanceId: 'a', instanceName: '', resourceType: 'TABLE', count: 5 },
  ]);
  assert.deepEqual(view.rows.map((row) => row.instanceName), ['a', 'b'], '同合计按名字典序，空名回退 id');
});

test('pivotInstanceTypeMatrix：非法格剔除（空 id/type、非正计数）；null/空 → 空视图 + absent 判定', () => {
  assert.deepEqual(pivotInstanceTypeMatrix(null), { rows: [], types: [], grandTotal: 0 });
  assert.equal(pivotInstanceTypeMatrix([]).rows.length, 0);
  const view = pivotInstanceTypeMatrix([
    { instanceId: '', instanceName: 'x', resourceType: 'TABLE', count: 5 },
    { instanceId: 'i1', instanceName: 'x', resourceType: ' ', count: 5 },
    { instanceId: 'i1', instanceName: 'x', resourceType: 'TABLE', count: 0 },
  ]);
  assert.equal(view.rows.length, 0, '三类非法格都不得进矩阵');
  assert.equal(instanceTypeMatrixAbsent(null), true);
  assert.equal(instanceTypeMatrixAbsent({ cells: [], instanceCount: 0, typeCount: 0, generatedAtEpochMs: 0 }), true);
  assert.equal(instanceTypeMatrixAbsent({ cells: [{ instanceId: 'i', instanceName: 'n', resourceType: 'TABLE', count: 1 }], instanceCount: 1, typeCount: 1, generatedAtEpochMs: 0 }), false);
});

/* ═══ ③ 矩阵格 tone 分档 ═══ */

test('matrixCellTone：空/低(<25%)/中(25–60%)/高(≥60%) 相对全矩阵最大格分档', () => {
  assert.equal(matrixCellTone(0, 100), 'empty');
  assert.equal(matrixCellTone(5, 0), 'empty', '空分布没有档位可言');
  assert.equal(matrixCellTone(10, 100), 'low');
  assert.equal(matrixCellTone(24, 100), 'low');
  assert.equal(matrixCellTone(25, 100), 'mid');
  assert.equal(matrixCellTone(59, 100), 'mid');
  assert.equal(matrixCellTone(60, 100), 'high');
  assert.equal(matrixCellTone(100, 100), 'high');
});

/* ═══ ④ 跨源收养视图模型 ═══ */

test('adoptionGroupViews：单源组过滤（跨源才留）、sourceCount 降序、memberTotal 合计', () => {
  const groups = adoptionGroupViews([
    {
      logicalKey: 'k1', displayName: '订单表',
      sources: [
        { sourceKey: 's1', providerType: 'NACOS', environment: 'uat', memberCount: 3, lastSeenAtEpochMs: 1 },
      ],
    },
    {
      logicalKey: 'k2', displayName: 'alpha',
      sources: [
        { sourceKey: 's1', providerType: 'NACOS', environment: 'uat', memberCount: 2, lastSeenAtEpochMs: 1 },
        { sourceKey: 's2', providerType: 'ALIYUN', environment: 'prod', memberCount: 5, lastSeenAtEpochMs: 2 },
      ],
    },
    {
      logicalKey: 'k3', displayName: 'beta',
      sources: [
        { sourceKey: 'a', providerType: 'SELF_HOSTED', environment: 'qa', memberCount: 1, lastSeenAtEpochMs: 0 },
        { sourceKey: 'b', providerType: 'NACOS', environment: 'uat', memberCount: 1, lastSeenAtEpochMs: 0 },
        { sourceKey: 'c', providerType: 'ALIYUN', environment: 'uat', memberCount: 1, lastSeenAtEpochMs: 0 },
      ],
    },
  ]);
  assert.deepEqual(groups.map((group) => group.displayName), ['beta', 'alpha'], 'k1 单源被过滤，其余按 sourceCount 降序');
  assert.equal(groups[0].sourceCount, 3);
  assert.equal(groups[1].memberTotal, 7);
  // provider 徽标 tone 与 productFamilyTone 同源（同 providerType 恒同色）
  assert.equal(groups[1].sources[0].tone, groups[0].sources[1].tone, 'NACOS 两处同 tone');
});

test('adoptionGroupViews：displayName 缺席回退 logicalKey（不渲染空标题）；null/空入参安全', () => {
  const groups = adoptionGroupViews([
    {
      logicalKey: 'raw-key', displayName: '',
      sources: [
        { sourceKey: 's1', providerType: 'NACOS', environment: 'uat', memberCount: 1, lastSeenAtEpochMs: 0 },
        { sourceKey: 's2', providerType: 'ALIYUN', environment: 'uat', memberCount: 1, lastSeenAtEpochMs: 0 },
      ],
    },
  ]);
  assert.equal(groups[0].displayName, 'raw-key');
  assert.deepEqual(adoptionGroupViews(null), []);
  assert.deepEqual(adoptionGroupViews(undefined), []);
});

/* ═══ ⑤ 孤儿 tone 判定 ═══ */

test('orphanSuspectTone：FAILED 或仍有活跃资源 = error（要人管），否则 warning', () => {
  assert.equal(orphanSuspectTone({ sourceKey: 's', providerType: 'NACOS', scanStatus: 'FAILED', activeResources: 0, lastScanAtEpochMs: null }), 'error');
  assert.equal(orphanSuspectTone({ sourceKey: 's', providerType: 'NACOS', scanStatus: 'PARTIAL', activeResources: 12, lastScanAtEpochMs: 1 }), 'error', '源失联但资源仍活跃是最高优先级');
  assert.equal(orphanSuspectTone({ sourceKey: 's', providerType: 'NACOS', scanStatus: 'PARTIAL', activeResources: 0, lastScanAtEpochMs: 1 }), 'warning');
  assert.equal(orphanSuspectTone({ sourceKey: 's', providerType: 'NACOS', scanStatus: null, activeResources: 0, lastScanAtEpochMs: null }), 'warning');
});

test('adoptionAuditAbsent：null/undefined=缺席；空载荷不缺席（那是「无跨源无孤儿」的结论）', () => {
  assert.equal(adoptionAuditAbsent(null), true);
  assert.equal(adoptionAuditAbsent(undefined), true);
  assert.equal(adoptionAuditAbsent({ adoptedGroups: [], orphanSuspects: [], truncated: false, generatedAtEpochMs: 0 }), false);
});

/* ══ 2026-11-22 翻页补缺：跨源组「加载更多」累积视图 ══ */

const auditPage = (
  logicalKeys: string[],
  truncated: boolean,
  nextOffset?: number | null,
) => ({
  adoptedGroups: logicalKeys.map((logicalKey) => ({
    logicalKey,
    displayName: logicalKey,
    sources: [
      { sourceKey: 's1', providerType: 'NACOS', environment: 'uat', memberCount: 1, lastSeenAtEpochMs: 0 },
      { sourceKey: 's2', providerType: 'ALIYUN', environment: 'uat', memberCount: 1, lastSeenAtEpochMs: 0 },
    ],
  })),
  orphanSuspects: [],
  truncated,
  ...(nextOffset === undefined ? {} : { nextOffset }),
  generatedAtEpochMs: 0,
}) as unknown as import('../src/api/infrastructure.ts').AdoptionAuditVO;

test('accumulateAdoptionAudit：首页截断带 nextOffset → 加载下一页后串接去重、翻完 nextOffset=null', () => {
  // 第一页：200 上限截断，nextOffset=200
  const first = auditPage(['k1', 'k2'], true, 200);
  // 追加页：尾页（不截断、无 nextOffset）；k2 重现（offset 翻页数据漂移形态）
  const tail = auditPage(['k2', 'k3'], false, null);
  const accumulated = accumulateAdoptionAudit(first, [tail]);
  assert.deepEqual(
    accumulated.groups.map((group) => group.logicalKey),
    ['k1', 'k2', 'k3'],
    '跨页串接 + logicalKey 去重（重行不二现，先出现优先）',
  );
  assert.equal(accumulated.nextOffset, null, '最后一页翻完 → nextOffset=null（无更多）');
  assert.equal(accumulated.truncatedWithoutPaging, false);
});

test('accumulateAdoptionAudit：首页截断未取续页 → nextOffset 透传（加载更多的取数起点）', () => {
  const accumulated = accumulateAdoptionAudit(auditPage(['k1'], true, 200), []);
  assert.equal(accumulated.nextOffset, 200);
  assert.equal(accumulated.truncatedWithoutPaging, false, '有 nextOffset 就不是静态截断态');
});

test('accumulateAdoptionAudit：旧后端截断无 nextOffset → truncatedWithoutPaging（静态「已截断」标注兜底）', () => {
  const legacy = accumulateAdoptionAudit(auditPage(['k1'], true), []);
  assert.equal(legacy.nextOffset, null);
  assert.equal(legacy.truncatedWithoutPaging, true);
  // 全缺席（首页 null=请求失败）：空视图 + 翻页态 null（诚实降级）
  const absent = accumulateAdoptionAudit(null, [null]);
  assert.deepEqual(absent.groups, []);
  assert.equal(absent.nextOffset, null);
  assert.equal(absent.truncatedWithoutPaging, false);
});

test('翻页契约：api 带 offset 入参与 nextOffset 类型；抽屉走 ConsoleTable 统一翻页（自动拉取续页，无双控件）', () => {
  // api：offset 入参（首屏 undefined 不带参）+ nextOffset 可缺省类型（旧后端兼容）
  assert.match(apiSource, /export function getAdoptionAudit\(offset\?: number(?:,\s*signal\?: AbortSignal)?\)/);
  assert.match(apiSource, /params: offset === undefined \? undefined : \{ offset \}/);
  assert.match(apiSource, /nextOffset\?: number \| null/);
  // 抽屉：翻页触发服务端续页拉取，移除旧外部 ShowMoreRow 双控件冲突
  assert.match(drawersTsx, /getAdoptionAudit\(nextOffset\)/);
  assert.match(drawersTsx, /typeof nextOffset === 'number'/);
  assert.doesNotMatch(drawersTsx, /<ShowMoreRow\b/, '跨源同源组表不应再与表外 ShowMoreRow 双控件冲突');
  // 失败诚实：通过 ConsoleTable loadError 暴露可重试提示
  assert.match(drawersTsx, /加载下一页跨源同源组失败/);
  assert.match(drawersTsx, /onRetry: loadMore/);
  // 首页重拉（props.audit 引用变化）清空追加页——不把上一轮会话的组错当本轮
  assert.match(drawersTsx, /setExtraPages\(\[\]\);/);
});

test('翻页竞态守卫：会话序号作废在途追加页（旧 nextOffset 的幽灵组不落地新首页）', () => {
  // 2026-11-22 终审 P1：清空 effect 与在途 loadMore 竞态——.then 仍把旧会话页追加进
  // 已清空的 extraPages。守卫：effect 递增 auditSeqRef，loadMore 捕获发起时序号，
  // 返回时比对不一致则丢弃。
  assert.match(drawersTsx, /const auditSeqRef = React\.useRef\(0\);/, '缺会话序号 ref');
  assert.match(drawersTsx, /auditSeqRef\.current \+= 1;/, '首页变化必须递增序号作废在途会话');
  assert.match(drawersTsx, /const seq = auditSeqRef\.current;/, 'loadMore 必须捕获发起时会话序号');
  const at = drawersTsx.indexOf('.then((page) => {');
  assert.ok(at > 0, '缺追加页 .then');
  const slice = drawersTsx.slice(at, at + 300);
  assert.match(slice, /if \(auditSeqRef\.current !== seq\) return;/,
    '旧会话的追加页必须丢弃（序号不一致）');
  assert.match(slice, /setExtraPages\(\(pages\) => \[\.\.\.pages, page\]\);/,
    '新会话页照常追加');
  // 失败态只对当前会话生效；loadingMore 锁的释放不比对（否则新会话加载更多永久禁用）
  assert.match(drawersTsx, /\.catch\(\(\) => \{ if \(auditSeqRef\.current === seq\) setLoadMoreError\(true\); \}\)/);
});

/* ═══ ⑦ 页面与组件接线契约锁（源码文本，stripComments 后） ═══ */

test('契约①：环境列漏斗升级——environmentCounts 在场切 catalog-stats 全量口径，缺席/null 维持当前页聚合', () => {
  assert.match(
    locatorPage,
    /const environmentRows = catalogStats\?\.environmentCounts\?\.length/,
    '环境列必须优先消费后端 environmentCounts 全量分布',
  );
  assert.match(
    locatorPage,
    /catalogStats\.environmentCounts\.map\(\(item\) => \(\{ value: item\.value, count: item\.count \}\)\), scope: 'catalog-stats' as const/,
    '在场时 scope 必须标 catalog-stats（全量徽标由 ColumnFunnel 面板口径标注承载）',
  );
  assert.match(
    locatorPage,
    /: \{ rows: pageRows\(\(row\) => row\.environments \?\? \[\]\), scope: 'current-page' as const \}/,
    '缺席/null 必须回退当前页聚合并标 current-page（不得冒充全量）',
  );
});

test('契约②：规模分布横条——挂载在读数带收起条件内，缺席整区隐藏（memberHistogram 归一 null 不渲染）', () => {
  assert.match(locatorPage, /const memberHistogramBuckets = useMemo\(/);
  assert.match(locatorPage, /normalizeMemberHistogram\(catalogStats\?\.memberHistogram\)/);
  assert.match(
    locatorPage,
    /memberHistogramBuckets \? <MemberHistogramStrip buckets=\{memberHistogramBuckets\} \/> : null/,
    '缺席=隐藏（不是占位文案）——与契约⑧「没有全量就不装」同一诚实纪律',
  );
  assert.match(drawersTsx, /infra-heading-coverage-track/, '横条轨道必须复用 coverage 胶囊轨道类（零新增 CSS）');
  assert.match(drawersTsx, /infra-heading-coverage-fill/);
});

test('契约③：工具栏两入口 + 两抽屉挂载（懒加载，不动 URL 参数族）', () => {
  assert.match(locatorPage, /onClick=\{\(\) => setMatrixOpen\(true\)\}/, '「分布」入口缺失');
  assert.match(locatorPage, /onClick=\{\(\) => setAuditOpen\(true\)\}/, '「跨源与孤儿」入口缺失');
  assert.match(locatorPage, /<InstanceTypeMatrixDrawer/);
  assert.match(locatorPage, /<AdoptionAuditDrawer/);
  assert.match(locatorPage, /getInstanceTypeMatrix\(\)/);
  assert.match(locatorPage, /getAdoptionAudit\(\)/);
  // 懒加载纪律：抽屉打开才发请求（关闭态零请求），失败置 null 走诚实空态
  assert.match(locatorPage, /if \(!matrixOpen\) return;/);
  assert.match(locatorPage, /if \(!auditOpen\) return;/);
  // URL 参数族零改动：LOCATOR_URL_KEYS 不因新入口扩键
  const urlKeys = locatorPage.match(/const LOCATOR_URL_KEYS = \[([\s\S]*?)\];/);
  assert.ok(urlKeys, 'LOCATOR_URL_KEYS 应存在');
  assert.doesNotMatch(urlKeys[1], /matrix|audit|drawer/i, '新入口不得私扩 URL 键（pageContract URL 参数族契约）');
});

test('契约④：矩阵点格回写主表资源类型筛选（updateFilter 单口 + hint），审计点组走 applyKeyword', () => {
  assert.match(
    locatorPage,
    /updateFilter\('resourceTypes', \[resourceType\] as InfrastructureResourceQuery\['resourceTypes'\]\)/,
    '点格必须回写主筛选单口（与列漏斗/更多筛选同状态源）',
  );
  assert.match(locatorPage, /已按类型筛选：\$\{resourceTypeLabel\(resourceType\)\}/, '回写后必须给「已按类型筛选」hint');
  assert.match(locatorPage, /onPickGroup=\{\(displayName: string\) => \{/);
  assert.match(locatorPage, /applyKeyword\(displayName\)/, '点跨源组按 displayName 检索（applyKeyword 单口）');
});

test('契约⑤：抽屉形态——ConsoleDrawer 拖拽记忆 + ConsoleTable 矩阵 + truncated 诚实标注 + 缺席空态', () => {
  assert.match(drawersTsx, /storageKey="infra\.locator\.matrixDrawer\.width\.v1"/);
  assert.match(drawersTsx, /storageKey="infra\.locator\.auditDrawer\.width\.v1"/);
  // 2026-12-07：两抽屉统一收编为 ConsoleDrawer（手柄与 useResizableDrawer 在外壳单源）
  assert.equal((drawersTsx.match(/<ConsoleDrawer\b/g) ?? []).length, 2, '两个抽屉都要走 ConsoleDrawer');
  const consoleDrawerSource = read('../src/components/ConsoleDrawer.tsx');
  assert.match(consoleDrawerSource, /resizable=\{canResize \? \{ onResize, onResizeStart, onResizeEnd \} : false\}/);
  // truncated 不得装全量（2026-11-22 翻页补缺随迁：静态标注只在旧后端无 nextOffset 时出）
  assert.match(drawersTsx, /accumulated\.truncatedWithoutPaging \? \(/);
  assert.match(drawersTsx, /结果已截断/);
  // 缺席诚实空态（旧后端无端点）
  assert.match(drawersTsx, /后端未提供实例×类型聚合/);
  assert.match(drawersTsx, /后端未提供跨源审计/);
  // 孤儿 hint 与活跃读数
  assert.match(drawersTsx, /源失联但资源仍活跃/);
  assert.match(drawersTsx, /orphan\.activeResources\.toLocaleString\(\)/);
  // 2026-12-07：矩阵收编为 ConsoleTable（resources|dist-matrix），实例列带 tooltip 全名、点格计数>0 才可点
  assert.match(drawersTsx, /tableId="resources\|dist-matrix"/);
  assert.match(drawersTsx, /ellipsis=\{\{ tooltip: row\.instanceName \}\}/);
  // R187 双维下推随迁：count<=0 不可点的语义不变；onPickCell 优先、缺席降级 onPickType
  assert.match(drawersTsx, /if \(count <= 0\) return;/);
  assert.match(drawersTsx, /if \(onPickCell\) onPickCell\(row\.instanceName, type\.resourceType\)/);
  assert.match(drawersTsx, /else onPickType\(type\.resourceType\)/);
});

test('R187 板块打通：孤儿行→Sources 出口走 buildSourcesUrl 双轨；矩阵 onPickCell 双维缺席降级单维', () => {
  // 孤儿行出口：sourceKey 经 buildSourcesUrl 出 /sources?source= 深链，双轨（postMessage + shim navigate）
  assert.match(drawersTsx, /buildSourcesUrl\(orphan\.sourceKey\)/, '孤儿行必须经 buildSourcesUrl 构造深链');
  assert.match(drawersTsx, /postCrossModuleNavToHost\(url\)/, 'postMessage 轨必须在场（IAB 内 query 不丢）');
  assert.match(drawersTsx, /navigateInConsole\(url\)/, 'shim navigate 兜底轨必须在场');
  // 操作按钮落在独立右对齐列（位置恒定铁律：列宽固定在行尾，不随元数据漂移）
  assert.match(drawersTsx, /key: 'actions'[\s\S]{0,120}align: 'right'[\s\S]{0,650}去来源页/);
  // 双维 prop 签名：两维一起交页面
  assert.match(drawersTsx, /onPickCell\?: \(instanceName: string, resourceType: string\) => void/);
});

test('2026-12-07 布局残余清零：三张分布清单收编为分页 ConsoleTable，折叠偏好收敛到 useExpandedPreference 单源', () => {
  // 2026-12-07：矩阵 / 同源组 / 孤儿三处收编为统一 ConsoleTable（自带分页、切页长、搜索与自适应高度）
  assert.match(drawersTsx, /tableId="resources\|dist-matrix"[\s\S]{0,240}pagination=\{\{ pageSize: 20, pageSizeOptions: \[20, 50, 100\], showSizeChanger: true, visibility: 'overflow' \}\}/);
  assert.match(drawersTsx, /tableId="resources\|logical-groups"[\s\S]{0,520}pagination=\{\{[\s\S]{0,200}pageSize: groupPageSize,[\s\S]{0,120}pageSizeOptions: \[15, 30, 50\],/);
  assert.match(drawersTsx, /tableId="resources\|orphan-sources"[\s\S]{0,240}pagination=\{\{ pageSize: 15, pageSizeOptions: \[15, 30, 50\], showSizeChanger: true, visibility: 'overflow' \}\}/);
  assert.doesNotMatch(drawersTsx, /maxHeight:\s*(460|380|300)/, '不应残留固定高度小窗内滚容器');
  // 共享展开偏好 hook 经统一 ConsolePrefs 持久化单源写回
  const expandedHook = read('../src/hooks/useExpandedPreference.ts');
  assert.match(expandedHook, /readExpandedPreference\(storageKey\)/);
  assert.match(expandedHook, /setExpanded\(storageKey, next\)/);
  assert.match(read('../src/store/consolePrefs.ts'), /expanded: Record<string, boolean>/);
});

test('契约⑥：表结构表格视图接 panelCellTone 分层——主键 strong 对齐预览 infra-tag-key 语言', () => {
  // 主键集合与预览同源推导（索引 primary 成员）
  assert.match(locatorPage, /const structurePrimaryKeyNames = new Set<string>\(\);/);
  assert.match(locatorPage, /structurePrimaryKeyNames\.has\(record\.name\) \? 'strong' : 'plain'/);
  // 2026-11-21 波8 B3：类型本体升 typeTone 单源色卡（同类型跨页恒同色，A2 移交），
  // muted 双档退役——「类型=身份」不再让位于次级文字档
  assert.match(locatorPage, /\{\.\.\.typeTagProps\(value\)\}>\{value \|\| '-'\}<\/span>/);
  assert.match(locatorPage, /panelCellStyle\('numeric'\)\}>\{`\(\$\{record\.length\}\)`\}/);
  assert.match(locatorPage, /panelCellStyle\('numeric'\)\}>\{`\(\$\{record\.length\}\)`\}/);
  // 占位/可空/备注走 panelCellTone 双判据
  assert.match(locatorPage, /panelCellTone\('可空', text\)/);
  assert.match(locatorPage, /panelCellTone\('备注', text\)/);
  // 索引表主键 strong（预览 infra-tag-key 同一强调语言）
  assert.match(locatorPage, /record\.primary \? 'strong' : panelCellTone\('类型', text\)/);
  // 结构变体 Select 检索增强（长选项不被触发器宽度截断）
  assert.match(locatorPage, /popupMatchSelectWidth=\{false\}\s*\n\s*showSearch\s*\n\s*optionFilterProp="label"/);
});

test('契约⑦：api 三端点路径与可缺省类型（旧后端缺席=undefined 的诚实契约）', () => {
  assert.match(apiSource, /environmentCounts\?: Array<\{ value: string; count: number \}> \| null/, 'CatalogStats 未声明 environmentCounts（可缺省+null 双语义）');
  assert.match(apiSource, /memberHistogram\?: Array<\{ label: string; groupCount: number; memberSum: number \}>/);
  assert.match(apiSource, /'\/infrastructure\/resource-locator\/instance-type-matrix'/);
  assert.match(apiSource, /'\/infrastructure\/resource-locator\/adoption-audit'/);
  assert.match(apiSource, /truncated: boolean/, 'adoption-audit 必须带 truncated（截断标注的事实源）');
});

test('契约⑧：SourcesPage 读数带收起接 useChromeCollapse，新键登记 prefsKeys', () => {
  assert.match(sourcesPage, /useChromeCollapse\('infra\.sources\.overviewCollapsed\.v1'\)/);
  assert.match(sourcesPage, /aria-expanded=\{!overviewCollapsed\}/);
  assert.match(sourcesPage, /overviewCollapsed \? '展开概览' : '收起概览'/);
  // 三新键入册（prefsAllowlist 双向对账的事实源）
  for (const key of [
    'infra.locator.matrixDrawer.width.v1',
    'infra.locator.auditDrawer.width.v1',
    'infra.sources.overviewCollapsed.v1',
  ]) {
    assert.ok(prefsKeys.includes(key), `prefsKeys 未登记 ${key}`);
  }
});


/* ═══ 2026-11-21 波8 B3：聚合观测 + 对账 + 扩维纯函数 ═══ */

test('波8·normalizeShardPatternCounts：缺席→null；NONE 译「非分片」；按组数降序+share/barPercent 归一', () => {
  assert.equal(normalizeShardPatternCounts(undefined), null);
  assert.equal(normalizeShardPatternCounts(null), null);
  assert.equal(normalizeShardPatternCounts([]), null);
  const buckets = normalizeShardPatternCounts([
    { shardPattern: 'NONE', groupCount: 40 },
    { shardPattern: 'HASH', groupCount: 10 },
    { shardPattern: '', groupCount: 5 },
    { shardPattern: 'RANGE', groupCount: -3 },
  ])!;
  assert.deepEqual(buckets.map((bucket) => bucket.key), ['NONE', 'HASH'], '空名/负计数行剔除，组数降序');
  assert.equal(buckets[0].label, '非分片', 'NONE 译人话（裸枚举不出裸码）');
  assert.equal(buckets[0].share, 0.8, 'share 分母=全模式组数合计');
  assert.equal(buckets[0].barPercent, 100, 'barPercent 分母=最大组数');
  assert.equal(buckets[1].barPercent, 25);
  // 未知模式名原样保留（后端想说的东西不丢）
  const unknown = normalizeShardPatternCounts([{ shardPattern: 'CUSTOM_X', groupCount: 1 }])!;
  assert.equal(unknown[0].label, 'CUSTOM_X');
});

test('波8·normalizeSourceReconcile：缺席→null；delta 非零判 inconsistent；不一致排前；就地重算口径', () => {
  assert.equal(normalizeSourceReconcile(undefined), null);
  assert.equal(normalizeSourceReconcile(null), null);
  const rows = normalizeSourceReconcile([
    { sourceKey: 'a'.repeat(64), providerType: 'ALIYUN', environment: 'uat', scannedCount: 120, catalogActiveCount: 120, delta: 0 },
    { sourceKey: 'b'.repeat(64), providerType: null, environment: null, scannedCount: 90, catalogActiveCount: 93, delta: -3 },
    { sourceKey: '', scannedCount: 1, catalogActiveCount: 1, delta: 0 },
    { sourceKey: 'c'.repeat(64), scannedCount: -5, catalogActiveCount: 1, delta: 0 },
  ])!;
  assert.equal(rows.length, 2, '空 key/负计数行剔除');
  assert.equal(rows[0].shortKey, 'b'.repeat(12), '不一致来源排前（对账要抓的信号）');
  assert.equal(rows[0].inconsistent, true);
  assert.equal(rows[0].delta, -3, '后端 delta 直用');
  assert.equal(rows[1].inconsistent, false);
  // delta 缺失时用三元组前两元就地重算（旧后端契约兼容）
  const recomputed = normalizeSourceReconcile([
    { sourceKey: 'd'.repeat(64), providerType: 'NACOS', environment: 'dev', scannedCount: 10, catalogActiveCount: 12, delta: undefined as unknown as number },
  ])!;
  assert.equal(recomputed[0].delta, -2);
  assert.equal(recomputed[0].providerType, 'NACOS');
});

test('波8·providerCountViews：缺席→null；计数降序+同数名字典序；空名行剔除', () => {
  assert.equal(providerCountViews(undefined), null);
  assert.equal(providerCountViews(null), null);
  const rows = providerCountViews([
    { providerType: 'NACOS', count: 7 },
    { providerType: 'ALIYUN', count: 12 },
    { providerType: '', count: 99 },
    { providerType: 'ALIYUN', count: 12 },
  ])!;
  assert.deepEqual(rows.map((row) => row.providerType), ['ALIYUN', 'NACOS']);
  assert.equal(rows[0].count, 24, '同名 provider 重复行合并计数（覆盖会静默丢组）');
  assert.equal(rows.length, 2, '空 provider 名剔除');
});

/* ═══ 2026-12-08 扫描对账四态归因 + 横向表格 Drawer + 工具栏 1280 防裁切 ═══ */

test('扫描对账四态归因：normalizeSourceReconcile / summarizeSourceReconcile / filterSourceReconcileRows', () => {
  const rows = normalizeSourceReconcile([
    {
      sourceKey: '1'.repeat(64),
      sourceLabel: 'POLARDB_MYSQL · uat · polardb-a',
      providerType: 'ALIYUN',
      environment: 'uat',
      scannedCount: 100,
      catalogActiveCount: 100,
      graceRetainedCount: 0,
      delta: 0,
      scanStatus: 'SUCCESS',
      reconcileStatus: 'MATCHED',
    },
    {
      sourceKey: '2'.repeat(64),
      sourceLabel: 'MYSQL · qa',
      providerType: 'NACOS',
      environment: 'qa',
      scannedCount: 500,
      catalogActiveCount: 1200,
      graceRetainedCount: 0,
      delta: -700,
      scanStatus: 'PARTIAL',
      errorCode: 'SOURCE_PARTIAL',
      reconcileStatus: 'PARTIAL_CAPPED',
    },
    {
      sourceKey: '3'.repeat(64),
      sourceLabel: 'ROCKETMQ · prod',
      providerType: 'ALIYUN',
      environment: 'prod',
      scannedCount: 80,
      catalogActiveCount: 85,
      graceRetainedCount: 5,
      delta: -5,
      scanStatus: 'SUCCESS',
      reconcileStatus: 'GRACE_RETAINED',
    },
    {
      sourceKey: '4'.repeat(64),
      providerType: 'NACOS',
      environment: 'dev',
      scannedCount: 80,
      catalogActiveCount: 86,
      graceRetainedCount: 2,
      delta: -6,
      scanStatus: 'SUCCESS',
    },
  ])!;

  // 排序：真异常 DRIFT 最前 → 限流保留 → 宽限观察 → 一致
  assert.deepEqual(
    rows.map((row) => row.reconcileStatus),
    ['DRIFT', 'PARTIAL_CAPPED', 'GRACE_RETAINED', 'MATCHED'],
  );
  assert.equal(rows[0].sourceLabel, 'NACOS · dev', '缺 sourceLabel 时自动拼 providerType · environment');
  assert.equal(rows[1].sourceLabel, 'MYSQL · qa');
  assert.equal(rows[1].errorCode, 'SOURCE_PARTIAL');
  assert.equal(rows[2].graceRetainedCount, 5);

  const summary = summarizeSourceReconcile(rows);
  assert.deepEqual(summary, {
    total: 4,
    driftCount: 1,
    partialCount: 1,
    graceCount: 1,
    matchedCount: 1,
    diffCount: 3,
  });

  assert.equal(filterSourceReconcileRows(rows, 'ALL_DIFF').length, 3);
  assert.equal(filterSourceReconcileRows(rows, 'DRIFT').length, 1);
  assert.equal(filterSourceReconcileRows(rows, 'PARTIAL_CAPPED').length, 1);
  assert.equal(filterSourceReconcileRows(rows, 'GRACE_RETAINED').length, 1);
  assert.equal(filterSourceReconcileRows(rows, 'ALL').length, 4);

  assert.equal(reconcileStatusPresentation('DRIFT').tone, 'error');
  assert.equal(reconcileStatusPresentation('PARTIAL_CAPPED').tone, 'info');
  assert.equal(reconcileStatusPresentation('GRACE_RETAINED').tone, 'neutral');
  assert.equal(reconcileStatusPresentation('MATCHED').tone, 'success');
});

test('扫描对账横向表格抽屉与工具栏防裁切契约', () => {
  const reconcileDrawer = read('../src/features/resource-locator/SourceReconcileDrawer.tsx');
  const locatorCss = read('../src/styles/resource-locator.css');

  // 抽屉外壳与横向 ConsoleTable 8 列
  assert.match(reconcileDrawer, /<ConsoleDrawer\b/);
  assert.match(reconcileDrawer, /tableId="resources\|source-reconcile"/);
  assert.match(reconcileDrawer, /search="pinned"/);
  for (const colTitle of ['来源名称', '提供方', '环境', '对账归因', '扫描数', '目录活跃', '宽限保留', '差值']) {
    assert.ok(reconcileDrawer.includes(`title: '${colTitle}'`), `对账明细抽屉缺少列：${colTitle}`);
  }
  for (const tabLabel of ['全部差异', '异常差异', '限流保留', '宽限观察', '全部来源']) {
    assert.ok(reconcileDrawer.includes(tabLabel), `对账明细抽屉缺少状态分段：${tabLabel}`);
  }
  assert.ok(prefsKeys.includes('infra.locator.reconcileDrawer.width.v1'), 'prefsKeys 未登记对账抽屉宽度键');

  // 工具栏 1280px/1440px 防右裁切：搜索框弹性 180~340px + Space 允许换行
  assert.match(locatorCss, /\.infra-resource-filters \.infra-locator-search \.infra-search-box \{[\s\S]{0,160}flex: 1 1 200px;[\s\S]{0,80}min-width: 180px;[\s\S]{0,80}max-width: 340px;/);
  assert.match(locatorCss, /\.infra-toolbar-row \{[\s\S]{0,160}min-width: 0;[\s\S]{0,60}max-width: 100%;/);
  assert.match(locatorPage, /<Space size=\{\[6, 6\]\} wrap className="infra-view-controls">/);
  assert.match(locatorPage, /<Space size=\{\[6, 6\]\} wrap>/);
});
