import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

/**
 * 死样式守卫：CSS 里声明、但源码里**从未出现**的类名。
 *
 * <p>为什么值得守：CSS 只增不减时，「这条还能不能改」会变成靠考古判断。
 * 2026-11-18 本轮就用同类普查在 `mcp-tools.css` 里查出 `.mcp-key-name`
 * （第 8 轮把名称换成按钮后遗留）——它靠人眼看是看不出来的。
 *
 * <p>两个必须处理的坑（否则守卫会误报，误报几次之后就会被关掉）：
 * <ol>
 *   <li>**动态拼接**：`infra-ddl-token-${token.kind}`、`infra-semantic-tag--${tone}`
 *       这类类名在源码里只以「前缀 + ${」出现，按完整类名匹配会把一整族判死；</li>
 *   <li>**前缀遮蔽**：`mcp-key-name` 是 `mcp-key-name-button` 的前缀，
 *       用 `String.includes` 会把死类名判活（本轮第一次普查就是这么漏的）。</li>
 * </ol>
 */

const CONSOLE = new URL('..', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1');
const STYLE_DIR = join(CONSOLE, 'src', 'styles');

/** 只查「页面/组件自有前缀」：`is-active` 这类通用修饰语到处复用，查了只会误报。 */
const OWNABLE = /^(mcp|infra|qh|page|console|shell|demo|rs)-/;

/**
 * 已知遗留死样式（**基线，只减不增**）。
 *
 * <p>都在 `resource-locator.css` 里，且该文件自己留了注释：
 * 「本族三条规则没有对应的容器基础规则、页面也未挂载该类，属遗留死样式——
 * 按「不删整条规则」的纪律只归零，留给后续清理」。
 * 本守卫把它们冻结在这里，其余文件一律不许新增。
 */
const KNOWN_DEAD = new Map([
  ['infra-refresh-source-result-list', 'resource-locator.css 遗留（见该文件「留给后续清理」注释）'],
  ['infra-refresh-progress-heading', 'resource-locator.css 遗留'],
  ['infra-refresh-progress-metrics', 'resource-locator.css 遗留'],
  ['infra-detail-summary-band', 'resource-locator.css 遗留'],
  ['infra-drawer-section-heading', 'resource-locator.css 遗留'],
  ['infra-location-filters', 'resource-locator.css 遗留'],
  ['infra-source-metadata-grid', 'resource-locator.css 遗留'],
]);

function collectSources(): string {
  const parts: string[] = [];
  const walk = (dir: string) => {
    for (const name of readdirSync(dir)) {
      const p = join(dir, name);
      const st = statSync(p);
      if (st.isDirectory()) {
        walk(p);
      } else if (/\.(tsx?|mjs)$/.test(name)) {
        parts.push(readFileSync(p, 'utf8'));
      }
    }
  };
  walk(join(CONSOLE, 'src'));
  walk(join(CONSOLE, 'scripts'));
  return parts.join('\n');
}

/**
 * 类名在源码里以「前缀 + ${」或「前缀 + <」出现 → 视为动态拼接，不算死。
 *
 * <p>⚠ 前缀必须**保留至少 2 段**才参与判断（`mcp-dead-` 可以，退到 `mcp-` 不行）。第一版允许退到 1 段，
 * 而源码里确实存在 `mcp-${…}` 这类片段，于是整个 `mcp-*` 家族都被判成「动态拼接」
 * ——守卫当场变成睁眼瞎（实测：塞一条 `.mcp-dead-probe` 进去也不报）。
 * 动态拼接的判据必须足够具体，否则它会把真问题一起豁免掉。
 */
function isDynamicallyComposed(cls: string, haystack: string): boolean {
  let index = cls.lastIndexOf('-');
  while (index > 0) {
    const prefix = cls.slice(0, index + 1);
    const segments = prefix.slice(0, -1).split('-').filter(Boolean).length;
    if (segments < 2) {
      return false;
    }
    if (haystack.includes(`${prefix}\${`) || haystack.includes(`${prefix}<`)) {
      return true;
    }
    index = cls.lastIndexOf('-', index - 1);
  }
  return false;
}

test('CSS 里的自有类名必须在源码中出现（动态拼接的除外，遗留死样式在基线内）', () => {
  const haystack = collectSources();
  const dead: string[] = [];

  for (const file of readdirSync(STYLE_DIR).filter((f) => f.endsWith('.css'))) {
    const css = readFileSync(join(STYLE_DIR, file), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
    const classes = new Set<string>();
    for (const m of css.matchAll(/\.([a-zA-Z][a-zA-Z0-9-]*)/g)) {
      if (OWNABLE.test(m[1])) {
        classes.add(m[1]);
      }
    }
    for (const cls of classes) {
      // 词边界匹配：`mcp-key-name` 不能因为存在 `mcp-key-name-button` 就被判活
      const token = new RegExp(`(?<![a-zA-Z0-9-])${cls.replace(/-/g, '\\-')}(?![a-zA-Z0-9-])`);
      if (token.test(haystack)) {
        continue;
      }
      if (isDynamicallyComposed(cls, haystack)) {
        continue;
      }
      dead.push(cls);
    }
  }

  const added = dead.filter((cls) => !KNOWN_DEAD.has(cls));
  assert.deepEqual(
    added,
    [],
    '这些类名在 CSS 里声明、源码里从未出现——死样式会让人不敢改也不敢删。\n'
      + '删掉规则，或（确实动态拼接时）在写法上让前缀可被识别。\n'
      + added.join('\n'),
  );
});

test('基线必须只减不增：已删除的死样式要从基线里删掉', () => {
  const haystack = collectSources();
  const stale = [];
  for (const cls of KNOWN_DEAD.keys()) {
    const token = new RegExp(`(?<![a-zA-Z0-9-])${cls.replace(/-/g, '\\-')}(?![a-zA-Z0-9-])`);
    // 源码里真的出现了 → 它已经不是死样式了，基线该删
    if (token.test(haystack) && !isDynamicallyComposed(cls, haystack)) {
      stale.push(`${cls}（源码已引用，请从基线删除）`);
    }
    // CSS 里也没了 → 规则已删，基线也该删
    const stillInCss = readdirSync(STYLE_DIR)
      .filter((f) => f.endsWith('.css'))
      .some((f) => readFileSync(join(STYLE_DIR, f), 'utf8').includes(`.${cls}`));
    if (!stillInCss) {
      stale.push(`${cls}（CSS 规则已删，请从基线删除）`);
    }
  }
  assert.deepEqual(stale, [], '基线里有该删的条目：\n' + stale.join('\n'));
});

test('守卫自身有效：前缀遮蔽与动态拼接都不会被误判', () => {
  const haystack = 'className={`infra-ddl-token-${kind}`}\n<span className="mcp-key-name-button" />';

  // 前缀遮蔽：mcp-key-name 不该因为 button 版本存在而被判活
  const shadowed = /(?<![a-zA-Z0-9-])mcp\-key\-name(?![a-zA-Z0-9-])/.test(haystack);
  assert.equal(shadowed, false, '前缀遮蔽没有生效——死类名会被判活');

  // 动态拼接：infra-ddl-token-keyword 应被识别为「前缀 + ${」
  assert.equal(isDynamicallyComposed('infra-ddl-token-keyword', haystack), true, '动态拼接识别失效');
});

test('守卫自身有效：短前缀不许把整族类名豁免成「动态拼接」', () => {
  // 实测冒烟：源码里存在 `mcp-${…}` 片段，第一版允许前缀退到 `mcp-`，
  // 于是塞一条 `.mcp-dead-probe` 也不会报——守卫整体失效。
  const haystack = 'className={`mcp-${kind}`}';
  assert.equal(
    isDynamicallyComposed('mcp-dead-probe', haystack),
    false,
    '前缀退化到 1 段会把整个 mcp-* 家族免检——动态拼接要求前缀至少 2 段',
  );
  // 3 段前缀仍然有效
  assert.equal(isDynamicallyComposed('mcp-dead-probe', 'x={`mcp-dead-${kind}`}'), true, '2 段前缀应被识别');
});
