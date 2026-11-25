#!/usr/bin/env node
/**
 * stdio → HTTP 桥（零依赖）。
 *
 * 本地 MCP 客户端用 stdio 说话；本桥把每一行 JSON-RPC 转发到服务端 streamable-HTTP 端点
 * （INFRA_MCP_URL，默认 http://127.0.0.1:5602/mcp），带 Authorization: Bearer INFRA_MCP_TOKEN。
 * - 通知（无 id）服务端回 202 空体 → 本桥不回写。
 * - streamable-HTTP 若返回 SSE（data: 行），抽最后一条 data 回写。
 * - HTTP 非 2xx / 请求异常 / 超时：合成 JSON-RPC error（-32603）回写（通知无 id 不回写），
 *   保证客户端看到的是可读错误而不是 Spring 错误 JSON 或 Connection closed。
 *
 * 2026-11-23 v3.3 三处修正（对应「请求可取消 / 3 分钟硬断 / 不要堵塞等待」）：
 *   ① 并发转发：旧实现把每行排队（chain = chain.then），长任务会堵死 ping/tools/list；
 *   ② 超时 60s → 195s：服务端软预算 2s 转异步、硬上限 3 分钟，桥必须 ≥ 服务端硬上限，
 *      否则桥先掐断而服务端还在跑，两边真相不一致；
 *   ③ 转发取消：客户端发 notifications/cancelled 时，桥先中断自己的在飞 HTTP，再转发通知。
 *
 * 环境变量：INFRA_MCP_URL、INFRA_MCP_TOKEN、INFRA_MCP_TIMEOUT_MS（默认 195000）。
 */
import process from 'node:process';
import readline from 'node:readline';

const MCP_URL = process.env.INFRA_MCP_URL || 'http://127.0.0.1:5602/mcp';
const MCP_TOKEN = process.env.INFRA_MCP_TOKEN || '';
/** 桥超时必须 >= 服务端 3 分钟硬上限（+15s 余量）。 */
const BRIDGE_TIMEOUT_MS = Number(process.env.INFRA_MCP_TIMEOUT_MS || 195_000);
/** 在飞请求：id 文本 -> AbortController（取消时中断本桥的 HTTP 连接）。 */
const inFlight = new Map();

/** JSON-RPC id 的规范文本（与服务端 notificationRequestId 同口径）。 */
function idKey(id) {
  if (id === undefined || id === null) {
    return null;
  }
  return typeof id === 'string' ? id : JSON.stringify(id);
}

function extractPayload(text) {
  if (!text) {
    return '';
  }
  if (/^event:/m.test(text) || /^data:/m.test(text)) {
    const dataLines = text
      .split('\n')
      .filter((line) => line.startsWith('data:'))
      .map((line) => line.slice(5).trim())
      .filter(Boolean);
    return dataLines.length ? dataLines[dataLines.length - 1] : '';
  }
  return text;
}

/** 通知类转发：不等响应、失败不回写（通知本就没有响应体）。 */
function postFireAndForget(payload, headers) {
  fetch(MCP_URL, { method: 'POST', headers, body: payload })
    .then((response) => response.text())
    .catch(() => {
      /* 通知失败不阻断客户端 */
    });
}

/** 合成 JSON-RPC error 回写（仅当原请求有 id）。 */
function writeError(id, code, message) {
  if (id === undefined || id === null) {
    return;
  }
  process.stdout.write(JSON.stringify({
    jsonrpc: '2.0',
    id,
    error: { code, message },
  }) + '\n');
}

async function forward(line) {
  const payload = line.trim();
  if (!payload) {
    return;
  }
  let message;
  try {
    message = JSON.parse(payload);
  } catch {
    return;
  }
  const headers = {
    'content-type': 'application/json',
    accept: 'application/json, text/event-stream',
    // 2026-11-25：逐请求短连接。stdio 桥的调用频率是「人问一句、Agent 转一次」，
    // 复用收益远小于风险——keep-alive 套接字留在事件循环里，MCP 客户端关 stdin 后
    // 进程退出时会在 Windows SEA 下触发 libuv 断言
    // （Assertion failed: !(handle->flags & UV_HANDLE_CLOSING), src\winsync.c）。
    // 实测：加这一行后同一条退出路径不再崩溃。
    connection: 'close',
  };
  if (MCP_TOKEN) {
    headers.authorization = `Bearer ${MCP_TOKEN}`;
  }

  // ① 客户端取消：中断本桥在飞 HTTP + 转发通知（服务端据此停数据面工作）。
  if (message && message.method === 'notifications/cancelled') {
    const target = idKey(message.params && message.params.requestId);
    const controller = target === null ? null : inFlight.get(target);
    if (controller) {
      try {
        controller.abortController.abort();
      } catch {
        /* 已结束 */
      }
      inFlight.delete(target);
    }
    postFireAndForget(payload, headers);
    return;
  }

  const key = idKey(message && message.id);
  const abortController = new AbortController();
  if (key !== null) {
    inFlight.set(key, { abortController });
  }
  const timer = setTimeout(() => abortController.abort(), BRIDGE_TIMEOUT_MS);
  try {
    const response = await fetch(MCP_URL, {
      method: 'POST',
      headers,
      body: payload,
      signal: abortController.signal,
    });
    const raw = await response.text();
    if (!response.ok) {
      // HTTP 层失败（401/403/500 的 Spring 错误 JSON）不是 JSON-RPC 形状，不能原样回写：
      // 严格客户端（如 ZCode）只显示 Connection closed，排障无从下手。
      writeError(message && message.id, -32603,
        `HTTP ${response.status}: ${raw.replace(/\s+/g, ' ').trim().slice(0, 120)}`);
      return;
    }
    const body = extractPayload(raw);
    if (body) {
      process.stdout.write(body + '\n');
    }
  } catch (error) {
    const clientCancelled = error && error.name === 'AbortError' && abortController.signal.reason === 'client-cancel';
    const timedOut = error && (error.name === 'TimeoutError' || error.name === 'AbortError');
    writeError(message && message.id,
      clientCancelled ? -32800 : -32603,
      clientCancelled
        ? 'REQUEST_CANCELLED: 客户端已取消，桥已中断本次转发'
        : `${timedOut ? `BRIDGE_TIMEOUT(${Math.round(BRIDGE_TIMEOUT_MS / 1000)}s)` : 'BRIDGE_ERROR'}: ${error.message}`);
  } finally {
    clearTimeout(timer);
    if (key !== null) {
      inFlight.delete(key);
    }
  }
}

const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
const pending = [];
rl.on('line', (line) => {
  // ② 并发转发（不再排队）：长任务不得堵住 ping / tools/list 等其它请求。
  pending.push(forward(line));
});
rl.on('close', () => {
  Promise.allSettled(pending).then(() => {
    // 客户端关 stdin = 会话结束。**不要直接 process.exit()**：Windows SEA 下
    // 与 undici 仍在地板上的套接字收尾撞车会触发 libuv 断言（实测 async.c:76），
    // 用户看到的是崩溃弹窗而不是「正常退出」。改为「让循环自然排空 + 兜底强制退出」。
    process.exitCode = 0;
    try { process.stdin.destroy(); } catch { /* 已关闭 */ }
    const hardStop = setTimeout(() => process.exit(0), 1500);
    hardStop.unref();
  });
});