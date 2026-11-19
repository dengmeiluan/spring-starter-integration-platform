import assert from 'node:assert/strict';
import test from 'node:test';
import { DOMAIN_CODE_HINTS, describeFailure, failureHint, httpStatusHint } from '../src/utils/failureHints.ts';

/**
 * 失败原因的可操作提示（2026-11-19）。
 * 原来用户看到的是 `连接列表加载失败（DATA_STORE_UNAVAILABLE · HTTP 503）`——
 * 码说明发生了什么，不说明该做什么。这里验证提示在前、技术细节仍保留。
 */

test('已知域码给出可操作提示，技术细节保留在括号里', () => {
  const reason = describeFailure({ domainCode: 'DATA_STORE_UNAVAILABLE', httpStatus: 503 });
  assert.match(reason, /数据存储暂时不可用/);
  assert.match(reason, /DATA_STORE_UNAVAILABLE · HTTP 503/);
  assert.ok(reason.indexOf('数据存储') < reason.indexOf('DATA_STORE_UNAVAILABLE'), '提示必须在技术细节之前');
});

test('未知域码不编造提示，只保留码与状态', () => {
  const reason = describeFailure({ domainCode: 'SOME_UNKNOWN_CODE', httpStatus: 400 });
  assert.equal(reason, 'SOME_UNKNOWN_CODE · HTTP 400');
});

test('没有域码时按 HTTP 状态兜底', () => {
  assert.match(describeFailure({ httpStatus: 401 }), /登录状态已失效/);
  assert.match(describeFailure({ httpStatus: 403 }), /无权访问/);
  assert.match(describeFailure({ httpStatus: 502 }), /服务暂时不可用/);
});

test('域码优先于 HTTP 兜底（403 + SCOPE_FORBIDDEN 用更具体的提示）', () => {
  const reason = describeFailure({ domainCode: 'SCOPE_FORBIDDEN', httpStatus: 403 });
  assert.match(reason, /无权执行此操作/);
});

test('两者都没有时退回原始 message（网络层失败信息才有用）', () => {
  assert.equal(describeFailure({ fallback: 'Network Error' }), 'Network Error');
});

test('httpStatusHint 边界：2xx/3xx/418 不给提示', () => {
  assert.equal(httpStatusHint(200), undefined);
  assert.equal(httpStatusHint(302), undefined);
  assert.equal(httpStatusHint(418), undefined);
  assert.equal(httpStatusHint(undefined), undefined);
});

test('映射表里的每个键都是大写域码形态（防手误写成小写或带空格）', () => {
  for (const code of Object.keys(DOMAIN_CODE_HINTS)) {
    assert.match(code, /^[A-Z][A-Z0-9_]+$/, `非法域码形态：${code}`);
  }
});

test('映射表没有空提示（空字符串等于没提示，却会占掉括号里的位置）', () => {
  for (const [code, hint] of Object.entries(DOMAIN_CODE_HINTS)) {
    assert.ok(hint.trim().length > 0, `域码 ${code} 的提示为空`);
  }
});

test('failureHint 组合：域码未知时用 HTTP，两者都无则 undefined', () => {
  assert.equal(failureHint('NOPE', 429), '请求太频繁，请稍后重试');
  assert.equal(failureHint(undefined, undefined), undefined);
});
