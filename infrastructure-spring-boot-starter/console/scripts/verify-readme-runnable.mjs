// **README 可执行性验证**（2026-11-14）
//
// 回答一个比「README 写得对不对」更硬的问题：**照着 README 逐步敲，真的能跑起来吗？**
//
// 做法：把仓库 clone 到临时目录（无 node_modules / 无 target / 无本地缓存产物），
// 逐字提取 README 里「运行」段落的 bash 命令，按顺序执行，任一步失败即报告。
//
// 为什么必须这么做：
// 实测发现 `infrastructure-demo-host/README.md` 的运行命令有两处错——
//   1. `-Dconsole-build-skip=true` 参数名错了（真实属性是 `console.build.skip`）；
//      无效参数会被 Maven 静默忽略，于是构建仍会去跑 `npm run build`。
//   2. 三条命令都带 `-o`（离线），干净环境的本地仓不全，离线必败。
// **这两处在本机都"能过"**，因为本机有 node_modules 和完整 ~/.m2 缓存。
// 只有真的在干净环境里执行才会暴露——正是「本机能过 ≠ 别人能过」。
//
// 用法：node scripts/verify-readme-runnable.mjs [--keep]
import { execSync } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const keep = process.argv.includes('--keep');

/** 从 README 的「运行」段落里提取 bash 命令（跳过注释行）。 */
function extractRunCommands(readmePath, headingPattern) {
  const text = readFileSync(readmePath, 'utf8').replace(/\r\n/g, '\n');
  const lines = text.split('\n');
  const start = lines.findIndex((l) => headingPattern.test(l));
  if (start < 0) return null;
  // 找该标题下的第一个 ```bash 块
  let blockStart = -1;
  for (let i = start; i < Math.min(start + 20, lines.length); i += 1) {
    if (/^```bash/.test(lines[i])) { blockStart = i + 1; break; }
    if (/^## /.test(lines[i]) && i > start) break;
  }
  if (blockStart < 0) return null;
  const commands = [];
  for (let i = blockStart; i < lines.length; i += 1) {
    if (/^```/.test(lines[i])) break;
    const line = lines[i].trim();
    if (!line || line.startsWith('#')) continue;
    commands.push(line);
  }
  return commands;
}

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

// ── 干净副本 ──────────────────────────────────────────────────────────────
const work = mkdtempSync(join(tmpdir(), 'readme-runnable-'));
const clone = join(work, 'repo');
console.log(`\n=== 克隆到干净目录 ===\n  ${clone}`);
try {
  execSync(`git clone --quiet "${REPO}" "${clone}"`, { stdio: 'pipe' });
  record('clone 成功', true);
} catch (error) {
  record('clone 成功', false, String(error.message).slice(0, 120));
  process.exit(1);
}

const hasNodeModules = existsSync(join(clone, 'infrastructure-spring-boot-starter', 'console', 'node_modules'));
record('干净副本里没有 node_modules', !hasNodeModules);

