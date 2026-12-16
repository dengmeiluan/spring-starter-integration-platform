// resourceViewTests：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import { resourceLocatorImplementationRawSource } from './helpers/resourceLocatorSource.ts';
import test from 'node:test';
import { pageFromParams, pageToParams } from '../src/hooks/useServerPagination.ts';
import { DEFAULT_PAGE_SIZE, MATCH_MODE_OPTIONS, STRUCTURE_FILTER_OPTIONS, LOCATION_HEALTH_FILTER_OPTIONS, locatorReturnPath, parseLocatorQuery, serializeLocatorQuery } from '../src/features/resource-locator/resourceLocatorView.ts';
import { envBadges, middleTruncate, shardBadge, truncateAroundKeyword } from '../src/features/resource-locator/resourceNameView.ts';
import { alertType, consolePageType, displayValue, panelAgeText } from '../src/features/resource-locator/resourcePagePresentation.ts';
import { resourcePaletteGroups, resourceSuggestToFacets } from '../src/features/resource-locator/resourcePaletteView.ts';
import { SUGGEST_DIMENSION_TO_FIELD, filterChipItemsOf, removeFilterChip, suggestMenuItems, toggleFilterChip } from '../src/features/connections/filterChipsView.ts';
import { RESOURCE_DEFAULT_COLUMNS, RESOURCE_TABLE_PREFS_STORAGE_KEY, mergeResourceTablePrefs, widthOf } from '../src/features/resource-locator/resourceTablePrefs.ts';
import { normalizeSavedViewName, queryFromSavedView, savedViewItems } from '../src/features/connections/savedViewsView.ts';
import { scanCoverageSummary, scanCoverageBadge, credentialFailureRows } from '../src/features/resource-locator/scanCoverageView.ts';
import { decorateLocationHealth, unhealthyAliasCount, type LocationHealthSource } from '../src/features/resource-locator/locationHealthView.ts';
import { buildConnectionFamilySegmentOptions } from '../src/pages/familySegmentOptions.ts';
import type { ConnectionFamilyBaseline } from '../src/pages/familySegmentOptions.ts';
import type { InfrastructureConnectionQuery, InfrastructureSuggestVO } from '../src/api/infrastructure.ts';
import { chipsOfQuery, chipsOfSearch, chipsOfTokens, hasActiveChips, queryOfChips, searchOfChips, tokensOfChips, withToggledChipValue, withoutChipValue } from '../src/search/filterState.ts';
import { readFileSync } from 'node:fs';
import { normalizeStructureView, structurePreviewItems } from '../src/pages/resourceStructurePreview.ts';
import { stripComments } from './helpers/sourceText.ts';

