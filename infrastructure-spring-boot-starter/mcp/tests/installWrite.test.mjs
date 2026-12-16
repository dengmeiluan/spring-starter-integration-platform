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
    // 拒写全集 9 家（2026-11-21 波10 R188 口径对齐：名册 33 家 − 9 拒写 = 24 可写）：
    // deepseek-runtime/goose/continue=YAML、cherry-studio=面板内、generic-http=无路径、
    // jetbrains=无独立配置文件（NO_CONFIG_FILE，波10 补）、stdio-bridge/local-node=可执行
    // 本体（EXEC_SELF_CONFIG，波10 补）、crush=crushrc（Bash 语法，2026-11-21 波8）
    // （codex 的 TOML 自 2026-11-21 波7 起走段级 upsert 通道，不再在此清单——见下方 codex 用例组）
    for (const id of ['deepseek-runtime', 'goose', 'continue', 'cherry-studio', 'generic-http', 'jetbrains', 'stdio-bridge', 'local-node', 'crush']) {
      const result = runCli(['install', id, '--write', '--json'], home);
      assert.notEqual(result.status, 0, `${id} 不支持自动写入必须非零退出`);
      const output = JSON.parse(result.stdout);
      assert.equal(output.written, false, `${id} 必须 written=false`);
      assert.ok(output.reason && output.reason.length > 0, `${id} 必须给出拒绝原因`);
      assert.ok(output.config && output.config.length > 0, `${id} 拒绝时仍要列出可手动粘贴的片段`);
    }
  });
});

