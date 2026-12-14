import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { stripComments } from './helpers/sourceText.ts';

const source = stripComments(readFileSync(
  new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
  'utf8',
));
// A2 起 infrastructure.css 按域拆至 src/styles/，契约检索按级联序拼接全部切片。
// Plan2-E1：导出预检抽屉已拆为 features/connections/ExportDrawer.tsx，
// 其行为断言读组件源码（exportDrawerSource），接线断言读页面源码。
const exportDrawerSource = stripComments(readFileSync(
  new URL('../src/features/connections/ExportDrawer.tsx', import.meta.url),
  'utf8',
));
const detailDrawerSource = stripComments(readFileSync(
  new URL('../src/features/connections/DetailDrawer.tsx', import.meta.url),
  'utf8',
));
const listControlsSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionListControls.tsx', import.meta.url),
  'utf8',
));
const toolbarSource = stripComments(readFileSync(
  new URL('../src/features/connections/ToolbarFilters.tsx', import.meta.url),
  'utf8',
));
const kpiRowSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionKpiRow.tsx', import.meta.url),
  'utf8',
));
const probeDrawerSource = stripComments(readFileSync(
  new URL('../src/features/connections/RedisProbeDrawer.tsx', import.meta.url),
  'utf8',
));
const fieldCopyDrawerSource = stripComments(readFileSync(
  new URL('../src/features/connections/FieldCopyDrawer.tsx', import.meta.url),
  'utf8',
));
const batchBarSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionBatchBar.tsx', import.meta.url),
  'utf8',
));
const tableComponentSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionsTable.tsx', import.meta.url),
  'utf8',
));
// 2026-11-13：列渲染器（每格怎么画）整段下沉到 connectionColumnRenderers.tsx。
// 页面组契约读的是「这些界面契约在哪个文件成立」，所以按归属把它并入 combinedSource——
// **断言的严格程度一条都没动**，只是承认实现换了位置。
const columnRenderersSource = stripComments(readFileSync(
  new URL('../src/features/connections/connectionColumnRenderers.tsx', import.meta.url),
  'utf8',
));
// 2026-11-13：页头 + 横幅条 + 任务面板整块下沉到 connectionColumnRenderers 的同级模块。
// 页面组契约读的是「这些界面契约在哪个文件成立」，所以按归属并入 combinedSource——
// 断言的严格程度一条都没动。
// 2026-11-13：表格区域（查找条/右键菜单/表体/分页器）下沉到 ConnectionTableRegion。
// 2026-11-13：命令面板接线块（含空态命令面）下沉到 ConnectionCommandPalette。
// 2026-11-13：四个抽屉的挂载收进 ConnectionDrawerHost。
const drawerHostSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionDrawerHost.tsx', import.meta.url),
  'utf8',
));
const paletteModuleSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionCommandPalette.tsx', import.meta.url),
  'utf8',
));
const regionSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionTableRegion.tsx', import.meta.url),
  'utf8',
));
const chromeSource = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionPageChrome.tsx', import.meta.url),
  'utf8',
));
const combinedSource = [
  batchBarSource,
  tableComponentSource,
  source,
  columnRenderersSource,
  chromeSource,
  regionSource,
  paletteModuleSource,
  drawerHostSource,
  exportDrawerSource,
  detailDrawerSource,
  probeDrawerSource,
  fieldCopyDrawerSource,
  kpiRowSource,
  toolbarSource,
  listControlsSource,
].join(String.fromCharCode(10));

const styles = [
  'console-table.css',
  'control-plane.css',
  'connections.css',
  'detail-drawer.css',
  'resource-locator.css',
  'shell.css',
  'platform-links.css',
  'polish.css',
]
  .map((f) => stripComments(readFileSync(new URL(`../src/styles/${f}`, import.meta.url), 'utf8')))
  .join('\n');
// KPI wording lives in the view module so the page renders one label per mode; the
// safety-critical phrasing still has to be pinned somewhere.
const viewSource = stripComments(readFileSync(
  new URL('../src/features/connections/connectionsView.ts', import.meta.url),
  'utf8',
));
// 健康带已抽成独立组件，结构断言读组件源码，接线断言读页面源码。
const bandSource = stripComments(readFileSync(
  new URL('../src/pages/ConnectionHealthBand.tsx', import.meta.url),
  'utf8',
));
// 架构族 Segmented 选项的聚合/构建已抽成独立 helper，桶语义断言读 helper 源码。
const familySegmentSource = stripComments(readFileSync(
  new URL('../src/pages/familySegmentOptions.ts', import.meta.url),
  'utf8',
));
// reveal/copy 失败文案与 revealed 行 TTL/立即隐藏断言读动作模块源码。
const secretActionsSource = stripComments(readFileSync(
  new URL('../src/features/connections/connectionSecretActions.ts', import.meta.url),
  'utf8',
));
// 2.0.53 第七轮：TTL 时钟下沉后的组件源码单独读取
const secretTtlSource = stripComments(readFileSync(
  new URL('../src/features/connections/SecretTtlText.tsx', import.meta.url),
  'utf8',
));
// W3：列定义（密度/列可见性/冻结列）抽成纯逻辑模块，结构断言读模块源码。
const columnPrefsSource = stripComments(readFileSync(
  new URL('../src/features/connections/connectionTablePrefs.ts', import.meta.url),
  'utf8',
));
// 深拆：连接列装配已下沉 features/connections/connectionColumns.tsx（纯工厂），
// 列头拖拽/右键菜单/排序受控等装配层断言读该模块源码（页面只保留 useMemo 包裹）。
const connectionColumnsSource = stripComments(readFileSync(
  new URL('../src/features/connections/connectionColumns.tsx', import.meta.url),
  'utf8',
));
// W3：搜索框（防抖/斜杠聚焦/建议下拉）已组件化（Task 12），行为断言读组件源码。
const searchBoxSource = stripComments(readFileSync(
  new URL('../src/components/SearchInput.tsx', import.meta.url),
  'utf8',
));

test('connection page wires backend snapshot and source-health facts into the header', () => {
  assert.match(combinedSource, /snapshotVersion/);
  assert.match(combinedSource, /lastSuccessfulRefreshAt/);
  assert.match(combinedSource, /sourceStatuses/);
  // 来源可用性与「刷新来源」动作由健康带单点呈现：标题行不再重复来源/快照 Tag 与刷新按钮，
  // 快照新鲜度语义（已过期/缓存/含旧数据来源）并入健康带 snapshotLabel。
  assert.match(combinedSource, /sourceOk=\{availableSourceCount\}/);
  assert.match(combinedSource, /sourceTotal=\{configuredSourceCount\}/);
  assert.match(combinedSource, /含旧数据来源/);
  assert.doesNotMatch(combinedSource, /connection-header-actions/);
  assert.doesNotMatch(combinedSource, /来源可用 \{availableSourceCount\}/);
});

test('connection page derives its persisted snapshot banner from the shared pure helper', () => {
  assert.match(combinedSource, /connectionSnapshotBanner/);
  assert.match(combinedSource, /connection-snapshot-banner infra-slim-alert/);
  assert.match(combinedSource, /snapshotBanner\.keepTableVisible/);
});

test('connection page keeps load failures visible and recoverable instead of presenting zero stats', () => {
  assert.match(combinedSource, /const \[listLoadFailed, setListLoadFailed\] = useState\(false\)/);
  assert.match(combinedSource, /setListLoadFailed\(true\)/);
  assert.match(combinedSource, /connection-list-load-error infra-slim-alert/);
  assert.match(combinedSource, /当前统计不能代表实际资源数量/);
  // 2026-11-13：横幅条下沉到 ConnectionPageChrome 后，按钮改调注入的 onReload；
  // 断言按新契约改指回调，并同时钉住「页面把它接到 loadConnections」——两半都不许掉。
  assert.match(combinedSource, /onClick=\{onReload\}/);
  assert.match(combinedSource, /onReload=\{\(\) => void loadConnections\(\)\}/);
  // 加载失败时除了「重新加载」也给运维「刷新来源」作为可执行下一步（finding #20）
  assert.match(combinedSource, /连接数据未加载[\s\S]*刷新来源/);
});

// 2.0.27 横幅纪律（用户实测反馈）：页面级常驻提示一律单行细条（infra-slim-alert），
// 说明详情收进 Tooltip/Popover——常驻两行横幅会把健康带+KPI 推出首屏。
test('connection page standing banners are all single-line slim bars', () => {
  // 快照横幅与来源健康横幅都套 slim
  assert.match(combinedSource, /connection-snapshot-banner infra-slim-alert/);
  assert.match(combinedSource, /connection-source-health-detail infra-slim-alert/);
  // 来源不可用清单不再是常驻多行 ul——收进 Popover 点击展开
  assert.match(
    combinedSource,
    /connection-source-health-detail[\s\S]{0,600}Popover[\s\S]{0,900}connection-source-health-list/,
  );
  // 跨页跳转来源条同样 slim
  assert.match(combinedSource, /infra-connection-from-banner infra-slim-alert/);
});

