import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 引擎列 render 签名守卫（2026-12-02）。
 *
 * <p>事故现场：配置中心迁到 ConsoleTableSurface 后，列写成 `render: (row) => row.kind`，
 * 但 antd 的首参是**单元格值**（无 dataIndex 时恒为 undefined），行对象是第二参。
 * `#/config-center` 因此整页白屏（Cannot read properties of undefined (reading 'kind')）。
 * 同一波迁移在历史/审计/监听者/引用资源/发布流/连接详情抽屉里留下同型写法——
 * 页面级门禁只测首屏，抽屉不打开就发现不了。</p>
 *
 * <p>本守卫钉两条：
 * ① 引擎宿主的 `render:` 不得把首参命名为 row/record/item/match/entry（那是行对象语义）；
 * ② 不得解构首参 `render: ({ ... })`（首参是值不是行）。</p>
 *
 * <p>例外：`render: (value)` 这类按单元格值渲染的写法是 antd 原生语义，必须放过。</p>
 */
const LF = String.fromCharCode(10);

const walk = () => {
  const files = [];
  const dirs = ['../src/'];
  const walkDir = (dir) => {
    for (const entry of readdirSync(new URL(dir, import.meta.url), { withFileTypes: true })) {
      const rel = dir + entry.name;
      if (entry.isDirectory()) walkDir(rel + '/');
      else if (/\.tsx$/.test(entry.name)) files.push(rel);
    }
  };
  dirs.forEach(walkDir);
  return files;
};

const read = (file) => stripComments(
  readFileSync(new URL(file, import.meta.url), 'utf8'),
).replace(/\r\n/g, LF);

const usesEngine = (source) => /<ConsoleTable(Surface)?[\s><]/.test(source);

/** 首参被当成行对象：单参 render，且参数名是行语义。 */
const ROW_NAMED_SINGLE_PARAM = /render:\s*\(\s*(row|record|item|match|entry)\s*\)\s*=>/g;
/** 解构首参：`render: ({ listener })`。 */
const DESTRUCTURED_FIRST_PARAM = /render:\s*\(\s*\{/g;

test('引擎宿主的列 render 不得把首参当行对象（首参是单元格值）', () => {
  const offenders = [];
  for (const file of walk()) {
    const source = read(file);
    if (!usesEngine(source)) continue;
    for (const line of source.split(LF)) {
      if (ROW_NAMED_SINGLE_PARAM.test(line) || DESTRUCTURED_FIRST_PARAM.test(line)) {
        offenders.push(`${file}: ${line.trim()}`);
      }
      ROW_NAMED_SINGLE_PARAM.lastIndex = 0;
      DESTRUCTURED_FIRST_PARAM.lastIndex = 0;
    }
  }
  assert.deepEqual(
    offenders,
    [],
    `antd 列的 render 首参是单元格值（行是第二参）。请写 render: (_value: unknown, row) => …：${LF}${offenders.join(LF)}`,
  );
});

test('守卫带牙：坏写法必须识别，antd 原生写法必须放过', () => {
  const bad = [
    'render: (row) => row.kind',
    'render: (record) => record.atEpochMs',
    'render: ({ listener }) => listener.status',
  ];
  for (const line of bad) {
    assert.ok(
      ROW_NAMED_SINGLE_PARAM.test(line) || DESTRUCTURED_FIRST_PARAM.test(line),
      `坏写法未被识别：${line}`,
    );
    ROW_NAMED_SINGLE_PARAM.lastIndex = 0;
    DESTRUCTURED_FIRST_PARAM.lastIndex = 0;
  }
  const good = [
    'render: (_value: unknown, row) => row.kind',
    'render: (value) => String(value ?? \'\')',
  ];
  for (const line of good) {
    assert.ok(
      !ROW_NAMED_SINGLE_PARAM.test(line) && !DESTRUCTURED_FIRST_PARAM.test(line),
      `正确写法被误伤：${line}`,
    );
    ROW_NAMED_SINGLE_PARAM.lastIndex = 0;
    DESTRUCTURED_FIRST_PARAM.lastIndex = 0;
  }
});
