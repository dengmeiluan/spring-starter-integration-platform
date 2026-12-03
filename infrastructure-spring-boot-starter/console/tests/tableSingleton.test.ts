import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 表格实现单源守卫（2026-12-02）。
 *
 * 收编后全仓只有 src/components/table/ConsoleTable.tsx 一处真的 `import { Table } from 'antd'`。
 * 但那是「这次改干净了」，不是结构保证：下一个写 `<Table dataSource={...}>` 的人就能悄悄
 * 长出第二套表体，而列宽/分页/排序/查找那些守卫都是按文件名单点名的，新表天然在名单外。
 * 所以这里反过来断「实现只许出现在一个目录」。
 *
 * 两个必须处理对的点：
 *  ① `import type { TableProps } from 'antd'` 是类型标注，不构成第二套实现，必须放过；
 *  ② 注释里到处写着「<table> 会溢出 15px」这类解释（2026-11-18 已因此假红过三次），
 *     所以扫描前一律过 stripComments。
 */
const LF = String.fromCharCode(10);
const ENGINE_DIR = 'components/table/';

const readSrc = (file) =>
  stripComments(readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8')).replace(/\r/g, '');

const walkSources = () => {
  const files = [];
  const walk = (dir) => {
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

/** 一行是否是 antd Table 的**值**导入（类型导入不算）。 */
const isTableValueImport = (line) => {
  const t = line.trim();
  if (t.startsWith('import type')) return false;
  if (!/\bTable\b/.test(t)) return false;
  return /from\s+['"]antd['"]/.test(t);
};

/** 代码里是否含裸 `<table` 标签。 */
const hasRawTableTag = (code) => /<table[\s>]/.test(code);

test('antd Table 的值导入只允许出现在 src/components/table/', () => {
  const offenders = [];
  for (const file of walkSources()) {
    if (file.startsWith(ENGINE_DIR)) continue;
    for (const line of readSrc(file).split(LF)) {
      if (isTableValueImport(line)) offenders.push(`${file}: ${line.trim()}`);
    }
  }
  assert.deepEqual(
    offenders,
    [],
    `引擎外出现了第二套 antd Table 实现，表格必须统一到 ConsoleTable/ConsoleTableSurface：${LF}${offenders.join(LF)}`,
  );
});

test('裸 <table> 标签只允许出现在 src/components/table/', () => {
  const offenders = [];
  for (const file of walkSources()) {
    if (file.startsWith(ENGINE_DIR)) continue;
    if (hasRawTableTag(readSrc(file))) offenders.push(file);
  }
  assert.deepEqual(
    offenders,
    [],
    `引擎外出现了手写 <table> 表体，必须改用 ConsoleTable/ConsoleTableSurface：${LF}${offenders.join(LF)}`,
  );
});

test('引擎本体确实持有唯一的那份 antd Table', () => {
  const engine = readSrc('components/table/ConsoleTable.tsx');
  assert.match(engine, /import \{ Table \} from 'antd'/, '引擎本体必须导入 antd Table，否则上面两条会退化成空断言');
  assert.match(engine, /<Table\b/, '引擎本体必须真的渲染 <Table>');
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

  /* 反向对照：类型导入与注释不得被误判，否则宿主给列标注类型时守卫会假红。 */
  assert.equal(isTableValueImport(`import type { TableProps } from 'antd';`), false, '类型导入不得被误判');
  assert.equal(hasRawTableTag(stripComments('// 这里写 <table> 只是解释')), false, '行注释里的 <table> 不得被误判');
  assert.equal(hasRawTableTag(stripComments('/** `<table>` 会溢出 15px */')), false, '块注释里的 <table> 不得被误判');
});