// 2.0.28 首屏产品化（用户实测反馈"还有优化空间"）：
// ① 标题行只留标题——快照新鲜度文字与健康带快照槽语义重复，时间戳全文收进健康带 Tooltip；
// ② KPI 第一卡如实标注"本页"口径（此前"当前范围连接 100"与"全部 (289)"并存互相打架）；
// ③ 列表控制行的"共 N 条 · 第 x/y 页"与 KPI/分段器/底部分页器三处重复，删除。
test('connection page deduplicates snapshot freshness and scope counters', () => {
  // 快照时间戳进健康带 tooltip（单点承载）
  assert.match(combinedSource, /snapshotDetail=\{listLoadedOnce \? connectionSnapshotFreshnessText/);
  // 标题行不再渲染新鲜度长句
  assert.doesNotMatch(combinedSource, /<Typography\.Title level=\{4\}>连接中心[\s\S]{0,200}connectionSnapshotFreshnessText/);
  // KPI 口径：2.0.32 服务端 scopeSummary(分页前聚合)到位时用真实筛选范围，
  // 降级时如实标注本页——两种口径都有明确标签，不再有无依据的"当前范围"裸标签
  assert.match(combinedSource, /\? '当前范围连接' : '本页连接'/);
  assert.match(combinedSource, /setScopeSummary\(result\.scopeSummary\)/);
  // 页内范围说明收进 tooltip，不再占一行小字
  assert.doesNotMatch(combinedSource, /基于当前页 \{records\.length\} 条，共 \{total\} 条/);
  // 列表控制行去重复计数
  assert.doesNotMatch(combinedSource, /第 \{currentPage\}\/\{pageCount\} 页|共 \{total\} 条 · /);
  // 2.0.28 工具栏单行化：搜索不再是"独占一整行"(2.0.23b 的 flex 1 1 100%/max-width none
  // 会把 4 个筛选下拉全挤到第二行)——弹性分宽;高度统一 32px(42/44px 放大档废弃)
  // 二百九十六批：控件组并入查询行后搜索框 240~620 弹性(240=可聚焦可用宽,
  // 620=1920 旧观感上限)——480 basis 不可收缩是 1280 无法单行的主因
  assert.doesNotMatch(styles, /infra-connection-filter-row \.infra-search-box \{\s*flex: 1 1 100%/);
  assert.match(styles, /infra-connection-filter-row \.infra-search-box \{\s*flex: 1 1 240px;\s*min-width: 240px;\s*max-width: 620px;/);
  assert.doesNotMatch(styles, /min-height: 4[24]px;\s*\n\s*font-size: 16px/);
});

test('connection page turns an elapsed cache deadline into an actionable expired state', () => {
  assert.match(combinedSource, /snapshotExpired/);
  assert.match(combinedSource, /setSnapshotExpired\(true\)/);
  assert.match(combinedSource, /连接快照已过期/);
  assert.match(combinedSource, /安全元数据仍可查看/);
  assert.match(combinedSource, /disabled=\{snapshotExpired \|\|/);
});

test('connection drawer explains an expired snapshot and offers an in-context refresh', () => {
  assert.match(combinedSource, /className="connection-drawer-snapshot-alert"/);
  assert.match(
    combinedSource,
    /className="connection-drawer-snapshot-alert"[\s\S]{0,1400}onClick=\{\(\) => void startLongJob\('REFRESH'\)\}/,
  );
});

test('connection row explains a missing client config instead of dropping the action', () => {
  // 41% of a live snapshot has no copy format; every one of those rows carries a
  // reasonCode, so the row must never fall back to a bare empty cell.
  assert.match(combinedSource, /connectionClientConfigBlockedReason/);
  assert.match(combinedSource, /className="connection-quick-action-hint"/);
  assert.doesNotMatch(
    combinedSource,
    /preferredFormat \? \([\s\S]{0,1400}\) : null\}/,
  );
  assert.match(
    combinedSource,
    /aria-label=\{`客户端配置不可用：\$\{connectionClientConfigBlockedReason\(record\)\}`\}/,
  );
  assert.match(styles, /\.connection-quick-action-hint/);
  // Verified in the browser: the hint is focusable, but an antd Tooltip with the default
  // hover-only trigger never opened on focus, so a keyboard user reached the element and
  // still saw no reason.
  assert.match(
    combinedSource,
    /connectionClientConfigBlockedReason\(record\)\} trigger=\{\['hover', 'focus'\]\}/,
  );
});

test('the invisible measure row never puts a select-all checkbox in the tab order', () => {
  // Verified in the browser: antd renders a real tabbable input[aria-label="Select all"]
  // inside tr.ant-table-measure-row, which is aria-hidden and 0px tall. A mouse cannot
  // reach it, but Tab can -- and activating it bulk-selects the page straight into the
  // export flow, with a focus ring the user cannot see. visibility:hidden drops it from
  // the tab order while still letting rc-table measure the column widths.
  assert.match(
    styles,
    /\.console-table \.ant-table-measure-row\s*\{[^}]*visibility:\s*hidden;/,
  );
});

test('an expiring snapshot never discards an open export preflight in silence', () => {
  // The TTL timer closed the preflight modal and dropped the preflight result with no
  // message, so a user who had already selected connections, picked templates and run the
  // preflight watched the whole thing vanish.
  assert.match(combinedSource, /preflightOpenRef/);
  assert.match(
    combinedSource,
    /discardPreflightOnSnapshotExpiry[\s\S]{0,400}preflightOpenRef\.current[\s\S]{0,200}连接快照已过期，导出预检已关闭/,
  );
  // Both expiry paths -- already expired on arrival and expiring mid-session -- must go
  // through the same explained teardown.
  // 2026-11-14：两条路径已合并到 useConnectionSnapshotExpiry 的单一 onExpired，
  // 所以页面里只剩**一处**调用——这正是这次合并的目的（此前两遍一字不差，漏改一处就
  // 会变成「刚进页面过期是好的，挂着挂着过期就漏了」）。断言改钉「恰好一处 + 钩子负责两条路径」。
  assert.equal(
    combinedSource.match(/discardPreflightOnSnapshotExpiry\(\);/g)?.length,
    1,
    '过期清理必须只有一处（两条触发路径共用同一个 onExpired）',
  );
  const expiryHook = stripComments(readFileSync(
    new URL('../src/hooks/useConnectionSnapshotExpiry.ts', import.meta.url),
    'utf8',
  ));
  // 钩子必须覆盖「进入即判」与「定时器到期」两条路径，并各自触发同一个回调
  assert.match(expiryHook, /if \(!cacheExpiresAt \|\| isSecretExpired\(cacheExpiresAt\)\) \{\s*\n\s*handleExpired\(\);/);
  assert.match(expiryHook, /window\.setTimeout\(handleExpired/);
});

test('a copy action disabled by an expired snapshot still reaches the user with its reason', () => {
  // Verified in the browser at 17/17 disabled copy buttons: a bare disabled antd Button
  // receives no mouse events, so its Tooltip never opened and the row explained nothing.
  assert.match(combinedSource, /connectionCopyActionHint\(\{/);
  assert.match(combinedSource, /className="connection-quick-action-guard"/);
  assert.match(styles, /\.connection-quick-action-guard \.ant-btn:disabled\s*\{\s*pointer-events: none;/);
  assert.doesNotMatch(combinedSource, /<Tooltip title=\{copyLabel\(preferredFormat\)\}>/);
});

test('connection drawer states why a client config cannot be copied', () => {
  assert.match(
    combinedSource,
    // 2.0.21：PENDING_PROOF 分支（生产只读一键验证解锁）插在前面，窗口放宽
    /className="connection-detail-blocked-reason"[\s\S]{0,900}connectionClientConfigBlockedReason\(selected\)/,
  );
  assert.match(combinedSource, /暂不能复制客户端配置/);
});

test('connection page never leaves a stale success banner contradicting the expiry warning', () => {
  // A finished refresh claims "最新连接快照已发布"; once the TTL elapses that claim is
  // false, so it must not sit next to the expired warning.
  assert.match(
    combinedSource,
    /\{jobOutcome && !\(jobOutcome\.tone === 'success' && snapshotExpired\) \? \(/,
  );
});

test('connection page stops asking for a refresh that is already running', () => {
  // 健康带刷新入口在任务进行中必须禁用，避免重复发起刷新（原横幅 refreshInFlight 语义迁到这里）。
  // D1：门户会话失效后同样禁用（sessionExpired 优先于通道状态）。
  assert.match(combinedSource, /refreshDisabled=\{sessionExpired \|\| !socketConnected \|\| longJobActive\}/);
});

test('connection center never presents a credential write scope as a platform capability', () => {
  // SAFE-01/02/03 messaging: the metric counts credentials that can write in the target
  // system, which a bare "读写能力" label reads as "QuoteHub can write". The KPI grid that
  // carried the long-form hint is gone; the wording pins stay so the safety phrasing cannot
  // regress with the health band.
  assert.doesNotMatch(combinedSource, /读写能力/);
  assert.doesNotMatch(viewSource, /读写能力/);
  assert.match(viewSource, /readWrite: '凭据含写权限'/);
});

test('connection page keeps every server-backed filter dimension reachable in the compact filter row', () => {
  // W3：筛选维度与服务端 facets 对齐——高频（环境/产品/状态）平铺，低频
  // （Provider/解析状态/凭据状态）收进「更多筛选」Popover，架构族 Segmented。
  // 六维客户端筛选（regions/instances/namespaces/groups/accessModes/exportFormats）
  // 服务端不下推，入口整体退役（信息仍在列与抽屉中）。
  for (const label of [
    '环境', 'Provider', '架构', '产品', '解析状态', '状态', '凭据',
  ]) {
    assert.match(combinedSource, new RegExp(`aria-label="${label}"`));
  }
  assert.doesNotMatch(combinedSource, /aria-label="访问模式"/);
  assert.doesNotMatch(combinedSource, /aria-label="导出格式"/);
});

test('connection page compresses status into a single health band', () => {
  assert.match(combinedSource, /ConnectionHealthBand/);
  assert.match(bandSource, /infra-connection-health-band/);
  assert.match(bandSource, /来源/);
  assert.match(bandSource, /待验证/);
  assert.doesNotMatch(combinedSource, /connection-overview-item/);
  assert.doesNotMatch(combinedSource, /WORKBENCH_KPIS/);
  // 「验证当前筛选」在 W2 验证面板回归（scoped 动作），断言迁至下方 verification panel 契约。
  // SAFE-01/02/03 安全措辞 pinning 自被删 KPI 区迁移到健康带：健康带只汇总来源与验证状态，
  // 永远不得把「凭据含写权限」读成平台自身的写能力。
  assert.doesNotMatch(combinedSource, /读写能力/);
  assert.doesNotMatch(viewSource, /读写能力/);
  assert.match(viewSource, /readWrite: '凭据含写权限'/);
});

test('health band surfaces failed connections as a visible red badge instead of hiding them in a tooltip', () => {
  // 不可达/认证失败是最该一眼看到的健康信号，不能只藏在「可达 x/y」的 tooltip 里。
  assert.match(bandSource, /infra-connection-health-failed/);
  assert.match(bandSource, /failedCount > 0/);
  assert.match(bandSource, /aria-label=\{`失败 \$\{props\.failedCount\}`\}/);
  assert.match(styles, /\.infra-connection-health-failed\s*\{/);
});

test('architecture family segmented filter replaces the flat family multi-select', () => {
  assert.match(combinedSource, /infra-connection-family-segmented/);
  assert.match(combinedSource, /<Segmented/);
  assert.match(combinedSource, /updateArrayFilter\('architectureTypes'/);
  assert.match(combinedSource, /buildConnectionFamilySegmentOptions/);
});

test('the unrecognized family bucket renders disabled instead of an undefined label', () => {
  // Critical #1：architectureType 为 null 的记录曾聚合进 'UNKNOWN' 哨兵键——不在
  // ARCHITECTURE_LABELS 里而渲染成 "undefined (N)"，且后端 facet 不匹配该键、选中必得空列表。
  // 空串桶（normalize(null)=""）由后端 facet 归一下发；helper 以空串桶走
  // connectionArchitectureLabel(null)（「待识别架构」）并渲染为 disabled。
  // Task 15：aggregateConnectionFamilyBaseline 退役，前端不再聚合 records（防复活）。
  assert.doesNotMatch(familySegmentSource, /'UNKNOWN'/);
  assert.doesNotMatch(familySegmentSource, /aggregateConnectionFamilyBaseline/);
  assert.match(familySegmentSource, /connectionArchitectureLabel\(null\)/);
  assert.match(familySegmentSource, /disabled: true/);
  assert.match(familySegmentSource, /暂不支持按待识别筛选/);
  assert.doesNotMatch(combinedSource, /\|\| 'UNKNOWN'/);
});

test('family segment counts come from the server facets snapshot (full-scope, never collapsed)', () => {
  // Important #2 + W3：facets 是后端按快照全量口径下发的架构族计数（不受当前筛选影响），
  // 彻底替代旧「未按族筛选时缓存基线」的前端近似——选中某族后「全部 (N)」不再坍缩。
  assert.match(combinedSource, /const \[facets, setFacets\] = useState<ConnectionFacets \| null>\(null\)/);
  assert.match(
    combinedSource,
    /const facetFamilyBaseline = useMemo\(\(\) => \(\s*facets\s*\? \{\s*counts: new Map\(Object\.entries\(facets\.architectures \|\| \{\}\)\),/,
  );
  assert.doesNotMatch(combinedSource, /familyBaselineRef/);
  assert.doesNotMatch(combinedSource, /aggregateConnectionFamilyBaseline/);
  assert.match(familySegmentSource, /全部 \(\$\{baseline\.total\.toLocaleString\(\)\}\)/);
});

test('filters collapse into one row with overflow popover', () => {
  assert.match(combinedSource, /infra-connection-filter-row/);
  assert.match(combinedSource, /更多筛选/);
  assert.match(combinedSource, /<Popover/);
  // W3：Popover 内维度与服务端对齐为三个（providerTypes/parseStatuses/credentialStatuses），
  // 计数为当前激活项数，为 0 时按钮只显示「更多筛选」——不得再硬编码。
  assert.match(combinedSource, /const overflowFilterCount = \[/);
  assert.match(
    combinedSource,
    /query\.providerTypes,\s*query\.parseStatuses,\s*query\.credentialStatuses,/,
  );
  assert.match(combinedSource, /更多筛选 \(\$\{overflowFilterCount\}\)/);
  assert.doesNotMatch(combinedSource, /更多筛选 \(4\)/);
});

test('the dead workbench mode state machine is gone from the page', () => {
  // Minor #3：KPI 区删除后 workbenchMode 恒为 'all'，下游消费全部退化为死分支，页面侧已机械删除；
  // helper 导出（connectionsView.ts / connectionWorkbenchGuidance.ts）保留给 Task 8 验证面板复用。
  assert.doesNotMatch(combinedSource, /workbenchMode/);
  assert.doesNotMatch(combinedSource, /filterConnectionsByWorkbenchMode/);
  assert.match(viewSource, /export const filterConnectionsByWorkbenchMode/);
});

test('actionable test connections expose one clear copy path before reachability verification', () => {
  assert.match(viewSource, /usable: '可直接获取'/);
  assert.match(combinedSource, /preferredConnectionCopyFormat/);
  assert.match(combinedSource, /label="复制首选客户端配置"/);
  assert.match(combinedSource, /className="connection-quick-actions"/);
  assert.match(styles, /\.connection-quick-actions\s*{/);
});

test('connection page wires frozen selection, safe batch copy, and the fixed action bar', () => {
  assert.match(combinedSource, /connectionSelectionReducer/);
  assert.match(combinedSource, /rowSelection=/);
  assert.match(combinedSource, /SELECT_PAGE/);
  assert.match(combinedSource, /SELECT_FILTER_ALL/);
  assert.match(combinedSource, /buildSafeNacosCoordinates/);
  assert.match(combinedSource, /connection-batch-bar/);
});

// 2.0.33 状态持久化：排序(tableSort)此前纯内存——刷新/切浏览器回来排序丢失、
// 数据顺序"跳变"。修复：c-sort/c-order 落 URL（applyTableSort 写、挂载读）。
// 2.0.34 抽屉内只读验证体验（用户实测：点「只读验证并解锁」抽屉直接被砸关）：
// startLongJob 曾对所有动作一律 setDrawerOpen(false)——单连接 VERIFY 的上下文
// 应保留：进度在健康带可见，完成后凭据在抽屉内原位解锁（selected 随列表刷新重定位）。
test('verify-from-drawer keeps the drawer open and rebases the selected record', () => {
  assert.match(combinedSource, /keepDrawer/);
  assert.doesNotMatch(combinedSource, /void startLongJob\('VERIFY', target\);\s*\}, \[messageApi, snapshotVersion, startLongJob\]\);/);
  // selected 过期快照重定位：records 刷新后抽屉展示最新凭据状态
  assert.match(combinedSource, /setSelected\(refreshed\);[\s\S]{0,80}\}, \[records, selected\]\);/);
});

test('connection table sort state round-trips through the URL', () => {
  assert.match(combinedSource, /c-sort/);
  assert.match(combinedSource, /c-order/);
  assert.match(combinedSource, /applyTableSort[\s\S]{0,1200}replaceState/);
});

test('connection table paginates on the server with a standalone pager', () => {
  // W3（Task 10 根因的架构级规避）：分页由 useServerPagination 承担，翻页只改
  // page 参数不动筛选。2026-12-02 收编：分页条由统一表格引擎的 pagination 通路
  // 渲染（不再表外自渲染 ConsolePager）；ConnectionsTable 经 prop 透传给 Surface。
  assert.match(combinedSource, /useServerPagination/);
  assert.match(combinedSource, /fetchConnectionsPage/);
  assert.match(combinedSource, /pagination=\{props\.pagination \?\? false\}/);
  assert.match(combinedSource, /pagination=\{\{[\s\S]{0,200}?total: pagedTotal/);
  // 2.0.18 产品化：默认 100，档位 100/200/500/1000
  // 2026-11-14 修正：原来断言的是 `pageSizeOptions={[...table.pageSizeOptions]}` ——
  // 那个**展开字面量每次渲染都新建数组**，会让 antd Pagination 内部的 Select 持续 setState，
  // 最终把整页推进 React #185（Maximum update depth exceeded）白屏。
  // 正确写法是**直接传原引用**（模块级常量本来就稳定）。断言随之改为「不得出现展开写法」。
  assert.match(combinedSource, /pageSizeOptions: table\.pageSizeOptions/);
  assert.doesNotMatch(
    combinedSource,
    /pageSizeOptions=\{\[\.\.\.table\.pageSizeOptions\]\}/,
    'pageSizeOptions 不得用展开字面量（每帧新数组 → antd 内部无限 setState → 整页白屏）',
  );
  // 质感轮：总数/页长收进结果栏左侧（与分页控制分离）；total=0 仍如实「共 0 条」。
  // 旧实现把总数塞在 Pagination.showTotal（右侧、随控件换行），已由独立 summary 取代。
  assert.match(combinedSource, /summary[:=]/);
  // 2026-11-13：分页器随表格区域下沉，props 收进 table. 命名空间
  // 2026-12-01 容错：分页三元组先归一（Number(x) || 默认）再渲染，
  // 摘要与分页器共用同一组值——服务端不返回 pageNum/pageSize 时不再裸 toLocaleString 崩。
  assert.match(combinedSource, /const pagedTotal = Number\(table\.total\) \|\| 0;/);
  assert.match(combinedSource, /const pagedSize = Number\(table\.pageSize\) \|\| 20;/);
  assert.match(combinedSource, /const pagedPage = Number\(table\.pageNum\) \|\| 1;/);
  assert.match(combinedSource, /共 \{pagedTotal\.toLocaleString\(\)\} 条/);
  assert.match(combinedSource, /第 \$\{pagedPage\}\/\$\{pagedPageCount\} 页 · 每页 \$\{pagedSize\.toLocaleString\(\)\} 条/);
  assert.doesNotMatch(combinedSource, /table\.total\.toLocaleString\(\)/, '分页三元组不得裸调 toLocaleString');
  assert.doesNotMatch(combinedSource, /showTotal=/);
  // 2.0.35：范围选择(当前页/全部筛选)移入导出面板 Segmented，不再散在列表控制行
  assert.match(combinedSource, /aria-label="导出范围"/);
  assert.match(combinedSource, /records\.map\(\(record\) => record\.connectionId\)/);
  assert.doesNotMatch(combinedSource, /paginateConnections/);
});

test('table density and column visibility persist under one prefs key', () => {
  // W3 规格D6：密度（紧凑/标准）与列可见性经 connectionTablePrefs 持久化（localStorage
  // infra.conn.tablePrefs.v1），横向滚动宽由 scrollXOf(visibleColumns) 推导——不再硬编码。
  // 2.0.53 bump v2：默认可见列集变了（architecture 隐藏），键版本切割旧存量
  assert.match(combinedSource, /infra\.conn\.tablePrefs\.v2/);
  assert.match(combinedSource, /mergeColumnPrefs\(/);
  assert.match(combinedSource, /visibleColumns\(tablePrefs\)/);
  // 71 轮续：scroll.x 按最终列宽合计推导（列定义已含宽屏末列填充，
  // 窄视口无填充时与 scrollXOf 同值）
  assert.match(combinedSource, /columns\.reduce\(\(sum, column\) => sum \+ \(typeof column\.width === 'number' \? column\.width : 0\), 0\)/);
  // 2026-12-02 密度切换单源：选项映射收进 DensitySwitch（DENSITIES 只在特征层一份），
  // 这里锁「连接中心经同一组件接受密度选择」而非旧的字面 DENSITIES 引用。
  assert.match(combinedSource, /<DensitySwitch variant="icon" value=\{tablePrefs\.density\} onChange=\{applyTableDensity\} \/>/);
  assert.doesNotMatch(combinedSource, /x: 2860/);
});

test('connection table and drawer expose complete safe coordinates and product-oriented sections', () => {
  for (const field of [
    'nacosServerAddress', 'namespaceId', 'namespaceName', 'accessMode',
    'connectivityStatus', 'reasonCode',
  ]) {
    assert.match(combinedSource, new RegExp(field));
  }
  for (const section of ['Spring Boot / Nacos', '数据库与客户端', '语言与框架', '来源、诊断与审计']) {
    assert.match(combinedSource, new RegExp(section));
  }
});

test('connection diagnostics identifies the parser and observed field names', () => {
  assert.match(combinedSource, /selected\.parserType/);
  assert.match(combinedSource, /selected\.observedFieldNames/);
  assert.match(combinedSource, /解析器/);
  assert.match(combinedSource, /已检测字段/);
});

test('connection drawer reuses the product-facing credential classification', () => {
  assert.match(combinedSource, /const selectedCredentialPresentation = selected/);
  assert.match(combinedSource, /connectionCredentialPresentation\(selected\)/);
  assert.match(combinedSource, /selectedCredentialPresentation\?\.label/);
});

test('sensitive reveal and copy actions expose one guarded in-flight state', () => {
  // 2026-11-13：闸门（快照门 / 全局互斥 / 只清自己的键）下沉到 useConnectionSecretGate。
  // 断言按归属改读 hook，**三条语义逐条保留**；行内 loading 的接线仍在页面，断言不动。
  const gateSource = stripComments(readFileSync(
    new URL('../src/hooks/useConnectionSecretGate.ts', import.meta.url),
    'utf8',
  ));
  assert.match(gateSource, /const \[secretActionKey, setSecretActionKey\] = useState<string \| null>\(null\)/);
  assert.match(gateSource, /`reveal:\$\{record\.connectionId\}:\$\{field\}`/);
  assert.match(gateSource, /`copy:\$\{record\.connectionId\}:\$\{format\}`/);
  assert.match(gateSource, /setSecretActionKey\(\(current\) => \(current === actionKey \? null : current\)\)/);
  assert.match(combinedSource, /loading=\{secretActionKey === `reveal:/);
  assert.match(combinedSource, /loading=\{secretActionKey === `copy:/);
  assert.match(combinedSource, /disabled=\{Boolean\(secretActionKey\) \|\| snapshotExpired/);
  // 闸门必须仍在页面装配（否则行内 loading 永远拿不到在途键）
  assert.match(source, /useConnectionSecretGate\(\{/);
});

test('connection table column set comes from the prefs registry (10 columns, 8 visible)', () => {
  // W3：列定义收敛到 connectionTablePrefs 注册表；Group/安全端点/账号/权限/权限证明列
  // 退役（信息保留在抽屉），凭据列渲染逻辑不变。
  // Plan2-B3：验证/解析/环境列退役（健康槽与连接名+环境槽取代）。
  for (const title of [
  // 坐标台：提供商列标题中文化 Provider → 提供方（界面文案全中文契约）。
    '提供方', '产品', '连接名', '健康', '凭据', '架构', '操作',
    '实例坐标', 'Namespace', 'Data ID',
  ]) {
    assert.match(columnPrefsSource, new RegExp(`title: '${title}'`));
  }
  for (const retiredTitle of ['验证', '解析']) {
    assert.doesNotMatch(columnPrefsSource, new RegExp(`title: '${retiredTitle}'`));
  }
  assert.doesNotMatch(columnPrefsSource, /Group/);
  assert.doesNotMatch(columnPrefsSource, /安全端点/);
  assert.doesNotMatch(columnPrefsSource, /账号/);
  assert.doesNotMatch(columnPrefsSource, /权限/);
  assert.match(combinedSource, /connectionCredentialPresentation/);
});

test('connection table exposes one primary client copy action and keeps secondary actions consolidated', () => {
  assert.doesNotMatch(combinedSource, /renderSafeCopyCell/);
  assert.doesNotMatch(combinedSource, /connection-cell-copy/);
  assert.match(combinedSource, /label="复制首选客户端配置"/);
  assert.match(combinedSource, /aria-label="更多连接操作"/);
  // 2.0.53：「查看详情」钮退役——与点行开抽屉完全重复；键盘路径由行级
  // Enter/Space 激活补齐（防复活：不许多钮同一动作占操作列宽度）。
  assert.doesNotMatch(combinedSource, /aria-label="查看详情"/);
  // 行级键盘激活 2.0.30 起即有（带子元素让位守卫）——Eye 退役后键盘路径不受影响
  assert.match(combinedSource, /event\.key === 'Enter' \|\| event\.key === ' '/);
  assert.doesNotMatch(combinedSource, /connection-quick-actions \.[\s\S]{0,80}flex: 0 0 28px/);
  assert.match(combinedSource, /label: '复制安全字段'/);
  assert.match(combinedSource, /label: '复制 Nacos 坐标'/);
  assert.match(combinedSource, /label: '在资源中心查找'/);
  // Nacos 坐标三段分击复制（handover 6.6 #3）；W3：Group 列退役（信息保留抽屉），
  // 表格不再暴露 Group 分击复制——防复活。2026-12-02 外壳收敛到 CopyButton，可访问名走 label。
  assert.match(combinedSource, /label=\{`复制 Namespace/);
  assert.doesNotMatch(combinedSource, /label=\{`复制 Group/);
  assert.match(combinedSource, /label=\{`复制 Data ID/);
  assert.match(combinedSource, /copySafeDetailValue/);
  // 2026-08-31 手动复制兜底契约：失败不再出「请检查剪贴板权限」error——
  // 统一落 copyWithManualFallback，抽屉全选待 Ctrl+C（错误文案禁复活）。
  // 批量复制（计数文案是特制聚合句）仍直调兜底链；单值复制 2026-12-02 起走 copyWithToast
  // 单源（空值/掩码守卫 '••••••••' + 摘要 + unverified 自救），页面不再手写守卫。
  assert.match(combinedSource, /copyWithManualFallback\(result\.text, '安全字段'\)/);
  assert.match(combinedSource, /copyWithToast\(value, label\)/);
  assert.match(combinedSource, /copyWithManualFallback\(result\.text, 'Nacos 安全坐标'\)/);
  assert.doesNotMatch(combinedSource, /复制失败，请检查浏览器剪贴板权限/);
  assert.match(combinedSource, /onCopy: copyable \? \(\) => void copySafeDetailValue\(rendered, label\) : undefined/);
  const kvSource = stripComments(readFileSync(
    new URL('../src/components/KeyValueList.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(kvSource, /<CopyButton/);
  assert.doesNotMatch(combinedSource, /normalized === MASKED_SECRET/, '单值复制的掩码守卫收进 copyWithToast，页面不许手写第二套');
});

test('batch copy lets users choose one column or multiple safe fields', () => {
  assert.match(combinedSource, /DEFAULT_CONNECTION_COPY_FIELDS/);
  assert.match(combinedSource, /buildSafeConnectionFieldCopy/);
  assert.match(combinedSource, /label: '选择字段复制'/);
  assert.match(combinedSource, /批量复制/);
  assert.match(combinedSource, /title="复制所选字段"/);
  assert.match(combinedSource, /aria-label="选择要复制的安全字段"/);
  assert.match(combinedSource, /选择一个字段时按单列复制/);
  assert.match(combinedSource, /仅包含当前列表已展示的安全字段/);
});

test('connection table uses opaque fixed cells and non-wrapping headers', () => {
  // 2026-11-12 行底收口：固定格仍需不透明（滚动内容不得透出），但底色改读行变量
  // --row-bg，使斑马/悬停/异常/勾选与滚动格同色——常量底会把一条行带切成列块。
  assert.match(
    styles,
    /\.console-table \.ant-table-tbody > tr > td\.ant-table-cell\[class\*='ant-table-cell-fix-'\][\s\S]{0,140}background-color:\s*var\(--row-bg,\s*var\(--infra-table-fixed-bg\)\)\s*!important;/,
  );
  assert.match(styles, /\.console-table \.ant-table-tbody > tr > td \{[\s\S]{0,200}background-color:\s*var\(--row-bg,\s*var\(--infra-panel-bg\)\);/);
  assert.match(
    styles,
    /\.console-table \.ant-table-column-title\s*{[^}]*white-space:\s*nowrap;[^}]*text-overflow:\s*ellipsis;/,
  );
});

test('single and batch selections choose explicit target tools instead of a fixed template', () => {
  // 2.0.35 用户决策（过度设计收敛）：19 项目标自由勾选 → 三大类家族单选
  // （Properties / JSON·机器可读 / Nacos 安全坐标）；ASSISTED_COPY 工具组整组下线。
  assert.match(combinedSource, /CONNECTION_TEMPLATE_FAMILY_LABELS/);
  assert.match(combinedSource, /aria-label="导出格式家族"/);
  assert.match(combinedSource, /aria-label="单条导出格式"/);
  // 家族→模板键派生（预检/导出请求仍送完整 templateKeys，后端契约不变）
  assert.match(combinedSource, /templateFamilyOf/);
  assert.doesNotMatch(combinedSource, /aria-label="导出到"/);
});



test('batch export defaults to unique infrastructure and can prefer a local-debug provider', () => {
  assert.match(combinedSource, /deduplicationMode/);
  assert.match(combinedSource, /UNIQUE_CONNECTION/);
  assert.match(combinedSource, /SOURCE_REFERENCE/);
  assert.match(combinedSource, /aria-label="去重方式"/);
  assert.match(combinedSource, /aria-label="主 Provider"/);
  assert.match(combinedSource, /preferredProvider/);
  assert.match(combinedSource, /配置引用/);
  assert.match(combinedSource, /唯一连接/);
  assert.match(combinedSource, /重复引用/);
  assert.match(combinedSource, /Provider 策略/);
  assert.match(combinedSource, /PREFER_WITH_FALLBACK/);
  assert.match(combinedSource, /ONLY_PREFERRED/);
  assert.match(combinedSource, /目标 Provider 连接/);
  assert.match(combinedSource, /其他 Provider 回退/);
  assert.match(combinedSource, /Provider 排除/);
  assert.match(combinedSource, /来源引用/);
  assert.match(combinedSource, /适配工具/);
  assert.match(combinedSource, /本地调试方案/);
});

test('connection workbench keeps dense controls, batch actions, and tabs inside the page layout', () => {
  assert.match(styles, /\.infra-connection-health-band\s*{/);
  assert.match(styles, /\.infra-connection-filter-row\s*{/);
  assert.match(styles, /\.connection-batch-bar\s*{/);
  assert.match(styles, /\.infrastructure-tab-content\s*{/);
  // 2026-09-02 工具层压缩：标题行 padding-top 6→2px（KPI 紧凑卡 40px 内足够）
  assert.match(styles, /\.infrastructure-summary\s*{[\s\S]*padding-top:\s*2px/);
  assert.match(styles, /@media \(max-width: 1180px\)[\s\S]*grid-template-columns:\s*repeat\(4,/);
  assert.match(
    styles,
    /@media \(max-width: 1180px\)[\s\S]*\.connection-local-debug-grid\s*{[\s\S]*repeat\(2,/,
  );
  assert.match(
    styles,
    /\.connection-local-debug-heading\s*>\s*\.ant-space\s*{[^}]*flex:\s*1\s+1\s+auto;[^}]*justify-content:\s*flex-end;/,
  );
  assert.match(styles, /\.connection-local-debug-heading\s*>\s*div:first-child\s*{/);
  assert.doesNotMatch(styles, /\.connection-local-debug-heading\s*>\s*div\s*{/);
  assert.doesNotMatch(styles, /@media \(max-width: 1440px\)\s*{\s*\.connection-overview/);
});

test('batch workbench uses balanced columns on medium desktops and stacks only at the compact breakpoint', () => {
  assert.match(
    styles,
    /\.connection-local-debug-grid\s*\{[^}]*grid-template-columns:\s*minmax\(0, 0\.8fr\)\s+minmax\(0, 1\.2fr\)\s+minmax\(0, 1\.35fr\);/,
  );
  assert.match(
    styles,
    /\.connection-local-debug-step\s*\{[^}]*grid-template-columns:\s*minmax\(0, 1fr\);/,
  );

  const desktopBreakpoint = styles.indexOf('@media (max-width: 1440px)');
  const nextDesktopBreakpoint = styles.indexOf('@media', desktopBreakpoint + 1);
  const desktopStyles = styles.slice(desktopBreakpoint, nextDesktopBreakpoint);
  assert.ok(desktopBreakpoint >= 0);
  assert.match(
    desktopStyles,
    /\.connection-local-debug-grid\s*{[^}]*grid-template-columns:\s*repeat\(3, minmax\(0, 1fr\)\);/,
  );
  assert.doesNotMatch(
    desktopStyles,
    /\.connection-batch-bar\s*{[^}]*flex-direction:\s*column;/,
  );

  const compactBreakpoint = styles.indexOf('@media (max-width: 1180px)');
  const nextCompactBreakpoint = styles.indexOf('@media', compactBreakpoint + 1);
  const compactStyles = styles.slice(compactBreakpoint, nextCompactBreakpoint);
  assert.ok(compactBreakpoint >= 0);
  assert.match(compactStyles, /\.connection-batch-bar\s*{[^}]*flex-direction:\s*column;/);
  assert.match(compactStyles, /\.connection-local-debug-actions\s*{[^}]*flex:\s*1\s+1\s+auto;/);
});

test('medium desktop batch workbench compacts descriptive chrome so one data row remains visible', () => {
  const densityBreakpoint = styles.indexOf('@media (max-width: 1440px)');
  const nextDensityBreakpoint = styles.indexOf('@media', densityBreakpoint + 1);
  const densityStyles = styles.slice(densityBreakpoint, nextDensityBreakpoint);

  assert.ok(densityBreakpoint >= 0);
  assert.match(densityStyles, /\.connection-batch-bar\s*{[^}]*padding:\s*5px\s+10px;/);
  assert.match(densityStyles, /\.connection-batch-summary\s*{[^}]*gap:\s*8px;/);
  assert.match(
    densityStyles,
    /\.connection-local-debug-heading\s*>\s*div:first-child\s*{[^}]*display:\s*flex;[^}]*flex:\s*1\s+1\s+0;[^}]*overflow:\s*hidden;/,
  );
  assert.match(
    densityStyles,
    /\.connection-local-debug-heading\s*>\s*div:first-child\s*>\s*\.ant-typography:first-child\s*{[^}]*flex:\s*0\s+0\s+auto;[^}]*white-space:\s*nowrap;/,
  );
  assert.match(
    densityStyles,
    /\.connection-local-debug-heading\s*>\s*\.ant-space\s*{[^}]*flex:\s*0\s+0\s+auto;[^}]*flex-wrap:\s*nowrap;/,
  );
  assert.match(
    densityStyles,
    /\.connection-local-debug-step\s*{[^}]*gap:\s*5px;[^}]*padding:\s*6px\s+8px;/,
  );
  assert.match(
    combinedSource,
    /className="connection-local-debug-heading"[\s\S]{0,480}ellipsis=\{\{ tooltip: true \}\}/,
  );
});

test('terminal job outcome is a compact retryable status instead of a second progress panel', () => {
  assert.match(
    styles,
    /\.connection-job-outcome\s*{[^}]*display:\s*flex;[^}]*background:\s*var\(--qh-muted-bg\);/,
  );
  assert.match(styles, /\.connection-job-outcome-copy\s*{/);
  assert.match(
    styles,
    /@media \(max-width: 760px\)[\s\S]*\.connection-job-outcome\s*{[^}]*align-items:\s*stretch;[^}]*flex-direction:\s*column;/,
  );
});

test('connection page keeps the 1280 by 720 workbench dense enough for an internal table viewport', () => {
  // 1.0.18：page 固定高+overflow-y auto 兜底（iframe 嵌入形态同构），region flex:1 接管表格区高度
  // 2.0.15: height 改 max(calc(100vh - 136px), 400px) 兜底（iframe 极矮视口）
  // 2026-09-04 header 48→40：沉到底公式 74→66（40 头+20 上+6 下）
  assert.match(
    styles,
  // 2.0.46：硬编码 66px 收敛成 --infra-shell-budget（壳边距变量化后四处读同一数）。
    /\.infrastructure-connections-page\.page-panel\s*{[^}]*height:\s*max\(calc\(100vh - var\(--infra-shell-budget\)\), 400px\);[^}]*overflow-y:\s*auto\b/,
  );
  // 首屏状态收敛为单行健康带，替代原 10 格 KPI 卡片网格（min-height:50px 卡片已随网格删除）。
  assert.match(styles, /\.infra-connection-health-band\s*{[^}]*flex:\s*0 0 auto;/);
  // 2026-12-07：连接表收编为全站唯一表格组件 ConsoleTable（size="small" 由引擎统一下发）。
  assert.match(combinedSource, /<ConsoleTable<InfrastructureConnectionVO>/);
  const surface = readFileSync(new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8');
  assert.match(surface, /size="small"/, '统一引擎必须以 small 密度渲染（与 1280×720 视口口径一致）');
});

test('frozen selection status stays inline so the table keeps its viewport height', () => {
  assert.match(combinedSource, /已按原筛选冻结选择/);
  assert.doesNotMatch(combinedSource, /className="connection-selection-alert"/);
  assert.doesNotMatch(styles, /\.connection-selection-alert\s*{/);
});

test('active batch selection replaces editable filters with a compact frozen-scope focus band', () => {
  assert.match(
    combinedSource,
    /filterAllMode \? \(\s*<section className="connection-selection-focus">/,
  );
  assert.match(combinedSource, /批量范围已冻结/);
  assert.match(combinedSource, /调整筛选/);
  assert.match(
    combinedSource,
    /className="connection-selection-focus"[\s\S]{0,800}dispatchSelection\(\{ type: 'CLEAR' \}\)[\s\S]{0,220}调整筛选/,
  );
  assert.match(
    styles,
    /\.connection-selection-focus\s*{[^}]*display:\s*flex;[^}]*min-height:\s*44px;[^}]*background:\s*var\(--qh-muted-bg\);/,
  );
  assert.match(styles, /\.connection-selection-focus-copy\s*{/);
});

test('connection action column stays reachable and cannot reveal scrolled content underneath', () => {
  // W3：sticky 冻结列收敛为左端两列（环境/连接名，antd6 原生 sticky）；操作列改普通列，
  // 可达性由列序保障（操作紧随架构列，位于隐藏坐标列之前，见下方列序锁测试）。
  assert.match(columnPrefsSource, /key: 'actions'/);
  assert.doesNotMatch(columnPrefsSource, /fixed: 'right'/);
  assert.match(
    styles,
    /\.console-table \.ant-table-tbody > tr > td\.ant-table-cell\[class\*='ant-table-cell-fix-'\][\s\S]{0,140}var\(--row-bg,\s*var\(--infra-table-fixed-bg\)\)/,
  );
});

test('connection table region keeps pager visible via flex chain with sticky header (1.0.18)', () => {
  // JS 量高在 iframe 嵌入形态把分页器挤出/遮挡（两轮产线实测）——region flex 列链 + 表体
  // flex:1 + 表头 sticky：分页器永在 flex 末尾占位，表头滚动时语义不丢
  assert.match(
    styles,
    /\.connection-table-region\s*{[^}]*flex:\s*1 1 auto;[^}]*display:\s*flex;[^}]*flex-direction:\s*column;/,
  );
  assert.match(
    styles,
    /\.connection-table-region \.ant-table-content[^{]*\{[^}]*flex:\s*1 1 auto;[^}]*overflow:\s*auto;/,
  );
  assert.match(
    styles,
    /\.connection-table-region \.console-table \.ant-table-thead > tr > th[^{]*\{[^}]*position:\s*sticky;/,
  );
  // scroll.y 不得回归（JS 量高已删）；硬编码宽度 2860 不得以任何形态回归（W3 scrollXOf）
  assert.doesNotMatch(combinedSource, /scroll=\{\{ x: 2860, y:/);
  assert.doesNotMatch(combinedSource, /2860/);
});

test('connection table no longer measures body height in JS (flex layout replaces it, 1.0.18)', () => {
  assert.doesNotMatch(combinedSource, /new ResizeObserver\(updateHeight\)/);
  assert.doesNotMatch(combinedSource, /tableScrollHeight/);
  assert.doesNotMatch(combinedSource, /calculateConnectionTableScrollHeight\(/);
});

test('connection page runs refresh and verification through the shared infrastructure socket', () => {
  assert.match(combinedSource, /requestUserEvent/);
  assert.match(combinedSource, /socket\/infraSocket/);
  assert.doesNotMatch(combinedSource, /INFRASTRUCTURE_USER_EVENT_TYPES/);
  assert.doesNotMatch(combinedSource, /userEventRequestProtocol/);
  assert.match(combinedSource, /INFRA_CONNECTION_PROGRESS/);
  assert.match(combinedSource, /connectionProgressReducer/);
  assert.match(combinedSource, /'REFRESH'/);
  assert.match(combinedSource, /'VERIFY'/);
  assert.match(combinedSource, /'CANCEL_JOB'/);
  assert.doesNotMatch(combinedSource, /refreshInfrastructureConnections/);
  assert.match(combinedSource, /socketConnected/);
  assert.match(combinedSource, /WebSocket.*重连|连接.*恢复/);
});

test('connection page exposes preflight categories and production read-only confirmation', () => {
  assert.match(combinedSource, /'EXPORT_PREFLIGHT'/);
  assert.match(combinedSource, /templateKeys/);
  assert.match(combinedSource, /confirmationToken/);
  assert.match(combinedSource, /PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED/);
  assert.match(combinedSource, /生产只读/);
  assert.match(combinedSource, /导出预检/);
  assert.match(combinedSource, /downloadInfrastructureExport/);
  assert.match(combinedSource, /saveInfrastructureExport/);
  assert.match(combinedSource, /summarizeInfrastructurePreflightReasons/);
  assert.match(combinedSource, /受限原因/);
  assert.match(combinedSource, /localDebugProviderExclusionGuidance/);
  assert.match(combinedSource, /connection-provider-exclusion-guidance/);
});

test('closing preflight discards the short-lived production confirmation token', () => {
  assert.match(
    combinedSource,
    /onClose=\{\(\) => \{[\s\S]{0,180}setPreflightOpen\(false\);[\s\S]{0,120}setPreflight\(null\);/,
  );
});

test('active source progress shows the current stage completed and total counts', () => {
  assert.match(combinedSource, /currentStageProgress/);
  assert.match(combinedSource, /currentStageProgress\.completed/);
  assert.match(combinedSource, /currentStageProgress\.total/);
});

test('completed jobs stop rendering the full five-stage progress panel', () => {
  assert.match(combinedSource, /detailedProgressVisible/);
  assert.match(combinedSource, /\['QUEUED', 'RUNNING'\]\.includes\(progress\.status\)/);
  assert.doesNotMatch(combinedSource, /progress\.jobId && progress\.status !== 'IDLE'/);
});

test('terminal jobs keep a compact result and retry the original verification scope', () => {
  assert.match(combinedSource, /connectionJobOutcome/);
  assert.match(combinedSource, /lastVerificationTarget/);
  assert.match(combinedSource, /rebaseVerificationTarget/);
  assert.match(combinedSource, /className="connection-job-outcome"/);
  assert.match(combinedSource, /按原范围重试/);
  assert.match(
    combinedSource,
    /startLongJob\('VERIFY',\s*retryVerificationTarget\)/,
  );
});

test('expired snapshots still allow a refresh retry but block verification retry', () => {
  assert.match(
    combinedSource,
    /disabled=\{!socketConnected \|\| longJobActive\s*\|\| \(jobOutcome\.retryAction === 'VERIFY'\s*&& \(snapshotExpired \|\| !retryVerificationTarget\)\)\}/,
  );
});

test('connection diagnostics loads and explains verification audit history on demand', () => {
  assert.match(combinedSource, /getInfrastructureVerificationHistory/);
  assert.match(combinedSource, /verificationHistoryPresentation/);
  assert.match(combinedSource, /验证记录/);
  assert.match(combinedSource, /historyLoading/);
  assert.match(combinedSource, /historyRequestRef/);
});

test('connection drawer and vertical stacks use the Ant Design 6 component APIs', () => {
  // Task 6：抽屉宽度由 760 收敛为 720，为底部固定动作区让出纵向空间。
  // 第三十六轮：宽度可拖拽记忆（useResizableDrawer）——width={drawerWidth ?? 默认}
  // 第四十三轮：默认 720→1080（弹窗内表格空间；记忆值优先、窄视口 100vw 兜底不变）
  // 2026-12-14：抽屉外壳走 Ant Design 原生可调宽 API（size 透传给 antd Drawer）。
  assert.match(detailDrawerSource, /<ConsoleDrawer[\s\S]{0,200}storageKey="infra\.connections\.drawerWidth\.v1"[\s\S]{0,120}defaultWidth="min\(1080px, 100vw\)"/);
  const consoleDrawerSource = stripComments(readFileSync(
    new URL('../src/components/ConsoleDrawer.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(consoleDrawerSource, /<Drawer[\s\S]{0,180}size=\{resolvedSize\}/);
  assert.doesNotMatch(combinedSource, /<Drawer[\s\S]{0,180}\bsize=\{760\}/);
  assert.doesNotMatch(combinedSource, /<Drawer[\s\S]{0,180}\bwidth=\{760\}/);
  // v6 竖排拼写是 orientation（导出确认等抽屉/弹层内容仍在用）；
  // 2.0.49 环境列竖排已删，表格行内不再允许竖排 Space（行高统一契约）。
  assert.match(combinedSource, /<Space\s+orientation="vertical"\s+size=\{4\}>/);
  assert.doesNotMatch(combinedSource, /<Space\s+direction="vertical"/);
});

test('connection page uses the Ant Design 6 Alert title API', () => {
  assert.doesNotMatch(combinedSource, /<Alert[\s\S]{0,240}\bmessage=/);
});

test('the page header never renders its own contradictory freshness sentence', () => {
  // The literal “数据有效至” must only exist inside the helper that knows whether the
  // snapshot is still valid, otherwise the expired state contradicts itself again.
  assert.match(combinedSource, /connectionSnapshotFreshnessText\(\{/);
  assert.match(combinedSource, /lastRefreshText: formatDateTime\(lastSuccessfulRefreshAt\)/);
  assert.match(combinedSource, /expiresText: formatDateTime\(cacheExpiresAt\)/);
  assert.doesNotMatch(combinedSource, /数据有效至 \{formatDateTime/);
});

test('greyed batch actions carry their reason for pointer and keyboard users alike', () => {
  // A disabled Ant button swallows hover, so the reason has to hang on the wrapper span,
  // the same fix the row-level copy action already uses.
  assert.match(combinedSource, /batchVerifyBlockedReason = connectionBatchActionBlockedReason\(\{/);
  assert.match(combinedSource, /batchExportBlockedReason = connectionBatchActionBlockedReason\(\{/);
  assert.match(
    batchBarSource,
    /<Tooltip title=\{props\.verifyBlockedReason\} trigger=\{\['hover', 'focus'\]\}>/,
  );
  assert.match(
    batchBarSource,
    /<Tooltip title=\{props\.exportBlockedReason\} trigger=\{\['hover', 'focus'\]\}>/,
  );
  assert.match(batchBarSource, /aria-label=\{props.verifyBlockedReason/);
  assert.match(batchBarSource, /aria-label=\{props.exportBlockedReason/);
  assert.match(batchBarSource, /disabled=\{Boolean\(props.verifyBlockedReason\)\}/);
  assert.match(batchBarSource, /disabled=\{Boolean\(props.exportBlockedReason\)\}/);
  // The old inline conditions must be gone, or the button could be disabled for a reason
  // the tooltip does not know about.
  assert.doesNotMatch(
    combinedSource,
    /disabled=\{snapshotExpired \|\| !socketConnected \|\| longJobActive \|\| !selectedVerificationTarget\}/,
  );
});

test('a batch guard stays focusable only while it actually has something to explain', () => {
  assert.match(batchBarSource, /tabIndex=\{props\.verifyBlockedReason \? 0 : -1\}/);
  assert.match(batchBarSource, /tabIndex=\{props\.exportBlockedReason \? 0 : -1\}/);
});

test('a new snapshot that drops a frozen selection tells the user instead of clearing it quietly', () => {
  assert.match(combinedSource, /const selectionRef = useRef\(selection\);/);
  assert.match(combinedSource, /const previousSelection = selectionRef\.current;/);
  assert.match(
    combinedSource,
    /if \(frozenSelectionDroppedBySnapshot\(previousSelection, nextSnapshotVersion\)\) \{/,
  );
  assert.match(combinedSource, /connectionReasonText\('SNAPSHOT_CHANGED'\)/);
  // The count makes the loss concrete; “please re-confirm” alone hides how much went away.
  assert.match(combinedSource, /selectedConnectionCount\(previousSelection\)/);
});

test('the batch copy action stays available on an expired snapshot', () => {
  // 选择字段复制 and 复制 Nacos 安全坐标 carry no credentials, so an expired snapshot must not
  // take away the one thing that still helps the user hand off a coordinate.
  const batchCopyButton = combinedSource.match(
    /<Button icon=\{<CopyOutlined \/>\} disabled=\{[^}]*\}>\s*批量复制/,
  );
  assert.ok(batchCopyButton, 'batch copy button must still be rendered');
  assert.doesNotMatch(batchCopyButton[0], /snapshotExpired/);
});

test('the sticky identity column and the drawer title are derived, not raw displayName', () => {
  // Measured against the live snapshot through the list API: 483 records carried 17 distinct
  // displayName values and 5 of them covered 459 rows, because the backend named a connection
  // after its Nacos instance. A raw displayName cell therefore printed 20 identical rows and
  // an identical drawer title for every one of them.
  assert.match(combinedSource, /const identity = resolveRowIdentity\(record\);/);
  assert.match(combinedSource, /\{identity\.primary\}/);
  assert.match(combinedSource, /\{connectionPrimaryName\(selected\)\}/);
  assert.doesNotMatch(combinedSource, /\{displayValue\(selected\.displayName\)\}/);

  // Printed unconditionally, the coordinate line repeats the adjacent "Nacos instance" and
  // "Namespace" columns word for word, so it is scoped to the page actually on screen and
  // only rendered for rows that share a name there.
  assert.match(
    combinedSource,
    /connectionRowIdentityResolver\(records\),\s*\n\s*\[records\],/,
  );

  // The namespace cell used to print "prd" and then "ID: prd" on the next line.
  assert.match(combinedSource, /const namespaceIdentity = connectionNamespaceIdentity\(record\);/);
  assert.doesNotMatch(combinedSource, /ID: \{displayValue\(record\.namespaceId\)\}/);
});

test('the export preflight detail names the source coordinate, not just the environment', () => {
  // The preflight table has no Data ID or Namespace column, yet it is the last screen before
  // credentials leave the system. Measured on the live snapshot, one config name repeats across
  // 6 instance/namespace pairs and 3 of them sit in the same environment, so "name + environment"
  // rendered three different connections as three identical rows.
  assert.match(combinedSource, /connectionSourceCoordinate\(item\),/);
  assert.doesNotMatch(
    combinedSource,
    /<Typography\.Text type="secondary">\s*\{connectionEnvironmentLabel\(item\.environment\)\}/,
  );
});

test('the export outcome names the backend reason and admits skipped records', () => {
  assert.match(combinedSource, /infrastructureExportSuccessText\(\{/);
  assert.match(
    combinedSource,
    /const exportSummary = infrastructurePreflightSummary\(preflight\.counts\)/,
  );
  assert.match(combinedSource, /skippedByPolicy: exportSummary\.skippedByPolicy/);
  // 测试角色要在成功提示里确认「到底导出了多少条配置」，而非只是“完成”
  assert.match(combinedSource, /downloadable: exportSummary\.downloadable/);
  assert.match(combinedSource, /infrastructureExportFailureText\(/);
  assert.match(combinedSource, /error instanceof InfrastructureExportError/);
  // One line for every failure sent people back to a preflight that could not fix
  // the record limit or an invalid server-side size limit.
  assert.doesNotMatch(combinedSource, /导出失败或确认已过期/);
});

test('the drawer translates allowed actions instead of printing backend enums', () => {
  assert.match(combinedSource, /connectionAllowedActionSummary\(selected\.allowedActions\)/);
  assert.match(combinedSource, /connectionAllowedActions\(selected\.allowedActions\)\.map/);
  assert.doesNotMatch(
    combinedSource,
    /selected\.allowedActions\.map\(\(action\) => <Tag key=\{action\}>\{action\}<\/Tag>\)/,
  );
});

test('the diagnostics grid hides parser rows the backend never fills', () => {
  // parserType / observedFieldNames only exist on the metadata-only and parse-failure
  // paths, so a parsed record used to read "解析器 -" and "已检测字段 0 个" right above a
  // populated 安全解析结果 list.
  // 2026-12-07：诊断键值网格收编为 KeyValueList，按 hidden 属性条件隐藏空字段
  assert.match(combinedSource, /key: 'parserType'[\s\S]{0,120}hidden: !selected\.parserType/);
  assert.match(combinedSource, /key: 'observedFields'[\s\S]{0,160}hidden: !selected\.observedFieldNames\.length/);
  const kvSource = stripComments(readFileSync(
    new URL('../src/components/KeyValueList.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(kvSource, /items\.filter\(\(item\) => !item\.hidden\)/);
  assert.doesNotMatch(combinedSource, /<dd>\{displayValue\(selected\.parserType\)\}<\/dd>/);
});

test('filter changes load immediately; keyword debounce is owned by SearchBox', () => {
  // 2.0.53 第六轮：SearchBox 内建 300ms 防抖接管关键词合并——加载 effect 再叠 300ms
  // 是 600ms 双税（资源页只吃一层）。加载 effect 必须直调 loadConnections、零 setTimeout；
  // replaceQuery 仍立即置 loading。
  assert.doesNotMatch(
    combinedSource,
    /const timer = window\.setTimeout\(\(\) => \{\s*void loadConnections\(\);?\s*\}, 300\)/,
  );
  assert.match(combinedSource, /setLoading\(true\);\s*setQuery\(nextQuery\)/);
  assert.doesNotMatch(combinedSource, /void loadConnections\(query\);\s*\}\)?, \[loadConnections, query\]\)\n\s*const replaceQuery/);
  // 守卫前提正向锁：防抖必须由 SearchInput 内建承担（删掉它=每击键直发请求，测试也绿）
  const searchInputSource = stripComments(readFileSync(
    new URL('../src/components/SearchInput.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(searchInputSource, /debounceRef\.current = window\.setTimeout/);
  assert.match(searchInputSource, /window\.clearTimeout\(debounceRef\.current\)/);
});

test('keyword search moves into SearchBox with server-recognized syntax', () => {
  // W3：防抖/斜杠聚焦/挂载自动聚焦由 SearchBox 组件内建（Task 12）；页面只保留
  // applyKeyword 提交路径（关键词变化必须重置页码）。后端自行识别 ~/* 语法——
  // syntax.value 仅展示，前端不再自行解析。连接侧 suggest 端点未上线，V1 降级为
  // 空建议（关键词即搜已够快，后端补 suggest 后接入）。
  assert.match(combinedSource, /<SearchInput/);
  assert.match(combinedSource, /value=\{query\.keyword \|\| ''\}/);
  assert.match(combinedSource, /onDebouncedChange=\{applyKeyword\}/);
  assert.match(searchBoxSource, /fetchSuggestionsRef\.current\?\.\(q, signal\) \?\? Promise\.resolve\(\[\]\)/);
  assert.match(combinedSource, /placeholder="搜索连接名 \/ Data ID \/ 实例 \/ Namespace（按 \/ 聚焦）"/);
  assert.doesNotMatch(combinedSource, /keywordDebounceRef/);
  assert.doesNotMatch(combinedSource, /handleKeywordChange/);
  assert.doesNotMatch(combinedSource, /const \[keyword, setKeyword\]/);
});

test('overview shows its filtered scope so KPI changes are self-explanatory', () => {
  // 概览 KPI 描述「当前筛选范围内」的连接；当概览模式或环境/产品筛选生效时，用 scope 标签
  // 讲清楚统计口径，联动体验不再让用户看到“可用”数量变化却不知道原因。
  assert.match(combinedSource, /const overviewScope = useMemo\(/);
  assert.match(combinedSource, /connectionOverviewScope\(query\)/);
  // 2.0.22 深度重构：文字墙 → KPI 卡片行（scope tag 移入行尾）
  assert.match(combinedSource, /className="connection-kpi-row"/);
  assert.match(combinedSource, /className=\{`connection-overview-scope\$\{overviewScope\.scoped \? ' is-scoped' : ''\}`\}/);
  // 2.0.29 CSS 卫生整治：2.0.22 之前的 scope-row 文字墙布局类已随 KPI 重构退役，不得回归
  assert.doesNotMatch(styles, /connection-overview-scope-row/);
});

test('overview gives product/business a one-line natural-language conclusion', () => {
  // 产品/业务无需从多列数字聚合即可得到「共 N、可复用 M（xx%）、待验证/不可达」，不必读内部码。
  // 2.0.22 深度重构：结论句降为总量卡 hover tooltip（信息不丢，头部噪音下降）。
  // 2.0.28：tooltip 同时并入页/总范围说明（本页 N / 共 M），单一 hover 全知晓。
  assert.match(combinedSource, /const overviewConclusion = useMemo\(/);
  assert.match(combinedSource, /connectionOverviewConclusion\(\{/);
  assert.match(combinedSource, /overviewConclusion, total > records\.length/);
  assert.match(styles, /\.connection-kpi-card\s*{/);
});

test('W20 code-chip 原语落 polish.css，两表名称列一处规则两页套用；KPI 格距对齐 32px 档', () => {
  // 斥候G 双证审计 TOP5-1/TOP5-4：等宽坐标 chip 原语（配方照抄 mcp-tools.css 的
  // .mcp-card code：bg-code 底 + 1px 6px 内距 + md 圆角 + mono）落在 polish.css，
  // 连接表/资源表名称列 strong 同一规则受益（另三处套用：links 地址、sources
  // hex/字段列——各页契约各自钉）。fit-content 防 chip 挂在 flex/grid 子项上铺满整列。
  const chip = /\.infra-code-chip\s*\{([^}]*)\}/.exec(styles);
  assert.ok(chip, 'polish.css 缺 .infra-code-chip 原语');
  assert.match(chip[1], /background:\s*var\(--qh-bg-code\)/, 'chip 底必须走 bg-code');
  assert.match(chip[1], /padding:\s*1px 6px/, 'chip 内距必须是 1px 6px（mcp 配方）');
  assert.match(chip[1], /border-radius:\s*var\(--infra-radius-md\)/, 'chip 圆角必须走 md 档令牌');
  // 2.0.104 防御修随迁：fit-content→display:inline-block（真机 DPI 缩放态测量循环
  // 震荡=产线「点击搜索框疯狂抖动」实报的最自洽根因候选；inline-block 同样收缩
  // 包裹且无测量循环），断言随之改锁新形态并禁回 fit-content 旧形态。
  assert.match(chip[1], /display:\s*inline-block/, 'chip 必须 inline-block 收缩包裹');
  assert.doesNotMatch(chip[1], /width:\s*fit-content/, 'fit-content 已因缩放态抖动退役');
  // W21（2026-11-20 防御收窄）：资源表侧 .ant-table-cell → td——antd v6 表头 th 同挂
  // .ant-table-cell，宽选择器会误染表头 strong；.connection-compact-cell 挂点全查为
  // 表格数据格（connectionColumnRenderers + ExportDrawer 导出确认表），保持不收。
  const nameRule = /\.connection-compact-cell strong,\s*\.infra-resource-table td strong\s*\{([^}]*)\}/.exec(styles);
  assert.ok(nameRule, '找不到两表名称列的 strong 等宽规则');
  assert.match(nameRule[1], /background:\s*var\(--qh-bg-code\)/, '连接表/资源表名称列未套 chip 底');
  assert.match(nameRule[1], /border-radius:\s*var\(--infra-radius-md\)/, '名称列 chip 圆角未走 md 档');
  // TOP5-4：读数带格距同径——control-plane.css 让 .infra-readout-cell 与 .connection-kpi-card 同规则同距，零 margin-right
  const kpi = /body \.infra-console-shell \.infra-readout-cell,\s*body \.infra-console-shell \.connection-kpi-card\s*\{([^}]*)\}/.exec(styles);
  assert.ok(kpi, '找不到 .infra-readout-cell 与 .connection-kpi-card 共享规则');
  assert.match(kpi[1], /padding:\s*4px 10px/, 'KPI 卡应与 readout-cell 共用精密控制面紧凑内距');
  assert.doesNotMatch(kpi[1], /margin-right:/, 'KPI 卡不得再有 margin-right');
});

test('connection table pushes sorting to the server across pages', () => {
  // W3：排序下推服务端（sortBy 白名单 name/verifiedAt/latency 由后端约束），
  // 前端只持 tableSort 状态并映射 sortBy/sortOrder；列头 sorter 布尔形式，
  // 排序变更回第一页并重载。空值沉底等排序细节由服务端统一保证。
  // 2.0.33：排序状态从 URL 恢复（c-sort/c-order），不再恒 null 初始化
  assert.match(combinedSource, /const \[tableSort, setTableSort\] = useState<TableSortState \| null>\(\(\) =>/);
  assert.match(combinedSource, /sortBy: sort\?\.field/);
  assert.match(combinedSource, /sortOrder: sort\?\.order === 'ascend' \? 'asc' : 'desc'/);
  // Plan2-B3：验证列退役后 verifiedAt 一度无表头入口；2026-09-04 表格交互轮有意恢复
  // ——入口挂健康列（key=health→verifiedAt 映射），后端白名单未动。name+health 两列可排序
  // 2026-12-07 表格统一：列声明 sortKind（name=text / health=time），排序受控态与三态图标由 ConsoleTable 承载
  assert.match(columnRenderersSource, /key: 'name'[\s\S]{0,120}sortKind: 'text'/);
  assert.match(columnRenderersSource, /key: 'health'[\s\S]{0,120}sortKind: 'time'/);
  const consoleTableSource = stripComments(readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(consoleTableSource, /const single = Array\.isArray\(sorter\) \? sorter\[0\] : sorter;/);
  assert.match(combinedSource, /handleConsoleSortChange/);
  assert.match(combinedSource, /setTableSort\(/);
  assert.doesNotMatch(combinedSource, /sortConnections/);
  assert.doesNotMatch(combinedSource, /compareConnectionField/);
  assert.doesNotMatch(combinedSource, /visibleRecords/);
});

test('Plan2-D1 抽屉两态：tab 退休，主动作常驻顶部，四折叠区默认收起', () => {
  // 第一屏永远先回答「能否用、怎么拿走」：畅通=连接串预览+复制动作；
  // 受阻=三步进度+「现在就能做的」。Tabs 与 drawerActiveTab 退役（防复活）。
  assert.match(combinedSource, /const drawerPrimaryAction = selected \? \(/);
  assert.match(combinedSource, /drawerStateOf\(\{/);
  assert.match(combinedSource, /drawerDecision\.state === 'blocked'/);
  assert.match(combinedSource, /exportStepsProgress\(\{/);
  assert.match(combinedSource, /nowPossibleActions\(selected\)/);
  assert.match(combinedSource, /nowPossibleActions\(selected\)/);
  // 2.0.53 折叠头摘要：四折叠区默认收起，头部即带该区关键值（坐标摘要/最近验证/资源数）
  assert.match(combinedSource, /label: \(<span className="connection-drawer-fold-head">连接坐标\{foldHint\(safeEndpointSummary\(selected\.endpointSummary\)\)\}<\/span>\)/);
  assert.match(combinedSource, /验证历史\{foldHint\(lastVerified\)\}/);
  assert.match(combinedSource, /关联资源\{foldHint\(relatedCounts\.resources == null \? \(connectionResourceCountLabel\(selected\?\.resourceCount\) \?\? EMPTY_VALUE\)/);
  // 记忆性审计#2（2026-09-04）：折叠区改受控 activeKey（useState<string[]>([]) 初始
  // 仍为全收起）——展开态跨抽屉开合保留，默认收起语义不变
  assert.match(combinedSource, /useState<string\[\]>\(\[\]\)/, '折叠区受控且初始全收起');
  assert.match(combinedSource, /activeKey=\{drawerFoldKeys\}/);
  assert.doesNotMatch(combinedSource, /<Tabs/);
  assert.doesNotMatch(combinedSource, /drawerActiveTab/);
  // 首选复制主操作仍在（提升为顶部连接串动作）
  assert.match(combinedSource, /label="复制首选客户端配置"/);
});

test('connection drawer merges duplicate status alerts into one actionable row', () => {
  assert.match(combinedSource, /infra-connection-drawer-status/);
  // 状态行与 footer 两处验证入口统一引用共享术语常量（只读验证）
  assert.equal(combinedSource.match(/INFRA_TERMS\.verifyReadonly/g)?.length ?? 0, 2);
});

test('connection drawer exposes a fixed next-step action bar', () => {
  assert.match(combinedSource, /infra-connection-drawer-nextstep/);
  assert.match(combinedSource, /INFRA_TERMS\.verifyReadonly/);
  assert.match(combinedSource, /查看资源/);
  assert.match(combinedSource, /导出此项/);
});

test('connection empty result offers cross-page next steps', () => {
  // 2026-12-03 收编 ResetFiltersButton：文案在组件内单源，页面只保留接线。
  assert.match(combinedSource, /<ResetFiltersButton/);
  // 实文案是「去资源中心搜索」（旧断言匹配注释旧称）；空态渲染已下沉 ConnectionsTable
});

test('ops sees which sources failed when the snapshot is degraded', () => {
  // 运维在 DEGRADED 时需要逐来源反馈「哪个挂了、是否旧数据、原因」，而非只给一个汇总数字
  assert.match(combinedSource, /const unavailableConfiguredSources = configuredSources\.filter/);
  assert.match(combinedSource, /snapshotBanner\.kind === 'DEGRADED'[\s\S]{0,40}?unavailableConfiguredSources\.length/);
  assert.match(combinedSource, /connection-source-health-detail infra-slim-alert/);
  assert.match(combinedSource, /source\.sourceDisplayName \|\| source\.sourceKey/);
  assert.match(styles, /\.connection-source-health-list\s*{/);
});

test('connection page uses current antd destroy API', () => {
  // antd 6 已废弃 destroyOnClose，统一走 destroyOnHidden，消除运行时废弃警告
  assert.doesNotMatch(combinedSource, /destroyOnClose/);
  assert.match(combinedSource, /destroyOnHidden/);
});

test('verification panel offers scoped actions and post-run failure filter', () => {
  assert.match(combinedSource, /infra-connection-verify-panel/);
  assert.match(combinedSource, /验证当前筛选/);
  assert.match(combinedSource, /验证当前页/);
  assert.match(combinedSource, /查看失败/);
});

test('failed verification rows expose inline diagnostics without drawer navigation', () => {
  assert.match(combinedSource, /infra-connection-row-diagnosis/);
  assert.match(combinedSource, /expandable/);
});

test('redis key probe entry is gated by product, environment and config permission', () => {
  // 探活 API 住在 api/infrastructure.ts，端点 token（redis-key/probe）的断言见
  // infrastructureApiContract.test.ts；这里 pin 页面侧的接线和三重门控。
  assert.match(combinedSource, /probeRedisKey/);
  assert.match(combinedSource, /Key 探活/);
  assert.match(combinedSource, /infra:connection:config/);
  // prod 连接永不显示探活入口（红线 #1/#7）：门控独立于 PermissionButton 存在，
  // 即使权限判断变化，prod 门控也不能被绕过。判定走共享的 isProductionEnvironment
  // （小写归一化覆盖 prd/prod/production 及大小写变体），行为用例见 connectionCapabilities.test.ts。
  assert.match(combinedSource, /isProductionEnvironment/);
  // 探活结果只展示连通性/命中数量/耗时，永不展示任何 Key 内容（红线 #1）。
  assert.match(combinedSource, /命中 Key 数/);
  assert.doesNotMatch(combinedSource, /probeResult\.key/);
});

test('production rows render an observe-only badge inline in the fixed-left name column', () => {
  // 生产安全红线必须在行内一眼可见，而不是只靠权限证明列（默认 tone 不渲染）。
  // 2.0.49 起徽标消费点在连接名列 render（紧邻环境列，连读成「生产 禁止写入/只读观测」）
  // 且随名称同行——环境列只留一枚环境标签：列内竖排多层 Tag 会把生产行撑成
  // 双倍行高、全表行高参差（用户反复报的「裂开」），此处一并锁死回归。
  assert.match(combinedSource, /connectionProductionBadge\(record\)/);
  assert.match(viewSource, /export const connectionProductionBadge/);
  assert.match(combinedSource, /只读观测/);
  assert.match(combinedSource, /禁止写入/);
  // 徽标随连接名列 render 一起，落在 fixed 左列区域内，横向滚动也不丢。
  assert.match(combinedSource, /title:\s*'连接名'[\s\S]{0,600}connectionProductionBadge\(record\)/);
  // 环境列 render 区间内不得出现竖排 Space（单行单标签契约）。
  assert.doesNotMatch(combinedSource, /title:\s*'环境'[\s\S]{0,600}orientation="vertical"[\s\S]{0,300}title:\s*'提供商'/);
});

test('connection page shows a closable return-to-source banner when navigated from a resource', () => {
  // Task 10：资源定位页「查找连接」跳转携带 from（来源 path + label），连接中心在健康带
  // 下方渲染来源条，可一键返回来源页；from 是 UI 元信息，必须被剥离于发给后端的筛选 query。
  assert.match(combinedSource, /infra-connection-from-banner/);
  assert.match(combinedSource, /来自资源/);
  assert.match(combinedSource, /返回资源/);
  assert.match(combinedSource, /navigate\(fromTarget\.path\)/);
  assert.match(combinedSource, /fromBannerDismissed/);
  assert.match(styles, /\.infra-connection-from-banner\s*{/);
});

test('drawer verification entries reuse the shared blocked-reason explanation', () => {
  // Task 6 审查遗留（Task 8 附带修复）：抽屉 footer 与状态行的「只读验证」
  // 禁用时原本不给原因；与批量按钮同模式——connectionBatchActionBlockedReason + Tooltip + span。
  assert.match(combinedSource, /drawerVerifyBlockedReason = connectionBatchActionBlockedReason\(\{/);
  assert.equal(
    combinedSource.match(/<Tooltip title=\{drawerVerifyBlockedReason\} trigger=\{\['hover', 'focus'\]\}>/g)?.length,
    2,
  );
  // 旧的静默禁用写法不得回归。
  assert.doesNotMatch(
    combinedSource,
    /disabled=\{!drawerVerificationTarget \|\| snapshotExpired \|\| !socketConnected \|\| longJobActive\}/,
  );
});

test('redis key probe failure keeps a persistent in-modal error with retry', () => {
  assert.match(combinedSource, /probeError/);
  assert.match(combinedSource, /setProbeError\(null\)/);
  assert.match(combinedSource, /探活失败/);
  // 错误位带重试，与结果区（probePresentation）互斥共存于弹窗内
  assert.match(combinedSource, /onClick=\{\(\) => void runRedisKeyProbe\(\)\}/);
  // 失败时清空旧结果区——错误位与结果区互斥的核心保障。setProbeResult(null) 与
  // setProbeElapsedMs(null) 在开/关弹窗及编辑 Key 路径同样出现，裸匹配无辨别力，
  // 故以 catch 块独有的「redisProbeFailureText(error)」为锚点、\s* 锁定三行清理紧邻有序：
  // 回退其中任一行（setProbeResult(null)/setProbeElapsedMs(null)/setProbeError(text)）本断言必挂。
  assert.match(
    combinedSource,
    /redisProbeFailureText\(error\);[\s\S]*?setProbeResult\(null\);\s*setProbeElapsedMs\(null\);\s*setProbeError\(text\)/,
  );
  // 复位路径完整：开弹窗/关弹窗/探活入口/编辑 Key 四处都复位错误位
  const resetCount = (combinedSource.match(/setProbeError\(null\)/g) || []).length;
  assert.ok(resetCount >= 4, `expected >=4 probeError resets, got ${resetCount}`);
});

test('connections search box wires slash-focus, autofocus and the promised hint', () => {
  // W3：/ 聚焦与挂载自动聚焦已内建于 SearchBox 组件（Task 12），页面不再自持 inputRef。
  assert.match(searchBoxSource, /bindSlashFocus/);
  assert.match(searchBoxSource, /shouldAutoSelectKeyword/);
  assert.match(combinedSource, /<SearchInput/);
  assert.match(combinedSource, /按 \/ 聚焦/);
  assert.doesNotMatch(combinedSource, /searchInputRef/);
});

test('connections search placeholder fits its box with a title fallback for narrow viewports', () => {
  // ux7 A2 + W3：框宽 400px 承诺延续，选择器从 .ant-input-search 迁到 SearchBox 的
  // .infra-search-box 类（Task 12 组件落地，本任务补 CSS）。
  assert.match(combinedSource, /placeholder="搜索连接名 \/ Data ID \/ 实例 \/ Namespace（按 \/ 聚焦）"/);
  // 2.0.28/29 框宽承诺演进（工具栏单行化）；二百九十六批：控件组并入查询行，
  // 收缩区间 240~620px（1280 单行容纳），类名 infra-search-box-input 内链全宽贯通
  assert.match(
    styles,
    /\.infra-connection-filter-row \.infra-search-box \{\s*flex: 1 1 240px;\s*min-width: 240px;\s*max-width: 620px;/,
  );
  // 旧文案与旧框宽防复活
  assert.doesNotMatch(combinedSource, /搜索名称、Data ID、实例或 Namespace/);
  assert.doesNotMatch(styles, /\.infra-connection-filter-row \.ant-input-search \{[^}]*max-width: 280px/);
});

test('connections page wires listLoadFailed into the empty-state memo', () => {
  // The empty state only cedes the floor to the error Alert if the page passes the flag in;
  // lock both the input arg and the memo deps so neither half can silently drop it.
  assert.match(combinedSource, /listLoadFailed,\s*\n\s*\}\), \[activeFilterCount, activeFilterLabels, query\.keyword, listLoadFailed, snapshotVersion\]\)/);
});

test('health band gates counts behind first successful load', () => {
  assert.match(combinedSource, /listLoadedOnce/);
  assert.match(combinedSource, /loaded=\{listLoadedOnce\}/);
});

test('health band renders dashes instead of green 0/0 before load', () => {
  // 关联断言：横杠占位由 !props.loaded 条件驱动，而非无条件渲染。
  assert.match(bandSource, /!props\.loaded[\s\S]{0,200}-\/-/);
  assert.match(bandSource, /-\/-/);
});

test('health band pending panel is gated behind first successful load', () => {
  assert.match(bandSource, /disabled=\{!props\.loaded\}/);
});

test('health band failure state speaks honestly instead of claiming in-flight load', () => {
  assert.match(combinedSource, /loadFailed=\{listLoadFailed\}/);
  // 收紧到 Tooltip 运行时文案：「加载失败」必须出现在 meterTooltip 表达式中，注释提及不算数。
  assert.match(bandSource, /加载失败，请使用上方错误提示重新加载/);
  assert.match(bandSource, /const meterTooltip = props\.loaded/);
});

test('L4: 首屏加载完成前不播报快照/空态结论（listLoadedOnce 门控）', () => {
  // 快照 banner 与 DEGRADED 明细：加载完成前不出现
  // 2026-09-04 横幅可关闭轮：追加 dismissedBanners 门控（关闭=本会话接受现状）
  // 2026-11-23 v3.2：概览展开时健康带已承担 DEGRADED 的失败事实 + 刷新入口，
  // 横幅由 hideDegradedBanner 抑制；概览收起（手机/606）时横幅仍是唯一入口。
  assert.match(combinedSource, /\{listLoadedOnce && snapshotBanner\.kind !== 'PUBLISHED'\s*&& !\(hideDegradedBanner && snapshotBanner\.kind === 'DEGRADED'\)\s*&& !dismissedBanners\.has\('snapshot'\) \? \(/);
  assert.match(source, /hideDegradedBanner=\{!chromeCollapsed\}/);
  assert.match(combinedSource, /\{listLoadedOnce && snapshotBanner\.kind === 'DEGRADED'[\s\S]{0,60}?unavailableConfiguredSources\.length[\s\S]{0,40}?!dismissedBanners\.has\('source-detail'\) \? \(/);
  // freshness 门控（2.0.28 移入健康带 snapshotDetail）：加载完成前不播报快照时间
  assert.match(combinedSource, /snapshotDetail=\{listLoadedOnce \? connectionSnapshotFreshnessText\(\{/);
  // 空态叙事：加载完成前不播报空态结论——首载渲染骨架行×8（可感知的加载态，
  // 不遮分页器/工具栏），加载失败让位错误位；加载完成后才进入 emptyState 二分。
  assert.match(tableComponentSource, /emptyText=\{emptyNode\}/);
  assert.match(tableComponentSource, /if \(listLoadFailed\) \{/);
  // 2026-12-02：骨架统一走 PanelSkeleton（首载 8 行 + 原包裹类保留）。
  assert.match(combinedSource, /<PanelSkeleton rows=\{8\} className="connection-table-loading"/);
});

test('D3: WS 动作失败统一走 wsActionErrorPresentation，不直出原始 error.message', () => {
  // 2026-11-13：startLongJob 的失败分支随编排搬进 hooks/useConnectionLongJob。
  // 页面剩下的两处是取消任务与探活；hook 里一处。总数仍是 3——少一处就说明有人漏包了。
  // 2026-11-19 R36：页面侧 messageApi 收口 notify，断言形态随之同步（语义不动）。
  const longJobSource = stripComments(readFileSync(
    new URL('../src/hooks/useConnectionLongJob.ts', import.meta.url), 'utf8',
  )).replace(/\r\n/g, '\n');
  assert.doesNotMatch(combinedSource, /notify\(String\(error\)|notify\(error instanceof Error/);
  assert.doesNotMatch(longJobSource, /\.error\(error instanceof Error/);
  assert.match(longJobSource, /sink\.error\(wsActionErrorPresentation\(error instanceof Error \? error\.message : ''\)\)/);
  assert.equal(
    (combinedSource.match(/notify\(wsActionErrorPresentation\(error instanceof Error \? error\.message : ''\), \{ tone: 'warning' \}\)/g) || []).length,
    2,
    '页面侧应剩 2 处（取消任务 / 探活）；第 3 处在 useConnectionLongJob',
  );
});

test('DBX 一键导入配置入口在「导出」菜单里，且走独立的 blob 下载（全部连接）', () => {
  // 2026-11-24：入口挂在既有导出下拉，不新增工具条高度；文案明说「全部连接」，
  // 因为导出的是去重后的全量目录而不是当前筛选页。
  assert.match(listControlsSource, /DBX 连接配置（全部连接）/);
  // 2026-11-24 生产行授权：全量走 OAuth 自动授权链；仅测试环境是显式降级入口。
  assert.match(listControlsSource, /DBX 连接配置（仅测试环境）/);
  assert.match(combinedSource, /downloadDbxConfigAuthorized\(\)/);
  assert.match(combinedSource, /downloadDbxConfig\(undefined, \{ scope: 'non-production' \}\)/);
  assert.match(combinedSource, /已导出 \$\{result\.exported\} 条连接/);
  // 下载撤销必须延后：1s 撤销在慢内核/无头下会取消仍在写盘的下载（CDP 实测 canceled）
  assert.doesNotMatch(combinedSource, /revokeObjectURL\(url\), 1000\)/);
});

test('D4/G2: COMPLETED/PARTIAL/FAILED/CANCELLED 四个终态全部重拉快照', () => {
  assert.match(combinedSource, /\['COMPLETED', 'PARTIAL', 'FAILED', 'CANCELLED'\]\.includes\(progress\.status\)/);
  // 2026-11-19 R36：终态提示走 notify（tone 形态），断言正则同步、语义不动。
  // CANCELLED 分支：warning(...「任务已取消，正在刷新为最新快照」) 后随 reload
  assert.match(combinedSource, /任务已取消，正在刷新为最新快照', \{ tone: 'warning' \}\);\s*\n\s*void loadConnections\(\)/);
  // PARTIAL 分支：warning(...「任务部分完成，失败明细见来源健康」) 后随 reload
  assert.match(combinedSource, /任务部分完成，失败明细见来源健康'[^)]*\);\s*\n\s*void loadConnections\(\)/);
  // FAILED 分支：warning(...) 后随 reload
  assert.match(combinedSource, /任务执行失败', \{ tone: 'warning' \}\);\s*\n\s*void loadConnections\(\)/);
});

test('G2: 终态 Tag 如实呈现 PARTIAL（部分完成），不再落入「失败」', () => {
  assert.match(combinedSource, /progress\.status === 'PARTIAL' \? '部分完成' : '失败'/);
});

test('D5: 生产判定统一走 isProductionEnvironment（prd 简写不再漏判）', () => {
  assert.doesNotMatch(combinedSource, /toLowerCase\(\) === 'prod'/);
  // 三处 selected.environment 调用点全钉住：复制阻断 + 红线 Tag + 探活门控
  const selectedSites = combinedSource.match(/isProductionEnvironment\(selected\.environment\)/g) ?? [];
  assert.equal(selectedSites.length, 3);
  // 表格环境列着色同走 helper；canonical 清单字面量数组禁止重现
  assert.match(combinedSource, /isProductionEnvironment\(record\.environment\)/);
  assert.doesNotMatch(combinedSource, /\['prd', 'prod', 'production'\]/);
});

test('D2: 断连恢复对齐——重连后 JOB_STATUS 一次性对齐任务真实状态', () => {
  assert.match(combinedSource, /requestUserEvent<InfrastructureConnectionJobVO>\('JOB_STATUS'/);
  assert.match(combinedSource, /jobStatusSyncRef\.current === progress\.jobId/);
  // 一次性额度按连接周期复位：断连分支 + 瞬时失败 catch else 恰两处复位赋值，缺一即红。
  assert.equal(
    (combinedSource.match(/jobStatusSyncRef\.current = ''/g) || []).length,
    2,
  );
  assert.match(combinedSource, /任务状态已不可考，列表已按最新数据刷新/);
  assert.match(combinedSource, /jobStatusSyncEvent\(/);
});

test('D2: 断连细条接线订阅连接状态，会话失效时让位失效位', () => {
  // 2026-11-18 修正读取源：这段订阅原本搬进了 hooks/useConnectionLiveStatus，但那个 hook
  // 后来变成**无人 import**（页面不再引用它），契约却还在读它的源码——等于守着一份
  // 不在运行路径上的代码。后果是静默的：`socketConnected` 只在初始化读一次、
  // `socketOffline` 永远 false，断连细条不出现、重连后也不会对齐任务。
  // 现在订阅回到页面（唯一来源），断言改读页面：
  // 用 onStatusChange：它传的 connected 布尔已含「曾连上/手动关闭」细化，且注册即回调。
  // 只看 state === 'CONNECTED' 会让首屏 CONNECTING 阶段误报「已断开」。
  assert.match(source, /onStatusChange\(/);
  // 三不变量：断线复位 / 一次连接周期只对齐一次 / 任务不可考时收敛
  assert.match(source, /jobStatusSyncRef\.current = ''/);
  assert.match(source, /jobStatusSyncRef\.current === progress\.jobId/);
  assert.match(source, /JOB_NOT_FOUND/);
  // 页面接线：离线细条与「会话失效优先」仍在页面里（那是展示判断，不属于状态机）
  assert.match(combinedSource, /实时推送已断开，列表浏览不受影响，正在重连…/);
  assert.match(combinedSource, /socketOffline && !sessionExpired/);
  // 唯一来源：订阅只能有一处（两处订阅会让在线态来回切，造成细条抖动）
  assert.equal(
    (source.match(/onStatusChange\(/g) || []).length,
    1,
    '页面内订阅连接状态出现多次——在线态必须只有一处订阅来源',
  );
});

test('D6: 预检响应的新 snapshotVersion 被采纳，EXPLICIT_IDS 自动按最新快照重跑一次', () => {
  assert.match(combinedSource, /result\.snapshotVersion && result\.snapshotVersion !== snapshotVersionRef\.current/);
  // 采纳校验：loadConnections 吞错/被顶替时不进入重跑，避免死循环换皮
  assert.match(combinedSource, /await loadConnections\(\)/);
  assert.match(combinedSource, /连接快照同步失败，请刷新来源后重新预检/);
  // 预判与重跑构建按 await 后的实时选择（飞行窗口内的勾选变更不被忽略）
  assert.match(combinedSource, /frozenSelectionDroppedBySnapshot\(currentSelection, result\.snapshotVersion\)/);
  assert.match(combinedSource, /buildInfrastructureSelectionRequest\(currentSelection, result\.snapshotVersion\)/);
  assert.match(combinedSource, /连接快照已更新，已按最新快照重新预检/);
  // 死循环文案退役（旧文案指引的动作必再败）
  assert.doesNotMatch(combinedSource, /连接快照已变化，请关闭后重新选择并预检/);
});

test('health band counts reachability honestly instead of lumping failures into verified', () => {
  // M2：失败结论（UNREACHABLE/AUTH_FAILED）不计入可达分子，口径三分
  assert.match(combinedSource, /connectionVerificationTally/);
  // 2026-11-13：三段读数因下沉改成多行书写（可读性），断言从「字面同一行」放宽到
  // 「顺序一致且相邻 80 字符内」——**语义仍是「可达 / 失败 / 待验证 三个数都在」**，
  // 且三个变量名仍逐个精确匹配，不会被随便一段文本冒充。
  assert.match(combinedSource, /可达 \{verificationTally\.reachable\.toLocaleString\(\)\}[\s\S]{0,80}?失败 \{verificationTally\.failed\.toLocaleString\(\)\}[\s\S]{0,80}?待验证 \{verificationTally\.pending\.toLocaleString\(\)\}/);
  assert.doesNotMatch(combinedSource, /已验证 \{verificationSummary\.verified\}/);
  assert.match(bandSource, /可达 \$\{props\.reachableCount\}/);
  assert.doesNotMatch(bandSource, /已验证/);
  // M1：真空源不渲染绿色 0/0
  assert.match(bandSource, /props\.sourceTotal === 0/);
  assert.match(bandSource, /未配置来源/);
});

test('secret reveal/copy failures surface sanitized reasons and revealed rows carry TTL plus manual hide', () => {
  // M3：失败透出后端清洗后 message（ApiError），网络原文回落固定文案
  assert.match(secretActionsSource, /secretActionFailureText\(error, '敏感信息显示失败'\)/);
  assert.match(secretActionsSource, /secretActionFailureText\(error, '连接信息复制失败'\)/);
  assert.match(secretActionsSource, /isRawNetworkFailureMessage/);
  // revealed 行：TTL 倒计时 + 立即隐藏——2.0.53 第七轮时钟下沉 SecretTtlText
  // （页面级 1Hz tick 曾让整页含千行表每秒全量 reconcile，只为刷新一行文案）
  assert.match(combinedSource, /secretActions\.hide\(field\)/);
  assert.match(secretTtlSource, /秒后自动隐藏/);
  assert.match(secretTtlSource, /立即隐藏/);
  assert.match(combinedSource, /<SecretTtlText/);
  assert.match(secretTtlSource, /remainingSeconds\(expiresAt, now\)/);
  assert.match(secretTtlSource, /isSecretExpired\(expiresAt, current\)/);
  // 性能修复负向锁：页面级 1Hz tick 不得回潮（回潮=揭示期间千行表每秒全量 reconcile）
  assert.doesNotMatch(combinedSource, /secretNowTick/);
});

test('redis probe modal names its target and speaks Chinese on timeout', () => {
  // M4：标题回显目标连接身份；超时/断网不再直出 axios 英文原文
  assert.match(combinedSource, /Redis Key 探活：\$\{probeTarget\.displayName\}/);
  assert.match(combinedSource, /目标连接：\{probeTarget\.displayName\}/);
  assert.match(combinedSource, /redisProbeFailureText\(error\)/);
  assert.doesNotMatch(combinedSource, /error instanceof Error \? error\.message : '探活请求失败'/);
});

test('health band refresh hint attributes the disabled reason in five tiers', () => {
  // M5：hint 按状态合成（会话/通道/任务/快照过期/正常），不再只有两档
  assert.match(combinedSource, /connectionRefreshHint\(\{ sessionExpired, socketConnected, longJobActive, snapshotExpired \}\)/);
  assert.doesNotMatch(combinedSource, /refreshHint=\{snapshotExpired \?/);
  // 禁用归因只在 disabled 时出现，原生 title 在 disabled 按钮上不显示——必须 Tooltip+span；
  // 2.0.53：disabled 时守卫 span 才进 tab 序（quick-action-guard 同款），focus 触发可读归因；
  // 2026-12-08：健康带全部 Tooltip 统一向下弹出（placement="bottom"），避免遮挡上方 KPI 卡片。
  assert.match(bandSource, /<Tooltip title=\{props\.refreshHint\} placement="bottom" trigger=\{\['hover', 'focus'\]\}>/);
  assert.match(bandSource, /tabIndex=\{props\.refreshDisabled \? 0 : -1\}/);
  assert.match(bandSource, /aria-label=\{props\.refreshDisabled \? `刷新来源不可用：\$\{props\.refreshHint\}` : undefined\}/);
  assert.doesNotMatch(bandSource, /disabled=\{props\.refreshDisabled\}\s*\n\s*title=/);
});

test('2026-12-08 健康带全量 Tooltip 向下弹出且分页态显式区分本页与当前范围口径', () => {
  const tooltips = [...bandSource.matchAll(/<Tooltip\b[\s\S]*?>/g)].map((m) => m[0]);
  assert.ok(tooltips.length >= 5, `ConnectionHealthBand 应至少含 5 个 Tooltip，实际 ${tooltips.length}`);
  for (const tag of tooltips) {
    assert.match(tag, /placement="bottom"/, `健康带 Tooltip 缺少 placement="bottom"（会向上盖住 KPI 卡片）：${tag}`);
  }
  assert.match(bandSource, /scopeTotalCount\?: number;/, '健康带缺少 scopeTotalCount 范围总数入参');
  assert.match(bandSource, /scopePendingCount\?: number;/, '健康带缺少 scopePendingCount 范围待验证入参');
  assert.match(bandSource, /const meterPrefix = isPagedScope \? '本页验证' : '验证';/, '分页态验证指标未标明「本页验证」');
  assert.match(bandSource, /本页 \$\{props\.pendingCount\}\/\$\{scopePending\.toLocaleString\(\)\} 待验证/, '分页态待验证入口未区分本页与范围口径');
  assert.match(combinedSource, /scopeTotalCount=\{total\}/, 'ConnectionsPage 未向健康带传入 scopeTotalCount={total}');
  assert.match(combinedSource, /scopePendingCount=\{scopeSummary\?\.notVerified\}/, 'ConnectionsPage 未向健康带传入 scopePendingCount');
});

test('B2 snapshot rotation wiring keeps its three page-side anchors connected', () => {
  // G1：verifyStartSnapshotRef 冻结、snapshotVersionRef 镜像、终态 .then 提示三处接线
  assert.match(combinedSource, /const verifyStartSnapshotRef = useRef\(''\)/);
  assert.match(combinedSource, /const snapshotVersionRef = useRef\(''\)/);
  // 镜像唯一写入点在 applyList
  assert.match(combinedSource, /snapshotVersionRef\.current = nextSnapshotVersion/);
  // VERIFY 启动时冻结当前快照版本
  assert.match(combinedSource, /verifyStartSnapshotRef\.current = snapshotVersionRef\.current/);
  // 终态 .then 里对比并提示后复位
  assert.match(combinedSource, /snapshotRotationNotice\(\s*verifyStartSnapshotRef\.current,\s*snapshotVersionRef\.current,?\s*\)/);
  assert.match(combinedSource, /verifyStartSnapshotRef\.current = ''/);
});

test('#6 probe modal discards stale in-flight responses after close/reopen', () => {
  // 竞态现场：探活在途 → 关弹窗 → 再开（或换目标连接）→ 迟到响应若无守卫地
  // setProbeResult/setProbeError，旧连接旧 Key 的结果会落进新弹窗（错误归因），
  // 残留的 probeLoading 还会卡住新弹窗的「开始探活」按钮。
  // 守卫与 listRequestRef/historyRequestRef 同族：open/close 作废在途请求，
  // run 内结果/错误/loading 复位三个落点全部校验 requestId 新鲜度。
  assert.match(combinedSource, /const probeRequestRef = useRef\(0\)/);
  // open/close 各作废一次在途请求并清残留 loading（open 不清则新弹窗按钮卡 confirmLoading）。
  assert.match(combinedSource, /openRedisKeyProbe[\s\S]*?probeRequestRef\.current \+= 1;\s*setProbeLoading\(false\)/);
  assert.match(combinedSource, /closeRedisKeyProbe[\s\S]*?probeRequestRef\.current \+= 1/);
  // run 内自增取号，try/catch 落点各一道守卫，finally 复位 loading 同样仅限本代请求。
  assert.match(combinedSource, /const requestId = \+\+probeRequestRef\.current/);
  const staleGuards = combinedSource.match(/if \(requestId !== probeRequestRef\.current\) \{/g) ?? [];
  assert.equal(staleGuards.length, 2, `try/catch 各一道迟到守卫，实测 ${staleGuards.length}`);
  assert.match(combinedSource, /finally \{\s*if \(requestId === probeRequestRef\.current\) \{\s*setProbeLoading\(false\)/);
});

test('#9 health band snapshot slot honors the loaded gate instead of premature empty claim', () => {
  // 挂载初期 snapshotVersion 初值 ''，snapshotBandLabel 据此算出「尚未生成快照」；
  // 快照槽位若裸渲染该 label，首屏会闪现终态断言（真实状态是「加载中」）。
  // 与「来源 -/-」「验证 -/-」「- 待验证」同族：loaded=false 时快照槽位渲染占位。
  assert.match(bandSource, /\{props\.loaded \? props\.snapshotLabel : '快照 -'\}/);
  // 双锁：裸渲染旧形态不得回归。
  assert.doesNotMatch(bandSource, /health-snapshot">\{props\.snapshotLabel\}/);
});

test('Plan2-B3 主行四槽位：连接名+环境 / 实例坐标 / 健康 / 复制连接串', () => {
  // 设计文档 7.1：槽序 = 连接名(+环境) → 实例坐标 → 健康 → 操作（复制连接串）。
  // 健康槽取代验证/解析：异常就地显形，健康行零状态元素。
  const order = ['name', 'instance', 'health', 'credential', 'actions'];
  const positions = order.map((key) => columnPrefsSource.indexOf(`key: '${key}'`));
  assert.ok(positions.every((p) => p > -1), 'all keys present: ' + positions.join(','));
  assert.deepEqual([...positions].sort((a, b) => a - b), positions,
    'column order must be ' + order.join(' → ') + '; got offsets ' + positions.join(','));
});

test('Plan2-B3 健康即沉默的机械守卫：HEALTHY 行零状态元素、异常行就地显形', () => {
  // 健康槽渲染：silent → null（谁给健康行加 Tag/文字谁红）
  assert.match(combinedSource, /if \(row\.silent\) return null;/);
  // 异常行：rowClassName 挂 unhealthy 行类（行体着色 + 左 3px 色带由 CSS 承担）；
  // 2.0.53 第七轮：表达式只算一次（此前每行调两次 presentation，1000 行页 2000 次调用）
  assert.match(combinedSource, /const presentation = connectionHealthRowPresentation\(record\);/);
  assert.match(combinedSource, /presentation\.silent \|\| presentation\.quiet/);
  assert.match(combinedSource, /connection-row-unhealthy/);
  // healthNextAction 单按钮：验证类码走 verifyOne，其余开抽屉引导
  assert.match(combinedSource, /\['RETRY_VERIFY', 'RUN_VERIFY', 'READONLY_PRECHECK'\]\.includes/);
  // 2.0.53：「凭据来源」后缀整体移除——与凭据列（同列已承载来源与可用性说明）
  // 重复；连接名槽改堆叠（tag 行独立），名称不再被挤压。仍不得回潮成独立列。
  assert.doesNotMatch(combinedSource, /connection-credential-source/);
  assert.doesNotMatch(columnPrefsSource, /title: '凭据来源'/);
  assert.match(combinedSource, /connection-compact-cell-stacked/);
  assert.match(combinedSource, /connection-name-tags/);
  // 异常行样式三件套在唯一表格样式层 console-table.css（底色走 --infra-warning-bg，色带走 --infra-warning）
  assert.match(styles, /\.console-table \.ant-table-tbody > tr\.console-table-row\.connection-row-unhealthy \{[^}]*--row-bg:\s*var\(--infra-warning-bg\)/);
  assert.match(styles, /inset 3px 0 0 var\(--infra-warning\)/);
});

test('connection table cells pack primary and secondary text on one line', () => {
  // 双行堆叠是行高 67px（可视仅 5 行）的主因——compact cell 必须水平排布。
  assert.match(styles, /\.connection-compact-cell\s*\{[^}]*display:\s*flex/);
  assert.match(styles, /\.connection-compact-cell\s*\{[^}]*align-items:\s*(baseline|center)/);
});

test('reset filters button renders only when filters active (1.0.10)', () => {
  // 云控制台惯例：无筛选时不渲染，非常驻置灰占位。
  // 2.0.53：全站统一「清除全部筛选」；2026-12-03 起动作本身也单源（ResetFiltersButton）。
  assert.match(combinedSource, /\{hasActiveFilters \? \(\s*<ResetFiltersButton/);
  assert.doesNotMatch(combinedSource, /disabled=\{!hasActiveFilters\}/);
});

test('connection overview conclusion and scope tag share one row', () => {
  // 2.0.22 深度重构：KPI 卡行 + 行尾 scope tag（结论句为总量卡 tooltip）。
  assert.match(combinedSource, /connection-kpi-row[\s\S]{0,3000}connection-overview-scope/);
});

test('health band says 尚未验证 when nothing has been verified yet', () => {
  // 数据驱动：全快照 NOT_VERIFIED（0 可达、0 失败）时，「可达 0/N」误导成全部失联，
  // 改述「尚未验证」并把解释留给 tooltip（避免 #17 同类误读）。
  assert.match(bandSource, /nothingVerifiedYet/);
  assert.match(bandSource, /尚未验证 0\//);
  assert.match(bandSource, /尚未产生验证结果/);
  assert.match(bandSource, /可达 \$\{props\.reachableCount\}\/\$\{props\.totalCount\}/);
});

test('connection refresh entries are gated by the dedicated refresh permission (2.0.51)', () => {
  // 连接刷新触发全量发现+快照轮转——服务端 HTTP/WS 收紧为 infra:connection:refresh
  //（宿主仅授超级管理员）；前端入口同权限显隐：健康带整钮 hidden，弹层/抽屉
  // 动作位换 PermissionButton，无权者不渲染。
  assert.match(combinedSource, /const REFRESH_PERMISSION = 'infra:connection:refresh'/);
  assert.match(combinedSource, /permission=\{REFRESH_PERMISSION\}/);
  assert.match(combinedSource, /refreshHidden=\{!canRefreshConnections\}/);
  assert.match(combinedSource, /state\.permissions\.includes\(REFRESH_PERMISSION\)/);
  // 横幅预留插槽：横幅出现/消失零 reflow（与资源页同款纪律）
  assert.match(combinedSource, /className="infra-notice-strip"/);
});

test('session permissions bootstrap fetches real infra permissions (2.0.51)', () => {
  // hasPermission 恒 true 时代结束：ConsoleApp 启动拉取 /infrastructure/session，
  // 权限集不持久化、拉取前 fail-closed。
  const appSource = stripComments(readFileSync(
    new URL('../src/ConsoleApp.tsx', import.meta.url),
    'utf8',
  ));
  const authSource = stripComments(readFileSync(
    new URL('../src/store/auth.ts', import.meta.url),
    'utf8',
  ));
  assert.match(appSource, /fetchInfrastructureSession/);
  assert.match(appSource, /applySessionPermissions/);
  assert.match(authSource, /permissions\.includes\(permission\)/);
  assert.match(authSource, /partialize: \(state\) => \(\{ token: state\.token \}\)/);
});

test('Plan2-C2 chips 行：状态机单一入口、suggest 值域、URL 经 searchOfChips 回写', () => {
  // chips 行从 filterState 派生，摘除/落定汇入 replaceQuery 单口
  assert.match(combinedSource, /filterChipItemsOf\(query\)/);
  assert.match(combinedSource, /removeFilterChip\(queryRef\.current, chip\)/);
  assert.match(combinedSource, /toggleFilterChip\(query, item\.field, item\.value\)/);
  // 「+ 加条件」接后端 suggest-facets（值域+计数）
  assert.match(combinedSource, /suggestConnectionFacets\(/);
  assert.match(combinedSource, /suggestMenuItems\(suggestRaw, query\)/);
  // 筛选变更的 URL 回写走 chips 路径（searchOfChips∘chipsOfQuery），healthStates 在白名单
  assert.match(combinedSource, /searchOfChips\(chipsOfQuery\(nextQuery\)\)/);
  assert.doesNotMatch(combinedSource, /buildConnectionUrlQuery\(nextQuery\)/);
});

test('Plan2-C3 命令面板：四态组件接线、快捷键、最近使用与统一搜索 API', () => {
  assert.match(combinedSource, /<CommandPalette/);
  assert.match(combinedSource, /setPaletteOpen\(\(open\) => !open\)/);
  assert.match(combinedSource, /event\.metaKey || event\.ctrlKey/);
  assert.match(combinedSource, /runPaletteCommand/);
  // 筛选流/常用命令全部落回 replaceQuery 单口（与 chips 行同一提交口）
  assert.match(combinedSource, /replaceQuery\(toggleFilterChip\(query, field, value\)\)/);
  // 「最近使用」的记录埋点在面板组件内（打开对象即记一次）
  const paletteSource = stripComments(readFileSync(
    new URL('../src/components/CommandPalette.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(paletteSource, /recordRecentObject\(/);
});

test('Plan2-C4 常用视图：GET/POST/DELETE 接线、应用=反解回 replaceQuery', () => {
  // 2026-12-07：常用视图收编为通用单源 hooks/useSavedViews（连接/资源共用）。
  const savedViewsSource = stripComments(readFileSync(
    new URL('../src/hooks/useSavedViews.ts', import.meta.url), 'utf8',
  )).replace(/\r\n/g, '\n');
  assert.match(savedViewsSource, /listSavedViews\(scope\)/);
  assert.match(savedViewsSource, /saveRef\.current\(name, query\)/);
  assert.match(savedViewsSource, /deleteSavedView\(view\.id\)/);
  // 应用视图 = urlFragment 反解回筛选 query，交 replaceQuery 落地（同一台状态机）
  assert.match(savedViewsSource, /replaceQuery\(parseRef\.current\(\{/);
  assert.match(savedViewsSource, /rawFragmentRef\.current\.get\(view\.id\)/);
  // 页面侧通过单源 hook 接入 connections 域（不得再直接调 listSavedViews）
  assert.match(source, /useSavedViews<InfrastructureConnectionQuery>\(\{[\s\S]{0,160}scope: 'connections'[\s\S]{0,160}save: saveSavedView[\s\S]{0,120}parseFragment: queryFromSavedView[\s\S]{0,120}replaceQuery/);
  assert.doesNotMatch(source, /listSavedViews\('connections'\)/,
    '页面又直接调了 saved-views 端点——编排只应存在于 hook 里');
});

test('2.0.53 第五轮：失败不伪装、加载不撒谎、在途可锚定（回归锁）', () => {
  // ① 预检往返失败就地呈现——骨架不能替失败撒谎，toast 3 秒即逝后抽屉永久转圈是死路
  assert.match(source, /const \[preflightError, setPreflightError\] = useState\(false\)/);
  assert.match(exportDrawerSource, /预检生成失败/);
  assert.match(exportDrawerSource, /preflightError \? \(/);
  assert.match(source, /preflightError,/);
  assert.match(source, /runPreflight,/);
  // ② 命令面板：二次打开必须聚焦搜索框（autoFocus 只在首挂载生效，Drawer 不卸载内容）
  const paletteSource = stripComments(readFileSync(
    new URL('../src/components/CommandPalette.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(paletteSource, /ref=\{inputRef\}/);
  assert.match(paletteSource, /inputRef\.current\?\.focus\(\)/);
  // 搜索失败与真实零结果不可同貌；二级态 Esc 先退回结果列表
  assert.match(paletteSource, /searchFailed/);
  assert.match(paletteSource, /event\.key === 'Escape' && selected/);
  assert.match(paletteSource, /<Command\.Item/);
  assert.match(paletteSource, /<Command\.Empty className="command-palette-empty">/);
  // ③ KPI 五卡首响前渲染「—」不渲染 0（F1 同款门槛）
  assert.match(kpiRowSource, /loaded\?: boolean/);
  assert.match(kpiRowSource, /paused \|\| !loaded/);
  assert.match(source, /loaded=\{listLoadedOnce\}/);
  // ④ 筛选下拉与常用视图下拉：加载/失败/空三态不再同貌（常用视图菜单收编为 SavedViewsMenu）
  assert.match(stripComments(readFileSync(new URL('../src/hooks/useConnectionToolbarProps.ts', import.meta.url), 'utf8')), /optionsLoading,/);
  assert.match(stripComments(readFileSync(new URL('../src/features/connections/toolbarFiltersProps.ts', import.meta.url), 'utf8')), /optionsLoading\?: boolean/);
  const savedViewsMenuSource = stripComments(readFileSync(new URL('../src/components/SavedViewsMenu.tsx', import.meta.url), 'utf8'));
  assert.match(toolbarSource, /<SavedViewsMenu/);
  assert.match(savedViewsMenuSource, /savedViewsLoading/);
  assert.match(savedViewsMenuSource, /savedViewsFailed/);
  assert.match(savedViewsMenuSource, /还没有保存过视图/);
  assert.match(
    stripComments(readFileSync(new URL('../src/hooks/useConnectionToolbarProps.ts', import.meta.url), 'utf8')).length > 0
      ? stripComments(readFileSync(new URL('../src/pages/ConnectionsPage.tsx', import.meta.url), 'utf8'))
      : '',
    /optionsLoading: !listLoadedOnce && !listLoadFailed/,
  );
  // 保存空名 disabled + 保存失败有 toast（此前 .catch(() => undefined) 静默吞）
  assert.match(savedViewsMenuSource, /disabled=\{!savedViewName\.trim\(\)\}/);
  // 保存失败必须有回响——文案在通用单源 hook useSavedViews
  assert.match(
    stripComments(readFileSync(new URL('../src/hooks/useSavedViews.ts', import.meta.url), 'utf8')),
    /视图保存失败，请稍后重试/,
  );
  // ⑤ 常用视图菜单孤儿骨架消失：单 divider + 空表不出组头
  assert.match(savedViewsMenuSource, /\.\.\.\(savedViews\.length \? \[\{ type: 'divider' as const \}\] : \[\]\)/);
  // ⑥ 生产只读确认框在途锁（2026-12-07 收编进唯一确认原语 confirmAction，内部 instance.update 锁取消/遮罩/ESC）
  assert.match(source, /confirmAction\(\{[\s\S]{0,200}title: '确认导出生产只读连接'/);
  const confirmActionSource = stripComments(readFileSync(
    new URL('../src/components/confirmAction.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(confirmActionSource, /instance\.update\(\{\s*cancelButtonProps: \{ disabled: locked \}/);
  // ⑦ 复制所选字段在途 loading + 关闭守卫
  assert.match(fieldCopyDrawerSource, /loading=\{copyingFields\}/);
  assert.match(fieldCopyDrawerSource, /if \(copyingFields\) \{/);
  // 2026-12-07：接 ConsoleDrawer 后默认宽回退仍是同一 min() 钳制
  assert.match(fieldCopyDrawerSource, /defaultWidth="min\(520px, 100vw\)"/);
  // ⑧ 导出预检抽屉宽度钳制
  assert.match(exportDrawerSource, /defaultWidth="min\(1040px, 100vw\)"/);
});

test('2.0.53 第三十轮：可疑点 7 透明化——策略阻断徽标自解释+双通道 Tooltip', () => {
  const normalized = source.replace(/\s+/g, ' ');
  // 抽屉状态文案对 POLICY_BLOCKED 自解释（验证通道≠交付通道）
  assert.ok(normalized.includes(
    '策略阻断（验证通道未执行：生产环境不做端点探测）'));
  assert.ok(normalized.includes("selected?.connectivityStatus === 'POLICY_BLOCKED'"));
  // Tooltip 说明随 prop 下发（undefined 时不弹，其余状态零涟漪）
  assert.ok(source.includes('drawerStatusTooltip = selected?.connectivityStatus'));
  assert.ok(normalized.includes('该徽标来自只读验证通道'));
  assert.ok(normalized.includes('不代表凭据不可交付'));
  // 渲染层挂 Tooltip（title=undefined 时 antd 不弹）
  assert.ok(detailDrawerSource.includes('<Tooltip title={drawerStatusTooltip}'));
});

test('第三十二轮：列宽拖拽记忆——引擎注入列序锚+widths 持久化+右缘判定', () => {
  // 2026-12-01：列装配层不再持手势；统一引擎注入 data-resizable 并由页面提交偏好。
  const surface = readFileSync(new URL('../src/components/table/ConsoleTable.tsx', import.meta.url), 'utf8');
  assert.match(surface, /'data-resizable': widthKey/, '引擎必须注入列序锚');
  assert.match(surface, /beginTableColumnResize\(/, '引擎必须接共享右侧让位');
  assert.match(source, /onWidthsChange=\{applyColumnWidths\}/, '页面必须把引擎提交并回偏好');
  const resizeUtil = readFileSync(new URL('../src/utils/tableColumnResize.ts', import.meta.url), 'utf8');
  assert.match(resizeUtil, /event\.clientX < rect\.right - 8/, '右缘 8px 热区判定在共享工具里');
  assert.match(resizeUtil, /col\.style\.width = `/, '实时跟随=直改 colgroup col 宽（零 React 重渲）');
  // 松手一次提交全列实测宽（右侧让位后的本列+右邻），并入偏好
  assert.match(source, /widths: next \}/, '提交必须并入 tablePrefs.widths');
  assert.match(source, /const next = \{ \.\.\.tablePrefs\.widths \};/);
});

test('二百四十六批：测量行按列宽签名重挂——表头 colgroup 随宽度变更收敛（横滚割裂根治）', () => {
  // antd 6 MeasureCell 只在挂载时上报列宽；列填充/拖拽是挂载后变更，
  // 表头 colgroup 停在挂载宽导致表头/表体逐列错位。签名 key 强制测量行重报。
  // W22（2026-11-20）：签名/重挂随占位 wrapper 自页面下沉 ConnectionsTable
  // （滑移只重渲表格子树的结构性收敛），断言改读表组件源码。
  // 2026-12-02：装配下沉 features/windowedTableTbody（与资源中心共用）——
  // 表组件只留签名 memo + 共享 hook 调用，ref 镜像机制读装配本体。
  // 2026-12-07：签名计算与测量行重挂下沉 ConsoleTable + useTableWindow（两表共用唯一引擎）
  const consoleTableSource = stripComments(readFileSync(
    new URL('../src/components/table/ConsoleTable.tsx', import.meta.url),
    'utf8',
  ));
  const tableWindowSource = stripComments(readFileSync(
    new URL('../src/components/table/useTableWindow.ts', import.meta.url),
    'utf8',
  ));
  assert.match(consoleTableSource, /const widthSignature = useMemo\(/);
  assert.match(tableWindowSource, /useWindowedTbodyComponents<Row>\(\{ top, bottom \}, widthSignature, virtualizer\.measureElement\)/);
  const tbodySource = stripComments(readFileSync(
    new URL('../src/features/windowedTableTbody.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(tbodySource, /const signatureRef = useRef\(declaredWidthSignature\);/);
  assert.match(tbodySource, /mapMeasureRowKey\(children, signatureRef\.current\)/);
  // 拖拽手柄样式不得覆盖冻结列的 sticky 定位
  assert.doesNotMatch(combinedSource, /th\[data-resizable\]\s*\{\s*position:\s*relative/);
});

test('第三十四轮：恢复默认列宽入口——实现收进 useColumnPrefs，页面只留接线', () => {
  // 2026-12-02 合并重复实现：只清 widths 的语义单源在 features/table-align/useColumnPrefs
  // （computeVisibilityColumns 同文件），两页不再各写一份。
  assert.match(source, /resetColumnWidths, applyDensity: applyTableDensity, resetAll: resetTablePrefs \} = useColumnPrefs/);
  assert.doesNotMatch(source, /const resetColumnWidths = useCallback/);
  const hookSource = stripComments(readFileSync(new URL('../src/features/table-align/useColumnPrefs.ts', import.meta.url), 'utf8')).replace(/\s+/g, ' ');
  assert.ok(hookSource.includes('applyTablePrefs({ ...tablePrefs, widths: undefined })'), '共享钩子丢了「只清 widths」语义');
  assert.match(source, /resetColumnWidths=\{resetColumnWidths\}/);
  // 2026-12-07：列设置弹层收编为 ColumnSettingsPopover，列表控制栏透传 hasCustomWidths / onResetWidths
  assert.match(listControlsSource, /hasCustomWidths=\{Boolean\(tablePrefs\.widths && Object\.keys\(tablePrefs\.widths\)\.length\)\}/);
  assert.match(listControlsSource, /onResetWidths=\{resetColumnWidths\}/);
  const colSettingsSource = stripComments(readFileSync(
    new URL('../src/components/table/ColumnSettingsPopover.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(colSettingsSource, /hasCustomWidths && onResetWidths/);
  assert.match(colSettingsSource, /恢复默认列宽/);
});


test('KPI cards embed per-card share bars (round 45, overlap-safe)', () => {
  // 状态计数维度相互重叠——只允许每卡独立占比编码，禁止堆叠形态回归
  assert.doesNotMatch(source, /ConnectionKpiDistribution/);
  const kpiSource = stripComments(readFileSync(new URL('../src/features/connections/ConnectionKpiRow.tsx', import.meta.url), 'utf8')).replace(/\s+/g, ' ');
  // 同门槛：paused/未加载不编码（share 为 null）
  assert.ok(kpiSource.includes('const share = (value: number) => (live ? null : kpiSharePct(value, summary.total));'));
  // 同源：占比相对五卡同一 summary 总量
  assert.ok(kpiSource.includes('scopeSummary ?? workbenchSummary'));
  // 每卡轨道+填充；production 是环境维度不编码
  // 2026-12-02：五卡主体收编 components/ReadoutCell，占比条由共享原语渲染
  // （.infra-readout-share），本页只传 sharePct。各档色不再按卡名私有（那是「五格各染一色」，
  // 早已被单一信号纪律否决），统一为弱编码。
  // 2026-12-07：五卡容器收编为 ReadoutBand（内部渲染 ReadoutCell 并透传 sharePct）
  assert.ok(kpiSource.includes('sharePct: card.sharePct'), '占比应经 ReadoutBand items 的 sharePct 传入');
  assert.ok(kpiSource.includes('ReadoutBand'), '读数带必须复用 components/ReadoutBand');
  const bandComponentSource = stripComments(readFileSync(new URL('../src/components/ReadoutBand.tsx', import.meta.url), 'utf8'));
  assert.ok(bandComponentSource.includes('<ReadoutCell key={key} {...cellProps} />'), 'ReadoutBand 内部应复用 ReadoutCell');
  const polish = stripComments(readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8'));
  assert.ok(polish.includes('.infra-readout-share'), '共享原语缺占比条样式');
  assert.ok(polish.includes('.infra-readout-share-fill'));
});

test('perf root-cause guards: no content-visibility on rows and native theme algorithm switching', () => {
  // 无头 6×CPU 节流实测（infra-w3-audit/perf/measure-console.mjs，2026-09-08）：
  // ① 行 content-visibility: auto（66 轮加）= 滚动卡顿真凶——每帧对进入视口的行做
  //    主线程渲染：p95 410ms / longtask 9.7s；移除后 p95 10ms / longtask 0（909 td
  //    静态表原生滚动是合成器直驱，零 JS）。
  // ② .theme-transitioning 250ms 门控过渡（66 轮用 2.0.53 规则）= 主题切换真凶——
  //    数千元素并发颜色过渡：6×CPU 冻结 13.5s；无过渡瞬时翻转 p95 70ms。
  // 两处都是「CSS 级优化」反向劣化，禁止以任何形态回加。
  const appSource = stripComments(readFileSync(new URL('../src/ConsoleApp.tsx', import.meta.url), 'utf8'));
  const connCss = stripComments(readFileSync(new URL('../src/styles/connections.css', import.meta.url), 'utf8'));
  const shellCss = stripComments(readFileSync(new URL('../src/styles/shell.css', import.meta.url), 'utf8'));
  assert.doesNotMatch(connCss, /content-visibility/);
  assert.doesNotMatch(appSource, /theme-transitioning/);
  assert.doesNotMatch(shellCss, /theme-transitioning/);
  // Ant Design 主题算法和设计令牌随 consolePrefs 的主题同步，切换时立即写数据属性。
  assert.match(appSource, /algorithm: theme === 'dark' \? antdTheme\.darkAlgorithm : antdTheme\.defaultAlgorithm/);
  assert.match(appSource, /root\.dataset\.theme = nextTheme;/);
  assert.match(appSource, /setTheme\(nextTheme\)/);
  assert.match(appSource, /infra-theme-flipping/);
  assert.doesNotMatch(appSource, /setDark/);
  assert.match(appSource, /wave=\{\{ disabled: true \}\}/);
});
test('行底单一来源：默认/悬停/异常/勾选都写 --row-bg，格子只读变量', () => {
  // 2026-12-07：表格行底收编进唯一表格样式层 console-table.css，
  // 状态只在 tr.console-table-row 上声明 --row-bg，普通格与冻结格统一读该变量。
  assert.match(styles, /\.console-table \.ant-table-tbody > tr\.console-table-row \{[^}]*--row-bg:\s*var\(--infra-panel-bg\);/);
  assert.match(styles, /\.console-table \.ant-table-tbody > tr\.console-table-row:hover \{[^}]*--row-bg:\s*var\(--infra-row-hover-bg\);/);
  assert.match(styles, /\.console-table \.ant-table-tbody > tr\.console-table-row\.ant-table-row-selected[^{]*\{[^}]*--row-bg:\s*var\(--infra-primary-bg\);/);
  assert.match(styles, /\.console-table \.ant-table-tbody > tr\.console-table-row\.connection-row-unhealthy \{[^}]*--row-bg:\s*var\(--infra-warning-bg\);/);
  // 旧写法不得回潮：状态直属 td 的背景与固定列常量底都会重新制造两截色
  assert.doesNotMatch(styles, /\.infrastructure-connections-page[^{]*tr\.ant-table-row-selected > td \{\s*background:/);
  assert.doesNotMatch(styles, /\.infrastructure-connections-page[^{]*tr\.connection-row-unhealthy > td \{\s*background:/);
});

// ══ 页面行数预算（2026-11-13，结构债专项）═══════════════════════════════════
// 4k 行页面每加一个功能都在「按行区间手术 → 白屏 → 回滚」的边缘试探；本预算的作用不是
// 逼人拆到某个数字，而是**让「又胖回去了」这件事在 CI 里可见**：净增必须随任务评审上调，
// 不许静默膨胀。下沉方向：hooks/useConnectionLiveStatus（在线态）、hooks/useConnectionSavedViews
// （常用视图）、hooks/useConnectionLongJob（长任务启动编排）、features/connections/connectionColumnRenderers
// （列渲染器 407 行）——每搬一段都要过「构建 → 真渲染 → 契约」三道闸。
//
// 2026-11-26 上调 3620 → 3640（+20）：统一排序语义（tableKit 的列 kind 与首点方向）
// 属于本轮组件统一评审的一部分，未引入自由逻辑；
// 2026-11-14 上调 3580 → 3620（+40），理由与本纪律要求的一致：
//   修「整页白屏（React #185 无限 setState）」时，把四条**不稳定引用**改为 ref 读取并就地
//   写清原因（antd `useMessage()` 的 messageApi、react-router 的 navigate 每帧换引用；
//   `longJobGuards`/`longJobContext` 需要 useMemo 固定）。净增 26 行，全部是注释与
//   useMemo 包装。这些注释不是装饰——**没有它们，下一个人会再次把 messageApi 放进依赖数组**，
//   然后又是一次白屏。预算数字上调 40 给这类「防复发注释」留余量。
test('页面行数预算：连接页不得静默膨胀（当前 3646，上限 3660）', () => {
  const lines = source.replace(/\r\n/g, '\n').trimEnd().split('\n').length;
  assert.ok(
    lines <= 3660,
    `ConnectionsPage ${lines} 行超过预算 3660——净增请先判断能否下沉到 hooks/features；`
      + '确需新增请随任务评审上调这个数（与 CSS 预算同一纪律）',
  );
});

// ══ 键灰值亮 + 机器值等宽（2026-11-19，对标 ES 控制台 SettingsGrid 键/值两档范式）══
// 用户实报「扁平化不代表所有信息都没有高亮区分」——抽屉 kv 是「一片灰」最重灾区：
// dt 与 dd 同为主色、值无强调、机器值无等宽。两条契约守住两刀不回潮：
// 刀1 键降次色/值维持主色+500 轻强调（CSS 灰阶与字重，不做 ES 的右对齐大改）；
// 刀2 坐标类机器值包 <code> 走 --qh-mono（JSX 按行注入 mono，CSS 提供等宽）。
test('连接抽屉 kv 全面收编为 KeyValueList 横向列头表格（列头次色柔底、值主色等宽、零左侧 K-V 窄列）', () => {
  const drawerCss = stripComments(readFileSync(
    new URL('../src/styles/detail-drawer.css', import.meta.url),
    'utf8',
  ));
  const tableCss = stripComments(readFileSync(
    new URL('../src/styles/console-table.css', import.meta.url),
    'utf8',
  ));
  assert.doesNotMatch(
    drawerCss,
    /\.infrastructure-detail-(?:grid|list)\s*>\s*div\s*\{[^}]*grid-template-columns:\s*(?:88|120|160)px/s,
    'detail-drawer.css 不得残留 88px/120px/160px 左侧 K-V 覆写，否则会劫持 KeyValueList 横向列头表格',
  );
  assert.match(
    tableCss,
    /\.infra-kv-label\s*\{[^}]*background:\s*var\(--infra-muted-bg\)[^}]*color:\s*var\(--infra-text-secondary\)/s,
    'KeyValueList 列头必须是 --infra-muted-bg 柔底 + --infra-text-secondary 次色',
  );
  assert.match(
    tableCss,
    /\.infra-kv-value\s*\{[^}]*color:\s*var\(--infra-text\)[^}]*font-variant-numeric:\s*tabular-nums/s,
    'KeyValueList 值格必须维持 --infra-text 主色并启用 tabular-nums',
  );
});

test('连接抽屉机器值等宽：坐标/实例名/端点/账号走 KeyValueList mono 等宽档', () => {
  // 2026-12-07：详情键值收编为 KeyValueList，页面侧以 safeDetailKvItem(..., { mono: true }) 注入等宽
  assert.match(
    source,
    /safeDetailKvItem\('nacosServerAddress', 'Nacos 地址', safeEndpointSummary\(selected\.nacosServerAddress\), \{ mono: true \}\)/,
    'Nacos 坐标串应传 mono: true',
  );
  assert.match(
    source,
    /safeDetailKvItem\('instance', '实例', selected\.instanceName \|\| selected\.instanceId, \{ mono: true \}\)/,
    '实例名应传 mono: true',
  );
  assert.match(
    source,
    /safeDetailKvItem\('endpointSummary', '安全端点', safeEndpointSummary\(selected\.endpointSummary\), \{ mono: true \}\)/,
    'host:port 端点应传 mono: true',
  );
  // KeyValueList 消费 mono 标志并落 .is-mono 等宽类
  const kvSource = stripComments(readFileSync(
    new URL('../src/components/KeyValueList.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(kvSource, /item\.mono \? ' is-mono' : ''/);
  // 人读文本不得裹进等宽（负向契约）：Namespace 名称是人起名、配置格式是枚举标签
  assert.doesNotMatch(source, /'Namespace 名称'[^)]*mono:\s*true/);
  assert.doesNotMatch(source, /'配置格式'[^)]*mono:\s*true/);
  // 样式侧：.infra-kv-value.is-mono 走 --infra-font-mono
  assert.match(
    styles,
    /\.infra-kv-value\.is-mono\s*\{[^}]*font-family:\s*var\(--infra-font-mono\)/s,
    'kv 内 is-mono 必须走 --infra-font-mono 等宽——机器值要能逐字符核对',
  );
});

test('验证历史连通性标签带 .infra-dot 冗余色标（R65 批接）：色块与文字同走 connectivityTone', () => {
  // 2026-11-19 R65：验证历史列表的连通性标签（畅通/认证失败/策略阻断…）此前只靠
  // SemanticTag 文字色承载，红绿色盲两态不可辨——值前补 7px 通用状态圆点
  // （.infra-dot，polish.css，零新页面样式）做冗余色标：色块 +「有无圆点」双通道。
  // 色映射必须与文字同一个判定函数（connectivityTone）——两套映射迟早漂成
  // 「点说畅通、字说失败」的双真相。info（VERIFYING）/neutral（未验证）非告警色，
  // 走基础类灰档。
  assert.match(source, /function connectivityDotTone\(status: string\)/, '缺连通性圆点档位映射函数');
  assert.match(
    source,
    /tone === 'success' \? 'ok' : tone === 'warning' \? 'warn' : tone === 'error' \? 'err' : ''/,
    '四态映射不完整——success/warning/error 必须落 ok/warn/err，其余走基础类灰档',
  );
  // 消费点：验证历史 SemanticTag 内、标签文字之前；类名拼装/渲染统一走共享 StatusDot
  // （2026-12-02 单源：components/infraDot + components/StatusDot），圆点纯装饰。
  assert.match(
    source,
    /<StatusDot tone=\{connectivityDotTone\(record\.connectivityStatus\)\} \/>/,
    '验证历史连通性标签缺圆点消费点，或圆点未走共享 StatusDot',
  );
  assert.match(
    source,
    /<SemanticTag tone=\{connectivityTone\(record\.connectivityStatus\)\}>[\s\S]{0,120}?connectivityDotTone/,
    '圆点与文字不在同一标签内——两通道可能漂成两种判定',
  );
});
