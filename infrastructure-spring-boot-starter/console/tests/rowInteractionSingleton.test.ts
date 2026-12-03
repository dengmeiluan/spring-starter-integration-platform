/*
 * 行交互三件套 / 行键盘分派单源（2026-12-02 收编）：
 *
 * 可点行表的「tabIndex + onClick 激活 + Enter/Space 激活 + ↑↓/Home/End 行导航」
 * 此前各表各写一份，且只有连接表/资源页支持方向键。现：
 *  - 分派：features/table-align/rowNav.ts `rowKeyAction`（纯函数，本文件直测）；
 *  - 本地移动：rowNav.ts `moveRowFocusWithinTbody`（行都在 DOM 的表）；
 *  - 三件套：features/table-align/rowInteraction.ts `rowInteractionProps`；
 *  - 窗口化表（连接/资源）仍走 rowKeyAction + targetRowIndex + pendingFocus 补偿。
 *
 * 守卫意图：onRow 里不得再手写 Enter/Space 分派（第二套键盘语言回潮）。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import { rowKeyAction, rowNavKeyOf } from '../src/features/table-align/rowNav.ts';

const SRC = new URL('../src/', import.meta.url);
const readSrc = (rel: string) => stripComments(readFileSync(new URL(rel, SRC), 'utf8').replace(/\r\n/g, '\n'));

test('rowKeyAction 映射：Enter/Space=激活、方向键=导航、Ctrl/Cmd+C=复制、Escape、其他 null', () => {
  assert.equal(rowKeyAction({ key: 'Enter' }), 'activate');
  assert.equal(rowKeyAction({ key: ' ' }), 'activate');
  assert.equal(rowKeyAction({ key: 'ArrowDown' }), 'next');
  assert.equal(rowKeyAction({ key: 'ArrowUp' }), 'prev');
  assert.equal(rowKeyAction({ key: 'Home' }), 'first');
  assert.equal(rowKeyAction({ key: 'End' }), 'last');
  assert.equal(rowKeyAction({ key: 'Escape' }), 'escape');
  assert.equal(rowKeyAction({ key: 'c', ctrlKey: true }), 'copy');
  assert.equal(rowKeyAction({ key: 'c', metaKey: true }), 'copy');
  assert.equal(rowKeyAction({ key: 'a', ctrlKey: true }), null);
  assert.equal(rowKeyAction({ key: 'Tab' }), null);
});

test('rowNavKeyOf：导航动作 → targetRowIndex 算法键，其余 null', () => {
  assert.equal(rowNavKeyOf('next'), 'ArrowDown');
  assert.equal(rowNavKeyOf('prev'), 'ArrowUp');
  assert.equal(rowNavKeyOf('first'), 'Home');
  assert.equal(rowNavKeyOf('last'), 'End');
  assert.equal(rowNavKeyOf('activate'), null);
  assert.equal(rowNavKeyOf('copy'), null);
});

test('三件套与分派单源接线：非窗口化表用 rowInteractionProps，窗口化表用 rowKeyAction', () => {
  const page = readSrc('pages/ConfigCenterPage.tsx');
  // 主列表 + xns 两处可点行
  assert.ok((page.match(/rowInteractionProps\(/g) ?? []).length >= 2, '配置中心主列表/xns 行未接 rowInteractionProps');
  assert.match(readSrc('features/config-center/ContentSearchPanel.tsx'), /rowInteractionProps\(\(\) => onOpenMatch\(match\)\)/);
  assert.match(readSrc('features/config-center/ConfigHistoryPanel.tsx'), /rowInteractionProps\(\(\) => onPick\(row\.entry\)\)/);
  // 窗口化表：方向键动作经 rowNavKeyOf 转键后走各自补偿链
  assert.match(readSrc('features/connections/ConnectionsTable.tsx'), /rowKeyAction\(event\)/);
  assert.match(readSrc('features/connections/ConnectionsTable.tsx'), /handleRowNavigate\(record, rowNavKeyOf\(action\) as RowNavKey\)/);
  const rl = readSrc('pages/ResourceLocatorPage.tsx');
  assert.match(rl, /rowKeyAction\(event\)/);
  assert.match(rl, /navRowFocus\(record, rowNavKeyOf\(action\) as RowNavKey\)/);
});

test('onRow 内不得再手写 Enter/Space 分派（第二套键盘语言回潮）', () => {
  const files = readdirSync(SRC, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx$/.test(p))
    .map((rel) => ({ rel, src: stripComments(readFileSync(new URL(rel, SRC), 'utf8')).replace(/\r\n/g, '\n') }));
  const offenders = files.filter(({ src }) => {
    // 行交互三件套单源文件自身豁免（它定义分派）。
    for (const m of src.matchAll(/onRow=/g)) {
      const slice = src.slice(m.index ?? 0, (m.index ?? 0) + 1200);
      if (/event\.key === 'Enter'/.test(slice)) return true;
    }
    return false;
  }).map((f) => f.rel)
    .filter((rel) => !rel.startsWith('features/table-align/'));
  assert.deepEqual(offenders, [], `onRow 仍有手写 Enter/Space 分派（应走 rowInteractionProps / rowKeyAction）：${offenders.join(', ')}`);
});
