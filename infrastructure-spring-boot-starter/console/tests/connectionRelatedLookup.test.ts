import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 2026-11-22 波14 W-F10（S6 P0-1/P0-2）契约锁：连接详情抽屉的「同源资源/同源配置」
 * 两节 + api 两个 fetcher。
 *
 * <h3>为什么读源码而不是渲染 DOM</h3> configCenterListeners.test.ts 同判例：antd
 * 组件树在 node:test 无浏览器环境，这里锁接线（API 契约/三态降级/深链出口/口径文案）。
 * 一律先 stripComments（注释文化会把同样的字面量写进解释文字，不去注释就是假绿）。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const api = read('../src/api/infrastructure.ts');
const drawer = read('../src/features/connections/DetailDrawer.tsx');

/* ══ ① API 契约：两个 fetcher 落在钉死的 URL 上 ══════════════════════════ */

test('同源①：related-resources/related-configs 两 fetcher 复用连接端点前缀 + connectionId 编码', () => {
  for (const [fn, tail] of [
    ['fetchConnectionRelatedResources', 'related-resources'],
    ['fetchConnectionRelatedConfigs', 'related-configs'],
  ] as const) {
    const at = api.indexOf(`export function ${fn}(`);
    assert.ok(at > 0, `找不到 ${fn}`);
    const body = api.slice(at, at + 700);
    const urlNeedle = '`/infrastructure/connections/${encodeURIComponent(connectionId)}/' + tail;
    assert.ok(
      body.includes(urlNeedle),
      `${fn} 必须落在 /infrastructure/connections/{id}/${tail}（connectionId 编码防注入/斜杠穿越）`,
    );
    assert.ok(body.includes('suppressGlobalError: true'), `${fn} 必须 suppressGlobalError——null/400 是业务语义态，由抽屉内嵌呈现不与全局 toast 双报`);
  }
});

test('同源②：null 契约写进返回类型——null=反查不可得（不是「没有」）', () => {
  assert.match(
    api,
    /request\.get<unknown, InfrastructureConnectionRelatedResourcesPage \| null>/,
    'related-resources 返回类型必须是 {total,rows,truncated}|null（2026-12-01 有界化：null=反查不可得，与空集分立）',
  );
  assert.match(
    api,
    /related-resources\?limit=\$\{limit\}/,
    'related-resources 必须带 limit 查询参数（默认 200，避免单连接数万行整包回传）',
  );
  assert.match(
    api,
    /request\.get<unknown, InfrastructureConnectionRelatedConfig\[\] \| null>/,
    'related-configs 返回类型必须是 数组|null',
  );
});

test('同源③：VO 可空字段 null 容忍（不造默认值）', () => {
  for (const field of ['logicalResourceName', 'displayName']) {
    assert.match(api, new RegExp(`${field}: string \\| null;`), `资源 VO 字段 ${field} 必须 null 容忍（后端 COALESCE 语义，未归组=null）`);
  }
  for (const field of ['namespaceName', 'configFormat', 'environment']) {
    assert.match(api, new RegExp(`${field}: string \\| null;`), `配置 VO 字段 ${field} 必须 null 容忍（数据面没回填=没有该事实）`);
  }
});

/* ══ ② 抽屉两节：三态诚实 + 懒加载防串台 ═══════════════════════════════ */

