import assert from 'node:assert/strict';
import test from 'node:test';
import { parseSearchSyntax, SYNTAX_LABELS } from '../src/pages/searchSyntax.ts';
import { mergeSuggestions, shouldSubmitKeywordOnEnter } from '../src/pages/searchBoxLogic.ts';

test('plain keyword is default mode', () => {
  assert.deepEqual(parseSearchSyntax('bond'), { kind: 'plain', value: 'bond' });
});

test('multi-word is all-match (AND)', () => {
  assert.deepEqual(parseSearchSyntax('bond user'), { kind: 'all', value: 'bond user' });
});

test('wildcard keeps raw and flags mode', () => {
  assert.deepEqual(parseSearchSyntax('qa_*bond'), { kind: 'wildcard', value: 'qa_*bond' });
});

test('~ prefix flags fuzzy and strips marker', () => {
  assert.deepEqual(parseSearchSyntax('~bond'), { kind: 'fuzzy', value: 'bond' });
});

test('blank collapses to empty', () => {
  assert.deepEqual(parseSearchSyntax('   '), { kind: 'empty', value: '' });
});

test('labels cover all kinds', () => {
  for (const kind of ['empty', 'plain', 'all', 'wildcard', 'fuzzy'] as const) {
    assert.ok(typeof SYNTAX_LABELS[kind] === 'string');
  }
});

test('mergeSuggestions keeps the first item per label', () => {
  assert.deepEqual(
    mergeSuggestions([
      { key: 'a', label: 'bond-user', extra: 'MySQL · prod' },
      { key: 'b', label: 'bond-user', extra: 'MySQL · uat' },
      { key: 'c', label: 'bond-order' },
    ]),
    [
      { key: 'a', label: 'bond-user', extra: 'MySQL · prod' },
      { key: 'c', label: 'bond-order' },
    ],
  );
});

test('mergeSuggestions tolerates empty input', () => {
  assert.deepEqual(mergeSuggestions([]), []);
});

test('shouldSubmitKeywordOnEnter intercepts Enter only when suggestions are open and un-navigated', () => {
  // W3 Task 15（Task 14 审查 I1，守卫自旧 ResourceLocatorPage 移植）：
  // rc-select combobox 输入后「单选回显」effect 会把首个 startsWith 建议设为 active，
  // defaultActiveFirstOption={false} 管不住；未导航时 Enter 的心智是「搜索我打的词」。
  assert.equal(shouldSubmitKeywordOnEnter({ suggestionCount: 0, navigated: false }), false);
  assert.equal(shouldSubmitKeywordOnEnter({ suggestionCount: 0, navigated: true }), false);
  assert.equal(shouldSubmitKeywordOnEnter({ suggestionCount: 3, navigated: false }), true);
  // 导航过 = 用户明确指向某个建议，放行 rc-select 选中行为（AutoComplete 标准心智）
  assert.equal(shouldSubmitKeywordOnEnter({ suggestionCount: 3, navigated: true }), false);
});
