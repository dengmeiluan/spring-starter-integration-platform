#!/usr/bin/env node
/**
 * 安装 / 探测 CLI（零依赖）。
 *
 *   infra-mcp install   打印主流 MCP 客户端的 mcpServers 配置片段（复制即用）
 *   infra-mcp probe     对服务端 /mcp 跑 initialize + tools/list，验证连通与工具面
 *
 * 环境变量：INFRA_MCP_URL（默认 http://127.0.0.1:5602/mcp）、INFRA_MCP_TOKEN。
 */
import process from 'node:process';
import { fileURLToPath } from 'node:url';

const MCP_URL = process.env.INFRA_MCP_URL || 'http://127.0.0.1:5602/mcp';
const MCP_TOKEN = process.env.INFRA_MCP_TOKEN || '';
const BRIDGE_PATH = fileURLToPath(new URL('./infra-mcp-stdio.mjs', import.meta.url));

function headers() {
  const result = {
    'content-type': 'application/json',
    accept: 'application/json, text/event-stream',
  };
  if (MCP_TOKEN) {
    result.authorization = `Bearer ${MCP_TOKEN}`;
  }
  return result;
}

async function rpc(method, params, id) {
  const response = await fetch(MCP_URL, {
    method: 'POST',
    headers: headers(),
    body: JSON.stringify({ jsonrpc: '2.0', id, method, params }),
  });
  return await response.text();
}

function installConfig() {
  const bridge = {
    command: 'node',
    args: [BRIDGE_PATH],
    env: { INFRA_MCP_URL: MCP_URL, INFRA_MCP_TOKEN: '<YOUR_MCP_TOKEN>' },
  };
  return {
    'Claude Desktop / Cursor (~/.cursor/mcp.json, claude_desktop_config.json)': {
      mcpServers: { 'infrastructure-console': bridge },
    },
    'VS Code (.vscode/mcp.json)': {
      'mcp.servers': { 'infrastructure-console': bridge },
    },
  };
}

async function probe() {
  const init = await rpc('initialize', {
    protocolVersion: '2024-11-05',
    capabilities: {},
    clientInfo: { name: 'infra-mcp-cli', version: '1.0.0' },
  }, 1);
  const tools = await rpc('tools/list', {}, 2);
  console.log('URL      :', MCP_URL);
  console.log('initialize:', init);
  console.log('tools/list:', tools);
}

const command = process.argv[2] || 'help';
if (command === 'install') {
  console.log(JSON.stringify(installConfig(), null, 2));
} else if (command === 'probe') {
  await probe();
} else {
  console.log('用法: infra-mcp <install|probe>');
  console.log('  install  打印 MCP 客户端 mcpServers 配置片段');
  console.log('  probe    验证 /mcp 连通性（initialize + tools/list）');
  console.log('环境变量: INFRA_MCP_URL, INFRA_MCP_TOKEN');
}
