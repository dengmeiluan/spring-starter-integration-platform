import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
// 2026-11-19 R22：call 参数拼装纯函数（CLI 顶层 import 即执行，故抽独立模块供测试）
import { buildCallRequest, coerceArgValue, parseCallArgv } from '../callArgs.mjs';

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
  // 2026-11-21 波9：keyPrefix 只回显 infra_mcp_ 前缀常量——原 14 会带出 4 位密钥字符，
  // probe 输出常被粘贴到 issue/聊天里。兵蚁 P2-2 收紧：无 infra_mcp_ 前缀的宿主自定
  // token，前 10 字符即密钥本体，整个回显 ***（不为无前缀形态开泄漏面）。
  assert.match(cli, /startsWith\('infra_mcp_'\) \? 'infra_mcp_…' : '\*\*\*'/,
    'keyPrefix 必须只回显前缀常量，无前缀形态整个 *** ');
});

test('P5 install/config 支持指定客户端、URL、token 与 compact surface', () => {
  assert.match(cli, /--client/, 'install 缺 --client');
  assert.match(cli, /--url/, 'install 缺 --url');
  assert.match(cli, /--token/, 'install 缺 --token');
  assert.match(cli, /surface=compact|surface/, 'config 缺 compact surface');
});

// ═══ 2026-11-19 R22：call 子命令（tools/call 试跑） ═══
// 参数拼装逻辑在独立纯函数模块 callArgs.mjs（CLI 顶层 import 即执行，无法直接 import 测），
// 这里既对账 CLI 源码（命令存在/接线），也真正执行纯函数（拼装形状/类型推断/报错语义）。

test('R22 CLI 暴露 call 子命令并接线 tools/call', () => {
  assert.match(cli, /command === 'call'/, 'CLI 缺少 call 子命令分发');
  assert.match(cli, /tools\/call/, 'call 必须发 JSON-RPC tools/call');
  assert.match(cli, /buildCallRequest|parseCallArgv/, 'call 必须复用 callArgs.mjs 的纯函数（单一事实来源）');
  assert.match(cli, /call <url> <tool> <action>/, 'usage 必须展示 call 形态');
  assert.match(cli, /process\.exitCode\s*=\s*1/, 'call 失败要能带非零退出码');
});

test('R22 parseCallArgv 拼装位置参数与 --arg 键值', () => {
  const parsed = parseCallArgv([
    'call', 'http://127.0.0.1:5602/mcp', 'infra_connections', 'list',
    '--arg', 'keyword=order', '--arg', 'pageSize=5', '--token', 't0',
  ]);
  assert.equal(parsed.url, 'http://127.0.0.1:5602/mcp');
  assert.equal(parsed.tool, 'infra_connections');
  assert.equal(parsed.action, 'list');
  assert.equal(parsed.token, 't0');
  // arguments 必须含路由参数 action——invoker 按 arguments.action 校验动作白名单
  assert.deepEqual(parsed.arguments, { action: 'list', keyword: 'order', pageSize: 5 });
});

test('R22 coerceArgValue：布尔必须真布尔（confirm 语义）、前导零字符串不数字化', () => {
  assert.equal(coerceArgValue('true'), true, "confirm='true' 字符串会被 requireConfirm 的 instanceof Boolean 拒掉");
  assert.equal(coerceArgValue('false'), false);
  assert.equal(coerceArgValue('20'), 20);
  assert.equal(coerceArgValue('007'), '007', '前导零业务值数字化会丢前导零');
  assert.equal(coerceArgValue('order-prd'), 'order-prd');
  const parsed = parseCallArgv([
    'call', 'http://h/mcp', 'infra_platform_links', 'delete',
    '--arg', 'confirm=true', '--arg', 'id=42',
  ]);
  assert.deepEqual(parsed.arguments, { action: 'delete', confirm: true, id: 42 });
});

test('R22 buildCallRequest 报文形状符合 JSON-RPC tools/call', () => {
  const request = buildCallRequest('infra_session', { action: 'session' });
  assert.equal(request.jsonrpc, '2.0');
  assert.equal(request.method, 'tools/call');
  assert.deepEqual(request.params, { name: 'infra_session', arguments: { action: 'session' } });
});

test('R22 参数形态错误报用法而非静默忽略', () => {
  assert.throws(() => parseCallArgv(['call', 'http://h/mcp']), /<url> <tool> <action>/, '缺位置参数必须报用法');
  assert.throws(() => parseCallArgv(['call', 'u', 't', 'a', '--arg', 'novalue']), /k=v/, '--arg 缺 = 必须报错');
  assert.throws(() => parseCallArgv(['call', 'u', 't', 'a', '--arg', 'k=1', '--arg', 'k=2']), /重复/, '重复键必须报错（静默覆盖是陷阱）');
  assert.throws(() => parseCallArgv(['call', 'u', 't', 'a', '--surface']), /未知选项/, 'call 不认的选项必须报错');
});