// ── 原 resourceLocatorUrlState.test.ts ────────────────────────────
{
function parse(search: string) {
  return parseLocatorQuery(new URLSearchParams(search));
}

test('parses empty search params to the default query', () => {
  assert.deepEqual(parse(''), { pageNum: 1, pageSize: DEFAULT_PAGE_SIZE });
});

test('parses keyword and match mode together', () => {
  assert.deepEqual(parse('?q=sys_user&mode=EXACT'), {
    keyword: 'sys_user',
    matchMode: 'EXACT',
    pageNum: 1,
    pageSize: DEFAULT_PAGE_SIZE,
  });
});

test('parentPath round-trips through url state as parent param (1.0.14)', () => {
  // 「同库全部表」筛选跳转的 URL 表达：刷新/分享后筛选不丢
  assert.deepEqual(parse('?parent=qa_bond&type=TABLE'), {
    parentPath: 'qa_bond',
    resourceTypes: ['TABLE'],
    pageNum: 1,
    pageSize: DEFAULT_PAGE_SIZE,
  });
  const search = serializeLocatorQuery({
    parentPath: 'qa_bond', resourceTypes: ['TABLE'], pageNum: 1, pageSize: DEFAULT_PAGE_SIZE,
  }).toString();
  assert.ok(search.includes('parent=qa_bond'));
  assert.ok(search.includes('type=TABLE'));
  // 未设置 parentPath 时不出参数
  assert.ok(!serializeLocatorQuery({ pageNum: 1, pageSize: DEFAULT_PAGE_SIZE }).toString().includes('parent='));
});

test('falls back to contains for an unknown match mode', () => {
  assert.equal(parse('?q=sys_user&mode=DROP+TABLE').matchMode, 'CONTAINS');
  assert.equal(parse('?q=sys_user&mode=contains').matchMode, 'CONTAINS');
});

test('drops the match mode when there is no keyword to match', () => {
  assert.deepEqual(parse('?mode=EXACT'), { pageNum: 1, pageSize: DEFAULT_PAGE_SIZE });
});

test('drops unknown structure statuses and keeps the whitelisted ones', () => {
  assert.deepEqual(
    parse('?structure=STRUCTURE_DRIFT,NOPE').structureStatuses,
    ['STRUCTURE_DRIFT'],
  );
  assert.equal(parse('?structure=NOPE').structureStatuses, undefined);
});

test('caps list parameters at ten values and removes duplicates', () => {
  // 2026-08-31 URL 白名单：env/product/type 非法值静默剥除（与 structure 同款）——
  // 旧书签 env=prd、手改链接不再直发后端吃 400 泛化错误
  const environments = parse('?env=' + Array.from(
    { length: 14 }, (_, index) => 'env' + index,
  ).join(',')).environments;

  assert.equal(environments, undefined);
  assert.deepEqual(parse('?env=uat,+uat+,qa,').environments, ['uat', 'qa']);
  // prd 是连接侧真实历史别名（跳转层已规范化为 prod）；URL 直达的 prd 剥除、
  // 合法值保留，与后端 requireEnvironments 白名单（dev|qa|uat|prod）对齐
  assert.deepEqual(parse('?env=prd,qa').environments, ['qa']);
  assert.deepEqual(parse('?env=prod,qa').environments, ['prod', 'qa']);
  assert.deepEqual(parse('?type=TABLE,TOPIC').resourceTypes, ['TABLE', 'TOPIC']);
  assert.equal(parse('?type=CLUSTER').resourceTypes, undefined);
  assert.deepEqual(parse('?product=MYSQL,KAFKA').productTypes, ['MYSQL', 'KAFKA']);
  assert.equal(parse('?product=NACOS').productTypes, undefined);
});

test('clamps invalid pagination back to the defaults', () => {
  assert.deepEqual(parse('?page=0&size=99999'), {
    pageNum: 1,
    pageSize: DEFAULT_PAGE_SIZE,
  });
  assert.deepEqual(parse('?page=-3&size=abc'), {
    pageNum: 1,
    pageSize: DEFAULT_PAGE_SIZE,
  });
  assert.deepEqual(parse('?page=7&size=50'), { pageNum: 7, pageSize: 50 });
});

test('page parsing converges to pageFromParams with the locator ceiling (Task 14)', () => {
  // 收敛：parseLocatorQuery 不再自持 parsePageNum，page 解析唯一入口 pageFromParams
  // （与连接中心同源，防双轨语义漂移）；10000 上限（MAX_PAGE_NUM）经 maxPage 传入，
  // URL 手改越界页码回第 1 页的既有防线保留。
  const cases = ['', '?page=1', '?page=7', '?page=0', '?page=-3', '?page=abc', '?page=2.7', '?page=10000', '?page=10001'];
  for (const search of cases) {
    const params = new URLSearchParams(search);
    assert.equal(
      parseLocatorQuery(params).pageNum,
      pageFromParams(params, 10000),
      `page parsing should follow pageFromParams for '${search}'`,
    );
  }
  // parseInt 语义钉子：非整数页码取整（2.7 → 2），不再按「非整数回 1」的旧私有规则
  assert.equal(parse('?page=2.7').pageNum, 2);
  assert.equal(parse('?page=10001').pageNum, 1);
});

test('page serialization converges to pageToParams (duality with parsing)', () => {
  // 收敛：serializeLocatorQuery 的 page 写回统一走 pageToParams——>1 落参、<=1 不落参，
  // 与 parseLocatorQuery 的 pageFromParams 解析互为对偶（写 1 与不写解析同回第 1 页，首页 URL 干净）。
  assert.equal(
    serializeLocatorQuery({ keyword: 'sys_user', pageNum: 3, pageSize: DEFAULT_PAGE_SIZE }).get('page'),
    '3',
  );
  assert.equal(serializeLocatorQuery({ pageNum: 1, pageSize: DEFAULT_PAGE_SIZE }).get('page'), null);
  assert.equal(serializeLocatorQuery({ pageNum: 0, pageSize: DEFAULT_PAGE_SIZE }).get('page'), null);
  // 对偶回环：写回后再解析回原页码
  assert.equal(
    parseLocatorQuery(serializeLocatorQuery({ pageNum: 5, pageSize: DEFAULT_PAGE_SIZE })).pageNum,
    5,
  );
  const bareParams = new URLSearchParams('q=sys_user&page=9');
  pageToParams(bareParams, 1);
  assert.equal(bareParams.get('page'), null);
});

test('serializes only non-default values', () => {
  assert.equal(
    serializeLocatorQuery({ pageNum: 1, pageSize: DEFAULT_PAGE_SIZE }).toString(),
    '',
  );
  assert.equal(
    serializeLocatorQuery({
      keyword: 'sys_user', matchMode: 'CONTAINS', pageNum: 1, pageSize: DEFAULT_PAGE_SIZE,
    }).toString(),
    'q=sys_user',
  );
});

test('round trips a fully populated query', () => {
  const query = {
    keyword: 'sys_user',
    matchMode: 'EXACT' as const,
    environments: ['uat', 'qa'],
    productTypes: ['MYSQL' as const],
    resourceTypes: ['TABLE' as const],
    structureStatuses: ['STRUCTURE_DRIFT' as const],
    pageNum: 3,
    pageSize: 50,
  };

  assert.deepEqual(parseLocatorQuery(serializeLocatorQuery(query)), query);
});

test('locatorReturnPath carries full query so back-navigation restores search state', () => {
  const pathValue = locatorReturnPath({
    pageNum: 1, pageSize: DEFAULT_PAGE_SIZE,
    keyword: 'mysql 测试', matchMode: 'PREFIX',
    environments: ['prod'], productTypes: ['MYSQL'],
    resourceTypes: ['TABLE'],
    structureStatuses: ['STRUCTURE_DRIFT'],
  });
  assert.ok(pathValue.startsWith('/infrastructure/resource-locator?'));
  const restored = parseLocatorQuery(
    new URLSearchParams(pathValue.slice(pathValue.indexOf('?') + 1)),
  );
  assert.equal(restored.keyword, 'mysql 测试');
  assert.equal(restored.matchMode, 'PREFIX');
  assert.deepEqual(restored.environments, ['prod']);
  assert.deepEqual(restored.structureStatuses, ['STRUCTURE_DRIFT']);
});

test('sourceIds round-trip through the source param (multi-source SPI)', () => {
  assert.deepEqual(parse('?source=edge-catalog'), {
    sourceIds: ['edge-catalog'],
    pageNum: 1,
    pageSize: DEFAULT_PAGE_SIZE,
  });
  assert.deepEqual(parse('?source=bad%20id,edge-catalog').sourceIds, ['edge-catalog']);
  const serialized = serializeLocatorQuery({
    ...parse(''),
    sourceIds: ['edge-catalog', 'platform-catalog'],
  }).toString();
  assert.deepEqual(parse(serialized).sourceIds, ['edge-catalog', 'platform-catalog']);
});

test('locatorReturnPath stays bare when nothing to restore', () => {
  assert.equal(
    locatorReturnPath({ pageNum: 1, pageSize: DEFAULT_PAGE_SIZE }),
    '/infrastructure/resource-locator',
  );
});

test('the parser whitelists exactly the values offered by the filter controls', () => {
  assert.deepEqual(
    parse('?structure=' + STRUCTURE_FILTER_OPTIONS.map((option) => option.value).join(','))
      .structureStatuses,
    STRUCTURE_FILTER_OPTIONS.map((option) => option.value),
  );
  MATCH_MODE_OPTIONS.forEach((option) => {
    assert.equal(parse('?q=x&mode=' + option.value).matchMode, option.value);
  });
});

test('locationHealth 四态经 health 参数往返（波9 W-F6：URL 分享/回导航不丢）', () => {
  // 白名单只认 CHECK 同源大写四态——小写/拼错静默剥除，不直发后端吃 400
  assert.deepEqual(parse('?health=HEALTHY,NOPE').locationHealth, ['HEALTHY']);
  assert.equal(parse('?health=healthy').locationHealth, undefined);
  assert.equal(parse('?health=').locationHealth, undefined);
  // 全四态 round-trip：序列化再解析回原值（URLSearchParams 会把逗号编码为 %2C，
  // 断言走对偶解析而非裸子串——sourceIds round-trip 同款口径）
  const allStates = LOCATION_HEALTH_FILTER_OPTIONS.map((option) => option.value);
  const serialized = serializeLocatorQuery({
    ...parse(''),
    locationHealth: allStates,
  }).toString();
  assert.ok(serialized.includes('health='));
  assert.deepEqual(parse(serialized).locationHealth, allStates);
  // 未设置时不落参数（默认 URL 干净）
  assert.ok(!serializeLocatorQuery({ pageNum: 1, pageSize: DEFAULT_PAGE_SIZE }).toString().includes('health='));
});

test('全产品类型 12 值 URL 往返不丢（审计#8 收口：产品全选需越旧上限 10）', () => {
  const allProducts = [
    'MYSQL', 'POLARDB_MYSQL', 'POSTGRESQL', 'POLARDB_POSTGRESQL', 'RDS', 'POLARDB',
    'KAFKA', 'ROCKETMQ', 'RABBITMQ', 'ELASTICSEARCH', 'REDIS', 'MILVUS',
  ];
  const serialized = serializeLocatorQuery({ ...parse(''), productTypes: allProducts });
  const roundTripped = parse(serialized).productTypes;
  assert.deepEqual(roundTripped, allProducts);
});
}

// ── 原 resourceNameView.test.ts ────────────────────────────
{
test('middleTruncate keeps short names intact', () => {
  assert.equal(middleTruncate('mysql_cdc_config', 28), 'mysql_cdc_config');
  assert.equal(middleTruncate('', 28), '');
});

test('middleTruncate preserves head and tail for long names', () => {
  const name = 'datasync_plus_client_binlog_position-mysql-soft-delete';
  const out = middleTruncate(name, 28);
  assert.equal(out.length, 28);
  assert.ok(out.startsWith('datasync_plus'));
  assert.ok(out.endsWith('soft-delete'));
  assert.ok(out.includes('…'));
});

test('truncateAroundKeyword keeps the keyword visible near the head', () => {
  const name = 'trade_query_order_detail_20260806_wide_table';
  const segs = truncateAroundKeyword(name, 'trade', 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.startsWith('trade'));
  assert.ok(text.endsWith('…'));
  assert.deepEqual(segs[0], { text: 'trade', matched: true });
});

test('truncateAroundKeyword centers a mid-name keyword with ellipses both sides', () => {
  const name = 'prefix_padding_before_binlog_position_and_long_tail_padding';
  const segs = truncateAroundKeyword(name, 'binlog', 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.startsWith('…'));
  assert.ok(text.endsWith('…'));
  assert.ok(text.includes('binlog'));
  assert.ok(segs.some((s) => s.matched && s.text === 'binlog'));
});

test('truncateAroundKeyword keeps the keyword visible near the tail', () => {
  const name = 'datasync_plus_client_binlog_position-mysql-soft-delete';
  const segs = truncateAroundKeyword(name, 'soft-delete', 28);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.startsWith('…'));
  assert.ok(text.endsWith('soft-delete'));
});