test('抽屉①：「同源资源」「同源配置」两折叠区接进 folds（key=connectionId 防串台）', () => {
  // 波15 W-B4 随迁：两折叠头补了 foldHint 摘要（N 处/N 份）、子节多传 onCount
  // 上报钩子——断言按新形态锚定（摘要与上报的守卫见 visualUnificationWave15）。
  // 2026-12-08：冗余「关联资源」占位与「同源资源」折叠区合并为统一「关联资源」折叠区
  assert.match(drawer, /connection-drawer-fold-head">关联资源\{foldHint\(relatedCounts\.resources/, '缺统一「关联资源」折叠区头（含计数摘要）');
  assert.match(drawer, /connection-drawer-fold-head">同源配置\{foldHint\(relatedCounts\.configs/, '缺「同源配置」折叠区头（含 N 份摘要）');
  for (const kind of ['resources', 'configs']) {
    assert.match(
      drawer,
      new RegExp(`<ConnectionRelatedSection key=\\{selected\\.connectionId\\} kind="${kind}" connectionId=\\{selected\\.connectionId\\} onCount=\\{reportRelatedCount\\}`),
      `${kind} 节必须以 key=connectionId 挂载（换连接整节重挂，拉取态/行集不串台）`,
    );
  }
  // 2026-12-01 有界化：截断时给「在资源中心查看全部」出口（不再全量渲染数千行）
  assert.ok(drawer.includes('onOpenAll={selected ? () => openConnectionInResourceLocator(selected) : undefined}'),
    'resources 节必须带 onOpenAll 出口（截断后能到资源中心看全量）');
  assert.ok(drawer.includes('在资源中心查看全部'), '截断提示必须提供「在资源中心查看全部」按钮');
});

test('抽屉②：三态诚实——null「反查不可得」先于空态「确实没有」，两者文案分立', () => {
  const unavailableAt = drawer.indexOf('反查不可得');
  assert.ok(unavailableAt > 0, '缺 null 态文案「反查不可得」（看不了 ≠ 没有）');
  assert.match(drawer, /title=\{kind === 'resources' \? '同源资源反查不可得' : '同源配置反查不可得'\}/, 'null 态必须是 Alert 提示（非空列表冒充；antd6 title API）');
  assert.ok(drawer.includes('同源坐标下没有资源行'), '资源空态缺「同源坐标下没有资源行」文案');
  assert.ok(drawer.includes('没有同源配置坐标'), '配置空态缺「没有同源配置坐标」文案');
  assert.ok(drawer.indexOf('同源坐标下没有资源行') > unavailableAt, '空态判定必须在 null 态之后（null 时 resources 恒空，先判空会把降级冒充成空态）');
  assert.match(drawer, /title=\{kind === 'resources' \? '同源资源未加载' : '同源配置未加载'\}/, '失败态缺独立文案（失败 ≠ 空列表）');
  assert.ok(drawer.includes('已不在当前快照'), '失败态必须提到「连接不在快照」的可能（400 语义：快照轮转后旧 id 失效）');
  assert.match(drawer, /onRetry=\{\(\) => void load\(\)\}/, '失败态必须带重试入口（2026-12-02 收敛到 LoadFailureAlert 的 onRetry）');
});

test('抽屉③：口径一句话——「同源坐标反查…非内容级引用分析」必须随数据展示', () => {
  assert.ok(drawer.includes('同源坐标反查'), '节内必须注明「同源坐标反查」口径');
  const at = drawer.indexOf('同源坐标反查');
  const slice = drawer.slice(at, at + 400);
  assert.ok(slice.includes('非内容级引用分析'), '口径句必须含「非内容级引用分析」——用户不得把坐标同源读成内容引用');
});

/* ══ ③ 行可点深链：q 近似（资源）+ cc-* 三键（配置）+ from 返回条 ═════════ */

test('深链①：资源行→资源中心 q=展示名近似 + from=连接中心 + postMessage 双轨', () => {
  assert.match(drawer, /import \{\s*buildConfigCenterUrl,\s*postCrossModuleNavToHost,\s*RESOURCE_LOCATOR_PATH,\s*serializeResourceQueryForNav,\s*\} from '\.\.\/\.\.\/pages\/crossModuleNav';/, '出口必须走 crossModuleNav 纯模块（勿私拼裸路径）');
  const at = drawer.indexOf('const goResourceLocator = useCallback(');
  assert.ok(at > 0, '缺 goResourceLocator 出口');
  const slice = drawer.slice(at, at + 800);
  assert.match(slice, /row\.displayName \|\| row\.logicalResourceName \|\| row\.resourceKey/, 'q 锚必须按 展示名→逻辑名→resourceKey 降级（名称检索语义）');
  assert.match(slice, /serializeResourceQueryForNav\(anchor \? \{ keyword: anchor \} : \{\}\)/, 'q 必须经 serializeResourceQueryForNav（buildResourceLocatorUrl 形态同构）');
  assert.match(slice, /params\.set\('from', JSON\.stringify\(CONNECTION_TO_CONFIG_FROM\)\)/, 'from 必须以 JSON 形态携带且复用 CONNECTION_TO_CONFIG_FROM 单源常量');
  assert.match(slice, /postCrossModuleNavToHost\(url\);/, '必须走 postMessage 双轨（IAB 嵌入下 iframe shim 跳转 query 会丢）');
});

test('深链②：配置行→配置中心 cc-ns/cc-group/cc-kw=dataId + from=连接中心（唯一构造器）', () => {
  const at = drawer.indexOf('const goConfigCenter = useCallback(');
  assert.ok(at > 0, '缺 goConfigCenter 出口');
  const slice = drawer.slice(at, at + 700);
  assert.match(slice, /buildConfigCenterUrl\(\{\s*namespaceId: row\.namespaceId,\s*group: row\.group,\s*keyword: row\.dataId,\s*from: CONNECTION_TO_CONFIG_FROM,\s*\}\)/, '必须经 buildConfigCenterUrl 唯一构造器（cc-* 三键 + from，勿私拼）');
  assert.match(slice, /postCrossModuleNavToHost\(url\);/, '必须走 postMessage 双轨');
});

test('深链③：resourceKey 只进 title 悬停，不进检索词（名称检索是既有 URL 构造语义）', () => {
  assert.match(
    drawer,
    /title=\{`在资源中心检索 \$\{row\.displayName \|\| row\.logicalResourceName \|\| row\.resourceKey\}（resourceKey \$\{row\.resourceKey\}）`\}/,
    '资源行 title 应说明跳转语义并带 resourceKey',
  );
});
