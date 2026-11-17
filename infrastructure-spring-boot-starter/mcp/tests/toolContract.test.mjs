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

const cli = read('../infra-mcp-cli.mjs');


test('P5 CLI 暴露五个稳定子命令与 JSON 输出开关', () => {
  for (const command of ['list', 'detect', 'probe', 'install', 'config']) {
    assert.match(cli, new RegExp(`command === ['"]${command}['"]`), `CLI 缺少 ${command} 子命令`);
  }
  assert.match(cli, /--json|jsonOutput/, 'CLI 缺少 --json 机器输出路径');
});

test('P5 detect 输出 commandFound/configFound/installed 三个诚实字段', () => {
  assert.match(cli, /commandFound/, 'detect 缺 commandFound');
  assert.match(cli, /configFound/, 'detect 缺 configFound');
  assert.match(cli, /installed/, 'detect 缺 installed');
  assert.match(cli, /null/, 'detect 必须允许 installed=null 表示配置无法解析');
  assert.match(cli, /kind === 'remote'|kind !== 'remote'/, 'detect 必须区分没有官方配置路径的远程客户端');
});

test('P5 probe 失败返回非零且成功输出协议/工具数/key 角色', () => {
  assert.match(cli, /process\.exitCode\s*=\s*1|process\.exit\(1\)/, 'probe 失败没有非零退出语义');
  assert.match(cli, /protocolVersion|protocol/, 'probe 缺协议输出');
  assert.match(cli, /toolCount|tools/, 'probe 缺工具数输出');
  assert.match(cli, /role|keyPrefix|key/, 'probe 缺 key 身份输出');
});

test('P5 install/config 支持指定客户端、URL、token 与 compact surface', () => {
  assert.match(cli, /--client/, 'install 缺 --client');
  assert.match(cli, /--url/, 'install 缺 --url');
  assert.match(cli, /--token/, 'install 缺 --token');
  assert.match(cli, /surface=compact|surface/, 'config 缺 compact surface');
});
