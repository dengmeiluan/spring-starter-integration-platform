import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 全站共享组件单源守卫（2026-12-07 深度重构固化）。
 *
 * 强制「代码只保留一套」：禁止在规范单源组件之外再直接引入 antd 底层原语或
 * 复活已退役的重复组件，确保全站交互、样式与可访问性永不分裂。
 */
const walkSrc = () => {
  const files: string[] = [];
  const walk = (dir: string) => {
    const base = dir === '.' ? '../src/' : `../src/${dir}/`;
    for (const entry of readdirSync(new URL(base, import.meta.url), { withFileTypes: true })) {
      const rel = dir === '.' ? entry.name : `${dir}/${entry.name}`;
      if (entry.isDirectory()) walk(rel);
      else if (/\.tsx?$/.test(entry.name)) files.push(rel);
    }
  };
  walk('.');
  return files;
};

const readCode = (rel: string) =>
  stripComments(readFileSync(new URL(`../src/${rel}`, import.meta.url), 'utf8')).replace(/\r/g, '');

const valueImportFiles = (symbol: string, pkg = 'antd') => {
  const re = new RegExp(`^import\\s+\\{[^}]*\\b${symbol}\\b[^}]*\\}\\s+from\\s+['"]${pkg}['"]`, 'm');
  return walkSrc().filter((f) => {
    const lines = readCode(f).split('\n').filter((l) => !l.trim().startsWith('import type'));
    return re.test(lines.join('\n'));
  });
};

test('antd Drawer 值导入只允许出现在 components/ConsoleDrawer.tsx', () => {
  assert.deepEqual(valueImportFiles('Drawer'), ['components/ConsoleDrawer.tsx']);
});

test('antd Tag 值导入只允许出现在 components/SemanticTag.tsx', () => {
  assert.deepEqual(valueImportFiles('Tag'), ['components/SemanticTag.tsx']);
});

test('antd Popconfirm 值导入只允许出现在 components/confirmAction.tsx', () => {
  assert.deepEqual(valueImportFiles('Popconfirm'), ['components/confirmAction.tsx']);
});

test('antd Descriptions 禁止在 src 出现（统一使用 KeyValueList）', () => {
  assert.deepEqual(valueImportFiles('Descriptions'), []);
});

test('Modal confirmation API 调用只允许出现在 components/confirmAction.tsx', () => {
  const callers = walkSrc().filter((f) => /(?:Modal\.confirm|modal\.confirm)\s*\(/.test(readCode(f)));
  assert.deepEqual(callers, ['components/confirmAction.tsx']);
});

test('已退役的重复组件与样式文件不得回魂', () => {
  const retiredFiles = [
    'components/SearchBox.tsx',
    'components/InlineSearch.tsx',
    'components/EnvTag.tsx',
    'components/DraftBadge.tsx',
    'components/CopyViewLinkButton.tsx',
    'components/DrawerFooter.tsx',
    'components/PageQuickPalette.tsx',
    'components/InfoCard.tsx',
    'features/resource-locator/ScanStatusBadge.tsx',
    'hooks/useTableFind.ts',
    'hooks/useConnectionSavedViews.ts',
    'hooks/useResourceSavedViews.ts',
    'features/connections/expandedPreference.ts',
    'features/connections/connectionWindowing.ts',
    'features/table-align/useLocalTableFilter.ts',
    'features/table-align/useHitNavigation.ts',
    'features/table-align/rowInteraction.ts',
    'features/table-align/searchCore.ts',
    'styles/wechat-flat.css',
  ];
  const existing = retiredFiles.filter((rel) => {
    try {
      readFileSync(new URL(`../src/${rel}`, import.meta.url));
      return true;
    } catch {
      return false;
    }
  });
  assert.deepEqual(existing, [], `已退役的重复文件重新出现：${existing.join(', ')}`);
});
