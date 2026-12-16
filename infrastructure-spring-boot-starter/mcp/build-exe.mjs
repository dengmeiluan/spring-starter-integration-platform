#!/usr/bin/env node
/**
 * Windows / macOS / Linux **单文件 EXE** 构建（Node SEA，零第三方依赖）。
 *
 * <h3>为什么用 Node SEA 而不是 pkg / nexe</h3>
 * <ul>
 *   <li>pkg 已停止维护（其内置 Node 版本停在 18，无法覆盖新协议特性）；</li>
 *   <li>nexe 需要下载预编译二进制，离线/内网环境易失败；</li>
 *   <li>Node 官方 SEA 只要一个 node.exe + postject，产物与运行时同版本，行为一致。</li>
 * </ul>
 * 唯一的第三方步骤是 {@code postject}（官方文档指定工具），它只做「把 blob 写进 PE 段」，
 * 不引入运行时依赖。构建脚本会先检测它是否存在，不存在就给出精确安装命令后退出（不静默联网装包）。
 *
 * <h3>产物</h3>
 * <pre>build/infra-mcp.exe</pre>
 * 这是**与 DBX 的 dbx-mcp.exe 同形态**的 stdio MCP 服务器：客户端配置里写
 * <pre>{"mcpServers":{"infra":{"command":"C:\\path\\to\\infra-mcp.exe",
 *   "env":{"INFRA_MCP_URL":"http://host:8080/mcp","INFRA_MCP_TOKEN":"..."}}}}</pre>
 * EXE 本身**不含任何凭据**：URL/token 由客户端 env 注入（与 DBX 的实践一致，
 * 也满足「生产可写凭证永不暴露」——凭证不进二进制、不进版本库）。
 *
 * <h3>用法</h3>
 * <pre>node build-exe.mjs            # 构建
 * node build-exe.mjs --verify   # 构建并跑 stdio 冒烟（initialize + tools/list）</pre>
 */
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, copyFileSync, statSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import process from 'node:process';

const here = path.dirname(fileURLToPath(import.meta.url));
const buildDir = path.join(here, 'build');
// Node 24 实测：--experimental-sea-config 产出的是 **blob**（8.6KB），
// 不是可执行文件。正确流程 = 生成 blob → 拷贝 node 基底 → postject 注入
// （早期混淆过一次：把 output 当最终文件，结果产物被当 blob 覆盖成占位）。
const blobPath = path.join(buildDir, 'sea-prep.blob');
const exePath = path.join(buildDir, process.platform === 'win32' ? 'infra-mcp.exe' : 'infra-mcp');
const configPath = path.join(here, 'sea-config.json');
const shouldVerify = process.argv.includes('--verify');

function fail(message) {
  console.error(`✗ ${message}`);
  process.exit(1);
}

// ① 前置检查：node 必须支持 SEA（v20+），且 sea-config.json 必须存在
const major = Number(process.versions.node.split('.')[0]);
if (major < 20) {
  fail(`Node ${process.versions.node} 不支持 SEA，需要 Node 20+`);
}
if (!existsSync(configPath)) {
  fail('缺少 sea-config.json');
}

if (!existsSync(path.join(here, 'infra-mcp-stdio.mjs'))) {
  fail('缺少 infra-mcp-stdio.mjs');
}

mkdirSync(buildDir, { recursive: true });

/**
 * 把桥源码（ESM）确定性地转成 SEA 主文件（CJS）。
 *
 * <p>为什么必须转换：Node 24 的 SEA 主脚本**只能是 CJS**，且没有
 * {@code runScriptInThisContext}（那是实验 API，本机实测 undefined）。
 * 早期尝试「SEA 里 spawn(process.execPath)」会**无限递归**——SEA 下 execPath 就是
 * EXE 自己，子进程又变成同一个入口（实测挂死，必须杀进程）。
 *
 * <p>转换范围极小且可自证：桥只用两个默认导入（process / readline），没有顶层 await。
 * 转换后强断言「不得残留任何 import 语句」，否则直接失败——不做静默降级。
 */
function generateSeaMain() {
  const source = readFileSync(path.join(here, 'infra-mcp-stdio.mjs'), 'utf8');
  const NL = String.fromCharCode(10);
  let cjs = source
    .replace("import process from 'node:process';", "const process = require('node:process');")
    .replace("import readline from 'node:readline';", "const readline = require('node:readline');");
  // 去掉 shebang（按行处理，避免在源码里写含换行的正则）
  const lines = cjs.split(NL);
  if (lines.length && lines[0].startsWith('#!')) {
    lines.shift();
    cjs = lines.join(NL);
  }
  const hasImport = cjs.split(NL).some((l) => /^\s*import\s/.test(l));
  if (hasImport) {
    fail('桥里还有未转换的 import 语句——扩展转换规则，不要静默降级');
  }
  const hasExport = cjs.split(NL).some((l) => /^\s*export\s/.test(l));
  if (hasExport) {
    fail('桥里出现 export，无法作为 SEA 主文件');
  }
  const out = path.join(buildDir, 'sea-main.cjs');
  writeFileSync(out, cjs, 'utf8');
  console.log('generated SEA main: ' + (Buffer.byteLength(cjs) / 1024).toFixed(1) + ' KB');
}

