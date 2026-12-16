#!/usr/bin/env node
/**
 * 生成 `scripts/README.md`——把 scripts/ 下的每个脚本的「它回答什么问题」列成一张表。
 *
 * <p>为什么生成而不是手写：手写清单一定会漂（本仓已经因为「清单说小了」修过三次）。
 * 这里从每个脚本自己的头注释取第一句；**没有头注释的如实标成「缺头注释」**，
 * 不替它编一句——编出来的说明比没有更糟。
 *
 * <p>判定「需要什么前置」的做法：扫源码里是否出现 CDP/Chrome 字样（需要浏览器）、
 * 是否出现「宿主」与 `--base`（需要宿主在跑）。这是启发式，但**可复核**——
 * 表里点名的前置条件都能在同一文件里找到依据。
 *
 * <p>用法：`node scripts/build-scripts-index.mjs`（`npm test` 里有一条守卫会比对
 * README 与目录是否一致；不一致就红，提醒重跑本脚本）。
 */
import { readdirSync, readFileSync, writeFileSync } from 'node:fs';

const DIR = new URL('./', import.meta.url);
const OUT = new URL('./README.md', DIR);

/** 取脚本头注释的第一句（`*` 或 `//` 开头都算）。 */
function describe(source) {
  // 按 `\r?\n` 切：本仓文件是 CRLF，若只按 `\n` 切，行尾会留 `\r`，
  // 而正则里的 `.` **不匹配 `\r`**、`$` 又要求行尾在 `\r` 之后——整行永远匹配不上。
  // 第一版就是这么把两个有明显头注释的脚本误标成「缺头注释」的。
  const lines = source.split(/\r?\n/).slice(0, 40);
  for (const line of lines) {
    const match = line.match(/^\s*(?:\*|\/\/)\s*(.+)$/);
    if (!match) continue;
    // `/**` 与 `*/` 这类标记行本身没有内容
    const text = match[1].replace(/^\/+|\*+\/$/g, '').trim();
    if (text.length < 6) continue;
    // 结构性小标题跳过（它们不是「这个脚本回答什么」）
    if (/^(为什么|用法|前置|注意|实现要点|示例|做法|判据)[:：]?$/.test(text)) continue;
    const sentence = text.split(/(?<=。)/)[0].replace(/[`*]/g, '').trim();
    if (sentence.length > 4) return sentence;
  }
  return '';
}

function prerequisites(source) {
  const needs = [];
  // 先剥块注释，再看**真实调用**——本仓第六条纪律（读源码前先剥注释）在这里同样适用：
  // 第一版没剥，于是本脚本自己文档里的示例命令（`--base …:7788`）把它判成「需要宿主」。
  const code = source.replace(/\/\*[\s\S]*?\*\//g, '');
  if (/remote-debugging-port|CDP_PORT|chrome\.exe|CHROME_PATH|--headless/i.test(code)) needs.push('Chrome');
  if (/--base|7788/.test(code)) needs.push('宿主在跑');
  if (/spawn\([^)]*flat-preview/.test(code)) needs.push('自动起预览站');
  return needs.join(' / ') || '—';
}

const files = readdirSync(DIR).filter((name) => name.endsWith('.mjs')).sort();
/**
 * 例外表：脚本自己的**正文**里包含示例命令时，启发式会把它误判成「需要那些前置」。
 * 目前只有本生成器会这样——它在「常见场景该跑哪个」表里写了 `--base …:7788`，
 * 于是把自己判成「需要宿主」。这种误判要显式列出来，不是靠调正则掩盖。
 */
const PREREQ_OVERRIDES = new Map([['build-scripts-index.mjs', '—（本脚本生成索引，无前置）']]);

const rows = files.map((name) => {
  const source = readFileSync(new URL(name, DIR), 'utf8');
  const description = describe(source);
  return {
    name,
    description: description || '**缺头注释**——补一行说明它回答什么问题',
    needs: PREREQ_OVERRIDES.get(name) ?? prerequisites(source),
  };
});

const missing = rows.filter((row) => row.description.startsWith('**缺头注释**')).length;

/**
 * 「常见场景该跑哪个」里的每条命令都要能被验证，否则它就是一句会过期的建议。
 *
 * <p>做法：把表格文本里出现的 `npm run <name>` 逐个对照 `package.json` 的 scripts——
 * 名字不存在就在该行末尾标 `⚠ 命令不存在`，并让生成器以非零码退出。
 * 守卫（`tests/scriptsIndexContracts.test.ts`）再断言 README 里不许留下这个标记，
 * 于是「删了个 npm script 却没改索引」会当场红。
 */
const pkg = JSON.parse(readFileSync(new URL('../package.json', DIR), 'utf8'));
const missingScripts = new Set();
const checkCommand = (line) => {
  let checked = line;
  for (const match of line.matchAll(/npm run ([a-z:-]+)/g)) {
    if (!(match[1] in pkg.scripts)) {
      missingScripts.add(match[1]);
      checked = checked.replace(line, line + ' ⚠ 命令不存在');
    }
  }
  return checked;
};
const doc = [
  '# scripts/ 索引（自动生成，勿手改）',
  '',
  '> 由 `node scripts/build-scripts-index.mjs` 生成；`tests/scriptsIndexContracts.test.ts` 会比对',
  '> 本文件与目录是否一致——**加了脚本没重跑就会红**。说明取自各脚本自己的头注释。',
  '',
  `共 **${rows.length}** 个脚本，其中 **${missing}** 个缺头注释。`,
  '',
  '| 脚本 | 它回答什么问题 | 前置 |',
  '|---|---|---|',
  ...rows.map((row) => `| \`${row.name}\` | ${row.description} | ${row.needs} |`),
  '',
  '## 常见场景该跑哪个',
  '',
  '| 场景 | 命令 |',
  '|---|---|',
  checkCommand('| 提交前 | `npm test`（契约 + 元守卫 + 破坏自检） |'),
  checkCommand('| 只改样式/布局 | `npm run verify:reachability`（四档 × 十二路由 × 五项，自带预览与 Chrome） |'),
  checkCommand('| 要确认可达性守卫自己还活着 | `npm run verify:reachability:bite`（约 6 分钟） |'),
  checkCommand('| 部署到宿主后 | `npm run verify:host -- --base http://127.0.0.1:7788/portal` |'),
  checkCommand('| 只想确认宿主供出的是最新产物 | `npm run verify:deployed -- --port 7788 --context /portal` |'),
  checkCommand('| 想看真实渲染效果 | `npm run preview` 后开 `http://127.0.0.1:8899/index.html#/mcp` |'),
  checkCommand('| 生成开源 Showcase 截图 | npm run build:demo 和 npm run capture:oss-screenshots |'),
  checkCommand('| 验证 GitHub Pages 站点 | npm run build:demo 和 npm run verify:landing |'),
  '',
].join('\n');

writeFileSync(OUT, doc, 'utf8');
console.log(`OK scripts/README.md（${rows.length} 个脚本，${missing} 个缺头注释）`);
if (missingScripts.size > 0) {
  console.error('⚠ 场景表里引用了不存在的 npm script：' + [...missingScripts].join(', '));
  process.exitCode = 1;
}
