// 2026-11-21 R161 板块打通（波8·工蚁A3·B1）：Sources 入线深链 `/sources?source=<sourceId>`
// 的构造/解析纯函数 + 页面接线契约。Sources 此前是全站唯一零入线板块（连接/资源/配置
// 中心都有 ?参数 深链），深链纯函数在 crossModuleNav.ts 单一真相源，本 spec 钉住：
// 参数形状白名单、构造/消费闭环、与资源中心 source 参数同键同名、页面两半圈接线。
import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import {
  buildSourcesUrl,
  parseSourcesSourceParam,
  serializeResourceQueryForNav,
  SOURCES_PATH,
  SOURCES_URL_KEYS,
} from '../src/pages/crossModuleNav.ts';

/* ===== 构造端：buildSourcesUrl ===== */

test('buildSourcesUrl：合法 sourceId → /sources?source=<enc>；空白降级裸路径', () => {
  assert.equal(
    buildSourcesUrl('65f0a1b2c3d4e5f60718293a'),
    `${SOURCES_PATH}?source=65f0a1b2c3d4e5f60718293a`,
  );
  assert.equal(buildSourcesUrl('  '), SOURCES_PATH, '空白 id 降级裸路径（不产空参数）');
  assert.equal(buildSourcesUrl(''), SOURCES_PATH);
});

test('buildSourcesUrl：动态白名单字符（点/连字符）原样合法，非白名单字符百分号编码', () => {
  // 形状白名单 [A-Za-z0-9._-] 与资源中心 parseLocatorQuery 的 source 校验同口径——
  // encodeURIComponent 不转义该集合，产物与 id 字面一致
  assert.equal(buildSourcesUrl('custom.source-1'), `${SOURCES_PATH}?source=custom.source-1`);
});

/* ===== 消费端：parseSourcesSourceParam ===== */

test('parseSourcesSourceParam：合法值读回，与 buildSourcesUrl 构造/消费闭环', () => {
  assert.equal(
    parseSourcesSourceParam('?source=65f0a1b2c3d4e5f60718293a'),
    '65f0a1b2c3d4e5f60718293a',
  );
  const id = 'src.hex-01';
  assert.equal(parseSourcesSourceParam(buildSourcesUrl(id).split('?')[1] || ''), id);
});

test('parseSourcesSourceParam：无参数/非本页参数返回 null（不误选不报错）', () => {
  assert.equal(parseSourcesSourceParam(''), null);
  assert.equal(parseSourcesSourceParam('?q=other&page=2'), null);
});

test('parseSourcesSourceParam：形状白名单外的值一律丢弃（注入串/超长/空格）', () => {
  // 白名单 [A-Za-z0-9._-]{1,64}：坏值在解析口丢弃，不进 setSelectedId
  assert.equal(parseSourcesSourceParam('?source=abc%20def'), null, '空格不在白名单');
  assert.equal(parseSourcesSourceParam('?source=%3Cscript%3E'), null, '尖括号注入串');
  assert.equal(parseSourcesSourceParam(`?source=${'a'.repeat(65)}`), null, '超过 64 上限');
  assert.equal(parseSourcesSourceParam('?source='), null, '空值');
});

test('parseSourcesSourceParam：形状上限与资源中心 sourceIds 校验同口径（64）', () => {
  // 两端认的值域一致（crossModuleNav 注释承诺）——64 字符内合法、65 起丢弃
  assert.equal(parseSourcesSourceParam(`?source=${'a'.repeat(64)}`), 'a'.repeat(64));
});

/* ===== 键集契约 ===== */

test('SOURCES_URL_KEYS 只认 source（usePageUrlParamSync 认领键集，防误吞他页参数）', () => {
  assert.deepEqual([...SOURCES_URL_KEYS], ['source']);
});

test('两端同键同名：Sources 深链 source 与资源中心来源筛选（serializeResourceQueryForNav）同参', () => {
  // 「按来源定位」两端语义一致——共享链接的人不需要学第二套参数名
  const id = '65f0a1b2c3d4e5f60718293a';
  const sourcesParam = new URLSearchParams(buildSourcesUrl(id).split('?')[1] || '').get('source');
  const locatorParam = new URLSearchParams(
    serializeResourceQueryForNav({ pageNum: 1, pageSize: 20, sourceIds: [id] }),
  ).get('source');
  assert.equal(sourcesParam, id);
  assert.equal(locatorParam, id, '资源中心 nav 序列化的 source 参数应与 Sources 深链同值');
});

/* ===== 页面接线契约（源码断言：零入线板块不复辟） ===== */

const page = readFileSync(
  new URL('../src/pages/SourcesPage.tsx', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('SourcesPage 深链接线：挂载懒初始化半圈读 location.search，值经形状校验', () => {
  assert.match(
    page,
    /parseSourcesSourceParam\(window\.location\.search\)/,
    '挂载懒初始化没读 location.search（目录异步回来前先记参数的正确姿势）',
  );
});

test('SourcesPage 深链接线：KeepAlive 二次进入半圈 usePageUrlParamSync（routeHash #/sources）', () => {
  assert.match(
    page,
    /usePageUrlParamSync\(\{[\s\S]{0,200}keys: SOURCES_URL_KEYS/,
    '认领键集没走 crossModuleNav 单一真相源',
  );
  assert.match(page, /routeHash: '#\/sources'/, 'routeHash 必须是本页壳路由键 #/sources');
});

test('SourcesPage 深链接线：挂载应用只消费一次（ref 守卫，用户切来源不被深链拉回）', () => {
  assert.match(page, /deepLinkAppliedRef\.current/, '缺只消费一次的 ref 守卫');
});
