#!/usr/bin/env node
/**
 * 「这次要不要重建 console 产物？」——一句话回答。
 *
 * <p>真机复验前的最小判断：如果自上次复验以来 `console/src` 没变，产物就是同一份
 * （Vite 产物带内容哈希，chunk 名相同即同一字节），可以直接用已有 jar 启动复验，
 * 省掉一次 build + install + package。
 *
 * <p>为什么做成脚本：2026-11-19 我手工跑了两遍这条判断，两次都要记三件事——
 * `<ref>` 该写哪个提交、路径前缀是什么、`console/src` 之外还有哪些目录影响产物。
 * 手记的东西迟早记错，而记错的代价是「以为没变，其实变了」——那会让复验给出
 * 关于旧产物的结论。
 *
 * <p>用法：
 * <pre>
 *   node scripts/console-changed.mjs --since 7263d1fa
 *   node scripts/console-changed.mjs --since HEAD~5 --json
 * </pre>
 * 退出码：0 = 产物未变（可跳过重建）；2 = 产物已变（需要重建）；1 = 用法/环境错误。
 */
import { execFileSync } from 'node:child_process';

const args = process.argv.slice(2);
const argOf = (name, fallback) => {
  const index = args.indexOf('--' + name);
  if (index < 0) return fallback;
  const next = args[index + 1];
  return next === undefined || next.startsWith('--') ? '' : next;
};

const SINCE = argOf('since', '');
const AS_JSON = args.includes('--json');
if (!SINCE) {
  console.error('用法：node scripts/console-changed.mjs --since <commit> [--json]');
  process.exit(1);
}

/** 影响 console 产物的路径：源码与样式；测试/脚本/package.json 都不进产物。 */
const WATCHED = [
  'infrastructure-spring-boot-starter/console/src',
  // 产物由 vite 配置与入口决定，改这两个也算「变了」
  'infrastructure-spring-boot-starter/console/index.html',
  'infrastructure-spring-boot-starter/console/vite.config.ts',
];

/**
 * 必须在**仓根**跑 git：这些路径是仓根相对的。
 *
 * <p>第一版直接在 `console/` 下执行，git 找不到这些路径 → 静默输出空 →
 * 脚本**永远说「未变」**。而「以为没变其实变了」正是这个脚本要防的事故，
 * 它自己却先犯了一次。所以这里显式解析仓根并把它作为 cwd。
 */
let repoRoot;
try {
  repoRoot = execFileSync('git', ['rev-parse', '--show-toplevel'], { encoding: 'utf8' }).trim();
} catch (error) {
  console.error(`[FAIL] 不在 git 仓里：${error.message.split('\n')[0]}`);
  process.exit(1);
}

let changed = [];
try {
  for (const path of WATCHED) {
    const output = execFileSync('git', ['diff', '--name-only', `${SINCE}..HEAD`, '--', path], {
      encoding: 'utf8',
      cwd: repoRoot,
    });
    changed.push(...output.split('\n').filter(Boolean));
  }
} catch (error) {
  console.error(`[FAIL] git diff 失败（${SINCE} 是不是写错了？）：${error.message.split('\n')[0]}`);
  process.exit(1);
}

changed = [...new Set(changed)];
const rebuild = changed.length > 0;

if (AS_JSON) {
  console.log(JSON.stringify({ since: SINCE, rebuild, changed }, null, 2));
} else if (rebuild) {
  console.log(`产物**已变**（自 ${SINCE} 起 ${changed.length} 个文件）：`);
  for (const file of changed.slice(0, 10)) console.log('  ' + file);
  if (changed.length > 10) console.log(`  …另有 ${changed.length - 10} 个`);
  console.log('\n→ 需要 build → install → package → 启动，再做真机复验。');
} else {
  console.log(`产物**未变**（自 ${SINCE} 起 console/src、index.html、vite.config.ts 均无改动）。`);
  // 2026-11-19 实测：**源码没变，chunk 名也会变**。第 144 轮只改了 ConfigContentDrawer，
  // McpAccessPage 的源码一字未动，它的 chunk 名却从 CyMj08IP 变成 B0dd78aD——Vite 的
  // 哈希会卷进模块图/其它 chunk 的 id。所以「和上次同名」不能当判据，「不同名」也不等于出错。
  // 真正该比的是：宿主供出的 chunk 名 == **本地当前构建**的 chunk 名（那条在 verify:deployed 里）。
  console.log('→ 可直接用已有 jar 启动复验（是否同一版由 verify:deployed 拿宿主 chunk 与本地构建比对，别拿「和上次同名」当判据）。');
}

process.exit(rebuild ? 2 : 0);
