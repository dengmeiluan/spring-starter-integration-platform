#!/usr/bin/env node
/**
 * stdio → HTTP 桥（零依赖）。
 *
 * 本地 MCP 客户端用 stdio 说话；本桥把每一行 JSON-RPC 转发到服务端 streamable-HTTP 端点
 * （INFRA_MCP_URL，默认 http://127.0.0.1:5602/mcp），带 Authorization: Bearer INFRA_MCP_TOKEN。
 * - 通知（无 id）服务端回 202 空体 → 本桥不回写。
 * - streamable-HTTP 若返回 SSE（data: 行），抽最后一条 data 回写。
 * 环境变量：INFRA_MCP_URL、INFRA_MCP_TOKEN。
 */
import process from 'node:process';
import readline from 'node:readline';

const MCP_URL = process.env.INFRA_MCP_URL || 'http://127.0.0.1:5602/mcp';
const MCP_TOKEN = process.env.INFRA_MCP_TOKEN || '';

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
  };
  if (MCP_TOKEN) {
    headers.authorization = `Bearer ${MCP_TOKEN}`;
  }
  try {
    const response = await fetch(MCP_URL, { method: 'POST', headers, body: payload });
    const body = extractPayload(await response.text());
    if (body) {
      process.stdout.write(body + '\n');
    }
  } catch (error) {
    if (message && message.id !== undefined && message.id !== null) {
      process.stdout.write(JSON.stringify({
        jsonrpc: '2.0',
        id: message.id,
        error: { code: -32603, message: `BRIDGE_ERROR: ${error.message}` },
      }) + '\n');
    }
  }
}

const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity });
let chain = Promise.resolve();
rl.on('line', (line) => {
  chain = chain.then(() => forward(line));
});
rl.on('close', () => {
  chain.then(() => process.exit(0));
});
