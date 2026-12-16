#!/usr/bin/env node
/**
 * 扁平化像素验收预览器（零依赖）。
 *
 * 起一个静态服务器：托管 console 生产构建产物，并对 infra API 返回诚实标注的 mock 数据，
 * 让**真实 React 控制台**在浏览器里渲染，供 computed-style / 截图验收（替代永久 mock 页）。
 *
 * 三中心都有形状完整的合成数据（scripts/design-mock-data.mjs）：空页看不出信息密度、
 * 字阶与行节奏，设计评审与像素取证必须在有内容的状态下做。
 *
 * 用法：
 *   npm run build          # 先产出 static/infrastructure-console
 *   node scripts/flat-preview.mjs [port]
 *   打开 http://127.0.0.1:<port>/index.html#/connections
 *   首次需在控制台执行：
 *     localStorage.setItem('infra-console-auth', JSON.stringify({state:{token:'preview-token'},version:0}))
 *   然后刷新——session 端点会返回全部 infra 权限，页面渲染合成数据。
 *
 * 环境变量：
 *   FLAT_PREVIEW_PORT（默认 8899）
 *   FLAT_PREVIEW_FAIL=1 —— 所有 /portal/api/** 返回 500，用来截图评审**失败态**
 *   FLAT_PREVIEW_EMPTY_MCP=1 —— MCP 台账与留档返回空，用来评审**首次使用态**
 *   FLAT_PREVIEW_CALLS_STATUS=403|404|500 —— **只让 /keys/calls 失败**，用来评审审计面的
 *     三种失败态（无权限 / 功能未启用 / 真失败）。全站失败（FLAT_PREVIEW_FAIL）看不出
 *     审计面自己那一屏长什么样，而这一屏恰恰最容易被写成「永远点不通的重试按钮」。
 *   FLAT_PREVIEW_PANEL_FAIL=listeners|history|audit —— **只让配置中心某个面板子接口失败**，
 *     用来评审 LoadFailureAlert（失败条 + 重试）在抽屉/面板里的真实长相。
 *   （空态必须给出下一步动作，而不是只说「什么都没有」）
 *   （四页的加载失败/权限不可用面，否则只能在生产事故里第一次看见）。
 *
 * <h3>写 mock 分支时的第一条规矩：**先看前端用什么方法发**</h3>
 *
 * <p>检索类端点在本仓是 **POST，筛选参数在 body 里**（`/connections`、
 * `/resource-locator/search`）。2026-11-19 我按 GET 的直觉写了两个分支，只在 URL 上找
 * `keyword` —— 结果是「预览站上这两条搜索从来没生效过」：输入框有值、列表不变、空态
 * 永远看不到。这类偏差**不会报错**，只会让所有基于预览站的"我验过了"变成假证据。
 *
 * <p>所以：新增/修改 mock 分支前，先打开 Network 面板（或读前端 `src/api/*.ts`）确认
 * 方法与参数位置；`POST`/`PUT` 的 body 由分发处解析后以 `requestBody` 传进 `api()`。
 */
import http from 'node:http';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { statSync } from 'node:fs';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath, fileURLToPath as toPath } from 'node:url';
import { previewPort } from './previewPort.mjs';
import {
  CONNECTION_MOCK,
  CONNECTION_SUGGEST_FACETS,
  RESOURCE_OPTIONS_MOCK,
  RESOURCE_SEARCH_MOCK,
  RESOURCE_CATALOG_STATS_MOCK,
  RESOURCE_SOURCES_MOCK,
  resourceDetailMock,
  tableMetadataMock,
  PLATFORM_LINK_MOCK,
  SESSION_MOCK,
  UNIFIED_SEARCH_MOCK,
  RECENTS_MOCK,
  SAVED_VIEWS_MOCK,
  CONFIG_NAMESPACES_MOCK,
  configEntriesMock,
  addConfigEntryMock,
  configGroupsMock,
  configContentMock,
  configDiffMock,
  deleteConfigEntryMock,
  MCP_OVERVIEW_MOCK,
  MCP_KEYS_MOCK,
  MCP_CALLS_MOCK,
  scaleCalls,
  connectionVerificationHistoryMock,
  connectionTemplatePreviewMock,
  connectionRelatedResourcesMock,
  connectionRelatedConfigsMock,
  resourcePanelsMock,
  resourceDefinitionMock,
  securityAuditPageMock,
  securityAuditSummaryMock,
  securityAuditCsvMock,
} from './design-mock-data.mjs';

/*
 * 2026-11-24（用户要求「mock 页面全部板块全部能力可复现点击」）：
 * 预览站的内存态。可变端点（发布/回滚/改链接/删收藏/备注/最近使用）必须真的改态，
 * 否则「操作成功」但列表不动，教出错误预期（与波10 delete 同一判例）。
 */
const cloneRow = (row) => ({ ...row });
let platformLinks = PLATFORM_LINK_MOCK.map(cloneRow);
let savedViews = SAVED_VIEWS_MOCK.map(cloneRow);
const recentObjects = RECENTS_MOCK.map(cloneRow);
const resourceNotes = new Map();
const configOverrides = new Map();
const configPublishLog = [];
const configKeyOf = (namespaceId, group, dataId) => `${namespaceId}|${group ?? ''}|${dataId}`;
const fnvMd5 = (text) => {
  let hash = 0;
  for (const ch of String(text)) hash = (hash * 31 + ch.charCodeAt(0)) >>> 0;
  return hash.toString(16).padStart(8, '0').repeat(4);
};
// 演示用占位凭据：明显不是真值；expiresAt 必须是未来时间（揭示条按它倒计时）。
const previewSecret = () => ({ value: 'demo-not-a-real-secret', expiresAt: new Date(Date.now() + 120000).toISOString() });
const findConnection = (id) => (CONNECTION_MOCK.records || []).find((row) => row.connectionId === id);
/* 快照新鲜期按请求下发（2026-11-25）：cacheExpiresAt 原先在模块加载时固定 +30 分钟，
   预览站挂机超过半小时后揭示/复制按钮按设计禁用，长跑门禁会把它误判成产品缺陷
   （点击普查「凭据揭示」「受控复制」实测踩中）。需要演示「快照已过期」时置
   FLAT_PREVIEW_STALE=1，强制返回过去时刻。 */
const freshSnapshot = (mock) => ({
  ...mock,
  cacheExpiresAt: process.env.FLAT_PREVIEW_STALE === '1'
    ? '2020-01-01T00:00:00.000Z'
    : new Date(Date.now() + 30 * 60 * 1000).toISOString(),
});

// 可用 FLAT_PREVIEW_ROOT 指向另一份构建产物（临时验证不覆盖发布静态包）
const ROOT = process.env.FLAT_PREVIEW_ROOT
  ? normalize(process.env.FLAT_PREVIEW_ROOT)
  : toPath(new URL('../../src/main/resources/static/infrastructure-console/', import.meta.url));
/* 显式参数优先于环境变量：spawn(..., ['18871']) 不许被外层残留的 FLAT_PREVIEW_PORT 覆盖。
   端口默认值只在 previewPort.mjs 里有一份，本文件不再持有字面量。 */
const PORT = Number(process.argv[2]) || previewPort();
const MIME = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript', '.css': 'text/css',
  '.json': 'application/json', '.svg': 'image/svg+xml', '.ico': 'image/x-icon', '.woff2': 'font/woff2',
};