test('truncateAroundKeyword falls back to middle truncation without keyword', () => {
  const name = 'datasync_plus_client_binlog_position-mysql';
  const segs = truncateAroundKeyword(name, null, 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.includes('…'));
  assert.ok(segs.every((s) => !s.matched));
});

test('truncateAroundKeyword highlight is case-insensitive', () => {
  const segs = truncateAroundKeyword('MySQL_CDC_Config', 'mysql', 28);
  assert.deepEqual(segs[0], { text: 'MySQL', matched: true });
});

test('truncateAroundKeyword keeps a long keyword fully visible and highlighted', () => {
  const name = 'aaaaaaaaa' + 'binlog_position' + 'bbbbbbbbbb';
  const segs = truncateAroundKeyword(name, 'binlog_position', 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.includes('binlog_position'));
  assert.ok(segs.some((s) => s.matched && s.text === 'binlog_position'));
});

test('shardBadge maps sharding patterns to Chinese badges', () => {
  assert.deepEqual(shardBadge(['MONTH'], 12), { label: '按月 ×12', tone: 'warning' });
  assert.deepEqual(shardBadge(['DAY'], 30), { label: '按日 ×30', tone: 'warning' });
  assert.deepEqual(shardBadge(['NUMERIC_SLOT'], 16), { label: '哈希槽 ×16', tone: 'warning' });
  assert.deepEqual(shardBadge(['PHYSICAL_ONLY'], 4), { label: '×4 物理分片', tone: 'default' });
  assert.equal(shardBadge([], 1), null);
  assert.equal(shardBadge(null, null), null);
});

test('shardBadge supports the PARTITION pattern (pg_partman)', () => {
  assert.deepEqual(shardBadge(['PARTITION'], 27), { label: '分区 ×27', tone: 'warning' });
  assert.deepEqual(shardBadge(['PARTITION'], 1), { label: '分区 ×1', tone: 'default' });
  // 多形态取首个的既有语义不回归：PHYSICAL_ONLY 在前时仍走物理分片分支。
  assert.deepEqual(shardBadge(['PHYSICAL_ONLY', 'PARTITION'], 4), { label: '×4 物理分片', tone: 'default' });
});

test('envBadges dedupes, lowercases and orders prod > uat > qa > dev', () => {
  assert.deepEqual(envBadges(['qa', 'QA', 'uat']), ['uat', 'qa']);
  assert.deepEqual(envBadges(['dev', 'prod']), ['prod', 'dev']);
  assert.deepEqual(envBadges([]), []);
});
}

// ── 原 resourcePagePresentation.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

test('displayValue renders the unified em-dash for null/undefined/empty and String otherwise', () => {
  // 2026-11-27：全站「无值」统一为 —（此前资源侧 '-'、抽屉 '—' 两套字形）。
  assert.equal(displayValue(null), '—');
  assert.equal(displayValue(undefined), '—');
  assert.equal(displayValue(''), '—');
  assert.equal(displayValue(0), '0');
  assert.equal(displayValue('x'), 'x');
});

test('consolePageType maps streaming/index types to themselves, others to INSTANCE', () => {
  for (const type of ['TOPIC', 'CONSUMER_GROUP', 'INDEX', 'ALIAS', 'DATA_STREAM']) {
    assert.equal(consolePageType(type as never), type);
  }
  assert.equal(consolePageType('DATABASE' as never), 'INSTANCE');
  assert.equal(consolePageType('TABLE' as never), 'INSTANCE');
});

test('alertType collapses forbidden/error to error, everything else to warning', () => {
  assert.equal(alertType('forbidden'), 'error');
  assert.equal(alertType('error'), 'error');
  assert.equal(alertType('warning'), 'warning');
});

test('panelAgeText never shows four-digit seconds — minutes/hours/days as it ages', () => {
  assert.equal(panelAgeText(null), null);
  assert.equal(panelAgeText(5), '5 秒前生成');
  assert.equal(panelAgeText(59), '59 秒前生成');
  assert.equal(panelAgeText(90), '2 分钟前生成');
  assert.equal(panelAgeText(3600), '1 小时前生成');
  assert.equal(panelAgeText(23611), '7 小时前生成');
  assert.equal(panelAgeText(172800), '2 天前生成');
});
}

// ── 原 resourcePaletteView.test.ts ────────────────────────────
{
test('maps resource search records into one RESOURCE palette group', () => {
  const groups = resourcePaletteGroups([
    {
      resourceKey: 'MYSQL|qa|bond_info',
      resourceName: 'bond_info',
      logicalResourceName: 'bond_info',
      productType: 'MYSQL',
      resourceType: 'TABLE',
      environments: ['qa', 'prod'],
      instanceCount: 2,
      physicalResourceCount: 8,
      structureVariantCount: 1,
      structureStatus: 'CONSISTENT',
      shardPatterns: [],
      databaseCount: 2,
      parentPaths: ['qa_dwd'],
      catalogStatus: 'ACTIVE',
      lastSeenAt: null,
    },
  ] as never);
  assert.equal(groups.length, 1);
  assert.equal(groups[0].objectType, 'RESOURCE');
  assert.equal(groups[0].label, '资源');
  assert.equal(groups[0].items[0].objectKey, 'MYSQL|qa|bond_info');
  assert.equal(groups[0].items[0].title, 'bond_info');
  // 副标题给定位线索：环境 + 产品；分片数走千分位由调用方 label 函数处理
  assert.match(groups[0].items[0].subtitle || '', /qa/);
  assert.equal(groups[0].items[0].environment, 'qa');
  assert.equal(groups[0].items[0].productType, 'MYSQL');
});

test('副标题里的产品枚举走 label 函数，机器上下文字段保留原始枚举', () => {
  const groups = resourcePaletteGroups([
    {
      resourceKey: 'POLARDB_MYSQL|prod|t',
      resourceName: 't',
      productType: 'POLARDB_MYSQL',
      environments: ['prod'],
    },
  ] as never);
  assert.equal(groups[0].items[0].subtitle, 'prod · PolarDB MySQL');
  assert.equal(groups[0].items[0].productType, 'POLARDB_MYSQL', '导航上下文不许被中文化');
});

test('drops records without a resourceKey so the palette never emits a dead outlet', () => {
  const groups = resourcePaletteGroups([
    { resourceKey: '', resourceName: 'x', environments: [], productType: 'MYSQL' },
  ] as never);
  assert.equal(groups.length, 0);
});

test('returns no group for empty or nullish input', () => {
  assert.deepEqual(resourcePaletteGroups([]), []);
  assert.deepEqual(resourcePaletteGroups(null), []);
});

test('无环境无产品的记录仍可定位，副标题为 null 而非空串', () => {
  const groups = resourcePaletteGroups([
    { resourceKey: 'k', resourceName: 'n', environments: [] },
  ] as never);
  assert.equal(groups[0].items[0].subtitle, null);
  assert.equal(groups[0].items[0].environment, null);
  assert.equal(groups[0].items[0].productType, null);
});

test('converts resource suggestions into keyword facets only', () => {
  const facets = resourceSuggestToFacets([
    { resourceName: 'bond_info', resourceType: 'TABLE', memberCount: 8 },
  ]);
  assert.equal(facets.length, 1);
  assert.equal(facets[0].value, 'bond_info');
  assert.deepEqual(resourceSuggestToFacets(null), []);
});

test('facet 只回填关键词：不含任何可定位的对象键', () => {
  const [facet] = resourceSuggestToFacets([
    { resourceName: 'bond_info', resourceType: 'TABLE', memberCount: 8 },
  ]);
  assert.equal(facet.dimension, 'keyword');
  assert.equal(facet.dimensionLabel, '资源名');
  // 资源类型枚举不出裸码；成员数走 count 字段由渲染层呈现
  assert.equal(facet.label, 'bond_info（表）');
  assert.equal(facet.count, 8);
  assert.equal(facet.share, 0, 'suggest 不回占比，0 表示不可考');
  assert.ok(!Object.prototype.hasOwnProperty.call(facet, 'resourceKey'));
  assert.ok(!Object.prototype.hasOwnProperty.call(facet, 'objectKey'));
});

test('无名建议项丢弃：空关键词回填不出任何东西', () => {
  assert.deepEqual(
    resourceSuggestToFacets([{ resourceName: '', resourceType: 'TABLE', memberCount: 1 }]),
    [],
  );
});

test('keyword 维刻意不在 SUGGEST_DIMENSION_TO_FIELD 里：资源 facet 不许接 chip 链路', () => {
  const [facet] = resourceSuggestToFacets([
    { resourceName: 'bond_info', resourceType: 'TABLE', memberCount: 8 },
  ]);
  assert.ok(
    !Object.prototype.hasOwnProperty.call(SUGGEST_DIMENSION_TO_FIELD, facet.dimension),
    `资源建议的 ${facet.dimension} 维必须缺席这张映射表：ResourceSuggestItem 没有 resourceKey，`
      + '只能回填搜索框关键词。若为它补上映射把它变成 filter chip，'
      + '点击会落成一个没有定位字段的野筛选；若反向把资源 facet 喂给 filterChipsView 的 '
      + 'suggestMenuItems，查不到 field 会整批静默丢弃（200 响应、空菜单、无报错）。',
  );
});

test('名字空缺但键有效：标题回退 objectKey，不留可点的空白行', () => {
  const groups = resourcePaletteGroups([
    { resourceKey: 'MYSQL|qa|bond_info', resourceName: '', environments: ['qa'], productType: 'MYSQL' },
  ] as never);
  assert.equal(groups[0].items[0].title, 'MYSQL|qa|bond_info');
});
}

