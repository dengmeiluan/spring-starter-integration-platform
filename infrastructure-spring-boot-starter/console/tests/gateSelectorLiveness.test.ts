/*
 * 守卫选择器必须活着（2026-12-02）。
 *
 * 背景：审计表从自绘网格收编到统一引擎后，产品侧的类名全没了（`.mcp-table-audit`
 * `.mcp-table-row` …），但**门禁脚本**仍在用这些类名查询 DOM。查询不到时大多数门禁
 * 的做法是「跳过」或「记为通过」——于是它们静默空转了整整一段时间，代码再怎么坏
 * 都不会红。这就是「删除一个类名 = 悄悄废掉一圈门禁」。
 *
 * 本测试不试图解析任意选择器（那会脆），只守一件可判定的事：
 * 对一批**已收编进统一表格引擎**的旧表格类名，门禁/测试里若还出现，必须同时带上
 * 引擎锚点（`data-console-table`）——即，还在查旧类名的门禁是不合格的。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';

const CONSOLE_DIR = new URL('../', import.meta.url);

/** 已随统 一引擎退役的旧表格类名（产品侧 grep 必须为 0）。 */
const RETIRED_TABLE_CLASSES = [
  'mcp-table-audit',
  'mcp-table-row',
  'mcp-audit-row-wrap',
  'mcp-audit-grid',
  'mcp-table-params',
  'mcp-table-actions',
];

const read = (relative: string) => readFileSync(new URL(relative, CONSOLE_DIR), 'utf8');
const listDir = (dir: string, ext: string) => readdirSync(new URL(dir, CONSOLE_DIR))
  .filter((file) => file.endsWith(ext))
  .map((file) => `${dir}/${file}`);

const pageSources = [
  ...listDir('src/pages', '.tsx'),
  ...readdirSync(new URL('src/features', CONSOLE_DIR)).flatMap((dir) => (
    (() => {
      try {
        return listDir(`src/features/${dir}`, '.tsx');
      } catch {
        return [];
      }
    })()
  )),
  ...listDir('src/components', '.tsx'),
];

test('退役的表格类名不得再出现在产品源码里（否则「已收编」是假的）', () => {
  const offenders: string[] = [];
  for (const file of pageSources) {
    const source = read(file);
    for (const name of RETIRED_TABLE_CLASSES) {
      // 只看 className 用法，注释里提到旧名是允许的（历史说明）
      const classNameUsage = new RegExp(`className=\\{?[\`"'][^\`"']*\\b${name}\\b`);
      if (classNameUsage.test(source)) {
        offenders.push(`${file}: ${name}`);
      }
    }
  }
  assert.deepEqual(offenders, [],
    `这些文件仍以旧类名渲染：\n${offenders.join('\n')}\n统一引擎之后应按 data-console-table 锚定`);
});

test('门禁/测试里查退役类名时，必须同时能在源码里找到对应引擎锚点', () => {
  const consoleSource = read('src/components/table/ConsoleTable.tsx');
  assert.match(consoleSource, /data-console-table/,
    '统一引擎必须渲染 data-console-table 锚点，否则所有门禁都失去了稳定锚点');

  const gateFiles = [...listDir('scripts', '.mjs'), ...listDir('tests', '.ts')];
  const stale: string[] = [];
  for (const file of gateFiles) {
    if (file.endsWith('gateSelectorLiveness.test.ts')) continue;
    const source = read(file);
    for (const name of RETIRED_TABLE_CLASSES) {
      const selectorUsage = new RegExp(`querySelector(All)?\\(\\s*[\`'"][^\`'"]*\\.${name}`);
      if (selectorUsage.test(source)) {
        stale.push(`${file}: .${name}`);
      }
    }
  }
  assert.deepEqual(stale, [],
    `这些门禁还在按已退役的类名查 DOM（会静默空转，永远不红）：\n${stale.join('\n')}`);
});

test('负控：本守卫的选择器形态能识别出旧写法', () => {
  // 证明判据不是恒真：拿一段「旧写法」样本喂给同样的正则。
  const sample = "document.querySelectorAll('.mcp-table-audit .mcp-table-row')";
  const hit = RETIRED_TABLE_CLASSES.some((name) => (
    new RegExp(`querySelector(All)?\\(\\s*[\`'"][^\`'"]*\\.${name}`).test(sample)
  ));
  assert.equal(hit, true, '负控样本未被识别——判据失效');
});
