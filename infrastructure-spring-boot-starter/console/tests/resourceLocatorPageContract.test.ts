import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const source = resourceLocatorImplementationSource();
// Plan2-壳瘦身：刷新来源进度抽屉已拆为子组件，其断言读合并源。
const drawerSource = stripComments(fs.readFileSync(
  path.resolve(here, '../src/features/resource-locator/RefreshSourceDrawer.tsx'),
  'utf8',
));
// 深拆：资源表列装配下沉为纯工厂（buildResourceColumns），列相关断言改读该模块源，
// 断言强度与原页面源一致（列代码逐字迁移，未删改任何锚点）。
const cols = stripComments(fs.readFileSync(
  path.resolve(here, '../src/features/resource-locator/resourceColumns.tsx'),
  'utf8',
));
const combinedSource = [source, drawerSource].join(String.fromCharCode(10));
// A2 起 infrastructure.css 按域拆至 src/styles/，契约检索按级联序拼接全部切片。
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
  .map((f) => stripComments(fs.readFileSync(path.resolve(here, `../src/styles/${f}`), 'utf8')))
  .join('\n');
// Task 14：搜索框行为（防抖/斜杠聚焦/Escape 守卫/建议下拉）内建于共享 SearchBox，
// 行为断言读组件源码；页面契约只锁接线。
const searchBoxSource = stripComments(fs.readFileSync(
  path.resolve(here, '../src/components/SearchInput.tsx'),
  'utf8',
));

