// **在线演示站的合成数据层**（2026-11-14）
//
// 目的：让 GitHub Pages 上的纯静态演示站能跑起真实 React 控制台，而**不连任何后端**。
//
// 为什么不用 Service Worker：
// SW 需要在 https 下注册、且首次访问要刷新一次才生效，演示站首屏体验会打折，
// 还可能被浏览器缓存住旧版本。这里改用最朴素也最可靠的做法——
// **在页面里替换 window.fetch**，把 /portal/api/** 的请求就地应答。
//
// 数据来源与 `scripts/design-mock-data.mjs` **完全同源**：
// 设计评审截图（npm run design-review）和在线演示看到的是同一批合成数据，
// 不会出现「截图一套、演示另一套」的漂移。
//
// 用法：本模块被 `scripts/build-demo-site.mjs` 内联进 demo 入口 HTML，
// 在 React 挂载之前执行。

import {
  CONNECTION_MOCK,
  CONNECTION_SUGGEST_FACETS,
  RESOURCE_OPTIONS_MOCK,
  RESOURCE_CATALOG_STATS_MOCK,
  RESOURCE_SOURCES_MOCK,
  PLATFORM_LINK_MOCK,
  SESSION_MOCK,
  UNIFIED_SEARCH_MOCK,
  RECENTS_MOCK,
  SAVED_VIEWS_MOCK,
  resourceDetailMock,
  tableMetadataMock,
  tableSchemaDiffMock,
  resourcePanelsMock,
  resourceDefinitionMock,
  connectionInstancesMock,
  connectionRelatedResourcesMock,
  connectionRelatedConfigsMock,
  searchResourcesMock,
  cloudResourceDetailMock,
  redisKeyProbeMock,
  configReferencingResourcesMock,
  CONFIG_NAMESPACES_MOCK,
  configEntriesMock,
  configContentMock,
  configDiffMock,
  configGroupsMock,
  MCP_OVERVIEW_MOCK,
  MCP_KEYS_MOCK,
  MCP_CALLS_MOCK,
  securityAuditPageMock,
  securityAuditSummaryMock,
  securityAuditCsvMock,
} from './design-mock-data.mjs';

