import assert from 'node:assert/strict';
import test from 'node:test';
import { pageFromParams, pageToParams } from '../src/hooks/useServerPagination.ts';
import {
  DEFAULT_PAGE_SIZE,
  MATCH_MODE_OPTIONS,
  STRUCTURE_FILTER_OPTIONS,
  locatorReturnPath,
  parseLocatorQuery,
  serializeLocatorQuery,
} from '../src/features/resource-locator/resourceLocatorView.ts';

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

test('全产品类型 12 值 URL 往返不丢（审计#8 收口：产品全选需越旧上限 10）', () => {
  const allProducts = [
    'MYSQL', 'POLARDB_MYSQL', 'POSTGRESQL', 'POLARDB_POSTGRESQL', 'RDS', 'POLARDB',
    'KAFKA', 'ROCKETMQ', 'RABBITMQ', 'ELASTICSEARCH', 'REDIS', 'MILVUS',
  ];
  const serialized = serializeLocatorQuery({ ...parse(''), productTypes: allProducts });
  const roundTripped = parse(serialized).productTypes;
  assert.deepEqual(roundTripped, allProducts);
});
