import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * **预览站要逐字段跟上前端接口**。
 *
 * <p>2026-11-19 一天里栽了三次同类：`/connections` 与 `/resource-locator/search` 都是
 * POST + body，mock 却只读 URL；后来补了 keyword，又忘了数组型筛选（芯片点了表格不动）。
 * 每次的表现都一样——**替身不忠实，看起来像产品坏了**。
 *
 * <p>这条守卫把「接口有哪些字段」与「mock 读了哪些字段」对账：接口新增字段而 mock 没表态
 * （既没读、也没在 IGNORED 里写明为什么忽略），就红。注释与一次性观察都会漂，接口不会。
 */

const API = new URL('../src/api/infrastructure.ts', import.meta.url);
const PREVIEW = new URL('../scripts/flat-preview.mjs', import.meta.url);

/** 有意不做的字段：必须写清为什么——否则下一个人不知道是漏了还是不适用。 */
const IGNORED = {
  // 示例数据只有一种模式（contains），做不了模糊/前缀的区分；面板默认就是 contains
  matchMode: '示例数据不区分模糊/前缀，面板默认 contains',
  // 它不是行筛选：影响的是「能不能导出」，不影响返回哪些行——拿它筛行会误伤
  exportFormats: '不是行筛选：影响导出能力，不影响返回哪些行',
  // 2026-11-21 波8 B3：keyset 游标是深页性能优化（真实 PG 投影表的 OFFSET 线性退化），
  // 预览站内存数据集没有深页可优化——mock 走 offset 语义即与无 cursor 等价
  cursor: 'keyset 游标只影响取数方式（display_name > cursor），不影响返回哪些行的口径；预览站数据集小，offset 即等价',
  // 2026-11-23：翻页减载开关——mock 数据集很小，始终返回完整 options 即为忠实替身；
  // 真实服务端在 false 时回 null，前端沿用旧值，不影响任何行的筛选口径。
  includeOptions: '翻页减载开关，不影响返回行口径；预览站始终返回完整 options',
};

/** 从 TS 接口体里取字段名（`  name?: T;` 这种）。接口可能带 `extends`，所以要找到名字后的第一个 `{`。 */
function interfaceFields(source, name) {
  const head = source.indexOf(`interface ${name}`);
  assert.ok(head > 0, `找不到 interface ${name}`);
  const bodyStart = source.indexOf('{', head);
  const bodyEnd = source.indexOf('\n}', bodyStart);
  assert.ok(bodyStart > 0 && bodyEnd > bodyStart, `interface ${name} 的接口体解析失败`);
  const body = source.slice(bodyStart, bodyEnd);
  return [...body.matchAll(/^\s{2}([a-zA-Z][a-zA-Z0-9]*)\??:/gm)].map((match) => match[1]);
}

/** 取 mock 里某个端点的处理块（用足够长的窗口，块内嵌套不多）。 */
function endpointWindow(source, endpoint, length = 4000) {
  const start = source.indexOf(`path.endsWith('${endpoint}')`);
  assert.ok(start > 0, `mock 里找不到 ${endpoint}`);
  return source.slice(start, start + length);
}

test('资源检索：接口每个字段，mock 要么读、要么写明为什么忽略', () => {
  const api = readFileSync(API, 'utf8');
  const preview = readFileSync(PREVIEW, 'utf8');
  const fields = interfaceFields(api, 'InfrastructureResourceQuery');
  assert.ok(fields.length >= 10, `只解析到 ${fields.length} 个字段，解析可能失效`);

  const block = endpointWindow(preview, '/infrastructure/resource-locator/search');
  // 读字段有两种写法：`payload.xxx` 直接取，或在数组映射里写成 'xxx' 字符串
  const readBy = (field) => block.includes(`payload.${field}`)
    || block.includes(`'${field}'`)
    || block.includes(`"${field}"`);
  const unexplained = fields.filter((field) => !readBy(field) && !(field in IGNORED));
  assert.deepEqual(
    unexplained,
    [],
    `这些字段 mock 既没读也没说明为什么忽略：${unexplained.join(', ')}`
    + '（补筛选逻辑，或加进本文件的 IGNORED 并写原因）',
  );
});

test('连接检索：接口每个字段，mock 要么读、要么写明为什么忽略', () => {
  const api = readFileSync(API, 'utf8');
  const preview = readFileSync(PREVIEW, 'utf8');
  // 连接检索的入参是 InfrastructureConnectionPageQuery（继承 Query）
  const fields = [...new Set([
    ...interfaceFields(api, 'InfrastructureConnectionQuery'),
    ...interfaceFields(api, 'InfrastructureConnectionPageQuery'),
  ])];
  assert.ok(fields.length >= 10, `只解析到 ${fields.length} 个字段，解析可能失效`);

  const block = endpointWindow(preview, '/infrastructure/connections', 6000);
  // 三种「读到了」的写法：`payload.xxx`、`search.get('xxx')`、以及映射表的对象键 `xxx: '...'`
  const readBy = (field) => new RegExp(`\\b${field}\\b`).test(block);
  const unexplained = fields.filter((field) => !readBy(field) && !(field in IGNORED));
  assert.deepEqual(
    unexplained,
    [],
    `这些字段 mock 既没读也没说明为什么忽略：${unexplained.join(', ')}`,
  );
});
