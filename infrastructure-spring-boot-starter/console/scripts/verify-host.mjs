#!/usr/bin/env node
/**
 * 宿主真机复验**一条命令**：产物指纹 + 会话闸门。
 *
 * <p>这两件以前是两条命令（`verify-deployed-console` / `verify-host-session-gate`），
 * 每轮复验都要敲两遍并记住各自的参数名（`--context` vs `--base`）。第三次这样之后
 * 就该合成一条——本仓已经在第 62/74/89 轮各做过一次同样的收编。
 *
 * <p>前置：宿主已启动（`quotehub/scripts/boot_local.mjs …`）。
 *
 * <pre>
 *   npm run verify:host -- --base http://127.0.0.1:7788/quotehub
 * </pre>
 *
 * <p>退出码：两道都过才是 0；任一失败即 1。
 */
import { spawn } from 'node:child_process';

const args = process.argv.slice(2);
const argOf = (name, fallback) => {
  const index = args.indexOf('--' + name);
  if (index < 0) return fallback;
  const next = args[index + 1];
  return next === undefined || next.startsWith('--') ? '' : next;
};

const BASE = argOf('base', 'http://127.0.0.1:7788/quotehub').replace(/\/$/, '');
const url = new URL(BASE);
const PORT = url.port || '80';
const CONTEXT = url.pathname.replace(/\/$/, '');

const run = (label, script, scriptArgs) => new Promise((resolve) => {
  console.log(`\n── ${label} ─────────────────────────────────────────`);
  const child = spawn(process.execPath, [script, ...scriptArgs], { stdio: 'inherit' });
  child.on('exit', (code) => resolve(code ?? 1));
});

const deployed = await run('产物指纹', 'scripts/verify-deployed-console.mjs', ['--port', PORT, '--context', CONTEXT]);
if (deployed !== 0) {
  // 措辞要准确：产物校验有三种失败（宿主不是这一版 / 源码比构建新 / 标记缺失），
  // 一律说成「不是这一版」会误导排查方向。
  console.error('\n[FAIL] 产物校验不通过（原因见上）——此时代码还没跑起来，会话闸门的结论没有意义');
  process.exit(1);
}

const gate = await run('会话闸门', 'scripts/verify-host-session-gate.mjs', ['--base', BASE]);
if (gate !== 0) {
  console.error('\n[FAIL] 会话闸门不通过（见上）');
  process.exit(1);
}

console.log('\n=== PASS：产物指纹 + 会话闸门 均通过 ===');
