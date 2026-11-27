import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 全站可排序表头普查（2026-11-27 用户实报「分片路由这类表格为什么没审视到」）。
 *
 * 教训：此前的「四面统一」是**按表面点名**的，新长出来的表（抽屉子表、定义字段表、
 * ES 分片路由…）天然在名单外。本普查反过来做——**从源码派生全部 sorter 列**，
 * 每一个都必须带：统一 caret（sortIcon: consoleSortIcon）、三态（sortDirections 含
 * null）、单源文案（sortCycleLabel）。任何新表只要写了 sorter 就逃不掉。
 */
const SORTER_FILES = [
  'components/ResourceDetailPanels.tsx',
  'features/connections/connectionColumnRenderers.tsx',
  'features/resource-locator/resourceColumns.tsx',
  'pages/ResourceLocatorPage.tsx',
  'pages/PipelinePage.tsx',
];

const readSrc = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('普查面自证：sorter 列集非空，且所有 sorter 文件都在名单里', () => {
  const files: string[] = [];
  const walk = (dir: string): void => {
    for (const entry of readdirSync(new URL(`../src/${dir}`, import.meta.url), { withFileTypes: true })) {
      const rel = `${dir}/${entry.name}`;
      if (entry.isDirectory()) {
        walk(rel);
      } else if (/\.(tsx|ts)$/.test(entry.name) && /\bsorter:\s/.test(stripComments(
        readFileSync(new URL(`../src/${rel}`, import.meta.url), 'utf8'),
      ))) {
        files.push(rel.replace(/^\.\//, ''));
      }
    }
  };
  walk('.');
  const discovered = files.sort();
  const listed = [...SORTER_FILES].sort();
  assert.ok(discovered.length >= 3, `普查面异常：只发现 ${discovered.length} 个 sorter 文件`);
  assert.deepEqual(
    discovered,
    listed,
    '出现名单外的可排序表格——把它加进 SORTER_FILES，并按统一契约改造（caret/三态/文案）',
  );
});

test('每一个 sorter 列都带统一 caret 与三态', () => {
  const offenders: string[] = [];
  for (const file of SORTER_FILES) {
    const source = readSrc(file);
    // 列定义允许 `...sortProps` 这样把 caret 收进助手——但助手本体必须真有 sortIcon。
    const helpers = [...source.matchAll(/const\s+(\w*[sS]ortProps\w*)\s*=/g)]
      .map((match) => match[1])
      .filter((name) => {
        const at = source.indexOf(`const ${name}`);
        return at >= 0 && source.slice(at, at + 1400).includes('sortIcon: consoleSortIcon');
      });
    for (const match of source.matchAll(/\bsorter:\s/g)) {
      const index = match.index ?? 0;
      const around = source.slice(Math.max(0, index - 1200), index + 1200);
      const line = source.slice(0, index).split('\n').length;
      const direct = around.includes('sortIcon: consoleSortIcon');
      const viaHelper = helpers.some((name) => around.includes(`...${name}`));
      if (!direct && !viaHelper) {
        offenders.push(`${file}:${line} 缺 sortIcon: consoleSortIcon`);
      }
    }
    // 三态：任何显式 sortDirections 都必须含 null（默认序）
    for (const match of source.matchAll(/sortDirections:\s*\[([^\]]*)\]/g)) {
      if (!match[1].includes('null')) {
        offenders.push(`${file}: sortDirections 缺「默认序」第三态`);
      }
    }
    assert.ok(
      /sortCycleLabel\(/.test(source) || /firstSortDirection\(/.test(source),
      `${file}: 排序文案/首点方向未走 tableKit 单源`,
    );
  }
  assert.deepEqual(offenders, [], '可排序表头未统一 caret/三态');
});

test('排序 tooltip 文案单源：任何 showSorterTooltip 都走 sortCycleLabel', () => {
  const offenders: string[] = [];
  for (const file of SORTER_FILES) {
    const source = readSrc(file);
    for (const match of source.matchAll(/showSorterTooltip:\s*\{[^}]*\}/g)) {
      if (!match[0].includes('sortCycleLabel(')) {
        offenders.push(`${file}: ${match[0].slice(0, 60).replace(/\s+/g, ' ')}`);
      }
    }
  }
  assert.deepEqual(offenders, [], 'tooltip 文案口径漂移（应统一 sortCycleLabel）');
});