// ── 原 resourceTablePrefs.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

test('资源中心列偏好：hidden 数组恢复显隐，非法载荷回退默认（记忆性 #6）', () => {
  const prefs = mergeResourceTablePrefs(
    JSON.stringify({ hidden: ['instanceCount', 'catalogStatus'], density: 'compact' }));
  assert.equal(prefs.columns.find((c) => c.key === 'instanceCount')?.visible, false);
  assert.equal(prefs.columns.find((c) => c.key === 'resourceName')?.visible, true);
  assert.equal(prefs.density, 'compact');
  const fallback = mergeResourceTablePrefs('{broken json');
  assert.equal(fallback.density, 'standard');
  assert.equal(fallback.columns.length, RESOURCE_DEFAULT_COLUMNS.length);
  // 资源名称列是 fixed 结构列，永远默认可见
  assert.equal(
    RESOURCE_DEFAULT_COLUMNS.find((c) => c.key === 'resourceName')?.fixed, 'left');
  assert.equal(RESOURCE_TABLE_PREFS_STORAGE_KEY, 'infra.locator.tablePrefs.v1');
});

test('第三十三轮：资源页列宽拖拽上量——widthOf 覆写与注册表隔离', () => {
  // 资源域默认列集的 widthOf：用户拖拽值优先、越界回默认（core 逻辑已在
  // connectionTablePrefs.test 锁矩阵，此处锁资源域接线不被拆走）
  const name = RESOURCE_DEFAULT_COLUMNS.find((c) => c.key === 'resourceName')!;
  assert.equal(widthOf(name, { resourceName: 320 }), 320);
  assert.equal(widthOf(name, { resourceName: 10 }), name.width);
  assert.equal(widthOf(name, undefined), name.width);
  // merge 载荷：widths 进出无损（资源域 storage key v1 沿用）
  const prefs = mergeResourceTablePrefs(JSON.stringify({
    hidden: [], density: 'compact', widths: { resourceType: 200 },
  }));
  assert.equal(prefs.widths?.resourceType, 200);
});
}

// ── 原 savedViewsView.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

/**
 * Plan2-C4：常用视图的反解契约——urlFragment 是后端 codec 的自有格式
 * （复数字段名重复键 + keyword），与跨页跳转的 env/c-q 约定不同源。
 * 应用视图 = 反解回筛选 query，交 replaceQuery 落地。
 */

test('queryFromSavedView 反解 urlFragment：多值维度、健康维度、关键词', () => {
  const query = queryFromSavedView({
    urlFragment: '#/connections?environments=prd&environments=uat&healthStates=BLOCKED&keyword=orders',
  });
  assert.deepEqual(query, {
    environments: ['prd', 'uat'],
    healthStates: ['BLOCKED'],
    keyword: 'orders',
  });
});

test('urlFragment 缺失或无问号 → 空筛选；未知键与空值丢弃', () => {
  assert.deepEqual(queryFromSavedView({ urlFragment: '' }), {});
  assert.deepEqual(queryFromSavedView({ urlFragment: '#/connections' }), {});
  assert.deepEqual(queryFromSavedView({ urlFragment: '#/connections?unknownDim=x&environments=' }), {});
});

test('savedViewItems 剔除坏行；名称归一挡 400', () => {
  assert.deepEqual(savedViewItems([
    { id: 1, scope: 'connections', name: '生产只读', filterJson: '', urlFragment: '' },
    { id: 2, scope: 'connections', name: '', filterJson: '', urlFragment: '' },
    { id: 3, scope: 'connections', name: '  ', filterJson: '', urlFragment: '' },
  ]), [{ id: 1, name: '生产只读' }]);
  assert.equal(normalizeSavedViewName('  QA 视图 '), 'QA 视图');
  assert.equal(normalizeSavedViewName('   '), null);
  assert.equal(normalizeSavedViewName('x'.repeat(129)), null);
});
}

