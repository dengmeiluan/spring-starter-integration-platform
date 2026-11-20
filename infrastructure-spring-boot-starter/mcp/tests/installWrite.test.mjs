import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

/**
 * 2026-11-21 install --write / detect 增强战役的落盘测试。
 *
 * CLI 顶层 import 即执行主流程（callArgs.mjs 头注释的同一结论），无法直接 import 单测，
 * 所以用子进程跑真 CLI。全部路径经 HOME/USERPROFILE/APPDATA 重定向到临时目录
 * （os.homedir() 在 win32 跟随 USERPROFILE、在 POSIX 跟随 HOME，claude-desktop 的
 * APPDATA 同理），cwd 级配置（.vscode/.mcp.json 等）也把 cwd 指到临时工程——绝不碰真实用户配置。
 */

const CLI = fileURLToPath(new URL('../infra-mcp-cli.mjs', import.meta.url));

function runCli(argv, home, cwd, extraEnv = {}) {
  // INFRA_MCP_TOKEN 钉成固定值：开发者 shell 里真 export 过的 token 不得泄漏进子进程，
  // token 的有无必须在测试里显式控制（无 token 用例经 extraEnv 置空覆盖）。
  const env = {
    ...process.env,
    INFRA_MCP_TOKEN: 'unit-test-token',
    HOME: home,
    USERPROFILE: home,
    APPDATA: join(home, 'AppData', 'Roaming'),
    ...extraEnv,
  };
  return spawnSync(process.execPath, [CLI, ...argv], { encoding: 'utf8', env, cwd: cwd ?? home });
}

