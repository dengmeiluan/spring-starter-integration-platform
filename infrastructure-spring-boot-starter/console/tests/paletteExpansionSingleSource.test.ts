import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 调色板展开出口单源守卫（2026-12-03 收编）。
 *
 * 收编前 PageQuickPalette 与配置中心 ⌘K 面板各写一份：
 *   · 常量 320 / 960 / 9 各一份；
 *   · <button data-testid=... aria-expanded ...>展开全部 N 条 ›</button> 各一份，
 *     title/文案逐字相同。
 * 改判例要改两处，漏一处就是两种展开手感。
 *
 * 收编后契约：
 *   · 常量与按钮只在 src/components/console/PaletteExpandButton.tsx；
 *   · 两处面板只传 testId / expanded / count 与场地样式。
 *
 * 守卫带牙：负控证明手写出口按钮会被抓、注释里的说明不算。
 */

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../src');

function walk(dir: string, out: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walk(full, out);
    } else if (/\.(ts|tsx)$/.test(entry.name)) {
      out.push(full);
    }
  }
  return out;
}

const CONST_RE = /const PALETTE_LIST_MAX_COLLAPSED = 320;/;
const HANDWRITTEN_BUTTON_RE = /<button[\s\S]{0,200}?data-testid="(?:cc-palette-expand|page-quick-palette-expand)"/;

/** 纯函数：给定「文件 → 源码」，返回仍在代码里定义常量 / 手写展开钮的文件。 */
export function findPaletteExpansionDuplicates(sources: Record<string, string>): string[] {
  return Object.keys(sources)
    .filter((file) => {
      const code = stripComments(sources[file]);
      return CONST_RE.test(code) || HANDWRITTEN_BUTTON_RE.test(code);
    })
    .sort();
}

test('负控：重复常量与手写出口按钮被抓到，注释里的说明不算', () => {
  assert.deepEqual(
    findPaletteExpansionDuplicates({
      'Page.tsx': 'const PALETTE_LIST_MAX_COLLAPSED = 320;',
    }),
    ['Page.tsx'],
    '负控失效：重复的调色板常量抓不到',
  );
  assert.deepEqual(
    findPaletteExpansionDuplicates({
      'Panel.tsx': '<button type="button" data-testid="cc-palette-expand" aria-expanded={open}>展开</button>',
    }),
    ['Panel.tsx'],
    '负控失效：手写的展开出口按钮抓不到',
  );
  assert.deepEqual(
    findPaletteExpansionDuplicates({
      'Doc.tsx': [
        '// 历史：const PALETTE_LIST_MAX_COLLAPSED = 320;',
        '/* <button data-testid="cc-palette-expand"> */',
        'export const A = 1;',
      ].join('\n'),
    }),
    [],
    '负控失效：注释里的说明被误判（注释文化会制造假红）',
  );
});

test('常量与出口按钮只在 PaletteExpandButton（单一实现）', () => {
  const sources: Record<string, string> = {};
  for (const full of walk(SRC)) {
    sources[path.relative(SRC, full).replace(/\\/g, '/')] = fs.readFileSync(full, 'utf8');
  }
  assert.ok(Object.keys(sources).length > 100, '源码扫描集异常小——walk 没扫到东西（防空跑假绿）');
  assert.deepEqual(
    findPaletteExpansionDuplicates(sources),
    ['components/console/PaletteExpandButton.tsx'],
    '调色板展开出口出现第二份实现——必须收敛到 PaletteExpandButton',
  );
});

test('两处面板只接线共享出口', () => {
  const paletteCode = stripComments(fs.readFileSync(path.join(SRC, 'components/CommandPalette.tsx'), 'utf8'));
  assert.match(paletteCode, /<PaletteExpandButton/, 'components/CommandPalette.tsx 没有接线共享展开出口');
  assert.match(paletteCode, /expandTestId = 'page-quick-palette-expand'/, 'QuickCommandPalette 缺少默认展开钮 testId');
  assert.match(paletteCode, /testId=\{expandTestId\}/, 'QuickCommandPalette 未透传 expandTestId');

  const ccCode = stripComments(fs.readFileSync(path.join(SRC, 'pages/ConfigCenterPage.tsx'), 'utf8'));
  assert.match(ccCode, /<QuickCommandPalette[\s\S]{0,400}?expandTestId="cc-palette-expand"/, 'pages/ConfigCenterPage.tsx 未经 QuickCommandPalette 接线共享展开出口与场地 testId');
});