// ── 原 scanCoverageView.test.ts ────────────────────────────
{
test('覆盖度摘要按 SUCCESS/PARTIAL/未调度分档且带百分比', () => {
  const rows = scanCoverageSummary({
    totalSources: 270, successCount: 137, partialCount: 133,
    failedCount: 0, unscheduledCount: 0,
  });
  const byLabel = Object.fromEntries(rows.map((r) => [r.label, r.value]));
  assert.equal(byLabel['已登记来源'], '270');
  assert.match(byLabel['扫描成功'], /137/);
  assert.match(byLabel['扫描成功'], /51%/);
  assert.match(byLabel['部分成功'], /133/);
});

test('未启用来源在「部分成功」后注明且不改分档', () => {
  const rows = scanCoverageSummary({
    totalSources: 100, successCount: 90, partialCount: 10,
    failedCount: 0, unscheduledCount: 0,
  }, 4);
  const byLabel = Object.fromEntries(rows.map((r) => [r.label, r.value]));
  assert.match(byLabel['部分成功'], /^10/);
  assert.match(byLabel['部分成功'], /其中未启用 4/);
  const plain = Object.fromEntries(scanCoverageSummary({
    totalSources: 100, successCount: 90, partialCount: 10,
    failedCount: 0, unscheduledCount: 0,
  }).map((r) => [r.label, r.value]));
  assert.doesNotMatch(plain['部分成功'], /未启用/);
});

test('零来源时不除零', () => {
  const rows = scanCoverageSummary({
    totalSources: 0, successCount: 0, partialCount: 0,
    failedCount: 0, unscheduledCount: 0,
  });
  const byLabel = Object.fromEntries(rows.map((r) => [r.label, r.value]));
  assert.equal(byLabel['已登记来源'], '0');
  assert.doesNotMatch(byLabel['扫描成功'], /NaN|Infinity/);
});

/* ===== 215 批（#13d）：覆盖度微条投影 ===== */

test('微条：常规态出「已扫 X/Y」+取整填充宽+主色 tone', () => {
  const badge = scanCoverageBadge({
    totalSources: 270, successCount: 137, partialCount: 133,
    failedCount: 0, unscheduledCount: 0,
  });
  assert.ok(badge);
  assert.equal(badge.label, '已扫 270/270');
  assert.equal(badge.fillPct, 100);
  assert.equal(badge.tone, 'ok');
  assert.equal(badge.summary.length, 5);
});

test('微条：有失败来源时 tone=warn（红色只留给真异常，amber 提示）', () => {
  const badge = scanCoverageBadge({
    totalSources: 10, successCount: 6, partialCount: 1,
    failedCount: 2, unscheduledCount: 1,
  });
  assert.ok(badge);
  assert.equal(badge.label, '已扫 9/10');
  assert.equal(badge.fillPct, 90);
  assert.equal(badge.tone, 'warn');
});

test('微条：不可考不编造——null/undefined/零登记一律返回 null', () => {
  assert.equal(scanCoverageBadge(null), null);
  assert.equal(scanCoverageBadge(undefined), null);
  assert.equal(scanCoverageBadge({
    totalSources: 0, successCount: 0, partialCount: 0,
    failedCount: 0, unscheduledCount: 0,
  }), null);
});

test('微条：脏数据防御——负计数钳零、超登记钳顶，不出负宽/超 100%', () => {
  const badge = scanCoverageBadge({
    totalSources: 5, successCount: 3, partialCount: -2,
    failedCount: 4, unscheduledCount: 0,
  });
  assert.ok(badge);
  assert.equal(badge.label, '已扫 5/5');
  assert.equal(badge.fillPct, 100);
});

test('单次失败判为瞬时并给出「无需处理」指引', () => {
  const [row] = credentialFailureRows([{
    locatorConnectionId: 'qa_dwd_bond_conn.properties',
    status: 'PARTIAL',
    errorCode: 'READONLY_VERIFICATION_FAILED',
    errorSummary: '只读校验未通过',
    consecutiveFailures: 1,
    nextAttemptAfter: '2026-09-01T10:00:00Z',
  }]);
  assert.equal(row.severity, 'transient');
  assert.match(row.retryHint, /自动重试/);
  assert.equal(row.sourceLabel, 'qa_dwd_bond_conn.properties');
});

test('连续失败达阈值判为持续并指向凭据修复', () => {
  const [row] = credentialFailureRows([{
    locatorConnectionId: 'prod_core_conn.properties',
    status: 'FAILED',
    errorCode: 'READONLY_VERIFICATION_FAILED',
    errorSummary: '只读校验未通过',
    consecutiveFailures: 3,
    nextAttemptAfter: null,
  }]);
  assert.equal(row.severity, 'persistent');
  assert.match(row.retryHint, /凭据/);
});

test('SUCCESS 来源不进失败清单', () => {
  assert.equal(credentialFailureRows([{
    locatorConnectionId: 'ok_conn.properties',
    status: 'SUCCESS',
    errorCode: null,
    errorSummary: null,
    consecutiveFailures: 0,
    nextAttemptAfter: null,
  }]).length, 0);
});

test('缺来源标识时回退占位而非空白行', () => {
  const [row] = credentialFailureRows([{
    locatorConnectionId: null,
    status: 'FAILED',
    errorCode: 'READONLY_VERIFICATION_FAILED',
    errorSummary: null,
    consecutiveFailures: 5,
    nextAttemptAfter: null,
  }]);
  assert.equal(row.sourceLabel, '（来源标识缺失）');
  assert.ok(row.reason.length > 0);
});
}

// ── 原 locationHealthView.test.ts ────────────────────────────
{
const sources: LocationHealthSource[] = [
  { registrationAlias: 'qa_dwd_conn', healthState: 'HEALTHY',
    healthReasonText: null, healthNextActionLabel: null },
  { registrationAlias: 'spider_conn', healthState: 'BLOCKED',
    healthReasonText: '只读校验失败：凭据被拒', healthNextActionLabel: '检查 ro 账号密码' },
  { registrationAlias: 'stale_conn', healthState: 'UNKNOWN',
    healthReasonText: '尚未验证', healthNextActionLabel: null },
];

test('healthy connections stay silent — no reason, no next action', () => {
  const decoration = decorateLocationHealth('qa_dwd_conn', sources);
  assert.equal(decoration.state, 'healthy');
  assert.equal(decoration.reasonText, null);
  assert.equal(decoration.nextActionLabel, null);
});

test('unhealthy connections surface only backend-provided copy', () => {
  const decoration = decorateLocationHealth('spider_conn', sources);
  assert.equal(decoration.state, 'unhealthy');
  assert.equal(decoration.reasonText, '只读校验失败：凭据被拒');
  assert.equal(decoration.nextActionLabel, '检查 ro 账号密码');
});

test('DEGRADED counts as unhealthy — it is a failure, not a shrug', () => {
  const degraded = decorateLocationHealth('d_conn', [
    { registrationAlias: 'd_conn', healthState: 'DEGRADED',
      healthReasonText: '延迟超阈值', healthNextActionLabel: '查看实例负载' },
  ]);
  assert.equal(degraded.state, 'unhealthy');
  assert.equal(degraded.reasonText, '延迟超阈值');
});

test('UNKNOWN is its own state — never folded into healthy', () => {
  const decoration = decorateLocationHealth('stale_conn', sources);
  assert.equal(decoration.state, 'unknown');
  assert.equal(decoration.reasonText, '尚未验证');
});

test('unknown alias reads as 未登记 rather than blank — blank would read as healthy', () => {
  const decoration = decorateLocationHealth('ghost_conn', sources);
  assert.equal(decoration.state, 'unregistered');
  assert.equal(decoration.reasonText, '未登记');
  assert.equal(decoration.nextActionLabel, null);
});

test('missing alias is unregistered too', () => {
  assert.equal(decorateLocationHealth(null, sources).state, 'unregistered');
  assert.equal(decorateLocationHealth('', sources).state, 'unregistered');
  assert.equal(decorateLocationHealth('any', null).state, 'unregistered');
});

test('counts only unhealthy aliases — unknown and unregistered are not failures', () => {
  assert.equal(
    unhealthyAliasCount(['qa_dwd_conn', 'spider_conn', 'stale_conn', 'ghost_conn'], sources),
    1,
  );
  assert.equal(unhealthyAliasCount(['spider_conn', 'spider_conn'], sources), 1);
  assert.equal(unhealthyAliasCount([], sources), 0);
  assert.equal(unhealthyAliasCount(['spider_conn'], null), 0);
});

// 与 connectionsView.ts:795 的 quiet 档同源：实测 298 行里 265 行 UNKNOWN，主导状态
// 若与真异常同级着色，色带就不再携带信息。位置卡侧「不知道」两态一并降噪。
test('quiet flags the two "do not know" states — dominant UNKNOWN must not read as an alarm', () => {
  assert.equal(decorateLocationHealth('stale_conn', sources).quiet, true);
  assert.equal(decorateLocationHealth('ghost_conn', sources).quiet, true);
  assert.equal(decorateLocationHealth('qa_dwd_conn', sources).quiet, false);
  assert.equal(decorateLocationHealth('spider_conn', sources).quiet, false);
});
}