/** ISO 时间串（秒精度、无时区后缀），相对当前时刻——避免写死日期随时间劣化。 */
const minutesFromNow = (m) => {
  const d = new Date(Date.now() + m * 60_000);
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
    + `T${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
};

/** API 路由表：按路径尾段匹配（顺序即优先级）。未命中返回 null（页面按可选降级处理）。 */
function resolveApi(pathname, search, method = 'GET', body = null) {
  if (pathname === '/portal/api/infrastructure/session') return SESSION_MOCK;
  if (pathname.endsWith('/infrastructure/events/stream')) {
    return {
      __sse: `event: snapshot\ndata: ${JSON.stringify({
        demo: true,
        timestampEpochMs: Date.now(),
        connections: { available: true },
        resources: { scanRunning: false, catalogStatsCached: true },
      })}\n\n`,
    };
  }
  if (pathname.endsWith('/infrastructure/mcp/overview')) return MCP_OVERVIEW_MOCK;
  if (pathname.endsWith('/infrastructure/mcp/keys/calls')) return MCP_CALLS_MOCK;
  if (pathname.endsWith('/infrastructure/mcp/keys')) return MCP_KEYS_MOCK;
  if (pathname.endsWith('/infrastructure/mcp/keys/usage-trend')) {
    const days = Number(search.get('days') || 7);
    return {
      days,
      keyId: search.get('keyId') || null,
      scope: search.has('keyId') ? 'key' : 'global',
      totalCalls: 1843,
      failedCalls: 27,
      daily: [],
      dailyCounts: MCP_KEYS_MOCK.keys?.[0]?.dailyCounts || {},
      toolCounts: { infra_connections: 1204, infra_resources: 512, infra_configs: 127 },
      recentCalls: MCP_CALLS_MOCK.calls || [],
      source: 'synthetic-demo',
      durable: false,
    };
  }
  if (pathname.endsWith('/infrastructure/audit/events')) return securityAuditPageMock(search);
  if (pathname.endsWith('/infrastructure/audit/summary')) return securityAuditSummaryMock();
  if (pathname.endsWith('/infrastructure/audit/export.csv')) return securityAuditCsvMock(search);
  if (pathname.endsWith('/infrastructure/config-center/namespaces')) return CONFIG_NAMESPACES_MOCK;
  if (pathname.endsWith('/infrastructure/config-center/snapshot/status')) {
    return {
      enabled: true,
      totalSnapshots: 3,
      lastSyncedAt: minutesFromNow(-15),
      namespaces: 3,
    };
  }
  if (pathname.endsWith('/infrastructure/config-center/configs')) {
    const records = configEntriesMock(search.get('namespaceId') || 'ns-qa-0001');
    return { records, total: records.length };
  }
  if (pathname.endsWith('/infrastructure/config-center/groups')) return configGroupsMock();
  if (pathname.endsWith('/infrastructure/config-center/referencing-resources')) {
    return configReferencingResourcesMock(search.get('dataId'));
  }
  if (pathname.endsWith('/infrastructure/config-center/diff')) {
    return configDiffMock(
      search.get('leftNamespaceId') || 'ns-qa-0001',
      search.get('leftDataId') || 'quote-trade-service.properties',
      search.get('rightNamespaceId') || 'ns-uat-0003',
      search.get('rightDataId') || null,
    );
  }
  if (pathname.endsWith('/infrastructure/config-center/config')) {
    return configContentMock(
      search.get('namespaceId') || 'ns-qa-0001',
      search.get('group') || 'DEFAULT_GROUP',
      search.get('dataId') || 'quote-trade-service.properties',
    );
  }
  const secretMatch = pathname.match(
    /\/infrastructure\/(connections|platform-links)\/([^/]+)\/secret\/(reveal|copy)$/,
  );
  if (secretMatch) {
    const [, secretKind, rawSecretId, secretAction] = secretMatch;
    const secretId = decodeURIComponent(rawSecretId);
    const header = '# [合成数据] 本页不连接任何后端，以下凭据为演示用假值，'
      + '不可用于任何真实系统\n';
    const value = secretAction === 'reveal'
      ? `mock-${secretKind === 'platform-links' ? 'account' : 'password'}-${secretId}`
      : `${header}`
        + `# connection: ${secretId}\n`
        + `spring.datasource.url=jdbc:mysql://mock-${secretId}.example.com:3306/mock_db\n`
        + 'spring.datasource.username=demo_reader\n'
        + 'spring.datasource.password=****（演示不展示明文）\n'
        + 'spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver\n';
    return { value, expiresAt: minutesFromNow(15) };
  }
  if (pathname.endsWith('/infrastructure/connections/instances')) {
    return connectionInstancesMock(search);
  }
  if (pathname.endsWith('/infrastructure/connections/dbx-config/authorization')) {
    return {
      allowed: false,
      ipAllowed: false,
      reason: '演示环境未启用生产 DBX 导出授权',
      productionExport: {
        enabled: false,
        permission: 'infra:connection:dbx-export:production',
        permissionGranted: false,
        ipAllowed: false,
        allowedCidrCount: 0,
        requireSignature: true,
        trustedKeyCount: 0,
        ticketTtlSeconds: 60,
        allowMcpProductionExport: false,
      },
    };
  }
  if (pathname.endsWith('/infrastructure/connections/suggest-facets')) return CONNECTION_SUGGEST_FACETS;
  if (pathname.endsWith('/infrastructure/connections/refresh')) return CONNECTION_MOCK;
  if (/\/infrastructure\/connections\/[^/]+\/verification-history$/.test(pathname)) {
    return {
      available: true,
      records: [
        {
          verifiedAt: minutesFromNow(-15),
          connectivityStatus: 'REACHABLE',
          permissionProofStatus: 'PROVEN_READ_ONLY',
          latencyMs: 12,
          reasonCode: null,
          reasonText: '演示只读探活成功',
        },
      ],
    };
  }
  const redisProbe = pathname.match(/\/infrastructure\/connections\/([^/]+)\/redis-key\/probe$/);
  if (redisProbe) {
    return redisKeyProbeMock(decodeURIComponent(redisProbe[1]), body?.key);
  }
  const relatedRes = pathname.match(/\/infrastructure\/connections\/([^/]+)\/related-resources$/);
  if (relatedRes) {
    return connectionRelatedResourcesMock(decodeURIComponent(relatedRes[1]), Number(search.get('limit') || 200));
  }
  const relatedCfg = pathname.match(/\/infrastructure\/connections\/([^/]+)\/related-configs$/);
  if (relatedCfg) {
    return connectionRelatedConfigsMock(decodeURIComponent(relatedCfg[1])) ?? [];
  }
  if (pathname.endsWith('/infrastructure/connections')) return CONNECTION_MOCK;
  if (pathname.endsWith('/infrastructure/cloud/resource-detail')) {
    return cloudResourceDetailMock(search);
  }
  if (pathname.endsWith('/infrastructure/resource-locator/options')) return RESOURCE_OPTIONS_MOCK;
  if (pathname.endsWith('/infrastructure/resource-locator/search')) return searchResourcesMock(body);
  if (pathname.endsWith('/infrastructure/resource-locator/catalog-stats')) return RESOURCE_CATALOG_STATS_MOCK;
  if (pathname.endsWith('/infrastructure/resource-locator/sources')) return RESOURCE_SOURCES_MOCK;
  if (pathname.endsWith('/infrastructure/resource-locator/suggest')) return [];
  if (pathname.endsWith('/infrastructure/resource-locator/verify')) {
    return {
      resourceKey: body?.resourceKey || 'res-001',
      status: 'SUCCESS',
      successCount: 2,
      failedCount: 0,
      timeoutCount: 0,
      errorCode: null,
      verifiedAt: new Date().toISOString(),
    };
  }
  if (pathname.endsWith('/infrastructure/resource-locator/console-link')) {
    return { url: 'https://console.example.com/demo-readonly', label: '演示控制台（只读）' };
  }
  const schemaDiff = pathname.match(/\/infrastructure\/resource-locator\/([^/]+)\/table-schema-diff$/);
  if (schemaDiff) {
    return tableSchemaDiffMock(decodeURIComponent(schemaDiff[1]), search);
  }
  const meta = pathname.match(/\/infrastructure\/resource-locator\/([^/]+)\/table-metadata$/);
  if (meta) {
    return tableMetadataMock(
      decodeURIComponent(meta[1]),
      search.get('structureVariantId') || undefined,
      search.get('environment') || undefined,
    );
  }
  const panelsMatch = pathname.match(/\/infrastructure\/resource-locator\/([^/]+)\/(?:detail-)?panels$/);
  if (panelsMatch) {
    return resourcePanelsMock(
      decodeURIComponent(panelsMatch[1]),
      search.get('environment') || undefined,
    );
  }
  const topicCfg = pathname.match(/\/infrastructure\/resource-locator\/([^/]+)\/topic-config$/);
  if (topicCfg) return resourceDefinitionMock(decodeURIComponent(topicCfg[1]), 'TOPIC_CONFIG');
  const idxMap = pathname.match(/\/infrastructure\/resource-locator\/([^/]+)\/index-mapping$/);
  if (idxMap) return resourceDefinitionMock(decodeURIComponent(idxMap[1]), 'INDEX_MAPPING');
  const cgDetail = pathname.match(/\/infrastructure\/resource-locator\/([^/]+)\/consumer-group-detail$/);
  if (cgDetail) return resourceDefinitionMock(decodeURIComponent(cgDetail[1]), 'CONSUMER_GROUP_DETAIL');
  if (/\/infrastructure\/resource-locator\/[^/]+\/note$/.test(pathname) && method === 'PUT') {
    return { ok: true };
  }
  if (/\/infrastructure\/resource-locator\/[^/]+\/cloud-detail$/.test(pathname)) {
    return cloudResourceDetailMock(search);
  }
  const detail = pathname.match(/\/infrastructure\/resource-locator\/([^/]+)$/);
  if (detail) return resourceDetailMock(decodeURIComponent(detail[1]));
  if (pathname.endsWith('/infrastructure/platform-links')) return PLATFORM_LINK_MOCK;
  if (pathname.endsWith('/infrastructure/recents')) return RECENTS_MOCK;
  if (pathname.endsWith('/infrastructure/saved-views')) return SAVED_VIEWS_MOCK;
  if (pathname.endsWith('/infrastructure/search')) return UNIFIED_SEARCH_MOCK;
  return null;
}

