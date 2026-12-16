import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import {
  normalizeSavedViewName,
  queryFromResourceSavedView,
  resourceSavedViewItems,
} from '../src/features/resource-locator/savedViewsResourceView.ts';
import { parseLocatorQuery } from '../src/features/resource-locator/resourceLocatorView.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

/**
 * 资源定位页常用视图（SavedView 扩 resource-locator）：
 * ① 反解纯函数——后端 urlFragment 与前端 parseLocatorQuery 键约定逐字对齐，
 *    这是「不需要第二台反解器」选型的全部前提，必须钉死；
 * ② 源码契约——页面/hook/api 三层接线（保存/加载/删除流），断言风格与
 *    connectionsPageContract 的 Plan2-C4 同款（去注释后匹配，防注释假绿）。
 */

const readSource = (path: string) =>
  stripComments(readFileSync(new URL(path, import.meta.url), 'utf8')).replace(/\r\n/g, '\n');

// ── ① 反解：与后端 resourceUrlFragment 的键约定逐字对齐 ─────────────────

test('queryFromResourceSavedView 反解 #/resource-locator? 片段（全字段）', () => {
  // 形态即后端 InfrastructureSavedViewCodec.resourceUrlFragment 的产出：
  // 数组逗号连接、百分号编码由 URLSearchParams 解码承担、有 sort 才有 dir
  const query = queryFromResourceSavedView({
    urlFragment: '#/resource-locator?q=%E8%AE%A2%E5%8D%95&mode=EXACT&parent=order_db'
      + '&env=prod%2Cuat&type=TABLE&structure=STRUCTURE_DRIFT&health=DEGRADED%2CBLOCKED'
      + '&source=src-1&sort=lastSeenAt&dir=desc',
  });
  assert.equal(query.keyword, '订单');
  assert.equal(query.matchMode, 'EXACT');
  assert.equal(query.parentPath, 'order_db');
  assert.deepEqual(query.environments, ['prod', 'uat']);
  assert.deepEqual(query.resourceTypes, ['TABLE']);
  assert.deepEqual(query.structureStatuses, ['STRUCTURE_DRIFT']);
  assert.deepEqual(query.locationHealth, ['DEGRADED', 'BLOCKED']);
  assert.deepEqual(query.sourceIds, ['src-1']);
  assert.equal(query.sortBy, 'lastSeenAt');
  assert.equal(query.sortOrder, 'desc');
});

test('queryFromResourceSavedView：空片段/连接域片段/白名单外值剥除', () => {
  // parseLocatorQuery 恒带默认分页（pageNum=1/pageSize=100，挂载兜底页长是特性），
  // 「无筛选」断言只看筛选与排序字段
  const noFilter = (q: ReturnType<typeof queryFromResourceSavedView>) =>
    !q.keyword && !q.environments && !q.productTypes && !q.resourceTypes
    && !q.structureStatuses && !q.locationHealth && !q.sourceIds && !q.parentPath
    && !q.sortBy && !q.sortOrder;
  assert.ok(noFilter(queryFromResourceSavedView({ urlFragment: '' })), '空片段应解出无筛选');
  assert.ok(noFilter(queryFromResourceSavedView({ urlFragment: '#/resource-locator' })), '无参片段应解出无筛选');
  // 连接域片段（复数键名形态）不该在资源域反解出任何东西——资源解析器只认 env/product 等短键
  const crossed = queryFromResourceSavedView({ urlFragment: '#/connections?environments=prod' });
  assert.ok(noFilter(crossed), '连接域片段在资源域反解出了筛选——键约定串了：' + JSON.stringify(crossed));
  // 未知键/白名单外值由 parseLocatorQuery 剥除（既有解析器的职责，这里锁它没被绕开）
  const filtered = queryFromResourceSavedView({
    urlFragment: '#/resource-locator?env=prod&env2=hack&health=healthy&sort=noSuch',
  });
  assert.deepEqual(filtered.environments, ['prod']);
  assert.equal(filtered.locationHealth, undefined, '小写健康态必须被白名单剥除（后端只认大写四态）');
  assert.equal(filtered.sortBy, undefined, '白名单外排序键必须被剥除');
});

test('queryFromResourceSavedView 产物可直接交回 serializeLocatorQuery 往返（对偶）', () => {
  const fragment = '#/resource-locator?q=x&env=prod&health=BLOCKED&sort=lastSeenAt&dir=desc';
  const parsed = queryFromResourceSavedView({ urlFragment: fragment });
  // parseLocatorQuery 补默认分页；序列化只认筛选与排序键，默认分页不落参——
  // 所以往返后参数集不增不减（pageNum=1/pageSize=默认均省略）
  const roundTrip = queryFromResourceSavedView({
    urlFragment: `#/resource-locator?${new URLSearchParams({
      q: 'x', env: 'prod', health: 'BLOCKED', sort: 'lastSeenAt', dir: 'desc',
    }).toString()}`,
  });
  assert.equal(parsed.keyword, roundTrip.keyword);
  assert.deepEqual(parsed.environments, roundTrip.environments);
  assert.deepEqual(parsed.locationHealth, roundTrip.locationHealth);
  assert.equal(parsed.sortBy, roundTrip.sortBy);
  assert.equal(parsed.sortOrder, roundTrip.sortOrder);
});

