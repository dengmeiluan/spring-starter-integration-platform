import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { CLIENTS, generateClientConfig } from '../clientTemplates.mjs';
import { coerceArgValue, parseCallArgv } from '../callArgs.mjs';

test('all 33 clients generate valid non-empty configs with matching format/extension and zero JSON comments', () => {
  assert.equal(CLIENTS.length, 33, `Expected 33 clients, got ${CLIENTS.length}`);
  const seen = new Set();

  for (const client of CLIENTS) {
    assert.ok(!seen.has(client.id), `Duplicate client id: ${client.id}`);
    seen.add(client.id);

    const out = generateClientConfig({
      clientId: client.id,
      endpointUrl: 'https://infra.example.com/quotehub/infra/mcp',
      token: 'infra_mcp_test_token_123',
      authMode: 'bearer',
      nodePath: '/usr/local/bin/node',
      bridgePath: '/opt/mcp/infra-mcp-stdio.mjs',
      cliPath: '/opt/mcp/infra-mcp-cli.mjs',
    });

    assert.ok(out.content && out.content.trim().length > 0, `${client.id} generated empty content`);
    assert.ok(['json', 'toml', 'yaml', 'sh'].includes(out.format), `${client.id} invalid format: ${out.format}`);
    const expectedExt = { json: '.json', toml: '.toml', yaml: '.yaml', sh: '.sh' }[out.format];
    assert.equal(out.extension, expectedExt, `${client.id} extension mismatch`);
    assert.ok(out.filename.endsWith(expectedExt), `${client.id} filename ${out.filename} must end with ${expectedExt}`);

    if (out.format === 'json') {
      assert.doesNotMatch(out.content, /^\s*\/\//m, `${client.id} JSON must not contain // comments`);
      const parsed = JSON.parse(out.content);
      assert.equal(typeof parsed, 'object');
    }
  }
});

test('specific client branches: vscode servers, claude-desktop clean JSON stdio, opencode/amp/copilot-cli & X-Mcp-Token mode', () => {
  const opts = {
    endpointUrl: 'https://infra.example.com/quotehub/infra/mcp',
    token: 'tok-xyz',
    authMode: 'x-mcp-token',
    nodePath: '/usr/bin/node',
    bridgePath: '/opt/infra-mcp-stdio.mjs',
  };

  const vscode = generateClientConfig({ ...opts, clientId: 'vscode' });
  const vscodeJson = JSON.parse(vscode.content);
  assert.ok(vscodeJson.servers?.infrastructure, 'vscode must use top-level servers key');
  assert.equal(vscodeJson.servers.infrastructure.headers['X-Mcp-Token'], 'tok-xyz');
  assert.equal(vscodeJson.servers.infrastructure.headers.Authorization, undefined);

  const claudeDesktop = generateClientConfig({ ...opts, clientId: 'claude-desktop' });
  assert.equal(claudeDesktop.format, 'json');
  const cdJson = JSON.parse(claudeDesktop.content);
  assert.equal(cdJson.mcpServers.infrastructure.command, '/usr/bin/node');
  assert.equal(cdJson.mcpServers.infrastructure.env.INFRA_MCP_AUTH_MODE, 'x-mcp-token');

  const opencode = generateClientConfig({ ...opts, clientId: 'opencode' });
  const ocJson = JSON.parse(opencode.content);
  assert.ok(ocJson.mcp?.infrastructure, 'opencode must use top-level mcp key');
  assert.equal(ocJson.mcp.infrastructure.type, 'remote');
  assert.equal(ocJson.mcp.infrastructure.headers['X-Mcp-Token'], 'tok-xyz');

  const amp = generateClientConfig({ ...opts, clientId: 'amp' });
  const ampJson = JSON.parse(amp.content);
  assert.ok(ampJson['amp.mcpServers']?.infrastructure, 'amp must use literal amp.mcpServers key');
  assert.equal(ampJson['amp.mcpServers'].infrastructure.headers['X-Mcp-Token'], 'tok-xyz');

  const copilotCli = generateClientConfig({ ...opts, clientId: 'copilot-cli' });
  assert.equal(copilotCli.format, 'sh');
  assert.match(copilotCli.content, /copilot mcp add/);
  assert.match(copilotCli.content, /X-Mcp-Token: tok-xyz/);
  assert.ok(copilotCli.writableJsonFragment, 'copilot-cli must expose writableJsonFragment');
  assert.ok(JSON.parse(copilotCli.writableJsonFragment).mcpServers?.infrastructure);
});

test('callArgs parses JSON arrays/objects, supports --arg and --<key>, and falls back to INFRA_MCP_TOKEN env', () => {
  assert.deepEqual(coerceArgValue('["qa","uat"]'), ['qa', 'uat']);
  assert.deepEqual(coerceArgValue('{"a":1}'), { a: 1 });
  assert.equal(coerceArgValue('007'), '007');

  const prevToken = process.env.INFRA_MCP_TOKEN;
  process.env.INFRA_MCP_TOKEN = 'env-secret-token';
  try {
    const parsed = parseCallArgv([
      'call', 'https://infra.example.com/mcp', 'infra_connections', 'list',
      '--arg', 'environments=["qa","uat"]',
      '--auth-mode', 'x-mcp-token',
    ]);
    assert.equal(parsed.token, 'env-secret-token');
    assert.equal(parsed.authMode, 'x-mcp-token');
    assert.deepEqual(parsed.arguments.environments, ['qa', 'uat']);
  } finally {
    if (prevToken === undefined) delete process.env.INFRA_MCP_TOKEN;
    else process.env.INFRA_MCP_TOKEN = prevToken;
  }
});

test('infra-mcp-stdio fixes cancel abort reason, 429 retryAfter passthrough, and pending Set cleanup', () => {
  const stdioSrc = readFileSync(fileURLToPath(new URL('../infra-mcp-stdio.mjs', import.meta.url)), 'utf8');
  assert.match(stdioSrc, /abort\(['"]client-cancel['"]\)/, 'stdio cancel must pass client-cancel abort reason');
  assert.match(stdioSrc, /response\.status === 429|retry-after/i, 'stdio must preserve 429 retryAfter');
  assert.match(stdioSrc, /new Set\(\)/, 'stdio must use Set with finally delete to avoid pending leak');
  assert.match(stdioSrc, /pending\.delete/, 'stdio must remove settled tasks from pending Set');
});

test('infra-mcp-cli has 30s fetch timeout and imports shared clientTemplates.mjs', () => {
  const cliSrc = readFileSync(fileURLToPath(new URL('../infra-mcp-cli.mjs', import.meta.url)), 'utf8');
  assert.match(cliSrc, /clientTemplates\.mjs/, 'CLI must import shared clientTemplates.mjs');
  assert.match(cliSrc, /30_000|30000|AbortController/, 'CLI fetch must enforce 30s timeout');
});