try {
  // ── 检查 1：参数名是否真实存在 ────────────────────────────────────────
  console.log('\n=== 1) README 里的 -D 参数名必须是 pom 真实属性 ===');
  const demoReadme = join(clone, 'infrastructure-demo-host', 'README.md');
  const starterPom = readFileSync(join(clone, 'infrastructure-spring-boot-starter', 'pom.xml'), 'utf8');
  const readmeText = readFileSync(demoReadme, 'utf8');

  const declaredProps = new Set(
    [...starterPom.matchAll(/<([\w.]+)>[^<]*<\/\1>/g)]
      .map((m) => m[1])
      .filter((name) => name.includes('.')),
  );
  // 从 README 里抓所有 -Dkey=value 的 key
  const usedProps = [...new Set([...readmeText.matchAll(/-D([\w.-]+)=/g)].map((m) => m[1]))]
    // 排除 Maven 内置的（skipTests / maven.* 等）
    .filter((key) => !['skipTests', 'maven.test.skip', 'skip'].includes(key));

  const unknown = usedProps.filter((key) => !declaredProps.has(key));
  record(
    'README 里的 -D 参数名都是真实属性',
    unknown.length === 0,
    unknown.length ? `未知参数：${unknown.join(', ')}（Maven 会静默忽略）` : `检查了 ${usedProps.length} 个`,
  );

  // ── 检查 2：README 命令里不该有 -o（离线）─────────────────────────────
  console.log('\n=== 2) README 命令不得使用 -o（离线）===');
  const runCommands = extractRunCommands(demoReadme, /^## 运行/) || [];
  record('提取到运行命令', runCommands.length > 0, `${runCommands.length} 条`);
  const offlineCommands = runCommands.filter((cmd) => /(^|\s)-o(\s|$)/.test(cmd));
  record(
    '运行命令里没有 -o 离线参数',
    offlineCommands.length === 0,
    offlineCommands.length
      ? `干净环境的本地仓不全，离线必败：${offlineCommands[0].slice(0, 60)}`
      : '',
  );

  // ── 检查 3：按 README 顺序真实执行 ────────────────────────────────────
  console.log('\n=== 3) 按 README 顺序真实执行（这一步最慢）===');
  // ⚠ 执行方式：README 假设读者**从 infrastructure-demo-host/ 开始**，
  // 命令里用的是相对路径（`cd ../infrastructure-spring-boot-starter/console`、`cd ..`）。
  // 第一版把 cd 目标做字符串替换，`cd ..` 这种简写无法识别，
  // 于是 `cd ../` 之后停在仓库根、找不到 pom（MissingProjectException）——
  // **那是验证脚本的缺陷，不是 README 的缺陷**。现在改用「维护一个虚拟 cwd」：
  // 解析每条命令里的 cd，累乘到真实路径上，再把 mvn/npm 命令在该目录下执行。
  const demoDir = join(clone, 'infrastructure-demo-host');
  const env = { ...process.env };
  let cwd = demoDir;
  for (const cmd of runCommands) {
    // 跳过长驻进程：它等价于 java -jar，已由 verify-demo-host.mjs 覆盖
    if (/spring-boot:run/.test(cmd)) {
      console.log(`  SKIP  ${cmd}（长驻进程，等价路径已由 verify-demo-host.mjs 覆盖）`);
      continue;
    }
    // 把一条 `cd A && cd B && cmd` 的复合命令拆开，逐段维护 cwd
    const segments = cmd.split('&&').map((s) => s.trim()).filter(Boolean);
    let ok = true;
    let lastError = '';
    for (const segment of segments) {
      const cdMatch = /^cd\s+(.+)$/.exec(segment);
      if (cdMatch) {
        const rawTarget = cdMatch[1].trim().replace(/^["']|["']$/g, '');
        const next = rawTarget.startsWith('/')
          ? rawTarget
          : join(cwd, rawTarget);
        if (!existsSync(next)) {
          ok = false;
          lastError = `cd 目标不存在：${rawTarget}（解析为 ${next}）`;
          break;
        }
        cwd = next;
        continue;
      }
      // 非 cd 段：在该目录执行
      try {
        execSync(segment, { cwd, stdio: 'pipe', env, shell: true, timeout: 900_000 });
      } catch (error) {
        ok = false;
        lastError = String(error.stdout || error.message)
          .split('\n')
          .filter((l) => /ERROR|BUILD FAILURE|Cannot|not found/.test(l))
          .slice(-3)
          .join(' | ')
          .slice(0, 220);
        break;
      }
    }
    record(`执行成功：${cmd.slice(0, 58)}`, ok, lastError);
  }
} finally {
  if (keep) {
    console.log(`\n  保留临时目录：${work}`);
  } else {
    try { rmSync(work, { recursive: true, force: true }); } catch { /* ignore */ }
  }
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail}`));
console.log(`\n  ${failed.length === 0
  ? '✓ 照着 README 做能跑起来'
  : '✗ README 与真实可执行性不符——这是新用户的第一站，必须能照抄'}`);
process.exit(failed.length ? 1 : 0);
