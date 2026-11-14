import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const authStore = readFileSync(new URL('../src/store/auth.ts', import.meta.url), 'utf8');
const request = readFileSync(new URL('../src/api/request.ts', import.meta.url), 'utf8');
const socket = readFileSync(new URL('../src/socket/infraSocket.ts', import.meta.url), 'utf8');
const connectionsPage = readFileSync(new URL('../src/pages/ConnectionsPage.tsx', import.meta.url), 'utf8');
// 2026-11-13：连接页的横幅条（含 SessionExpiredNotice）下沉到 ConnectionPageChrome。
// 「两页都挂载失效位」的契约不变，只是连接页那一份现在住在这个模块里——按归属读取。
const connectionsChrome = readFileSync(
  new URL('../src/features/connections/ConnectionPageChrome.tsx', import.meta.url),
  'utf8',
);
const locatorPage = readFileSync(new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url), 'utf8');
const capabilities = readFileSync(new URL('../src/features/connections/connectionCapabilities.ts', import.meta.url), 'utf8');
const notice = readFileSync(new URL('../src/components/SessionExpiredNotice.tsx', import.meta.url), 'utf8');

test('D1: auth store 持有 sessionExpired 显式态且不持久化', () => {
  assert.match(authStore, /sessionExpired: boolean/);
  assert.match(authStore, /markSessionExpired/);
  // 不持久化：partialize 仍只存 token，页面重开天然复位
  assert.match(authStore, /partialize: \(state\) => \(\{ token: state\.token \}\)/);
});

test('D1: HTTP 401 与 WS 握手 1008 两条路径均置位', () => {
  assert.match(request, /markSessionExpired\(\)/);
  assert.match(socket, /event\.code === 1008/);
});

test('D1: 两页挂载会话失效位，入口守卫优先于连接承诺', () => {
  // 连接页的失效位随横幅条下沉到 ConnectionPageChrome；页面负责把 sessionExpired 传进去。
  assert.match(connectionsChrome, /<SessionExpiredNotice \/>/);
  assert.match(connectionsPage, /<ConnectionPageChrome[\s\S]{0,400}?sessionExpired=\{sessionExpired\}/);
  assert.match(locatorPage, /<SessionExpiredNotice \/>/);
  assert.match(connectionsPage, /if \(sessionExpired\) \{/);
  assert.match(locatorPage, /if \(sessionExpired\) \{/);
  // 「正在重连」承诺删除（token 清空后不再重连，文案必须与行为一致）
  assert.doesNotMatch(connectionsPage, /实时通道正在重连/);
  assert.doesNotMatch(connectionsChrome, /实时通道正在重连/);
  assert.doesNotMatch(locatorPage, /实时通道正在重连/);
  // 禁用理由模块同样不得残留「正在重连」承诺（按钮 tooltip 与同屏 Notice 矛盾且永不兑现）
  assert.doesNotMatch(capabilities, /实时通道正在重连/);
});

test('D1: 失效位无重试类按钮（重试必败=死胡同）', () => {
  assert.match(notice, /门户会话已失效，数据接口与实时通道已暂停/);
  assert.doesNotMatch(notice, /重试|重新加载/);
  // 资源定位页五处「重试」按钮（表元信息/筛选选项/详情/列表错误/定义区 Alert）直发 axios，
  // 失效期间必 401，必须与连接页「重新加载」同模式禁用；计数式防新增入口漏守
  // 1.0.5：定义区（TOPIC 配置/INDEX mapping）重试入口同样带 disabled={sessionExpired}，计数 4→5
  assert.equal((locatorPage.match(/disabled=\{sessionExpired\}/g) || []).length, 5);
});
