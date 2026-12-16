import assert from 'node:assert/strict';
import test from 'node:test';

import {
  CLIENTS,
  buildCurlProbeCommand,
  downloadSpecForClientConfig,
  generateClientConfig,
  recommendPermissionsForTools,
  resolveMcpEndpointUrl,
} from '../src/pages/mcp/clientConfigGenerator.ts';
import { normalizeContextPath } from '../src/api/contextPath.ts';

test('33 家客户端配置与 mcp/clientTemplates.mjs 单源一致，所有 JSON 产物可严格 JSON.parse 且无注释', () => {
  assert.equal(CLIENTS.length, 33, `预期 33 家客户端，实际 ${CLIENTS.length}`);
  const endpointUrl = 'https://infra.example.com/app/infra/mcp';
  for (const client of CLIENTS) {
    const out = generateClientConfig({
      clientId: client.id,
      endpointUrl,
      token: 'mcp_test_secret_token',
      authMode: 'bearer',
    });
    assert.ok(out.content.trim().length > 0, `${client.id} 生成配置为空`);
    if (out.format === 'json') {
      assert.doesNotMatch(out.content, /^\s*\/\//m, `${client.id} JSON 产物含非法 // 注释`);
      assert.doesNotThrow(() => JSON.parse(out.content), `${client.id} JSON.parse 失败`);
    }
    const dl = downloadSpecForClientConfig(out);
    assert.ok(dl.filename.endsWith(out.extension), `${client.id} 下载文件名 ${dl.filename} 与后缀 ${out.extension} 不一致`);
  }
});

test('VS Code 用 servers 根键，x-mcp-token 鉴权模式输出 X-Mcp-Token，零 clone curl 含协议版本头', () => {
  const endpointUrl = 'https://infra.example.com/app/infra/mcp';
  const vscode = generateClientConfig({
    clientId: 'vscode',
    endpointUrl,
    token: 'tok_vsc',
    authMode: 'x-mcp-token',
  });
  const parsed = JSON.parse(vscode.content);
  assert.ok(parsed.servers?.infrastructure, 'VS Code 必须输出 servers 根键');
  assert.equal(parsed.servers.infrastructure.headers['X-Mcp-Token'], 'tok_vsc');
  assert.equal(parsed.servers.infrastructure.headers.Authorization, undefined);

  const codex = generateClientConfig({
    clientId: 'codex',
    endpointUrl,
    token: 'tok_codex',
    authMode: 'bearer',
  });
  const codexDl = downloadSpecForClientConfig(codex);
  assert.equal(codexDl.extension, '.toml');
  assert.ok(codexDl.filename.endsWith('.toml'), 'Codex 下载必须使用 .toml 而非 .json');

  const curl = buildCurlProbeCommand({ endpointUrl, token: 'tok_curl', authMode: 'x-mcp-token' });
  assert.match(curl, /curl -sS -X POST/);
  assert.match(curl, /MCP-Protocol-Version:\s*2025-06-18/);
  assert.match(curl, /X-Mcp-Token:\s*tok_curl/);
});

test('resolveContextPath 与 resolveMcpEndpointUrl 防止 /portal/infra/infra/mcp 双拼', () => {
  assert.equal(normalizeContextPath('/portal/infra/console/mcp'), '/portal/infra');
  assert.equal(normalizeContextPath('/portal/infra/infra/console/mcp'), '/portal/infra');
  assert.equal(normalizeContextPath('/portal/infrastructure-console/index.html'), '/portal');
  assert.equal(normalizeContextPath('/console/mcp'), '');
  assert.equal(normalizeContextPath('/'), '');

  assert.equal(
    resolveMcpEndpointUrl('https://infra.example.com', '/app/infra', '/mcp'),
    'https://infra.example.com/app/infra/mcp',
  );
  assert.equal(
    resolveMcpEndpointUrl('https://infra.example.com', '/app/infra', '/app/infra/mcp'),
    'https://infra.example.com/app/infra/mcp',
  );
  assert.equal(
    resolveMcpEndpointUrl('https://infra.example.com', '/app/infra', '/infra/mcp'),
    'https://infra.example.com/app/infra/mcp',
  );
  assert.equal(
    resolveMcpEndpointUrl('https://infra.example.com', '/app/infra/', 'mcp'),
    'https://infra.example.com/app/infra/mcp',
  );
});

test('工具组自动推荐权限串与写总闸标记（v2 12 工具读写分离）', () => {
  const ro = recommendPermissionsForTools(['infra_connections', 'infra_configs']);
  assert.equal(ro.requiresWriteGate, false);
  assert.deepEqual(ro.permissions, ['infra:connection:view', 'infra:config:view']);

  const topo = recommendPermissionsForTools(['infra_topology']);
  assert.equal(topo.requiresWriteGate, false);
  assert.ok(topo.permissions.includes('infra:connection:view'));
  assert.ok(topo.permissions.includes('infra:config:view'));
  assert.ok(topo.permissions.includes('infra:resource-locator:view'));

  const cfgWrite = recommendPermissionsForTools(['infra_config_write']);
  assert.equal(cfgWrite.requiresWriteGate, true);
  assert.ok(cfgWrite.permissions.includes('infra:config:write'));
  assert.ok(cfgWrite.permissions.includes('infra:config:view'));

  const opsWrite = recommendPermissionsForTools(['infra_ops_write']);
  assert.equal(opsWrite.requiresWriteGate, true);
  assert.ok(opsWrite.permissions.includes('infra:connection:refresh'));
  assert.ok(opsWrite.permissions.includes('infra:resource-locator:config'));

  const adminWrite = recommendPermissionsForTools(['infra_admin_write']);
  assert.equal(adminWrite.requiresWriteGate, true);
  assert.ok(adminWrite.permissions.includes('infra:mcp:key:manage-all'));
  assert.ok(adminWrite.permissions.includes('infra:mcp:key:issue'));
  assert.ok(adminWrite.permissions.includes('infra:mcp:key:revoke'));
});
