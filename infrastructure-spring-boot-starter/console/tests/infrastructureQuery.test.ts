import assert from 'node:assert/strict';
import test from 'node:test';
import { serializeInfrastructureQuery } from '../src/api/infrastructureQuery.ts';
import * as apiError from '../src/api/apiError.ts';

test('serializes array filters as repeated exact field names without bracket aliases', () => {
  const serialized = serializeInfrastructureQuery({
    keyword: '订单%',
    environments: ['uat', 'qa'],
    productTypes: ['MYSQL'],
    resourceTypes: ['TABLE'],
    pageNum: 2,
    pageSize: 20,
  });
  const params = new URLSearchParams(serialized);

  assert.deepEqual(params.getAll('environments'), ['uat', 'qa']);
  assert.deepEqual(params.getAll('productTypes'), ['MYSQL']);
  assert.deepEqual(params.getAll('resourceTypes'), ['TABLE']);
  assert.equal(params.get('keyword'), '订单%');
  assert.equal(params.get('pageNum'), '2');
  assert.equal(serialized.includes('environments%5B%5D'), false);
  assert.equal(serialized.includes('environments[]'), false);
});

test('omits undefined and empty array values from resource queries', () => {
  assert.equal(serializeInfrastructureQuery({
    keyword: undefined,
    environments: [],
    pageNum: 1,
  }), 'pageNum=1');
});

test('suppresses the global error toast when the page owns error presentation', () => {
  const shouldPresentRequestError = (apiError as unknown as {
    shouldPresentRequestError?: (config?: {
      optionalAuthProbe?: boolean;
      suppressGlobalError?: boolean;
    }) => boolean;
  }).shouldPresentRequestError;

  assert.equal(typeof shouldPresentRequestError, 'function');
  assert.equal(shouldPresentRequestError!({ suppressGlobalError: true }), false);
  assert.equal(shouldPresentRequestError!({ optionalAuthProbe: true }), false);
  assert.equal(shouldPresentRequestError!({}), true);
});
