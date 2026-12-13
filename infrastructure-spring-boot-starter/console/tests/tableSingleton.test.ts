import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 表格实现与样式单源守卫（2026-12-07 第二次表格架构重构强化版）。
 *
 * 1. 全仓只有 src/components/table/ConsoleTable.tsx 允许值导入 antd Table；
 * 2. 禁止 ConsoleTableSurface 双入口回潮；
 * 3. 禁止 src/components/table/ 之外出现裸 <table> 标签；
 * 4. 禁止 src/styles/console-table.css 之外出现 `.ant-table` 样式覆写。
 */
const LF = String.fromCharCode(10);
const ENGINE_DIR = 'components/table/';

const readSrc = (file: string) =>
  stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8')).replace(/\r/g, '');

const walkSources = () => {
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

const isTableValueImport = (line: string) => {
  const t = line.trim();
  if (t.startsWith('import type')) return false;
  if (!/\bTable\b/.test(t)) return false;
  return /from\s+['"]antd['"]/.test(t);
};

const hasRawTableTag = (code: string) => /<table[\s>]/.test(code);

test('antd Table 的值导入只允许出现在 src/components/table/', () => {
  const offenders: string[] = [];
  for (const file of walkSources()) {
    if (file.startsWith(ENGINE_DIR)) continue;
    for (const line of readSrc(file).split(LF)) {
      if (isTableValueImport(line)) offenders.push(`${file}: ${line.trim()}`);
    }
  }
  assert.deepEqual(
    offenders,
    [],
    `引擎外出现了第二套 antd Table 实现，表格必须统一到 ConsoleTable：${LF}${offenders.join(LF)}`,
  );
});

test('禁止双入口 ConsoleTableSurface 回潮', () => {
  const offenders = walkSources().filter((file) => /\bConsoleTableSurface\b/.test(readSrc(file)));
  assert.deepEqual(offenders, [], `禁止再导出或引用 ConsoleTableSurface，统一使用 ConsoleTable：${offenders.join(', ')}`);
});

test('裸 <table> 标签只允许出现在 src/components/table/', () => {
  const offenders: string[] = [];
  for (const file of walkSources()) {
    if (file.startsWith(ENGINE_DIR)) continue;
    if (hasRawTableTag(readSrc(file))) offenders.push(file);
  }
  assert.deepEqual(
    offenders,
    [],
    `引擎外出现了手写 <table> 表体，必须改用 ConsoleTable：${LF}${offenders.join(LF)}`,
  );
});

test('引擎本体确实持有唯一的那份 antd Table', () => {
  const engine = readSrc('components/table/ConsoleTable.tsx');
  assert.match(engine, /import\s+\{[^}]*\bTable\b[^}]*\}\s+from\s+['"]antd['"]/, '引擎本体必须导入 antd Table，否则上面两条会退化成空断言');
  assert.match(engine, /<Table\b/, '引擎本体必须真的渲染 <Table>');
});

test('.ant-table 样式覆写只允许出现在 src/styles/console-table.css', () => {
  const stylesDir = new URL('../src/styles/', import.meta.url);
  const offenders: string[] = [];
  for (const file of readdirSync(stylesDir)) {
    if (!file.endsWith('.css') || file === 'console-table.css' || file === 'antd-dark-vars.css') continue;
    const css = readFileSync(new URL(`../src/styles/${file}`, import.meta.url), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
    if (/\.ant-table\b|\.ant-table-/.test(css)) offenders.push(file);
  }
  assert.deepEqual(
    offenders,
    [],
    `表格样式已单源收进 console-table.css，不得在其它切片覆写 .ant-table*：${offenders.join(', ')}`,
  );
});

test('守卫带牙：变异体必须被抓到', () => {
  const mutants = [
    `import { Table } from 'antd';`,
    `import { Button, Table } from 'antd';`,
    `const t = <table><tr /></table>;`,
  ].join(LF);
  const hits = mutants.split(LF).filter(isTableValueImport);
  assert.equal(hits.length, 2, '两条值导入必须都被识别（含混在多个符号里的那种）');
  assert.ok(hasRawTableTag(mutants), '裸 <table> 必须被识别');

  assert.equal(isTableValueImport(`import type { TableProps } from 'antd';`), false, '类型导入不得被误判');
  assert.equal(hasRawTableTag(stripComments('// 这里写 <table> 只是解释')), false, '行注释里的 <table> 不得被误判');
  assert.equal(hasRawTableTag(stripComments('/** `<table>` 会溢出 15px */')), false, '块注释里的 <table> 不得被误判');
});