// ── 原 familySegmentOptions.test.ts ────────────────────────────
{
// W3 Task 15：aggregateConnectionFamilyBaseline（前端近似聚合）已退役，基线唯一来源
// 是页面从后端 facets 快照全量口径转换的 { counts: Map(entries), total }（与
// ConnectionsPage 的 facetFamilyBaseline 同构）。测试直接手写同构基线。
const baselineOf = (
  entries: readonly (readonly [string, number])[],
  total?: number,
): ConnectionFamilyBaseline => ({
  counts: new Map(entries),
  total: total ?? entries.reduce((sum, [, count]) => sum + count, 0),
});

test('unrecognized architecture records never render as an "undefined" segment option', () => {
  // Critical #1 复现：architectureType 为 null 的记录曾被聚进 'UNKNOWN' 键，
  // connectionArchitectureLabel('UNKNOWN') 返回 undefined，选项渲染成 "undefined (3)"；
  // 且后端按 UNKNOWN 过滤必得空列表。后端 facet 把 null 归一为空串键，空串桶
  // 走「待识别架构」且不可选中。
  const options = buildConnectionFamilySegmentOptions(
    baselineOf([['', 3], ['DATABASE', 1]]),
  );

  for (const option of options) {
    assert.doesNotMatch(option.label, /undefined/);
  }
  const unrecognized = options.find((option) => option.label.includes('待识别架构'));
  assert.ok(unrecognized, '待识别桶必须存在');
  assert.equal(unrecognized.label, '待识别架构 (3)');
  assert.equal(unrecognized.disabled, true);
  assert.equal(unrecognized.title, '暂不支持按待识别筛选');
  // 待识别计数仍计入「全部」
  assert.equal(options[0].label, '全部 (4)');
});

test('recognized families are labeled, sorted by count, and selectable', () => {
  const options = buildConnectionFamilySegmentOptions(
    baselineOf([['CACHE', 1], ['DATABASE', 2]]),
  );

  assert.deepEqual(
    options.map((option) => option.label),
    ['全部 (3)', '数据库 (2)', '缓存 (1)'],
  );
  assert.equal(options[0].value, 'ALL');
  assert.equal(options[1].disabled, undefined);
  assert.equal(options[2].disabled, undefined);
});

test('options are built from the supplied baseline so counts survive family filtering', () => {
  // Important #2：facets 基线是快照全量口径，不受当前族筛选影响——选中某族后
  // 选项不坍缩，「全部 (N)」保持未按族筛选的总量。
  const fromBaseline = buildConnectionFamilySegmentOptions(
    baselineOf([['DATABASE', 1], ['CACHE', 1], ['', 1]]),
  );
  // 对照：若直接用筛选后口径的基线，选项坍缩且「全部」计数失真——页面不得这么做。
  const fromCollapsed = buildConnectionFamilySegmentOptions(
    baselineOf([['DATABASE', 1]]),
  );

  assert.deepEqual(
    fromBaseline.map((option) => option.label),
    ['全部 (3)', '数据库 (1)', '缓存 (1)', '待识别架构 (1)'],
  );
  assert.deepEqual(
    fromCollapsed.map((option) => option.label),
    ['全部 (1)', '数据库 (1)'],
  );
});

test('an empty snapshot still renders a selectable 全部 entry and nothing else', () => {
  const options = buildConnectionFamilySegmentOptions(baselineOf([]));
  assert.deepEqual(options.map((option) => option.label), ['全部 (0)']);
});
}

// ── 原 filterChipsView.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

/**
 * Plan2-C2：chips 行视图模型——chips 摘除与「+ 加条件」落定共用 toggle 单一入口，
 * 维度中文名与后端 DIMENSION_LABELS 同词；suggest 项剔除已激活同值、占比经渲染层钳制。
 */

const suggest = (overrides: Partial<InfrastructureSuggestVO>): InfrastructureSuggestVO => ({
  dimension: 'environment',
  dimensionLabel: '环境',
  value: 'prd',
  label: '生产',
  count: 103,
  share: 0.36,
  ...overrides,
});

test('filterChipItemsOf：维度中文名成 chip 标题，keyword 不加前缀', () => {
  const items = filterChipItemsOf({
    environments: ['prd'],
    healthStates: ['BLOCKED'],
    keyword: 'orders',
  } as InfrastructureConnectionQuery);
  assert.deepEqual(items.map((item) => item.title), ['环境:prd', '健康:BLOCKED', 'orders']);
  assert.deepEqual(items.map((item) => item.key), ['environments:prd', 'healthStates:BLOCKED', 'keyword:orders']);
  assert.ok(items.length > 0, 'chips 产出为空——判据空转');
});

test('removeFilterChip 摘除；toggleFilterChip 是 chips/加条件共用的单一翻转入口', () => {
  const query = { environments: ['prd', 'uat'] } as InfrastructureConnectionQuery;
  const chip = filterChipItemsOf(query)[0];
  const removed = removeFilterChip(query, chip);
  assert.deepEqual(removed.environments, ['uat']);
  // 翻转加一个
  const added = toggleFilterChip(query, 'productTypes', 'MYSQL');
  assert.deepEqual(added.productTypes, ['MYSQL']);
  assert.deepEqual(added.environments, ['prd', 'uat']);
  // 翻转再翻回 = 摘除（两处 UI 用同一函数，行为必然一致）
  assert.deepEqual(toggleFilterChip(added, 'productTypes', 'MYSQL').productTypes, undefined);
});

test('suggestMenuItems：维度映射、已激活同值剔除、计数与钳制后的占比', () => {
  const query = { environments: ['prd'] } as InfrastructureConnectionQuery;
  const items = suggestMenuItems([
    suggest({}),
    // 已激活同值：剔除，菜单不再提供重复落定
    suggest({ value: 'uat', label: 'UAT', count: 88, share: 0.31 }),
    // share 越界（后端刻意不钳制）→ 渲染层钳到 100%
    suggest({ dimension: 'healthState', dimensionLabel: '健康', value: 'BLOCKED', label: '阻断', count: 26, share: 1.4 }),
    // 未知维度：闭合契约，不产生野筛选
    suggest({ dimension: 'unknownDim', dimensionLabel: '未知', value: 'x', label: 'X', count: 1, share: 0.01 }),
  ], query);

  assert.deepEqual(items.map((item) => item.field), ['environments', 'healthStates']);
  // prd 已被剔除，环境维剩 UAT
  assert.equal(items[0].label, '环境 = UAT');
  assert.equal(items[0].count, 88);
  assert.equal(items[0].sharePercent, 31);
  assert.equal(items[1].label, '健康 = 阻断');
  assert.equal(items[1].sharePercent, 100);
  assert.ok(!items.some((item) => item.value === 'prd'), '已激活的 环境生产 不应再出现在菜单里');
});

test('suggestMenuItems 空响应安全', () => {
  assert.deepEqual(suggestMenuItems(null, {} as InfrastructureConnectionQuery), []);
  assert.deepEqual(suggestMenuItems([], {} as InfrastructureConnectionQuery), []);
});
}

// ── 原 filterState.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

