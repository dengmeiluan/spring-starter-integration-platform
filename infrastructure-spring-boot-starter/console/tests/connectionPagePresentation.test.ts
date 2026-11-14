import assert from 'node:assert/strict';
import test from 'node:test';
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  accessColor,
  connectivityColor,
  copyLabel,
  credentialStatusColor,
  facetSelectOptions,
  revealLabel,
  selectOptions,
  statusColor,
} from '../src/features/connections/connectionPagePresentation.ts';

test('selectOptions maps values with optional labeler', () => {
  assert.deepEqual(selectOptions(['a', 'b']), [
    { label: 'a', value: 'a' },
    { label: 'b', value: 'b' },
  ]);
  assert.deepEqual(selectOptions(['a'], (v) => v.toUpperCase()), [{ label: 'A', value: 'a' }]);
});

test('facetSelectOptions shows server counts when present, falls back to enum', () => {
  assert.deepEqual(facetSelectOptions({ x: 2 }, ['y']), [{ label: 'x (2)', value: 'x' }]);
  assert.deepEqual(facetSelectOptions(undefined, ['y']), [{ label: 'y', value: 'y' }]);
});

test('color helpers map statuses to antd tones', () => {
  assert.equal(statusColor('SUCCESS'), 'success');
  assert.equal(statusColor('ERROR'), 'warning');
  assert.equal(connectivityColor('REACHABLE'), 'success');
  assert.equal(connectivityColor('UNREACHABLE'), 'error');
  assert.equal(accessColor('QUERY_ONLY'), 'cyan');
  assert.equal(credentialStatusColor('ACTIONABLE'), 'success');
  assert.equal(credentialStatusColor('PENDING_PROOF'), 'processing');
});

test('reveal/copy labels map known fields and fall back verbatim', () => {
  assert.equal(revealLabel('password'), '显示密码');
  assert.equal(revealLabel('custom'), '显示 custom');
  assert.equal(copyLabel('CONNECTION_URL'), '复制连接地址');
  assert.equal(copyLabel('X'), '复制 X');
});
