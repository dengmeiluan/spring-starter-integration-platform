import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 「换页即中断在飞读请求」契约（2026-11-24）。
 *
 * <p>用户要求页面所有请求都能取消。写请求不能自动掐（结果不确定），所以机制钉死三件：
 * 只给没传 signal 的 GET 挂导航信号；换页（hashchange/popstate）轮换控制器；取消错误
 * 静默（不弹全局 toast），但要带 cancelled 标记 reject 给调用方让位。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const requestSource = read('../src/api/request.ts');
const apiError = read('../src/api/apiError.ts');

test('导航中断：只挂 GET、调用方 signal 优先、hashchange/popstate 都轮换', () => {
  assert.match(requestSource, /let navigationAbort = new AbortController\(\);/, '缺导航信号持有者');
  assert.match(requestSource, /navigationAbort\.abort\(\);\s*\n\s*navigationAbort = new AbortController\(\);/, '轮换必须先断旧再建新（否则新请求拿到已 abort 的 signal）');
  assert.match(requestSource, /window\.addEventListener\('hashchange', rotateNavigationAbort\);/, 'hashchange 未接线');
  assert.match(requestSource, /window\.addEventListener\('popstate', rotateNavigationAbort\);/, 'popstate 未接线');
  assert.match(
    requestSource,
    /const cancelableRead = method === 'get' \|\| \(config as \{ readOnlyPost\?: boolean \}\)\.readOnlyPost === true;/,
    '可取消读 = GET 或显式 readOnlyPost',
  );
  assert.match(
    requestSource,
    /if \(!config\.signal && cancelableRead\) \{\s*\n\s*config\.signal = navigationAbort\.signal;/,
    '只有没传 signal 的可取消读才挂导航信号（写请求不得被自动掐）',
  );
});

test('POST 读查询必须显式 opt-in（列表/检索/预检/只读探针语义仍是读，换页可断）', () => {
  const infraApi = read('../src/api/infrastructure.ts');
  const mcpApi = read('../src/api/mcp.ts');
  // 不用 `<[^>]*>` 匹配泛型：`request.post<unknown, { total: number; ... }>` 里有 `>`，
  // 正则会在泛型中途截断（2026-11-25 实测只数到 2/3）。只钉两件：条数 + 各自靠近对应端点。
  const marked = (infraApi.match(/readOnlyPost: true/g) ?? []).length;
  assert.equal(marked, 7, `infrastructure.ts 应有 7 处只读 POST 标记 readOnlyPost，实际 ${marked} 处`);
  const nearConnections = /'\/infrastructure\/connections'[\s\S]{0,200}?readOnlyPost: true/;
  const nearSearch = /'\/infrastructure\/resource-locator\/search'[\s\S]{0,200}?readOnlyPost: true/;
  const nearVerify = /'\/infrastructure\/resource-locator\/verify'[\s\S]{0,200}?readOnlyPost: true/;
  const nearPreview = /\/template-preview`[\s\S]{0,200}?readOnlyPost: true/;
  const nearProbe = /\/redis-key\/probe`[\s\S]{0,200}?readOnlyPost: true/;
  const nearConsoleLink = /'\/infrastructure\/resource-locator\/console-link'[\s\S]{0,200}?readOnlyPost: true/;
  assert.match(infraApi, nearConnections, '连接列表 POST 读未标记 readOnlyPost');
  assert.match(infraApi, nearSearch, '资源检索 POST 读未标记 readOnlyPost');
  assert.match(infraApi, nearVerify, '资源只读验证 POST 未标记 readOnlyPost');
  assert.match(infraApi, nearPreview, '模板预览 POST 未标记 readOnlyPost');
  assert.match(infraApi, nearProbe, 'Redis 探活 POST 未标记 readOnlyPost');
  assert.match(infraApi, nearConsoleLink, '控制台链接 POST 未标记 readOnlyPost');
  assert.match(mcpApi, /\/keys\/scope-preview`[\s\S]{0,200}?readOnlyPost: true/, 'MCP 口径试算 POST 未标记 readOnlyPost');
  assert.match(requestSource, /config\.timeout = clampRequestTimeout\(config\.timeout\);/, '请求拦截器必须强制 180s 超时硬上限');
});

test('取消静默：取消不弹 toast，但仍 reject 且带 cancelled 标记', () => {
  assert.match(apiError, /cancelled = false;/, 'ApiError 缺 cancelled 标记');
  assert.match(apiError, /export function isRequestCancelled\(/, '缺调用方可用的取消判定');
  assert.match(requestSource, /if \(cancelled\) \{\s*\n\s*apiError\.cancelled = true;/, '拦截器没有把取消标记落到 ApiError');
  assert.match(requestSource, /else if \(!cancelled && shouldPresentRequestError\(error\.config\)\)/, '取消仍会触发全局 toast');
  assert.match(requestSource, /return Promise\.reject\(apiError\);/, '取消必须 reject（调用方要能停止 loading）');
});
