import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
// 2026-11-19 R22：call 参数拼装纯函数（CLI 顶层 import 即执行，故抽独立模块供测试）
import { buildCallRequest, coerceArgValue, parseCallArgv } from '../callArgs.mjs';
import { CLIENTS as TEMPLATE_CLIENTS } from '../clientTemplates.mjs';

/**
 * MCP 工具契约 parity（零依赖，纯源码对账）——照搬 ES 工作台 CI 的 tool-contract parity。
 * 三条不变量：① 声明的工具面 == 派发实现；② 敏感动作默认不进工具面；③ 每个工具在文档登记。
 * 任一失真都是外部接入方踩坑的源头，必须在改动 MCP 工具时同一条提交里对账。
 */

const read = (relative) => readFileSync(fileURLToPath(new URL(relative, import.meta.url)), 'utf8');

const registry = read('../../src/main/java/io/github/dengmeiluan/infra/mcp/McpToolRegistry.java');
const invoker = read('../../src/main/java/io/github/dengmeiluan/infra/mcp/McpToolInvoker.java');
const dispatcher = read('../../src/main/java/io/github/dengmeiluan/infra/mcp/McpToolDispatcher.java');
const docs = read('../../../docs/MCP.md');
const actionArguments = read('../../src/main/java/io/github/dengmeiluan/infra/mcp/action/McpActionArguments.java');
const argumentValidator = read('../../src/main/java/io/github/dengmeiluan/infra/mcp/McpArgumentValidator.java');

const declared = [...registry.matchAll(/public static final String TOOL_[A-Z_]+ = "(infra_[a-z_]+)";/g)].map((m) => m[1]);
const toolConstMap = new Map(
  [...registry.matchAll(/public static final String (TOOL_[A-Z_]+) = "(infra_[a-z_]+)";/g)].map((m) => [m[1], m[2]]),
);
const dispatchable = [...invoker.matchAll(/McpToolRegistry\.(TOOL_[A-Z_]+)\.equals\(tool\)/g)]
  .map((m) => toolConstMap.get(m[1]))
  .filter(Boolean);

test('声明的工具面与派发实现一一对应（declared == dispatchable）', () => {
  assert.ok(declared.length >= 2, '未解析到工具声明——判据空转');
  assert.deepEqual(
    [...new Set(dispatchable)].sort(),
    [...new Set(declared)].sort(),
    'McpToolRegistry 声明的工具与 McpToolInvoker 实际派发的工具不一致',
  );
});

