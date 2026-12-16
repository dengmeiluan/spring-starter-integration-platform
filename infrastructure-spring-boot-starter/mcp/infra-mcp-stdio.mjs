#!/usr/bin/env node
/**
 * stdio → HTTP 桥（零依赖）。
 *
 * 修复 3 处运行时缺陷：
 *   1) notifications/cancelled 显式传递 abort('client-cancel')，不再误报 BRIDGE_TIMEOUT；
 *   2) HTTP 429 透传服务端 JSON-RPC error 与 Retry-After 秒数，不吞成通用 -32603；
 *   3) pending 改用 Set 并在 finally 中删除，彻底消除长会话内存泄漏；
 *   4) 支持 INFRA_MCP_AUTH_MODE=x-mcp-token（兼容剥离 Authorization 头的网关）。
 */
import process from 'node:process';
import readline from 'node:readline';

const MCP_URL = process.env.INFRA_MCP_URL || 'http://127.0.0.1:5602/mcp';
const MCP_TOKEN = process.env.INFRA_MCP_TOKEN || '';
const AUTH_MODE = (process.env.INFRA_MCP_AUTH_MODE || 'bearer').toLowerCase();
const BRIDGE_TIMEOUT_MS = Number(process.env.INFRA_MCP_TIMEOUT_MS || 195_000);
const inFlight = new Map();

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

function postFireAndForget(payload, headers) {
  fetch(MCP_URL, { method: 'POST', headers, body: payload })
    .then((response) => response.text())
    .catch(() => {
      /* 通知失败不阻断客户端 */
    });
}

function writeError(id, code, message, data) {
  if (id === undefined || id === null) {
    return;
  }
  const error = { code, message };
  if (data !== undefined && data !== null) {
    error.data = data;
  }
  process.stdout.write(JSON.stringify({
    jsonrpc: '2.0',
    id,
    error,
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
    accept: 'application/json',
    'mcp-protocol-version': '2025-06-18',
    connection: 'close',
  };
  if (MCP_TOKEN) {
    if (AUTH_MODE === 'x-mcp-token') {
      headers['x-mcp-token'] = MCP_TOKEN;
    } else {
      headers.authorization = `Bearer ${MCP_TOKEN}`;
    }
  }

  // ① 客户端取消：传入 'client-cancel' 原因中断本桥 HTTP，并转发通知到服务端
  if (message && message.method === 'notifications/cancelled') {
    const target = idKey(message.params && message.params.requestId);
    const controller = target === null ? null : inFlight.get(target);
    if (controller) {
      try {
        controller.abortController.abort('client-cancel');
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
  const timer = setTimeout(() => abortController.abort('bridge-timeout'), BRIDGE_TIMEOUT_MS);
  try {
    const response = await fetch(MCP_URL, {
      method: 'POST',
      headers,
      body: payload,
      signal: abortController.signal,
    });
    const raw = await response.text();
    if (!response.ok) {
      // ② HTTP 429 保留服务端 JSON-RPC error 与 Retry-After，绝不吞成通用 -32603
      if (response.status === 429) {
        const retryHeader = response.headers.get('retry-after');
        const retryAfter = retryHeader && /^\d+$/.test(retryHeader.trim()) ? Number(retryHeader.trim()) : 5;
        try {
          const parsed = JSON.parse(raw);
          if (parsed && parsed.jsonrpc === '2.0' && parsed.error) {
            parsed.error.data = { ...(parsed.error.data || {}), retryAfter };
            process.stdout.write(JSON.stringify(parsed) + '\n');
            return;
          }
        } catch {
          /* fall through to synthesized -32029 */
        }
        writeError(message && message.id, -32029,
          `RATE_LIMITED (HTTP 429): retry after ${retryAfter}s`, { retryAfter });
        return;
      }
      writeError(message && message.id, -32603,
        `HTTP ${response.status}: ${raw.replace(/\s+/g, ' ').trim().slice(0, 160)}`);
      return;
    }
    const body = extractPayload(raw);
    if (body) {
      process.stdout.write(body + '\n');
    }
  } catch (error) {
    const clientCancelled = abortController.signal.reason === 'client-cancel'
      || error === 'client-cancel'
      || (error && error.name === 'AbortError' && abortController.signal.reason === 'client-cancel');
    const timedOut = abortController.signal.reason === 'bridge-timeout'
      || (error && (error.name === 'TimeoutError' || error.name === 'AbortError'));
    writeError(message && message.id,
      clientCancelled ? -32800 : -32603,
      clientCancelled
        ? 'REQUEST_CANCELLED: 客户端已取消，桥已中断本次转发'
        : `${timedOut ? `BRIDGE_TIMEOUT(${Math.round(BRIDGE_TIMEOUT_MS / 1000)}s)` : 'BRIDGE_ERROR'}: ${error && error.message ? error.message : String(error)}`);
  } finally {
    clearTimeout(timer);
    if (key !== null) {
      inFlight.delete(key);
    }
  }
}

const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
const pending = new Set();
rl.on('line', (line) => {
  // ③ Set 跟踪在飞请求并在结束后移除，避免长会话内存泄漏
  const task = forward(line).finally(() => pending.delete(task));
  pending.add(task);
});
rl.on('close', () => {
  Promise.allSettled([...pending]).then(() => {
    process.exitCode = 0;
    try { process.stdin.destroy(); } catch { /* 已关闭 */ }
    const hardStop = setTimeout(() => process.exit(0), 1500);
    hardStop.unref();
  });
});
