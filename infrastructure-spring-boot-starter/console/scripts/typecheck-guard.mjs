#!/usr/bin/env node
/**
 * 类型检查守卫（增量式）：不允许**新增**类型错误。
 *
 * <h3>为什么需要</h3>
 * 2026-11-18 实测：`npx tsc --noEmit` 报 47 处类型错误，而 `npm run build`（Vite）
 * 与契约测试**都不做类型检查**，CI 里也没有任何一道关卡跑 tsc。于是这 47 处长期存在，
 * 并且拦不住新错误——本轮我就把 `useRef` 用在页面里却忘了 import，
 * 构建和 1232 条契约测试全绿，只有手动跑 tsc 才暴露。那类错误只会在运行时炸。
 *
 * <h3>口径</h3>
 * 不要求「一次清零」（47 处涉及真实语义，需逐个判断），只要求**不增加**：
 * 错误数超过基线即失败，并在输出里逐条列出，便于直接修。
 * 修到更少时，脚本会提示把基线下调（基线只降不升）。
 */
import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, '..');
const BASELINE_PATH = join(ROOT, 'typecheck-baseline.json');

const baseline = existsSync(BASELINE_PATH)
  ? JSON.parse(readFileSync(BASELINE_PATH, 'utf8'))
  : { total: 0 };

// 用**本地 tsc 入口 + 当前 node 可执行文件**直跑，不走 npx：
// 2026-11-18 踩到过 npx.cmd 在受限环境里静默失败（拿不到任何输出），
// 而守卫把「没有输出」当成「没有错误」→ 假通过。假通过的守卫比没有守卫更危险。
const TSC_BIN = join(ROOT, 'node_modules', 'typescript', 'bin', 'tsc');
if (!existsSync(TSC_BIN)) {
  console.error(`✖ 找不到本地 TypeScript 入口：${TSC_BIN}（先 npm ci）`);
  process.exit(2);
}

let raw = '';
let crashed = false;
try {
  raw = execFileSync(process.execPath, [TSC_BIN, '--noEmit', '-p', 'tsconfig.json'], {
    cwd: ROOT,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'pipe'],
  });
} catch (error) {
  // tsc 有类型错误时以非零码退出，输出在 stdout/stderr 里
  raw = `${error.stdout || ''}\n${error.stderr || ''}`;
  const status = typeof error.status === 'number' ? error.status : null;
  // 退出码非 0 且输出里一条 `error TS` 都没有 = tsc 本身没跑起来（崩溃/参数错），
  // 不能当成「零错误」放过去。
  crashed = status !== null && status !== 1 && !/ error TS\d+/.test(raw);
  if (status === null) {
    crashed = true;
  }
}

if (crashed) {
  console.error('✖ tsc 未能正常执行（拿不到类型检查结果）——按失败处理，不放行。');
  console.error(raw.trim().slice(0, 800));
  process.exit(2);
}

const errors = raw
  .split(/\r?\n/)
  .filter((line) => / error TS\d+/.test(line))
  .map((line) => line.trim());

const total = errors.length;
const allowed = baseline.total ?? 0;

if (total > allowed) {
  console.error(`\n✖ 类型错误 ${total} 处，超过基线 ${allowed} 处（不允许新增）。`);
  console.error('  新增的类型错误只会在运行时炸——构建与契约测试都发现不了。\n');
  for (const line of errors) {
    console.error('  ' + line);
  }
  console.error('\n修完后把 typecheck-baseline.json 的 total 下调到实际值（基线只降不升）。');
  process.exit(1);
}

if (total < allowed) {
  // 不自动改写基线：下调应由人确认后提交，避免「悄悄抬回去」
  console.log(`✓ 类型错误 ${total} 处，低于基线 ${allowed} 处——可把 typecheck-baseline.json 的 total 下调为 ${total}。`);
  process.exit(0);
}

console.log(`✓ 类型错误 ${total} 处，与基线一致（未新增）。`);
