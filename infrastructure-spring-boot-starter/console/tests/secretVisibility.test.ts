import assert from 'node:assert/strict';
import test from 'node:test';
import type { InfrastructureConnectionVO } from '../src/api/infrastructure.ts';
import {
  MASKED_SECRET,
  isSecretExpired,
  remainingSeconds,
} from '../src/pages/secretVisibility.ts';

const NOW = Date.parse('2026-07-21T10:00:00Z');

const nullableConnection: InfrastructureConnectionVO = {
  connectionId: 'synthetic-connection',
  regionId: 'synthetic-region',
  instanceId: 'synthetic-instance',
  instanceName: 'Synthetic instance',
  namespace: 'synthetic-namespace',
  group: 'synthetic-group',
  dataId: 'synthetic-data-id',
  configFormat: 'properties',
  category: 'synthetic-category',
  productType: 'synthetic-product',
  displayName: 'Synthetic connection',
  endpointSummary: null,
  principalSummary: null,
  secretState: 'MISSING',
  parseStatus: 'PARSED',
  warning: null,
  detailFields: {},
  allowedRevealFields: [],
  allowedCopyFormats: [],
};

test('accepts nullable backend summary fields in the connection contract', () => {
  assert.deepEqual(
    [nullableConnection.endpointSummary, nullableConnection.principalSummary, nullableConnection.warning],
    [null, null, null],
  );
});

test('uses exactly eight bullet characters for every masked secret', () => {
  assert.equal(MASKED_SECRET, '••••••••');
  assert.equal(Array.from(MASKED_SECRET).length, 8);
});

test('calculates remaining seconds from an injected current time', () => {
  assert.equal(remainingSeconds('2026-07-21T10:00:30Z', NOW), 30);
});

test('treats a secret expiring at the current time as expired', () => {
  assert.equal(isSecretExpired('2026-07-21T10:00:00Z', NOW), true);
});

test('fails closed for an invalid backend expiry timestamp', () => {
  assert.deepEqual(
    {
      expired: isSecretExpired('invalid-timestamp', NOW),
      remaining: remainingSeconds('invalid-timestamp', NOW),
    },
    { expired: true, remaining: 0 },
  );
});

test('fails closed for a non-finite injected current time', () => {
  assert.deepEqual(
    {
      expired: isSecretExpired('2026-07-21T10:00:30Z', Number.NaN),
      remaining: remainingSeconds('2026-07-21T10:00:30Z', Number.NaN),
    },
    { expired: true, remaining: 0 },
  );
});

test('clamps negative remaining time to zero', () => {
  assert.equal(remainingSeconds('2026-07-21T09:59:59Z', NOW), 0);
});

test('rounds a positive sub-second remainder up to one second', () => {
  assert.equal(remainingSeconds('2026-07-21T10:00:00.001Z', NOW), 1);
});
