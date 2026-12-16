import assert from 'node:assert/strict';
import test from 'node:test';
import { includeVirtualAnchor } from '../src/features/table/virtualRange.ts';

test('keyboard focus anchor remains rendered before the visible range', () => {
  assert.deepEqual(includeVirtualAnchor([10, 11, 12], 5, 100), [5, 10, 11, 12]);
});

test('keyboard focus anchor remains rendered after the visible range', () => {
  assert.deepEqual(includeVirtualAnchor([0, 1, 2], 25, 100), [0, 1, 2, 25]);
});

test('already visible, missing, and out-of-range anchors do not duplicate or inject rows', () => {
  const visible = [2, 3, 4];
  assert.equal(includeVirtualAnchor(visible, 3, 10), visible);
  assert.equal(includeVirtualAnchor(visible, null, 10), visible);
  assert.equal(includeVirtualAnchor(visible, -1, 10), visible);
  assert.equal(includeVirtualAnchor(visible, 10, 10), visible);
});
