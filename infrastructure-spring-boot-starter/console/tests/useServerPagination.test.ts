import assert from 'node:assert/strict';
import test from 'node:test';
import {
  clampPage, toOffset, pageFromParams, pageToParams,
} from '../src/hooks/useServerPagination.ts';

test('clampPage bounds into [1, pageCount]', () => {
  assert.equal(clampPage(0, 15), 1);
  assert.equal(clampPage(16, 15), 15);
  assert.equal(clampPage(7, 15), 7);
  assert.equal(clampPage(-3, 15), 1);
});

test('toOffset is zero-based from one-based page', () => {
  assert.equal(toOffset(1, 20), 0);
  assert.equal(toOffset(3, 20), 40);
  // 防御分支：页码 <1 视为第 1 页（offset 归 0）；页长 <=0 位移归 0（不产生负/虚假 offset）
  assert.equal(toOffset(0, 20), 0);
  assert.equal(toOffset(3, 0), 0);
});

test('pageFromParams parses and bounds, defaulting to 1', () => {
  assert.equal(pageFromParams(new URLSearchParams('')), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=4')), 4);
  assert.equal(pageFromParams(new URLSearchParams('page=0')), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=abc')), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=-2')), 1);
  // 可选 maxPage 上限（调用方传 pageCount）：越界页码回 1，未越界照常解析；不传时维持旧行为
  assert.equal(pageFromParams(new URLSearchParams('page=4'), 5), 4);
  assert.equal(pageFromParams(new URLSearchParams('page=5'), 5), 5);
  assert.equal(pageFromParams(new URLSearchParams('page=9'), 5), 1);
  assert.equal(pageFromParams(new URLSearchParams('page=9')), 9);
});

test('pageToParams omits page 1 to keep urls clean', () => {
  const p1 = new URLSearchParams();
  pageToParams(p1, 1);
  assert.equal(p1.toString(), '');
  const p5 = new URLSearchParams();
  pageToParams(p5, 5);
  assert.equal(p5.toString(), 'page=5');
});

test('pageToParams deletes stale page param when writing page 1 (dual of pageFromParams)', () => {
  // 对偶契约：预置 page=5 的 params 写回第 1 页 → 参数被删除（写 1 与不写解析同回 1）
  const p = new URLSearchParams('page=5');
  pageToParams(p, 1);
  assert.ok(!p.toString().includes('page'));
  assert.equal(p.toString(), '');
});
