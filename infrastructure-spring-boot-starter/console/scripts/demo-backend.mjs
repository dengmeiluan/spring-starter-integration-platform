// **在线演示站的合成数据层**（2026-11-14）
//
// 目的：让 GitHub Pages 上的纯静态演示站能跑起真实 React 控制台，而**不连任何后端**。
//
// 为什么不用 Service Worker：
// SW 需要在 https 下注册、且首次访问要刷新一次才生效，演示站首屏体验会打折，
// 还可能被浏览器缓存住旧版本。这里改用最朴素也最可靠的做法——
// **在页面里替换 window.fetch**，把 /quotehub/api/** 的请求就地应答。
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
  RESOURCE_SEARCH_MOCK,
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
  CONFIG_NAMESPACES_MOCK,
  configEntriesMock,
  configContentMock,
  configDiffMock,
  configGroupsMock,
  MCP_OVERVIEW_MOCK,
  MCP_KEYS_MOCK,
  MCP_CALLS_MOCK,
} from './design-mock-data.mjs';

/** ISO 时间串（秒精度、无时区后缀），相对当前时刻——避免写死日期随时间劣化。 */
const minutesFromNow = (m) => {
  const d = new Date(Date.now() + m * 60_000);
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
    + `T${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
};

/** API 路由表：按路径尾段匹配（顺序即优先级）。未命中返回 null（页面按可选降级处理）。 */
function resolveApi(pathname, search) {
  if (pathname === '/quotehub/api/infrastructure/session') return SESSION_MOCK;
  if (pathname.endsWith('/infrastructure/mcp/overview')) return MCP_OVERVIEW_MOCK;
  // 2026-11-17 五工作台重做：密钥台账与调用留档两条读接口。
  // 少了它们，演示站上「密钥」与「调用审计」两个工作台会只剩「未加载」——
  // 而这两个 tab 恰好是本轮新增的全部交互面（签发/轮换/撤销/展开排障包）。
  if (pathname.endsWith('/infrastructure/mcp/keys/calls')) return MCP_CALLS_MOCK;
  if (pathname.endsWith('/infrastructure/mcp/keys')) return MCP_KEYS_MOCK;
  if (pathname.endsWith('/infrastructure/config-center/namespaces')) return CONFIG_NAMESPACES_MOCK;
  if (pathname.endsWith('/infrastructure/config-center/configs')) {
    const records = configEntriesMock(search.get('namespaceId') || 'ns-qa-0001');
    return { records, total: records.length };
  }
  // 2026-11-20：分组索引（GroupIndex VO 形状，见 api/configCenter.ts 的 ConfigGroupRef）。
  // 此前这条路由**不存在**——演示站上配置中心的 xns 跨命名空间面板与 ⌘K 跳转面板
  // 必落「索引读取失败」，两个 group 检索入口在演示里等于不存在（页面按可选降级
  // 处理，不会红，只会让人以为「跨命名空间检索是坏的」）。聚合逻辑在
  // design-mock-data.mjs 的 configGroupsMock（与设计预览同源，测试可 import 对账）。
  if (pathname.endsWith('/infrastructure/config-center/groups')) return configGroupsMock();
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
  // 凭据揭示 / 复制（2026-11-15 补）：
  // 此前这两条路由**完全不存在**，于是演示站上「复制客户端配置」按钮虽然
  // 可见、可点，**点下去直接落空**（resolveApi 返回 null → 404 → 走失败分支）。
  // 这比按钮禁用更糟：用户会以为平台坏了。
  // 这里返回一份**合成凭据**（形状严格对齐 InfrastructureSecretVO {value, expiresAt}），
  // 让本平台最核心的能力在演示站上真的能走完一次。内容刻意写明「合成数据」，
  // 避免任何被误当真实凭据的可能。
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
  if (pathname.endsWith('/infrastructure/connections/suggest-facets')) return CONNECTION_SUGGEST_FACETS;
  if (pathname.endsWith('/infrastructure/connections/refresh')) return CONNECTION_MOCK;
  if (pathname.endsWith('/infrastructure/connections')) return CONNECTION_MOCK;
  if (pathname.endsWith('/infrastructure/resource-locator/options')) return RESOURCE_OPTIONS_MOCK;
  if (pathname.endsWith('/infrastructure/resource-locator/search')) return RESOURCE_SEARCH_MOCK;
  if (pathname.endsWith('/infrastructure/resource-locator/catalog-stats')) return RESOURCE_CATALOG_STATS_MOCK;
  if (pathname.endsWith('/infrastructure/resource-locator/sources')) return RESOURCE_SOURCES_MOCK;
  if (pathname.endsWith('/infrastructure/resource-locator/suggest')) return [];
  const meta = pathname.match(/\/infrastructure\/resource-locator\/([^/]+)\/table-metadata$/);
  if (meta) return tableMetadataMock(decodeURIComponent(meta[1]));
  const detail = pathname.match(/\/infrastructure\/resource-locator\/([^/]+)$/);
  if (detail) return resourceDetailMock(decodeURIComponent(detail[1]));
  if (pathname.endsWith('/infrastructure/platform-links')) return PLATFORM_LINK_MOCK;
  if (pathname.endsWith('/infrastructure/recents')) return RECENTS_MOCK;
  if (pathname.endsWith('/infrastructure/saved-views')) return SAVED_VIEWS_MOCK;
  if (pathname.endsWith('/infrastructure/search')) return UNIFIED_SEARCH_MOCK;
  return null;
}

/** 把 fetch **与 XHR** 统一拦到合成数据上。 */
export function installDemoBackend() {
  // ⚠ 必须同时拦 XHR（2026-11-14 实测踩到）：
  // 控制台的 HTTP 层是 **axios**，它走 XMLHttpRequest 而不是 fetch。
  // 第一版只替换了 window.fetch，结果六页里有三页停在骨架屏——
  // 因为它们的请求直接从 XHR 出网，落到静态服务器的 404 上。
  // 实测数据：真实 API 请求漏出 18 次，六页只渲染出 3 页。
  const respond = (rawUrl) => {
    const url = new URL(rawUrl, window.location.origin);
    /*
     * 2026-12-02：控制台的 axios baseURL 是部署上下文 `/quotehub/infra` + `/api`，
     * 实际请求是 `/quotehub/infra/api/infrastructure/…`；这里此前只认
     * `/quotehub/api/…`，于是接在真实上下文下时所有请求落空 —— 权限引导 404，
     * 平台链接/来源/MCP 三页停在「权限加载失败」，另三页因不依赖权限集看起来正常。
     * 统一按「上下文前缀 + /api/」归一后再交给 resolveApi。
     */
    const prefixes = ['/quotehub/infra/api/', '/quotehub/api/'];
    const prefix = prefixes.find((candidate) => url.pathname.startsWith(candidate));
    if (!prefix) return undefined;
    const canonical = `/quotehub/api/${url.pathname.slice(prefix.length)}`;
    const body = resolveApi(canonical, url.searchParams);
    if (body === null) return undefined;
    // ⚠ 必须包一层 `{ code: 200, data }`（2026-11-14 实测踩到）：
    // 控制台的 axios 响应拦截器按后端统一信封解包，直接返回裸对象时
    // `response.data.data` 是 undefined，于是每页都显示「数据未加载」。
    // 实测对照：官方预览服务器（npm run preview）同一页面 2156 字符，
    // 未包信封的 demo 站只有 319 字符——**请求全被拦住了，数据也到了，
    // 只是前端解包拿不到**。
    return JSON.stringify({ code: 200, data: body });
  };

  // ── 1) fetch ────────────────────────────────────────────────────────────
  const originalFetch = window.fetch.bind(window);
  window.fetch = async (input, init) => {
    const raw = typeof input === 'string' ? input : input.url;
    const intercepted = respond(raw);
    if (intercepted !== undefined) {
      return new Response(intercepted, {
        status: 200,
        headers: { 'content-type': 'application/json; charset=utf-8' },
      });
    }
    return originalFetch(input, init);
  };

  // ── 2) XMLHttpRequest（axios 走这条）────────────────────────────────────
  const OriginalXhr = window.XMLHttpRequest;
  class DemoXhr extends OriginalXhr {
    open(method, url, ...rest) {
      this.__demoUrl = url;
      this.__demoIntercepted = respond(url);
      return super.open(method, url, ...rest);
    }

    send(body) {
      if (this.__demoIntercepted !== undefined) {
        // ⚠ axios 的 xhr adapter 靠 `onreadystatechange` 推进状态机，不是 `load` 事件。
        // 第一版只派发 load/loadend，axios 永远等不到 readyState=4 → 请求悬着 →
        // 页面停在「会话或权限状态不可用」。必须同时设置 readyState 并触发
        // onreadystatechange（4 = DONE），再补 load/loadend 给非 axios 的调用方。
        Promise.resolve().then(() => {
          const payload = this.__demoIntercepted;
          const define = (key, value) =>
            Object.defineProperty(this, key, { value, configurable: true });
          define('readyState', 4);
          define('status', 200);
          define('statusText', 'OK');
          define('responseText', payload);
          define('response', payload);
          define('responseURL', this.__demoUrl);

          // 顺序与真实 XHR 一致：readyState 变化 → 触发 onreadystatechange；
          // 随后 load → loadend。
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
        return 'application/json; charset=utf-8';
      }
      return super.getResponseHeader(name);
    }

    // 2026-11-23 全栈审计：axios 1.x 的 xhr adapter 用 getAllResponseHeaders()
    // 组装 headers，只覆写 getResponseHeader 不够——content-type 缺席时响应拦截器
    // 会把 `{code,data}` 信封当非 JSON 原样返回，页面拿到 result.records=undefined
    // 直接崩（连接页）或权限为空（session）。两处必须同时给。
    getAllResponseHeaders() {
      if (this.__demoIntercepted !== undefined) {
        return 'content-type: application/json; charset=utf-8\r\n';
      }
      return super.getAllResponseHeaders();
    }
  }
  window.XMLHttpRequest = DemoXhr;

  // 演示站预置登录态：真实控制台读 localStorage 的 quote-hub-admin-auth，
  // 这里写入与真实门户相同结构的 JSON，让权限判定走真实代码路径。
  if (!window.localStorage.getItem('quote-hub-admin-auth')) {
    window.localStorage.setItem(
      'quote-hub-admin-auth',
      JSON.stringify({ state: { token: 'demo-readonly' }, version: 0 }),
    );
  }
  if (!window.localStorage.getItem('infra-console-theme')) {
    window.localStorage.setItem(
      'infra-console-theme',
      JSON.stringify({ state: { mode: 'light' }, version: 0 }),
    );
  }
}
