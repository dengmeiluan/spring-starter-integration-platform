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

test('裸 antd Table 只许在 ConsoleTable 中出现且 pagination={false}，宿主分页全走 ConsoleTable 通路', () => {
  const rawTableFiles = ALL.filter((file) => /<Table[\s><]/.test(readSrc(file)));
  assert.deepEqual(
    rawTableFiles,
    ['components/table/ConsoleTable.tsx'],
    `全站只允许 ConsoleTable 渲染裸 antd <Table>：${rawTableFiles.join(', ')}`,
  );
  assert.match(
    readSrc('components/table/ConsoleTable.tsx'),
    /<Table<Row>[\s\S]{0,500}?pagination=\{false\}/,
    'ConsoleTable 底层 antd <Table> 必须强制 pagination={false}（分页由 ConsolePager 单源承载）',
  );

  const offenders: string[] = [];
  for (const file of ALL) {
    if (file === 'components/table/ConsoleTable.tsx') continue;
    const source = readSrc(file);
    for (const match of source.matchAll(/pagination=\{\s*([^}]+?)\s*\}/g)) {
      const value = match[1].trim();
      if (value === 'false') continue;
      /* 2026-12-07 单入口 ConsoleTable：分页契约允许本地切片 `{ pageSize, ... }`
         与受控服务端 `{ manual: true, total, page, pageSize, onChange }`，或透传 `props.pagination`。
         由于全站裸 `<Table>` 已被上面断言封死在 ConsoleTable.tsx 内，这里确保所有非 false
         的 pagination 都落在 `<ConsoleTable>` / `<ConnectionsTable>` 宿主上并符合契约形态。 */
      const usesEngineTable = /<(ConsoleTable|ConnectionsTable)[\s><]/.test(source);
      const isEnginePager = usesEngineTable
        && (/props\.pagination/.test(value) || /\bpageSize\b/.test(value));
      if (!isEnginePager) {
        offenders.push(`${file}: pagination=${value.slice(0, 40).replace(/\s+/g, ' ')}`);
      }
    }
  }
  assert.deepEqual(offenders, [], '出现了 ad-hoc 分页对象——改用 ConsoleTable pagination / ConsolePager');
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
