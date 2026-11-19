/**
 * `call` 子命令的参数解析纯函数（2026-11-19 R22）。
 *
 * 为什么独立模块而不是写在 infra-mcp-cli.mjs 里：CLI 顶层直接执行主流程
 * （import 即执行），测试要真正调用「参数拼装」逻辑，就必须把它与副作用分离——
 * 这是零依赖 CLI 唯一能被 node:test 直接单测的形态。CLI 只 import 本模块，
 * 自身顶层结构不变（现有对账测试不受影响）。
 *
 * 命令形态：infra-mcp-cli call <url> <tool> <action> [--arg k=v ...] [--token t] [--json]
 */

/**
 * 字符串实参的宽松类型推断（CLI 语义）：
 * - 'true'/'false' → 布尔：写动作的 confirm=true 依赖它——invoker 的 requireConfirm
 *   检查 `instanceof Boolean`，传字符串 "true" 会被 -32602 拒掉；
 * - 纯整数 → 数值：pageNum/pageSize/limit 等，invoker 对字符串数字也能 parseInt，
 *   但 JSON 里数字就是数字，别让调用方多想一层；
 * - 其余原样字符串：keyword 等业务值（含 "007" 这类前导零——数字化会丢前导零）。
 */
export function coerceArgValue(raw) {
  if (raw === 'true') return true;
  if (raw === 'false') return false;
  const digits = raw.startsWith('-') ? raw.slice(1) : raw;
  if (/^-?\d+$/.test(raw) && !(digits.length > 1 && digits.startsWith('0'))) return Number(raw);
  return raw;
}

/**
 * 解析 call 子命令的 argv（argv[0] 应为 'call'，与 process.argv.slice(2) 同形）。
 * 返回 { url, tool, action, token, json, arguments }——arguments 已含路由参数 action。
 * 位置参数缺失/重复 --arg 键时抛错（消息带用法，绝不静默忽略——CLI 对人可以宽容，
 * 对脚本必须可判定）。
 */
export function parseCallArgv(argv) {
  const positional = [];
  const args = {};
  let token = '';
  let json = false;
  for (let i = 1; i < argv.length; i += 1) {
    const value = argv[i];
    if (value === '--arg') {
      const pair = argv[++i];
      if (pair === undefined || !pair.includes('=')) {
        throw new Error(`--arg 需要 k=v 形式（收到 "${pair ?? ''}"）；用法：infra-mcp-cli call <url> <tool> <action> --arg k=v --token <t>`);
      }
      const eq = pair.indexOf('=');
      const key = pair.slice(0, eq);
      const raw = pair.slice(eq + 1);
      if (!key) throw new Error(`--arg 的键不能为空（收到 "${pair}"）`);
      if (Object.prototype.hasOwnProperty.call(args, key)) {
        throw new Error(`--arg ${key} 重复给出（以最后一次为准会静默覆盖，直接报错）`);
      }
      args[key] = coerceArgValue(raw);
    } else if (value === '--token') {
      token = argv[++i] ?? '';
    } else if (value === '--json') {
      json = true;
    } else if (value.startsWith('--')) {
      throw new Error(`未知选项 ${value}；用法：infra-mcp-cli call <url> <tool> <action> --arg k=v --token <t>`);
    } else {
      positional.push(value);
    }
  }
  const [url, tool, action] = positional;
  if (!url || !tool || !action) {
    throw new Error('call 需要 <url> <tool> <action> 三个位置参数；用法：infra-mcp-cli call <url> <tool> <action> --arg k=v --token <t>');
  }
  // action 同时是路由参数（invoker 按 arguments.action 校验白名单），与业务参数合体
  return { url, tool, action, token, json, arguments: { action, ...args } };
}

/**
 * 拼装 JSON-RPC tools/call 请求体（纯函数，便于对账「发出去的报文形状」）。
 */
export function buildCallRequest(tool, args) {
  return { jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: tool, arguments: args } };
}