test('resourceSavedViewItems 剔除坏行；normalizeSavedViewName 挡 400（共享纯逻辑）', () => {
  assert.deepEqual(resourceSavedViewItems([
    { id: 1, scope: 'resource-locator', name: ' 漂移排障 ', filterJson: '{}', urlFragment: '#/resource-locator?' },
    { id: 2, scope: 'resource-locator', name: '  ', filterJson: '{}', urlFragment: null as unknown as string },
    null,
  ]), [{ id: 1, name: '漂移排障' }]);
  assert.equal(normalizeSavedViewName('  QA 视图 '), 'QA 视图');
  assert.equal(normalizeSavedViewName('x'.repeat(129)), null);
});

// ── ② 源码契约：页面 / hook / api 三层接线 ─────────────────────────────

test('api 层：资源域保存走 JSON body + scope=resource-locator（与连接域 query string 相反）', () => {
  const apiSource = readSource('../src/api/infrastructure.ts');
  assert.match(apiSource, /saveResourceSavedView/);
  assert.match(apiSource, /scope=resource-locator/);
  // 第二参数是 query（JSON body），不是连接域的 null——发错形态会撞 415
  const saveCall = apiSource.match(/request\.post<unknown, InfrastructureSavedViewVO>\(\s*`\/infrastructure\/saved-views\?name=\$\{encodeURIComponent\(name\)\}&scope=resource-locator`,\s*query,/s);
  assert.ok(saveCall, 'saveResourceSavedView 必须以 query 为请求体 POST（JSON 形态端点）');
});

test('hook：通用 useSavedViews 四段编排（列表/应用/保存/删除）+ 三条契约语义', () => {
  // 2026-12-07：useResourceSavedViews 与 useConnectionSavedViews 合并为单一泛型 hook useSavedViews。
  const hookSource = readSource('../src/hooks/useSavedViews.ts');
  assert.match(hookSource, /listSavedViews\(scope\)/);
  assert.match(hookSource, /saveRef\.current\(name, query\)/);
  assert.match(hookSource, /deleteSavedView\(view\.id\)/);
  // 应用视图 = urlFragment 经注入的 parseFragment 反解回筛选 query，交 replaceQuery 落地
  assert.match(hookSource, /replaceQuery\(parseRef\.current\(\{/);
  assert.match(hookSource, /rawFragmentRef\.current\.get\(view\.id\)/);
  // 失败必须回响：保存/删除两条 catch 都进 feedback（静默吞掉=用户以为存上了）
  assert.match(hookSource, /feedback\.error\('视图删除失败/);
  assert.match(hookSource, /feedback\.error\('视图保存失败/);
  // 空名兜底（按钮侧 disabled 之外的键盘 Enter 路径）
  assert.match(hookSource, /normalizeSavedViewName\(savedViewName\)/);
});

test('页面：hook 接线 + 应用视图同步 matchMode 派生态并保留页长 + 删除确认', () => {
  const pageSource = resourceLocatorImplementationSource();
  const menuSource = readSource('../src/components/SavedViewsMenu.tsx');
  // 页面只通过统一 useSavedViews hook + SavedViewsMenu 取得这组能力（不得直接调 listSavedViews）
  assert.match(pageSource, /from '(?:\.\.\/)+hooks\/useSavedViews'/);
  assert.match(pageSource, /useSavedViews\(\{\s*scope: 'resource-locator',[\s\S]{0,200}?save: saveResourceSavedView,\s*parseFragment: queryFromResourceSavedView,\s*replaceQuery: applySavedViewQuery/);
  assert.match(pageSource, /<SavedViewsMenu\s+views=\{savedViewsState\}/);
  assert.doesNotMatch(pageSource, /listSavedViews\('resource-locator'\)/,
    '页面又直接调了 saved-views 端点——编排只应存在于 hook 里');
  // 应用视图必须同步 matchMode 派生态（挂载/hashchange 应用链同款）并保留当前页长
  assert.match(pageSource, /setMatchMode\(next\.matchMode \|\| 'CONTAINS'\)/);
  assert.match(pageSource, /\.\.\.next, pageSize: query\.pageSize \|\| DEFAULT_PAGE_SIZE/);
  // 删除前统一 confirmAction 确认 + 下拉打开时重载列表（由共享 SavedViewsMenu 单源承载）
  assert.match(menuSource, /confirmAction\(\{[\s\S]{0,120}?title: '删除常用视图'/);
  assert.match(menuSource, /if \(open\) reloadSavedViews\(\);/);
});

test('共享纯逻辑单点定义：connections/savedViewsView 对共享文件 re-export', () => {
  const shared = readSource('../src/features/savedViews/savedViewNaming.ts');
  assert.match(shared, /export function savedViewItems/);
  assert.match(shared, /export function normalizeSavedViewName/);
  const connectionsView = readSource('../src/features/connections/savedViewsView.ts');
  // 既有 import 路径兼容（resourceViewTests 仍从 connections/savedViewsView 取）
  assert.match(connectionsView, /export \{\s*normalizeSavedViewName,\s*savedViewItems,\s*type SavedViewItem,\s*\} from '..\/savedViews\/savedViewNaming\.ts'/);
  // 连接域专属反解器仍在连接域文件（两台解析器不共用）
  assert.match(connectionsView, /export function queryFromSavedView/);
  assert.doesNotMatch(shared, /queryFrom/, '共享文件不得夹带域相关反解器');
});
