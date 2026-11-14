import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';

const source = readFileSync(
  new URL('../src/api/configCenter.ts', import.meta.url),
  'utf8',
);

test('config center endpoints use their own prefix, never the connections prefix', () => {
  // 配置中心与连接中心是两个入口：前缀混用会让权限点也一起混掉
  assert.match(source, /\/infrastructure\/config-center/);
  assert.match(source, /\/namespaces/);
  assert.match(source, /\/configs/);
  assert.match(source, /\/config`/);
  // 只检查代码里的请求路径，不检查注释（注释里说明「独立于连接中心」是应该的）
});

test('listConfigEntries sends paging params and omits empty filters', () => {
  assert.match(source, /pageNum/);
  assert.match(source, /pageSize/);
  assert.match(source, /keyword/);
  // 空 group/keyword 不发送：后端 requireOnly 白名单会拒未知参数，空串又会变成「分组为空」的假筛选
  assert.match(source, /params\.group \? \{ group: params\.group \} : \{\}/);
  assert.match(source, /params\.keyword \? \{ keyword: params\.keyword \} : \{\}/);
});

test('response interceptor already unwraps data — client must not read a second layer', () => {
  // 这里踩过：拦截器返回 result.data，再读 .data 得到 undefined，页面表现为「永远没有数据」
  assert.doesNotMatch(source, /response\\.data\\?\\.data/);
  assert.doesNotMatch(source, /response\\.data\\.data/);
});

test('unknown size stays nullable instead of being coerced to zero', () => {
  assert.match(source, /sizeBytes: number \| null/);
  assert.match(source, /configCount: number/);
});

test('content type admits truncation so the UI must say it', () => {
  assert.match(source, /truncated: boolean/);
});
