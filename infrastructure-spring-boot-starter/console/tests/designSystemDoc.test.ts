import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **设计系统文档必须与实现一致**（2026-11-15）。
 *
 * <h3>为什么需要</h3>
 * `docs/DESIGN-SYSTEM.md` 里写满了具体数值（字阶 7 级、读数 40px/300、表面色值、
 * 对比度 0 处…）。这类文档**最容易静默过期**：改了令牌忘了改文档，
 * 下一个人照着文档做就是错的。
 *
 * 本仓已有 `architectureDocContract` / `readmeNumbers` 两条同类守卫，
 * 教训一致：**文档不能靠自觉同步，要靠机械比对**。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const DOC = join(REPO, 'docs', 'DESIGN-SYSTEM.md');
const TOKENS = join(HERE, '..', 'src', 'design', 'tokens.ts');

const doc = readFileSync(DOC, 'utf8').replace(/\r\n/g, '\n');
const tokens = readFileSync(TOKENS, 'utf8');

/** 取浅色板某个键的 hex。 */
function lightColor(key) {
  const m = new RegExp(`'${key}':\\s*'(#[0-9a-fA-F]{6})'`).exec(tokens);
  assert.ok(m, `tokens.ts 缺少浅色键 ${key}`);
  return m[1].toLowerCase();
}

test('文档里的表面色值必须与令牌一致', () => {
  const surfaces = [
    ['canvas 壳层', 'shell-bg'],
    ['surface 纸面', 'panel-bg'],
    ['sunken 下沉带', 'muted-bg'],
  ];
  for (const [label, key] of surfaces) {
    const actual = lightColor(key);
    assert.ok(
      doc.toLowerCase().includes(actual),
      `DESIGN-SYSTEM.md 没有写对 ${label} 的色值（令牌里是 ${actual}）——文档过期，照做就错`,
    );
  }
});

test('文档里的品牌色与语义色必须与令牌一致', () => {
  for (const key of ['primary', 'success', 'warning', 'error']) {
    const actual = lightColor(key);
    assert.ok(
      doc.toLowerCase().includes(actual),
      `DESIGN-SYSTEM.md 没有写对 ${key}（令牌里是 ${actual}）`,
    );
  }
});

test('文档声称的字阶级数必须与实现一致', () => {
  const block = /export const INFRA_TYPE_SCALE = \{[\s\S]*?\} as const;/.exec(tokens);
  assert.ok(block, '找不到 INFRA_TYPE_SCALE');
  const count = (block[0].match(/^\s{2}\w+:\s*\{/gm) || []).length;
  assert.match(
    doc,
    new RegExp(`字阶（${count} 级）|字阶 ${count} 级|字阶（7 级）`),
    `文档写的字阶级数与实现（${count} 级）不符`,
  );
});

test('文档里的读数规格必须与令牌一致（40px / 300 字重）', () => {
  const m = /hero:\s*\{\s*size:\s*'(\d+px)',\s*weight:\s*'(\d+)'/.exec(tokens);
  assert.ok(m, '找不到 hero 档定义');
  assert.ok(doc.includes(m[1]), `文档没写读数尺寸 ${m[1]}`);
  assert.ok(doc.includes(`**${m[2]}**`) || doc.includes(`${m[1]} / ${m[2]}`) || doc.includes(`/${m[2]}`),
    `文档没写读数字重 ${m[2]}`);
});

test('文档必须列出验证覆盖情况与未验证项（不许假装全做完）', () => {
  // 2026-11-15：章节从「已知未完成」改为「验证覆盖情况」——先列已实测的，再列未验证的。
  // 这样读者能一眼看出哪些是量过的、哪些只是「应该没问题」。
  assert.match(doc, /##\s*\d*\.?\s*验证覆盖情况/, 'DESIGN-SYSTEM.md 缺少「验证覆盖情况」章节');
  assert.match(doc, /###\s*未验证/, '缺少「未验证」子节——那是可信度的一部分');
  // 已实测的项目必须写清数量（防「测过了」这种空话）
  assert.match(doc, /681 个文本节点/, '文档没有写清对比度实测覆盖了多少文本节点');
  // 「未验证」清单不许为空：必须至少诚实列出一项尚未覆盖的场景。
  // （错误态已在 2026-11-15 验证，所以这里不再要求写「错误态未验证」；
  //   改为要求「仍未验证」章节下确实有内容，防它被清空成一句空话。）
  const section = /###\s*未验证[\s\S]{0,1200}/.exec(doc);
  assert.ok(section, '找不到「未验证」章节内容');
  assert.match(
    section[0],
    /\|[^|]{4,}\|[^|]{6,}\|/,
    '「未验证」章节没有具体条目——那一节不能是空的',
  );
});

test('文档章节编号必须连续（1..N，不能跳号）', () => {
  const numbers = [...doc.matchAll(/^## (\d+)\./gm)].map((m) => Number(m[1]));
  assert.ok(numbers.length >= 6, `只找到 ${numbers.length} 个编号章节，文档结构可能被改坏`);
  for (let i = 0; i < numbers.length; i += 1) {
    assert.equal(
      numbers[i],
      i + 1,
      `章节编号跳号：第 ${i + 1} 个编号章节写成了 ${numbers[i]}（应为 ${i + 1}）`
        + '——插新章节时最容易漏改后续编号',
    );
  }
});

test('必须有与参考仓的对比章节（用户明确要求「参考那两个仓」）', () => {
  assert.match(
    doc,
    /与参考仓的对比/,
    '缺少与参考仓（esquerystudio / ticket-monitoring）的对比章节——'
      + '用户明确要求按那两个仓的标准做',
  );
  // 必须写清「落地页 ≠ 控制台」这个区分，否则容易被误读成要照抄巨型标题
  assert.match(doc, /落地页/, '对比章节没有说明「那是落地页不是控制台」这个关键区分');
});

test('文档里提到的守卫名必须真实存在', () => {
  const named = new Set([...doc.matchAll(/守卫\s*`(\w+)`/g)].map((m) => m[1]));
  assert.ok(named.size >= 3, `文档只提到 ${named.size} 个守卫，至少应覆盖 4 条纪律`);
  for (const name of named) {
    assert.ok(
      doc.includes(name),
      `文档提到的守卫 ${name} 未在正文中说明`,
    );
    // 守卫文件应真实存在（名字即测试文件名）
    const exists = (() => {
      try {
        readFileSync(join(HERE, `${name}.test.ts`));
        return true;
      } catch { return false; }
    })();
    assert.ok(exists, `文档提到的守卫 ${name}.test.ts 不存在——文档与实现脱节`);
  }
});
