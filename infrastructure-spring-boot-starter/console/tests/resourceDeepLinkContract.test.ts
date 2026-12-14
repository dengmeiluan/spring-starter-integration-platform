import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

/**
 * 资源详情深链（2026-11-24，用户令「实例链接给我发下」）：
 * MCP console-link 对 Nacos 解析资源返回
 * `{console-base-url}/index.html#/resource-locator?resourceKey=<键>`，
 * 页面必须认这个参数并直接打开详情抽屉；键形白名单只挡 URL 噪音
 * （路径分隔/尖括号），真实键与 mock 键都放行，非法时忽略。
 */
const page = stripComments(resourceLocatorImplementationSource());

test('页面读取 ?resourceKey= 并做 URL 噪音白名单', () => {
  assert.match(page,
    /new URLSearchParams\(window\.location\.search\)\.get\('resourceKey'\)/,
    '必须从真实 search 读 resourceKey（hash 路由下 query 在 search）');
  assert.match(page, /\^\[A-Za-z0-9\._:-\]\{1,128\}\$/,
    '键形白名单：字母数字 . _ : -，1~128 位（服务端自行校验键是否存在）');
});

test('命中深链时打开抽屉并拉详情', () => {
  assert.match(page, /setSelectedResourceKey\(key\)/, '必须先定位资源');
  assert.match(page, /setDrawerOpen\(true\)/, '抽屉必须直接打开（链接落点是详情）');
  assert.match(page, /void loadDetail\(key\)/, '必须走既有详情链拉数据（不复制第二套请求）');
});