/**
 * Plan2-C1：三方同构是检索双入口的地基——列表 chips、命令面板 token、分享链接
 * 操作的是同一份状态。往返不变量任何一条断裂，用户就会遇到「面板里摘了条件、
 * 链接里还带着」的两套账。每条断言先守住判据自身的前提（空产出也变红）。
 */

test('query → chips → query 深相等（多维度、去重、trim、空维不产出键）', () => {
  const query: InfrastructureConnectionQuery = {
    environments: ['qa', 'uat'],
    productTypes: ['MYSQL'],
    instances: [' q4-mysql-01 ', 'q4-mysql-01', 'q4-redis-1'],
    healthStates: ['DEGRADED', 'BLOCKED'],
    keyword: 'user_conn',
  };
  const chips = chipsOfQuery(query);
  assert.ok(chips.length > 0, 'chips 产出为空——判据空转');
  assert.deepEqual(queryOfChips(chips), {
    environments: ['qa', 'uat'],
    productTypes: ['MYSQL'],
    instances: ['q4-mysql-01', 'q4-redis-1'],
    healthStates: ['DEGRADED', 'BLOCKED'],
    keyword: 'user_conn',
  });
  // 空筛选 → 空 chips → 空 query（无残留键）
  assert.deepEqual(chipsOfQuery({}), []);
  assert.deepEqual(queryOfChips([]), {});
});

test('chips → URL → chips 逐字相同（注册表序、逗号拼接、keyword=c-q）', () => {
  const chips = chipsOfQuery({
    environments: ['qa', 'prd'],
    productTypes: ['MYSQL', 'REDIS'],
    healthStates: ['BLOCKED'],
    keyword: 'orders_conn',
  });
  const search = searchOfChips(chips);
  const restored = chipsOfSearch(search);
  assert.deepEqual(restored, chips);
  // 参数名与跨模块跳转同一套（env/product/health/c-q），不是第二套命名
  const params = new URLSearchParams(search);
  assert.equal(params.get('env'), 'qa,prd');
  assert.equal(params.get('product'), 'MYSQL,REDIS');
  assert.equal(params.get('health'), 'BLOCKED');
  assert.equal(params.get('c-q'), 'orders_conn');
});

test('healthStates 落 URL——「只看异常」刷新/分享不再丢失（Plan 1 缺口补齐）', () => {
  const chips = chipsOfSearch('?env=prd&health=DEGRADED,BLOCKED');
  assert.ok(chips.some((chip) => chip.field === 'healthStates' && chip.value === 'DEGRADED'));
  assert.ok(chips.some((chip) => chip.field === 'healthStates' && chip.value === 'BLOCKED'));
  assert.equal(searchOfChips(chips), 'env=prd&health=DEGRADED%2CBLOCKED');
});

test('tokens → chips → tokens 逐字相同（token 前缀=URL 参数名，值可含冒号）', () => {
  const chips = chipsOfQuery({
    environments: ['qa'],
    instances: ['a:b'],
    keyword: 'orders 2026',
  });
  const tokens = tokensOfChips(chips);
  // 注册表序：instances 在 environments 之前（与 URL 参数序一致）
  assert.deepEqual(tokens, ['instance:a:b', 'env:qa', 'c-q:orders 2026']);
  assert.deepEqual(chipsOfTokens(tokens), chips);
  assert.deepEqual(tokensOfChips(chipsOfTokens(tokens)), tokens);
});

test('闭合契约：未知前缀 token 与空值不产生野筛选；from 元信息不进 chips', () => {
  assert.deepEqual(chipsOfTokens(['evil:x', 'env:', ':v', 'novalue', '']), []);
  // from 是来源条元信息：URL 里有、chips 里永远没有
  const chips = chipsOfSearch('?env=qa&from=%7B%22path%22%3A%22%2Finfrastructure%2Fresource-locator%22%2C%22label%22%3A%22%E8%B5%84%E6%BA%90%22%7D');
  assert.deepEqual(chips, [{ field: 'environments', value: 'qa' }]);
});

test('每维上限 25 双侧同口径（审计#8 收口：对齐后端 @Size(max=25) 与资源页 MAX_LIST_VALUES）——第 26 个值在内存态就被丢弃，URL 往返不断裂', () => {
  const values = Array.from({ length: 26 }, (_, i) => `v${i + 1}`);
  const chips = chipsOfQuery({ environments: values });
  assert.equal(chips.length, 25);
  assert.deepEqual(chipsOfSearch(searchOfChips(chips)), chips);
});

test('全产品类型 12 值不再被截断（审计#8 收口动机：产品全选需越旧上限 10）', () => {
  const allProducts = [
    'MYSQL', 'POLARDB_MYSQL', 'POSTGRESQL', 'POLARDB_POSTGRESQL', 'RDS', 'POLARDB',
    'KAFKA', 'ROCKETMQ', 'RABBITMQ', 'ELASTICSEARCH', 'REDIS', 'MILVUS',
  ];
  const chips = chipsOfQuery({ productTypes: allProducts });
  assert.equal(chips.length, allProducts.length);
  assert.deepEqual(chipsOfSearch(searchOfChips(chips)), chips);
});

test('摘除与翻转：维度清空整键消失；keyword 同词再敲=清除', () => {
  const query: InfrastructureConnectionQuery = {
    environments: ['qa', 'uat'],
    keyword: 'orders',
  };
  assert.deepEqual(withoutChipValue(query, 'environments', 'qa'), {
    environments: ['uat'],
    keyword: 'orders',
  });
  assert.deepEqual(withoutChipValue(query, 'environments', 'uat'), { environments: ['qa'], keyword: 'orders' });
  // 翻转：加 → 已在 → 摘
  const added = withToggledChipValue(query, 'productTypes', 'MYSQL');
  assert.deepEqual(added.productTypes, ['MYSQL']);
  assert.deepEqual(withToggledChipValue(added, 'productTypes', 'MYSQL').productTypes, undefined);
  // keyword：不同词=替换；同词=清除
  assert.deepEqual(withToggledChipValue(query, 'keyword', 'invoices'), { keyword: 'invoices', environments: ['qa', 'uat'] });
  assert.deepEqual(withToggledChipValue(query, 'keyword', 'orders'), { environments: ['qa', 'uat'] });
  // keyword 不得被写成数组（回归钉：曾把 [value] 写进 query.keyword）
  const byKeyword = withToggledChipValue({}, 'keyword', 'solo');
  assert.equal(byKeyword.keyword, 'solo');
});

test('hasActiveChips 判空与「重置全部」可用性共用同一口径', () => {
  assert.equal(hasActiveChips({}), false);
  assert.equal(hasActiveChips({ keyword: ' ' }), false);
  assert.equal(hasActiveChips({ environments: ['qa'] }), true);
});

test('chips 侧脏输入（重复/未 trim）也被规范——往返以规范口径为准', () => {
  // 直接构造含重复与空白的 chips 喂给 queryOfChips：产出口径必须与 chipsOfQuery 一致，
  // 否则 chips → search → chips 会在重复值上断裂（URL 侧会丢掉重复）。
  const dirty = [
    { field: 'environments' as const, value: ' qa ' },
    { field: 'environments' as const, value: 'qa' },
    { field: 'environments' as const, value: 'uat' },
  ];
  assert.deepEqual(queryOfChips(dirty), { environments: ['qa', 'uat'] });
  assert.deepEqual(chipsOfSearch(searchOfChips(dirty)), [
    { field: 'environments', value: 'qa' },
    { field: 'environments', value: 'uat' },
  ]);
});
}

