import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { stripTypeScriptTypes } from 'node:module';

/**
 * HighlightText 分词逻辑直测。node 的 TS 类型剥离（amaro）不支持 JSX、模块解析也不认
 * .tsx 扩展名，组件文件无法被直接 import——把源码截到 JSX 组件定义之前
 * （highlightSegments 纯函数段自包含、无 import），剥离类型后经 data: URL 动态加载执行。
 * 截取锚点同时是源码锁：纯函数被改名/挪到组件之后都会让本文件立刻红。
 */
const source = readFileSync(
  new URL('../src/components/HighlightText.tsx', import.meta.url),
  'utf8',
);
const pureSource = source.slice(0, source.indexOf('export function HighlightText'));
assert.ok(
  pureSource.includes('export function highlightSegments'),
  '截取锚点失效：highlightSegments 必须导出且位于 HighlightText 组件定义之前',
);
const { highlightSegments } = await import(
  `data:text/javascript,${encodeURIComponent(stripTypeScriptTypes(pureSource))}`
);

test('整串字面优先：snake_case 关键词连下划线整段点亮', () => {
  const segments = highlightSegments('com_filter_result_10', 'com_filter_result');
  const hits = segments.filter((s) => s.hit);
  // 恰好一段命中，且段文本保留下划线（不再被拆成 com/filter/result 三段）
  assert.equal(hits.length, 1);
  assert.equal(hits[0].text, 'com_filter_result');
  // 各段拼回等于原文，不丢字符
  assert.equal(segments.map((s) => s.text).join(''), 'com_filter_result_10');
});

test('整串命中大小写不敏感', () => {
  const segments = highlightSegments('com_filter_result_10', 'COM_Filter');
  const hits = segments.filter((s) => s.hit).map((s) => s.text);
  assert.deepEqual(hits, ['com_filter']);
});

test('整串不命中回落分词：长词优先吞并内部短词位置', () => {
  const segments = highlightSegments('nacos config 启动', 'na nacos');
  const hits = segments.filter((s) => s.hit).map((s) => s.text);
  // 命中段集合只能是分词结果 {'na','nacos'} 之一；'na' 只出现在 'nacos' 内部、
  // 被长词优先匹配吞并不单独点亮（旧版语义保留：不排序只会点亮 'na' 即高亮残缺）
  assert.deepEqual(hits, ['nacos']);
  assert.ok(hits.every((h) => h === 'na' || h === 'nacos'));
});

test('keyword 为空/纯空白：整串单段不点亮', () => {
  for (const keyword of ['', '   ', null, undefined]) {
    assert.deepEqual(
      highlightSegments('com_filter_result_10', keyword),
      [{ text: 'com_filter_result_10', hit: false }],
    );
  }
});

test('单字面量 "_"：走整串路径点亮每个下划线', () => {
  const segments = highlightSegments('com_filter_result_10', '_');
  const hits = segments.filter((s) => s.hit).map((s) => s.text);
  assert.deepEqual(hits, ['_', '_', '_']);
  assert.equal(segments.map((s) => s.text).join(''), 'com_filter_result_10');
});

test('整串路径对正则元字符关键词转义，不炸不误匹配', () => {
  const segments = highlightSegments('count(v1)', 'count(v1)');
  const hits = segments.filter((s) => s.hit).map((s) => s.text);
  assert.deepEqual(hits, ['count(v1)']);
});
