import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **文档锚点链接守卫**（2026-11-14）。
 *
 * <h3>为什么要这条</h3>
 * `docsConsistency` 已经检查「文件是否存在」，但**文件里的锚点不存在时它管不了**：
 * `CONTRIBUTING.md#8-前端结构债三类问题四种修法` 这种链接，文件在、点进去跳到页首，
 * 读者以为内容被删了。本轮就抓到一个：README 写「四种修法」，而 CONTRIBUTING 标题是
 * 「三种修法」——两边都"存在"，但链接是死的。
 *
 * <h3>规则</h3>
 * 把 GitHub 的标题转锚点规则实现一遍（小写、去标点、空格→连字符、中文保留），
 * 然后校验本仓文档里的每个 `文件#锚点` 链接都能在目标文件里找到对应标题。
 */
const HERE = dirname(fileURLToPath(import.meta.url));

function findRepoRoot(start) {
  let current = start;
  for (let depth = 0; depth < 8; depth += 1) {
    if (existsSync(join(current, 'CONTRIBUTING.md'))) return current;
    const parent = dirname(current);
    if (parent === current) break;
    current = parent;
  }
  throw new Error('找不到仓根');
}

const REPO_ROOT = findRepoRoot(HERE);

/** GitHub 的标题转锚点规则（近似实现，覆盖本仓用到的字符集）。 */
function slugify(heading) {
  return heading
    .trim()
    .toLowerCase()
    // 去掉行内代码标记与加粗标记
    .replace(/[`*]/g, '')
    // 去掉除中文、字母、数字、空格、连字符以外的字符
    .replace(/[^\p{Script=Han}\w\s-]/gu, '')
    // 空格转连字符
    .replace(/\s+/g, '-');
}

/** 提取一个 md 文件里所有标题的锚点。 */
function anchorsOf(file) {
  const text = readFileSync(file, 'utf8').replace(/\r\n/g, '\n');
  return new Set(
    [...text.matchAll(/^#{1,6}\s+(.+)$/gm)].map((m) => slugify(m[1])),
  );
}

const DOCS = [
  'README.md',
  'README_EN.md',
  'CONTRIBUTING.md',
  'CONTRIBUTORS.md',
  'docs/QUICKSTART.md',
  'infrastructure-spring-boot-starter/README.md',
];

test('文档里的「文件#锚点」链接都指向真实存在的标题', () => {
  const offenders = [];
  for (const doc of DOCS) {
    const path = join(REPO_ROOT, doc);
    if (!existsSync(path)) continue;
    const text = readFileSync(path, 'utf8').replace(/\r\n/g, '\n');
    for (const match of text.matchAll(/\]\(([^)\s]*#[^)\s]+)\)/g)) {
      const target = match[1];
      const [filePart, anchor] = target.split('#');
      // 纯页内锚点 → 查自己
      const targetFile = filePart === '' ? path : join(dirname(path), filePart);
      if (!existsSync(targetFile)) continue; // 文件不存在由 docsConsistency 管
      const anchors = anchorsOf(targetFile);
      if (!anchors.has(anchor)) {
        offenders.push(`${doc} -> ${target}（目标文件里没有这个标题）`);
      }
    }
  }
  assert.deepEqual(offenders, [], `死锚点（点进去会跳到页首，读者以为内容被删了）：\n${offenders.join('\n')}`);
});

test('同一概念在不同文档里的叫法必须一致（本轮抓到的「三种 vs 四种」）', () => {
  // CONTRIBUTING 的章节标题是权威
  const contributing = readFileSync(join(REPO_ROOT, 'CONTRIBUTING.md'), 'utf8');
  const heading = /^## 8\.\s*(.+)$/m.exec(contributing);
  assert.ok(heading, 'CONTRIBUTING 缺少第 8 节标题');
  const canonical = heading[1].trim();

  // 其余文档提到这一节时，不该出现矛盾的计数
  const conflicting = [];
  // 权威标题里**同时**含有「三类问题」的「三」和「四条纪律」的「四」——
  // 用 `canonical.includes(数字)` 判断永远为真（"三" 也命中），**判据形同虚设**。
  // 必须精确取出标题里紧跟「种/条」的那个计数词，再比对。
  // 这是本仓第十二次「守卫读取口径」问题：读得不对，守卫看起来在工作。
  const canonicalCount = /[、,]\s*([一二三四五六七八九十\d]+)\s*[种条]/.exec(canonical);
  assert.ok(canonicalCount, `CONTRIBUTING 第 8 节标题里找不到形如「N 种/条」的计数：${canonical}`);
  const authoritative = canonicalCount[1];

  for (const doc of DOCS) {
    const path = join(REPO_ROOT, doc);
    if (!existsSync(path)) continue;
    const text = readFileSync(path, 'utf8');
    // 逐个「三类问题、N 种修法 / N 条纪律」形式的表述与权威计数比对
    for (const match of text.matchAll(/三类问题[、,]\s*([一二三四五六七八九十\d]+)\s*[种条]\s*[修纪]法?/g)) {
      if (match[1] !== authoritative) {
        conflicting.push(`${doc}: 「${match[0]}」但权威标题是「${canonical}」（N=${authoritative}）`);
      }
    }
  }
  assert.deepEqual(conflicting, [], `表述不一致：\n${conflicting.join('\n')}`);
});
