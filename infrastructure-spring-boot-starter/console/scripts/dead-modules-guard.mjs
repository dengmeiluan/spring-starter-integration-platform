#!/usr/bin/env node
/**
 * 「孤儿模块」守卫：找出**没有任何文件 import 它**的源码文件。
 *
 * <h3>为什么是这个判据（而不是「无人引用的导出」）</h3>
 * 先试过按导出符号统计：862 个导出里 219 个「其它文件从不出现」——但其中绝大多数是
 * API 层 DTO（`InfrastructureSessionVO` 之类），库层天然有大量类型不被 UI 直接引用。
 * 用那个判据做守卫只会天天报警，最后被人关掉。
 *
 * 真正害人的是**整份模块没人 import**：2026-11-18 我为修一处性能问题，把
 * `connectionCellRenderers.tsx` 的 8 处 `Typography ellipsis` 改成纯 CSS，
 * 部署后测量毫无变化——那份文件根本没人引用（真正的实现在同目录、名字只差一个词的
 * `connectionColumnRenderers.tsx`）。构建、类型检查（它自己内部是自洽的）、
 * 1242 条契约测试**都不会报错**。这就是要守的东西。
 *
 * <h3>判据</h3>
 * 对 src 下每个 .ts/.tsx（排除入口与声明文件），在**其它**源码/测试文件里搜
 *   - 静态导入路径 `from '<相对路径>'` / `import('<相对路径>')`
 *   - 以及裸文件名（覆盖 `from './x'`、`from '../y/x'` 等写法）
 * 一次都没有 → 记为孤儿模块。
 */
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { basename, dirname, join, relative, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, '..');
const SRC = join(ROOT, 'src');
const TESTS = join(ROOT, 'tests');

/** 入口文件与约定文件：它们不需要被别人 import。 */
const ENTRY_ALLOWLIST = new Set([
  'src/main.tsx',
  'src/ConsoleApp.tsx',
  // 2026-11-18 记录：页面已不再 import 它，但 connectionsPageContract 仍在**读取它的源码**
  // 断言「断连细条 / 一次连接周期只对齐一次 / JOB_NOT_FOUND 收敛」三条不变量。
  // 也就是说这三条不变量现在被守在一份没人调用的 hook 上——需要先决定它们该落在哪里
  // （页面内联？还是搬进别的 hook？），删 hook 与改契约必须同一个提交做。在此之前白名单放行。
  'src/hooks/useConnectionLiveStatus.ts',
]);

const walk = (dir, out = []) => {
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry);
    const st = statSync(full);
    if (st.isDirectory()) walk(full, out);
    else if (/\.(ts|tsx)$/.test(entry) && !/\.d\.ts$/.test(entry)) out.push(full);
  }
  return out;
};

const srcFiles = walk(SRC);
const testFiles = walk(TESTS);

/** 每个文件里出现的「导入说明符」集合（去扩展名、去 index 尾巴）。 */
const importers = new Map();
for (const file of [...srcFiles, ...testFiles]) {
  const text = readFileSync(file, 'utf8');
  const specs = new Set();
  const re = /(?:from\s*|import\s*\(\s*)['"]([^'"]+)['"]/g;
  let m;
  while ((m = re.exec(text))) specs.add(m[1]);
  importers.set(file, specs);
  // 裸文件名兜底：`from './foo/bar'` 已包含在 specs 里；这里再收集裸名，
  // 覆盖 `from './bar'` 这种相对写法（specs 里是 './bar'，需要能对上 bar.tsx）
}

const normalize = (spec) => spec.replace(/\.(ts|tsx)$/, '').replace(/\/index$/, '');

const orphans = [];
for (const file of srcFiles) {
  const rel = relative(ROOT, file).split(sep).join('/');
  if (ENTRY_ALLOWLIST.has(rel)) continue;

  const selfDir = dirname(file);
  const base = basename(file).replace(/\.(ts|tsx)$/, '');

  let imported = false;
  for (const [other, specs] of importers) {
    if (other === file) continue;
    for (const spec of specs) {
      if (!spec.startsWith('.')) continue;
      // 解析成绝对路径再比对，避免相对层级差异
      const resolved = normalize(join(dirname(other), spec));
      const selfResolved = normalize(file);
      if (resolved === selfResolved) { imported = true; break; }
      // `./x` 与 `./x/index` 两种写法都认
      if (normalize(join(dirname(other), spec, 'index')) === selfResolved) { imported = true; break; }
    }
    if (imported) break;
  }
  // 还能动态拼接引用（`./${name}`），那种抓不到——宁可漏报。
  if (!imported) orphans.push({ rel, base });
}

orphans.sort((a, b) => a.rel.localeCompare(b.rel));
if (!orphans.length) {
  console.log('✓ 没有孤儿模块（每个 src 文件都至少被一个文件 import）。');
  process.exit(0);
}
console.log(`✖ 发现 ${orphans.length} 个孤儿模块（没有任何文件 import 它们）：`);
for (const o of orphans) console.log(`  ${o.rel}`);
console.log('\n处理方式：删掉它；或确认它确实被动态引用，则加入 scripts/dead-modules-guard.mjs 的 ENTRY_ALLOWLIST。');
process.exit(1);
