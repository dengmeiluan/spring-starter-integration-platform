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
      /* 引擎本体：宿主交来的页码原样转交 ConsoleTableShell → ConsolePager（唯一渲染点），
         这是「把页码交给统一组件」的通路本身，不是 ad-hoc 分页对象。
         2026-12-02 放宽到引擎契约：宿主经 ConsoleTable/ConsoleTableSurface 传
         { total, page, pageSize, onChange } 与传 { page: ... } 是同一通路；
         裸 antd Table 的 pagination 对象仍被 tableSingleton 守卫整体禁掉。 */
      if (file === 'components/table/ConsoleTable.tsx') continue;
      /* 引擎宿主还包括把分页原样透传给 Surface 的包装组件（ConnectionsTable）。 */
      const usesEngineTable = /<(ConsoleTable(Surface)?|ConnectionsTable)[\s><]/.test(source);
      /* 引擎分页契约的两种合法形态：宿主内联 { total, page, pageSize, onChange }
         （对象简写或长写均可），或把分页对象原样透传给引擎的 props.pagination。 */
      const isEnginePager = usesEngineTable
        && (/props\.pagination/.test(value)
          || (/\bpageSize\b/.test(value) && /\btotal\b/.test(value)));
      if (!isEnginePager) {
        offenders.push(`${file}: pagination=${value.slice(0, 40).replace(/\s+/g, ' ')}`);
      }
    }
  }
  assert.deepEqual(offenders, [], '出现了 ad-hoc 分页对象——改用 ConsolePager');
});

test('分页条只有一个渲染点（统一表格引擎外壳）', () => {
  // 2026-12-02：四个宿主（连接区域 / 资源 / MCP 审计 / 链路）已从「表外自渲染
  // ConsolePager」改为引擎 pagination 通路。此后 ConsolePager 只许在引擎外壳
  // 出现——宿主再自渲染就是又长出第二套接入方式。
  const consumers = ALL.filter((file) => /<ConsolePager/.test(readSrc(file)));
  assert.deepEqual(
    consumers,
    ['components/table/ConsoleTable.tsx'],
    `ConsolePager 只允许在统一引擎外壳渲染，宿主一律走 pagination 通路：${consumers.join(', ')}`,
  );
});
