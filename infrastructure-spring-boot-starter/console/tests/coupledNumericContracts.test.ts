import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import test from 'node:test';

const STYLES = new URL('../src/styles/', import.meta.url);

/**
 * 「同一个数值写多遍」的机械化检查。
 *
 * <p>2026-11-18 的实际事故：连接页健康带的左侧发丝分隔需要缩进 N，
 * 于是 `padding-left: 24px`、`margin-left: 24px`、`max-width: calc(100% - 22px)`
 * 各写了一遍。第三次上线时缩进从 22 改成 24，calc 没跟着改 —— 每次窄档多 2px 溢出，
 * 而**三处都各自看起来正确**。
 *
 * <p>这类缺陷的共同形状：**一条规则里，同一个几何量用字面量写了多次**。
 * 判据只取最典型、最常见的一种：
 * `calc(100% - Npx)`（或 `calc(100% - Npx)` 的等价写法）必须与同一条规则里的
 * `margin-left: Npx` / `padding-left: Npx` 用**同一个 N**（或统一走 CSS 变量）。
 * 不一致就是漂移，直接红。
 *
 * <p>允许的写法：三处都用 `var(--something)` —— 那说明它们由同一个值驱动，正是修法。
 */

/** 把 CSS 切成 [{ file, selector, body }]，跳过注释。 */
function parseRules(css, file) {
  const withoutComments = css.replace(/\/\*[\s\S]*?\*\//g, '');
  const rules = [];
  const pattern = /([^{}]+)\{([^{}]*)\}/g;
  let match;
  while ((match = pattern.exec(withoutComments)) !== null) {
    rules.push({ file, selector: match[1].trim(), body: match[2] });
  }
  return rules;
}

const FILES = readdirSync(STYLES).filter((name) => name.endsWith('.css'));
const RULES = FILES.flatMap((name) => parseRules(readFileSync(new URL(name, STYLES), 'utf8'), name));

/** 取一条规则里所有的 `calc(100% - X)` 的 X（数字或变量名）。 */
function calcInsets(body) {
  return [...body.matchAll(/calc\(\s*100%\s*-\s*([^)]+)\)/g)]
    .map((m) => m[1].trim())
    .filter((value) => value.length > 0);
}

/** 取一条规则里 margin-left / padding-left 的值。 */
function sideInsets(body) {
  return [...body.matchAll(/(?:margin|padding)-left:\s*([^;]+);/g)]
    .map((m) => m[1].trim())
    .filter((value) => value.length > 0);
}

const RELEVANT = RULES.filter((rule) => calcInsets(rule.body).length > 0 && sideInsets(rule.body).length > 0);

test('解析器确实找到了样本（否则下面的断言等于没跑）', () => {
  assert.ok(RULES.length > 200, `只解析到 ${RULES.length} 条规则，CSS 解析可能失效`);
  assert.ok(
    RELEVANT.length > 0,
    '没有找到任何「calc(100% - …) 与 margin/padding-left 同规现」的规则——判据可能已失效，请复核正则',
  );
});

test('calc(100% - N) 必须与同一规则里的左右缩进用同一个值', () => {
  const offenders = [];
  for (const rule of RELEVANT) {
    const calcs = calcInsets(rule.body);
    const sides = sideInsets(rule.body);
    // 统一走变量是正确写法：说明它们由同一个值驱动，不参与字面量比较
    const usesVariable = calcs.every((value) => value.startsWith('var('))
      && sides.every((value) => value.startsWith('var('));
    if (usesVariable) {
      continue;
    }
    for (const calc of calcs) {
      for (const side of sides) {
        if (calc !== side) {
          offenders.push(
            `${rule.file} · ${rule.selector}：calc(100% - ${calc}) 与 ${side} 不一致`
            + '（同一个几何量写了两遍就会漂——用同一变量驱动）',
          );
        }
      }
    }
  }
  assert.deepEqual(offenders, [], '这些规则的左右缩进与 calc 里的扣减量不一致：\n  ' + offenders.join('\n  '));
});
