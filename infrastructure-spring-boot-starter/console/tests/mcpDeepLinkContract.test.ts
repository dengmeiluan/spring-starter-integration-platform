import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { stripComments } from './helpers/sourceText.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * MCP 接入页 URL 深链**接收端**的机器守卫（2026-11-20，板块打通的 MCP 半）。
 *
 * <h3>契约</h3>
 * 外部（文档 / 工单 / 其它控制台页）用 `navigate('/mcp?mcp-tab=tools&mcp-tool=infra_resources')`
 * 直达五台之一 / 某个工具 / 某把密钥。合法入口全部经 reactRouterShim 的 useNavigate
 * （`url = pathname + search + hash`）：**query 落真实 location.search、hash 只写纯路径**。
 * 设计对齐 ConfigCenterPage 的 cc-* 深链范式（读一次、消费后清），断言口径沿用本仓
 * 「读源码文本做静态断言」的既有风格。
 *
 * <h3>守什么</h3>
 * <ol>
 *   <li>三个参数都从 location.search 读取（mcp-tab / mcp-tool / mcp-key），
 *       少一个等于契约缺一角；</li>
 *   <li>防回潮：不得再从 hash 里找 `?`——shim 形态下 hash 是纯路径读不到 query，
 *       而 hash 带 query 的形态壳路由已失配回退连接页，本页根本不挂载（2026-11-20
 *       Lead CDP 实测抓到的第一版 bug）；</li>
 *   <li>消费后把 mcp-* 三键从 search 清掉（保留其它页参数）、hash 原样带回——
 *       不清的话刷新会重放跳转，覆盖用户随后自己点的台；</li>
 *   <li>mcp-tab 只认五台真实 key（WORKBENCHES 对账），非法值整段忽略；</li>
 *   <li>mcp-tool 复用 setSelectedTool 链 + 焦点交给新面板（与 05 排障包同一条动线）；</li>
 *   <li>mcp-key 走 locateKeyFromLedger 同一道守卫，且必须等台账回来才消费——
 *       空台账会把合法 key 误报成「不在台账」。</li>
 * </ol>
 */

const page = stripComments(
  mcpAccessImplementationSource().replace(/\r\n/g, '\n'),
);

test('深链三参数都在挂载 effect 里被读取', () => {
  for (const param of ['mcp-tab', 'mcp-tool', 'mcp-key']) {
    assert.match(page, new RegExp(`params\\.get\\('${param}'\\)`), `深链缺 ${param} 参数的读取`);
  }
});

test('深链只消费一次（ref 守卫，StrictMode 双跑不重放）', () => {
  assert.match(page, /const deepLinkConsumedRef = useRef\(false\)/, '缺一次性消费守卫 ref');
  assert.match(page, /if \(deepLinkConsumedRef\.current\) \{[\s\S]{0,80}?return;/, '消费守卫没有早退');
  assert.match(page, /deepLinkConsumedRef\.current = true;/, '守卫没有在消费前置位');
});

test('深链读 location.search（shim 铁律：query 落 search、hash 只写纯路径）', () => {
  assert.match(page, /const search = window\.location\.search;/, '没有读 location.search');
  assert.match(page, /new URLSearchParams\(search\)/, '深链参数没有从 search 解析');
});

test('防回潮：不得再从 hash 里找 query 段（读 hash 是死路，hash 带 query 时壳路由已失配）', () => {
  // 2026-11-20 Lead CDP 实测：`index.html#/mcp?...` 壳路由失配回退连接页（本页不挂载）；
  // 合法入口经 shim 产生 `pathname?mcp-tool=...#/mcp`——query 在 search 不在 hash。
  assert.doesNotMatch(
    page,
    /location\.hash[\s\S]{0,160}?indexOf\('\?'\)/,
    '又回到从 hash 里找 ? 的旧形态——shim 形态下读不到，且那形态下本页根本不挂载',
  );
  assert.doesNotMatch(page, /const raw = window\.location\.hash;/, 'hash 不再是深链的解析源');
});

test('消费后只清 mcp-* 三键（保留他人 search 参数），hash 原样带回', () => {
  for (const key of ['mcp-tab', 'mcp-tool', 'mcp-key']) {
    assert.match(page, new RegExp(`params\\.delete\\('${key}'\\);`), `消费后没有删 ${key}（刷新会重放跳转）`);
  }
  // 壳层导航「hash 点击不动 search」：cc-* 等跨页残留在 search 里，全清会误删别人的参数——
  // URLSearchParams 重组（删后 toString）而非整段清空，是对齐 configCenterUrlState 的纪律。
  assert.match(page, /const nextSearch = params\.toString\(\);/, '没有按「删键重组」清理（整段清空会误删他人参数）');
  assert.match(
    page,
    /window\.history\.replaceState\(\s*null,\s*'',\s*`\$\{window\.location\.pathname\}\$\{nextSearch \? `\?\$\{nextSearch\}` : ''\}\$\{window\.location\.hash\}`,\s*\)/,
    '没有把「只删 mcp-* 后的 search + 原 hash」写回地址栏',
  );
  // 没有深链参数时不得改写 search（那是别人的参数，既不消费也不动）
  assert.match(
    page,
    /if \(tabParam === null && toolParam === null && keyParam === null\) \{[\s\S]{0,120}?return;/,
    'search 里没有 mcp-* 时仍在改写地址栏（会误伤他人参数）',
  );
});

test('mcp-tab 只认 WORKBENCHES 里的真实台 key，非法值整段忽略', () => {
  assert.match(
    page,
    /const matchedTab = WORKBENCHES\.find\(\(workbench\) => workbench\.key === tabParam\);/,
    'tab 参数没有对 WORKBENCHES 对账',
  );
  assert.match(page, /if \(matchedTab\) \{[\s\S]{0,60}?setActiveTab\(matchedTab\.key\);/, '非法 tab 没有被忽略后按匹配值切台');
});

test('mcp-tool 复用 setSelectedTool 链并切到 02，焦点交给新面板', () => {
  assert.match(page, /if \(toolParam\) \{[\s\S]{0,200}?setSelectedTool\(toolParam\);[\s\S]{0,120}?setActiveTab\('tools'\);/, 'mcp-tool 没有走「选中工具 + 切 02」链路');
  assert.match(
    page,
    /if \(toolParam\) \{[\s\S]{0,200}?pendingStageFocus\.current = true;/,
    'mcp-tool 切台没有把焦点交给新面板（键盘/读屏用户会掉在原地）',
  );
});

test('mcp-key 等台账回来才消费，且走 locateKeyFromLedger 同一道守卫', () => {
  assert.match(page, /pendingDeepKeyRef\.current = keyParam;/, 'mcp-key 没有记入待消费 ref');
  assert.match(
    page,
    /if \(!keyId \|\| keysLoading \|\| keysFailed\) \{[\s\S]{0,60}?return;[\s\S]{0,200}?locateKeyFromLedger\(keyId\);/,
    'mcp-key 没有在台账就绪后复用 locateKeyFromLedger 守卫（空台账会把合法 key 误报成不在台账）',
  );
});