function parseJsonBody(rawBody) {
  if (!rawBody) return null;
  if (typeof rawBody === 'string') {
    try {
      return JSON.parse(rawBody);
    } catch {
      return null;
    }
  }
  if (typeof rawBody === 'object' && !(rawBody instanceof FormData)) {
    return rawBody;
  }
  return null;
}

/** 把 fetch **与 XHR** 统一拦到合成数据上。 */
export function installDemoBackend() {
  // ⚠ 必须同时拦 XHR（2026-11-14 实测踩到）：
  // 控制台的 HTTP 层是 **axios**，它走 XMLHttpRequest 而不是 fetch。
  // 第一版只替换了 window.fetch，结果六页里有三页停在骨架屏——
  // 因为它们的请求直接从 XHR 出网，落到静态服务器的 404 上。
  // 实测数据：真实 API 请求漏出 18 次，六页只渲染出 3 页。
  const respond = (rawUrl, method = 'GET', rawBody = null) => {
    const url = new URL(rawUrl, window.location.origin);
    /*
     * 2026-12-08：补全 '/api/' 前缀，避免 SSE `/api/infrastructure/events/stream`
     * 及所有直连 `/api/...` 路径在演示站 404 漏出。
     */
    const prefixes = ['/portal/infra/api/', '/portal/api/', '/api/'];
    const prefix = prefixes.find((candidate) => url.pathname.startsWith(candidate));
    if (!prefix) return undefined;
    const canonical = `/portal/api/${url.pathname.slice(prefix.length)}`;
    const body = resolveApi(canonical, url.searchParams, String(method || 'GET').toUpperCase(), parseJsonBody(rawBody));
    if (body === null) return undefined;
    if (body && typeof body === 'object' && typeof body.__csv === 'string') {
      return { payload: body.__csv, contentType: 'text/csv; charset=utf-8' };
    }
    if (body && typeof body === 'object' && typeof body.__sse === 'string') {
      return { payload: body.__sse, contentType: 'text/event-stream; charset=utf-8' };
    }
    return { payload: JSON.stringify({ code: 200, data: body }), contentType: 'application/json; charset=utf-8' };
  };

  // ── 1) fetch ────────────────────────────────────────────────────────────
  const originalFetch = window.fetch.bind(window);
  window.fetch = async (input, init) => {
    const raw = typeof input === 'string' ? input : input.url;
    const method = init?.method || (typeof input !== 'string' ? input.method : 'GET');
    const intercepted = respond(raw, method, init?.body);
    if (intercepted !== undefined) {
      return new Response(intercepted.payload, {
        status: 200,
        headers: { 'content-type': intercepted.contentType },
      });
    }
    return originalFetch(input, init);
  };

  // ── 2) XMLHttpRequest（axios 走这条）────────────────────────────────────
  const OriginalXhr = window.XMLHttpRequest;
  class DemoXhr extends OriginalXhr {
    open(method, url, ...rest) {
      this.__demoMethod = method;
      this.__demoUrl = url;
      this.__demoIntercepted = undefined;
      return super.open(method, url, ...rest);
    }

    send(body) {
      const intercepted = respond(this.__demoUrl, this.__demoMethod, body);
      this.__demoIntercepted = intercepted;
      if (intercepted !== undefined) {
        Promise.resolve().then(() => {
          const payload = intercepted.payload;
          const define = (key, value) =>
            Object.defineProperty(this, key, { value, configurable: true });
          define('readyState', 4);
          define('status', 200);
          define('statusText', 'OK');
          define('responseText', payload);
          define('response', payload);
          define('responseURL', this.__demoUrl);

          this.dispatchEvent(new Event('readystatechange'));
          if (typeof this.onreadystatechange === 'function') this.onreadystatechange(new Event('readystatechange'));
          this.dispatchEvent(new ProgressEvent('load'));
          if (typeof this.onload === 'function') this.onload(new ProgressEvent('load'));
          this.dispatchEvent(new ProgressEvent('loadend'));
          if (typeof this.onloadend === 'function') this.onloadend(new ProgressEvent('loadend'));
        });
        return;
      }
      return super.send(body);
    }

    getResponseHeader(name) {
      if (this.__demoIntercepted !== undefined && String(name).toLowerCase() === 'content-type') {
        return this.__demoIntercepted.contentType;
      }
      return super.getResponseHeader(name);
    }

    // 2026-11-23 全栈审计：axios 1.x 的 xhr adapter 用 getAllResponseHeaders()
    // 组装 headers，只覆写 getResponseHeader 不够——content-type 缺席时响应拦截器
    // 会把 `{code,data}` 信封当非 JSON 原样返回，页面拿到 result.records=undefined
    // 直接崩（连接页）或权限为空（session）。两处必须同时给。
    getAllResponseHeaders() {
      if (this.__demoIntercepted !== undefined) {
        return `content-type: ${this.__demoIntercepted.contentType}\r\n`;
      }
      return super.getAllResponseHeaders();
    }
  }
  window.XMLHttpRequest = DemoXhr;

  // ── 3) WebSocket（纯静态演示站本地应答 /ws/infrastructure，杜绝 3s 重连报错）──
  const OriginalWebSocket = window.WebSocket;
  if (typeof OriginalWebSocket === 'function') {
    class DemoWebSocket extends EventTarget {
      static CONNECTING = 0;
      static OPEN = 1;
      static CLOSING = 2;
      static CLOSED = 3;

      constructor(url, protocols) {
        const href = String(url || '');
        if (!href.includes('/ws/infrastructure')) {
          return protocols === undefined ? new OriginalWebSocket(url) : new OriginalWebSocket(url, protocols);
        }
        super();
        this.url = href;
        this.protocol = '';
        this.extensions = '';
        this.bufferedAmount = 0;
        this.binaryType = 'blob';
        this.readyState = DemoWebSocket.CONNECTING;
        this.onopen = null;
        this.onmessage = null;
        this.onerror = null;
        this.onclose = null;
        this.__timer = window.setTimeout(() => {
          if (this.readyState !== DemoWebSocket.CONNECTING) return;
          this.readyState = DemoWebSocket.OPEN;
          const ev = new Event('open');
          this.dispatchEvent(ev);
          if (typeof this.onopen === 'function') this.onopen(ev);
        }, 0);
      }

      send(raw) {
        if (this.readyState !== DemoWebSocket.OPEN) return;
        let parsed = null;
        try {
          parsed = typeof raw === 'string' ? JSON.parse(raw) : null;
        } catch {
          parsed = null;
        }
        if (parsed?.type === 'INFRA_CONNECTION_REQUEST' && typeof parsed?.data?.requestId === 'string') {
          const reply = JSON.stringify({
            type: 'INFRA_CONNECTION_RESPONSE',
            data: {
              requestId: parsed.data.requestId,
              success: false,
              error: '在线演示环境（合成数据）不连接真实后端，该操作仅展示只读契约。',
            },
          });
          window.setTimeout(() => {
            if (this.readyState !== DemoWebSocket.OPEN) return;
            const ev = new MessageEvent('message', { data: reply });
            this.dispatchEvent(ev);
            if (typeof this.onmessage === 'function') this.onmessage(ev);
          }, 10);
        }
      }

      close(code = 1000, reason = '') {
        if (this.__timer) {
          clearTimeout(this.__timer);
          this.__timer = null;
        }
        if (this.readyState === DemoWebSocket.CLOSED) return;
        this.readyState = DemoWebSocket.CLOSED;
        const ev = new CloseEvent('close', { code, reason, wasClean: true });
        this.dispatchEvent(ev);
        if (typeof this.onclose === 'function') this.onclose(ev);
      }
    }
    window.WebSocket = DemoWebSocket;
  }

  // 演示站预置登录态：真实控制台读 localStorage 的 infra-console-auth，
  // 这里写入与真实门户相同结构的 JSON，让权限判定走真实代码路径。
  if (!window.localStorage.getItem('infra-console-auth')) {
    window.localStorage.setItem(
      'infra-console-auth',
      JSON.stringify({ state: { token: 'demo-readonly' }, version: 0 }),
    );
  }
  if (!window.localStorage.getItem('infra.console.prefs.v1')) {
    window.localStorage.setItem(
      'infra.console.prefs.v1',
      JSON.stringify({ state: { theme: 'light' }, version: 1 }),
    );
  }
}
