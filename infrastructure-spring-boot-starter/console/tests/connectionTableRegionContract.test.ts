import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 表格区域壳（`ConnectionTableRegion`）的硬约束守卫（2026-11-13 下沉时随实现搬走）。
 *
 * 前两条都是**产线实测踩过两轮**的坑，不是风格偏好：
 *
 * 1. **不写 `scroll.y`**：JS 量高在 iframe 嵌入形态下会把分页器挤出/遮挡。
 *    表体高度交给 CSS flex 链，分页器是 Table 的**兄弟节点**，任何视口下都可见。
 * 2. **`componentSize="small"` 只包 Table**：扩到 region 容器会联动筛选行的 Select/Input。
 * 3. **右键菜单必须 `preventDefault`**：浏览器原生菜单盖住自定义菜单时，用户会以为「右键没反应」。
 * 4. **换页长必须显式重载**：`changePageSize` 已回第 1 页，`setState` 排队后 ref 尚未同步，
 *    不显式传参就会用旧页长再查一次。
 */
const source = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionTableRegion.tsx', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n'));

test('不写 scroll.y：表高交给 CSS flex 链（否则分页器会被挤出/遮挡）', () => {
  assert.doesNotMatch(source, /scroll=\{\{[\s\S]{0,80}?y:/, '表格出现 scroll.y —— iframe 下会遮挡分页器');
  assert.match(source, /className=\{`connection-table-region/);
});

test('componentSize="small" 只包 Table，不扩到区域容器', () => {
  const providerAt = source.indexOf('<ConfigProvider componentSize="small">');
  const tableAt = source.indexOf('<ConnectionsTable');
  assert.ok(providerAt >= 0 && tableAt > providerAt, 'ConfigProvider 必须紧贴 Table');
  // 区域容器在 ConfigProvider 之前打开：域不能覆盖它
  const regionAt = source.indexOf('className={`connection-table-region');
  assert.ok(regionAt < providerAt, 'ConfigProvider 域不得覆盖 region 容器——会联动筛选行 Select/Input');
});

test('分页条经统一引擎渲染，并保留区域样式类', () => {
  // 2026-12-02 收编：分页条由统一表格引擎渲染（在 ConnectionsTable 内部），
  // 区域壳只把分页对象作为属性传入；位置性样式经 className 透传，
  // 仍受 .connection-table-pager 约束。旧的「表外独立分页器」契约随之退役。
  const tableAt = source.indexOf('<ConnectionsTable');
  const paginationAt = source.indexOf('pagination={{');
  assert.ok(paginationAt > tableAt, '分页对象必须作为 ConnectionsTable 的属性传入');
  assert.match(source, /className: 'connection-table-pager'/);
});

test('右键菜单由调用方 preventDefault 后传入坐标', () => {
  // 区域壳只负责渲染菜单；preventDefault 在页面侧 onContextMenu 里
  const page = stripComments(readFileSync(
    new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
    'utf8',
  ).replace(/\r\n/g, '\n'));
  assert.match(page, /event\.preventDefault\(\);\s*\n\s*setCtxMenu\(\{ x: event\.clientX, y: event\.clientY, record \}\)/);
  assert.match(source, /<TableContextMenu/);
});

test('换页长：显式传参重载 + 写 localStorage + 清 URL page 参数', () => {
  assert.match(source, /table\.onPageSizeChange\(nextPageSize\)/);
  assert.match(source, /window\.localStorage\.setItem\(table\.pageSizeStorageKey/);
  assert.match(source, /pageToParams\(params, 1\)/);
  assert.match(source, /window\.history\.replaceState/);
});

test('换页长与换页是两个分支，不互相吞并', () => {
  // 2026-12-02：分页条由统一引擎的 pagination 通路渲染；onChange 由 JSX 属性
  // 变为对象字段，判据按「分支内容」而不按语法形态匹配。
  const handler = /onChange: \(page, nextPageSize\) => \{([\s\S]*?)\n\s{12}\},/.exec(source);
  assert.ok(handler, '找不到分页 onChange 处理器');
  assert.match(handler[1], /if \(nextPageSize !== table\.pageSize\)/);
  assert.match(handler[1], /table\.onPageChange\(page\)/);
});

test('R32 表内查找语料含人话标签（健康判定+产品标签），中文排障词可搜', () => {
  // 2026-12-07：表内查找收编进 ConsoleTable，ConnectionsPage 构造 findTextOf（含健康人话、产品标签、
  // 健康原因原文），经 ConnectionTableRegion → ConnectionsTable 透传给 ConsoleTable。
  const page = stripComments(readFileSync(
    new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
    'utf8',
  ).replace(/\r\n/g, '\n'));
  assert.match(page, /connectionHealthRowPresentation\(r\)\.text/, '缺健康人话语料');
  assert.match(page, /connectionProductLabel\(r\.productType\)/, '缺产品标签语料');
  assert.match(page, /row\.healthReasonText/, '缺健康原因原文语料');
  assert.match(page, /findTextOf=\{findTextOf\}/, '页面未将 findTextOf 传入表区壳');
  assert.match(source, /findTextOf=\{table\.findTextOf\}/, '表区壳未将 findTextOf 透传给 ConnectionsTable');
});

test('R54 换页长写回 URL size 参数(修「换页长后刷新丢页长」)', () => {
  // 空转实现曾让 URL 永远不带 size——刷新/分享回落默认页长。
  // 2026-12-02：实现与默认页长常量并入 features/connections/connectionPager（单一来源），
  // 区域壳只 import；行为断言在 connectionPagerSingleton 契约里实测。
  assert.match(source, /import \{ withPageSizeParam \} from '\.\/connectionPager'/, '区域壳未消费单源实现');
  const pager = stripComments(readFileSync(
    new URL('../src/features/connections/connectionPager.ts', import.meta.url),
    'utf8',
  ));
  assert.match(pager, /params\.set\('size', String\(size\)\)/, '非默认页长必须写 size 进 URL');
  assert.match(pager, /if \(size === CONNECTION_DEFAULT_PAGE_SIZE\)/, '默认页长保持 URL 干净');
});

test('R148 行右键菜单含「用 MCP 查询」对称入口：跳 /mcp?mcp-tool=infra_connections', () => {
  // 跳转形态与资源页 footer 次级钮钉死同款契约（filterTrioAndCrossNav 第 6 组）：
  // 接收端 McpAccessPage 解析 mcp-tool 预选工具，发射端 query 形态漂移=深链失效。
  // 2026-11-21 R161 B5 升级（断言随迁）：区域壳不再走页面侧无参 onOpenMcpQuery，
  // 改为自持 navigate + buildMcpQueryUrl('infra_connections', { connectionId }) 构造
  // mcp-args 预填深链（统一构造器，与 McpAccessPage consumeMcpDeepLink 三键同构），
  // 跳转走 postCrossModuleNavToHost 双轨。
  // 2026-11-22 波14 W-A5：页面侧 onOpenMcpQuery 死接线双侧删除（B5 遗留的保留
  // prop 面不再需要——区域壳 props 与页面传参同步清理，断言改为「不得再出现」）。
  const page = stripComments(readFileSync(
    new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
    'utf8',
  ).replace(/\r\n/g, '\n'));
  assert.doesNotMatch(
    page,
    /onOpenMcpQuery/,
    '页面侧 onOpenMcpQuery 死接线应已删（B5 起不被消费）',
  );
  assert.doesNotMatch(
    source,
    /onOpenMcpQuery/,
    '区域壳 onOpenMcpQuery prop 应已删（无消费方）',
  );
  // 菜单项本体：label 带 title 说明（挂 span 上，TableCellMenuItem 无 title 位）+ 回调接线
  assert.match(
    source,
    /label: <span title="在 MCP 接入页打开 infra_connections 工具，并预填该连接的 connectionId">用 MCP 查询<\/span>/,
    '菜单项缺「用 MCP 查询」或 title 说明文案（B5 起含 connectionId 预填说明）',
  );
  assert.match(
    source,
    /key: 'open-mcp',[\s\S]{0,400}?buildMcpQueryUrl\('infra_connections', \{\s*connectionId: rowMenu\.record\.connectionId,\s*\}\)/,
    '菜单项没走 buildMcpQueryUrl 带 connectionId 预填（B5 统一构造器）',
  );
  // 双轨出线：postMessage（IAB 嵌入下 iframe shim 跳转 query 会丢）+ navigate 兜底
  assert.match(
    source,
    /postCrossModuleNavToHost\(url\);\s*navigate\(url\);/,
    '跳转必须走 postMessage + navigate 双轨',
  );
});
