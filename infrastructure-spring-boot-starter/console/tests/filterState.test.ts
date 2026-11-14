import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructureConnectionQuery } from '../src/api/infrastructure.ts';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  chipsOfQuery,
  chipsOfSearch,
  chipsOfTokens,
  hasActiveChips,
  queryOfChips,
  searchOfChips,
  tokensOfChips,
  withToggledChipValue,
  withoutChipValue,
} from '../src/search/filterState.ts';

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
