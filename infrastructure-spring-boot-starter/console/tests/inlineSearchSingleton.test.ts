// 内联检索框单源守卫（2026-12-02 收编）。
//
// <h3>为什么要守卫</h3> 「在一个局部区域里按文本过滤」的输入框曾散落 8 处：
// 配置原文抽屉/资源字段表/定义映射（2026-11-18 已收进 InlineSearch），但流水抽屉
// 三框（分组/Data ID 两段式 + 操作人本地）、接入链路关键词、资源结构字段搜索仍是
// 各自手写的 `<Input.Search>`——宽度 200/180/260 各写一遍、清除行为各写一遍、
// 空 aria-label 的也混在其中。同一交互必须只有一套外观与行为。
//
// <h3>判据</h3>
// ① 全源扫描：产品代码里除 components/InlineSearch.tsx 外不许出现 `<Input.Search`。
//    两段式（draft 随键更新、回车才应用）不是绕道理由——InlineSearch 提供 onPressEnter。
// ② InlineSearch 契约：受控 value/onChange + 必填 aria-label（无障碍不能只靠 placeholder）。
// ③ 负控（历史留档）：手写 `<Input.Search` 的临时文件会被咬，删除后恢复绿。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(here, '../src');

function listSources(): string[] {
  return fs.readdirSync(SRC, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx?$/.test(p) && !p.endsWith('.d.ts'));
}

/** 手写「搜索语义」输入框：<Input> 开标签后 400 字符内出现 搜索/查找/过滤/筛选 文案。 */
const HANDWRITTEN_SEARCH = /<Input\b[\s\S]{0,400}?placeholder=(?:"[^"]*(?:搜索|查找|过滤|筛选)[^"]*"|`[^`]*(?:搜索|查找|过滤|筛选)[^`]*`)/;

/**
 * 共用件豁免：它们本身就是「单源」的实现点或职责不同的自定义检索面。
 */
const SHARED_INPUT_HOSTS = new Set([
  'components/SearchInput.tsx',
  'components/table/ConsoleTable.tsx', // 表格引擎的表内查找条
  'components/TableSearchBar.tsx', // 结果内查找条
  'components/CommandPalette.tsx', // 全局命令面板：自定义键盘语义，不是局部过滤
]);

test('内联检索框单源：产品代码不许手写 <Input.Search（含两段式过滤）', () => {
  const offenders: string[] = [];
  for (const rel of listSources()) {
    if (rel === 'components/SearchInput.tsx') {
      continue;
    }
    const src = stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));
    if (/<Input\.Search\b/.test(src)) {
      offenders.push(rel);
    }
  }
  assert.deepEqual(
    offenders, [],
    `手写 <Input.Search> 回潮（改用 components/SearchInput，回车提交传 onPressEnter）：${offenders.join(', ')}`,
  );
});

test('同一职责的第二形态也归单源：<Input> + 搜索语义 placeholder 属违规', () => {
  const offenders: string[] = [];
  for (const rel of listSources()) {
    if (SHARED_INPUT_HOSTS.has(rel)) {
      continue;
    }
    const src = stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));
    if (HANDWRITTEN_SEARCH.test(src)) {
      offenders.push(rel);
    }
  }
  assert.deepEqual(
    offenders, [],
    `手写搜索输入框回潮（改用 components/SearchInput；需吃满宿主宽度时 width="100%" + wrapperStyle={{display:'contents'}}）：${offenders.join(', ')}`,
  );
});

test('SearchInput 契约：受控 + aria-label 必填 + 两段式回车提交口', () => {
  const src = stripComments(fs.readFileSync(path.join(SRC, 'components/SearchInput.tsx'), 'utf8'));
  assert.match(src, /value: string;/, '缺受控 value');
  assert.match(src, /onChange\?: \(next: string\) => void;/, '缺受控 onChange');
  assert.match(src, /onDebouncedChange\?: \(next: string\) => void;/, '缺主搜索防抖提交口');
  assert.match(src, /ariaLabel: string;/, 'aria-label 必须必填（不能只靠 placeholder）');
  assert.match(src, /aria-label=\{ariaLabel\}/, 'aria-label 没有落到输入框上');
  assert.match(src, /onPressEnter\?: \(\) => void;/, '缺两段式过滤的回车提交口（服务端过滤会绕回手写）');
});