function withTempHome(body) {
  const home = mkdtempSync(join(tmpdir(), 'infra-mcp-cli-test-'));
  try {
    return body(home);
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
}

test('install 默认/--print 只打印片段，绝不落盘', () => {
  withTempHome((home) => {
    for (const argv of [['install', 'cursor', '--json'], ['install', '--client', 'cursor', '--print', '--json']]) {
      const result = runCli(argv, home);
      assert.equal(result.status, 0, `退出码应为 0：${result.stderr}`);
      const output = JSON.parse(result.stdout);
      assert.equal(output.client, 'cursor');
      assert.match(output.config, /mcpServers/);
    }
    assert.equal(existsSync(join(home, '.cursor', 'mcp.json')), false, '非 --write 模式不得写文件');
  });
});

test('--write upsert：保留其他服务器条目与无关顶层键，先备份原字节再写回', () => {
  withTempHome((home) => {
    const configPath = join(home, '.cursor', 'mcp.json');
    const original = JSON.stringify({ mcpServers: { other: { command: 'foo' } }, globalShortcut: 'Ctrl+X' });
    mkdirSync(join(home, '.cursor'), { recursive: true });
    writeFileSync(configPath, original);

    const first = runCli(['install', 'cursor', '--write', '--json'], home);
    assert.equal(first.status, 0, `首次写入应成功：${first.stderr}`);
    const report = JSON.parse(first.stdout);
    assert.equal(report.written, true);
    assert.equal(report.action, 'added');
    assert.equal(report.key, 'mcpServers.infrastructure');
    assert.ok(report.backup?.includes('.bak-'), '必须生成 .bak-<时间戳> 备份');
    assert.equal(readFileSync(report.backup, 'utf8'), original, '备份必须是写入前的原内容');

    const merged = JSON.parse(readFileSync(configPath, 'utf8'));
    assert.ok(merged.mcpServers.infrastructure, '目标条目要写入');
    assert.ok(merged.mcpServers.other, 'upsert 不得清掉已有服务器条目');
    assert.equal(merged.globalShortcut, 'Ctrl+X', '无关顶层键必须原样保留');

    // 二次运行 → updated；同秒撞名时备份追加序号，两份备份都要在
    const second = runCli(['install', 'cursor', '--write', '--json'], home);
    assert.equal(second.status, 0);
    const report2 = JSON.parse(second.stdout);
    assert.equal(report2.action, 'updated');
    assert.ok(merged.mcpServers.other || JSON.parse(readFileSync(configPath, 'utf8')).mcpServers.other, '第二次 upsert 也不得清掉已有条目');
    const backups = readdirSync(join(home, '.cursor')).filter((name) => name.includes('.bak'));
    assert.equal(backups.length, 2, '两次写入两份备份（同秒撞名靠序号防覆盖）');
  });
});

test('--write 损坏 JSON：拒绝写入、原文件一字节不动、不生成备份', () => {
  withTempHome((home) => {
    const configPath = join(home, '.cursor', 'mcp.json');
    const corrupt = '{ "mcpServers": { broken';
    mkdirSync(join(home, '.cursor'), { recursive: true });
    writeFileSync(configPath, corrupt);

    const result = runCli(['install', 'cursor', '--write', '--json'], home);
    assert.notEqual(result.status, 0, '损坏文件必须非零退出');
    const output = JSON.parse(result.stdout);
    assert.match(output.error, /拒绝写入/);
    assert.match(output.error, /不是合法 JSON/);
    assert.match(output.error, /备份/, '报错必须给出备份建议');
    assert.equal(readFileSync(configPath, 'utf8'), corrupt, '原文件必须一字节不动');
    assert.equal(readdirSync(join(home, '.cursor')).filter((name) => name.includes('.bak')).length, 0, '拒写时不得生成备份');
  });
});

test('--write 顶层非对象 JSON（数组/字符串）同样拒绝', () => {
  withTempHome((home) => {
    const configPath = join(home, '.cursor', 'mcp.json');
    mkdirSync(join(home, '.cursor'), { recursive: true });
    writeFileSync(configPath, '[1, 2]');
    const result = runCli(['install', 'cursor', '--write', '--json'], home);
    assert.notEqual(result.status, 0);
    assert.match(JSON.parse(result.stdout).error, /顶层不是 JSON 对象/);
    assert.equal(readFileSync(configPath, 'utf8'), '[1, 2]');
  });
});

test('--write zcode 深层 mcp.servers upsert（嵌套两层才到服务器清单）', () => {
  withTempHome((home) => {
    const configPath = join(home, '.zcode', 'cli', 'config.json');
    mkdirSync(join(home, '.zcode', 'cli'), { recursive: true });
    writeFileSync(configPath, JSON.stringify({ mcp: { servers: { foo: { command: 'bar' } } }, theme: 'dark' }));

    const result = runCli(['install', 'zcode', '--write', '--json'], home);
    assert.equal(result.status, 0, result.stderr);
    const report = JSON.parse(result.stdout);
    assert.equal(report.key, 'mcp.servers.infrastructure');
    const merged = JSON.parse(readFileSync(configPath, 'utf8'));
    assert.ok(merged.mcp.servers.infrastructure, 'zcode 必须落在 mcp.servers 层');
    assert.ok(merged.mcp.servers.foo, '同层其他服务器必须保留');
    assert.equal(merged.theme, 'dark', '无关顶层键必须保留');
  });
});

test('--write 配置文件不存在时新建（claude-code 工程级 .mcp.json，形状 mcpServers）', () => {
  withTempHome((home) => {
    const project = join(home, 'project');
    mkdirSync(project);
    const result = runCli(['install', 'claude-code', '--write', '--json'], home, project);
    assert.equal(result.status, 0, result.stderr);
    const report = JSON.parse(result.stdout);
    assert.equal(report.created, true);
    assert.equal(report.action, 'added');
    assert.equal(report.backup, null, '新建没有原文件，无需备份');
    const config = JSON.parse(readFileSync(join(project, '.mcp.json'), 'utf8'));
    assert.ok(config.mcpServers.infrastructure.type, 'claude-code 落盘形状是 mcpServers');
  });
});

test('--write 未收录路径/格式的客户端诚实拒绝、给出片段、非零退出', () => {
  withTempHome((home) => {
    // codex=TomL、deepseek-runtime/goose=YAML、cherry-studio=面板内、generic-http=无路径、stdio-bridge=可执行本体
    for (const id of ['codex', 'deepseek-runtime', 'goose', 'cherry-studio', 'generic-http', 'stdio-bridge']) {
      const result = runCli(['install', id, '--write', '--json'], home);
      assert.notEqual(result.status, 0, `${id} 不支持自动写入必须非零退出`);
      const output = JSON.parse(result.stdout);
      assert.equal(output.written, false, `${id} 必须 written=false`);
      assert.ok(output.reason && output.reason.length > 0, `${id} 必须给出拒绝原因`);
      assert.ok(output.config && output.config.length > 0, `${id} 拒绝时仍要列出可手动粘贴的片段`);
    }
  });
});

test('--write vscode：{servers:…} 与 copilot-agent 同形，按可合并 JSON 深度落盘（2026-11-21 修正误拒）', () => {
  withTempHome((home) => {
    const project = join(home, 'project');
    mkdirSync(join(project, '.vscode'), { recursive: true });
    const configPath = join(project, '.vscode', 'mcp.json');
    writeFileSync(configPath, JSON.stringify({ servers: { other: { type: 'http', url: 'http://example/mcp' } }, editor: { fontSize: 14 } }));

    const result = runCli(['install', 'vscode', '--write', '--json'], home, project);
    assert.equal(result.status, 0, `vscode 不得再被 snippet!=='json' 误拒：${result.stderr}`);
    const report = JSON.parse(result.stdout);
    assert.equal(report.written, true);
    assert.equal(report.key, 'servers.infrastructure', 'vscode 落盘层级与 copilot-agent 同形');
    const merged = JSON.parse(readFileSync(configPath, 'utf8'));
    assert.equal(merged.servers.infrastructure.type, 'http', 'infrastructure 条目要写入 servers 层');
    assert.ok(merged.servers.other, '同层其他服务器条目必须保留');
    assert.deepEqual(merged.editor, { fontSize: 14 }, '无关顶层键必须保留');
  });
});

test('--write 无 INFRA_MCP_TOKEN：拒绝落盘占位符、非零退出、文件连目录都不创建（P2）', () => {
  withTempHome((home) => {
    const result = runCli(['install', 'cursor', '--write', '--json'], home, undefined, { INFRA_MCP_TOKEN: '' });
    assert.notEqual(result.status, 0, '无 token 的 --write 必须非零退出');
    const output = JSON.parse(result.stdout);
    assert.equal(output.written, false);
    assert.match(output.reason, /INFRA_MCP_TOKEN/, '拒绝原因要点明缺 token');
    assert.match(output.reason, /--print/, '拒绝原因要给 --print 手动粘贴出路');
    assert.ok(output.config.includes('mcpServers'), '拒绝时仍附可手动粘贴的片段');
    assert.equal(existsSync(join(home, '.cursor', 'mcp.json')), false, '绝不创建带占位符的死配置');
    assert.equal(existsSync(join(home, '.cursor')), false, '拒写时连配置目录都不该被创建');

    // 已有合法配置时同样拒写：原文件一字节不动、不生成备份
    const configPath = join(home, '.qoder', 'settings.json');
    mkdirSync(join(home, '.qoder'), { recursive: true });
    writeFileSync(configPath, '{"mcpServers":{"keep":{"command":"foo"}}}');
    const again = runCli(['install', 'qoder', '--write', '--json'], home, undefined, { INFRA_MCP_TOKEN: '' });
    assert.notEqual(again.status, 0);
    assert.equal(readFileSync(configPath, 'utf8'), '{"mcpServers":{"keep":{"command":"foo"}}}', '原文件必须一字节不动');
    assert.equal(readdirSync(join(home, '.qoder')).length, 1, '拒写时不得生成备份文件');
  });
});

test('--write token 仍是占位符形态（<YOUR_MCP_TOKEN> / <token>）同样拒写', () => {
  withTempHome((home) => {
    for (const placeholder of ['<YOUR_MCP_TOKEN>', '<token>']) {
      const result = runCli(['install', 'cursor', '--write', '--json', '--token', placeholder], home);
      assert.notEqual(result.status, 0, `${placeholder} 必须当作未设置拒写`);
      assert.equal(JSON.parse(result.stdout).written, false);
      assert.equal(existsSync(join(home, '.cursor', 'mcp.json')), false, `${placeholder} 不得落盘`);
    }
  });
});

test('无 token 只拒 --write：默认/--print 照常打印占位符片段供手动粘贴', () => {
  withTempHome((home) => {
    for (const argv of [['install', 'cursor', '--json'], ['install', 'cursor', '--print', '--json']]) {
      const result = runCli(argv, home, undefined, { INFRA_MCP_TOKEN: '' });
      assert.equal(result.status, 0, `打印模式不受 token 影响：${result.stderr}`);
      assert.match(JSON.parse(result.stdout).config, /<YOUR_MCP_TOKEN>/, '打印模式本就该给占位符');
    }
    assert.equal(existsSync(join(home, '.cursor')), false, '打印模式不动文件');
  });
});

test('--write 有 token（--token 传入或 INFRA_MCP_TOKEN 环境变量）：真实 token 落进配置文件，无占位符残留', () => {
  withTempHome((home) => {
    const byFlag = runCli(['install', 'cursor', '--write', '--json', '--token', 'real-token-123'], home);
    assert.equal(byFlag.status, 0, byFlag.stderr);
    assert.equal(JSON.parse(byFlag.stdout).written, true);
    const merged = JSON.parse(readFileSync(join(home, '.cursor', 'mcp.json'), 'utf8'));
    assert.equal(merged.mcpServers.infrastructure.headers.Authorization, 'Bearer real-token-123');
    assert.ok(!JSON.stringify(merged).includes('YOUR_MCP_TOKEN'), '落盘内容不得残留占位符');

    // env 路（runCli 默认钉的 INFRA_MCP_TOKEN=unit-test-token）同样真实落盘
    const byEnv = runCli(['install', 'qoder', '--write', '--json'], home);
    assert.equal(byEnv.status, 0, byEnv.stderr);
    const mergedEnv = JSON.parse(readFileSync(join(home, '.qoder', 'settings.json'), 'utf8'));
    assert.equal(mergedEnv.mcpServers.infrastructure.headers.Authorization, 'Bearer unit-test-token');
  });
});

test('detect 人类模式输出 客户端/命令/找到与否 三列表，未检出不算错误', () => {
  withTempHome((home) => {
    const result = runCli(['detect'], home);
    assert.equal(result.status, 0, '找不到命令很正常，必须退出码 0');
    assert.match(result.stdout, /客户端/);
    assert.match(result.stdout, /命令/);
    assert.match(result.stdout, /找到/);
    assert.match(result.stdout, /Claude Code\s+claude/, '必须逐行列出客户端与其命令');
    assert.match(result.stdout, /[✓✗]/);
    assert.match(result.stdout, /—/, '无 CLI 命令的客户端用 — 标注不探测');
    assert.match(result.stdout, /✗ = 未检出/, '表格脚注要说明 ✗ 不是错误');
  });
});

test('detect --json：名册仍 24 家，每家带 cli/cliFound（未声明为 null，不虚构命令）', () => {
  withTempHome((home) => {
    const result = runCli(['detect', '--json'], home);
    assert.equal(result.status, 0);
    const { clients } = JSON.parse(result.stdout);
    assert.equal(clients.length, 24, '客户端名册成员不得变（守卫 mcpAccessPageContract 同口径）');
    for (const row of clients) {
      assert.ok('cli' in row, `${row.id} 缺 cli 字段`);
      assert.ok('cliFound' in row, `${row.id} 缺 cliFound 字段`);
      if (row.cli === null) assert.equal(row.cliFound, null, `${row.id} 未声明命令就不得探测`);
      else assert.equal(typeof row.cliFound, 'boolean');
    }
    const declared = clients.filter((row) => row.cli).map((row) => row.id);
    assert.ok(declared.includes('claude-code') && declared.includes('zcode'));
    for (const gui of ['jetbrains', 'claude-desktop', 'cherry-studio', 'cline', 'roo-code', 'copilot-agent', 'generic-http']) {
      assert.ok(!declared.includes(gui), `${gui} 无官方 CLI，不得虚构命令名`);
    }
  });
});