test('resource refresh uses the shared websocket task instead of synchronous HTTP waiting', () => {
  assert.match(source, /requestUserEvent<InfrastructureConnectionJobVO>/);
  assert.match(source, /'RESOURCE_REFRESH'/);
  assert.match(source, /socket\/infraSocket/);
  assert.doesNotMatch(source, /INFRASTRUCTURE_USER_EVENT_TYPES/);
  assert.doesNotMatch(source, /userEventRequestProtocol/);
  assert.match(source, /INFRA_CONNECTION_PROGRESS/);
  assert.match(source, /'CANCEL_JOB'/);
  // R53（2026-11-19 债清）：「指定刷新」同步通道随死代码全家删除——刷新只走
  // WS 异步单通道,同步助手连 import 都不许回来(防再开第二条刷新语义)
  assert.doesNotMatch(source, /refreshInfrastructureResources/);
  // 波9 S5#4：单源重扫同走 WS 单通道——RESOURCE_REFRESH 载荷带定位四元组即单源
  // 语义（后端 wildcardRefresh 判空兜底，空对象=全局），坐标来源=detail.locations
  // 四元组去重；唯一源时扫描状态表 title 挂「重扫此源」（Popconfirm 写敏感确认，
  // 不加操作列——720 宽抽屉列预算顶格判例）。多源不产行级按钮（sourceKey 是
  // sha256 不可反解，行→坐标无 join 键，防「重扫此源」实扫多源的骗人语义）。
  assert.match(source, /startResourceRefresh = useCallback\(async \(source\?: RefreshSourceCoordinate\) =>/);
  assert.match(source, /environment: source\.environment,\s*providerType: source\.providerType,/);
  assert.match(source, /const refreshableSources: RefreshSourceCoordinate\[\] = \[\];/);
  assert.match(source, /onConfirm=\{\(\) => void startResourceRefresh\(refreshableSources\[0\]\)\}/);
});

test('resource refresh drawer renders progress and source outcome counts', () => {
  assert.match(combinedSource, /<Progress/);
  assert.match(combinedSource, /progress\.successCount/);
  assert.match(combinedSource, /progress\.failedCount/);
  assert.match(combinedSource, /progress\.elapsedMs/);
  assert.match(combinedSource, /progress\.currentSourceDisplayName/);
  assert.match(combinedSource, /来源结果/);
  assert.match(combinedSource, /Object\.values\(progress\.sourceOutcomes\)/);
  assert.match(combinedSource, /sourceOutcome\.sourceDisplayName/);
  // 源/扫描类 reasonCode 走 scanFailurePresentation（运维可执行文案），不再落到通用 errorPresentation
  assert.match(combinedSource, /scanFailurePresentation\(sourceOutcome\.reasonCode/);
  assert.doesNotMatch(combinedSource, />\{sourceOutcome\.sourceKey\}</);
  assert.doesNotMatch(combinedSource, /sourceOutcome\.message/);
});

test('resource refresh explains real scan stages and processed table counts', () => {
  // 2.0.53：阶段 key 词表唯一出处是 RESOURCE_SCAN_STAGES（resourceLocatorView），
  // 抽屉只渲染中文 label——枚举 key 不再直出（全站「枚举不出裸码」纪律）
  assert.doesNotMatch(combinedSource, /\{stage\.key\}: \{stage\.label\}/);
  assert.match(combinedSource, /\{stage\.label\}/);
  assert.match(combinedSource, /progress\.processedResources/);
  assert.match(combinedSource, /progress\.totalResources/);
  assert.match(combinedSource, /张表/);
  assert.match(combinedSource, /progress\.totalResources !== null/);
});

test('manual requery re-applies the committed keyword instead of replaying stale query state', () => {
  // 用 SyncOutlined 与「刷新来源」的 ReloadOutlined 明确区分：前者只针对当前筛选再查一次目录。
  // Task 14：输入草稿内化于 SearchBox，重新查询按已提交关键词重查（关键词变化必重置页码）。
  assert.match(
    source,
    /<Button[^>]*icon=\{<SyncOutlined \/>\}[^>]*onClick=\{\(\) => applyKeyword\(query\.keyword \|\| ''\)\}/,
  );
  assert.doesNotMatch(
    source,
    /<Button[^>]*icon=\{<SyncOutlined \/>\}[^>]*onClick=\{\(\) => void loadResources\(query\)\}/,
  );
  // 重新查询只在有筛选/关键词驱动时才值得出现，避免与自动查询和「刷新来源」争抢工具栏
  assert.match(source, /requeryAffordance\.visible/);
  assert.match(source, /const requeryAffordance = catalogRequeryAffordance\(\{/);
});

test('logical resources drill into structure variants, fields, indexes, and physical members', () => {
  assert.match(source, /Skeleton/);
  assert.match(source, /逻辑资源/);
  assert.match(source, /物理成员/);
  assert.match(source, /结构漂移/);
  assert.match(source, /结构变体/);
  assert.match(source, /物理分片/);
  assert.match(source, /字段结构/);
  assert.match(source, /索引/);
  assert.match(source, /physicalResourceName/);
  assert.match(source, /getInfrastructureTableMetadata/);
  assert.match(source, /scroll=\{\{[\s\S]*?y:/s);
  // 2.0.53 纪律正向锁：x 必须由列定义求和（「库/Schema」条件列不脱节）——
  // 上面的宽松匹配只保证 scroll 对象存在，x 缺失也绿
  assert.match(source, /x: visibleColumns\.reduce\(\(sum, column\) => sum \+ \(typeof column\.width === 'number' \? column\.width : 0\), 0\)/);
  assert.doesNotMatch(source, /structureFingerprint/);
});

test('resource detail distinguishes physical members from discovery locations and sources', () => {
  // 2.0.53：三头并立（物理成员/发现位置/共 N 处）合并为单标题+右对齐计数
  assert.match(source, /物理成员与发现位置/);
  assert.doesNotMatch(source, /<span>发现位置<\/span>/);
  assert.match(source, /title: '配置来源'/);
  assert.match(source, /state\.sourceDisplayName \|\| state\.sourceKey/);
});

test('resource table keeps one clear row action instead of copy-button clutter', () => {
  assert.match(cols, /查看定位/);
  assert.doesNotMatch(source, />复制字段名</);
  assert.doesNotMatch(source, />复制物理表名</);
});

test('field rows copy field name with a single click (1.0.15)', () => {
  // 一键复制直出：单菜单项 Dropdown（多点一次、零选择感）已退役
  // 2026-12-02：按钮外壳收敛到 CopyButton（label 仍带具体字段名），复制仍走 copySafeIdentifier
  assert.match(source, /label=\{`复制字段名 \$\{column\.name\}`\}/);
  assert.match(source, /copySafeIdentifier\(column\.name, '字段名'\)/);
  assert.doesNotMatch(source, /字段更多操作/);
});

test('resource detail drawer merges overview into locations with decision-ordered tabs', () => {
  // 元信息轮（2026-09-04）：panels 入 tab 键集——panelSupported 能力位驱动显隐
  assert.match(source, /type ResourceDetailTabKey = 'locations' \| 'structure' \| 'definition' \| 'panels' \| 'sources'/);
  assert.doesNotMatch(source, /定位概览/);
  assert.match(cols, /openDetail\(record, 'structure'\)/);
  assert.match(cols, /ariaLabel="查看结构变体"/);
  assert.match(source, /activeKey=\{detailTabKey\}/);
});

test('structure status filters the full server result before pagination', () => {
  assert.match(source, /mode="multiple"/);
  assert.match(source, /value=\{query\.structureStatuses\}/);
  assert.match(
    source,
    /updateFilter\(\s*'structureStatuses',\s*values\.length\s*\?\s*values\s*:\s*undefined,?\s*\)/,
  );
  assert.doesNotMatch(source, /records\.filter\([\s\S]{0,160}structureStatus/);
  // 2026-12-07：主表窗口化收编进 ConsoleTable（virtual 开关 + data={records}），服务端结果不在前端二次过滤
  assert.match(source, /data=\{records\}/);
  assert.match(source, /virtual=\{\{ estimatedRowHeight: 65 \}\}/);
});

test('locationHealth filter rides the server search (波9 W-F6：四态服务端过滤)', () => {
  // 筛选维度对齐既有四维：更多筛选弹层内的多选 Select，选中集透传服务端
  // （后端 locationHealth 白名单 HEALTHY/DEGRADED/BLOCKED/UNKNOWN），
  // 前端不做 records.filter 二次过滤
  assert.match(source, /aria-label="位置健康"/);
  assert.match(source, /value=\{query\.locationHealth\}/);
  assert.match(source, /options=\{LOCATION_HEALTH_FILTER_OPTIONS\}/);
  assert.match(
    source,
    /updateFilter\(\s*'locationHealth',\s*values\.length\s*\?\s*values\s*:\s*undefined,?\s*\)/,
  );
  assert.doesNotMatch(source, /records\.filter\([\s\S]{0,160}locationHealth/);
  // 健康四态圆点走通用件 infra-dot 既有色档（ok/warn/err/灰），不新造色；
  // 2026-12-02 单源后渲染走共享 StatusDot（tone 为空=基础灰档）
  assert.match(source, /aria-label="位置健康"[\s\S]{0,900}?<StatusDot tone=\{dot \|\| undefined\} \/>/);
  // 弹层一键清空与摘要链路收录第五维
  assert.match(source, /updateFilter\('locationHealth', undefined\)/);
});

test('resource detail footer offers find-connection as the primary next step', () => {
  // 2026-12-07：抽屉底栏收编进 ConsoleDrawer 的 footer prop（内部自动包 .infra-drawer-footer）
  assert.match(source, /<ConsoleDrawer[\s\S]{0,200}storageKey="infra\.locator\.drawerWidth\.v1"/);
  const consoleDrawerSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/ConsoleDrawer.tsx'),
    'utf8',
  ));
  assert.match(consoleDrawerSource, /infra-drawer-footer/);
  assert.match(source, /buildResourceToConnectionUrl\(/);
  assert.match(source, />\s*查找连接\s*<\/Button>/);
  assert.match(source, /type="primary"/);
  assert.match(source, /icon=\{<DatabaseOutlined \/>\}/);
  assert.doesNotMatch(source, /infra-resource-drawer-nextstep/);
});

test('resource locator uses current Ant Design alert and modal APIs', () => {
  assert.doesNotMatch(source, /<Alert[^>]*\bmessage=/s);
  assert.doesNotMatch(source, /\bmaskClosable=/);
});

test('catalog-not-ready state avoids false zero metrics and unsafe refresh actions', () => {
  // 2.0.27：说明详情从 description 降级进 Tooltip（单行横幅纪律），全文仍可达
  assert.match(source, /Tooltip title=\{listErrorBanner\.description \|\| listErrorBanner\.message\}/);
  // 摘要行统计 2026-09-03 已并入标题行并删除独立统计行——目录升级中的
  // 加载失败不再存在伪 0 指标面（原 records.length > 0 && !listError 门面随行删除）
  assert.doesNotMatch(source, /records\.length > 0 && !listError/);
  assert.match(
    source,
    /catalogRefreshAffordance\(\{\s*sourceCount: hasConfigPermission \? options\.refreshSources\.length : null,\s*errorKind: listError\?\.kind,/,
  );
});

test('catalog-not-ready state disables controls that cannot produce resource results', () => {
  assert.match(source, /const catalogQueryBlocked = listError\?\.kind === 'not-ready'/);
  // 2026-11-21 波9 W-F6：位置健康 Select 并入弹层，7→8（目录未就绪全弹层禁用同款门控）
  assert.equal(
    source.match(/disabled=\{catalogQueryBlocked\}/g)?.length,
    8,
  );
});

test('catalog-not-ready alert links users to the still-available connection center', () => {
  // 2.0.16: 页面回归 react-router（vite alias 指向 shell/reactRouterShim），
  // shim 保证 query 落真实 search——2.0.15 的 useHashNavigate 把 query 关进 hash、
  // 跨模块筛选全部丢失，此契约锁住不再回退。
  assert.match(source, /const navigate = useNavigate\(\)/);
  assert.doesNotMatch(source, /useHashNavigate/);
  assert.match(source, /\{listErrorBanner\.kind === 'not-ready' \? \(/);
  assert.match(source, /navigate\(CONNECTION_CENTER_PATH\)/);
  assert.match(source, />\s*前往连接中心\s*<\/Button>/);
});

test('catalog-not-ready state labels the retained timestamp as a previous catalog record', () => {
  assert.match(
    source,
    /const freshnessLabel = catalogQueryBlocked\s*\? '上次目录记录'\s*: '目录更新时间'/,
  );
  assert.match(source, /options\.catalogUpdatedAt/);
  assert.match(source, /formatDateTime\(options\.catalogUpdatedAt\)/);
  assert.match(source, /目录尚未完成首次扫描/);
});

test('fixed resource columns are opaque so scrolled headers cannot show through', () => {
  // 2026-12-07：固定列表头与表体不透明规则收编进唯一表格样式层 console-table.css
  assert.match(styles, /\.console-table \.ant-table-thead > tr > th\.ant-table-cell\[class\*='ant-table-cell-fix-'\][^}]*background-color:\s*var\(--infra-muted-bg\)\s*!important;/);
  assert.match(styles, /\.console-table \.ant-table-tbody > tr > td\.ant-table-cell\[class\*='ant-table-cell-fix-'\][^}]*background-color:\s*var\(--row-bg,\s*var\(--infra-table-fixed-bg\)\)\s*!important;/);
  assert.match(styles, /\.infrastructure-resource-locator/);
});

test('empty resource tables close the reserved scrollbar gutter beside the fixed action', () => {
  assert.match(
    source,
    /className=\{`infrastructure-table infra-resource-table connection-density-\$\{tablePrefs\.density\}\$\{records\.length\s*\?\s*''\s*:\s*' infra-resource-table-empty'\}`\}/,
  );
  // is-refetching 在途反馈类由 ConsoleTable 统一挂在容器上
  const consoleTableSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/table/ConsoleTable.tsx'),
    'utf8',
  ));
  assert.match(consoleTableSource, /loading && hasRows \? 'is-refetching' : ''/);
  assert.match(
    styles,
    /\.console-table \.ant-table-thead > tr > th\.ant-table-cell-scrollbar\s*\{[^}]*display:\s*none;[^}]*width:\s*0;/,
  );
});

test('separates rescanning sources from re-querying the catalog', () => {
  assert.doesNotMatch(source, /刷新资源源/);
  assert.doesNotMatch(source, /重新扫描来源/);
  assert.match(source, />\s*\{INFRA_TERMS\.refreshSources\}\s*<\/PermissionButton>/);
  // 两个入口用不同图标与文案区分：重扫来源是 ReloadOutlined，重查目录是 SyncOutlined +
  // 动态提示（catalogRequeryAffordance），并只对「筛选/关键词驱动」的查询出现
  assert.match(source, /icon=\{<ReloadOutlined \/>\}/);
  assert.match(source, /icon=\{<SyncOutlined \/>\}/);
  assert.match(source, /title=\{requeryAffordance\.hint\}/);
  assert.match(source, /title=\{refreshAffordance\.hint\}/);
  assert.match(source, /title=\{INFRA_TERMS\.refreshSources\}/);
});

test('every resource drawer action explains itself before it is clicked', () => {
  assert.match(source, /title="带当前资源的产品与环境上下文跳转连接中心"/);
  // 缺陷 F 语义更新：console/verify 的可用性由后端能力位驱动（渲染即禁用+解释），
  // 放行态 title 文案迁移至 view 层 resourceActionAffordances，禁用时机码译中文常显
  const viewSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/features/resource-locator/resourceLocatorView.ts'),
    'utf8',
  ));
  assert.match(source, /resourceActionAffordances\(detail\.capabilities\)/);
  assert.match(source, /disabled=\{actionAffordances\.consoleLink\.disabled\}/);
  assert.match(source, /title=\{actionAffordances\.consoleLink\.hint\}/);
  assert.match(source, /disabled=\{actionAffordances\.verify\.disabled\}/);
  assert.match(source, /title=\{actionAffordances\.verify\.hint\}/);
  assert.match(source, /\{disabledActionHints\.join/);
  assert.match(viewSource, /在新窗口打开该资源所在实例的只读控制台/);
  assert.match(viewSource, /发起一次只读查询，确认这些位置当前仍然存在/);
  // M12：抽屉刷新是全局 RESOURCE_REFRESH，title 同步为全局口径（原「重新扫描该资源关联的来源…」随 M12 下线）
  // 2026-08-31 门控统一：抽屉入口与工具栏同款 refreshAffordance（禁用+解释），
  // title 走 hint 回退表达式而非固定文案
  assert.match(source, /disabled=\{refreshAffordance\.disabled\}/);
  assert.match(source, /title=\{refreshAffordance\.hint \|\| '刷新全部已登记来源，更新资源目录与结构指纹（全局操作，不限于当前资源）'\}/);
});

test('locator table height is measured so pagination stays reachable', () => {
  // 布局缺陷实证（layout-measure w1440x900/700）：calc(100vh - 330px) 少扣 ~64px，
  // 分页器被挤出视口且页面 overflow:hidden 不可滚动；行高三行堆叠 103px 压缩可视行数
  assert.match(source, /calculateLocatorTableScrollHeight/);
  // 2.0.44:虚拟滚动下滚动容器是 .ant-table-tbody-virtual——双选择器防再卡初始值
  assert.match(source, /ant-table-tbody-virtual/);
  assert.match(source, /y: locatorTableScrollHeight/);
  assert.doesNotMatch(source, /100vh - 330px/);
  assert.match(source, /new ResizeObserver/);
  assert.match(cols, /infra-resource-name-meta/);
  // 二百四十五批：表底聚合条（244 批新增 div.ant-table-summary，约 35px）实高并入
  // 预留——固定 64 少扣它，聚合条压住分页器上沿且 pager 被 page 裁切（产线截图圈红）
  assert.match(source, /\.infra-resource-table \.ant-table-summary/);
  assert.match(source, /aggFooter \? aggFooter\.offsetHeight : 0/);
});

test('二百四十六批：测量行按列宽签名重挂——表头 colgroup 随宽度变更收敛（横滚割裂根治）', () => {
  // 2026-12-07：列宽签名与测量行重挂收编进 ConsoleTable + useTableWindow + windowedTableTbody
  assert.match(source, /<ConsoleTable<InfrastructureResourceGroupVO>/);
  assert.match(source, /virtual=\{\{ estimatedRowHeight: 65 \}\}/);
  const consoleTableSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/table/ConsoleTable.tsx'),
    'utf8',
  ));
  const tableWindowSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/table/useTableWindow.ts'),
    'utf8',
  ));
  assert.match(consoleTableSource, /const widthSignature = useMemo\(/);
  assert.match(tableWindowSource, /useWindowedTbodyComponents<Row>\(\{ top, bottom \}, widthSignature, virtualizer\.measureElement\)/);
  assert.ok(
    stripComments(fs.readFileSync(new URL('../src/features/windowedTableTbody.tsx', import.meta.url), 'utf8'))
      .includes('mapMeasureRowKey(children, signatureRef.current)'),
    '共享装配丢了测量行重挂',
  );
  // 拖拽手柄样式不得覆盖冻结列的 sticky 定位（resource-locator.css）
  const cssSource = stripComments(fs.readFileSync(
    new URL('../src/styles/resource-locator.css', import.meta.url),
    'utf8',
  ));
  assert.doesNotMatch(cssSource, /th\[data-resizable\]\s*\{\s*position:\s*relative/);
});

test('structure drift metric reports comparison coverage instead of a false zero', () => {
  assert.match(
    source,
    /const driftMetric = structureDriftPresentation\(overviewMetrics, Boolean\(listError\)\)/,
  );
  // 漂移指标收敛为摘要行中的可点击 chip，点击即按结构漂移筛选（2.0.28 数字千分位）
  // 坐标台（2026-11-13）：读数在「目录未就绪/查询失败」时一律「—」——假零比空白更危险，`n  // 所以漂移文本也走 readoutValue，而不是直接 toLocaleString。`n  assert.match(source, /结构漂移 \{readoutValue\(driftCount\)\}/);
  assert.match(source, /updateFilter\('structureStatuses', driftChipActive \? \[\] : \['STRUCTURE_DRIFT'\]\)/);
  // 0（健康）与 --（未比对）不渲染警告样式、不可点击，避免语义相反与空结果筛选
  assert.match(source, /driftCountFromStats\(catalogStats\?\.structureCounts\)/);
  assert.match(source, /const hasDrift = Number\.isFinite\(driftCount\) && driftCount > 0/);
  assert.match(source, /\{hasDrift \? \(/);
  // 2026-09-03 统计行并入标题行：else 分支（无漂移）为带类的纯文本档
  assert.match(source, /<span className="infra-heading-drift-plain">结构漂移 \{readoutValue\(driftCount\)\}<\/span>/);
  assert.doesNotMatch(source, /resourceMetricValue\(overviewMetrics\.driftResources/);
  assert.match(source, /structureVariantCountLabel\(detail\.resource\)/);
  assert.match(source, /structureVariantSummary\(detail\.structureVariants\.map\(/);
});

test('same-named tables are told apart by the database that owns them', () => {
  assert.match(cols, /resourceIdentitySubtitle\(record\)/);
  assert.match(source, /const resourceLocation = resourceLocationSummary\(detail\.resource\)/);
  // 原判据 /label={resourceLocation.label}/ 只存在于一条 JSX 注释里（真代码走的是
  // resourceLocation.label === '所在库' 分支）——剥注释后才暴露成假绿，改为断言真实分支。
  assert.match(source, /resourceLocation\.label === '所在库'/);
});

test('catalog enums and scan failures reach users already translated', () => {
  assert.match(cols, /resourceTypeLabel\(record\.resourceType\)/);
  // 二百四十四批：searchCols 必须带 dataIndex fallback——RL 字面量列无 key，
  // 纯 key 提取产生空串列键，搜索/导出管道整体失效（244 批冒烟实锤的 238 批遗留）
  assert.match(source, /as \{ key\?: string \}\)\.key[\s\S]{0,60}as \{ dataIndex\?: string \| string\[\] \}\)\.dataIndex/);
  assert.match(source, /shardPatternSummary\(detail\.resource\.shardPatterns\)/);
  assert.match(source, /shardPatternLabel\(value\)/);
  assert.match(source, /scanStatusPresentation\(value\)/);
  // 2026-11-21 波8 B3：失败原因列并格「下次尝试」（退避是失败后的动作）——
  // 列头词面更新，tooltip 由合并数组产出（失败 hint + 退避说明同格）
  assert.match(source, /title: '失败原因 \/ 下次尝试'/);
  assert.match(source, /scanFailurePresentation\(state\.errorCode\)/);
  assert.match(source, /failure \? failure\.hint : null/);
  assert.doesNotMatch(source, /title: '错误码'/);
  assert.doesNotMatch(source, /<Tag>\{record\.resourceType\}<\/Tag>/);
});

test('resource type filter labels and orders options through the shared helper', () => {
  assert.match(source, /options=\{resourceTypeOptions\(options\.resourceTypes\)\}/);
  assert.doesNotMatch(source, /options=\{valueOptions\(options\.resourceTypes\)\}/);
});

test('empty state is a guided hero backed by real catalog data instead of a warning', () => {
  // 真空态（无关键词无筛选）从「黄色警告 + 4 个 0 卡片」翻转为引导页 Hero；
  // Hero 文案与结构在 LocatorHero 组件内，页面侧只断言接线 token
  const heroSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/pages/LocatorHero.tsx'),
    'utf8',
  ));
  assert.match(source, /LocatorHero/);
  assert.match(heroSource, /infra-locator-hero/);
  assert.match(heroSource, /搜索全部逻辑资源与物理成员/);
  // D10：死示例词（前宿主数据画像）已删除，新宿主 FTUE 第一个动作不得是必然失败的动作；
  // 类型浏览 chip 由 catalog-stats 数据驱动，是真实入口
  assert.doesNotMatch(heroSource, /EXAMPLE_KEYWORDS/);
  assert.doesNotMatch(heroSource, /onExampleSelect/);
  assert.doesNotMatch(source, /onExampleSelect/);
  assert.match(heroSource, /onTypeBrowse/);
  assert.match(styles, /\.infra-locator-hero\s*{/);
  // 空态不再先看到黄色警告横幅
  assert.doesNotMatch(source, /受限实时搜索还差一步/);
});

test('resource locator adopts the shared SearchBox with live backend suggestions (Task 14)', () => {
  // 资源侧 suggest 端点已上线（/suggest?keyword&limit，phrase_prefix + BM25）：
  // 建议下拉接真数据而非降级空；防抖/斜杠聚焦/Escape 守卫由 SearchInput 内建。
  assert.match(source, /<SearchInput/);
  assert.match(source, /value=\{query\.keyword \|\| ''\}/);
  assert.match(source, /onDebouncedChange=\{applyKeyword\}/);
  assert.match(source, /fetchSuggestions=\{fetchSuggestions\}/);
  assert.match(source, /fetchResourceSuggestions/);
  // 建议映射纯函数（ResourceSuggestVO → SuggestionItem）住在 view 层，可直测
  assert.match(source, /resourceSuggestionItems\(/);
  // 建议失败静默置空（下拉不出现），输入与搜索行为完全不受影响
  assert.match(source, /catch \{\s*return \[\];/);
  // 选中建议即搜：label 即完整资源名
  assert.match(source, /onSelectSuggestion=\{\(item\) => applyKeyword\(item\.label\)\}/);
  // 旧的自持防抖/建议状态机随组件化退役，防双轨
  assert.doesNotMatch(source, /keywordDebounceRef/);
  assert.doesNotMatch(source, /suggestDebounceRef/);
  assert.doesNotMatch(source, /suggestNavigatedRef/);
  assert.doesNotMatch(source, /scheduleSuggestions/);
});

test('escape on the search input never resets the applied keyword to the full catalog', () => {
  // P2 修复随 Task 14 迁入共享 SearchBox：capture 阶段 preventDefault 阻断 input
  // 原生 Escape 清空（防抖后按 '' 重搜，已生效查询被静默重置为全目录）；Escape 分支
  // 不 stopPropagation，rc-select 照常收 Escape 关下拉。页面不再自持 handleSearchKeyDownCapture。
  assert.match(searchBoxSource, /onKeyDownCapture=\{handleKeyDownCapture\}/);
  const guard = searchBoxSource.match(/const handleKeyDownCapture = useCallback\([\s\S]*?\n  \}, \[[^\]]*\]\);/);
  assert.ok(guard, 'SearchBox handleKeyDownCapture should exist');
  const escapeBranch = guard[0].match(/if \(event\.key === 'Escape'\) \{[\s\S]*?return;/);
  assert.ok(escapeBranch, 'escape branch should exist');
  assert.match(escapeBranch[0], /event\.preventDefault\(\)/);
  // Escape 分支不 stopPropagation（rc-select 照常关下拉）；Task 15 移植的 Enter 拦截
  // 分支 stopPropagation 是有意的——阻断 rc-select 收到 Enter 的回显首项选中
  assert.doesNotMatch(escapeBranch[0], /event\.stopPropagation\(\)/);
  assert.doesNotMatch(source, /handleSearchKeyDownCapture/);
});

test('enter semantics move into the shared SearchBox, page drops the private enter guard', () => {
  // P3 的 Enter 守卫（未导航时拦截 rc-select 回显选中、按输入词提交）随自持 AutoComplete
  // 一起退役：Task 14 起键盘导航/选中/提交由共享 SearchBox 的 rc-select 原生承担。
  // Task 15（Task 14 审查 I1）把该守卫移植回共享 SearchBox（决策函数住在
  // searchBoxLogic.shouldSubmitKeywordOnEnter），页面仍不自持任何键盘状态机。
  assert.doesNotMatch(source, /shouldSubmitKeywordOnEnter/);
  assert.doesNotMatch(source, /applyKeyword\(keywordInput\)/);
  assert.match(searchBoxSource, /defaultActiveFirstOption=\{false\}/);
  assert.match(searchBoxSource, /onSelectSuggestion/);
  assert.match(searchBoxSource, /shouldSubmitKeywordOnEnter\(/);
  // Task 15 审查 I1：改词必须弃旧导航态——非空输入分支同样重置，否则「输入 → ↓ 导航 →
  // 改词 → Enter」被当作已导航而放行 rc-select 回显首项选中（守卫原始痛点回归）。
  const inputBranch = searchBoxSource.match(/if \(query && fetchSuggestionsRef\.current\) \{[\s\S]*?\} else \{/);
  assert.ok(inputBranch, 'handleInput non-empty branch should exist');
  assert.match(inputBranch[0], /suggestNavigatedRef\.current = false/);
  // Task 15 审查 I2：clearSuggestions 翻代，在途建议响应代际不符即丢弃——Enter 拦截后
  // 挂起请求的旧响应不得把已清空的建议下拉复张开。
  assert.match(searchBoxSource, /suggestEpochRef\.current \+= 1/);
  assert.match(searchBoxSource, /epoch === suggestEpochRef\.current\) setSuggestions/);
});

test('console link failure is attributed through consoleLinkErrorPresentation', () => {
  // P3 修复：宿主 catch-all 把 CONSOLE_LINK_UNAVAILABLE 包成 code:500 + 英文 message，
  // domainCode 丢失 → 不得再落「资源定位请求失败」通用文案（未配置与网络异常必须可区分）
  const openConsoleBody = source.match(/const openConsole = useCallback\(async \(\) => \{[\s\S]*?\n  \}, \[/);
  assert.ok(openConsoleBody, 'openConsole should exist');
  assert.match(openConsoleBody[0], /consoleLinkErrorPresentation\(/);
  assert.doesNotMatch(openConsoleBody[0], /messageApi\.error\(errorPresentation\(/);
});

test('hero shows live catalog totals when stats load succeeds', () => {
  assert.match(source, /getCatalogStats/);
  assert.match(source, /catalogStats/);
});

test('names searchable resource kinds with the localized filter wording', () => {
  // placeholder 现在由 searchPlaceholder(effectiveBreakdown) 动态生成，根据目录实际数据维度调整
  assert.match(source, /placeholder=\{dynamicSearchPlaceholder\}/);
  assert.match(source, /const dynamicSearchPlaceholder = useMemo/);
  assert.match(source, /searchPlaceholder\(effectiveBreakdown\)/);
  assert.doesNotMatch(source, /Consumer Group/);
  // 关键词输入 300ms 防抖实时搜索（Task 14 起由 SearchBox 内建，页面只保留 applyKeyword
  // 提交路径——关键词变化必重置页码）；旧的自持防抖链路已退役
  assert.doesNotMatch(source, /const handleKeywordInput = useCallback/);
  // 当前筛选一目了然 + 一键清除：多条件叠加时不应靠分散的 Select tag 才能确认
  // （2026-11-27 用户实报「无法清除筛选」：来源筛选此前完全不可见，现逐条入 chips）
  assert.match(source, /const chips = activeResourceFilterChips\(query\)/);
  assert.match(source, /query\.sourceIds \|\| \[\]/);
  assert.match(source, /group: '来源'/);
  assert.match(source, /className="infra-resource-active-filters"/);
  assert.match(source, /activeChips\.map\(\(chip\) =>/);
  assert.match(source, /清除/);
  assert.match(styles, /\.infra-resource-active-filters\s*\{/);
});

test('exposes an explicit keyword match mode switcher next to the search box', () => {
  assert.match(source, /MATCH_MODE_OPTIONS/);
  // Task 14：Space.Compact 换为 flex 容器——matchMode Select 与共享 SearchBox 并排
  //（与 BM25 默认匹配并存；SearchBox 的语法指示器独立展示）
  assert.match(source, /<div className="infra-locator-search">/);
  assert.match(source, /aria-label="检索匹配模式"/);
  assert.match(source, /onChange=\{applyMatchMode\}/);
  assert.match(styles, /\.infra-locator-search \{[\s\S]{0,200}display: flex/);
  // 有关键词时给出常驻的匹配语义标签，用户不用点开下拉才知道当前如何匹配
  assert.match(source, /const matchDisplay = activeMatchDisplay\(/);
  assert.match(source, /className="infra-match-mode-tag"/);
  assert.match(source, /\{matchDisplay\.label\}匹配/);
  assert.match(styles, /\.infra-match-mode-tag/);
});

test('match mode is only sent alongside a keyword and resets with the filters', () => {
  assert.match(source, /updateFilter\('matchMode', mode\)/);
  assert.match(source, /setMatchMode\('CONTAINS'\)/);
  assert.match(source, /matchMode !== 'CONTAINS'/);
});

test('production scope is labelled as read-only observation wherever it appears', () => {
  assert.match(source, /PRODUCTION_OBSERVE_NOTICE/);
  // 2.0.28：三个静态政策 tag 收进标题行信息图标 Tooltip（PRODUCTION_OBSERVE_NOTICE 全文在内）
  assert.match(
    source,
    /options\.productionAvailable \? <div>\{PRODUCTION_OBSERVE_NOTICE\}<\/div> : null/,
  );
  assert.match(source, /productionNoticeVisible\(selectedEnvironments\)/);
  // 2.0.25：全文降为单行横幅的 Tooltip(信息不丢,错误墙根治)
  assert.match(source, /Tooltip title=\{PRODUCTION_OBSERVE_NOTICE\}/);
});

test('manual source refresh explains why production cannot be refreshed by hand', () => {
  assert.match(source, /catalogRefreshAffordance\(\{/);
  assert.match(source, /disabled=\{refreshAffordance\.disabled\}/);
  assert.match(source, /title=\{refreshAffordance\.hint\}/);
  assert.doesNotMatch(source, /disabled=\{!catalogRefreshAvailable\}/);
});

test('results render a compact summary line instead of metric cards and bucket cards', () => {
  // 2026-09-02 主次重整：KPI 卡片带删除（59px 独立带是留白重灾区），统计上提
  // 标题行（infra-heading-stats），summary 行只留家族筛选 chips（筛选器归工具层）
  // 2026-09-03 统计行并入标题行：独立统计行删除，家族 chips 右置于标题行
  // 坐标台（2026-11-13）：统计搬进读数带（与连接中心同一条带、同一套量级），
  // 标题行只留身份 + 目录口径。
  assert.match(source, /infra-readout-band/);
  // 2026-12-02：读数带数值统一经 readoutValue（未知态显示 —，已知态千分位），
  // 旧断言找的是散落的内联 {total.toLocaleString()}，已随读数带收编失效。
  assert.match(source, /readoutUnknown \? '—' : value\.toLocaleString\(\)/);
  assert.match(source, /逻辑资源/);
  assert.match(source, /本页物理成员/);
  assert.match(source, /catalogUpdatedAtShort/);
  // 215 批（#13d）：覆盖度微条——投影下沉 scanCoverageBadge 纯函数，页面只渲染；
  // Tooltip hover+focus 双触发（键盘可达）+ aria-label 全文兜底
  assert.match(source, /scanCoverageBadge\(/);
  assert.match(source, /infra-heading-coverage/);
  assert.match(source, /coverageBadge\.fillPct/);
  assert.match(source, /aria-label=\{`目录覆盖度/);
  assert.doesNotMatch(source, /infra-resource-summary-line/);
  assert.match(source, /infra-heading-chip-row/);
  assert.match(source, /结构漂移/);
  assert.doesNotMatch(source, /infra-resource-total/);
  assert.doesNotMatch(source, /infra-resource-freshness/);
  assert.doesNotMatch(styles, /infra-resource-freshness/);
  // 族 chip 聚合下沉到 resourceLocatorView 纯函数，固定 ARCHITECTURE_FAMILIES 顺序
  assert.match(source, /familyFilterChips\(records\)/);
  assert.doesNotMatch(source, /architectureFamilyOf/);
  // 分桶区与 4 指标卡移除
  assert.doesNotMatch(source, /infra-family-bucket/);
  assert.doesNotMatch(source, /bucketResourcesByFamily/);
  assert.doesNotMatch(styles, /\.infra-resource-summary-line\s*{/);
  assert.match(styles, /\.infra-heading-chip-row\s*{/);
  // 215 批：微条样式落地 resource-locator.css（焦点环/轨道两件套）。
  // W20 第二强调色清理（斥候G 双证审计 TOP5-6）：is-warn 琥珀填充档删除——
  // 「已扫 X/Y」微条恒走品牌色（有失败来源时读成金棕下划线，与它说的话矛盾），
  // 本页警示色只剩「结构漂移」（--warn chip）一个户主。tone 逻辑仍在
  // scanCoverageView 纯函数里产出 is-warn 类名（那边有单测钉住），仅无独立色档。
  assert.match(styles, /\.infra-heading-coverage\s*{/);
  assert.doesNotMatch(
    styles,
    /\.infra-heading-coverage\.is-warn \.infra-heading-coverage-fill/,
    '覆盖度微条又出现了独立琥珀色档——W20 已统一品牌色，警示色只归结构漂移',
  );
  assert.match(styles, /\.infra-heading-coverage:focus-visible/);
});

test('resource name column keeps keyword-aware truncation and shard badge, highlight moves to HighlightText (Task 14)', () => {
  // 1.0.13 keyword-aware 截断保留（长名围绕关键词开窗口，Tooltip 给全名）；
  // Task 14 起 matched CSS class 换为共享 HighlightText 的 <mark>；Task 15 起规则挂
  // 两页共享的 .infrastructure-table 容器（连接中心同一条 mark 规则，真同款视觉）
  // 深拆：名称列代码在 resourceColumns.tsx，列相关锚点改读该模块源。
  assert.match(cols, /truncateAroundKeyword\(/);
  // 环境徽标不再随名字区重复渲染（独立「环境」列承担）；抽屉标题区 envBadges 保留
  assert.match(cols, /shardBadge\(/);
  assert.doesNotMatch(cols, /\{envs\.map\(\(env\) => <Tag/);
  assert.match(cols, /<HighlightText text=\{truncatedName\} keyword=\{query\.keyword\} \/>/);
  assert.doesNotMatch(cols, /infra-resource-name-segment--matched/);
  assert.match(styles, /\.infrastructure-table mark\s*\{/);
  // 2026-11-19 刀1（对标 ES MarkText）：mark 从「品牌色+粗体+透明底」统一收敛为
  // 「琥珀饱和底+深字」，取值走 mark 专用 token 对——与配置抽屉 mark 同一来源、
  // 同语言。此处钉住 token 消费，防止某一处又单独改回品牌色/透明底。
  const markRule = /\.infrastructure-table mark\s*\{[^}]*\}/.exec(styles)?.[0] ?? '';
  assert.match(markRule, /background:\s*var\(--qh-mark-bg\)/, 'mark 底必须走 --qh-mark-bg（与配置抽屉同语言）');
  assert.match(markRule, /color:\s*var\(--qh-mark-text\)/, 'mark 字必须走 --qh-mark-text');
  assert.doesNotMatch(markRule, /background:\s*transparent/, '透明底已废弃——它会随斑马/悬停行底漂移');
});

test('database column distinguishes same-named tables across databases (1.0.17)', () => {
  // 同名表跨库三行不可区分实测痛点（v5 三行截图）：「库/Schema」独立列，
  // 单库直出、多库「N 个库」tooltip 展开，截断不再藏住区分信息
  assert.match(cols, /title: '库\/Schema'/);
  assert.match(cols, /databaseColumnText\(/);
});

test('empty result with active filters offers next-step actions', () => {
  assert.match(source, /切换为前缀匹配/);
  // 2026-12-03 收编 ResetFiltersButton：清除动作接线保留，文案进组件单源。
  assert.match(source, /<ResetFiltersButton/);
  // 空结果解释文案由 emptyResultGuidance 按目录构成动态生成，不再硬编码
  assert.match(source, /emptyResultGuidance\(/);
});

test('empty result area is driven by emptyResultGuidance, not hardcoded copy', () => {
  assert.match(source, /emptyResultGuidance\(/);
  assert.doesNotMatch(source, /目录只收录已扫描来源的结果/);
});

test('empty guidance lives in the table empty state (1.0.10)', () => {
  // 空态叙事唯一位：emptyResultGuidance 迁入表格 emptyText（原表外引导条与 antd
  // 默认「暂无数据」双重并存的视觉重复消除）；错误态独占文案位；loading 时 antd
  // 天然以骨架/spinning 覆盖 emptyText，无需显式守卫
  assert.match(source, /emptyText=\{listError \?/);
  // 坐标台（2026-11-13）：失败不再让表格空着（null）——表体给「资源配置未加载 + 重试」
  assert.match(source, /emptyText=\{listError \?[\s\S]{0,400}?资源配置未加载/);
  assert.match(source, /infra-resource-empty-state/);
  assert.match(source, /emptyResultGuidance\(guidanceBreakdown/);
  // 表外引导条已移除
  assert.doesNotMatch(source, /infra-resource-empty-actions/);
  assert.doesNotMatch(source, /未找到资源/);
});

test('窄档列折叠：≤640 只留身份与状态四列，操作列不再右冻结（2026-11-13）', () => {
  // 390 实测：7 列 1140px 在 390 里只剩名称半截 + 固定操作列，中间全要横滚。
  assert.match(cols, /const COMPACT_KEYS = new Set\(\['resourceName', 'environments', 'catalogStatus', 'lastSeenAt'\]\)/);
  assert.match(cols, /compact = false/);
  assert.match(cols, /let columns = compact\s*\n?\s*\? base\.filter/);
  // 操作列不再 fixed:right——固定 110px 在 390 下吃掉近三分之一视口
  assert.doesNotMatch(cols, /title: '操作', key: 'actions', width: \d+, fixed: 'right'/);
  assert.match(cols, /key: 'actions',\s*title: '操作',\s*width: 96,/);
  // 页面侧按 640 断点下发（2026-12-02 单源：订阅机制在 hooks/useMediaQuery，
  // 页面只声明查询串；compact 值随断点变化重算——见 mediaQuerySingleton 契约）
  assert.match(source, /const compactViewport = useMediaQuery\('\(max-width: 640px\)'\);/);
  assert.match(source, /compact: compactViewport,/);
});

test('catalog refresh hint explains the disabled reason to every user', () => {
  // D8：hint 承载禁用归因（登记不可用/非法扫描请求等），只读用户同样需要看到；
  // 不再随 PermissionButton 的权限门控一起隐藏（按钮本身仍按权限渲染）。
  // 本用例原锁定「hint 随按钮权限门控」，Task 15 决策翻转后改写为反向锁。
  assert.match(source, /\{refreshAffordance\.hint \? \(/);
  assert.doesNotMatch(source, /refreshAffordance\.hint && hasConfigPermission/);
});

test('mount consumes the cross-page url query instead of leaving a dead end', () => {
  // 连接中心「去资源定位搜索"{keyword}"」与行菜单「在资源中心查找」跳转
  // buildConnectionToResourceUrl 产出的 ?q=...&env=...&product=...&type=... URL；
  // 页面挂载时必须用 parseLocatorQuery 读回，否则关键词不生效、用户只能手动重输——死胡同。
  assert.match(source, /parseLocatorQuery/);
  assert.match(source, /window\.location\.search/);
  // query 用懒初始化在挂载时解析一次（后续用户操作不被 URL 覆写），不再是静态默认值
  // 记忆性审计#5（2026-09-04）：懒初始化块追加 localStorage 页长兜底（URL 无显式 size 时）
  assert.match(source, /const parsed = parseLocatorQuery\(params\)/);
  assert.match(source, /readPersistedLocatorPageSize\(\)/);
  assert.match(source, /hasExplicitPageSize\(params\)/);
  assert.doesNotMatch(
    source,
    /useState<InfrastructureResourceQuery>\(\{ pageNum: 1, pageSize: 20 \}\)/,
  );
  // 带关键词/筛选进入时 Hero 空态不出现：showLocatorHero 条件已排除 query.keyword 与 activeChips
  assert.match(source, /showLocatorHero = records\.length === 0 && !listError && !hasActiveFilters && !query\.keyword/);
  // Task 14：关键词回显改由 SearchInput 受控 value 承担（草稿内化于组件），
  // 页面不再自持 keywordInput 镜像 state
  assert.match(source, /<SearchInput/);
  assert.doesNotMatch(source, /useState\(\(\) => query\.keyword \|\| ''\)/);
});

test('resource locator page uses current antd destroy API', () => {
  // antd 6 已废弃 destroyOnClose，统一走 destroyOnHidden，消除运行时废弃警告
  assert.doesNotMatch(source, /destroyOnClose/);
  assert.match(source, /destroyOnHidden/);
});

test('resource refresh completion auto-reloads catalog and options once per job', () => {
  // 终态 effect：COMPLETED 时刷新目录+选项，handledRefreshJobRef 防重入
  assert.match(source, /handledRefreshJobRef\.current === progress\.jobId/);
  assert.match(source, /progress\.status !== 'COMPLETED'/);
  assert.match(source, /void loadResources\(query\)/);
  // 防重入三件套：比较 + 赋值 + startResourceRefresh 重置，缺一不可
  assert.match(source, /handledRefreshJobRef\.current = progress\.jobId/);
  assert.match(source, /handledRefreshJobRef\.current = null/);
  assert.match(source, /void loadOptions\(\)/);
});

test('resource refresh completed modal offers a primary view-updated-catalog action', () => {
  assert.match(combinedSource, /查看更新后的目录/);
});

test('resource refresh drawer renders every job status honestly', () => {
  const modal = drawerSource.match(/<ConsoleDrawer[\s\S]*?title=\{INFRA_TERMS\.refreshSources\}[\s\S]*?<\/ConsoleDrawer>/);
  assert.ok(modal, 'refresh drawer should exist');
  // QUEUED 是进行态：发现文案（阶段一静默发现中）+ 不出现假百分比，绝不落入「任务结束」兜底
  assert.match(modal[0], /任务已受理，正在发现来源…/);
  assert.doesNotMatch(modal[0], /正在排队启动/);
  assert.doesNotMatch(modal[0], /任务结束/);
  // 终态四态的主标题与说明统一来自 connectionJobOutcome
  assert.match(combinedSource, /connectionJobOutcome\(progress\)/);
  // FAILED/PARTIAL/CANCELLED 的 footer 提供「重试」并重新接线 startResourceRefresh
  // 原判据 /重试/ 在抽屉源里只命中注释（19/41/73 行），真实按钮文案是「重新扫描全部来源」——
  // 剥注释后暴露：守卫一直在拿注释当证据。改为断言真实文案（接线仍由下一条断言保证）。
  assert.match(modal[0], /重新扫描全部来源/);
  assert.match(modal[0], /void startResourceRefresh\(\)/);
});

test('queued refresh job cancel action is not a silently-dead control', () => {
  // footer 对 QUEUED 展示「取消任务」按钮，cancelResourceRefresh 守卫必须放行 QUEUED；
  // 否则排队中点击取消静默 return，成为死胡同控件（后端 cancel 对非终态 job 语义支持）
  assert.match(
    source,
    /if \(!progress\.jobId \|\| \(progress\.status !== 'QUEUED' && !longJobActive\)\) \{\s*return;/,
  );
  // 锚定旧守卫形态，防止 QUEUED 放行被回退仍假绿
  assert.doesNotMatch(source, /if \(!progress\.jobId \|\| !longJobActive\)/);
});

test('options failure keeps its own retry affordance out of list error state', () => {
  // options 失败不再借用 listErrorCode（列表错误与选项错误互不污染）
  assert.match(source, /optionsLoadFailed/);
  assert.match(source, /setOptionsLoadFailed\(true\)/);
  // 重试成功后错误位消失（spec 行为契约）：唯一复位点是成功路径的 setOptionsLoadFailed(false)
  assert.match(source, /setOptionsLoadFailed\(false\)/);
  // 等价断言（替代计划原文中与当前代码结构不吻合的正则）：
  // 直接截取 loadOptions 函数体，断言其中不再出现 setListErrorCode
  const optionsErrorEffect = source.match(/if \(!resourceOptionsQuery\.isError \|\| resourceOptionsQuery\.data !== undefined\) return;[\s\S]{0,260}setOptionsLoadFailed\(true\)/);
  assert.ok(optionsErrorEffect, 'Query 选项错误独立更新来源错误态');
  assert.doesNotMatch(optionsErrorEffect[0], /setListErrorCode/);
});

test('options failure alert retries loadOptions', () => {
  assert.match(source, /筛选选项加载失败/);
  assert.match(source, /onClick=\{\(\) => void loadOptions\(\)\}/);
});

// 2.0.27 横幅纪律：页面级常驻错误提示一律单行细条（infra-slim-alert），
// 说明详情收进 Tooltip——与连接中心同一纪律（两页统一，用户实测反馈）。
test('locator page standing error banners are single-line slim bars', () => {
  assert.match(source, /infra-resource-alert infra-slim-alert[\s\S]*alertType\(listErrorBanner\.kind\)/);
  assert.match(source, /infra-slim-alert[\s\S]{0,400}筛选选项加载失败/);
});

// 2.0.29 搜索框类名一致性契约：AutoComplete 自定义类渲染为 .ant-select.infra-search-box-input
// （DOM 实测）。2.0.25 曾把 CSS 选择器写成 .infra-search-box-in（DOM 上不存在、从未生效），
// 致连接页输入框 110px/占位符截断三轮未修——此契约锁死组件 className 与 CSS 选择器一致。
test('search box CSS selectors match the real AutoComplete class name', () => {
  assert.match(searchBoxSource, /className="infra-search-box-input"/);
  // 死类名不得回归
  assert.doesNotMatch(styles, /infra-search-box-in[^p]/);
  // 两页的防连坐规则都在（连接页 .ant-select 通用规则/资源页 96px 定宽规则都命中内部 AutoComplete）
  assert.match(styles, /\.infra-connection-filter-row \.ant-select\.infra-search-box-input/);
  assert.match(styles, /\.infra-locator-search \.ant-select\.infra-search-box-input/);
});

// 2.0.28 首屏产品化：标题行只留标题——三个长期静态政策 tag（目录来源/测试环境口径/
// 生产只读）收进一个信息图标 Tooltip；目录更新时间（freshnessText）作为数据出处
// 前缀并入摘要行（数据与出处同行，单一信息源）。
// 2.0.33 状态持久化（用户实测反馈：切换浏览器/刷新后筛选状态跳转丢失）：
// 资源页此前"筛选变化不重写 URL"（只同步页码）——筛选/关键词/匹配模式全在内存，
// 刷新/切页签/跨页返回时直接跳回 URL 里的旧筛选。修复：全量 query 经
// serializeLocatorQuery 回写 URL（与连接中心 replaceQuery 同款纪律）。
test('locator syncs the full working query to the URL, not just the page number', () => {
  assert.match(source, /serializeLocatorQuery\(query\)/);
  assert.doesNotMatch(source, /筛选变化不重写 URL/);
  // 页码/页长由 serializeLocatorQuery 内置（pageToParams 对偶契约 + size 白名单）
  assert.match(source, /serializeLocatorQuery\(query\)\.toString\(\)/);
});

test('locator heading is title-only; policy tags collapse into one info tooltip', () => {
  // 标题区不再常驻渲染三个政策 tag
  assert.doesNotMatch(source, /<Tag>\{scopeLabel\('uat'\)\}<\/Tag>/);
  assert.doesNotMatch(source, /<Tag color=\{options\.catalogOrigin === 'REAL'/);
  // 信息图标承载政策全文
  assert.match(source, /infra-page-heading[\s\S]{0,1200}InfoCircleOutlined/);
  // 2026-11-13 坐标台：目录更新时间随读数带右端呈现（页头不再堆统计），
  // 断言锚点改为「页头之后 2400 字符内出现紧凑时间」——位置变了，事实不变。
  assert.match(source, /catalogUpdatedAtShort/);
  assert.match(source, /infra-readout-note[\s\S]{0,160}catalogUpdatedAtShort/);
});

test('detail and table-metadata failures both offer in-place retry', () => {
  // 详情抽屉错误位
  assert.match(source, /void loadDetail\(selectedResourceKey\)/);
  // 表元信息错误位（带完整实参，只匹配重试按钮的新调用，不匹配 selectVariant 里的既有调用；
  // D11 起重试用 effectiveVariantId——未手选变体时回退首个变体，自动首载失败也可重试）
  assert.match(source, /void loadTableMetadata\(selectedResourceKey, effectiveVariantId\)/);
  // 三处 Alert 都带 action 重试（options / 详情 / 表元信息，与连接中心验证记录重试同款标准）
  const alertRetryCount = (source.match(/>\s*重试\s*<\/Button>/g) || []).length;
  assert.ok(alertRetryCount >= 3, `expected >=3 retry buttons, got ${alertRetryCount}`);
});

test('locator search box wires slash-focus binding and mount autofocus', () => {
  // Task 14 / 2026-12-07：/ 聚焦与挂载自动聚焦内建于共享 SearchInput，页面不再自持 inputRef
  assert.match(searchBoxSource, /bindSlashFocus/);
  assert.match(searchBoxSource, /shouldAutoSelectKeyword/);
  assert.match(source, /<SearchInput/);
  assert.doesNotMatch(source, /searchInputRef/);
});

test('table pager is rendered by the unified engine but still syncs page via pageToParams (Task 14)', () => {
  // Task 10 根因的架构级规避（连接中心先例）：分页不碰筛选参数，翻页/换页长只改 page；
  // 页码写回 URL 统一走 pageToParams（对偶契约）。
  // 2026-12-02 二次收编：分页条由统一表格引擎的 pagination 通路渲染（不再表外
  // 自渲染 ConsolePager）；页面位置性样式经 className 透传，行为断言不变。
  assert.match(source, /pagination=\{\{/);
  assert.match(source, /className: 'infra-resource-table-pager'/);
  // 2.0.18 产品化：档位 100/200/500/1000（默认 DEFAULT_PAGE_SIZE=100）
  assert.match(source, /pageSizeOptions: \[100, 200, 500, 1000\]/);
  // 换页长回第 1 页（页长变大后原页码大概率越界）
  assert.match(source, /nextPageSize !== current\.pageSize \? 1 : page/);
  // URL 同步唯一入口：pageToParams 写回（>1 落参 / <=1 删参），replaceState 不产生历史条目
  // 2.0.33：页码写回并入全量同步 effect（serializeLocatorQuery 内置 pageToParams），
  // 不再有独立的 pageToParams(params...) 调用点
  assert.match(source, /serializeLocatorQuery\(query\)\.toString\(\)/);
  assert.match(source, /window\.history\.replaceState/);
  // 旧的内嵌 pagination 对象形态防回退
  assert.doesNotMatch(source, /pagination=\{\{\s*current: query\.pageNum/);
  assert.match(styles, /\.infra-resource-table-pager\s*\{/);
});

test('keyword hits highlight in the name and database columns via the shared HighlightText', () => {
  // 名称列（keyword-aware 截断后）与「库/Schema」列（databaseColumnText）都以
  // query.keyword 为高亮锚点，与连接中心共享同一 HighlightText 视觉。
  // 深拆：两处高亮都在 resourceColumns.tsx（纯工厂），断言读该模块源，强度不变。
  const highlightUses = cols.match(/<HighlightText text=\{[\s\S]{0,120}?keyword=\{query\.keyword\} \/>/g) || [];
  assert.ok(highlightUses.length >= 2, `expected >=2 HighlightText uses, got ${highlightUses.length}`);
  assert.match(cols, /<HighlightText text=\{truncatedName\} keyword=\{query\.keyword\} \/>/);
  assert.match(cols, /<HighlightText text=\{text\} keyword=\{query\.keyword\} \/>/);
  // 模块位于 features/resource-locator/ 下，共享组件相对路径多一层（断言仍精确匹配）。
  assert.match(cols, /import \{ HighlightText \} from '\.\.\/\.\.\/components\/HighlightText';/);
});

test('list and detail load failures always carry an attributable error code', () => {
  // L3 防线：任何失败（超时/断网/5xx/无码 400）都必须落到可归因错误位，
  // 不得再出现 domainCode=undefined → 假空态的路径。
  assert.match(source, /setListErrorCode\(error instanceof ApiError && error\.domainCode \? error\.domainCode : 'REQUEST_FAILED'\)/);
  assert.match(source, /setDetailErrorCode\(error instanceof ApiError && error\.domainCode \? error\.domainCode : 'REQUEST_FAILED'\)/);
  assert.doesNotMatch(source, /setListErrorCode\(error instanceof ApiError \? error\.domainCode : undefined\)/);
});

test('structure status column renders backend enum via structureStatusPresentation', () => {
  // L1：列呈现必须经 view helper 与后端枚举一一对应，禁止前端自创平行枚举。
  // 深拆：列渲染代码在 resourceColumns.tsx，枚举映射相关性断言读该模块源。
  assert.match(cols, /structureStatusPresentation\(/);
  // 旧形态双锁：永不命中的 UNVERIFIED 判定与 else 假成功不再出现
  assert.doesNotMatch(source, /UNVERIFIED/);
  assert.doesNotMatch(source, /value === 'UNVERIFIED'/);
  // STRUCTURE_DRIFT 保留可点击直达结构 tab 的入口
  assert.match(cols, /ariaLabel="查看结构变体"/);
  assert.match(cols, /openDetail\(record, 'structure'\)/);
  // 过滤器选项必须来自 view 层权威数据源，禁止内联平行枚举
  assert.match(source, /options=\{STRUCTURE_FILTER_OPTIONS\}/);
  assert.doesNotMatch(source, /STRUCTURE_CONSISTENT/);
});

test('table metadata loads on detail arrival with a request-id guard', () => {
  // L2②/BACKLOG7：自动首载 effect + 竞态守卫
  assert.match(source, /tableMetadataRequestRef/);
  assert.match(source, /const requestId = \+\+tableMetadataRequestRef\.current/);
  assert.match(source, /if \(requestId === tableMetadataRequestRef\.current\)/);
  // 自动首载：TABLE 资源 detail 到达且未选变体时自动加载首个变体
  assert.match(source, /detail\.resource\.resourceType !== 'TABLE'/);
  assert.match(source, /variants\[0\]\.structureVariantId/);
  // 评审修订：换资源/关抽屉必须作废旧表元请求（防跨资源污染）
  assert.match(source, /tableMetadataRequestRef\.current \+= 1/);
});

test('detail tabs memo tracks every structure-tab state it renders', () => {
  // L2①：memo 依赖必须含元数据状态，否则结构 tab 内容冻结
  // 1.0.5 语义更新：DDL 卡片与定义区状态（definition*/loadDefinition）一并入依赖
  // 2.0.53：「包含表」失败态与重试加载器（databaseTablesError/loadDatabaseTables）入依赖；
  // 第六轮：structureView（预览/表格视图切换）入依赖——漏掉会让 Segmented 变死开关
  // 元信息轮（2026-09-04）：detailTabKey 入依赖——panels tab 的 active 由它驱动
  //
  // 2026-11-18：依赖数组此前是**单行**，本守卫用整行文本匹配。该数组补齐 14 个漏项后
  // 变成多行，整行匹配随即失效。改为「取出依赖块 → 逐个断言」，既不受换行/排序影响，
  // 也比整行匹配更能表达本意（每一类渲染状态都必须被追踪）。
  const sourceLf = source.split(String.fromCharCode(13)).join('');
  const blockStart = sourceLf.indexOf('const detailTabContext = useMemo(');
  assert.ok(blockStart > 0, '找不到稳定的 detail tab context');
  const blockEnd = sourceLf.indexOf('const detailTabs = useMemo', blockStart);
  assert.ok(blockEnd > blockStart, 'detail tabs 未消费稳定 context');
  const depsBlock = sourceLf.slice(blockStart, blockEnd);
  const required = [
    'actionLoading', 'copySafeIdentifier',
    'databaseTables', 'databaseTablesError', 'databaseTablesLoading',
    'definitionErrorCode', 'definitionLoading', 'definitionText', 'loadDefinition',
    'detailTabKey',
    'tableMetadata', 'tableMetadataErrorCode', 'tableMetadataLoading',
    // 2026-12-07：字段结构检索与表格视图收编为单一 ConsoleTable（resources|columns），
    // columnKeyword / structureView 状态随旧双视图退役，其余状态全部仍在依赖中。
    'definitionLoadedKey', 'goConnections',
    'loadTableMetadata', 'drillDrawerResource', 'openDetail',
    'refreshAffordance',
    'refreshSingleLoading', 'refreshStarting', 'runRefreshSingle', 'selectedResourceKey',
  ];
  for (const dep of required) {
    assert.match(depsBlock, new RegExp(`\\b${dep.replace('.', '\\.')}\\b`),
      `detail tabs memo 依赖缺少 ${dep}——该状态变化时 tab 内容不会更新`);
  }
});

test('verify failure toast routes through verifyErrorPresentation with raw message fallback', () => {
  // 缺陷 E：宿主打包丢 domainCode 时，verify 的 toast 曾落 default 误译。
  // catch 必须走 verifyErrorPresentation（域码优先、rawMessage 兑底分档）。
  assert.match(
    source,
    /verifyErrorPresentation\(\s*error instanceof ApiError \? error\.domainCode : undefined,\s*error instanceof Error \? error\.message : '',?\s*\)/,
  );
  // 双锁：裸 errorPresentation(domainCode) 的旧形态不得回归。
  assert.doesNotMatch(
    source,
    /errorPresentation\(error instanceof ApiError \? error\.domainCode : undefined\)/,
  );
});

test('table metadata error slot is attributable and retries with the effective variant', () => {
  // D11：错误位经 errorPresentation 分 kind；forbidden 不给必败重试
  assert.match(source, /errorPresentation\(tableMetadataErrorCode\)/);
  // 重试 guard 用 effectiveVariantId（未手选变体时也可重试），旧 guard 双锁
  assert.match(source, /void loadTableMetadata\(selectedResourceKey, effectiveVariantId\)/);
  assert.doesNotMatch(source, /if \(selectedResourceKey && selectedVariantId\)/);
  // 无变体空态（L2 修复四态之一）
  assert.match(source, /该资源未采集到结构指纹/);
});

test('D3 fast-follow: 资源页 WS 动作失败同样不直出原始 error.message', () => {
  // 2026-11-19 R49 终审 P2-1 补迁：呈现载体 messageApi.error 已换 notify
  // （error 落 warning 档，R23a 口径），分档函数与「两处接线」字面锁随迁。
  assert.doesNotMatch(source, /notify\(error instanceof Error/);
  assert.doesNotMatch(source, /messageApi\.error\(error instanceof Error/);
  assert.equal(
    (source.match(/notify\(wsActionErrorPresentation\(error instanceof Error \? error\.message : ''\), \{ tone: 'warning' \}\)/g) || []).length,
    2,
  );
});

test('structure status filter uses backend enum options only', () => {
  // D9：手写选项 STRUCTURE_CONSISTENT/UNVERIFIED 非后端枚举，提交必 400（绑定异常）。
  // 接线已随 L1（217d885）落地，本用例作为防回退锁。
  assert.match(source, /options=\{STRUCTURE_FILTER_OPTIONS\}/);
  assert.match(source, /STRUCTURE_FILTER_OPTIONS,/);
  assert.doesNotMatch(source, /STRUCTURE_CONSISTENT/);
  assert.doesNotMatch(source, /value: 'UNVERIFIED'/);
});

test('prefix-match fallback is only offered from exact match', () => {
  // D7：CONTAINS 已是最宽匹配，空结果后切 PREFIX 结果集只会更小（必败动作）；
  // 仅 EXACT → PREFIX 是放宽
  assert.match(source, /query\.matchMode === 'EXACT'/);
  assert.doesNotMatch(source, /query\.matchMode !== 'PREFIX'/);
});

test('empty catalog guidance explains registration and first refresh to every user', () => {
  // D8：空目录引导对全部用户可见（含只读），不再按权限隐藏；
  // 分档文案在 view 层 emptyCatalogGuidance（单测锁定），页面侧断言接线
  assert.match(source, /emptyCatalogGuidance\(\{/);
  // 无刷新权限账号登记状况不可考（null），view 层按目录刷新时间分档不断言登记状态
  assert.match(source, /registeredSourceCount: hasConfigPermission \? options\.refreshSources\.length : null/);
  assert.match(source, /catalogUpdatedAt: options\.catalogUpdatedAt/);
  assert.match(source, /catalogGuidance\.showRefreshAction/);
  // 工具栏 hint 不再按权限隐藏（只读用户同样需要禁用归因）
  assert.doesNotMatch(source, /refreshAffordance\.hint && hasConfigPermission/);
});

test('scan coverage feeds empty-state progress and credential failure list (P2 收口)', () => {
  // T8/T9：覆盖度随 options 下发，不可考（null/undefined）时传 null——view 层回退既有文案
  assert.match(source, /scanCoverage: options\.scanCoverage/);
  assert.match(source, /totalSources: options\.scanCoverage\.registeredSourceCount/);
  // T10：失败清单投影进页面（瞬时/持续分档在 scanCoverageView 单测锁定）
  assert.match(source, /credentialFailureRows\(options\.scanCoverage\?\.failureSources\)/);
  assert.match(source, /infra-credential-failures/);
  assert.match(styles, /\.infra-credential-failure\.is-persistent\s*\{/);
});

test('options failure attributes the cause and hides retry when forbidden', () => {
  // M6：catch 记录 domainCode 驱动分档文案；forbidden 重试必败不渲染按钮
  assert.match(source, /resourceOptionsQuery\.error instanceof ApiError\s*\? resourceOptionsQuery\.error\.domainCode : undefined/);
  assert.match(source, /setOptionsErrorCode\(undefined\)/);
  assert.match(source, /optionsErrorPresentation\.kind === 'forbidden'/);
  assert.match(source, /当前账号无筛选选项加载权限/);
  // noticeTiers 死代码防复活（BACKLOG 5 勾销）
  assert.doesNotMatch(source, /locatorNoticeTiers/);
  assert.doesNotMatch(source, /noticeTiers/);
});

test('list error alert always offers retry except forbidden, and catalog status is localized', () => {
  // M7：统一带「重试」重发当前 query；not-ready 保留「前往连接中心」
  assert.match(source, /listError\.kind !== 'forbidden'/);
  assert.match(source, /void loadResources\(query\)/);
  assert.match(source, /前往连接中心/);
  assert.doesNotMatch(source, /action=\{listError\.kind === 'not-ready' \? \(/);
  // M8：列表列与详情都不过直出英文枚举——213 批升级 catalogStatusPresentation
  // （已知生命周期 Tag+tone，未知枚举原文+tooltip）；详情仍走 label 纯文本（降噪）
  // 深拆：列表列渲染在 resourceColumns.tsx，列断言读该模块源。
  assert.match(cols, /const presentation = catalogStatusPresentation\(value\)/);
  assert.match(cols, /catalogStatusPresentation/);
  assert.match(source, /catalogStatusLabel\(detail\.resource\.catalogStatus\)/);
});

test('queued refresh modal close asks for confirmation instead of silently dropping tracking', () => {
  // M10 / 2026-12-07：QUEUED 关弹窗二次确认走唯一确认原语 confirmAction，必须明示后果
  assert.match(source, /if \(progress\.status === 'QUEUED'\) \{/);
  assert.match(source, /confirmAction\(\{/);
  assert.match(source, /关闭不等于取消，任务将在后台继续/);
});

test('refresh modal surfaces disconnect and disables cancel while offline', () => {
  // M11：断连期进度不再冻在 RUNNING 无提示；取消按钮断连即时禁用并归因
  assert.match(combinedSource, /连接已断开，进度暂停更新/);
  assert.match(combinedSource, /连接已断开，无法发送取消请求/);
  assert.match(combinedSource, /disabled=\{!socketConnected \|\| cancellingRefresh\}/);
  assert.doesNotMatch(combinedSource, /<Button icon=\{<StopOutlined \/>\} danger onClick/);
});

test('drawer refresh action is honest about its global scope and live spinner', () => {
  // M12：实际行为是全局 RESOURCE_REFRESH，文案不得暗示只扫关联来源；
  // spinner 绑 refreshStarting（startResourceRefresh 唯一置位点）
  assert.match(source, /\{INFRA_TERMS\.refreshSources\}（全局）/);
  assert.match(source, /loading=\{refreshStarting === 'refresh'\}/);
  assert.doesNotMatch(source, /重新扫描关联来源/);
  assert.doesNotMatch(source, /loading=\{actionLoading === 'refresh'\}/);
});

test('structure tab renders ddl card with highlight copy and truncation notice', () => {
  // 1.0.5 DDL 卡片：等宽高亮块 + 复制 + 截断标注 + PG 附加段
  assert.match(source, /infra-ddl-card/);
  assert.match(source, /sqlHighlightTokens/);
  assert.match(source, /ddlTruncated/);
  assert.match(source, /ddlSections/);
  assert.match(styles, /\.infra-ddl-text/);
});

test('topic and index detail expose lazy definition tabs wired to new endpoints', () => {
  // 1.0.5 定义区：TOPIC 配置 / INDEX mapping 懒加载（切到定义 Tab 才请求）
  assert.match(source, /getInfrastructureTopicConfig/);
  assert.match(source, /getInfrastructureIndexMapping/);
  assert.match(source, /definitionText/);
  assert.match(source, /'definition'/);
});

test('definition tab visibility driven by backend definitionKind capability (1.0.6)', () => {
  // 1.0.6：定义 Tab 显隐改由后端 capabilities.definitionKind 能力位驱动——
  // 前端不再硬猜 resourceType（ROCKETMQ TOPIC 无定义实现，出 Tab 即死 Tab）。
  assert.match(source, /detail\.capabilities\?\.definitionKind/);
  // 2026-09-01 三分路由：TOPIC_CONFIG→配置定义、CONSUMER_GROUP_DETAIL→消费组详情、
  // 其余（INDEX_MAPPING）→Mapping & Settings（ES 定义 1.0.19 起含 settings，标签可见化）
  assert.match(source, /definitionKind === 'TOPIC_CONFIG'[\s\S]{0,20}\? '配置定义'/);
  assert.match(source, /definitionKind === 'CONSUMER_GROUP_DETAIL'[\s\S]{0,20}\? '消费组详情'/);
  assert.match(source, /'Mapping & Settings'/);
  // loadDefinition 按能力位路由到对应懒加载端点（三分）
  assert.match(source, /definitionKind === 'TOPIC_CONFIG'[\s\S]{0,20}\? await getInfrastructureTopicConfig/);
  assert.match(source, /definitionKind === 'CONSUMER_GROUP_DETAIL'/);
  assert.match(source, /getInfrastructureConsumerGroupDetail/);
  // 懒加载触发守卫同样走能力位（无能力位不发请求）
  assert.match(source, /const definitionKind = detail\.capabilities\?\.definitionKind;\s*\n\s*if \(!definitionKind\)/);
  // 旧的前端硬猜判定必须移除
  assert.doesNotMatch(source, /isDefinitionType/);
});

test('detail overview and location cards render canonical labels (1.0.8)', () => {
  // 可读性：详情概览与位置卡不再直出全大写枚举——资源类型/产品/Provider 走 label 函数
  assert.match(source, /resourceTypeLabel\(detail\.resource\.resourceType\)/);
  assert.match(source, /productTypeLabel\(detail\.resource\.productType\)/);
  assert.match(source, /providerTypeLabel\(location\.providerType\)/);
  // 列表产品列同译（与详情一致）；第三十三轮 width 字面量升级 widthOf 覆写
  // 深拆：列表列在 resourceColumns.tsx，列断言读该模块源。
  assert.match(cols, /title: '产品', dataIndex: 'productType', width: widthFor\('productType', 120\)/);
  // 二百四十四批 → 2026-12-03 收编：产品列接 HighlightText 字面模式（结果内查找逐格 <mark>），
  // 标签仍走 label 函数。
  // 坐标台（2026-11-13）曾改纯文字（.infra-resource-kind）；2026-11-19 刀1立法
  // 「分类档=身份可上色」后产品升为 SemanticTag（productFamilyTone，与连接中心
  // 同 hash 口径）。span 外壳保留（字号/截断兜底 + 死样式守卫），HighlightText 链不动。
  assert.match(cols, /<span className="infra-resource-kind">\s*<SemanticTag tone=\{productFamilyTone\(value\)\}[^>]*>\s*\{productTypeLabel\(value\)\}/);
  // 动作禁用提示同因合并（同 blockReason 只念一遍）
  assert.match(source, /disabledActionSummary\(actionAffordances\)/);
  // 1.0.19：位置按真实物理位置归并（同位置多配置重复声明的聚合错误修复），prod 组排最前+生产徽标；
  // 组内来源配置穷举，每配置独立查找连接（以生产为准，无 prod 用户自己选）
  assert.match(source, /groupLocationsByPosition\(detail\.locations\)/);
  // 213 批审计#2：生产身份徽标统一 EnvTag（琥珀），红线红只留给 error 语义
  assert.match(source, /<EnvTag environment="prod" \/>/);
  // 坐标台（2026-11-13）：环境徽标改由（可能折叠过的）环境集合渲染——同构族一次给全
  assert.match(source, /<EnvTag key=\{env\} environment=\{env\} \/>/);
  assert.doesNotMatch(source, /<Tag color="red">生产<\/Tag>/);
  assert.match(source, /该位置被 \{group\.sources\.length\} 个连接配置声明，请选择要查看的配置/);
});

test('location cards compact coordinates and collapse long lists (1.0.9)', () => {
  // 2026-12-07：位置卡键值收编为 KeyValueList（双列紧凑，无 bordered 网格，替换 antd Descriptions）
  assert.match(source, /<KeyValueList[\s\S]{0,120}className="infra-detail-kv"[\s\S]{0,120}columns=\{2\}[\s\S]{0,120}density="compact"/);
  assert.doesNotMatch(source, /<Descriptions bordered/);
  assert.doesNotMatch(source, /label="Nacos 坐标">\{\[location\.group/);
  // >4 处默认展示 3 处 + 展开/收起按钮；切换资源复位（1.0.19 起按归并组计数）
  assert.match(source, /allLocationGroups\.length > 4/);
  assert.match(source, /allLocationGroups\.slice\(0, 3\)/);
  assert.match(source, /展开其余 \{hiddenLocationCount\} 处位置/);
  assert.match(source, /收起位置列表/);
  assert.match(source, /setLocationsExpanded\(false\);\s*\n\s*\}, \[detail\?\.resource\.resourceKey\]/);
});

test('database detail exposes contained tables and parent-database chip navigates (1.0.10)', () => {
  // DATABASE 详情「包含表」：parentPath 精确过滤懒加载，表名链接直开表详情
  // 2.0.53：加载器抽成 loadDatabaseTables（requestRef 作废竞态），失败独立成态给重试——
  // 失败渲染成空区块会把"加载失败"伪装成"该库没有表"
  assert.match(source, /parentPath: resourceName/);
  assert.match(source, /loadDatabaseTables/);
  assert.match(source, /databaseTablesError/);
  assert.match(source, /该库的表清单加载失败/);
  assert.match(source, /包含表/);
  assert.match(source, /infra-database-table-link/);
  assert.match(source, /查看全部 \{databaseTables\.total\.toLocaleString\(\)\} 张表/);
  // 同名表跨产品去重（双源注册不重复念名，重名以 ×N 徽标 + tooltip 标注）
  assert.match(source, /dedupeDatabaseTables\(databaseTables\.records\)/);
  // 2026-11-20 title 小修：Tooltip 恒给表名——单产品也悬停可见全名（此前 title=undefined，
  // 表名截断时无处看全）；兄弟组说明以「表名：」前缀附后，不再独占或缺失
  assert.match(
    source,
    /title=\{`\$\{link\.name\}\$\{link\.siblingProducts\.length/,
    '库表链接 Tooltip 未恒给表名（兄弟说明应附后，单产品也要有 title）',
  );
  // 1.0.15：SCHEMA 详情同享「包含表」（PG 表的父级路径是 schema，库/schema 是 PG 筛选单位）
  assert.match(source, /\['DATABASE', 'SCHEMA'\]\.includes\(detail\.resource\.resourceType\)/);
  // 「所在库」chip 可点：唯一命中直开库详情，多命中退化为列表筛选；
  // 2.0.53：键盘同权（role/tabIndex/Enter+Space）——它是进父库详情的唯一入口
  assert.match(source, /openParentDatabase/);
  assert.match(source, /resourceLocation\.label === '所在库'/);
  assert.match(source, /resourceTypes: \['DATABASE'\]/);
  assert.match(source, /infra-parent-db-link"[\s\S]{0,400}role="button"[\s\S]{0,400}tabIndex=\{0\}/);
});

test('table row keyboard opens detail only from the row itself (2.0.53)', () => {
  // 2026-12-07：行键盘分派收编进 ConsoleTable（带 target 守卫 + rowKeyAction），页面接线 onRowActivate
  assert.match(source, /onRowActivate=\{\(record\) => openDetail\(record\)\}/);
  const consoleTableSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/table/ConsoleTable.tsx'),
    'utf8',
  ));
  const rowHandler = consoleTableSource.match(/onKeyDown: \(event: ReactKeyboardEvent<HTMLElement>\) => \{[\s\S]{0,700}?onRowActivate\(row\)/);
  assert.ok(rowHandler, 'ConsoleTable 行 onKeyDown 处理器缺失');
  assert.match(rowHandler[0], /event\.target !== event\.currentTarget/);
  assert.match(rowHandler[0], /rowKeyAction\(event\)/);
  assert.match(rowHandler[0], /action === 'activate'/);
});

test('table detail offers sibling-tables chip and per-location connection lookup (1.0.14)', () => {
  // 「同库表」chip：单库归属的表一步筛 parentPath+TABLE（URL 态 parent 同步）
  assert.match(source, /parentPaths\[0\]\}/);
  assert.match(source, /同库表/);
  assert.match(source, /parentPath: databaseName/);
  // 位置卡「查找连接」：位置级跳转（dataId 关键词由 crossModuleNav 承担）
  assert.match(source, /buildResourceToConnectionUrl\(location\)/);
});

test('scan state table fills drawer width and duration reads with unit (1.0.10)', () => {
  // 扫描状态表：scroll.x=720 已移除（抽屉 920 下右侧大片空白实测），「最近成功」自适应撑满
  assert.doesNotMatch(source, /scroll=\{\{ x: 720 \}\}/);
  // 耗时列头不背英文括号单位；213 批审计#11 进位格式（<1s=ms，≥1s=秒两位）；
  // 214 批审计#13c 资源数/耗时列内归一化条形（复用面板 .infra-panel-bar 范式）
  assert.match(source, /title: '耗时',[\s\S]{0,160}?dataIndex: 'durationMillis'/);
  assert.match(source, /render: \(value: number \| null\) => scanBarCell\(value, scanDurationMax, formatDuration\(value\)\)/);
  assert.match(source, /scanBarCell\(value, scanResourceMax,/);
});

test('detail overview uses horizontal column-header table with monospace resource name (2.0.442)', () => {
  // 2026-12-08：合并身份/环境与分片/状态与定位为单一 4 列横向列头 KeyValueList（零左侧 K-V，紧凑无堆叠）
  assert.match(source, /<KeyValueList[\s\S]{0,120}className="infra-detail-kv"[\s\S]{0,120}columns=\{4\}[\s\S]{0,120}density="compact"/);
  assert.match(source, /\{ key: 'name', label: '资源名称', value: <code>\{detail\.resource\.resourceName\}<\/code>, mono: true \}/);
});

test('search box surfaces a connection-config intent and links to the connection center', () => {
  // 资源目录不收录 Nacos 连接配置；把 xxx.properties 打进资源搜索框时，必须点破意图
  // 并给出「去连接中心查找」的直达路径，而不是让他撞 0 行空态。
  // Task 14：输入草稿内化于 SearchBox，意图判定改钩已提交关键词（300ms 防抖后生效，
  // 与检索同步），不再依赖页面自持 keywordInput 镜像。
  const viewSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/features/resource-locator/resourceLocatorView.ts'),
    'utf8',
  ));
  assert.match(source, /detectSearchIntent\(query\.keyword\)/);
  assert.match(source, /searchIntent\.kind === 'connection-config'/);
  assert.match(source, /buildConnectionUrlQuery\(\{ keyword: \(query\.keyword \|\| ''\)\.trim\(\) \}\)/);
  assert.match(source, /CONNECTIONS_PATH/);
  assert.match(source, /连接配置去连接中心查找/);
  // 意图判定是纯函数，住在 view 层，带配置后缀才触发
  assert.match(viewSource, /export const detectSearchIntent/);
  assert.match(viewSource, /CONNECTION_CONFIG_SUFFIXES/);
});

test('resource name row exposes an inline copy action for the full name (6.6 #4)', () => {
  // 长资源名截断后 tooltip 有全名但不可复制——hover 出现内联复制钮，阻断行冒泡避免误开抽屉。
  // 深拆：名称列在 resourceColumns.tsx，列内联复制断言读该模块源。
  // 2026-12-02：外壳收敛到 CopyButton（label 仍带全名、stopPropagation 仍阻断冒泡）。
  assert.match(cols, /label=\{`复制资源名/);
  assert.match(cols, /stopPropagation/);
  assert.match(cols, /infra-resource-name-copy/);
  assert.match(cols, /copySafeIdentifier\(name, '资源名'\)/);
  assert.match(styles, /\.infra-resource-name-copy\s*\{/);
  assert.match(styles, /\.infra-resource-name-cell:hover \.infra-resource-name-copy\s*\{/);
});

test('refresh actions are gated by the dedicated refresh permission (2.0.51)', () => {
  // 刷新来源是服务级重动作（59k 目录全量重扫），服务端 HTTP/WS 均已收紧为
  // infra:resource-locator:refresh（宿主仅授超级管理员）；前端同权限门控可见性。
  assert.match(source, /const REFRESH_PERMISSION = 'infra:resource-locator:refresh'/);
  // 所有刷新入口都挂 REFRESH_PERMISSION，不再借用 CONFIG_PERMISSION
  assert.doesNotMatch(source, /permission=\{CONFIG_PERMISSION\}[^}]*刷新来源/);
  const refreshEntries = source.match(/permission=\{REFRESH_PERMISSION\}/g) || [];
  if (refreshEntries.length < 3) {
    throw new Error(`expected >=3 REFRESH_PERMISSION entries, got ${refreshEntries.length}`);
  }
});

test('notice banners render inside a height-reserved strip (2.0.51)', () => {
  // 横幅出现/消失不得推动下方内容（刷新点击两次全页 reflow 终修）：
  // 预留插槽常驻 min-height，gap 统一间距。
  assert.match(source, /className="infra-notice-strip"/);
  assert.match(styles, /\.infra-notice-strip\s*\{[\s\S]*?min-height:\s*30px/);
  assert.match(styles, /\.infra-notice-strip > \*\s*\{/);
  // 刷新任务在途抑制 not-ready 闪现（目录重转的瞬时缺口是刷新自身副作用）
  assert.match(source, /longJobActive && listError\.kind === 'not-ready'/);
});

test('UAT 一个失败一条出口：同一次检索失败只顶一条横幅', () => {
  // 2026-11-24 用户截图：一次失败同时出现「资源列表加载失败」页级 Alert、
  // 「请求失败」错条、「结果过期」黄条——三条全宽横幅叠在表格上方。
  // 收敛口径：页级重复 Alert 删除，出口只留插槽内 kind-aware 错条。
  assert.doesNotMatch(source, /title="资源列表加载失败"/);
  assert.match(source, /const listErrorBanner = listError\s*\n\s*&& !sessionExpired/);
  // 选项失败条：目录也失败时不再出现（文案「目录查询不受影响」会与错条打脸）
  assert.match(source, /\{!listErrorBanner && !\(loading && !records\.length\) && !sessionExpired && optionsLoadFailed/);
  // 结果过期提示：失败时被错条代表；单独出现时是一行字幕，不是黄底横幅
  assert.match(source, /\{!listErrorBanner && resultStale \? \(/);
  assert.match(source, /className="infra-resource-stale-hint"/);
});

test('第三十三轮：资源页列宽拖拽上量——引擎接线+widths 持久化+页域 CSS', () => {
  // 2026-12-07：全站表格收编为 ConsoleTable，列宽拖拽、窗口化（useTableWindow）与手柄 CSS 统一在引擎
  assert.match(source, /<ConsoleTable<InfrastructureResourceGroupVO>/);
  assert.match(source, /onWidthsChange=\{\(widths\) => \{/, '引擎提交需并入页面偏好');
  assert.match(cols, /width: widthFor\('resourceName', 220\)/);
  assert.match(source, /applyTablePrefs\(\{ \.\.\.tablePrefs, widths: next \}\)/);
  assert.match(source, /data=\{records\}/);
  assert.match(source, /virtual=\{\{ estimatedRowHeight: 65 \}\}/);
  // 手柄 affordance CSS 收编在唯一表格样式层 console-table.css
  assert.ok(styles.includes('.console-table th[data-resizable]'));
});

test('第三十四轮：资源页恢复默认列宽入口（连接中心同款，实现收进 useColumnPrefs）', () => {
  // 2026-12-07：列设置弹层收编为 ColumnSettingsPopover，两页共享恢复默认列宽出口
  assert.match(source, /resetColumnWidths, applyDensity: applyTableDensity, resetAll: resetTablePrefs \} = useColumnPrefs/);
  assert.doesNotMatch(source, /const resetColumnWidths = useCallback/);
  assert.match(source, /<ColumnSettingsPopover/);
  assert.match(source, /hasCustomWidths=\{Boolean\(tablePrefs\.widths && Object\.keys\(tablePrefs\.widths\)\.length\)\}/);
  assert.match(source, /onResetWidths=\{resetColumnWidths\}/);
  const colSettingsSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/table/ColumnSettingsPopover.tsx'),
    'utf8',
  ));
  assert.match(colSettingsSource, /恢复默认列宽/);
});

test('第三十八轮：资源页抽屉宽度恢复默认——双击手柄（连接中心同款）', () => {
  // 2026-12-07：详情抽屉收编为 ConsoleDrawer，左缘拖拽与双击复位由 ConsoleDrawer 统一挂载
  assert.match(source, /<ConsoleDrawer[\s\S]{0,160}storageKey="infra\.locator\.drawerWidth\.v1"/);
  const consoleDrawerSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/ConsoleDrawer.tsx'),
    'utf8',
  ));
  assert.match(consoleDrawerSource, /resizable=\{canResize \? \{ onResize, onResizeStart, onResizeEnd \} : false\}/);
});

test('多源弹层展示 SPI 来源约定并可复制契约骨架', () => {
  // 多源声明与 SourcesPage/Pipeline 共用 Query，失败时 sourceDescriptors 留空，单源自然降级。
  assert.match(source, /useSourcesCatalog\(active && Boolean\(sessionToken\) && !sessionExpired\)/);
  assert.match(source, /sourcesCatalogQuery\.data\.sources/);
  assert.match(source, /sourceDescriptorById/);
  // 摘要行：优先级/条目数/关键字模式与规则数；契约复制不带数据
  assert.match(source, /infra-source-filter-meta/);
  assert.match(source, /infra-source-filter-rule/);
  // 2026-11-20 title 小修：摘要行 CSS 单行省略，悬停 title 给全串（与显示同串，
  // 提取 ruleSummary 变量两侧共用，不另编说明）
  assert.match(source, /const ruleSummary = descriptor \? `P\$\{descriptor\.priority\}/, '摘要串未提取成 ruleSummary 变量');
  assert.match(source, /infra-source-filter-rule" title=\{ruleSummary\}/, '来源约定摘要缺 title 同串');
  assert.match(source, /descriptor\.contract/);
  assert.match(source, /复制来源约定（不含数据）/);
  assert.match(source, /SOURCE_KEYWORD_MODE_LABEL/);
  assert.ok(styles.includes('.infra-source-filter-copy:hover'));
});

test('位置卡同构折叠：结构相同的多环境位置只渲染一次，并在环境行给全（2026-11-13）', () => {
  // 跨环境部署时同一个表每个环境一张卡、只有环境/Region不同——十几张读十几遍。
  assert.match(source, /const locationShape = \(group: typeof allLocationGroups\[number\]\)/);
  assert.match(source, /provider: group\.representative\.providerType/);
  assert.match(source, /product: group\.representative\.productType/);
  // 元数据（Nacos 坐标含 dataId）不得入签名——按文本替换环境前缀并不可靠
  assert.match(source, /const twins = visibleShapeGroups\.get\(locationShape\(group\)\) \?\? \[group\]/);
  assert.match(source, /infra-location-twin-badge/);
  assert.match(source, /同构 ×\{twins\.length\}/);
  // 同构族只渲染一次（其余环境已并入头部徽标）
  assert.match(source, /\.filter\(\(group, index, list\) => list\.findIndex\(\(candidate\) => \(/);
  // 同构族里随环境变化的坐标值标记为「代表」
  assert.match(source, /label: collapsed \? '代表 Region' : 'Region'/);
  assert.match(source, /label: collapsed \? '代表实例' : '实例'/);
});

// ═══ R5/R7/R9 三件上量资源中心主表（2026-12-07 收编进唯一表格组件 ConsoleTable）═══

test('R25 筛选回声：条件数 + shown/total 行数（ES 法则 24）', () => {
  // 筛掉九成数据时必须一眼看出"看到的是子集"——chips 条带上补计数回声
  assert.match(source, /当前筛选 · \{activeChips\.length\} 项 · \{records\.length\}\/\{total\} 行/, '缺条件数+shown/total 回声');
  assert.match(source, /aria-label="当前筛选条件"/, '回声区语义标签丢失');
});

test('R5 表内查找：ConsoleTable + useTableSearch 接线吃 rowState，cellText=页面列文本器', () => {
  // 页面喂全页 records 与列文本器 findCellText 给 ConsoleTable（抽屉打开时让出 Ctrl+F）
  assert.match(source, /search=\{drawerOpen \? false : 'hotkey'\}/);
  assert.match(source, /findTextOf=\{findCellText\}/);
  assert.match(source, /rowKey="resourceKey"/);
  const findCellTextBlock = source.match(/const findCellText = useCallback\([\s\S]*?\n  \);/);
  assert.ok(findCellTextBlock, 'findCellText 回调缺失');
  assert.match(findCellTextBlock[0], /searchCols\s*\.map\(\(col\) => String\(searchGetText\(row, col\) \?\? ''\)\)/);
  assert.doesNotMatch(findCellTextBlock[0], /JSON\.stringify/);
  // 命中态渲染与窗外游标补偿收编进 ConsoleTable + console-table.css
  const consoleTableSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/table/ConsoleTable.tsx'),
    'utf8',
  ));
  assert.match(consoleTableSource, /searchState\.rowState\(row, fullIndex\)/);
  assert.match(consoleTableSource, /state === 'hit-current' \? 'find-hit-current' : state === 'hit' \? 'find-hit' : ''/);
  assert.match(consoleTableSource, /onCursorOutOfView: \(displayIndex\) => scrollToIndexRef\.current\(displayIndex\)/);
  assert.match(styles, /\.console-table \.ant-table-tbody > tr\.console-table-row\.find-hit \{/);
  assert.match(styles, /\.console-table \.ant-table-tbody > tr\.console-table-row\.find-hit-current \{/);
});

test('R5 表内查找：查找条走共用 TableSearchBar 挂表头工具条，Ctrl+F 捕获接管由 useTableSearch 承担', () => {
  const consoleTableSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/table/ConsoleTable.tsx'),
    'utf8',
  ));
  const tableSearchSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/table/useTableSearch.ts'),
    'utf8',
  ));
  assert.match(consoleTableSource, /<TableSearchBar/);
  assert.doesNotMatch(source, /aria-label="表内查找"/, '不得再有自绘查找条（共用条自带 aria）');
  assert.match(consoleTableSource, /onPrev=\{searchState\.onlyMatches \? undefined : searchState\.prev\}/);
  assert.match(consoleTableSource, /onNext=\{searchState\.onlyMatches \? undefined : searchState\.next\}/);
  assert.match(consoleTableSource, /onClose=\{searchState\.close\}/);
  assert.match(tableSearchSource, /document\.addEventListener\('keydown', onKeyDown, true\)/);
});

test('R7+R9：列头键盘——列宽柄 ←/→(Shift ±24)/Home 与服务端排序下推单口（ConsoleTable 统一承载）', () => {
  const consoleTableSource = stripComments(fs.readFileSync(
    path.resolve(here, '../src/components/table/ConsoleTable.tsx'),
    'utf8',
  ));
  // 列宽键盘调宽（←/→ ±8、Shift ±24、Home 复位）由 ConsoleTable 统一提供
  assert.match(consoleTableSource, /const step = event\.shiftKey \? 24 : 8;/);
  assert.match(consoleTableSource, /event\.key === 'Home'/);
  assert.match(consoleTableSource, /event\.key === 'ArrowLeft' \|\| event\.key === 'ArrowRight'/);
  assert.match(consoleTableSource, /firstSortDirection\(column\.sortKind\)/);
  // 资源页服务端排序单口接线：ConsoleTable sort={{ value, onChange }} → handleResourceSortChange
  assert.match(source, /sort=\{\{ value: resourceSortState, onChange: handleResourceSortChange \}\}/);
  assert.match(source, /const handleResourceSortChange = useCallback/);
  assert.match(source, /setQuery\(\(current\) => \(\{ \.\.\.current, sortBy, sortOrder: next\.direction, pageNum: 1 \}\)\)/);
  assert.match(cols, /key: 'instanceCount'[\s\S]{0,220}sortKind: 'number'/);
  assert.match(cols, /key: 'physicalResourceCount'[\s\S]{0,220}sortKind: 'number'/);
  assert.match(cols, /key: 'lastSeenAt'[\s\S]{0,220}sortKind: 'time'/);
});

test('R13 stale 判定三态：无结果 / 无成功快照 / 输入未变都不算，变了才算（2026-11-19）', () => {
  // CMP R13（对标 ES 控制台法则 24 useResultStale）：旧结果冒充新答案是排障误导源。
  // 三态守卫先于一切比较——无结果（屏上没东西可冒充新答案）与没记过成功快照
  // （首载失败/从未成功，无从对比）都直接判 false。
  assert.match(source, /export function isResultStale\(/);
  assert.match(source, /if \(!hasResults \|\| !lastQuery\) \{\s*return false;\s*\}/);
  // 输入未变不算：指纹相等时 !== 为 false；变了才算：同一表达式为 true——
  // 比较方向锁死「不等才 stale」。
  assert.match(source, /return staleQueryFingerprint\(lastQuery\) !== staleQueryFingerprint\(currentQuery\);/);
});

test('R13 stale 指纹口径：关键词+关键筛选，数组排序无关，翻页/排序不算新问题（2026-11-19）', () => {
  // 数组筛选排序后比较——[a,b] 与 [b,a] 是同一道筛选，不该报 stale。
  assert.match(source, /Array\.isArray\(value\) \? \[\.\.\.value\]\.sort\(\)\.join\(','\) : \(value \?\? ''\)/);
  // 指纹键 = 关键词/匹配模式/父路径/六类筛选（波9 W-F6 增位置健康）；翻页、页长、排序
  // 是同一问题的分页取数，进了指纹会让翻页误报 stale。
  assert.match(source, /'keyword', 'matchMode', 'parentPath', 'environments', 'productTypes',\s*'resourceTypes', 'structureStatuses', 'locationHealth', 'sourceIds',/);
  assert.doesNotMatch(source, /STALE_QUERY_KEYS[^;]*pageNum/);
});

test('R13 快照语义：成功回调记录查询快照，失败不记（2026-11-19）', () => {
  // 快照唯一写点在成功分支（setRecords/setTotal 旁）——失败不清场时旧快照保留，
  // 才能判出「屏上结果 ≠ 当前输入」；EXACT 回退/页码越界两个提前 return 同样不记。
  // 2026-11-21 波8 B3：setTotal 与快照之间新增 keyset 锚推进（advanceKeysetAnchor）
  // ——同为「成功才写」的页内状态，语义不变，断言窗口相应放宽。
  assert.match(source, /setRecords\(result\.records \|\| \[\]\);\s*setTotal\(result\.total \|\| 0\);[\s\S]{0,400}?setLastExecutedQuery\(nextQuery\);/);
  assert.equal((source.match(/setLastExecutedQuery\(nextQuery\)/g) ?? []).length, 1);
});

test('R13 页面接线：stale 提示条在表格上方，黄色警示令牌 + 一键「用当前条件检索」（2026-11-19）', () => {
  // 判定接线：当前 query 对照成功快照；在途（loading）不提示——结果马上要换，闪现是噪音。
  assert.match(source, /!loading && isResultStale\(lastExecutedQuery, query, records\.length > 0\)/);
  // 提示条文本在场：明说「结果对应上一次检索条件」，不给旧数据冒充当前答案的机会。
  assert.match(source, /结果对应上一次检索条件，不是当前输入/);
  // 一键按钮走既有检索路径（loadResources(query)，与失败横幅「重试」同款），不是新通道。
  assert.match(source, /<Button[^>]*onClick=\{\(\) => void loadResources\(query\)\}[^>]*>\s*用当前条件检索\s*<\/Button>/);
  // 2026-11-24（UAT 横幅过载）：目录失败时该条被错误条代表，不再叠加；
  // 单独出现时收成一行字幕（class 标记 + 警示色只给图标），不再是整条黄底横幅。
  assert.match(source, /\{!listErrorBanner && resultStale \? \(/);
  assert.match(source, /className="infra-resource-stale-hint"/);
  assert.doesNotMatch(source, /border: '1px solid var\(--qh-warning\)'/);
});

test('资源类型/产品列走分类档 tone（2026-11-19 刀1）：resourceTypeTone 本域、productFamilyTone 跨页同源', () => {
  // 身份字段（资源类型/产品）从纯文字升为 SemanticTag：资源类型色相由本域
  // resourceTypeTone 决定；产品色相必须消费连接侧的 productFamilyTone——同一
  // hash 口径保证「同产品在连接中心与资源中心恒同色」，两处各写一份映射就会漂移。
  assert.match(
    cols,
    /<SemanticTag tone=\{resourceTypeTone\(record\.resourceType\)\}[^>]*>\s*\{resourceTypeLabel\(record\.resourceType\)\}/,
    '资源类型列必须以 resourceTypeTone(record.resourceType) 为 tone——字面量锚点',
  );
  assert.match(
    cols,
    /import \{ productFamilyTone \} from '\.\.\/connections\/connectionPagePresentation';/,
    '产品列色必须从连接侧单源导入 productFamilyTone（跨页同色的口径保证）',
  );
  // 旧形态（裸 span 直包高亮组件的纯文字身份字段）不得回潮
  assert.doesNotMatch(
    cols,
    /<span className="infra-resource-kind"><HighlightText/,
    '资源类型/产品列退回纯文字——分类色接线被拆除',
  );
  // 环境列是语义档（生产红线琥珀），与分类档正交：EnvTag 口径零触碰
  assert.match(cols, /<EnvTag key=\{value\} environment=\{value\} \/>/);
});
// ═══ 2026-11-21 波7 K5（聚合识别三件套）：新入口/新抽屉并列追加 ═══
// 行为细节（桶归一/pivot/tone/契约锁）在 resourceDistribution.test.ts；此处锁页面
// 集成面：入口可见、抽屉挂载、懒加载、以及最关键的——URL 参数族与主表列零改动。

test('K5 聚合识别两入口挂载且抽屉懒加载，URL 参数族零扩键（跨页跳转契约不动）', () => {
  // 工具栏两入口（目录级视图，不随当前筛选）
  assert.match(source, />\s*分布\s*<\/Button>/);
  assert.match(source, />\s*跨源与孤儿\s*<\/Button>/);
  // 两抽屉挂在 RefreshSourceDrawer 旁（详情抽屉之外的第二层抽屉群）
  assert.match(source, /<InstanceTypeMatrixDrawer/);
  assert.match(source, /<AdoptionAuditDrawer/);
  // 懒加载：抽屉打开才发请求，失败置 null（抽屉内诚实空态，不打全局横幅）
  assert.match(source, /if \(!matrixOpen\) return;/);
  assert.match(source, /if \(!auditOpen\) return;/);
  // URL 参数族是 usePageUrlParamSync 契约（键集漂移由 usePageUrlParamSync.test.ts 钉住）：
  // 新入口不得私扩键——本用例锁 LOCATOR_URL_KEYS 键数（2026-11-21 波9 W-F6 有意识
  // 增 health 键：位置健康筛选的 URL 分享/回导航往返，12→13）
  const urlKeys = source.match(/const LOCATOR_URL_KEYS = \[([\s\S]*?)\];/);
  assert.ok(urlKeys, 'LOCATOR_URL_KEYS should exist');
  const keys = urlKeys[1].match(/'([a-z]+)'/g) ?? [];
  assert.equal(keys.length, 13, `URL 参数族键数漂移：期望 13，实际 ${keys.length}`);
});

test('K5 环境列漏斗升级随迁：environmentCounts 在场切全量口径，缺席维持当前页（诚实降级）', () => {
  // 判据=「有全量则全量+标注，否则当前页」——依赖后端 catalog-stats.environmentCounts
  // 字段（K4 子波3）；旧后端缺席（undefined/null）时环境列回退当前页聚合并标注，
  // 面板口径徽标由 ColumnFunnel 的 scope 标注承载（全量口径 · catalog-stats）
  assert.match(source, /const environmentRows = catalogStats\?\.environmentCounts\?\.length/);
  assert.match(source, /scope: 'catalog-stats' as const \}/);
  assert.match(source, /scope: 'current-page' as const \}/);
});

// ──── 2026-11-22 V21：资源 owner/备注 + suggest 结构化收窄（页面集成面） ────

test('suggest requests carry the active list filters, absent filters stay byte-compatible', () => {
  // 2026-11-22 suggest 结构化收窄：建议请求带上当前过滤态（与列表所见同构——
  // 用户筛了 prod 不该在建议里看到 dev 的名字）；两维全空传 undefined（api 层
  // 不追加参数，与旧请求逐字一致，向后兼容由 SearchBox 侧 ref 取最新 fetcher
  // 的机制承接，防抖链不因过滤变化重置）。
  const fetcher = source.match(/const fetchSuggestions = useCallback\(async \([\s\S]*?\n  \}, \[[^\]]*\]\);/);
  assert.ok(fetcher, 'fetchSuggestions should exist');
  assert.match(fetcher[0], /environments: query\.environments\?\.length \? query\.environments : undefined/);
  assert.match(fetcher[0], /productTypes: query\.productTypes\?\.length \? query\.productTypes : undefined/);
  assert.match(fetcher[0], /fetchResourceSuggestions\(keyword, signal, \{/);
  // 依赖显式进 useCallback（漏依赖=过滤变了建议还按旧过滤收窄）
  assert.match(fetcher[0], /\}, \[query\.environments, query\.productTypes\]\);/);
});

test('detail panels host the owner/note section with permission-gated inline editing (V21)', () => {
  // 分节数据来自 detail VO（与 provider 实时分节解耦）；编辑入口由 config 写权
  // 门控（后端 view+config 双权，前端只是不提供入口）；保存成功重拉 detail
  // （owner/note 随 detail 重新下发，分节与主表「负责人」列同源同步）。
  assert.match(source, /resourceNote=\{\{/);
  assert.match(source, /ownerName: detail\.ownerName \?\? null/);
  assert.match(source, /note: detail\.note \?\? null/);
  assert.match(source, /canEditNote=\{hasConfigPermission\}/);
  assert.match(source, /onNoteSaved=\{\(\) => \{ void loadDetail\(detail\.resource\.resourceKey\); \}\}/);
});

// ── 波14 W-A7（资源中心域四小刀）源码契约 ──────────────────────────────────

test('structure columns table uses single canonical ConsoleTable with pinned search and unified pagination', () => {
  // 2026-12-07：字段结构统一收编为单一 ConsoleTable（resources|columns），移除嵌套 scroll.y 双滚陷阱，接入真分页
  assert.match(source, /tableId="resources\|columns"/, '字段结构表应使用统一 ConsoleTable（resources|columns）');
  assert.match(source, /search="pinned"/, '字段结构表应常驻查找条');
  assert.match(source, /tableId="resources\|columns"[\s\S]{0,420}?pagination=\{\{ pageSize: 20, pageSizeOptions: \[20, 50, 100\], showSizeChanger: true, visibility: 'overflow' \}\}/, '字段结构表应使用统一 ConsoleTable 分页');
  assert.doesNotMatch(source, /scroll=\{\{ y: 360 \}\}/, '字段结构表不得残留嵌套 scroll={{ y: 360 }} 双滚陷阱');
});

test('variant B selector matches variant A search affordance (W-A7 任务5)', () => {
  // A 侧（当前变体）有 showSearch（变体多时定位），B 侧（对比变体）此前没有——
  // 两把选择器同一交互语言，不许一个能搜一个不能
  const bSelector = source.match(/<Select[\s\S]{0,600}?aria-label="对比变体（B 侧）"[\s\S]{0,700}?\/>/);
  assert.ok(bSelector, 'B 侧变体选择器不存在');
  assert.match(bSelector[0], /showSearch/, 'B 侧缺 showSearch');
  assert.match(bSelector[0], /optionFilterProp="label"/, 'B 侧缺 optionFilterProp="label"');
});

test('credential failure rows carry per-span titles with a composed fallback (W-A7 任务6)', () => {
  // 三个截断 span 此前共享 li 的 retryHint 独占 title——悬停错位。现改为
  // per-span title=自身全文 + li 空白位合成「reason——重试提示」
  assert.match(source, /className="infra-credential-failure-reason" title=\{row\.reason\}/, 'reason span 缺自身全文 title');
  assert.match(source, /className="infra-credential-failure-hint" title=\{row\.retryHint\}/, 'hint span 缺自身全文 title');
  assert.match(source, /title=\{`\$\{row\.reason\}——\$\{row\.retryHint\}`\}/, 'li 缺合成兜底 title');
});

test('command palette exposes refresh-sources behind the refresh permission gate (W-A7 任务9)', () => {
  // 空态命令面补「刷新来源」：与工具栏 PermissionButton 同一道 REFRESH_PERMISSION
  // 闸（palette 命令是纯数据，门控在注入侧），无权限不注入死命令
  assert.match(source, /const hasRefreshPermission = useAuthStore\(\(state\) => state\.hasPermission\(REFRESH_PERMISSION\)\)/, '缺刷新权限 selector');
  assert.match(source, /hasRefreshPermission[\s\S]{0,200}?kind: 'rl-refresh-sources'/, '刷新命令未挂权限门控');
  assert.match(source, /command\.kind === 'rl-refresh-sources'[\s\S]{0,120}?void startResourceRefresh\(\)/, '刷新命令未接 startResourceRefresh');
});

test('metadata values render typed via metadataValueKind with the coordinate copy tier intact (W-A7 任务8)', () => {
  // 已知键按值语义分档（number/datetime/identifier），判型单源 resourceLocatorView；
  // namespace/nacosCoordinate 仍是 <code>+一键复制档（machineCopy 先判），不进类型档
  assert.match(source, /data-kind=\{metadataValueKind\(row\.key\)\}/, '元数据值未按类型档渲染');
  assert.match(source, /row\.key === 'namespace'/, '坐标档判据未走原始 key');
  assert.match(source, /row\.key === 'nacosCoordinate'/, '坐标档判据未走原始 key');
});

// ── 2026-11-22 波14 W-F11 任务2：资源详情「首次发现」与「最近发现」成对 ──

test('detail firstSeenAt renders as RelativeTime next to lastSeenAt, absent fields drop the row (W-F11 任务2)', () => {
  // 2026-12-07：收编进 KeyValueList items 条件展开——缺席（undefined/null）整项省略，不落 '-' 占位
  assert.match(
    source,
    /\.\.\.\(detail\.resource\.firstSeenAt\s*\?\s*\[\{ key: 'firstSeen', label: '首次发现', value: <RelativeTime value=\{detail\.resource\.firstSeenAt\} \/> \}\]\s*:\s*\[\]\)/,
    '首次发现项必须受外层 firstSeenAt 门控并走 RelativeTime',
  );
  // 相邻成对：首次发现紧跟「最近发现」之后
  const pair = source.indexOf("label: '最近发现'");
  const first = source.indexOf("label: '首次发现'");
  assert.ok(pair >= 0 && first > pair, '「首次发现」不在「最近发现」之后（成对展示被打散）');
  // 表格不加「首次发现」列（列已密，排序/紧凑键/列宽偏好面都要跟着动）
  assert.doesNotMatch(cols, /firstSeenAt/, '资源表出现了 firstSeenAt 列——本批裁决不加列');
});
