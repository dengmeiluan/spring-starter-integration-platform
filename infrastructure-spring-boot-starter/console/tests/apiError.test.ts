import assert from 'node:assert/strict';
import test from 'node:test';
import { isRawNetworkFailureMessage } from '../src/api/apiError.ts';

test('raw axios network wording is flagged for replacement', () => {
  assert.equal(isRawNetworkFailureMessage('timeout of 15000ms exceeded'), true);
  assert.equal(isRawNetworkFailureMessage('Network Error'), true);
  assert.equal(isRawNetworkFailureMessage('只读凭据已过期，请重新验证'), false);
  assert.equal(isRawNetworkFailureMessage('请求未能完成（网络或服务异常），可重试'), false);
});

test('raw axios empty-body status wording is flagged for replacement', () => {
  assert.equal(isRawNetworkFailureMessage('Request failed with status code 500'), true);
});
