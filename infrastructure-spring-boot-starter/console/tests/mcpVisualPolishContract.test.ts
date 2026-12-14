import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { stripComments } from './helpers/sourceText.ts';
import { mcpAccessImplementationSource } from './helpers/mcpAccessSource.ts';

/**
 * MCP 接入页「机器串与读数可读性」批次的机器守卫（2026-11-20）。
 *
 * <h3>守什么</h3>
 * <ol>
 *   <li>四处 mcp-code-block 的 JSON 着色：分词走 config-center 的 jsonLineTokens
 *       （纯函数、独立单测），着色复用 .infra-ddl-token-* 既有类，零新样式；</li>
 *   <li>审计排障包七组「标签+值」分色（奇数子项 = 标签，对齐 sources.css 的 dt/dd）；</li>
 *   <li>密钥元数据告警档：到期 ≤7 天 / 失败计数非零才挂 is-warn（范式对齐 mcp-kpi.is-warn）；</li>
 *   <li>机器串 mono 锚点：白名单/权限串 chip 是要粘进宿主 yml 的值，必须有 mono；</li>
 *   <li>签发表单工具白名单的高度钳制（对齐 .mcp-tool-list 的 clamp）；</li>
 *   <li>inputSchema 前端半：类型可选、字段未到整块不渲染；</li>
 *   <li>密钥表格视图角色列的 title（裸 token 黑话要有解释）。</li>
 * </ol>
 *
 * <p>断言口径沿用 mcpAccessPageContract：读源码文本，入口统一 stripComments。
 */

