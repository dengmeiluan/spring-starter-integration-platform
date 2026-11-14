import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **中英 README 事实对等守卫**（2026-11-14）。
 *
 * <h3>为什么要这条</h3>
 * 本轮发现 `README_EN.md` 只有 80 行、`README.md` 有 133 行，而且英文版还写着
 * 「4 surfaces × 3 viewports = 24 shots」——实际早已扩到 **6 面 36 张**。
 * 两份文档各自演进，**没有一条断言把它们钉在一起**，于是英文版静默过期。
 *
 * 这与本仓其它「静默失效」是同一类：没人报错，读者看到的是一份过时的承诺。
 *
 * <h3>钉什么</h3>
 * 不比对文字（译文必然不同），只比对**可核验的事实**：
 * <ol>
 *   <li>测试总数的三个数字（后端 / console / 设计实拍张数）两边一致；</li>
 *   <li>starter 坐标与版本号一致；</li>
 *   <li>章节骨架对等（英文版不得少掉某个主要章节）；</li>
 *   <li>许可协议一致。</li>
 * </ol>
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
const zh = readFileSync(join(REPO_ROOT, 'README.md'), 'utf8').replace(/\r\n/g, '\n');
const en = readFileSync(join(REPO_ROOT, 'README_EN.md'), 'utf8').replace(/\r\n/g, '\n');

/** 抽出文中所有「N 个测试 / N tests」形态的数字。 */
function testCounts(text) {
  // 中文写法是「后端 3456 / console 1040 个测试」——**两个数字挨在同一句里**。
  // 守卫第一版用 `/后端[^\n]{0,20}?(\d{3,5})/` 抓第一个数字，但非贪婪仍然先撞上
  // 「console 1040」里的 1040（因为 3456 与 1040 都在 20 字符窗口内，而它先匹配到后者）。
  // 现在改为各自锚定自己的关键字，不跨关键字取数。
  const backend = /后端\s*(\d{3,5})/.exec(text)?.[1]
    ?? /(\d{3,5})\s*backend tests/i.exec(text)?.[1];
  const consoleCount = /console\s*(\d{3,5})/.exec(text)?.[1]
    ?? /(\d{3,5})\s*console contract tests/i.exec(text)?.[1];
  const shots = /(\d{1,2})\s*张实拍/.exec(text)?.[1]
    ?? /(\d{1,2})\s*shots/i.exec(text)?.[1];
  return { backend, console: consoleCount, shots };
}

test('中英 README 的可核验数字必须一致（后端 / console / 设计实拍）', () => {
  const a = testCounts(zh);
  const b = testCounts(en);
  for (const key of ['backend', 'console', 'shots']) {
    assert.ok(a[key], `中文 README 里找不到 ${key} 的计数`);
    assert.ok(b[key], `英文 README 里找不到 ${key} 的计数`);
    assert.equal(
      a[key],
      b[key],
      `${key} 计数不一致：中文 ${a[key]} / 英文 ${b[key]}——两份文档各自演进就会静默过期`,
    );
  }
});

test('两份 README 引用的 starter 版本一致且与 pom 相同', () => {
  const pom = readFileSync(
    join(REPO_ROOT, 'infrastructure-spring-boot-starter', 'pom.xml'),
    'utf8',
  );
  const pomVersion = /<artifactId>infrastructure-spring-boot-starter<\/artifactId>\s*<version>([^<]+)<\/version>/.exec(pom)[1];
  for (const [name, text] of [['README.md', zh], ['README_EN.md', en]]) {
    assert.ok(text.includes(pomVersion), `${name} 没有引用当前版本 ${pomVersion}`);
  }
});

test('章节骨架对等：英文版不得少掉任一主要章节', () => {
  // 中文侧每个二级标题都应在英文侧有一个对应章节。这里按「章节数量 + 关键锚点」比对，
  // 不比对标题文字（译文必然不同）。
  const zhSections = (zh.match(/^## /gm) || []).length;
  const enSections = (en.match(/^## /gm) || []).length;
  assert.equal(
    enSections,
    zhSections,
    `章节数不等：中文 ${zhSections} / 英文 ${enSections}——英文版缺了章节就是静默降级`,
  );

  // 关键链接两边都要有（它们是读者真正会点的入口）
  for (const target of [
    'docs/QUICKSTART.md',
    'docs/SPI-CONTRACT.md',
    'infrastructure-spring-boot-starter/docs/MCP.md',
    'CONTRIBUTING.md',
    'CONTRIBUTORS.md',
    'LICENSE',
  ]) {
    assert.ok(zh.includes(target), `中文 README 缺少入口 ${target}`);
    assert.ok(en.includes(target), `英文 README 缺少入口 ${target}`);
  }
});

test('许可协议声明一致', () => {
  const zhLicense = /Apache-2\.0/.test(zh);
  const enLicense = /Apache-2\.0/.test(en);
  assert.equal(zhLicense, enLicense, '两份 README 的许可声明不一致');
  assert.ok(zhLicense, 'README 必须声明 Apache-2.0');
});

test('两边的设计实拍张数与真实路线数一致（6 面 × 3 视口 × 亮暗 = 36）', () => {
  // 抓取路由清单的长度作为「面数」的唯一事实来源
  const script = readFileSync(
    join(REPO_ROOT, 'infrastructure-spring-boot-starter', 'console', 'scripts', 'capture-design-review.mjs'),
    'utf8',
  );
  const routesBlock = /ALL_ROUTES\s*=\s*\[([\s\S]*?)\]/.exec(script);
  assert.ok(routesBlock, 'capture-design-review.mjs 里找不到 ALL_ROUTES');
  const routeCount = (routesBlock[1].match(/route:|'/g) || []).length;
  const surfaces = Math.max(1, Math.round(routeCount / 2)); // route: 'x' 与名称各出现一次
  const expected = surfaces * 3 * 2;
  for (const [name, text] of [['README.md', zh], ['README_EN.md', en]]) {
    assert.ok(
      text.includes(String(expected)),
      `${name} 的设计实拍张数应为 ${expected}（${surfaces} 面 × 3 视口 × 亮暗），实际没写对`,
    );
  }
});
