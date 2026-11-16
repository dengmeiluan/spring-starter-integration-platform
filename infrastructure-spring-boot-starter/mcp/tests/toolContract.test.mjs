import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * MCP 工具契约 parity（零依赖，纯源码对账）——照搬 ES 工作台 CI 的 tool-contract parity。
 * 三条不变量：① 声明的工具面 == 派发实现；② 敏感动作默认不进工具面；③ 每个工具在文档登记。
 * 任一失真都是外部接入方踩坑的源头，必须在改动 MCP 工具时同一条提交里对账。
 */

const read = (relative) => readFileSync(fileURLToPath(new URL(relative, import.meta.url)), 'utf8');

const registry = read('../../src/main/java/io/github/dengmeiluan/infra/mcp/McpToolRegistry.java');
const invoker = read('../../src/main/java/io/github/dengmeiluan/infra/mcp/McpToolInvoker.java');
const docs = read('../../../docs/MCP.md');

const declared = [...registry.matchAll(/register\("(infra_[a-z_]+)"/g)].map((m) => m[1]);
const dispatchable = [...invoker.matchAll(/"(infra_[a-z_]+)"\.equals\(tool\)/g)].map((m) => m[1]);

test('声明的工具面与派发实现一一对应（declared == dispatchable）', () => {
  assert.ok(declared.length >= 2, '未解析到工具声明——判据空转');
  assert.deepEqual(
    [...new Set(dispatchable)].sort(),
    [...new Set(declared)].sort(),
    'McpToolRegistry 声明的工具与 McpToolInvoker 实际派发的工具不一致',
  );
});

test('敏感动作默认不进 MCP 工具面（secret reveal/copy）', () => {
  assert.doesNotMatch(registry, /"(reveal|copy)"/, 'secret-reveal/copy 默认不得声明进 MCP 工具面');
});

test('每个声明的工具都在 docs/MCP.md 登记', () => {
  for (const tool of declared) {
    assert.match(docs, new RegExp('`' + tool + '`'), `${tool} 未在 docs/MCP.md 登记`);
  }
});

test('MCP.md 记录端点、协议与安全姿态', () => {
  assert.match(docs, /POST\s*\|\s*`?\/mcp`?/, 'MCP.md 未记录 POST /mcp 端点');
  assert.match(docs, /fail-closed/i, 'MCP.md 未声明 fail-closed 安全姿态');
});