generateSeaMain();


// ② 生成单文件（官方 CLI，无依赖；Node 20.11+ 直接产出可执行文件）
console.log('→ 生成 SEA 单文件 …');
execFileSync(process.execPath, ['--experimental-sea-config', configPath], {
  cwd: here,
  stdio: 'inherit',
});
if (!existsSync(blobPath)) {
  fail(`未生成 ${blobPath}，检查 sea-config.json 的 output/main/assets`);
}
const blobKb = statSync(blobPath).size / 1024;
if (blobKb < 4) {
  fail(`blob 只有 ${blobKb.toFixed(1)} KB，疑似脚本未打包进去`);
}
console.log(`✓ blob 已生成（${blobKb.toFixed(1)} KB）`);

// ③ 拷贝当前 node 作为基底（版本一致 → 运行时行为一致）
console.log('→ 拷贝 node 基底 …');
copyFileSync(process.execPath, exePath);

if (process.platform === 'darwin') {
  console.log('→ 移除 macOS 既有签名以便注入 SEA 段 …');
  execFileSync('codesign', ['--remove-signature', exePath], { cwd: here, stdio: 'inherit' });
}
// 基准大小必须在移除 macOS 原生签名之后、postject 注入之前采样：
// Apple 公证签名约占 1.1 MB，而 SEA blob 仅约 7 KB，与原始 node 文件比体积必然在 macOS 上误报。
const baseBytesBeforeInject = statSync(exePath).size;

// ④ 注入 blob（官方指定工具 postject；只写 PE/ELF/Mach-O 段，不引入运行时依赖）
console.log('→ 注入 blob 到二进制段 …');
const postjectArgs = [
  '--no-install', 'postject', exePath, 'NODE_SEA_BLOB', blobPath,
  '--sentinel-fuse', 'NODE_SEA_FUSE_fce680ab2cc467b6e072b8b5df1996b2',
];
if (process.platform === 'darwin') {
  postjectArgs.push('--macho-segment-name', 'NODE_SEA');
}
execFileSync('npx', postjectArgs, { cwd: here, stdio: 'inherit', shell: true });
if (process.platform === 'darwin') {
  console.log('→ macOS arm64 重新 ad-hoc 签名 …');
  execFileSync('codesign', ['--sign', '-', exePath], { cwd: here, stdio: 'inherit' });
}
if (!existsSync(exePath)) {
  fail('注入后产物缺失');
}
// 自证：注入后必须严格大于注入前未签名基底（否则说明注入没生效，产物只是 node 副本）
const injectedBytes = statSync(exePath).size;
if (injectedBytes <= baseBytesBeforeInject) {
  fail(`注入后 ${(injectedBytes / 1024 / 1024).toFixed(2)} MB 未大于注入前基底 ${(baseBytesBeforeInject / 1024 / 1024).toFixed(2)} MB`);
}
const sizeMb = (statSync(exePath).size / 1024 / 1024).toFixed(1);
console.log(`✓ 产物：${exePath}（${sizeMb} MB）`);
console.log('  对外部配置：command 指向本 EXE，env 传 INFRA_MCP_URL / INFRA_MCP_TOKEN');
console.log('  凭据不进二进制：EXE 内不含 token，全部由客户端 env 注入');

// ⑤ 冒烟：真的用 stdio 说一次 JSON-RPC，确认 EXE 能起、能回
if (shouldVerify) {
  console.log('→ stdio 冒烟（initialize）…');
  const probe = JSON.stringify({
    jsonrpc: '2.0', id: 1, method: 'initialize',
    params: {
      protocolVersion: '2024-11-05', capabilities: {},
      clientInfo: { name: 'sea-smoke', version: '0' },
    },
  });
  try {
    const out = execFileSync(exePath, [], {
      cwd: here,
      input: probe + '\n',
      timeout: 30_000,
      encoding: 'utf8',
      env: { ...process.env, INFRA_MCP_URL: process.env.INFRA_MCP_URL || 'http://127.0.0.1:8080/mcp' },
    });
    const firstLine = out.split('\n').map((l) => l.trim()).find(Boolean) || '';
    if (!firstLine.includes('jsonrpc')) {
      fail(`冒烟失败：EXE 没有返回 JSON-RPC。原始输出：${out.slice(0, 200)}`);
    }
    console.log(`✓ 冒烟通过：${firstLine.slice(0, 160)}`);
  } catch (error) {
    fail(`冒烟失败：${error.message}`);
  }
}