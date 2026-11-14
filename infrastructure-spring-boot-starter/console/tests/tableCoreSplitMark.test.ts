import assert from 'node:assert/strict';
import test from 'node:test';
import { splitMark } from '../src/utils/table-core/splitMark.ts';

/* 自 es console useGridSearch.spec splitMark describe 平移（237 批 I1） */

test('无查询词返回单段原文', () => {
  assert.deepEqual(splitMark('abc', ''), [{ t: 'abc', m: false }]);
  assert.deepEqual(splitMark('abc', '  '), [{ t: 'abc', m: false }]);
});

test('大小写不敏感匹配、命中文本保留原样大小写；多处命中全切', () => {
  assert.deepEqual(splitMark('aBcAbc', 'abc'), [
    { t: 'aBc', m: true },
    { t: 'Abc', m: true },
  ]);
});

test('查询词不在文本中返回单段原文', () => {
  assert.deepEqual(splitMark('abc', 'zz'), [{ t: 'abc', m: false }]);
});