test('claude-desktop（波10 P0 死配置修复）：片段与落盘都必须是 stdio 桥形态，不出现 url/type/headers', () => {
  withTempHome((home) => {
    // claude_desktop_config.json 只认 stdio 的 command/args/env（console McpAccessPage 的
    // note 同口径）；此前默认分支产 type:http 形态 = 落盘即死配置（加载不到且无报错）。
    // --json 输出的 config 字段是字符串化 JSON（波8 用例同款二次 parse）
    const printed = JSON.parse(JSON.parse(runCli(['install', 'claude-desktop', '--json'], home).stdout).config);
    const snippet = printed.mcpServers?.infrastructure;
    assert.ok(snippet?.command, 'claude-desktop 必须给 stdio 桥 command');
    assert.ok(snippet.command === process.execPath, 'command 必须是本机 node 绝对路径（GUI 应用不查 PATH，zcode 同判例）');
    assert.ok(Array.isArray(snippet.args) && snippet.args.length > 0, 'args 必须带桥路径');
    assert.equal(snippet.env?.INFRA_MCP_TOKEN, 'unit-test-token');
    for (const dead of ['url', 'type', 'headers']) {
      assert.ok(!(dead in snippet), `死配置键 ${dead} 不得出现在 claude-desktop 片段（Claude Desktop 只认 stdio）`);
    }

    // --write 落盘同源（WYSIWYG）：APPDATA 已由 runCli 重定向到临时 home
    const written = runCli(['install', 'claude-desktop', '--write', '--json'], home);
    assert.equal(written.status, 0, `claude-desktop 应可写：${written.stderr}`);
    const report = JSON.parse(written.stdout);
    assert.equal(report.written, true);
    assert.equal(report.key, 'mcpServers.infrastructure');
    // 落盘路径取 CLI 报告值（win32 走 APPDATA、darwin 走 ~/Library，测试不自己拼平台路径）
    const merged = JSON.parse(readFileSync(report.path, 'utf8'));
    assert.equal(merged.mcpServers.infrastructure.command, process.execPath, '落盘形态与打印片段同源（stdio 桥 + node 绝对路径）');
    assert.ok(!('url' in merged.mcpServers.infrastructure), '落盘不得残留 http 直连形态');
    assert.ok(!JSON.stringify(merged).includes('YOUR_MCP_TOKEN'), '落盘内容不得残留占位符');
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

test('--write codex TOML 段新建：config.toml 不存在时文件尾追加段、无需备份', () => {
  withTempHome((home) => {
    const result = runCli(['install', 'codex', '--write', '--json'], home);
    assert.equal(result.status, 0, result.stderr);
    const report = JSON.parse(result.stdout);
    assert.equal(report.written, true);
    assert.equal(report.created, true);
    assert.equal(report.action, 'added');
    assert.equal(report.key, 'mcp_servers.infrastructure');
    assert.equal(report.backup, null, '新建没有原文件，无需备份');
    const content = readFileSync(join(home, '.codex', 'config.toml'), 'utf8');
    assert.match(content, /^\[mcp_servers\.infrastructure\]/m, '段头必须顶格在首行');
    assert.match(content, /\[mcp_servers\.infrastructure\.env\]/, 'env 子表头必须写入');
    assert.match(content, /INFRA_MCP_TOKEN = "unit-test-token"/, '真实 token 要落盘');
    assert.ok(!content.includes('YOUR_MCP_TOKEN'), '落盘内容不得残留占位符');
    assert.ok(content.endsWith('\n'), '文件尾要有换行');
  });
});

test('--write codex 段整段替换：段外配置与注释一字不动、段内旧键不残留（含旧 env 子表）', () => {
  withTempHome((home) => {
    const configDir = join(home, '.codex');
    const configPath = join(configDir, 'config.toml');
    mkdirSync(configDir, { recursive: true });
    const original = [
      '# 用户注释：文件开头',
      'model = "gpt-5.1"',
      '',
      '[profile.fast]',
      'reasoning_effort = "low"',
      '',
      '[mcp_servers.infrastructure]',
      'command = "python"',        // 旧 command：必须被新段替换掉
      'startup_timeout = 30',      // 废弃键：整段替换语义下不得残留
      '',
      '[mcp_servers.infrastructure.env]',
      'INFRA_MCP_URL = "http://old.example/mcp"',
      'INFRA_MCP_TOKEN = "stale-token"',
      '',
      '[mcp_servers.other]',
      'command = "keep-me"',
      '',
    ].join('\n');
    writeFileSync(configPath, original);

    const result = runCli(['install', 'codex', '--write', '--json'], home);
    assert.equal(result.status, 0, result.stderr);
    const report = JSON.parse(result.stdout);
    assert.equal(report.action, 'updated');
    assert.ok(report.backup?.includes('.bak-'), '必须生成 .bak-<时间戳> 备份');
    assert.equal(readFileSync(report.backup, 'utf8'), original, '备份必须是写入前的原内容');

    const merged = readFileSync(configPath, 'utf8');
    // 段外一字不动：开头注释与顶层键原样、其他表原样
    assert.ok(merged.startsWith('# 用户注释：文件开头\nmodel = "gpt-5.1"\n'), '主段之前的内容必须原样保留');
    assert.match(merged, /\[profile\.fast\]\nreasoning_effort = "low"/, '无关表必须原样保留');
    assert.match(merged, /\[mcp_servers\.other\]\ncommand = "keep-me"/, '同清单其他服务器必须保留');
    // 段内旧键清理 = 整段替换语义断言
    assert.ok(!merged.includes('command = "python"'), '旧 command 必须被替换');
    assert.ok(!merged.includes('startup_timeout'), '旧段废弃键不得残留');
    assert.ok(!merged.includes('stale-token'), '旧 token 不得残留');
    assert.ok(!merged.includes('http://old.example'), '旧 URL 不得残留');
    // 新段形态（与 install 打印片段同源）且旧 env 子表被整段吃掉、不与新的重复
    assert.match(merged, /\[mcp_servers\.infrastructure\]\ncommand = ".*node.*"/i);
    assert.match(merged, /INFRA_MCP_URL = "http:\/\/127\.0\.0\.1:5602\/mcp"/);
    assert.equal((merged.match(/\[mcp_servers\.infrastructure\]/g) || []).length, 1, '主段头只能有一份');
    assert.equal((merged.match(/\[mcp_servers\.infrastructure\.env\]/g) || []).length, 1, 'env 子表头只能有一份');
  });
});

test('--write codex 多行字符串在场：fail-closed 拒写、原文件一字节不动、不生成备份', () => {
  withTempHome((home) => {
    const configDir = join(home, '.codex');
    const configPath = join(configDir, 'config.toml');
    mkdirSync(configDir, { recursive: true });
    for (const fence of ['\'\'\'', '"""']) {
      // 段头夹在多行字符串内：文本扫描无法证明它在字符串外，必须保守拒写
      const original = `[instructions]\ntext = ${fence}\n[mcp_servers.infrastructure]\ncommand = "fake"\n${fence}\n`;
      writeFileSync(configPath, original);
      const result = runCli(['install', 'codex', '--write', '--json'], home);
      assert.notEqual(result.status, 0, `${fence} 在场必须非零退出`);
      const output = JSON.parse(result.stdout);
      assert.match(output.error, /拒绝写入/);
      assert.match(output.error, /多行字符串/, '报错要点名多行字符串形态');
      assert.equal(readFileSync(configPath, 'utf8'), original, '原文件必须一字节不动');
      assert.equal(readdirSync(configDir).filter((name) => name.includes('.bak')).length, 0, '拒写时不得生成备份');
    }
  });
});

test('--write codex 无 token 拒写 + 无法安全定位的孤儿子表头拒写', () => {
  withTempHome((home) => {
    // 无 token：连配置目录都不创建（与 JSON 通道同一条纪律）
    const noToken = runCli(['install', 'codex', '--write', '--json'], home, undefined, { INFRA_MCP_TOKEN: '' });
    assert.notEqual(noToken.status, 0, '无 token 的 --write 必须非零退出');
    const output = JSON.parse(noToken.stdout);
    assert.equal(output.written, false);
    assert.match(output.reason, /INFRA_MCP_TOKEN/);
    assert.equal(existsSync(join(home, '.codex')), false, '绝不创建带占位符的死配置');

    // 只有 [mcp_servers.infrastructure.env] 子表头没有主头（TOML 合法写法）：
    // 追加新段会与既有子表重复定义，按无法安全定位拒写
    const configDir = join(home, '.codex');
    mkdirSync(configDir, { recursive: true });
    const configPath = join(configDir, 'config.toml');
    const orphan = '[mcp_servers.infrastructure.env]\nINFRA_MCP_TOKEN = "old"\n';
    writeFileSync(configPath, orphan);
    const result = runCli(['install', 'codex', '--write', '--json'], home);
    assert.notEqual(result.status, 0, '孤儿子表头必须拒写');
    assert.match(JSON.parse(result.stdout).error, /子表头/);
    assert.equal(readFileSync(configPath, 'utf8'), orphan, '原文件必须一字节不动');
    assert.equal(readdirSync(configDir).filter((name) => name.includes('.bak')).length, 0, '拒写时不得生成备份');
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

test('detect --json：名册 33 家（2026-11-21 波9 29→33），每家带 cli/cliFound（未声明为 null，不虚构命令）', () => {
  withTempHome((home) => {
    const result = runCli(['detect', '--json'], home);
    assert.equal(result.status, 0);
    const { clients } = JSON.parse(result.stdout);
    assert.equal(clients.length, 33, '客户端名册成员不得变（守卫 mcpAccessPageContract 同口径；前端 CLIENT_COUNT 需同步 29→33）');
    for (const row of clients) {
      assert.ok('cli' in row, `${row.id} 缺 cli 字段`);
      assert.ok('cliFound' in row, `${row.id} 缺 cliFound 字段`);
      if (row.cli === null) assert.equal(row.cliFound, null, `${row.id} 未声明命令就不得探测`);
      else assert.equal(typeof row.cliFound, 'boolean');
    }
    const declared = clients.filter((row) => row.cli).map((row) => row.id);
    assert.ok(declared.includes('claude-code') && declared.includes('zcode'));
    // 波8 新增：q/kilo/crush/warp 均有官方 CLI 命令（AWS/Charm/Warp 官方文档核实）
    for (const wave8 of ['q-cli', 'kilo-code', 'crush', 'warp']) {
      assert.ok(declared.includes(wave8), `${wave8} 应声明官方 CLI 命令`);
    }
    // 波9 新增：copilot/amp/droid/auggie 均有官方 CLI 命令（GitHub/Sourcegraph/Factory/Augment 官方文档核实）
    for (const wave9 of ['copilot-cli', 'amp', 'droid', 'augment']) {
      assert.ok(declared.includes(wave9), `${wave9} 应声明官方 CLI 命令`);
    }
    for (const gui of ['jetbrains', 'claude-desktop', 'cherry-studio', 'cline', 'roo-code', 'copilot-agent', 'generic-http', 'continue']) {
      assert.ok(!declared.includes(gui), `${gui} 无官方 CLI，不得虚构命令名`);
    }
  });
});

test('波8 新客户端 --print 片段形态：kilo=mcp/type:remote、q-cli=stdio 桥、warp=url+headers（无 type）、continue=YAML mcpServers、crush=mcp add 命令', () => {
  withTempHome((home) => {
    const shapeOf = (id) => JSON.parse(runCli(['install', id, '--json'], home).stdout).config;

    // Kilo Code：清单在 mcp 键（非 mcpServers），远程官方形态 type:remote + headers
    const kilo = JSON.parse(shapeOf('kilo-code'));
    assert.ok(kilo.mcp?.infrastructure, 'kilo-code 必须落在 mcp 键');
    assert.equal(kilo.mcp.infrastructure.type, 'remote');
    assert.equal(kilo.mcp.infrastructure.headers.Authorization, 'Bearer unit-test-token');
    assert.ok(!kilo.mcpServers, 'kilo-code 不得给 mcpServers（键名与官方不符）');

    // Amazon Q CLI：远程 http 官方只支持 OAuth/开放端点（无 headers 文档）→ 片段必须是 stdio 桥
    const q = JSON.parse(shapeOf('q-cli'));
    assert.ok(q.mcpServers?.infrastructure?.command, 'q-cli 必须给 stdio 桥 command');
    assert.ok(Array.isArray(q.mcpServers.infrastructure.args) && q.mcpServers.infrastructure.args.length > 0);
    assert.equal(q.mcpServers.infrastructure.env.INFRA_MCP_TOKEN, 'unit-test-token');
    assert.ok(!q.mcpServers.infrastructure.url, 'q-cli 远程直连带不上 Bearer，不得给 url 直连形态');

    // Warp：远程条目官方示例就是 url + headers（无 type/command 即远程），不虚构 type 键
    const warp = JSON.parse(shapeOf('warp'));
    assert.equal(warp.mcpServers.infrastructure.url, 'http://127.0.0.1:5602/mcp');
    assert.equal(warp.mcpServers.infrastructure.headers.Authorization, 'Bearer unit-test-token');
    assert.ok(!('type' in warp.mcpServers.infrastructure), 'Warp 官方远程示例无 type 键，不得虚构');

    // Continue：YAML 列表形态（官方 reference 文档化的 name/command/args/env），走 stdio 桥
    const con = shapeOf('continue');
    assert.match(con, /mcpServers:\n  - name: infrastructure\n    command: ".*node.*"/i, 'Continue 是 mcpServers YAML 列表');
    assert.match(con, /INFRA_MCP_TOKEN: "unit-test-token"/);

    // Crush：crushrc（Bash）官方接法就是 mcp add 命令行
    const crush = shapeOf('crush');
    assert.match(crush, /^mcp add infrastructure --type http --url "http:\/\/127\.0\.0\.1:5602\/mcp" --header Authorization "Bearer unit-test-token"$/);
  });
});

test('--write 波8 可写三家（kilo-code/q-cli/warp）：HOME 重定向隔离下 upsert，保留既有条目与无关键', () => {
  withTempHome((home) => {
    // kilo-code：既有 mcp.other 与无关顶层键必须保留
    const kiloPath = join(home, '.config', 'kilo', 'kilo.json');
    mkdirSync(join(home, '.config', 'kilo'), { recursive: true });
    writeFileSync(kiloPath, JSON.stringify({ mcp: { other: { type: 'remote', url: 'http://example/mcp' } }, theme: 'light' }));
    const kilo = runCli(['install', 'kilo-code', '--write', '--json'], home);
    assert.equal(kilo.status, 0, `kilo-code 应可写：${kilo.stderr}`);
    const kiloMerged = JSON.parse(readFileSync(kiloPath, 'utf8'));
    assert.ok(kiloMerged.mcp.infrastructure.type, 'kilo-code infrastructure 条目要写入 mcp 层');
    assert.ok(kiloMerged.mcp.other, 'kilo-code 同层其他服务器必须保留');
    assert.equal(kiloMerged.theme, 'light', 'kilo-code 无关顶层键必须保留');

    // q-cli：新建 ~/.aws/amazonq/mcp.json（stdio 桥形态 + 真实 token，无占位符残留）
    const q = runCli(['install', 'q-cli', '--write', '--json'], home);
    assert.equal(q.status, 0, `q-cli 应可写：${q.stderr}`);
    const qReport = JSON.parse(q.stdout);
    assert.equal(qReport.key, 'mcpServers.infrastructure');
    assert.equal(qReport.created, true);
    const qMerged = JSON.parse(readFileSync(join(home, '.aws', 'amazonq', 'mcp.json'), 'utf8'));
    assert.equal(qMerged.mcpServers.infrastructure.env.INFRA_MCP_TOKEN, 'unit-test-token');
    assert.ok(!JSON.stringify(qMerged).includes('YOUR_MCP_TOKEN'), '落盘内容不得残留占位符');

    // warp：既有 mcpServers.other 必须保留，remote 条目 url+headers 落盘
    const warpPath = join(home, '.warp', '.mcp.json');
    mkdirSync(join(home, '.warp'), { recursive: true });
    writeFileSync(warpPath, JSON.stringify({ mcpServers: { other: { url: 'http://example/mcp' } } }));
    const warp = runCli(['install', 'warp', '--write', '--json'], home);
    assert.equal(warp.status, 0, `warp 应可写：${warp.stderr}`);
    const warpMerged = JSON.parse(readFileSync(warpPath, 'utf8'));
    assert.ok(warpMerged.mcpServers.other, 'warp 同层其他服务器必须保留');
    assert.equal(warpMerged.mcpServers.infrastructure.headers.Authorization, 'Bearer unit-test-token');
    assert.ok(!('type' in warpMerged.mcpServers.infrastructure), '落盘形态与打印片段同源（无 type 键）');
  });
});

test('波9 新客户端 --print 片段形态：copilot-cli=mcp add 命令、amp=字面键 amp.mcpServers 无 type、droid/augment=type:http+url+headers', () => {
  withTempHome((home) => {
    const shapeOf = (id) => JSON.parse(runCli(['install', id, '--json'], home).stdout).config;

    // GitHub Copilot CLI：官方接入命令（--transport http + --header），与 claude-code 同判例——
    // 给 probe 命令是「能跑但不是接入」的误导
    const copilot = shapeOf('copilot-cli');
    assert.match(copilot, /^copilot mcp add --transport http infrastructure http:\/\/127\.0\.0\.1:5602\/mcp --header "Authorization: Bearer unit-test-token"$/);

    // Amp：字面键 amp.mcpServers（点号在键名内），远程条目 url+headers、无 type（官方示例如此）
    const amp = JSON.parse(shapeOf('amp'));
    assert.ok(amp['amp.mcpServers']?.infrastructure, 'amp 必须落在字面键 amp.mcpServers');
    assert.equal(amp['amp.mcpServers'].infrastructure.url, 'http://127.0.0.1:5602/mcp');
    assert.equal(amp['amp.mcpServers'].infrastructure.headers.Authorization, 'Bearer unit-test-token');
    assert.ok(!('type' in amp['amp.mcpServers'].infrastructure), 'Amp 官方远程示例无 type 键，不得虚构');
    assert.ok(!amp.mcpServers, 'amp 不得给顶层 mcpServers（键名与官方不符，粘错层级不报错只是不加载）');

    // Droid：type:http + url + headers（官方 mcp.json 远程示例同形）
    const droid = JSON.parse(shapeOf('droid'));
    assert.equal(droid.mcpServers.infrastructure.type, 'http');
    assert.equal(droid.mcpServers.infrastructure.url, 'http://127.0.0.1:5602/mcp');
    assert.equal(droid.mcpServers.infrastructure.headers.Authorization, 'Bearer unit-test-token');

    // Augment/Auggie：type:http + url + headers（官方 renderMCP 示例同形）
    const aug = JSON.parse(shapeOf('augment'));
    assert.equal(aug.mcpServers.infrastructure.type, 'http');
    assert.equal(aug.mcpServers.infrastructure.headers.Authorization, 'Bearer unit-test-token');
  });
});

test('--write 波9 四家（copilot-cli/amp/droid/augment）：upsert 保留既有条目与无关键，amp 落字面键层', () => {
  withTempHome((home) => {
    // amp：既有 settings.json 里有同键其他 server 与无关顶层键，深度合并不得动它们
    const ampPath = join(home, '.config', 'amp', 'settings.json');
    mkdirSync(join(home, '.config', 'amp'), { recursive: true });
    writeFileSync(ampPath, JSON.stringify({ 'amp.mcpServers': { linear: { url: 'https://mcp.linear.app/sse' } }, 'amp.autoshare': false }));
    const amp = runCli(['install', 'amp', '--write', '--json'], home);
    assert.equal(amp.status, 0, `amp 应可写：${amp.stderr}`);
    assert.equal(JSON.parse(amp.stdout).key, 'amp.mcpServers.infrastructure');
    const ampMerged = JSON.parse(readFileSync(ampPath, 'utf8'));
    assert.ok(ampMerged['amp.mcpServers'].infrastructure, 'amp infrastructure 条目要写入字面键层');
    assert.ok(ampMerged['amp.mcpServers'].linear, 'amp 同键其他服务器必须保留');
    assert.equal(ampMerged['amp.autoshare'], false, 'amp 无关顶层键必须保留');

    // droid：既有 mcpServers.other 必须保留，远程条目 type:http 落盘
    const droidPath = join(home, '.factory', 'mcp.json');
    mkdirSync(join(home, '.factory'), { recursive: true });
    writeFileSync(droidPath, JSON.stringify({ mcpServers: { other: { type: 'http', url: 'http://example/mcp' } } }));
    const droid = runCli(['install', 'droid', '--write', '--json'], home);
    assert.equal(droid.status, 0, `droid 应可写：${droid.stderr}`);
    const droidMerged = JSON.parse(readFileSync(droidPath, 'utf8'));
    assert.ok(droidMerged.mcpServers.other, 'droid 同层其他服务器必须保留');
    assert.equal(droidMerged.mcpServers.infrastructure.type, 'http');
    assert.ok(!JSON.stringify(droidMerged).includes('YOUR_MCP_TOKEN'), '落盘内容不得残留占位符');

    // augment：新建 ~/.augment/settings.json（真实 token 落盘）
    const aug = runCli(['install', 'augment', '--write', '--json'], home);
    assert.equal(aug.status, 0, `augment 应可写：${aug.stderr}`);
    const augMerged = JSON.parse(readFileSync(join(home, '.augment', 'settings.json'), 'utf8'));
    assert.equal(augMerged.mcpServers.infrastructure.headers.Authorization, 'Bearer unit-test-token');
    assert.ok(!JSON.stringify(augMerged).includes('YOUR_MCP_TOKEN'), '落盘内容不得残留占位符');

    // copilot-cli：打印是 mcp add 命令，--write 落盘必须是 JSON 文件形态（claude-code 同判例）
    const cop = runCli(['install', 'copilot-cli', '--write', '--json'], home);
    assert.equal(cop.status, 0, `copilot-cli 应可写：${cop.stderr}`);
    assert.equal(JSON.parse(cop.stdout).key, 'mcpServers.infrastructure');
    const copMerged = JSON.parse(readFileSync(join(home, '.copilot', 'mcp-config.json'), 'utf8'));
    assert.equal(copMerged.mcpServers.infrastructure.type, 'http', 'copilot-cli 落盘形态是顶层 mcpServers');
    assert.ok(!JSON.stringify(copMerged).includes('copilot mcp add'), '落盘内容不得混入命令文本');
  });
});