const page = stripComments(
  mcpAccessImplementationSource().replace(/\r\n/g, '\n'),
);
const api = readFileSync(new URL('../src/api/mcp.ts', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
const css = readFileSync(new URL('../src/styles/mcp-tools.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n');

test('JSON 着色：分词用 config-center 的 jsonLineTokens，着色复用 infra-ddl-token-* 既有类', () => {
  assert.match(page, /import \{ jsonLineTokens \} from '[^']*features\/config-center\/configLineTokenize';/, '没有引入 jsonLineTokens 纯函数');
  assert.match(page, /className=\{`infra-ddl-token-\$\{token\.kind\}`\}/, 'token 没有映射到 infra-ddl-token-* 既有类');
  // plain 态不上类（infra-ddl-token-plain 不存在，配了就是死样式）
  assert.match(page, /token\.kind === 'plain'[\s\S]{0,80}?<React\.Fragment/, 'plain token 应走无类 Fragment');
});

test('JSON 着色：全部 JSON 代码块走共享 CodeBlock（分词在组件内，页面不再自拼）', () => {
  // 2026-11-26：容器与词法收进 CodeBlock（同一 token 类 infra-ddl-token-*）；
  // 页面只需声明 lang="json"，不允许再出现直接渲染 JSON.stringify 的单色块。
  const wrapped = page.match(/<CodeBlock lang="json"/g) ?? [];
  assert.ok(wrapped.length >= 4, `走共享 CodeBlock 的 JSON 块只有 ${wrapped.length} 处，应为 4（02 示例 / 03 配置 / 明文弹窗两段）`);
  assert.doesNotMatch(page, /className="mcp-code-block"/, '仍有私有代码块容器');
  assert.doesNotMatch(page, /<pre[^>]*>\{clientConfig\}/, '03 客户端配置块仍是单色整块文本');
});

test('审计排障包标签/值分色：奇数子项（标签）降 tertiary，对齐 sources.css 的 dt/dd 范式', () => {
  assert.match(
    css,
    /\.mcp-audit-detail-grid > span:nth-child\(odd\) \{ color: var\(--qh-text-tertiary\); \}/,
    '排障包 grid 没有按奇偶分色标签与值',
  );
});

test('元数据告警档：阈值 7 天钉死为常量，到期与失败两条件各自挂 is-warn 且 CSS 命中 KeyValueList 容器', () => {
  assert.match(page, /const KEY_EXPIRY_WARN_MS = 7 \* 24 \* 60 \* 60 \* 1000;/, '缺 7 天阈值常量（魔法数字会漂移）');
  // 2026-12-07 密钥卡片视图退役并收编至统一 ConsoleTable；检查器改走 KeyValueList 渲染到期与错误计数
  const expiryWarns = page.match(/expiresAt !== null && \w+\.expiresAt - Date\.now\(\) <= KEY_EXPIRY_WARN_MS/g) ?? [];
  assert.ok(expiryWarns.length >= 1, `检查器缺少到期 ≤7 天告警条件`);
  assert.match(page, /activeKey\.errorCount > 0 \? 'is-warn'/, '检查器错误计数没有挂告警档');
  const allCss = [
    css,
    readFileSync(new URL('../src/styles/control-plane.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n'),
    readFileSync(new URL('../src/styles/console-table.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n'),
  ].join('\n');
  assert.match(
    allCss,
    /(?:\.infra-kv-value|\.mcp-inspector)[^{]*\.is-warn[^{]*\{[^}]*color:\s*var\(--(?:qh|infra)-warning\)[^}]*font-weight:\s*600/,
    '检查器 KeyValueList 内的 .is-warn 没有匹配的 warning 色 + 600 字重 CSS 规则（当前只匹配 .mcp-lifecycle > .is-warn，导致到期/错误告警无色）',
  );
});

test('机器串 mono 锚点：白名单/权限串 chip 必须有 mono（要粘进宿主 yml 的值）', () => {
  const scopeAt = page.indexOf("inspectorTab === 'scope'");
  assert.ok(scopeAt > 0, '找不到 scope 页签');
  const scopeSlice = page.slice(scopeAt, scopeAt + 3200);
  const monoTags = scopeSlice.match(/<SemanticTag[\s\S]{0,80}?className="mcp-cell-mono"/g) ?? [];
  assert.ok(monoTags.length >= 2, `scope 页签的白名单与权限串 chip 应均挂 mcp-cell-mono，实际 ${monoTags.length} 处`);
  assert.match(
    css,
    /\.mcp-cell-mono \{[^}]*font-family: var\(--qh-mono\);/,
    '.mcp-cell-mono 缺 font-family: var(--qh-mono) 声明',
  );
});

test('scope 页签的「名 · 计数 · 写计数」拆成独立 span 节点（视觉分离）', () => {
  const scopeChip = page.indexOf('activeKey.allowedTools.length ? activeKey.allowedTools : tools.map');
  assert.ok(scopeChip > 0, '找不到 scope 页签的白名单 chip 渲染');
  const chipSlice = page.slice(scopeChip, scopeChip + 1800);
  assert.match(chipSlice, /<span className="mcp-muted">\{` · \$\{tool \? tool\.actionPolicy\.length : '—'\}`\}<\/span>/, '动作计数没有独立节点降 tertiary');
  assert.match(chipSlice, /writeCount \? <span className="mcp-muted">\{` · 写\$\{writeCount\}`\}<\/span> : null/, '写计数没有独立节点（风险信号不与只读计数混排）');
});

test('签发表单工具白名单高度钳制：对齐 .mcp-tool-list 的 clamp（不能撑到数屏高）', () => {
  assert.match(
    css,
    /\.mcp-check-grid \{[^}]*max-height: clamp\(420px, 52vh, 720px\);[^}]*overflow-y: auto/,
    'mcp-check-grid 没有视口自适应的高度上限 + 内滚',
  );
});

test('inputSchema 前端半：类型字段可选，字段未到时参数定义整块不渲染', () => {
  assert.match(api, /inputSchema\?: Record<string, unknown>;/, 'McpToolRow 缺可选 inputSchema 字段');
  assert.match(page, /const schema = activeTool\?\.inputSchema;/, '页面没有读 activeTool.inputSchema');
  assert.match(page, /if \(!schema \|\| typeof schema !== 'object'\) \{[\s\S]{0,40}?return \[\];/, '字段未到没有降级成空数组（整块不渲染的依据）');
  assert.match(page, /inputSchemaProps\.length > 0 \? \(/, '参数定义表没有按「有属性才渲染」门控');
  // 必填/可选语义档复用提示词参数 chip 的 warning/neutral，不自造第二套颜色
  assert.match(page, /tone=\{prop\.required \? 'warning' : 'neutral'\}/, 'required 徽标没有复用 SemanticTag warning/neutral 档');
  assert.match(page, /className="mcp-cell-mono"[\s\S]{0,120}?\{prop\.name\}/, '参数名没有走 mono 阅读锚点');
});

test('密钥表格视图角色列有 title（裸角色 token 是黑话，悬停要能解释）', () => {
  // 2026-12-01 收编 ConsoleTableSurface：td 不再带 data-label，改以列声明锚切片。
  const roleCell = page.indexOf("key: 'role'");
  assert.ok(roleCell > 0, '找不到表格视图角色列');
  const roleSlice = page.slice(roleCell, roleCell + 500);
  assert.match(roleSlice, /<SemanticTag tone="neutral" title=\{/, '角色 chip 没有挂 title');
});
