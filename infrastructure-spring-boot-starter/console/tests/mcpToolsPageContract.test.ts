import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * MCP 工具面页的机器守卫。
 *
 * 这一页的全部价值在于「让一条硬不变量可见」，所以它自己必须遵守三条：
 * ① 永不回显 token；② 生产写必须显示为「禁止」而不是「建议」；
 * ③ 关闭态与失败态必须如实说明（空面板会被读成「没有 key」）。
 */

const page = readFileSync(new URL('../src/pages/McpToolsPage.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const api = readFileSync(new URL('../src/api/mcp.ts', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const app = readFileSync(new URL('../src/ConsoleApp.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const css = readFileSync(new URL('../src/styles/mcp-tools.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n');

test('数据只来自公开的只读端点，页面不写任何 MCP 配置', () => {
  assert.match(api, /'\/infrastructure\/mcp\/overview'/);
  assert.match(page, /getMcpOverview\(\)/);
  assert.doesNotMatch(page, /request\.(post|put|delete|patch)/);
  assert.doesNotMatch(page, /token\s*[:=]\s*['"]/, '页面里不得出现硬编码 token');
});

test('永不回显 token：只显示「已配置 / 未配置」', () => {
  // 面板本身是 HTTP 端点，回显一次就等于把认证面复制进浏览器历史
  assert.match(page, /key\.tokenConfigured/);
  assert.doesNotMatch(page, /\{key\.token\}/);
  assert.doesNotMatch(api, /^\s*token\??:/m, 'API 类型里不该有 token 字段（后端也不下发）');
});

test('生产写是「禁止」而不是「建议」：措辞与徽标都硬', () => {
  assert.match(page, /const PRODUCTION_WRITE_LABEL = '生产写禁止'/);
  assert.match(page, /is-blocked">\{PRODUCTION_WRITE_LABEL\}/);
  assert.match(page, /硬策略，不是配置项/);
  // 不得出现「建议 / 尽量 / 谨慎」这类软化词——软一级运维就会去试
  assert.doesNotMatch(page, /建议不要|尽量避免生产写/);
});

test('关闭态与失败态如实说明，不渲染成空面板', () => {
  assert.match(page, /!overview\.enabled[\s\S]{0,400}?MCP 服务未启用/);
  assert.match(page, /infrastructure\.mcp\.enabled=false/);
  // 失败必须带原因并可重试
  assert.match(page, /loadFailed[\s\S]{0,200}?MCP 配置读取失败/);
  assert.match(page, /onClick=\{\(\) => void load\(\)\}/);
  // 空 key 清单要说明「任何请求都会 401」，而不是留白
  assert.match(page, /fail-closed/);
});

test('权限四态各有落点，且用独立权限串', () => {
  assert.match(page, /const VIEW_PERMISSION = 'infra:mcp:overview'/);
  assert.match(page, /未建立控制台会话/);
  assert.match(page, /infra-state-loading/);
  assert.match(page, /会话或权限状态不可用/);
  assert.match(page, /无 MCP 配置查看权限/);
});

test('可写但非生产：把三条写禁令的判定依据写进界面', () => {
  assert.match(page, /连接刷新必须显式限定非生产环境/);
  assert.match(page, /实际所在位置/);
  assert.match(page, /既有行或目标环境落在生产即拒绝/);
});

test('壳层登记了 MCP 路由与左轨导航项', () => {
  assert.match(app, /'#\/mcp'/);
  assert.match(app, /MCP 工具面/);
  assert.match(app, /McpToolsPage/);
  const imports = app.split('\n').filter((line) => /^import\s+'\.\/styles\//.test(line));
  const mcpAt = imports.findIndex((line) => line.includes('mcp-tools.css'));
  const polishAt = imports.findIndex((line) => line.includes('polish.css'));
  assert.ok(mcpAt >= 0 && polishAt >= 0 && mcpAt < polishAt, 'mcp-tools.css 未接进固定级联序');
});

test('样式：目录表同皮肤、窄视口两行制、零硬编码色', () => {
  assert.match(css, /\.mcp-tools-table \{/);
  assert.match(css, /\.mcp-tools-row\.is-head \{/);
  assert.match(css, /\.mcp-tools-flag:focus-visible/);
  assert.match(css, /@media \(max-width: 760px\) \{[\s\S]{0,200}?\.mcp-tools-row/);
  assert.doesNotMatch(css, /#[0-9a-fA-F]{6}/, 'mcp-tools.css 出现硬编码色，请走语义令牌');
});