function json(res, body) {
  res.writeHead(200, { 'content-type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(body));
}

/**
 * 预览站的**可变台账**：签发 / 编辑 / 轮换 / 撤销会真的改它。
 *
 * <p>2026-11-19 之前这里只读：POST 一律落到 `{code:200,data:null}`，于是
 * 「撤销」会显示「已撤销」toast 而台账数量不变、「轮换」什么也不弹——
 * 面板看起来正常、实际行为无法在预览站验证。加了内存态后，
 * 这几条路径才真的能被截图评审。
 */
// 归一化：面板读的是 revoked / enabled，而 mock 数据里只写了 revokedAt。
// **必须在读取时算**：如果在初始化时算一次，之后的变更（撤销）不会重算，
// 页面就会把一把刚撤销的 key 继续显示成「启用」。
const normalizeKey = (k) => ({
  ...k,
  revoked: Boolean(k.revokedAt),
  enabled: k.revokedAt ? false : k.enabled,
});
const mockKeys = () => MCP_KEYS_MOCK.keys.map((k) => ({ ...k }));
let liveKeys = null;
const keysState = () => {
  if (!liveKeys) liveKeys = mockKeys();
  return liveKeys;
};
/** 模拟明文：形状像真的（前缀 + 随机段），但**不是**任何真实凭据。 */
function fakeSecret() {
  const rand = Math.random().toString(36).slice(2).padEnd(24, 'x');
  return 'infra_mcp_' + rand;
}
function fakeKeyRecord(spec) {
  const now = Date.now();
  return {
    id: 'preview-' + Math.random().toString(36).slice(2, 10),
    name: (spec && spec.name) || 'preview-key',
    owner: (spec && spec.owner) || 'zhangsan',
    role: (spec && spec.role) || 'OPERATOR',
    allowedTools: (spec && spec.allowedTools) || [],
    permissions: (spec && spec.permissions) || [],
    requestsPerMinute: (spec && spec.requestsPerMinute) || 60,
    dailyQuota: (spec && spec.dailyQuota) || 0,
    monthlyQuota: (spec && spec.monthlyQuota) || 0,
    todayCount: 0,
    monthCount: 0,
    requestCount: 0,
    errorCount: 0,
    allowWrite: false,
    prefix: 'preview',
    createdAt: now,
    lastUsedAt: null,
    expiresAt: spec && spec.expiresInDays ? now + spec.expiresInDays * 86400000 : null,
    revokedAt: null,
    lastTool: '',
  };
}
/** 变更端点：按「方法 + 路径形状」分发；命中就返回 body，否则 null。 */
function mutate(method, path, body, search) {
  if (method !== 'POST' && method !== 'PUT' && method !== 'DELETE') return null;

  /* ── 2026-11-24：资源中心写动作（预览里真生效，不是回 null 的死按钮）── */
  if (method === 'POST' && path.endsWith('/resource-locator/refresh-single')) return 'SUCCESS';
  /* 2026-11-28：运行期下线打标。预览站改的是示例来源的 matchEnabled（内存态），
     让「打标→立即不再匹配」的交互可点；明确 persisted=false（重启回 yml）。 */
  if (method === 'POST' && /\/resource-locator\/sources\/[^/]+\/match-enabled$/.test(path)) {
    const sourceId = decodeURIComponent(path.split('/sources/')[1].replace('/match-enabled', ''));
    const enabled = Boolean(body?.enabled);
    const target = (RESOURCE_SOURCES_MOCK?.sources || []).find((s) => s.sourceId === sourceId);
    let declaredInYaml = false;
    if (target) {
      declaredInYaml = Boolean(target.ruleDeclared);
      target.matchEnabled = enabled;
      target.ruleDeclared = true;
    }
    return {
      sourceKey: sourceId,
      matchEnabled: enabled,
      declaredInYaml,
      persisted: false,
      hint: '预览站：仅本页内存生效（真实后端重启回 yml）。',
    };
  }
  /* 2026-11-25（2.0.161）刷新陈旧来源：预览站在示例来源上给出同名回执（不改服务端事实）。
     只挑示例里最旧的两条、环境取规则里的测试域值——绝不冒充触发过生产来源。 */
  if (method === 'POST' && path.endsWith('/resource-locator/refresh-stale')) {
    const cap = Math.max(1, Math.min(Number(body?.maxSources) || 5, 2));
    const picked = (RESOURCE_SOURCES_MOCK?.sources || [])
      .slice()
      .sort((a, b) => String(a.lastSuccessAt || '').localeCompare(String(b.lastSuccessAt || '')))
      .slice(0, cap);
    const testEnv = (source) => {
      const rule = (source.rules || []).find((entry) => entry.field === 'environment');
      const values = Array.isArray(rule?.value) ? rule.value : [rule?.value];
      return values.find((value) => value === 'qa' || value === 'uat' || value === 'dev') || 'qa';
    };
    const rows = picked.map((source) => ({
      sourceKey: source.sourceId,
      environment: testEnv(source),
      productType: null,
      ageSeconds: null,
      neverScanned: false,
      outcome: body?.dryRun ? 'PLANNED' : 'SUCCESS',
    }));
    return {
      windowSeconds: Number(body?.olderThanSeconds) || 1800,
      environments: ['dev', 'qa', 'uat'],
      dryRun: Boolean(body?.dryRun),
      candidates: rows.length,
      selected: rows.length,
      truncated: false,
      refreshed: body?.dryRun ? 0 : rows.length,
      partial: 0,
      failed: 0,
      skippedFresh: Math.max(0, (RESOURCE_SOURCES_MOCK?.sources || []).length - rows.length),
      skippedBackoff: 0,
      rows,
    };
  }
  if (method === 'POST' && path.endsWith('/resource-locator/console-link')) {
    return { url: `https://console.example.com/#/resource/${encodeURIComponent(body?.resourceKey || 'res-001')}` };
  }
  if (method === 'POST' && path.endsWith('/resource-locator/verify')) {
    const resourceKey = body?.resourceKey || 'res-001';
    const detail = resourceDetailMock(resourceKey);
    const total = Array.isArray(detail?.locations) ? detail.locations.length : 1;
    const failed = total > 1 ? 1 : 0;
    return {
      resourceKey,
      status: failed ? 'PARTIAL' : 'SUCCESS',
      successCount: total - failed,
      failedCount: failed,
      timeoutCount: 0,
      errorCode: null,
      verifiedAt: new Date().toISOString(),
    };
  }
  if (method === 'PUT' && path.endsWith('/resource-locator/note')) {
    const resourceKey = search?.get('resourceKey') || body?.resourceKey || '';
    if (!resourceKey) return { __status: 400, code: 'INVALID_REQUEST', message: '预览：缺少 resourceKey' };
    const record = {
      resourceKey,
      ownerName: body?.ownerName ?? null,
      note: body?.note ?? null,
      updatedBy: '演示用户',
      updatedAt: new Date().toISOString(),
    };
    resourceNotes.set(resourceKey, record);
    return record;
  }

  /* ── 连接中心：Redis 探针 / 凭据揭示 / 模板预览 ── */
  const redisProbe = path.match(/\/connections\/([^/]+)\/redis-key\/probe$/);
  if (method === 'POST' && redisProbe) {
    const connectionId = decodeURIComponent(redisProbe[1]);
    const conn = findConnection(connectionId);
    if (!conn) return { connectionId, key: body?.key || '', outcome: 'CONNECTION_NOT_FOUND', type: null, ttlSeconds: null, message: '预览：没有这条连接' };
    if (conn.productType !== 'REDIS') return { connectionId, key: body?.key || '', outcome: 'POLICY_BLOCKED', type: null, ttlSeconds: null, message: '该连接不是 Redis，不能做 key 探针' };
    return { connectionId, key: body?.key || '', outcome: 'FOUND', type: 'string', ttlSeconds: 1800, message: null };
  }
  const connSecret = path.match(/\/connections\/([^/]+)\/secret\/(reveal|copy)$/);
  if (method === 'POST' && connSecret) {
    const conn = findConnection(decodeURIComponent(connSecret[1]));
    if (!conn) return { __status: 404, code: 'CONNECTION_NOT_FOUND', message: '预览：没有这条连接' };
    return previewSecret();
  }
  if (method === 'POST' && path.endsWith('/connections/template-preview')) {
    const connectionId = body?.connectionId || 'conn-001-qa2-rocketmq-csci';
    if (findConnection(connectionId) && body?.snapshotVersion && body.snapshotVersion !== 'snapshot-live-1') {
      // 版本漂移：与后端一致的「拒绝预览 + 原因」，预览站也能演示这条拒因文案
      return { renderable: false, blockReason: '连接快照已变化，请刷新详情后重试', filename: null, content: null, truncated: false };
    }
    return connectionTemplatePreviewMock(connectionId, body?.templateKey);
  }

  /* ── 平台链接：新增 / 编辑 / 删除 / 批量删除 / 凭据暴露 ── */
  if (method === 'POST' && path.endsWith('/platform-links/batch-delete')) {
    const ids = Array.isArray(body?.ids) ? body.ids.map(Number) : [];
    const results = ids.map((id) => {
      const index = platformLinks.findIndex((row) => row.id === id);
      if (index < 0) return { id, success: false, code: 'NOT_FOUND' };
      platformLinks.splice(index, 1);
      return { id, success: true, code: null };
    });
    return { total: ids.length, succeeded: results.filter((r) => r.success).length, failed: results.filter((r) => !r.success).length, results };
  }
  const linkSecret = path.match(/\/platform-links\/(\d+)\/secret\/(reveal|copy)$/);
  if (method === 'POST' && linkSecret) {
    const link = platformLinks.find((row) => row.id === Number(linkSecret[1]));
    if (!link) return { __status: 404, code: 'PLATFORM_LINK_NOT_FOUND', message: '预览：没有这条链接' };
    if (!link.hasSecret) return { __status: 403, code: 'SECRET_NOT_CONFIGURED', message: '预览：该入口没有登记凭据' };
    return previewSecret();
  }
  const linkById = path.match(/\/platform-links\/(\d+)$/);
  if (linkById) {
    const index = platformLinks.findIndex((row) => row.id === Number(linkById[1]));
    if (method === 'DELETE') {
      if (index < 0) return { __status: 404, code: 'PLATFORM_LINK_NOT_FOUND', message: '预览：没有这条链接' };
      platformLinks.splice(index, 1);
      return true;
    }
    if (method === 'PUT') {
      if (index < 0) return { __status: 404, code: 'PLATFORM_LINK_NOT_FOUND', message: '预览：没有这条链接' };
      platformLinks[index] = {
        ...platformLinks[index],
        platformGroup: body?.platformGroup ?? platformLinks[index].platformGroup,
        linkName: body?.linkName ?? platformLinks[index].linkName,
        environment: body?.environment ?? platformLinks[index].environment,
        url: body?.url ?? platformLinks[index].url,
        account: body?.account ?? null,
        hasSecret: body?.password ? true : platformLinks[index].hasSecret,
        remark: body?.remark ?? null,
        sortNo: Number(body?.sortNo ?? platformLinks[index].sortNo),
        updatedBy: '演示用户',
        updatedAt: new Date().toISOString(),
      };
      return platformLinks[index];
    }
  }
  if (method === 'POST' && path.endsWith('/platform-links')) {
    const nextId = Math.max(0, ...platformLinks.map((row) => Number(row.id) || 0)) + 1;
    const row = {
      id: nextId,
      platformGroup: body?.platformGroup || '未分组',
      linkName: body?.linkName || '新入口',
      environment: body?.environment || 'test',
      url: body?.url || '',
      account: body?.account ?? null,
      hasSecret: Boolean(body?.password),
      remark: body?.remark ?? null,
      sortNo: Number(body?.sortNo ?? nextId),
      updatedBy: '演示用户',
      updatedAt: new Date().toISOString(),
    };
    platformLinks.push(row);
    return row;
  }

  /* ── 收藏视图：新增 / 改名 / 删除（此前 DELETE 落空，删完又出现）── */
  const viewById = path.match(/\/saved-views\/(\d+)$/);
  if (viewById) {
    const index = savedViews.findIndex((row) => row.id === Number(viewById[1]));
    if (method === 'DELETE') {
      if (index < 0) return { __status: 404, code: 'SAVED_VIEW_NOT_FOUND', message: '预览：没有这个视图' };
      savedViews.splice(index, 1);
      return true;
    }
    if (method === 'PUT' && index >= 0) {
      savedViews[index] = { ...savedViews[index], ...(body || {}) };
      return savedViews[index];
    }
  }
  if (method === 'POST' && path.endsWith('/saved-views')) {
    const nextId = Math.max(0, ...savedViews.map((row) => Number(row.id) || 0)) + 1;
    // 两域的写形不同（与真实端点同形）：连接域 name 走 query、无 body；资源域
    // name/scope 也走 query，body 是筛选 JSON。此前只读 body，资源域存下的视图
    // 名字恒为「新视图」、scope 恒为 connections——保存成功却永远列不出来。
    // 连接域：筛选走 query string（无 body）。要能「应用视图」就必须把 query 落进
    // filterJson/urlFragment（apply 读的是 urlFragment，真实端点由服务端生成同形片段）。
    const qs = new URLSearchParams(search || '');
    qs.delete('name');
    qs.delete('scope');
    const qsObject = Object.fromEntries(qs);
    const row = {
      id: nextId,
      scope: search?.get('scope') || body?.scope || 'connections',
      name: search?.get('name') || body?.name || '新视图',
      filterJson: body && typeof body === 'object' && !body.filterJson
        ? JSON.stringify(body)
        : (body?.filterJson || JSON.stringify(qsObject)),
      urlFragment: body?.urlFragment
        || (Object.keys(qsObject).length ? `#/connections?${qs.toString()}` : ''),
    };
    savedViews.push(row);
    return row;
  }

  /* ── 最近使用：点了就进榜（此前回 null，榜单永不增长）── */
  const recentHit = path.match(/\/recents\/([^/]+)\/([^/]+)$/);
  if (method === 'POST' && recentHit) {
    const objectType = decodeURIComponent(recentHit[1]);
    const objectKey = decodeURIComponent(recentHit[2]);
    const existing = recentObjects.find((row) => row.objectType === objectType && row.objectKey === objectKey);
    if (existing) {
      existing.lastUsedAt = new Date().toISOString();
      existing.useCount = Number(existing.useCount || 0) + 1;
    } else {
      recentObjects.unshift({ objectType, objectKey, lastUsedAt: new Date().toISOString(), useCount: 1 });
    }
    return true;
  }

  if (method === 'POST' && path.endsWith('/infrastructure/config-center/batch-publish')) {
    const items = Array.isArray(body?.items) ? body.items : [];
    const results = items.map((item) => {
      const environment = CONFIG_NAMESPACES_MOCK.find((ns) => ns.namespaceId === item?.namespaceId)?.environment;
      if (!item?.namespaceId || !item?.dataId || environment === 'prd') {
        return { namespaceId: item?.namespaceId ?? null, group: item?.group ?? null, dataId: item?.dataId ?? null, success: false, errorCode: environment === 'prd' ? 'PRODUCTION_PUBLISH_FORBIDDEN' : 'INVALID_REQUEST' };
      }
      const md5 = fnvMd5(item.content ?? '');
      configOverrides.set(configKeyOf(item.namespaceId, item.group, item.dataId), item.content ?? '');
      configPublishLog.unshift({
        atEpochMs: Date.now(), namespaceId: item.namespaceId, group: item.group ?? null, dataId: item.dataId,
        contentMd5: md5, operator: '演示用户', success: true, reasonCode: null, opType: 'PUBLISH',
      });
      return { namespaceId: item.namespaceId, group: item.group ?? null, dataId: item.dataId, success: true, errorCode: null };
    });
    return { total: results.length, succeeded: results.filter((r) => r.success).length, failed: results.filter((r) => !r.success).length, results };
  }
  if (method === 'POST' && path.endsWith('/infrastructure/config-center/snapshot/sync')) {
    return { synced: 12, skipped: 0, durationMs: 38 };
  }
  if (method === 'POST' && path.endsWith('/infrastructure/platform-links/import')) {
    return { imported: Array.isArray(body?.items) ? body.items.length : 0, skipped: 0 };
  }
  // MCP 浏览器一键在线试调（服务端进程内 4 步只读验证，绝不返回明文）
  if (method === 'POST' && /\/mcp\/keys\/[^/]+\/live-probe$/.test(path)) {
    return {
      ok: true,
      totalMs: 42,
      keyId: 'key-demo-1',
      keyName: 'demo-readonly',
      steps: [
        { name: 'initialize', ok: true, ms: 4, summary: '协议握手成功（2025-06-18）' },
        { name: 'tools/list', ok: true, ms: 6, summary: '当前 Key 可见 8 个 MCP 工具' },
        { name: 'infra_session', ok: true, ms: 10, summary: '身份与权限边界校验通过' },
        { name: 'infra_connections', ok: true, ms: 22, summary: '只读连接样本探查通过（返回 2 条脱敏样本）' },
      ],
      visibleTools: ['infra_session', 'infra_search', 'infra_connections', 'infra_resources', 'infra_configs', 'infra_topology', 'infra_platform_links', 'infra_tasks'],
      scopeSummary: { credentialScope: 'full', allowWrite: false, environments: ['qa', 'uat'], permissionsCount: 3 },
      sampleConnections: [
        { connectionId: 'conn-1', displayName: 'QA Orders DB', productType: 'MYSQL', environment: 'qa', healthState: 'HEALTHY' },
      ],
    };
  }
  // MCP 签发前的口径试算：合成样例 before/after + 字段裁决（面板据此逐字段展示「露/遮 + 原因」）
  if (method === 'POST' && path.endsWith('/mcp/keys/scope-preview')) {
    const allowlist = Array.isArray(body?.fieldAllowlist) ? body.fieldAllowlist : [];
    const visible = (field) => allowlist.length === 0 || allowlist.includes(field);
    return {
      scopeOverrideCount: Array.isArray(body?.scopeOverrides) ? body.scopeOverrides.length : 0,
      connectionBefore: [
        { field: 'host', value: '10.20.1.10' },
        { field: 'port', value: '3306' },
        { field: 'username', value: 'quote_reader' },
        { field: 'password', value: '******' },
      ],
      connectionAfter: [
        { field: 'host', value: '10.20.1.10' },
        { field: 'port', value: '3306' },
        { field: 'username', value: 'quote_reader' },
        { field: 'password', value: visible('password') ? '******' : null },
      ].filter((row) => row.value !== null),
      configBefore: 'spring.datasource.password=******\nserver.port=8080\n',
      configAfter: visible('password') ? 'spring.datasource.password=******\n' : '',
      fieldVerdicts: [
        { field: 'host', visible: true, reason: '地址标识，排障必需' },
        { field: 'port', visible: true, reason: '地址标识，排障必需' },
        { field: 'username', visible: true, reason: '账号名不含机密' },
        { field: 'password', visible: visible('password'), reason: visible('password') ? 'allowlist 显式放行（打码呈现）' : '凭据类字段默认遮蔽' },
      ],
      notes: ['合成样例：非真实连接', '命名空间收窄不适用于资源面'],
    };
  }
  /* ── 服务配置：发布 / 回滚（内容真的变，再读得到新值）── */
  if (method === 'POST' && path.endsWith('/infrastructure/config-center/publish')) {
    const { namespaceId, group, dataId, content } = body || {};
    if (!namespaceId || !dataId || typeof content !== 'string') {
      return { __status: 400, code: 'INVALID_REQUEST', message: '预览：缺少坐标或内容' };
    }
    const environment = CONFIG_NAMESPACES_MOCK.find((ns) => ns.namespaceId === namespaceId)?.environment;
    if (environment === 'prd') {
      // 与宿主默认策略同语义：生产命名空间禁发（预览也能演示这条 403 文案）
      return { __status: 403, code: 'PRODUCTION_PUBLISH_FORBIDDEN', message: '预览：生产命名空间默认禁发' };
    }
    const md5 = fnvMd5(content);
    const createMode = body?.baseMd5 === 'CREATE';
    const groupKey = group ?? '';
    const existing = configEntriesMock(namespaceId).find((row) => row.dataId === dataId && row.group === groupKey);
    if (createMode && existing) {
      // 与真实端点同语义：CREATE 哨兵撞上同名配置 → 409，宁可拒绝也不静默覆盖
      return { __status: 409, code: 'PUBLISH_CONFLICT', message: '预览：同名配置已存在（CREATE 哨兵被拒）' };
    }
    configOverrides.set(configKeyOf(namespaceId, group, dataId), content);
    if (existing) {
      existing.sizeBytes = Buffer.byteLength(content, 'utf8');
    } else if (createMode) {
      // 新建要真出现在列表里：格式按扩展名推断（页面同口径），public 视分组留空
      const format = /\.ya?ml$/i.test(dataId) ? 'YAML'
        : /\.json$/i.test(dataId) ? 'JSON'
          : /\.xml$/i.test(dataId) ? 'XML'
            : /\.properties$/i.test(dataId) ? 'PROPERTIES' : 'TEXT';
      addConfigEntryMock(namespaceId, {
        dataId, group: groupKey, format, publicGroup: groupKey === '', sizeBytes: Buffer.byteLength(content, 'utf8'),
      });
    }
    configPublishLog.unshift({
      atEpochMs: Date.now(), namespaceId, group: group ?? null, dataId, contentMd5: md5,
      operator: '演示用户', success: true, reasonCode: null, opType: createMode ? 'CREATE' : 'PUBLISH',
    });
    return { namespaceId, group, dataId, md5, publishedAtEpochMs: Date.now() };
  }
  if (method === 'POST' && path.endsWith('/infrastructure/config-center/rollback')) {
    const { namespaceId, group, dataId, nid } = body || {};
    if (!namespaceId || !dataId) return { __status: 400, code: 'INVALID_REQUEST', message: '预览：缺少坐标' };
    // 与宿主默认策略同语义：生产命名空间默认禁回滚（预览也演示这条 403 文案）
    if (CONFIG_NAMESPACES_MOCK.find((ns) => ns.namespaceId === namespaceId)?.environment === 'prd') {
      return { __status: 403, code: 'PRODUCTION_ROLLBACK_FORBIDDEN', message: '预览：生产命名空间默认禁止回滚' };
    }
    const content = `# ${dataId} @ ${namespaceId} / ${group ?? ''}\n# 已回滚到历史版本 nid=${nid}\nserver.port=8080\nquote.cache.ttl-seconds=120\n`;
    const md5 = fnvMd5(content);
    configOverrides.set(configKeyOf(namespaceId, group, dataId), content);
    configPublishLog.unshift({
      atEpochMs: Date.now(), namespaceId, group: group ?? null, dataId, contentMd5: md5,
      operator: '演示用户', success: true, reasonCode: null, opType: 'ROLLBACK',
    });
    return { md5 };
  }
  // 2026-11-24：生产导出 OAuth（预览固定 code/token）——让「一次点击」全链在预览可走通，
  // 且主导出端点仍按 token 判 403，门禁能证明流程真的经过授权。
  if (path.endsWith('/connections/dbx-config/authorize')) {
    return { code: 'preview-code', tokenType: 'Bearer', expiresInSeconds: 60 };
  }
  if (path.endsWith('/connections/dbx-config/token')) {
    return { token: 'preview-export-token', tokenType: 'Bearer', expiresInSeconds: 120, audience: 'rest' };
  }
  const keys = keysState();
  const rotate = path.match(/\/mcp\/keys\/([^/]+)\/rotate$/);
  const revoke = path.match(/\/mcp\/keys\/([^/]+)\/revoke$/);
  const update = path.match(/\/mcp\/keys\/([^/]+)$/);
  if (rotate) {
    const index = keys.findIndex((k) => k.id === rotate[1]);
    if (index < 0) return { __status: 404, message: '预览：没有这把 key' };
    keys[index] = { ...keys[index], createdAt: Date.now() };
    return { key: keys[index], secret: fakeSecret() };
  }
  if (revoke) {
    const index = keys.findIndex((k) => k.id === revoke[1]);
    if (index < 0) return { __status: 404, message: '预览：没有这把 key' };
    // 与后端一致：重复撤销是冲突（MCP_KEY_REVOKED / 409），不是又一次成功。
    // 宽容地返回 200 会让「两个标签页同时操作」这种真实场景在预览站里看不出问题。
    if (keys[index].revokedAt) {
      return { __status: 409, code: 'MCP_KEY_REVOKED', message: '预览：这把 key 已经撤销过了' };
    }
    keys[index] = { ...keys[index], revokedAt: Date.now(), enabled: false };
    return { key: keys[index] };
  }
  if (update && !/\/calls/.test(path)) {
    const index = keys.findIndex((k) => k.id === update[1]);
    if (index < 0) return { __status: 404, message: '预览：没有这把 key' };
    keys[index] = { ...keys[index], ...(body || {}) };
    return { key: keys[index] };
  }
  if (/\/mcp\/keys$/.test(path)) {
    const record = fakeKeyRecord(body);
    keys.unshift(record);
    return { key: record, secret: fakeSecret() };
  }
  // 2026-11-21 波10 W-F3：受控删除（对照后端 POST /config-center/delete 契约）——
  // 内存态真删（keys 的 revoke/update 同款「变更端点真改态」模式，否则预览站
  // 「删除成功」但列表不动，教出错误预期）。删不到按 CONFIG_NOT_FOUND / 404 回
  // （「已被他人删除」分支可在预览站演示）。乐观锁/生产开关红线的拒绝分支是宿主
  // 侧策略，预览数据无宿主，不在此模拟（入口置灰已把 public/生产挡在前端）。
  if (path.endsWith('/infrastructure/config-center/delete')) {
    const receipt = deleteConfigEntryMock(body?.namespaceId, body?.group, body?.dataId);
    if (!receipt) {
      return { __status: 404, code: 'CONFIG_NOT_FOUND', message: '预览：没有这份配置（可能已被删除）' };
    }
    return receipt;
  }
  return null;
}

/** API 路由表：按路径尾段匹配（顺序即优先级）。未命中返回 null（页面按可选降级处理）。 */
let currentHeaders = {};
/** 内容检索慢路径的观测计数（/__preview/probe 暴露给 verify-cancel 门禁）。 */
let contentSearchStarted = 0;
let contentSearchCanceled = 0;
/** verify 慢路径计数（2026-11-25）：证明「取消校验」真断连，不只是换文案。 */
let verifyStarted = 0;
let verifyCanceled = 0;
function api(path, search, requestBody) {
  const headers = currentHeaders;
  if (path === '/portal/api/infrastructure/session') {
    /*
     * 2026-11-24：负控开关——FLAT_PREVIEW_DENY_EXPORT_PROD=1 时从会话权限里**去掉**
     * 生产导出权限。权限门控类门禁必须能构造「无权限」这一侧，否则只能验「有按钮」，
     * 验不出「无权限仍显示」（那才是事故）。默认不设 = 行为不变。
     */
    if (process.env.FLAT_PREVIEW_DENY_EXPORT_PROD === '1') {
      return {
        ...SESSION_MOCK,
        permissions: (SESSION_MOCK.permissions || [])
          .filter((perm) => perm !== 'infra:connection:export-production'),
      };
    }
    return SESSION_MOCK;
  }
  // MCP 接入：总览 + 密钥台账 + 审计（页面按需拉 /keys 与 /keys/calls）
  if (path.endsWith('/infrastructure/mcp/overview')) return MCP_OVERVIEW_MOCK;
  if (path.endsWith('/infrastructure/audit/events')) return securityAuditPageMock(new URLSearchParams(search || ''));
  if (path.endsWith('/infrastructure/audit/summary')) return securityAuditSummaryMock();
  if (path.endsWith('/infrastructure/audit/export.csv')) return securityAuditCsvMock(new URLSearchParams(search || ''));
  // 首次使用态（FLAT_PREVIEW_EMPTY_MCP=1）：台账与留档都为空。
  // 这一档专门用来评审「空态有没有给出下一步」——空台账时说「任何请求都会 401」是对的，
  // 但只说到后果、不给动作，用户会卡在「我该点哪」上。
  if (process.env.FLAT_PREVIEW_EMPTY_MCP === '1') {
    if (path.endsWith('/infrastructure/mcp/keys/calls')) {
      return { calls: [], count: 0, retentionDays: 30, source: 'persistent' };
    }
    if (path.endsWith('/infrastructure/mcp/keys')) {
      return { ...MCP_KEYS_MOCK, keys: [] };
    }
  }
  if (path.endsWith('/infrastructure/mcp/keys/calls/export')) {
    // 与后端同口径地应用筛选：否则演示站导出会「无视你眼前的筛选」，教出错误的预期。
    const params = new URLSearchParams(search || '');
    const keyword = (params.get('keyword') || '').trim().toLowerCase();
    const window = params.get('window') || 'all';
    const status = params.get('status') || 'all';
    const minMs = Math.max(0, Number(params.get('minMs') || 0));
    const summaryFormat = (params.get('format') || 'detail') === 'summary';
    const span = { '1h': 3_600_000, '24h': 86_400_000, '7d': 604_800_000 }[window] ?? -1;
    const now = Date.now();
    const rows = (MCP_CALLS_MOCK.calls || []).filter((call) => {
      if (span >= 0 && now - call.at > span) return false;
      if (status === 'ok' && !call.ok) return false;
      if (status === 'fail' && call.ok) return false;
      if (minMs > 0 && Number(call.ms || 0) < minMs) return false;
      if (!keyword) return true;
      return [call.tool, call.method, call.ip, call.remoteIp, call.requestId, call.keyName]
        .some((value) => String(value || '').toLowerCase().includes(keyword));
    });
    const header = 'at,requestId,keyName,keyId,method,tool,ok,ms,transport,ip,remoteIp,ua,http,origin';
    const lines = rows.map((call) => [
      new Date(call.at).toISOString(),
      call.requestId || '',
      call.keyName || '',
      call.keyId || '',
      call.method || '',
      call.tool || '',
      String(Boolean(call.ok)),
      String(call.ms ?? ''),
      call.transport || '',
      call.ip || '',
      call.remoteIp || '',
      call.ua || '',
      call.http || '',
      call.origin || '',
    ].map((cell) => (/[",\n]/.test(cell) ? `"${cell.replace(/"/g, '""')}"` : cell)).join(','));
    if (summaryFormat) {
      // 汇总 CSV：单行表头 + group 列区分两段（与后端 renderSummary 同形，绝不塞前言）
      const agg = (keyOf) => {
        const map = new Map();
        for (const call of rows) {
          const name = keyOf(call);
          const b = map.get(name) || { name, count: 0, failed: 0, totalMs: 0, maxMs: 0 };
          b.count += 1;
          if (!call.ok) b.failed += 1;
          b.totalMs += Number(call.ms || 0);
          b.maxMs = Math.max(b.maxMs, Number(call.ms || 0));
          map.set(name, b);
        }
        return [...map.values()].map((b) => [
          b.name, String(b.count), String(b.failed),
          String(b.count ? Math.round(b.totalMs / b.count) : 0), String(b.maxMs),
        ].join(','));
      };
      // 小时段：name 用 ISO-8601 UTC 整点（与后端 hoursOf 同口径）
      const hourAgg = () => {
        const map = new Map();
        for (const call of rows) {
          const bucketStart = call.at - (call.at % 3_600_000);
          const b = map.get(bucketStart) || { count: 0, failed: 0, totalMs: 0, maxMs: 0 };
          b.count += 1;
          if (!call.ok) b.failed += 1;
          b.totalMs += Number(call.ms || 0);
          b.maxMs = Math.max(b.maxMs, Number(call.ms || 0));
          map.set(bucketStart, b);
        }
        return [...map.entries()]
          .sort((a, b) => a[0] - b[0])
          .map(([hour, b]) => [
            new Date(hour).toISOString().replace(/\.\d{3}Z$/, 'Z'),
            String(b.count), String(b.failed),
            String(b.count ? Math.round(b.totalMs / b.count) : 0), String(b.maxMs),
          ].join(','));
      };
      const body = [
        ...agg((c) => c.keyName || c.keyId || 'unknown').map((row) => 'byKey,' + row),
        ...agg((c) => c.tool || 'unknown').map((row) => 'byTool,' + row),
        ...hourAgg().map((row) => 'byHour,' + row),
      ];
      return {
        __csv: `${'\uFEFF'}group,name,count,failed,avgMs,maxMs\r\n${body.join('\r\n')}${body.length ? '\r\n' : ''}`,
        __rows: body.length,
        __scanned: (MCP_CALLS_MOCK.calls || []).length,
      };
    }
    return {
      __csv: `${'\uFEFF'}${header}\r\n${lines.join('\r\n')}${lines.length ? '\r\n' : ''}`,
      __rows: rows.length,
      __scanned: (MCP_CALLS_MOCK.calls || []).length,
    };
  }
  if (path.endsWith('/infrastructure/config-center/snapshot/status')) {
    return { enabled: true, totalSnapshots: 24, lastSyncedAt: new Date().toISOString(), namespaces: 4 };
  }
  if (path.endsWith('/infrastructure/platform-links/export')) {
    return { exportedAt: new Date().toISOString(), items: platformLinks };
  }
  if (path.endsWith('/infrastructure/mcp/keys/usage-trend')) {
    const params = new URLSearchParams(search || '');
    const days = Math.max(1, Math.min(31, Number(params.get('days') || 7)));
    const keyId = params.get('keyId') || null;
    const now = Date.now();
    const daily = Array.from({ length: days }, (_, idx) => {
      const date = new Date(now - (days - 1 - idx) * 86_400_000).toISOString().slice(0, 10);
      return { date, count: idx === days - 1 ? 6 : (idx % 3) + 1 };
    });
    return {
      days,
      keyId,
      scope: keyId ? 'key' : 'global',
      totalCalls: daily.reduce((s, d) => s + d.count, 0),
      failedCalls: 1,
      daily,
      dailyCounts: Object.fromEntries(daily.map((d) => [d.date, d.count])),
      toolCounts: { infra_connections: 8, infra_configs: 5, infra_topology: 3 },
      recentCalls: [],
      source: 'persistent',
      durable: true,
    };
  }
  if (path.endsWith('/infrastructure/mcp/keys/calls')) {
    // FLAT_PREVIEW_CALLS=2000：按真实上限扩量，用来量渲染耗时与筛选正确性
    // （演示数据只有 4 条，2000 条这条路径从来没有被走过）。
    const base = process.env.FLAT_PREVIEW_CALLS
      ? scaleCalls(MCP_CALLS_MOCK, Number(process.env.FLAT_PREVIEW_CALLS))
      : MCP_CALLS_MOCK;
    // 与真实后端同语义地支持 offset/limit：否则「加载更早」在预览里点了没反应
    const params = new URLSearchParams(search || '');
    const offset = Math.max(0, Number(params.get('offset') || 0));
    const limit = Math.max(1, Number(params.get('limit') || 500));
    // 与真实后端一致地按 keyId 过滤：否则「点汇总下钻」在预览里点了没反应，教出错误预期
    const keyIdFilter = params.get("keyId");
    const keyScoped = keyIdFilter ? base.calls.filter((call) => call.keyId === keyIdFilter) : base.calls;
    // 与后端同口径的展示层筛选（keyword/window/status）：筛选已下推，预览不能自己不做
    const kw = (params.get("keyword") || "").trim().toLowerCase();
    const win = params.get("window") || "all";
    const st = params.get("status") || "all";
    const minMs = Math.max(0, Number(params.get("minMs") || 0));
    const windowSpan = { "1h": 3_600_000, "24h": 86_400_000, "7d": 604_800_000 }[win] ?? -1;
    const nowMs = Date.now();
    const scoped = keyScoped.filter((call) => {
      if (windowSpan >= 0 && nowMs - call.at > windowSpan) return false;
      if (st === "ok" && !call.ok) return false;
      if (st === "fail" && call.ok) return false;
      if (minMs > 0 && Number(call.ms || 0) < minMs) return false;
      if (!kw) return true;
      return [call.tool, call.method, call.ip, call.remoteIp, call.requestId, call.keyName]
        .some((value) => String(value || "").toLowerCase().includes(kw));
    });
    const page = scoped.slice(offset, offset + limit);
    // 与后端同口径的「按 key 汇总」：只统计本次返回的这些行（窗口内）
    const buckets = new Map();
    for (const call of page) {
      const id = call.keyId || "unknown";
      const bucket = buckets.get(id) || { keyId: call.keyId, keyName: call.keyName, count: 0, failed: 0, totalMs: 0, maxMs: 0 };
      bucket.count += 1;
      if (!call.ok) bucket.failed += 1;
      bucket.totalMs += Number(call.ms || 0);
      bucket.maxMs = Math.max(bucket.maxMs, Number(call.ms || 0));
      buckets.set(id, bucket);
    }
    // 与后端同口径的「按工具汇总」：按最大耗时倒序（回答「哪个工具慢」）
    const toolBuckets = new Map();
    for (const call of page) {
      const tool = call.tool || "unknown";
      const bucket = toolBuckets.get(tool) || { tool, method: call.method, count: 0, failed: 0, totalMs: 0, maxMs: 0 };
      bucket.count += 1;
      if (!call.ok) bucket.failed += 1;
      bucket.totalMs += Number(call.ms || 0);
      bucket.maxMs = Math.max(bucket.maxMs, Number(call.ms || 0));
      toolBuckets.set(tool, bucket);
    }
    const byTool = [...toolBuckets.values()]
      .map((b) => ({ tool: b.tool, method: b.method, count: b.count, failed: b.failed, avgMs: b.count ? Math.round(b.totalMs / b.count) : 0, maxMs: b.maxMs }))
      .sort((a, b) => b.maxMs - a.maxMs);
    // 与后端同口径的「按小时汇总」：UTC 整点桶，只含出现过的小时（不补空档）
    const hourBuckets = new Map();
    for (const call of page) {
      const bucketStart = call.at - (call.at % 3_600_000);
      const bucket = hourBuckets.get(bucketStart) || { hour: bucketStart, count: 0, failed: 0, totalMs: 0, maxMs: 0 };
      bucket.count += 1;
      if (!call.ok) bucket.failed += 1;
      bucket.totalMs += Number(call.ms || 0);
      bucket.maxMs = Math.max(bucket.maxMs, Number(call.ms || 0));
      hourBuckets.set(bucketStart, bucket);
    }
    const byHour = [...hourBuckets.values()]
      .sort((a, b) => a.hour - b.hour)
      .map((b) => ({ hour: b.hour, count: b.count, failed: b.failed, avgMs: b.count ? Math.round(b.totalMs / b.count) : 0, maxMs: b.maxMs }));
    const byKey = [...buckets.values()]
      .map((b) => ({ keyId: b.keyId, keyName: b.keyName, count: b.count, failed: b.failed, avgMs: b.count ? Math.round(b.totalMs / b.count) : 0, maxMs: b.maxMs }))
      .sort((a, b) => b.count - a.count);
    return {
      ...base,
      calls: page,
      count: page.length,
      limit,
      offset,
      byKey,
      byTool,
      byHour,
      byKeyScope: "window",
      scanned: keyScoped.length,
      filtered: Boolean(kw) || win !== "all" || st !== "all",
      truncated: offset + page.length < scoped.length,
    };
  }
  if (path.endsWith('/infrastructure/mcp/keys')) return { ...MCP_KEYS_MOCK, keys: keysState().map(normalizeKey) };
  // 服务配置中心：命名空间 / 列表 / 原文（与连接中心是两个入口，前缀不同）
  if (path.endsWith('/infrastructure/config-center/namespaces')) return CONFIG_NAMESPACES_MOCK;
  // 2026-11-23 v3.2：命名空间条数批量端点（一次 HTTP 取代 N 次 pageSize=1）。
  if (path.endsWith('/infrastructure/config-center/namespace-counts')) {
    return Object.fromEntries(CONFIG_NAMESPACES_MOCK.map((ns) => [ns.namespaceId, ns.configCount]));
  }
  // 跨命名空间分组索引（xns 面板与 ⌘K 跳转面板消费；与 demo-backend 同款路由，2026-11-20 补齐）
  if (path.endsWith('/infrastructure/config-center/groups')) return configGroupsMock();
  if (path.endsWith('/infrastructure/config-center/configs')) {
    const ns = search.get('namespaceId') || 'ns-qa-0001';
    // 列表通道的 md5 是回滚/删除乐观锁的依据（页面取 contentEtag ?? entry.md5）。
    // mock 不补这一列，「回滚到此版」在预览里只会得到「无法安全回滚」——能力点了也不成立。
    const records = configEntriesMock(ns).map((row) => ({
      ...row,
      md5: fnvMd5(configOverrides.get(configKeyOf(ns, row.group, row.dataId))
        ?? configContentMock(ns, row.group, row.dataId).content),
    }));
    return { records, total: records.length };
  }
  if (path.endsWith('/infrastructure/config-center/diff')) {
    return configDiffMock(
      search.get('leftNamespaceId') || 'ns-qa-0001',
      search.get('leftDataId') || 'quote-trade-service.properties',
      search.get('rightNamespaceId') || 'ns-uat-0003',
      search.get('rightDataId') || null,
    );
  }
  if (path.endsWith('/infrastructure/config-center/search-content')) {
    // 内容检索（默认快路径；慢路径由 FLAT_PREVIEW_SEARCH_SLOW_MS 在 server 层拦截）
    return {
      keyword: search.get('keyword') || '',
      scannedConfigs: 5,
      matches: [{
        namespaceId: search.get('namespaceId') || 'ns-qa-0001',
        group: search.get('group') || 'DEFAULT_GROUP',
        dataId: 'quote-trade-service.properties',
        lineNumber: 3,
        preview: 'redis.timeout=3000',
        secretLine: false,
      }],
      truncated: false,
      errors: [],
      durationMs: 120,
    };
  }
  if (path.endsWith('/infrastructure/config-center/config')) {
    const namespaceId = search.get('namespaceId') || 'ns-qa-0001';
    const group = search.get('group') || 'DEFAULT_GROUP';
    const dataId = search.get('dataId') || 'quote-trade-service.properties';
    const override = configOverrides.get(configKeyOf(namespaceId, group, dataId));
    const known = configEntriesMock(namespaceId).some((row) => row.dataId === dataId && row.group === (group ?? ''));
    if (!known && override === undefined) {
      // 与真实端点同语义：未知坐标 404。批量导入/蓝本新建的「已存在？新建」判定
      // 都走这一端点——恒返回 200 合成原文会让导入永远被判成「已存在 → 跳过」。
      return { __status: 404, code: 'CONFIG_NOT_FOUND', message: '预览：没有这份配置' };
    }
    const base = configContentMock(namespaceId, group, dataId);
    // 发布/回滚真的改内容：再读必须看到新值，否则「发布成功」在预览里是假的
    return override ? { ...base, content: override, sizeBytes: Buffer.byteLength(override, 'utf8') } : base;
  }
  // 2026-11-20 配置历史（W18/W19 链路的预览面）：合成三条历史（递进时间戳+短 md5），
  // history-content 回当前 mock 原文（预览不等价真实历史，注释写明）。
  if (path.endsWith('/infrastructure/config-center/history')) {
    if (process.env.FLAT_PREVIEW_PANEL_FAIL === 'history') {
      return { __status: 500 };
    }
    const base = Date.UTC(2026, 10, 20, 8, 0, 0);
    return {
      available: true,
      records: [0, 1, 2].map((i) => ({
        nid: 1024 + i,
        lastModifiedAt: String(base - i * 86400000 * 3),
        md5: `d41d8cd98f00b20${i}e9800998ecf8427e`,
      })),
      totalCount: 3,
      totalPages: 1,
    };
  }
  if (path.endsWith('/infrastructure/config-center/history-content')) {
    return configContentMock(
      search.get('namespaceId') || 'ns-qa-0001',
      search.get('group') || 'DEFAULT_GROUP',
      search.get('dataId') || 'quote-trade-service.properties',
    );
  }
  if (path.endsWith('/infrastructure/cloud/availability')) {
    // 诚实空态：预览站没有云 OpenAPI 凭据，不得伪装成「已配置/可用」。
    return {
      aliyun: { testConfigured: false, prodConfigured: false },
      tencent: { testConfigured: false, prodConfigured: false },
      products: {},
    };
  }
  if (path.endsWith('/infrastructure/cloud/resource-detail')) {
    // 实时卡按 available=false + hint 渲染「暂无云坐标」；预览站不编造位点数据。
    // 例外：探针模式 FLAT_PREVIEW_CLOUD_LIVE=1（verify:live-child-table 专用）给一批
    // 合成订阅组——用于验证「每表独立分页/筛选、首列长名软断行」。默认预览仍是诚实空态。
    if (process.env.FLAT_PREVIEW_CLOUD_LIVE === '1') {
      const groupNames = [
        'onshore-broker-quotation-service',
        'onshore-broker-quotation-snapshot',
        'onshore-broker-quotation-history',
        'onshore-broker-quotation-refresh',
        'onshore-broker-quotation-archive',
      ];
      const subscriptions = Array.from({ length: 25 }, (_, i) => ({
        ConsumerGroup: `${groupNames[i % groupNames.length]}-${String(i + 1).padStart(2, '0')}`,
        IsOnline: i % 7 === 6 ? 'false' : 'true',
        ConsumeType: 'PUSH',
        SubString: '*',
        ExpressionType: 'TAG',
        ConsumerLag: String(i * 3),
      }));
      const partitions = Array.from({ length: 12 }, (_, i) => ({
        TopicName: `quote-depth-${String(i).padStart(2, '0')}`,
        Partition: String(i),
        MinOffset: '0',
        MaxOffset: String(1000 + i),
        MessageCount: String(1000 + i),
        LastUpdateTimestamp: '2026-12-01 10:00:00',
      }));
      return {
        available: true,
        // groups 视图读 body.result（pluckArray 只认 GroupList/list 等已知键），
        // topic-detail 读 body.view——同端点两用途。
        result: { GroupList: subscriptions.map((s) => ({ consumerGroupId: s.ConsumerGroup })) },
        view: {
          topicInfo: { TopicId: 'rmq-demo-topic', QueueNum: '16', MessageType: '顺序消息' },
          subscriptions,
          members: [
            { ClientId: 'onshore-consumer@demo', ClientAddr: '10.0.0.8:42920', Language: 'JAVA', Version: '5.0.0' },
          ],
          subscribedTopics: [{ TopicName: 'quote-depth-00', Partition: '8', Offset: '1024' }],
          partitionLag: partitions,
          topicPartitions: partitions,
        },
      };
    }
    return { available: false, hint: '预览站无云坐标（mock）' };
  }
  if (path.endsWith('/infrastructure/connections/suggest-facets')) return CONNECTION_SUGGEST_FACETS;
  if (path.endsWith('/infrastructure/connections/refresh')) return freshSnapshot(CONNECTION_MOCK);
  if (path.endsWith('/infrastructure/connections/dbx-config/authorization')) {
    // 与后端 GET /dbx-config/authorization 同形；预览按「已具备全部条件」演示 OAuth 全链
    return {
      allowed: true,
      reason: 'OK',
      productionExport: {
        enabled: true, permission: 'infra:connection:export-production', permissionGranted: true,
        ipAllowed: true, allowedCidrCount: 1, requireSignature: false, trustedKeyCount: 0,
        ticketTtlSeconds: 120, allowMcpProductionExport: false,
      },
    };
  }
  if (path.endsWith('/infrastructure/connections/dbx-config')) {
    // 2026-11-24 DBX 一键导入配置：形状与服务端 `InfrastructureDbxConfigExporter` 一致
    // （format/connections/skipped；生产=read_only+is_production+徽标；密码恒空）。
    // 生产行授权：scope=all 需 OAuth token（预览固定值）；non-production 随时可用。
    const scope = search.get('scope') === 'non-production' ? 'non-production' : 'all';
    const exportToken = headers['x-infra-export-token'];
    if (scope === 'all' && exportToken !== 'preview-export-token') {
      return {
        __status: 403,
        __envelope: {
          code: 403,
          message: '生产导出需要授权：超级管理员权限 + 允许网段 + OAuth 票据或机器 RSA 签名',
          data: {
            code: 'EXPORT_TICKET_REQUIRED',
            requirements: {
              enabled: true, permission: 'infra:connection:export-production',
              permissionGranted: true, ipAllowed: true, allowedCidrCount: 1,
              requireSignature: false, trustedKeyCount: 0, ticketTtlSeconds: 120,
              allowMcpProductionExport: false,
            },
          },
        },
      };
    }
    const connectionEnvelope = { format: 'dbx-config', generatedAt: new Date().toISOString() };
    const allConnections = [
        {
          id: 'infra-dbx-demo-prod', name: '[PROD/TEST] demo-mysql', db_type: 'mysql',
          host: '10.0.0.1', port: 3306, username: 'demo', database: 'demo',
          password: '', save_password: false, read_only: true, is_production: true,
          production_badge_scope: 'connection', note: '预览数据（不含密码）',
        },
        {
          id: 'infra-dbx-demo-test', name: '[TEST] demo-redis', db_type: 'redis',
          host: '10.0.0.2', port: 6379, username: '', password: '', save_password: false,
          note: '预览数据（不含密码）',
        },
        // 2026-11-25：补「未标环境」样本——真实导出器对未标环境按只读兜底但不冒充生产
        // （read_only 出现、is_production / production_badge_scope 不出现）。
        // 此前 mock 只有生产与测试两行，这条规则在交互层从未被断言过。
        {
          id: 'infra-dbx-demo-unlabeled', name: '[未标环境] demo-kafka', db_type: 'mq',
          host: '10.0.0.3', port: 9092, username: '', password: '', save_password: false,
          read_only: true, note: '未标环境按只读兜底（预览数据，不含密码）',
        },
    ];
    const skipped = [
      { name: 'demo-rabbit', reason: 'RabbitMQ 控制台需要管理 API 端口（如 15672），连接目录未登记该坐标' },
    ];
    // 2026-11-25 保真修正：真实控制器只导出 `isTestEnvironment` 的行，**未标环境不算测试域**
    // （会被计入 omittedProduction 而不导出）。此前用 `!is_production` 过滤会把未标环境
    // 当成测试域导出，与产品行为不一致。
    const UNLABELED_ID = 'infra-dbx-demo-unlabeled';
    const isTestRow = (row) => !row.is_production && row.id !== UNLABELED_ID;
    const omittedCount = allConnections.filter((row) => !isTestRow(row)).length;
    const exportConnections = scope === 'non-production'
      ? allConnections.filter(isTestRow)
      : allConnections;
    const payload = {
      ...connectionEnvelope,
      connections: exportConnections,
      skipped,
      scope,
      omittedProduction: scope === 'non-production' ? omittedCount : 0,
      ...(scope === 'non-production'
        ? { note: `本次导出仅含测试域连接：另有 ${omittedCount} 条生产/未标环境连接未导出` }
        : {}),
    };
    return { __file: JSON.stringify(payload, null, 2), __filename: 'dbx-connections.json' };
  }
  if (path.endsWith('/infrastructure/connections/instances')) {
    // 实例视图（2026-11-25）：与后端 Grouper 同口径——(productType, instanceId) 去重；
    // 没有 instanceId 的行各自成组并标 unassigned（绝不折进假实例）。
    const rows = CONNECTION_MOCK.records || [];
    const q = requestBody && typeof requestBody === 'object' ? requestBody : {};
    const arr = (value) => (Array.isArray(value) ? value : []);
    const kw = String(q.keyword ?? search.get('keyword') ?? '').trim().toLowerCase();
    const products = arr(q.productTypes);
    const envs = arr(q.environments);
    const groups = new Map();
    for (const row of rows) {
      if (products.length && !products.includes(row.productType)) continue;
      if (envs.length && !envs.includes(row.environment)) continue;
      const iid = String(row.instanceId ?? '').trim();
      const key = iid ? `${row.productType ?? ''} ${iid}` : ` row ${row.connectionId}`;
      if (!groups.has(key)) {
        groups.set(key, {
          instanceKey: key,
          instanceId: iid || null,
          productType: row.productType ?? null,
          instanceName: iid ? (row.instanceName || iid) : `${row.displayName || '未命名连接'}（未标注实例）`,
          endpointSummary: row.endpointSummary ?? null,
          environments: [],
          connectionCount: 0,
          healthyCount: 0,
          unassigned: !iid,
          records: [],
        });
      }
      const g = groups.get(key);
      if (row.environment && !g.environments.includes(row.environment)) g.environments.push(row.environment);
      if (!g.endpointSummary && row.endpointSummary) g.endpointSummary = row.endpointSummary;
      if (row.healthState === 'HEALTHY') g.healthyCount += 1;
      g.connectionCount += 1;
      g.records.push(row);
    }
    let list = [...groups.values()].sort((a, b) => {
      if (a.unassigned !== b.unassigned) return a.unassigned ? 1 : -1;
      return String(a.productType || '').localeCompare(String(b.productType || ''))
        || String(a.instanceName).localeCompare(String(b.instanceName));
    });
    if (kw) {
      list = list.filter((g) => [g.instanceId, g.instanceName, g.productType, g.endpointSummary]
        .concat(g.records.flatMap((r) => [r.displayName, r.dataId, r.namespace, r.group, r.connectionId, r.endpointSummary]))
        .some((value) => String(value == null ? '' : value).toLowerCase().includes(kw)));
    }
    const pageNum = Math.max(1, Number(q.pageNum ?? search.get('pageNum') ?? 1) || 1);
    const pageSize = Math.max(1, Math.min(100, Number(q.pageSize ?? search.get('pageSize') ?? 20) || 20));
    const totalConnections = list.reduce((n, g) => n + g.connectionCount, 0);
    const pageRows = list.slice((pageNum - 1) * pageSize, pageNum * pageSize);
    return {
      instances: pageRows,
      total: list.length,
      totalConnections,
      snapshotVersion: CONNECTION_MOCK.snapshotVersion || 'mock',
      fromCache: true,
      cacheExpiresAt: CONNECTION_MOCK.cacheExpiresAt || null,
      warnings: [],
      sourceStatuses: CONNECTION_MOCK.sourceStatuses || [],
    };
  }
  if (path.endsWith('/infrastructure/connections')) {
    // 连接检索走 **POST + body**（只在 URL 上找 keyword 会永远返回全量，2026-11-19 踩过）。
    // 这里的筛选字段与 `InfrastructureConnectionQuery` 一一对应；记录上没有该字段时**跳过**
    // （硬筛会得到 0 行，看起来像"没数据"，比不筛更糟）。
    const payload = requestBody && typeof requestBody === 'object' ? requestBody : {};
    let hit = CONNECTION_MOCK.records || [];

    const asArray = (value) => (Array.isArray(value) ? value : []);
    const hasField = (field) => hit.some((row) => row[field] !== undefined && row[field] !== null);
    // 入参名 → 记录字段名
    const FIELD_OF = {
      regions: 'regionId',
      instances: 'instanceId',
      namespaces: 'namespace',
      groups: 'group',
      categories: 'category',
      productTypes: 'productType',
      environments: 'environment',
      providerTypes: 'providerType',
      architectureTypes: 'architectureType',
      accessModes: 'accessMode',
      parseStatuses: 'parseStatus',
      connectivityStatuses: 'connectivityStatus',
      credentialStatuses: 'credentialStatus',
      healthStates: 'healthState',
    };
    for (const [param, field] of Object.entries(FIELD_OF)) {
      const wanted = asArray(payload[param]).length ? asArray(payload[param]) : asArray(search.get(param)?.split(','));
      if (!wanted.length) continue;
      if (!hasField(field)) continue; // 记录没有这个维度：跳过（见上方注释）
      hit = hit.filter((row) => wanted.includes(row[field]));
    }
    const keyword = String(payload.keyword ?? search.get('keyword') ?? '').trim().toLowerCase();
    if (keyword) {
      hit = hit.filter((row) => Object.values(row)
        .some((value) => String(value == null ? '' : value).toLowerCase().includes(keyword)));
    }
    // total 与 records 必须自洽：mock 原来写死 total=22 而 records 只有 12 条，
    // 页面据此显示「共 22 条」，看的人没法判断是分页还是数据对不上。
    return freshSnapshot({ ...CONNECTION_MOCK, records: hit, total: hit.length });
  }
  if (path.endsWith('/infrastructure/resource-locator/options')) return RESOURCE_OPTIONS_MOCK;
  if (path.endsWith('/infrastructure/resource-locator/search')) {
    // 检索走 **POST + body**。这个分支要**逐字段**跟上 `InfrastructureResourceQuery`——
    // 2026-11-19 一天里栽了三次：先是只读 URL 参数、再是忽略 body 里的 keyword、
    // 再是忽略数组型筛选（芯片点了表格不动）。每次都是「替身不忠实，看着像产品坏了」。
    // 支持面写在下方注释表里；守卫（tests/mockQueryCoverage.test.ts）拿它跟 TS 接口对账。
    //
    //   已支持：keyword / productTypes / resourceTypes / environments / structureStatuses
    //          / locationHealth / parentPath / sourceIds / sortBy / sortOrder / pageNum / pageSize
    //   有意忽略：matchMode（示例数据不需要模糊/前缀区分；面板默认 contains）
    const payload = requestBody && typeof requestBody === 'object' ? requestBody : {};
    const asArray = (value) => (Array.isArray(value) ? value : []);
    let hit = RESOURCE_SEARCH_MOCK.records || [];

    // 精确匹配型（数组）
    for (const [param, field] of [
      ['productTypes', 'productType'],
      ['resourceTypes', 'resourceType'],
      ['structureStatuses', 'structureStatus'],
      ['sourceIds', 'sourceId'],
    ]) {
      const wanted = asArray(payload[param]);
      if (wanted.length) hit = hit.filter((row) => wanted.includes(row[field]));
    }
    // environments 是记录上的数组字段：任一命中即算命中
    const envs = asArray(payload.environments);
    if (envs.length) {
      hit = hit.filter((row) => asArray(row.environments).some((env) => envs.includes(env)));
    }
    // locationHealth（2026-11-21 波9 W-F6）：组内任一位置健康命中即入选。搜索行没有
    // 位置级健康列，用与 resourceDetailMock 同一条确定性规则合成（uat 位置=DEGRADED，
    // 其余=HEALTHY）——详情侧与列表侧同一真相，预览站上筛选行为可验。
    const healthWanted = asArray(payload.locationHealth);
    if (healthWanted.length) {
      const healthOf = (env) => (env === 'uat' ? 'DEGRADED' : 'HEALTHY');
      hit = hit.filter((row) => asArray(row.environments).some((env) => healthWanted.includes(healthOf(env))));
    }
    // parentPath：库包含表——前缀匹配
    const parentPath = typeof payload.parentPath === 'string' ? payload.parentPath.trim() : '';
    if (parentPath) {
      hit = hit.filter((row) => asArray(row.parentPaths).some((path) => String(path).startsWith(parentPath)));
    }
    // keyword：任一行任一字段包含即命中
    const kw = String(payload.keyword ?? '').trim().toLowerCase();
    if (kw) {
      hit = hit.filter((row) => Object.values(row)
        .some((value) => String(value == null ? '' : value).toLowerCase().includes(kw)));
    }
    // 排序：与服务端白名单对齐，未知键忽略
    const SORTABLE = new Set(['instanceCount', 'lastSeenAt', 'resourceName']);
    const sortBy = SORTABLE.has(payload.sortBy) ? payload.sortBy : null;
    if (sortBy) {
      const dir = payload.sortOrder === 'asc' ? 1 : -1;
      hit = hit.slice().sort((a, b) => {
        if (a[sortBy] === b[sortBy]) return 0;
        return (a[sortBy] > b[sortBy] ? 1 : -1) * dir;
      });
    }
    // 分页：total = 命中总数，records 只给这一页（与后端 2.0.0 契约一致）
    const total = hit.length;
    const pageSize = Number(payload.pageSize ?? 100) || 100;
    const pageNum = Math.max(1, Number(payload.pageNum ?? 1) || 1);
    return {
      ...RESOURCE_SEARCH_MOCK,
      records: hit.slice((pageNum - 1) * pageSize, pageNum * pageSize),
      total,
    };
  }
  if (path.endsWith('/infrastructure/events/stream')) {
    return {
      __sse: 'event: snapshot\ndata: ' + JSON.stringify({
        demo: true,
        timestampEpochMs: Date.now(),
        connections: { available: true },
        resources: { scanRunning: false, catalogStatsCached: true },
      }) + '\n\n',
    };
  }
  if (path.endsWith('/infrastructure/resource-locator/catalog-stats')) return RESOURCE_CATALOG_STATS_MOCK;
  if (path.endsWith('/infrastructure/resource-locator/sources')) return RESOURCE_SOURCES_MOCK;
  if (path.endsWith('/infrastructure/resource-locator/suggest')) return [];
  // 单段聚合端点必须先于通用详情正则：旧实现把它们当 resourceKey 吞掉，
  // 矩阵/审计/备注拿到的是「详情对象」，页面渲染出一片空/undefined。
  if (path.endsWith('/resource-locator/instance-type-matrix')) {
    const cells = [
      { instanceId: 'inst-qa-mysql', instanceName: 'qa-mysql-01', resourceType: 'TABLE', count: 2 },
      { instanceId: 'inst-qa-mysql', instanceName: 'qa-mysql-01', resourceType: 'DATABASE', count: 1 },
      { instanceId: 'inst-prd-es', instanceName: 'prd-es-cluster', resourceType: 'INDEX', count: 2 },
      { instanceId: 'inst-qa-mq', instanceName: 'qa-rocketmq-broker', resourceType: 'TOPIC', count: 2 },
      { instanceId: 'inst-qa-mq', instanceName: 'qa-rocketmq-broker', resourceType: 'CONSUMER_GROUP', count: 1 },
      { instanceId: 'inst-prd-redis', instanceName: 'prd-redis-session', resourceType: 'INSTANCE', count: 1 },
    ];
    return { cells, instanceCount: 4, typeCount: 5, generatedAtEpochMs: Date.now() };
  }
  if (path.endsWith('/resource-locator/adoption-audit')) {
    return {
      adoptedGroups: [
        {
          logicalKey: 'quote_trade_order',
          displayName: 'quote_trade_order',
          sources: [
            { sourceKey: 'a'.repeat(64), providerType: 'ALIYUN', environment: 'prd', memberCount: 2, lastSeenAtEpochMs: Date.now() - 3600_000 },
            { sourceKey: 'b'.repeat(64), providerType: 'NACOS', environment: 'qa', memberCount: 1, lastSeenAtEpochMs: Date.now() - 7200_000 },
          ],
        },
        {
          logicalKey: 'quote_csci_notify',
          displayName: 'quote_csci_notify',
          sources: [
            { sourceKey: 'c'.repeat(64), providerType: 'SELF_HOSTED', environment: 'qa', memberCount: 2, lastSeenAtEpochMs: Date.now() - 5400_000 },
          ],
        },
      ],
      orphanSuspects: [
        { sourceKey: 'd'.repeat(64), providerType: 'SELF_HOSTED', scanStatus: 'SUCCESS', activeResources: 2, lastScanAtEpochMs: Date.now() - 1800_000 },
      ],
      truncated: false,
      generatedAtEpochMs: Date.now(),
    };
  }
  if (path.endsWith('/resource-locator/note')) {
    const resourceKey = search.get('resourceKey') || '';
    return resourceNotes.get(resourceKey)
      ?? { resourceKey, ownerName: null, note: null, updatedBy: null, updatedAt: null };
  }
  // 资源详情：路径尾段即 resourceKey（抽屉点开才请求；响应与点击项一致）
  const meta = path.match(/\/infrastructure\/resource-locator\/([^/]+)\/table-metadata$/);
  if (meta) return tableMetadataMock(decodeURIComponent(meta[1]));
  const detail = path.match(/\/infrastructure\/resource-locator\/([^/]+)$/);
  if (detail) {
    const resourceKey = decodeURIComponent(detail[1]);
    const row = resourceDetailMock(resourceKey);
    const note = resourceNotes.get(resourceKey);
    return note ? { ...row, ownerName: note.ownerName, note: note.note } : row;
  }
  if (path.endsWith('/infrastructure/platform-links')) return platformLinks;
  if (path.endsWith('/infrastructure/recents')) return recentObjects;
  if (path.endsWith('/infrastructure/saved-views')) {
    const scope = search.get('scope');
    return scope ? savedViews.filter((row) => row.scope === scope) : savedViews;
  }
  if (path.endsWith('/infrastructure/search')) return UNIFIED_SEARCH_MOCK;

  // ── 2026-11-24 能力补全：连接反查 / 验证历史 / 资源定义与面板 / 配置审计面 ──
  const relatedResources = path.match(/\/connections\/([^/]+)\/related-resources$/);
  if (relatedResources) return connectionRelatedResourcesMock(decodeURIComponent(relatedResources[1]));
  const relatedConfigs = path.match(/\/connections\/([^/]+)\/related-configs$/);
  if (relatedConfigs) return connectionRelatedConfigsMock(decodeURIComponent(relatedConfigs[1]));
  if (/\/connections\/[^/]+\/verification-history$/.test(path)) return connectionVerificationHistoryMock();

  // 两段式能力端点（定义 / 实时面板）
  const panels = path.match(/\/resource-locator\/([^/]+)\/detail-panels$/);
  if (panels) return resourcePanelsMock(decodeURIComponent(panels[1]));
  const definitionKinds = { 'index-mapping': 'INDEX_MAPPING', 'topic-config': 'TOPIC_CONFIG', 'consumer-group-detail': 'CONSUMER_GROUP_DETAIL' };
  for (const [suffix, kind] of Object.entries(definitionKinds)) {
    const hit = path.match(new RegExp(`/resource-locator/([^/]+)/${suffix}$`));
    if (hit) return resourceDefinitionMock(decodeURIComponent(hit[1]), kind);
  }

  // 服务配置审计面：发布流水 / 历史对比 / 监听者 / 引用反查
  if (path.endsWith('/config-center/publish-audit')) {
    const namespaceId = search.get('namespaceId') || undefined;
    const dataId = search.get('dataId') || undefined;
    const seeded = [
      { atEpochMs: Date.now() - 86400_000, namespaceId: 'ns-qa-0001', group: 'DEFAULT_GROUP', dataId: 'quote-trade-service.properties', contentMd5: 'd41d8cd98f00b20e9800998ecf8427e', operator: '演示用户', success: true, reasonCode: null, opType: 'PUBLISH' },
      { atEpochMs: Date.now() - 43200_000, namespaceId: 'ns-qa-0001', group: 'ORDER_GROUP', dataId: 'quote-gateway.properties', contentMd5: null, operator: '演示用户', success: false, reasonCode: 'PUBLISH_CONFLICT', opType: 'PUBLISH' },
    ];
    const rows = [...configPublishLog, ...seeded].filter((row) => (!namespaceId || row.namespaceId === namespaceId) && (!dataId || row.dataId === dataId));
    return { available: true, records: rows, totalCount: rows.length };
  }
  if (path.endsWith('/config-center/diff-history')) {
    return {
      fromNid: search.get('fromNid') || '1025',
      toNid: search.get('toNid') || '1024',
      fromMd5: 'd41d8cd98f00b20e9800998ecf8427e',
      toMd5: 'c4ca4238a0b923820dcc509a6f75849b',
      fromSizeBytes: 210,
      toSizeBytes: 226,
      addedLines: 1,
      removedLines: 0,
      changedLines: 1,
      identical: false,
      truncated: false,
      masked: true,
      honestNote: '内容已脱敏：凭据类字段以 ****** 呈现',
      lines: [
        { kind: 'SAME', leftNumber: 1, rightNumber: 1, left: 'server.port=8080', right: 'server.port=8080' },
        { kind: 'CHANGED', leftNumber: 2, rightNumber: 2, left: 'quote.cache.ttl-seconds=300', right: 'quote.cache.ttl-seconds=120' },
        { kind: 'ADDED', leftNumber: null, rightNumber: 3, left: null, right: 'quote.risk.enabled=true' },
      ],
    };
  }
  if (path.endsWith('/config-center/listeners')) {
    if (process.env.FLAT_PREVIEW_PANEL_FAIL === 'listeners') {
      return { __status: 500 };
    }
    return {
      available: true,
      namespaceId: search.get('namespaceId') || 'ns-qa-0001',
      group: search.get('group') || 'DEFAULT_GROUP',
      dataId: search.get('dataId') || 'quote-trade-service.properties',
      listeners: [
        { ip: '10.20.1.11', appName: 'quote-trade-service', agent: 'nacos-client/2.2.3', md5: 'd41d8cd98f00b20e9800998ecf8427e', status: 'UP' },
        { ip: '10.20.1.12', appName: 'quote-trade-service', agent: 'nacos-client/2.2.3', md5: 'c4ca4238a0b923820dcc509a6f75849b', status: 'STALE' },
        { ip: '10.20.1.13', appName: 'quote-gateway', agent: 'nacos-client/2.2.1', md5: null, status: null },
      ],
    };
  }
  if (path.endsWith('/config-center/referencing-resources')) {
    return {
      accessible: true,
      truncated: false,
      resources: [
        { resourceKey: 'res-001', resourceName: 'quote_trade_order', resourceType: 'DATABASE', environment: 'qa', productType: 'MYSQL', logicalFamilyKey: null, locationHealth: 'HEALTHY' },
        { resourceKey: 'res-005', resourceName: 'quote_csci_notify', resourceType: 'TOPIC', environment: 'qa', productType: 'KAFKA', logicalFamilyKey: null, locationHealth: 'DEGRADED' },
      ],
    };
  }
  return null;
}

const server = http.createServer(async (req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  // 门禁观测探针（非 API 面）：内容检索 / 资源校验慢路径的发起与断连计数
  if (path === '/__preview/probe') {
    return json(res, { code: 200, data: { contentSearchStarted, contentSearchCanceled, verifyStarted, verifyCanceled } });
  }
  // 2026-12-01：控制台拆到 /portal/infra 后 API 前缀同步；预览站同时接受
  // 旧前缀（/portal/api，历史门禁脚本）与新前缀（/portal/infra/api，当前构建）。
  /* 2026-12-01：构建产物用裸前缀（/infrastructure/**，vite proxy 在 dev 才生效），
     预览站要一并接住——否则 session/列表全部落到 SPA fallback（200 + HTML），
     页面按「无权限/空数据」渲染，截图会把它误读成产品缺陷。 */
  if (path.startsWith('/portal/api/') || path.startsWith('/portal/infra/api/') || path.startsWith('/api/') || path.startsWith('/infrastructure/')) {
    const apiPath = path.startsWith('/infrastructure/')
      ? `/portal/api${path}`
      : path.startsWith('/api/')
        ? `/portal${path}`
        : path.replace(/^\/portal\/infra\/api\//, '/portal/api/');
    // 失败态预览（FLAT_PREVIEW_FAIL=1）：让四页的加载失败面能被截图评审，
    // 而不是只在生产事故里第一次看见它。
    if (process.env.FLAT_PREVIEW_FAIL === '1') {
      res.writeHead(500, { 'content-type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({ code: 500, message: '预览失败态：合成错误' }));
      return;
    }
    // 只让留档端点失败：用来评审审计面的三种失败态（403 无权限 / 404 未启用 / 500 真失败）
    const callsStatus = Number(process.env.FLAT_PREVIEW_CALLS_STATUS || 0);
    if (callsStatus && path.endsWith('/infrastructure/mcp/keys/calls')) {
      res.writeHead(callsStatus, { 'content-type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({
        code: callsStatus,
        message: callsStatus === 403 ? '预览：无 infra:mcp:overview 权限'
          : callsStatus === 404 ? '预览：MCP 未启用' : '预览：留档读取失败',
      }));
      return undefined;
    }
    const search = new URL(req.url, 'http://x').searchParams;
    // 变更端点优先：POST/PUT 打到台账时真的改内存态（否则预览站「撤销成功」但数据不变）
    let requestBody = null;
    if (req.method === 'POST' || req.method === 'PUT') {
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      const raw = Buffer.concat(chunks).toString('utf8');
      if (raw) { try { requestBody = JSON.parse(raw); } catch { requestBody = null; } }
    }
    const mutated = mutate(req.method, path, requestBody, search);
    // 2026-11-25：verify 慢路径必须排在 mutate 之前——verify 是 POST，mutate 会直接
    // 返回结果并 return，放在后面的慢分支永远走不到（实测 started 恒 0 的根因）。
    const slowVerifyMs = Math.max(0, Number(process.env.FLAT_PREVIEW_VERIFY_SLOW_MS || 0));
    if (slowVerifyMs > 0 && path.endsWith('/resource-locator/verify')) {
      verifyStarted += 1;
      let verifyAborted = false;
      res.on('close', () => {
        if (!res.writableEnded) {
          verifyAborted = true;
          verifyCanceled += 1;
        }
      });
      await new Promise((resolve) => setTimeout(resolve, slowVerifyMs));
      if (verifyAborted) return undefined;
      return json(res, {
        code: 200,
        data: {
          resourceKey: requestBody?.resourceKey || 'res-001',
          status: 'SUCCESS', successCount: 1, failedCount: 0, timeoutCount: 0,
          errorCode: null, verifiedAt: new Date().toISOString(),
        },
      });
    }
    if (mutated) {
      if (mutated.__status) {
        res.writeHead(mutated.__status, { 'content-type': 'application/json; charset=utf-8' });
        res.end(JSON.stringify({ code: mutated.code ?? mutated.__status, message: mutated.message }));
        return undefined;
      }
      return json(res, { code: 200, data: mutated });
    }
    currentHeaders = req.headers || {};
    /*
     * 陈旧响应竞态的可测量化（2026-11-24）：FLAT_PREVIEW_CALLS_SLOW_KEY=<keyId> 时，
     * 只让**该 key 的** /keys/calls 变慢（默认 1200ms）。用于真门禁复现
     * 「先点 A（慢）再点 B（快）→ 晚到的 A 覆盖 B」这类串号缺陷；默认不设 = 零延迟。
     */
    const slowKey = process.env.FLAT_PREVIEW_CALLS_SLOW_KEY;
    if (slowKey && path.endsWith('/infrastructure/mcp/keys/calls')
        && search.get('keyId') === slowKey) {
      const slowMs = Math.max(0, Number(process.env.FLAT_PREVIEW_CALLS_SLOW_MS || 1200));
      await new Promise((resolve) => setTimeout(resolve, slowMs));
    }
    /*
     * 内容检索取消的可测量化（2026-11-24）：FLAT_PREVIEW_SEARCH_SLOW_MS>0 时该端点
     * 延迟返回；期间客户端断连（「取消检索」按钮）记一次 canceled。verify-cancel
     * 靠这两个数证明「连接真的断了」，而不是只把文案换成「已取消」。
     */
    const slowSearchMs = Math.max(0, Number(process.env.FLAT_PREVIEW_SEARCH_SLOW_MS || 0));
    if (slowSearchMs > 0 && path.endsWith('/infrastructure/config-center/search-content')) {
      contentSearchStarted += 1;
      let aborted = false;
      res.on('close', () => {
        if (!res.writableEnded) {
          aborted = true;
          contentSearchCanceled += 1;
        }
      });
      await new Promise((resolve) => setTimeout(resolve, slowSearchMs));
      if (aborted) return undefined;
      return json(res, {
        code: 200,
        data: {
          keyword: search.get('keyword') || '',
          scannedConfigs: 5,
          matches: [],
          truncated: false,
          errors: [],
          durationMs: slowSearchMs,
        },
      });
    }
    const body = api(apiPath, search, requestBody);
    // 2026-11-24：授权拒绝等需要真状态码（axios 只对 4xx 走 catch）——返回
    // { __status, __envelope } 即按该状态码发信封；与后端 Result 形状一致。
    if (body && body.__status) {
      // 与后端 Result 同形：{code,message,data:{errorCode}}——前端 ApiError 只从
      // data.errorCode 取 domainCode；缺这一层时「不存在(404)」会被当成「不可达」。
      const envelope = body.__envelope ?? {
        code: body.__status,
        message: body.message ?? '请求失败',
        ...(typeof body.code === 'string' ? { data: { errorCode: body.code } } : {}),
      };
      res.writeHead(body.__status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
      res.end(JSON.stringify(envelope));
      return undefined;
    }
    // 2026-11-24：任意「裸文件」响应（如 DBX 配置导出）——与真端点同形：不包 data 信封，
    // 带 attachment 文件名。返回 { __file, __filename } 即走此分支。
    if (body && body.__file) {
      res.writeHead(200, {
        'content-type': 'application/json; charset=utf-8',
        'content-disposition': `attachment; filename="${body.__filename || 'download.json'}"`,
        'cache-control': 'no-store',
      });
      res.end(body.__file);
      return undefined;
    }
    // CSV 导出走原文（不是 JSON 包一层）：与后端端点同形，前端拿到的就是文件内容
    if (body && body.__csv) {
      res.writeHead(200, {
        'content-type': 'text/csv; charset=utf-8',
        'content-disposition': 'attachment; filename="mcp-calls-preview.csv"',
        // 与后端同形：导出文件的契约版本
        'x-mcp-export-schema': '1',
        'x-mcp-export-rows': String(body.__rows ?? (MCP_CALLS_MOCK.calls || []).length),
        'x-mcp-export-scanned': String(body.__scanned ?? (MCP_CALLS_MOCK.calls || []).length),
        // 与后端同口径：任一筛选参数非空即 filtered=true（漏了 minMs 会让「筛过」这条信息丢失）
        'x-mcp-export-filtered': String(Boolean(
          (search.get('keyword') || '').trim()
          || (search.get('window') && search.get('window') !== 'all')
          || (search.get('status') && search.get('status') !== 'all')
          || Number(search.get('minMs') || 0) > 0,
        )),
        'cache-control': 'no-store',
      });
      res.end(body.__csv);
      return undefined;
    }
    if (body && body.__sse) {
      res.writeHead(200, {
        'content-type': 'text/event-stream; charset=utf-8',
        'cache-control': 'no-store, no-cache',
      });
      res.end(body.__sse);
      return undefined;
    }
    return body === null ? json(res, { code: 200, data: null }) : json(res, { code: 200, data: body });
  }
  const abs = normalize(join(ROOT, path === '/' ? '/index.html' : path));
  if (!abs.startsWith(normalize(ROOT))) {
    res.writeHead(403); return res.end();
  }
  try {
    const buf = await readFile(abs);
    res.writeHead(200, { 'content-type': MIME[extname(abs)] || 'application/octet-stream' });
    res.end(buf);
  } catch {
    try {
      const buf = await readFile(join(ROOT, 'index.html'));
      res.writeHead(200, { 'content-type': 'text/html; charset=utf-8' });
      res.end(buf);
    } catch {
      res.writeHead(404); res.end();
    }
  }
});

// The preview serves the same event socket endpoint as the host. A valid upgrade
// keeps read-only previews connected instead of repeatedly logging handshake errors.
server.on('upgrade', (request, socket) => {
  const url = new URL(request.url, 'http://127.0.0.1');
  const key = request.headers['sec-websocket-key'];
  if (!url.pathname.endsWith('/ws/infrastructure') || !key || url.searchParams.get('token') !== 'preview-token') {
    socket.end('HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n');
    return;
  }
  const accept = createHash('sha1').update(`${key}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`).digest('base64');
  socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
    + `Sec-WebSocket-Accept: ${accept}\r\n\r\n`);
  socket.on('error', () => socket.destroy());
  socket.on('data', (frame) => {
    if ((frame[0] & 0x0f) === 0x08) socket.end(Buffer.from([0x88, 0x00]));
  });
});

server.listen(PORT, '127.0.0.1', () => {
  process.stdout.write(`flat-preview: http://127.0.0.1:${PORT}/index.html#/connections\n`);
  process.stdout.write(`mock 数据：scripts/design-mock-data.mjs + 本文件（**改完要重启预览站**）\n`);
  // 2026-11-19 踩到：改完 mock 忘了重启，验的其实是**旧替身**——「芯片点了表格不动」
  // 又出现一次，白查了半小时。启动后每隔几秒比一次 mtime，变了就在 stderr 喊一声。
  const watched = [
    new URL('./flat-preview.mjs', import.meta.url),
    new URL('./design-mock-data.mjs', import.meta.url),
  ];
  const stampAt = (url) => {
    try {
      return statSync(fileURLToPath(url)).mtimeMs;
    } catch {
      return 0;
    }
  };
  const baseline = watched.map(stampAt);
  let warned = false;
  setInterval(() => {
    if (warned) return;
    const changed = watched.filter((url, index) => stampAt(url) !== baseline[index]);
    if (!changed.length) return;
    warned = true;
    process.stderr.write(
      `[flat-preview] **替身已被修改**（${changed.map((url) => fileURLToPath(url).split(/[\\/]/).pop()).join(', ')}）`
      + '——当前进程仍在用启动时加载的旧数据，请重启预览站，否则你验的不是这一版\n',
    );
  }, 3000).unref();
});
