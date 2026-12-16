#!/usr/bin/env node
/**
 * **可达性守卫的破坏自检**：`guardsBite.test.ts` 只能跑 node 测试文件，
 * 而 `verify-reachability.mjs` 是脚本（要起预览 + Chrome）。所以它需要自己的一份。
 *
 * <p>做法（与 `guardsBite` 同一个思路，只是破坏点在 CSS 上）：
 * <ol>
 *   <li>备份 `mcp-tools.css`，注入一条**必然造成横滚**的规则；</li>
 *   <li>重新构建（守卫读的是构建产物，不是源码）；</li>
 *   <li>跑可达性 —— **必须失败**；</li>
 *   <li>字节级还原，重新构建；</li>
 *   <li>再跑一次 —— **必须全绿**。</li>
 * </ol>
 *
 * <p>为什么值得：这条守卫在这一周里救过三次（审计页 KPI 裁切、能力矩阵 15px、
 * 密钥卡片 82px），但它自己「会不会咬」一直靠我手动验。手动验过三次的东西该固化成脚本
 * （本仓已做过四次同类收编）。
 *
 * <p>成本：两次构建 + 两次守卫 ≈ 6 分钟。因此**不进 `npm test`**，也不进 CI 主流程；
 * 改动守卫判据、或想确认它还活着时手动跑：`npm run verify:reachability:bite`。
 */
import { spawn } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';

const CSS = 'src/styles/mcp-tools.css';
const PROBE = [
  '',
  '/* BITE-PROBE（临时）：让审计页的 KPI 行在 390 档必然横滚，验证可达性守卫会红 */',
  '.mcp-kpi-row { overflow-x: auto; min-width: 480px; }',
].join('\n');

const run = (label, args) => new Promise((resolve) => {
  process.stdout.write(`\n── ${label} ─────────────────────────────────\n`);
  const child = spawn(process.execPath, args, { stdio: 'inherit' });
  child.on('exit', (code) => resolve(code ?? 1));
});

const build = async () => {
  const code = await run('构建（vite）', ['node_modules/vite/bin/vite.js', 'build']);
  if (code !== 0) throw new Error('构建失败，自检无法继续');
};

const original = readFileSync(CSS);
let failures = 0;

try {
  // ① 注入破坏
  writeFileSync(CSS, original.toString('utf8') + PROBE, 'utf8');
  await build();
  const broken = await run('可达性（已注入横滚，期望失败）', ['scripts/verify-reachability.mjs']);
  if (broken === 0) {
    console.error('\n[FAIL] 注入了必然横滚的规则，守卫却仍然全绿——它没在守（判据可能已失效）');
    failures += 1;
  } else {
    console.log('\n[OK] 守卫如预期变红');
  }
} finally {
  // ② 字节级还原（断言失败也不能把破坏留在工作区）
  writeFileSync(CSS, original);
  await build();
}

const restored = await run('可达性（已还原，期望全绿）', ['scripts/verify-reachability.mjs']);
if (restored !== 0) {
  console.error('\n[FAIL] 还原后守卫仍红——工作区可能没恢复干净，或存在与本次注入无关的既有失败');
  failures += 1;
} else {
  console.log('\n[OK] 还原后全绿');
}

if (failures) {
  console.error(`\n=== FAIL：${failures} 项不符合预期 ===`);
  process.exit(1);
}
console.log('\n=== PASS：可达性守卫确实会咬，且工作区已还原 ===');