// ── 原 resourceLocatorDrawer.test.ts ────────────────────────────
{
const resourceLocatorPage = stripComments(resourceLocatorImplementationRawSource());

test('renders the table comment above the field structure tabs', () => {
  assert.match(
    resourceLocatorPage,
    /tableMetadata\?\.tableComment[\s\S]{0,400}?ellipsis=\{\{ rows: 2, expandable: true, symbol: '展开' \}\}/,
  );
});

test('exposes a comment column in the field structure table', () => {
  // 2026-12-07 收编 ConsoleTable 单源：列宽记忆由逐列 widthKey（def|*）提供，
  // 备注列默认宽 220 + ellipsis: true 保留（可拖拽覆盖）。
  assert.match(
    resourceLocatorPage,
    /key: 'comment',\s*widthKey: 'def\|comment',[\s\S]{0,120}?width: 220,\s*ellipsis: true,/,
    '字段表备注列应声明 def|comment 宽度键与 220 宽省略',
  );
});

test('the field search also matches column comments', () => {
  // 2026-12-07：字段表检索收编进 ConsoleTable（search="pinned" + findTextOf），findTextOf 含 column.comment。
  assert.match(
    resourceLocatorPage,
    /tableId="resources\|columns"[\s\S]{0,320}?search="pinned"[\s\S]{0,200}?findTextOf=\{\(column\) => `\$\{column\.name\} \$\{column\.type \?\? ''\} \$\{column\.comment \?\? ''\}/,
  );
});

test('field table fills the drawer without horizontal or nested vertical scroll traps (2026-12-07)', () => {
  // 详情抽屉内字段表移除嵌套双滚与横滚轨道，交由 ConsoleTable 真分页承载长表。
  assert.doesNotMatch(resourceLocatorPage, /scroll=\{\{ x: 920, y: 300 \}\}/);
  const colsStart = resourceLocatorPage.indexOf('tableId="resources|columns"');
  assert.ok(colsStart > 0);
  const colsSlice = resourceLocatorPage.slice(colsStart, colsStart + 4200);
  assert.doesNotMatch(colsSlice, /scroll=\{\{ y: 360 \}\}/);
  assert.match(colsSlice, /pagination=\{\{ pageSize: 20, pageSizeOptions: \[20, 50, 100\], showSizeChanger: true, visibility: 'overflow' \}\}/);
});

test('uses the ConsoleDrawer single-source wrapper with 1080 default width and resize handle', () => {
  const drawerTag = resourceLocatorPage.match(/<ConsoleDrawer[\s\S]*?>/)?.[0];
  assert.ok(drawerTag, '资源详情抽屉应使用统一 ConsoleDrawer');
  assert.match(drawerTag, /storageKey="infra\.locator\.drawerWidth\.v1"/);
  assert.match(drawerTag, /defaultWidth="min\(1080px, 100vw\)"/);
  // ConsoleDrawer 单源内部托管 Antd Drawer width 与 DrawerResizeHandle
  const consoleDrawer = stripComments(readFileSync(
    new URL('../src/components/ConsoleDrawer.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(consoleDrawer, /size=\{resolvedSize\}/);
  assert.match(consoleDrawer, /resizable=\{canResize \? \{ onResize, onResizeStart, onResizeEnd \} : false\}/);
});

test('drawer title truncates the logical name and carries type/env/shard badges', () => {
  assert.match(
    resourceLocatorPage,
    /truncateAroundKeyword\(detail\.resource\.logicalResourceName, null, 48\)/,
  );
  assert.match(resourceLocatorPage, /infra-resource-drawer-badges/);
  assert.match(resourceLocatorPage, /resourceTypeLabel\(detail\.resource\.resourceType\)/);
  assert.match(resourceLocatorPage, /envBadges\(detail\.resource\.environments/);
  assert.match(resourceLocatorPage, /shardBadge\(detail\.resource\.shardPatterns/);
});

test('drawer footer carries the primary find-connection action with resource context', () => {
  // 2026-12-07：主操作经 ConsoleDrawer footer prop 沉底，ConsoleDrawer 统一包 .infra-drawer-footer。
  assert.match(resourceLocatorPage, /footer=\{detail \? \(/);
  const consoleDrawer = stripComments(readFileSync(
    new URL('../src/components/ConsoleDrawer.tsx', import.meta.url),
    'utf8',
  ));
  assert.match(consoleDrawer, /infra-drawer-footer/);
  // Task 10：跳转携带来源元信息（from），连接中心据此渲染来源条并可返回本页。
  // B1：from.path 由 locatorReturnPath(query) 生成，带上当前完整筛选查询，返回时原样恢复搜索状态。
  // 220 批：navigate → goConnections（postMessage 门户桥+内部兜底双轨，IAB 丢 query 修复）
  assert.match(
    resourceLocatorPage,
    /goConnections\(buildResourceToConnectionUrl\(\{[\s\S]{0,220}\.\.\.detail\.resource,[\s\S]{0,220}from: \{[\s\S]{0,220}path: locatorReturnPath\(query\),[\s\S]{0,220}label: `\$\{detail\.resource\.resourceName\} 资源详情`,/,
  );
  // 220 批：三个跳连接中心调用点全走 goConnections 双轨出口，不得有裸 navigate 回潮
  assert.doesNotMatch(resourceLocatorPage, /navigate\(buildResourceToConnectionUrl/);
  assert.match(resourceLocatorPage, /postCrossModuleNavToHost\(shimUrl\)/);
  // 负向锁：主操作不得回潮到头部 extra（旧位置删除而非改名，防"双挂"回潮）
  assert.doesNotMatch(resourceLocatorPage, /extra=\{detail \? \(/);
});

test('drawer opens on the merged locations tab by default', () => {
  assert.match(resourceLocatorPage, /useState<ResourceDetailTabKey>\('locations'\)/);
  // 记忆性审计#2（2026-09-04）：显式 tab 优先，未指定时落回上次停留 tab（ref 记忆）
  assert.match(resourceLocatorPage, /setDetailTabKey\(tabKey \|\| lastDetailTabKeyRef\.current \|\| 'locations'\)/);
  assert.match(resourceLocatorPage, /lastDetailTabKeyRef\.current = next/);
});
}

// ── 原 resourceStructurePreview.test.ts ────────────────────────────
{
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

/** Plan2-D2：结构预览——主键/索引角标由索引成员关系推导；类型带长度后缀。 */

test('结构预览：主键/普通索引角标、类型长度后缀、可空与备注透传', () => {
  const items = structurePreviewItems(
    [
      { name: 'id', type: 'bigint', nullable: false, comment: '主键' },
      { name: 'user_name', type: 'varchar', length: 64, nullable: true, comment: ' 用户名 ' },
      { name: 'remark', type: 'text', nullable: true, comment: '' },
    ],
    [
      { name: 'PRIMARY', primary: true, columns: ['id'] },
      { name: 'idx_user_name', unique: false, columns: ['user_name'] },
    ],
  );
  assert.equal(items.length, 3);
  assert.equal(items[0].primaryKey, true);
  assert.deepEqual(items[0].badges, ['主键']);
  assert.equal(items[1].typeText, 'varchar(64)');
  assert.equal(items[1].primaryKey, false);
  assert.deepEqual(items[1].badges, ['索引']);
  assert.equal(items[1].comment, '用户名');
  assert.equal(items[2].indexed, false);
  assert.deepEqual(items[2].badges, []);
  // 主键行不重复标「索引」（主键本身就是索引）
  assert.ok(!items[0].badges.includes('索引'));
});

test('视图切换取值收敛：preview 为默认，table 合法，其他值回落 preview', () => {
  assert.equal(normalizeStructureView(null), 'preview');
  assert.equal(normalizeStructureView('table'), 'table');
  assert.equal(normalizeStructureView('chart'), 'preview');
});
}
