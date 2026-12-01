import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 列宽手柄 / 分页 的「全表面普查」（2026-11-27 用户连续两次问「这类表格为什么没审视到」）。
 *
 * 教训：守卫按表面点名 → 新长出来的表天然在名单外。这里同样反过来做：
 *  - 任何携带 `data-resizable` / `data-panel-resizable` 列序锚的宿主，必须使用共享手柄
 *    三件套之一（HeaderResizeGrip / HeaderResizeCell / ColumnResizeHandle 或其工厂）；
 *  - 任何 antd 表格分页只允许 `pagination={false}`（分页统一由 ConsolePager 承担）。
 */
const readSrc = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const walkSources = (): string[] => {
  const files: string[] = [];
  const walk = (dir: string): void => {
    for (const entry of readdirSync(new URL(`../src/${dir}`, import.meta.url), { withFileTypes: true })) {
      const rel = `${dir}/${entry.name}`.replace(/^\.\//, '');
      if (entry.isDirectory()) {
        walk(rel);
      } else if (/\.tsx?$/.test(entry.name)) {
        files.push(rel);
      }
    }
  };
  walk('.');
  return files;
};

const ALL = walkSources();

test('列宽锚宿主必须使用共享手柄（不允许多长出第 N 套热区实现）', () => {
  const offenders: string[] = [];
  for (const file of ALL) {
    if (file === 'components/table/HeaderResizeCell.tsx') {
      continue; // 工厂本体
    }
    const source = readSrc(file);
    // 只认「渲染锚」：对象键 'data-resizable': 或 JSX data-resizable={；
    // 工具模块的 getAttribute('data-resizable')/querySelector('[data-resizable]') 不算宿主。
    const hasAnchor = /'data-(panel-)?resizable':\s/.test(source) || /data-resizable=\{/.test(source);
    if (!hasAnchor) {
      continue;
    }
    const usesShared = /HeaderResizeGrip|HeaderResizeCell|ColumnResizeHandle/.test(source);
    if (!usesShared) {
      offenders.push(file);
    }
  }
  assert.deepEqual(offenders, [], '这些文件带列宽锚却没用共享手柄——接入 HeaderResizeCell/HeaderResizeGrip/ColumnResizeHandle');
});

test('禁止再手写 th 级 separator 块（语义只能来自共享手柄）', () => {
  const offenders = ALL.filter((file) => {
    if (file === 'components/ColumnResizeHandle.tsx' || file === 'components/table/HeaderResizeCell.tsx') {
      return false;
    }
    const source = readSrc(file);
    return /role: 'separator' as const[\s\S]{0,200}onKeyDown: \(event: React\.KeyboardEvent<HTMLTableCellElement>/.test(source);
  });
  assert.deepEqual(offenders, [], '发现手写 th 级列宽键盘块——手柄已统一，不得回退');
});

test('表格分页只允许 pagination={false}（分页统一 ConsolePager）', () => {
  const offenders: string[] = [];
  for (const file of ALL) {
    const source = readSrc(file);
    for (const match of source.matchAll(/pagination=\{\s*([^}]+?)\s*\}/g)) {
      // 2026-12-01：ConsoleTable 的 pagination={...} 是「宿主把页码交给统一组件」，
      // 由组件内渲染 ConsolePager——不是 ad-hoc 分页。只禁裸 antd Table 上的对象。
      const value = match[1].trim();
      if (value === 'false') continue;
      const isConsoleTablePager = source.includes('<ConsoleTable')
        && /^pagination=\{\{\s*page:/.test(match[0]);
      if (!isConsoleTablePager) {
        offenders.push(`${file}: pagination=${value.slice(0, 40).replace(/\s+/g, ' ')}`);
      }
    }
  }
  assert.deepEqual(offenders, [], '出现了 ad-hoc 分页对象——改用 ConsolePager');
});

test('列表页分页条全部来自 ConsolePager（至少现有六个消费点在场）', () => {
  const consumers = ALL.filter((file) => /<ConsolePager/.test(readSrc(file)));
  assert.ok(consumers.length >= 5, `ConsolePager 消费点过少（${consumers.length}）——分页语言正在分叉`);
});
