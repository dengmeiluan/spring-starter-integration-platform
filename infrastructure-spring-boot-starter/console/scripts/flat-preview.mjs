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
 *     localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'preview-token'},version:0}))
 *   然后刷新——session 端点会返回全部 infra 权限，页面渲染合成数据。
 *
 * 环境变量：
 *   FLAT_PREVIEW_PORT（默认 8899）
 *   FLAT_PREVIEW_FAIL=1 —— 所有 /quotehub/api/** 返回 500，用来截图评审**失败态**
 *   FLAT_PREVIEW_EMPTY_MCP=1 —— MCP 台账与留档返回空，用来评审**首次使用态**
 *   FLAT_PREVIEW_CALLS_STATUS=403|404|500 —— **只让 /keys/calls 失败**，用来评审审计面的
 *     三种失败态（无权限 / 功能未启用 / 真失败）。全站失败（FLAT_PREVIEW_FAIL）看不出
 *     审计面自己那一屏长什么样，而这一屏恰恰最容易被写成「永远点不通的重试按钮」。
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
import { readFile } from 'node:fs/promises';
import { statSync } from 'node:fs';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath, fileURLToPath as toPath } from 'node:url';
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
  configGroupsMock,
  configContentMock,
  configDiffMock,
  deleteConfigEntryMock,
  MCP_OVERVIEW_MOCK,
  MCP_KEYS_MOCK,
  MCP_CALLS_MOCK,
  scaleCalls,
} from './design-mock-data.mjs';

const ROOT = toPath(new URL('../../src/main/resources/static/infrastructure-console/', import.meta.url));const PORT = Number(process.env.FLAT_PREVIEW_PORT || process.argv[2] || 8899);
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
function mutate(method, path, body) {
  if (method !== 'POST' && method !== 'PUT') return null;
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
function api(path, search, requestBody) {
  const headers = currentHeaders;
  if (path === '/quotehub/api/infrastructure/session') {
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
    const records = configEntriesMock(search.get('namespaceId') || 'ns-qa-0001');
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
    return configContentMock(
      search.get('namespaceId') || 'ns-qa-0001',
      search.get('group') || 'DEFAULT_GROUP',
      search.get('dataId') || 'quote-trade-service.properties',
    );
  }
  // 2026-11-20 配置历史（W18/W19 链路的预览面）：合成三条历史（递进时间戳+短 md5），
  // history-content 回当前 mock 原文（预览不等价真实历史，注释写明）。
  if (path.endsWith('/infrastructure/config-center/history')) {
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
  if (path.endsWith('/infrastructure/connections/suggest-facets')) return CONNECTION_SUGGEST_FACETS;
  if (path.endsWith('/infrastructure/connections/refresh')) return CONNECTION_MOCK;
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
    ];
    const skipped = [
      { name: 'demo-rabbit', reason: 'RabbitMQ 控制台需要管理 API 端口（如 15672），连接目录未登记该坐标' },
    ];
    const prodCount = allConnections.filter((row) => row.is_production).length;
    const exportConnections = scope === 'non-production'
      ? allConnections.filter((row) => !row.is_production)
      : allConnections;
    const payload = {
      ...connectionEnvelope,
      connections: exportConnections,
      skipped,
      scope,
      omittedProduction: scope === 'non-production' ? prodCount : 0,
      ...(scope === 'non-production'
        ? { note: `本次导出仅含测试域连接：另有 ${prodCount} 条生产/未标环境连接未导出` }
        : {}),
    };
    return { __file: JSON.stringify(payload, null, 2), __filename: 'dbx-connections.json' };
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
    return { ...CONNECTION_MOCK, records: hit, total: hit.length };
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
  if (path.endsWith('/infrastructure/resource-locator/catalog-stats')) return RESOURCE_CATALOG_STATS_MOCK;
  if (path.endsWith('/infrastructure/resource-locator/sources')) return RESOURCE_SOURCES_MOCK;
  if (path.endsWith('/infrastructure/resource-locator/suggest')) return [];
  // 资源详情：路径尾段即 resourceKey（抽屉点开才请求；响应与点击项一致）
  const meta = path.match(/\/infrastructure\/resource-locator\/([^/]+)\/table-metadata$/);
  if (meta) return tableMetadataMock(decodeURIComponent(meta[1]));
  const detail = path.match(/\/infrastructure\/resource-locator\/([^/]+)$/);
  if (detail) return resourceDetailMock(decodeURIComponent(detail[1]));
  if (path.endsWith('/infrastructure/platform-links')) return PLATFORM_LINK_MOCK;
  if (path.endsWith('/infrastructure/recents')) return RECENTS_MOCK;
  if (path.endsWith('/infrastructure/saved-views')) return SAVED_VIEWS_MOCK;
  if (path.endsWith('/infrastructure/search')) return UNIFIED_SEARCH_MOCK;
  return null;
}

http.createServer(async (req, res) => {
  const path = new URL(req.url, 'http://x').pathname;
  // 门禁观测探针（非 API 面）：内容检索慢路径的发起/断连计数
  if (path === '/__preview/probe') {
    return json(res, { code: 200, data: { contentSearchStarted, contentSearchCanceled } });
  }
  if (path.startsWith('/quotehub/api/')) {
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
    const mutated = mutate(req.method, path, requestBody);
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
    const body = api(path, search, requestBody);
    // 2026-11-24：授权拒绝等需要真状态码（axios 只对 4xx 走 catch）——返回
    // { __status, __envelope } 即按该状态码发信封；与后端 Result 形状一致。
    if (body && body.__status) {
      res.writeHead(body.__status, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
      res.end(JSON.stringify(body.__envelope ?? body));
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
}).listen(PORT, '127.0.0.1', () => {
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
