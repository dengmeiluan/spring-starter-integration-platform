import assert from 'node:assert/strict';
import test from 'node:test';

import { stripComments } from './helpers/sourceText.ts';

/**
 * 剥注释助手本身的守卫。
 *
 * <p>没有这一组，「去注释」一旦写错（少剥 → 守卫咬错人；多剥 → 守卫假绿），
 * 后面所有依赖它的断言都会跟着失真，而且**看不出来**。
 */

test('整行 // 注释被剥掉，代码保留', () => {
  const out = stripComments('a();\n// 这是注释\nb();');
  assert.match(out, /a\(\)/);
  assert.match(out, /b\(\)/);
  assert.doesNotMatch(out, /这是注释/);
});

test('多行 JSX 块注释整段剥掉', () => {
  const src = [
    'keep1();',
    '{/* 第一行说明',
    '   第二行说明',
    '   第三行说明 */}',
    'keep2();',
  ].join('\n');
  const out = stripComments(src);
  assert.match(out, /keep1\(\)/);
  assert.match(out, /keep2\(\)/);
  assert.doesNotMatch(out, /第一行说明/);
  assert.doesNotMatch(out, /第三行说明/);
});

test('续行的 * 注释被剥掉', () => {
  const src = '/*\n * 块注释正文\n */\ncode();';
  const out = stripComments(src);
  assert.match(out, /code\(\)/);
  assert.doesNotMatch(out, /块注释正文/);
});

test('行内单行块注释只摘注释，不丢同行代码', () => {
  // 这一条最容易被写错：整行丢掉会把 <span> 也一起丢了，于是负向断言假绿。
  const out = stripComments('<span>{/* 说明文字 */}保留文本</span>');
  assert.match(out, /<span>/, '同行代码被整行丢掉了');
  assert.match(out, /保留文本/, '同行文本被丢掉了');
  assert.doesNotMatch(out, /说明文字/);
});

test('字符串里的 URL 不被误切', () => {
  // 不做行尾 // 切割就是为了这个：http:// 一旦被切，生产代码会被切坏。
  const out = stripComments("const u = 'http://127.0.0.1:8899/index.html';");
  assert.match(out, /http:\/\/127\.0\.0\.1:8899\/index\.html/);
});

test('行号不变，便于失败信息定位', () => {
  const src = 'one();\n// c\nthree();';
  assert.equal(stripComments(src).split('\n').length, src.split('\n').length);
});
