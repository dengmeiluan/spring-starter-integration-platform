#!/usr/bin/env node
/**
 * ESLint 增量守卫：不允许**新增** lint 问题。
 *
 * <h3>为什么是「增量」而不是「一次清零」</h3>
 * 2026-11-18 首次接入 ESLint（此前只有 tsc 与手工守卫），现状 173 条：
 * 146 条未使用变量/导入（噪音，但属死代码的入门形态）、15 条 hooks 依赖、
 * 1 条 `rules-of-hooks`（条件调用 useMemo，属会崩的一类）、少量转义/空表达式。
 * 一次清零需要动几十个文件，反而会掩盖真正的信号；先冻结现状、拦住新增，
 * 再把基线逐轮往下压（与 typecheck 门槛同一套口径）。
 */
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, '..');
const BASELINE_PATH = join(ROOT, 'eslint-baseline.json');
const baseline = existsSync(BASELINE_PATH)
  ? JSON.parse(readFileSync(BASELINE_PATH, 'utf8'))
  : { total: 0 };

const ESLINT_BIN = join(ROOT, 'node_modules', 'eslint', 'bin', 'eslint.js');
if (!existsSync(ESLINT_BIN)) {
  console.error('✖ 找不到本地 ESLint（先 npm ci）');
  process.exit(2);
}

let raw = '';
let crashed = false;
try {
  raw = execFileSync(process.execPath, [ESLINT_BIN, 'src', '--format', 'json'], {
    cwd: ROOT, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'],
  });
} catch (error) {
  raw = `${error.stdout || ''}\n${error.stderr || ''}`;
  const status = typeof error.status === 'number' ? error.status : null;
  // ESLint 发现问题时以 1 退出；其它退出码 = 没跑起来，按失败处理，绝不当成「零问题」
  if (status === null || status !== 1) crashed = true;
}

if (crashed) {
  console.error('✖ ESLint 未能正常执行（拿不到结果）——按失败处理，不放行。');
  console.error(raw.trim().slice(0, 800));
  process.exit(2);
}

let results;
try {
  results = JSON.parse(raw.slice(raw.indexOf('[')));
} catch {
  console.error('✖ 无法解析 ESLint 输出');
  console.error(raw.trim().slice(0, 500));
  process.exit(2);
}

const messages = results.flatMap((r) => r.messages.map((m) => ({
  file: r.filePath.replace(ROOT, '').replace(/^[\\/]/, '').split('\\').join('/'),
  line: m.line,
  rule: m.ruleId || '(fatal)',
  text: (m.message || '').slice(0, 120),
})));
const total = messages.length;
const allowed = baseline.total ?? 0;

if (total > allowed) {
  console.error(`\n✖ lint 问题 ${total} 条，超过基线 ${allowed} 条（不允许新增）。\n`);
  messages.slice(0, 30).forEach((m) => console.error(`  ${m.file}:${m.line}  [${m.rule}] ${m.text}`));
  if (total > 30) console.error(`  …其余 ${total - 30} 条省略`);
  console.error('\n修完后把 eslint-baseline.json 的 total 下调（基线只降不升）。');
  process.exit(1);
}

if (total < allowed) {
  console.log(`✓ lint 问题 ${total} 条，低于基线 ${allowed} —— 可把 eslint-baseline.json 的 total 下调为 ${total}。`);
  process.exit(0);
}
console.log(`✓ lint 问题 ${total} 条，与基线一致（未新增）。`);
