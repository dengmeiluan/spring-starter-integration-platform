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
import { execFileSync, spawn } from 'node:child_process';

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
/**
 * 上下文路径：宿主是 `/quotehub`；**预览站是空串**。
 *
 * <p>这两个场景的产物位置不同，必须分开传参——
 * 宿主在 `<ctx>/infrastructure-console/`，预览站的根目录**就是**产物目录：
 * <ul>
 *   <li>有 ctx：`verify-deployed-console --context /quotehub`（它自己拼 `/infrastructure-console`）</li>
 *   <li>无 ctx：`verify-deployed-console --base=`（显式空，不拼前缀）</li>
 * </ul>
 * <p>2026-11-19 我在这里踩过：以为 `--base http://127.0.0.1:8899` 就能验预览站，
 * 结果它被拼成 `…:8899/infrastructure-console`，报「入口 chunk 返回的是 HTML」——
 * 看着像产物坏了，其实是路径算错了。
 */
const CONTEXT = url.pathname.replace(/\/$/, '');
const SKIP_GATE = args.includes('--skip-session-gate') || CONTEXT === '';

const run = (label, script, scriptArgs) => new Promise((resolve) => {
  console.log(`\n── ${label} ─────────────────────────────────────────`);
  const child = spawn(process.execPath, [script, ...scriptArgs], { stdio: 'inherit' });
  child.on('exit', (code) => resolve(code ?? 1));
});

const deployed = await run('产物指纹', 'scripts/verify-deployed-console.mjs', CONTEXT
  ? ['--port', PORT, '--context', CONTEXT]
  : ['--port', PORT, '--base=']);
if (deployed !== 0) {
  // 措辞要准确：产物校验有三种失败（宿主不是这一版 / 源码比构建新 / 标记缺失），
  // 一律说成「不是这一版」会误导排查方向。
  console.error('\n[FAIL] 产物校验不通过（原因见上）——此时代码还没跑起来，会话闸门的结论没有意义');
  process.exit(1);
}

if (SKIP_GATE) {
  // 会话闸门验的是「宿主拒掉无效 token 之后页面怎么说」——预览站没有鉴权，验不了。
  // 与其给一个恒过的假结果，不如明说跳过了哪一道。
  console.log('\n── 会话闸门：跳过（预览站没有鉴权，这一道只对宿主有意义）──');
} else {
  const gate = await run('会话闸门', 'scripts/verify-host-session-gate.mjs', ['--base', BASE]);
  if (gate !== 0) {
    console.error('\n[FAIL] 会话闸门不通过（见上）');
    process.exit(1);
  }
}

// 把「本次验的是哪个提交」记下来：下一次的 console:changed 需要它，
// 而这个 ref 一直靠我记（记错就会得出关于旧产物的结论）。
const head = execFileSync('git', ['rev-parse', '--short', 'HEAD'], { encoding: 'utf8' }).trim();
console.log('');
console.log(`=== PASS：${SKIP_GATE ? '产物指纹' : '产物指纹 + 会话闸门'} 通过（本次验的提交 ${head}）===`);
console.log(`下次复验前先跑：npm run console:changed -- --since ${head}`);