test('keyword、q、query 检索别名在输入 schema、动作白名单、解析器与文档中一致', () => {
  assert.match(registry, /p\.put\(\"query\", strProp\(\"Search query/);
  assert.match(actionArguments, /allowed\.contains\(\"keyword\"\) \|\| allowed\.contains\(\"q\"\)/);
  assert.match(argumentValidator, /string\(args, \"query\"\)/);
  assert.match(docs, /keyword.*q.*query/s);
});

test('McpToolInvoker 是实现稳定 dispatcher 契约的路由门面', () => {
  assert.match(invoker, /class McpToolInvoker implements McpToolDispatcher/);
  assert.doesNotMatch(invoker, /extends McpActionRuntime/);
  assert.match(dispatcher, /Object invoke\(McpPrincipal principal, String tool, String action, Map<String, Object> arguments\)/);
});

test('敏感动作默认不进 MCP 工具面（secret reveal/copy）', () => {
  assert.doesNotMatch(registry, /"(reveal|copy)"/, 'secret-reveal/copy 默认不得声明进 MCP 工具面');
});

test('每个声明的工具都在 docs/MCP.md 登记', () => {
  for (const tool of declared) {
    assert.match(docs, new RegExp('`' + tool + '`'), `${tool} 未在 docs/MCP.md 登记`);
  }
});

test('诊断工具六动作与文档一致，配置工具使用 infra_configs 唯一名称', () => {
  assert.ok(declared.includes('infra_diagnose'), 'registry 未声明 infra_diagnose');
  for (const action of ['service', 'resource', 'connection', 'triage', 'env-diff', 'blast-radius']) {
    assert.match(docs, new RegExp(`infra_diagnose\\.${action}`), `MCP.md 未记录 infra_diagnose.${action}`);
    assert.match(registry, new RegExp(`"${action}"`), `registry 未记录 infra_diagnose.${action}`);
  }
  assert.ok(declared.includes('infra_configs'), 'registry 未声明 infra_configs');
  assert.doesNotMatch(registry, /"infra_config_center"/, 'Java registry 不得包含废弃配置工具名');
  assert.doesNotMatch(docs, /infra_config_center/, 'MCP.md 不得包含废弃配置工具名');
});

test('v3.5 契约登记 census 精简投影与四套 SRE 提示词', () => {
  for (const token of ['detail', 'summary', 'full', 'onlyStale', 'compact', 'fields']) {
    assert.match(registry, new RegExp(`"${token}"`), `registry 缺少 ${token} 参数`);
  }
  for (const prompt of ['sre-incident-triage', 'env-drift-audit', 'change-blast-radius', 'connection-health-check']) {
    assert.match(docs, new RegExp(prompt), `MCP.md 未登记 ${prompt}`);
    assert.match(read('../../src/main/java/io/github/dengmeiluan/infra/mcp/McpPromptRegistry.java'), new RegExp(prompt.toUpperCase().replaceAll('-', '_')), `${prompt} 未登记 Java Prompt Registry`);
  }
  assert.match(docs, /重新探测|刷新工具列表/, 'MCP.md 缺少客户端刷新工具列表建议');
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

// ═══ 2026-11-22 波14 W-A9：客户端全链路文档+自检增强 对账 ═══
// 三组守卫：① verify-local-mcp 的桥全链必须含数据面帧；② usage 与实际行为一致
// （--surface 仅 install/config 消费，不宣称全局）；③ 包内 README 的家数/发布状态/
// 服务器键名与 CLI 名册对账——README 会随 npm 包发出去，漂移直接误导接入方。

const verify = read('../verify-local-mcp.mjs');
const readme = read('../README.md');

test('波14 verify-local-mcp 桥全链含数据面帧（tools/call infra_session）', () => {
  // 握手（initialize + tools/list）只证「协议 + 目录」可达，不证工具真执行——
  // 自检要回答「链路是不是真的通」，必须补一帧 tools/call（infra_session 无参最轻）。
  assert.match(verify, /method: 'tools\/call'/, '桥全链缺 tools/call 数据面帧');
  assert.match(verify, /name: 'infra_session'/, '数据面试跑应选 infra_session（认证即得，不依赖业务权限）');
});

test('波14 verify 数据面失败两分法：链路断记 FAIL，口径拒绝不粉饰成数据面通过', () => {
  assert.match(verify, /BRIDGE_|HTTP \\d\+/, '必须识别桥合成错误形态（HTTP 失败 / 60s 超时 = 链路断）');
  assert.match(verify, /服务端语义拒绝/, '服务端语义拒绝（握手通但调用拒）必须有独立结论分支——口径正常');
  assert.match(verify, /数据面未验证通过/, '口径拒绝的 detail 必须写明「未验证通过」——记 ok 不等于宣称数据面已验');
});

test('波14 usage 不再把 --surface 宣称为全局选项（与实际行为对齐）', () => {
  const usageBody = (cli.match(/function usage\(\) \{[\s\S]*?return ([\s\S]*?);\n\}/) ?? [])[1] ?? '';
  assert.ok(usageBody.includes('用法'), '未解析到 usage 函数体——判据空转');
  const firstLine = (usageBody.match(/'([^']*)'/) ?? [])[1] ?? '';
  assert.ok(firstLine.startsWith('用法'), 'usage 第一段应是命令总览行——判据空转');
  assert.doesNotMatch(firstLine, /--surface/, 'usage 全局位不得列 --surface：probe 静默忽略、call 报未知选项，宣称全局是误导');
  assert.match(usageBody, /--surface compact\|full/, 'install/config 行应保留 --surface 的真实用法');
  assert.match(usageBody, /仅 install\/config/, 'usage 应写明 --surface 的生效范围');
  // 行为侧对账：probe 确实不消费命令行 --surface（回显服务卡的 card.data.surface 是另一回事）
  const probeBody = (cli.match(/async function probe\(args\) \{([\s\S]*?)\n\}/) ?? [])[1] ?? '';
  assert.ok(probeBody.includes('tools/list'), '未解析到 probe 函数体——判据空转');
  assert.doesNotMatch(probeBody, /args\.surface/, 'probe 不消费 args.surface——若实现改为支持，usage 守卫须同步（反之亦然）');
});

test('波14 README 客户端家数与 CLI 名册实数对账（不写死，单一事实来源）', () => {
  const roster = TEMPLATE_CLIENTS.map((c) => c.id);
  assert.ok(roster.length >= 30, `只解析到 ${roster.length} 家名册——判据空转`);
  const claimed = (readme.match(/(\d+) 家客户端/) ?? [])[1];
  assert.ok(claimed, 'README 未写「N 家客户端」——应与 CLI 名册对账给出实数');
  assert.equal(claimed, String(roster.length), `README 写 ${claimed} 家、CLI 名册 ${roster.length} 家——漂移`);
});

test('波14 README 的 npx 段标注发布状态（未发布不得呈现为可用）', () => {
  assert.match(readme, /npx/, 'README 应保留 npx 用法示例');
  assert.match(readme, /尚未 `npm publish`|待发布/, 'npx 用法在 npm 包发布前不可用（404）——README 必须标注发布状态，与 docs/MCP.md §6.0 同款纪律');
});

test('波14 README 示例服务器键名与 CLI 统一为 infrastructure', () => {
  // CLI 名册所有片段的服务器键都是 infrastructure（mcpServers/servers/mcp.servers 下的叶子键，
  // 多数派且全量一致）；README 示例出现别的键名会让照抄的用户与 CLI/页面形态分叉。
  assert.doesNotMatch(readme, /"infrastructure-console"\s*:/, '示例的服务器键名不得用 infrastructure-console（包名是 infrastructure-console-mcp，键名与包名无关）');
});
