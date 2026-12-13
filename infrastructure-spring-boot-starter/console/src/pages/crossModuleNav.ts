import type {
  InfrastructureConnectionQuery,
  InfrastructureProductType,
  InfrastructureResourceGroupVO,
  InfrastructureResourceLocationVO,
  InfrastructureResourceQuery,
} from '../api/infrastructure';

export const CONNECTIONS_PATH = '/infrastructure/connections';
export const RESOURCE_LOCATOR_PATH = '/infrastructure/resource-locator';
/**
 * 接入与规则页（Sources）的站内 shim 路径。壳路由键是 `#/sources`（ConsoleApp），
 * 不在 HASH_BY_PATH 显式映射表里——shim navigate 的 `#${path}` 兜底恰好落到它，
 * 故这里只留常量供 from 返回条引用，不必改 shim。
 */
export const SOURCES_PATH = '/sources';
/**
 * 平台链接页（Platform Links）的站内 shim 路径，与 SOURCES_PATH 同形态：壳路由键是
 * `#/platform-links`（ConsoleApp），不在 HASH_BY_PATH 显式映射表里——shim navigate 的
 * `#${path}` 兜底恰好落到它。只作 from 返回条引用，不改 shim。
 */
export const PLATFORM_LINKS_PATH = '/platform-links';
/**
 * 平台链接页的 **shim 导航路径**（navigate() / postMessage 白名单用的形态）——与
 * PLATFORM_LINKS_PATH（hash 路由键 /platform-links，from 返回条引用）是两个体系：
 * shim 映射 /infrastructure/platform-links → #/platform-links（Plan2-D3 判例）。
 * 2026-11-21 R188 板块打通成环：白名单里的裸字面量收编为本常量（R161 收口
 * MCP_ACCESS_PATH 同款先例——两处字面量迟早漂移），buildPlatformLinksUrl 与白名单共用。
 */
export const PLATFORM_LINKS_NAV_PATH = '/infrastructure/platform-links';
/**
 * 服务配置中心页的站内 shim 路径，与 SOURCES_PATH 同形态：壳路由键是
 * `#/config-center`（ConsoleApp），不在 HASH_BY_PATH 显式映射表里——shim navigate
 * 的 `#${path}` 兜底恰好落到它。from 返回条引用 + 配置中心跨模块出口的目标路径。
 */
export const CONFIG_CENTER_PATH = '/config-center';
/**
 * MCP 接入页的站内 shim 路径，与 SOURCES_PATH 同形态：壳路由键是 `#/mcp`（ConsoleApp），
 * 不在 HASH_BY_PATH 显式映射表里——shim navigate 的 `#${path}` 兜底恰好落到它。
 * 2026-11-21 R161 板块打通收口：postCrossModuleNavToHost 白名单与 buildMcpQueryUrl
 * 共用本常量（此前白名单里是字面量 '/mcp'，两处字面量迟早漂移）。
 */
export const MCP_ACCESS_PATH = '/mcp';

/**
 * 「新开页签」的跨模块入口共用：把 shim 路径（/infrastructure/xxx?query）落成部署
 * 真实的完整 URL（当前 console 页面路径 + 目标 search + hash 路由）。
 * window.open 直接用根相对路径在真实部署（{ctx}/console/index.html）
 * 下落在宿主 404，dev 里被 vite fallback 掩盖——实测事故；search 只带目标页参数，
 * 当前页 URL 上的同名参数（c-* / page / size 等）不随行。
 */
export function openShimPathNewTab(shimUrl: string): void {
  const [path, qs = ''] = shimUrl.split('?');
  const target = `${window.location.pathname}${qs ? `?${qs}` : ''}#${path}`;
  window.open(target, '_blank', 'noopener,noreferrer');
}

/**
 * 220 批（用户实测 IAB 内「查找连接跳过去但没过滤」驱动）：跨模块跳转双轨制。
 *
 * console 嵌入门户 iframe 时，iframe 内部 shim 跳转（pushState+手动 hashchange）
 * 在某些嵌入形态下 query 会丢失（门户/工作台对 iframe 的路由重置、标签页壳的
 * 重建等不可枚举的宿主行为）。升级为：同站父窗存在时先 postMessage 请门户自己
 * 切到目标路由并透传 query（门户级 tab 切换=用户预期体验），同时保留 iframe
 * 内部 shim 跳转作兜底——独立打开 console（无父窗监听）时行为与此前一致。
 * 门户侧侦听见 quotehub frontend AdminLayout（infra-console-nav）。
 */
export function postCrossModuleNavToHost(shimUrl: string): boolean {
  if (typeof window === 'undefined' || window.parent === window.self) {
    return false;
  }
  const queryStart = shimUrl.indexOf('?');
  const path = queryStart >= 0 ? shimUrl.slice(0, queryStart) : shimUrl;
  const query = queryStart >= 0 ? shimUrl.slice(queryStart + 1) : '';
  /*
   * 只放行站内路由，path 白名单与门户侧一致。2026-11-21 板块信息打通扩列：
   * 补 /config-center、/sources、/mcp 三项，**推翻**此前「对齐 W3 判例不扩列」的
   * 历史判断（W3 判例见 ResourceLocatorPage.locationConfigProfileUrl 注释——
   * 当时配置中心深链只在独立 console 场景用、纯 shim navigate 已够，故刻意不扩列）。
   * 推翻原因（用户令+场景）：用户令「板块信息打通」后，配置中心/Sources 的跨模块
   * 出口（配置行→资源中心、配置行→连接中心、来源行→资源中心）在 IAB 嵌入形态下
   * 必须走 postMessage 请门户切 tab 并透传 query（iframe 内 shim 跳转 query 会丢，
   * 220 批实测），而 postMessage 的 path 必须过本白名单——不扩列则新动线在门户里
   * 全部退化为「跳过去但没过滤」。历史判例引用保留（上文），后人可循迹两轮裁决的
   * 各自前提。门户侧（quotehub AdminLayout infra-console-nav）需同步认这三个 path。
   */
  if (![
    CONNECTIONS_PATH,
    RESOURCE_LOCATOR_PATH,
    // R188 收口：与 buildPlatformLinksUrl 共用常量（此前白名单里是裸字面量）
    PLATFORM_LINKS_NAV_PATH,
    CONFIG_CENTER_PATH,
    SOURCES_PATH,
    // R161 收口：与 buildMcpQueryUrl 共用常量（此前两处 '/mcp' 字面量并行）
    MCP_ACCESS_PATH,
  ].includes(path)) {
    return false;
  }
  try {
    window.parent.postMessage(
      { type: 'infra-console-nav', path, query },
      window.location.origin,
    );
    return true;
  } catch {
    return false;
  }
}

/**
 * 跨页跳转的来源信息（来源条 + 可返回）：UI 元信息，不是筛选字段——
 * 连接中心的筛选 query 会原样发给后端，from 绝不进入筛选状态，只在 URL 里往返。
 */
export interface ConnectionNavFrom {
  path: string;
  label: string;
}

/** 连接中心 URL query 的完整解析结果：筛选字段 + 可选来源元信息。 */
export type ConnectionUrlQuery = InfrastructureConnectionQuery & {
  from?: ConnectionNavFrom;
};

/**
 * 只接受站内绝对路径的 from：`//` 开头是协议相对 URL，`https:`/`javascript:` 等
 * 不以 `/` 开头，一并丢弃；含 `#` 的 path 会被 shim navigate 的 `?` 切分拼成双 hash
 * 坏 URL，同样丢弃。path 最终会喂给 navigate()，这里做双侧（序列化/解析）防御。
 */
function normalizeFromTarget(input: unknown): ConnectionNavFrom | undefined {
  if (!input || typeof input !== 'object') {
    return undefined;
  }
  const candidate = input as Record<string, unknown>;
  const path = typeof candidate.path === 'string' ? candidate.path.trim() : '';
  const label = typeof candidate.label === 'string' ? candidate.label.trim() : '';
  if (!label || !path.startsWith('/') || path.startsWith('//') || path.includes('#')) {
    return undefined;
  }
  return { path, label };
}

/** 解析 URL 里的 from 参数；坏 JSON / 不安全 path 一律丢弃，不影响筛选字段的解析。 */
function parseFromParam(raw: string | null): ConnectionNavFrom | undefined {
  if (!raw) {
    return undefined;
  }
  try {
    return normalizeFromTarget(JSON.parse(raw));
  } catch {
    return undefined;
  }
}

/**
 * 跨模块跳转携带的筛选通过 URL query 传递，两端各自解析。连接中心本来不把筛选同步到
 * URL（筛选全在内存），所以这里用一组独立、带前缀的 query 参数，避免与资源中心的参数
 * 名（env/product/type/q）在共享链接时混淆，也避免连接中心未来若要同步 URL 时冲突。
 *
 * 约定：跳转到连接中心的参数历史上用裸名（region/env/product/...），仅与资源中心冲突的
 * keyword 用 `c-q`；跳转到资源中心用 `r-` 前缀。收件人和从分享链接打开的人看到的就是
 * 目标页自己可解析的条件；两侧参数互不影响。
 */

export const CONNECTION_URL_FIELDS: Array<{
  field: keyof InfrastructureConnectionQuery;
  param: string;
}> = [
  { field: 'regions', param: 'region' },
  { field: 'instances', param: 'instance' },
  { field: 'namespaces', param: 'namespace' },
  { field: 'groups', param: 'group' },
  { field: 'categories', param: 'category' },
  { field: 'productTypes', param: 'product' },
  { field: 'environments', param: 'env' },
  { field: 'providerTypes', param: 'provider' },
  { field: 'accessModes', param: 'access' },
  { field: 'parseStatuses', param: 'parse' },
  { field: 'connectivityStatuses', param: 'connectivity' },
  // 2.0.0 服务端分页新增下推的两维：凭据状态/架构族（值即投影列原值，照抄数组字段惯例）。
  { field: 'credentialStatuses', param: 'credential' },
  { field: 'architectureTypes', param: 'architecture' },
  { field: 'exportFormats', param: 'format' },
  // Plan2-C1：健康结论也是可分享的筛选维度——「只看异常」此前不落 URL，
  // 刷新/分享即丢。值域 HEALTHY/DEGRADED/BLOCKED/UNKNOWN 与后端 V8 CHECK 一致。
  { field: 'healthStates', param: 'health' },
];

const RESOURCE_URL_FIELDS: Array<{
  key: keyof InfrastructureResourceQuery;
  param: string;
}> = [
  { key: 'environments', param: 'env' },
  { key: 'productTypes', param: 'product' },
  { key: 'resourceTypes', param: 'type' },
  // 2026-11-21 板块信息打通：Sources 页「检索此来源资源」动线需要按来源过滤——
  // 参数名 `source` 对齐接收端 parseLocatorQuery 既已认的键（多源接入动态白名单，
  // 形状校验 [A-Za-z0-9._-]{1,64}），sourceId（24 位 hex）天然匹配。
  { key: 'sourceIds', param: 'source' },
];

/** 一次最多携带多少个筛选值；超过后其余值丢弃，避免 URL 过长。
 *  记忆性审计#8（2026-09-05 收口）：8→10→25 对齐后端资源查询 @Size(max=25)、
 *  filterState MAX_FILTER_VALUES 与资源页 MAX_LIST_VALUES 四方同口径。 */
const MAX_CROSS_MODULE_VALUES = 25;

/** 只把筛选维度里非空字符串值纳入，并限制数量，保证跳转链接不会膨胀。 */
function collectValues(
  values: readonly (string | null | undefined)[] | null | undefined,
): string[] | null {
  if (!values) {
    return null;
  }
  const collected: string[] = [];
  [...new Set(values)].forEach((value) => {
    const normalized = (value || '').trim();
    if (!normalized) {
      return;
    }
    if (collected.length >= MAX_CROSS_MODULE_VALUES) {
      return;
    }
    collected.push(normalized);
  });
  return collected.length ? collected : null;
}

/**
 * 把一个「连接的筛选条件」转成连接中心的 URL query 字符串（`?` 之后的部分）。
 * 规则：若某维度只有 1 个值，用单值参数；多个值用逗号拼接。keyword 用 `c-q`。
 */
export function buildConnectionUrlQuery(query: ConnectionUrlQuery): string {
  const params = new URLSearchParams();
  CONNECTION_URL_FIELDS.forEach(({ field, param }) => {
    const key = field as keyof InfrastructureConnectionQuery;
    const values = Array.isArray(query[key]) ? collectValues(query[key] as string[]) : null;
    if (values) {
      params.set(param, values.join(','));
    }
  });
  const keyword = (query.keyword || '').trim();
  if (keyword) {
    params.set('c-q', keyword);
  }
  // from 是 UI 元信息（不经 CONNECTION_URL_FIELDS 白名单），序列化前同样过安全校验。
  // 参数名用裸 `from` 而非 `c-` 前缀：筛选字段历史上就用裸名（仅 keyword 因冲突用 c-q），
  // 且 parse 侧只识别白名单字段+from、外来值被 normalizeFromTarget 丢弃，不存在误读面。
  const from = normalizeFromTarget(query.from);
  if (from) {
    params.set('from', JSON.stringify(from));
  }
  return params.toString();
}

/**
 * 从连接中心 URL query 反解出连接筛选条件（跳转时写入 URL，目标页挂载时读回）。
 * 只识别约定的 `c-` 相关参数，忽略其他参数，因此不会误读普通页面参数。
 */
export function parseConnectionUrlQuery(search: string): ConnectionUrlQuery {
  const params = new URLSearchParams(search);
  const query: ConnectionUrlQuery = {};
  CONNECTION_URL_FIELDS.forEach(({ field, param }) => {
    const raw = params.get(param) || '';
    const values = raw.split(',')
      .map((value) => value.trim())
      .filter(Boolean);
    if (values.length) {
      (query as Record<string, unknown>)[field] = values.slice(0, MAX_CROSS_MODULE_VALUES);
    }
  });
  const keyword = (params.get('c-q') || '').trim();
  if (keyword) {
    query.keyword = keyword;
  }
  const from = parseFromParam(params.get('from'));
  if (from) {
    query.from = from;
  }
  return query;
}

/** 从资源中心详情里的一个物理位置，推导「到连接中心找该连接的筛选条件」。 */
export function connectionQueryFromResourceLocation(
  location: InfrastructureResourceLocationVO,
): InfrastructureConnectionQuery {
  const query: InfrastructureConnectionQuery = {};
  const environments = collectValues([location.environment]);
  if (environments) {
    query.environments = environments;
  }
  const products = collectValues([location.productType]);
  if (products) {
    query.productTypes = products;
  }
  // 1.0.14：不带 providerTypes——资源目录与连接中心的 provider 枚举不同构
  // （目录记 NACOS 坐标体系，连接记 TENCENT_MSE 等宿主 provider），带上必全灭（实测）。
  const instances = collectValues([location.instanceName || location.instanceId || location.registrationAlias]);
  if (instances) {
    query.instances = instances;
  }
  // 1.0.14：keyword 优先取 dataId——「可到达的连接」即该位置所在的连接配置，
  // 连接中心按名称/Data ID 检索，连接配置名即 dataId（xxx_conn.properties）；
  // 物理资源名命不中连接配置名，仅作无 dataId 时的兜底。
  const keyword = (location.dataId || location.physicalResourceName || '').trim();
  if (keyword) {
    query.keyword = keyword;
  }
  return query;
}

/**
 * 从逻辑资源推导「到连接中心找相关连接」的筛选条件：只携带产品 + 环境上下文，
 * 不带实例/关键词——逻辑资源（如分片表）的物理名未必命中连接配置名，避免主按钮跳过去一片空白。
 */
export function connectionQueryFromResourceGroup(
  resource: Pick<InfrastructureResourceGroupVO, 'productType' | 'environments'>,
): InfrastructureConnectionQuery {
  const query: InfrastructureConnectionQuery = {};
  const environments = collectValues(resource.environments);
  if (environments) {
    query.environments = environments;
  }
  const products = collectValues([resource.productType]);
  if (products) {
    query.productTypes = products;
  }
  return query;
}

/**
 * 资源中心跳链接中心：返回带筛选 query 的目标路径。
 * 入参既可以是单个物理位置（精确到环境/产品/Provider/实例 + 物理名关键词），
 * 也可以是整个逻辑资源（产品 + 全量环境上下文），按调用方决策粒度选择。
 */
export function buildResourceToConnectionUrl(
  source: (InfrastructureResourceLocationVO | InfrastructureResourceGroupVO) & {
    from?: ConnectionNavFrom;
  },
): string {
  // 判别前提：location VO 只有单数 environment 字段、没有 environments，
  // 而 group VO 必有 environments: string[]，故 `'environments' in source` 可稳定区分两者。
  const query = 'environments' in source
    ? connectionQueryFromResourceGroup(source)
    : connectionQueryFromResourceLocation(source);
  // 来源元信息随 URL 透传，让连接中心渲染来源条并提供返回入口。
  const search = buildConnectionUrlQuery({ ...query, from: source.from });
  return search ? `${CONNECTIONS_PATH}?${search}` : CONNECTIONS_PATH;
}

/**
 * 2026-11-20 Sources→连接中心打通：用户新令「板块信息打通」，推翻 Sources 页
 * 「不做跨模块跳转」的旧裁决。Sources 的两个入口（规则项「查连接」/ 来源行次级
 * 入口）共用本出口——与资源中心的 goConnections 同一条双轨：先 postMessage 请
 * 门户切 tab 并透传 query（IAB 内「跳过去但没过滤」的教训），再 shim navigate
 * 兜底（独立打开 console、门户未监听时行为与站内跳转一致）。navigate 由调用方
 * 注入（它是 useNavigate 的 hook 产物），本函数保持纯模块、可单测。
 *
 * keyword 取值规则（调用方 SourcesPage 遵守，两端约定：**原样**作 `c-q` 子串——
 * 连接中心按名称/Data ID 包含检索，不做 glob 展开也不加引号）：
 * - 规则项：rule.value 是 glob/组名，字面前缀往往就是连接配置命名的锚点，原样透传；
 *   数组值取首个非空项——c-q 是单值参数带不全多值，逗号拼接必然空结果，不如带一个
 *   真锚点（落点还能改词）；
 * - 来源行：取 sourceLabel（人读标识）；sourceId 是 24 位 hex，命不中任何连接名。
 *
 * from 固定带 SOURCES_PATH + 「接入与规则」：连接中心渲染来源条并可一键返回。
 */
export function goConnectionsFromSources(keyword: string, navigate: (path: string) => void): void {
  const trimmed = (keyword ?? '').trim();
  const search = buildConnectionUrlQuery({
    ...(trimmed ? { keyword: trimmed } : {}),
    from: { path: SOURCES_PATH, label: '接入与规则' },
  });
  const url = search ? `${CONNECTIONS_PATH}?${search}` : CONNECTIONS_PATH;
  // CONNECTIONS_PATH 在 postCrossModuleNavToHost 的 path 白名单内，放行由它统一裁决
  postCrossModuleNavToHost(url);
  navigate(url);
}

/**
 * 2026-11-20 平台链接→连接中心：卡片此前唯一跳转是 window.open 外链，「这个环境
 * 还有哪些连接」得自己去连接中心重筛。次级动作出口与 Sources 的 goConnectionsFromSources
 * 同一条双轨（postMessage 请门户切 tab 透传 query + shim navigate 兜底）。query=env
 * 裸参（接收端 CONNECTION_URL_FIELDS 认 environments→env）；环境缺省时只带 from 不带
 * env——跳全量列表而不是空筛。from 固定平台链接页，连接中心来源条可一键返回。
 * 调用方（PlatformLinkCard）只在卡片自带 environment 时渲染入口，这里的空值降级是
 * 第二道防线。
 */
export function goConnectionsFromPlatformLinks(
  environment: string | null | undefined,
  navigate: (path: string) => void,
): void {
  const trimmed = (environment ?? '').trim();
  const search = buildConnectionUrlQuery({
    ...(trimmed ? { environments: [trimmed] } : {}),
    from: { path: PLATFORM_LINKS_PATH, label: '平台链接' },
  });
  const url = search ? `${CONNECTIONS_PATH}?${search}` : CONNECTIONS_PATH;
  // 同 goConnectionsFromSources：白名单裁决集中在 postCrossModuleNavToHost
  postCrossModuleNavToHost(url);
  navigate(url);
}

/*
 * 2026-11-21 板块信息打通：三条新动线的出口（配置中心↔资源/连接中心、Sources→
 * 资源中心）。与 goConnectionsFromSources / goConnectionsFromPlatformLinks 同一条
 * 双轨：postMessage 请门户切 tab 并透传 query + shim navigate 兜底。
 */

/**
 * 资源中心 URL 组装（带 from 返回条）：筛选走 serializeResourceQueryForNav
 * （q/env/product/type/source 裸参，接收端 parseLocatorQuery 全认）；from 过
 * normalizeFromTarget 同一套安全校验后以裸 `from` 追加——与连接中心的 from 参数
 * 同名同形。资源页侧消费已接线（infra-resource-from-banner 自有类渲染来源条）——
 * **from 键刻意不进 usePageUrlParamSync 认领集**（ResourceLocatorPage 头注释有先例：
 * 认领后首轮回写即把 from 从 URL 抹掉，回不去原页），见该页的裁决记录。
 */
function buildResourceLocatorUrl(
  query: InfrastructureResourceQuery,
  from: ConnectionNavFrom,
): string {
  const params = new URLSearchParams(serializeResourceQueryForNav(query));
  const safeFrom = normalizeFromTarget(from);
  if (safeFrom) {
    params.set('from', JSON.stringify(safeFrom));
  }
  const merged = params.toString();
  return merged ? `${RESOURCE_LOCATOR_PATH}?${merged}` : RESOURCE_LOCATOR_PATH;
}

/*
 * 2026-11-21 R161 板块打通（波8·B3 from 往返环通用化）：from 参数的**消费端**
 * 构造器。往返环此前只有半圈——构造端（buildConnectionUrlQuery /
 * buildResourceLocatorUrl）早已带 from，连接中心也消费（ConnectionPageChrome
 * 来源条），唯独资源中心只带不收。本节补齐通用消费件，页面接线（ResourceLocatorPage
 * 挂载懒初始化读一次 + usePageUrlParamSync 认领 'from' 键 + 来源条渲染）归 B3
 * 工蚁——本文件只负责把「解析 + 标题」两件纯函数造好，接线时零逻辑改动。
 */

/**
 * 资源中心 URL 里 from 参数的解析（B3 往返环消费端入口）：复用 parseFromParam
 * 的全套安全校验（坏 JSON / 非 `/` 开头 / `//` 协议相对 / 含 `#` 的 path 一律
 * 丢弃返回 undefined），筛选字段的解析不受影响——资源页接线时与本函数并行取
 * parseLocatorQuery 的结果即可，两者认的键集不相交（'from' vs 筛选白名单）。
 */
export function parseResourceLocatorFrom(search: string): ConnectionNavFrom | undefined {
  return parseFromParam(new URLSearchParams(search).get('from'));
}

/**
 * 已注册 from 值（path）→ 来源条标题。**键集就是「已注册 from 值」的单一真相源**：
 * 新增跨模块出口（goXxxFromYyy 系）登记了新 from.path 时必须同步补映射，漏登记
 * 由 crossModuleNavA3.test.ts 钉住（对 FROM_TARGET_PATHS 逐一断言有非兜底标题）。
 * CONNECTIONS_PATH 当前没有产生点（连接中心不出 from 指向自己），登记是为对称
 * 完备——未来连接页出线到资源中心时零改动可用。
 */
const FROM_PATH_TITLES: Record<string, string> = {
  [RESOURCE_LOCATOR_PATH]: '来自资源中心',
  [CONNECTIONS_PATH]: '来自连接中心',
  [SOURCES_PATH]: '来自接入与规则',
  [PLATFORM_LINKS_PATH]: '来自平台链接',
  [CONFIG_CENTER_PATH]: '来自服务配置中心',
};

/** 已注册 from 值全集（spec 钉映射完整性的遍历源）。 */
export const FROM_TARGET_PATHS: readonly string[] = Object.keys(FROM_PATH_TITLES);

/**
 * 来源条标题动态化（B3）：`from → 「来自资源中心」「来自服务配置中心」…`。
 * 消费方（ConnectionPageChrome 来源条、B3 工蚁接线的资源中心来源条）用它替代
 * 硬编码前缀——此前连接中心来源条固定写「来自资源：」，配置中心/平台链接跳来
 * 时会被读成「来自资源：服务配置」，语义错位。未注册 path（未来新增出口漏登记）
 * 回退 `来自${label}` 拼装：标题仍诚实可读，spec 另行钉住已注册值不落兜底。
 */
export function labelOfFrom(from: ConnectionNavFrom): string {
  return FROM_PATH_TITLES[from.path] ?? `来自${from.label}`;
}

/**
 * 配置中心→资源中心（正反向对称刀）：资源位置行早有「→配置中心」深链
 * （cc-ns/cc-group/cc-kw），反向缺失——配置行右键补「在资源中心检索」。keyword 取
 * dataId 原样作 q 子串：*_conn 类配置的 dataId（xxx_conn.properties）即资源目录里
 * 该位置的连接配置锚点；非连接类配置命不中属预期——入口全行都给（不搞类型判断，
 * 命中与否由用户在落点自判）。from 固定服务配置页。
 */
export function goResourceLocatorFromConfigCenter(
  dataId: string,
  navigate: (path: string) => void,
  options?: { openKey?: string; env?: string },
): void {
  const keyword = (dataId ?? '').trim();
  const baseUrl = buildResourceLocatorUrl(
    keyword ? { keyword } : {},
    { path: CONFIG_CENTER_PATH, label: '服务配置' },
  );
  const openKey = (options?.openKey ?? '').trim();
  const envRaw = (options?.env ?? '').trim();
  const env = envRaw ? catalogEnvironmentOf(envRaw) : '';
  let url = baseUrl;
  if (openKey || env) {
    const [pathPart, queryPart = ''] = baseUrl.split('?');
    const params = new URLSearchParams(queryPart);
    if (openKey) {
      params.set('openKey', openKey);
    }
    if (env) {
      params.set('env', env);
    }
    const nextQuery = params.toString();
    url = nextQuery ? `${pathPart}?${nextQuery}` : pathPart;
  }
  // RESOURCE_LOCATOR_PATH 原本就在 postCrossModuleNavToHost 白名单内
  postCrossModuleNavToHost(url);
  navigate(url);
}

/*
 * 2026-11-22 配置中心 from 往返环（消费端 + 构造端收口）：
 * 资源→配置（ResourceLocatorPage 刀4 经 connectionConfigProfileUrl）与连接→配置
 * （connectionColumnRenderers W3）此前都只带 cc-ns/cc-group/cc-kw、不带 from——
 * 配置页作为跳转目标无返回条。本节补两件：
 * ① parseConfigCenterFrom：配置页 URL 里 from 参数的解析（parseFromParam 全套安全
 *    校验复用——坏 JSON / 非法 path 一律丢弃，cc-* 筛选深链参数互不受影响）；
 * ② buildConfigCenterUrl：带 from 的配置中心深链唯一构造器（cc-* 三键 + from JSON），
 *    生产方（connectionConfigProfileUrl 等）经它收口，参数名/编码口径不再各拼一份。
 */

/** 配置中心 URL 里 from 参数的解析（from 往返环消费端入口；安全校验同 parseFromParam）。 */
export function parseConfigCenterFrom(search: string): ConnectionNavFrom | undefined {
  return parseFromParam(new URLSearchParams(search).get('from'));
}

/**
 * 构造带筛选与 from 返回条的配置中心深链：`/config-center?cc-ns=&cc-group=&cc-kw=&from=`。
 * 坐标可空（空 = 不带该键，接收端 readConfigCenterUrlState 对缺省键保持现状）；
 * from 过 normalizeFromTarget 安全校验后以裸 `from`（JSON）追加——与连接/资源中心的
 * from 参数同名同形。from 是 UI 元信息，绝不会被 readConfigCenterUrlState 认进筛选态。
 */
export function buildConfigCenterUrl(input: {
  namespaceId?: string | null;
  group?: string | null;
  keyword?: string | null;
  from?: ConnectionNavFrom;
}): string {
  const params = new URLSearchParams();
  const namespaceId = (input.namespaceId ?? '').trim();
  if (namespaceId) {
    params.set('cc-ns', namespaceId);
  }
  const group = (input.group ?? '').trim();
  if (group) {
    params.set('cc-group', group);
  }
  const keyword = (input.keyword ?? '').trim();
  if (keyword) {
    params.set('cc-kw', keyword);
  }
  const from = normalizeFromTarget(input.from);
  if (from) {
    params.set('from', JSON.stringify(from));
  }
  const query = params.toString();
  return query ? `${CONFIG_CENTER_PATH}?${query}` : CONFIG_CENTER_PATH;
}

/**
 * 配置中心→连接中心（规范化收口）：配置行右键「在连接中心查此 Data ID」此前拼裸
 * `/connections?c-q=`——路径不经 CONNECTIONS_PATH 约定、不带 from 返回条、不走
 * postMessage 双轨（IAB 嵌入下 iframe shim 跳转 query 会丢）。收口为本文件统一的
 * 双轨出口；c-q 子串约定与 dataId 取值不变（接收端行为零变化，只补 from）。
 */
export function goConnectionsFromConfigCenter(
  dataId: string,
  navigate: (path: string) => void,
): void {
  const keyword = (dataId ?? '').trim();
  const search = buildConnectionUrlQuery({
    ...(keyword ? { keyword } : {}),
    from: { path: CONFIG_CENTER_PATH, label: '服务配置' },
  });
  const url = search ? `${CONNECTIONS_PATH}?${search}` : CONNECTIONS_PATH;
  postCrossModuleNavToHost(url);
  navigate(url);
}

/**
 * Sources→资源中心：来源行此前只有→连接中心一条出线；「这个来源扫描出了哪些资源」
 * 是接入方调试 SPI 时的天然问题。sourceIds=该源 id 经 `source` 参数透传（接收端
 * parseLocatorQuery 的多源动态白名单认，形状校验恰好覆盖 24 位 hex 的 sourceId）。
 * from 固定 SOURCES_PATH + 「接入与规则」（与 goConnectionsFromSources 同一 label）。
 */
export function goResourceLocatorFromSources(
  sourceId: string,
  navigate: (path: string) => void,
): void {
  const trimmed = (sourceId ?? '').trim();
  const url = buildResourceLocatorUrl(
    trimmed ? { sourceIds: [trimmed] } : {},
    { path: SOURCES_PATH, label: '接入与规则' },
  );
  postCrossModuleNavToHost(url);
  navigate(url);
}

/*
 * 2026-11-21 R187/R188 板块信息打通（波10）：平台链接板块的出线第三口 + 入线成环。
 * 出线：goResourceLocatorFromPlatformLinks（卡片「看该环境的资源」）；入线：
 * buildPlatformLinksUrl（连接中心面板「打开平台链接页」裸跳收编为 ?env= 深链，
 * 接收端 PlatformLinksPage 挂载懒初始化 + usePageUrlParamSync 二次进入重读——
 * 与 ?q= 同一条接线）。平台链接由此从「只出不进」变成有出有进的闭环板块。
 */

/**
 * 平台链接→资源中心（第三口，对称「看该环境的连接」）：该环境有哪些资源此前要
 * 自己去资源中心重筛。env 经 catalogEnvironmentOf 归一（平台/连接侧 prd/production
 * 变体并存，资源目录只认 prod/dev/qa/uat——resourceQueryFromConnection 的既有口径），
 * keyword 刻意不带（平台链接没有能命中资源目录的资源名词，带词必空筛——与
 * connectionQueryFromResourceGroup「逻辑资源不带关键词」同一裁决）。from 固定平台
 * 链接页，资源中心来源条（B3 已接线）可一键返回。空环境降级裸路径（跳全量）。
 */
export function goResourceLocatorFromPlatformLinks(
  environment: string | null | undefined,
  navigate: (path: string) => void,
): void {
  const trimmed = (environment ?? '').trim();
  // 复用 resourceQueryFromConnection：env 归一（prd/production→prod）在它内部完成
  const query = resourceQueryFromConnection(trimmed ? { environments: [trimmed] } : {});
  const url = buildResourceLocatorUrl(query, { path: PLATFORM_LINKS_PATH, label: '平台链接' });
  // RESOURCE_LOCATOR_PATH 原本就在 postCrossModuleNavToHost 白名单内
  postCrossModuleNavToHost(url);
  navigate(url);
}

/**
 * 构造带环境筛选的平台链接深链：`/infrastructure/platform-links?env=<enc>`。空/空白
 * 环境降级裸路径（跳全量列表而不是空筛）。env **原样透传、不归一**——跳转方
 * （连接中心面板的平台链接条目）带的 environment 就是平台链接登记时的原值，全等
 * 比对必然命中；跨值域归一反而制造「跳过去一片空白」的新死路。消费端
 * PlatformLinksPage 按大小写不敏感全等过滤 environment 字段。
 */
export function buildPlatformLinksUrl(environment?: string | null): string {
  const trimmed = (environment ?? '').trim();
  return trimmed ? `${PLATFORM_LINKS_NAV_PATH}?env=${encodeURIComponent(trimmed)}` : PLATFORM_LINKS_NAV_PATH;
}

/*
 * 2026-11-21 R161 板块打通（波8·B1 Sources 入线基建）：Sources 是全站唯一零入线
 * 板块——连接/资源/配置中心都有 `?参数` 深链（挂载懒初始化 + usePageUrlParamSync
 * 二次进入重读），Sources 只能从壳导航进、进来永远落在第一个来源。本节补
 * `/sources?source=<sourceId>` 深链的构造/解析纯函数：参数名 `source` 与资源中心
 * 的来源筛选同键同名（serializeResourceQueryForNav 的 source 裸参），两端语义
 * 一致——「按来源定位」，共享链接的人不需要学第二套参数名。
 */

/** Sources 页深链认领键集（usePageUrlParamSync 的 keys 入参；键集契约由 spec 钉住）。 */
export const SOURCES_URL_KEYS: readonly string[] = ['source'];

/** sourceId 形状校验：与资源中心 parseLocatorQuery 的 source 动态白名单同一口径
 *  （[A-Za-z0-9._-]{1,64}，sourceId 24 位 hex 天然匹配）——两端认的值域一致，
 *  坏值（注入串/超长）在解析口丢弃，不进 setSelectedId。 */
const SOURCE_ID_SHAPE = /^[A-Za-z0-9._-]{1,64}$/;

/** 构造 Sources 深链：`/sources?source=<sourceId>`（预选该来源）。空值降级裸路径。 */
export function buildSourcesUrl(sourceId: string): string {
  const trimmed = (sourceId ?? '').trim();
  return trimmed ? `${SOURCES_PATH}?source=${encodeURIComponent(trimmed)}` : SOURCES_PATH;
}

/** 解析 Sources 深链的 source 参数：无参数/形状不合法返回 null（消费端保持现状，
 *  不误选、不报错）。SOURCES_PATH 在 postCrossModuleNavToHost 白名单内，构造端
 *  的双轨跳转（postMessage + shim navigate）与其它板块出口同款，由调用方自理。 */
export function parseSourcesSourceParam(search: string): string | null {
  const raw = (new URLSearchParams(search).get('source') || '').trim();
  if (!raw || !SOURCE_ID_SHAPE.test(raw)) {
    return null;
  }
  return raw;
}

/*
 * 2026-11-21 R161 板块打通（波8·B5 mcp-args 预填统一构造器）：跨板块跳 MCP 接入页
 * 并预填工具 + 参数的深链，此前只有 McpAccessPage 内部一处（05 审计「带参重试」
 * replayCallFromAudit）手拼 URL——其它消费点（连接中心「用 MCP 查询」带
 * connectionId、后续 ConfigCenterPage/ResourceLocatorPage 的接线）各拼一份迟早
 * 编码口径漂移。本函数收口为唯一构造器，复用 McpAccessPage 已验证的通道语义
 * （只读参考其 consumeMcpDeepLink/replayCallFromAudit，不改该页）：
 * `/mcp?mcp-tool=<enc>&mcp-args=<enc json>[&mcp-args-trunc=1]`——args 是
 * Record<string,string>，JSON.stringify 后整体 encodeURIComponent；超长截断到
 * 合法百分号边界（结尾半个转义序列会让解码吃进字面 %）并附 mcp-args-trunc=1，
 * 接收端黄条如实说明「被截过」。截断上限 2000 与 McpAccessPage 的
 * REPLAY_ARGS_URL_LIMIT 同值（字面量 + 注释锚定，改上限两处同步——该页不可
 * 反向 import 本模块的页面组件，与 withPageSizeParam 同款先例）。
 * ConfigCenterPage / ResourceLocatorPage 两处消费点的接线归后续工蚁。
 */

/** mcp-args 深链的 URL 长度上限（与 McpAccessPage.REPLAY_ARGS_URL_LIMIT 同值锚定）。 */
const MCP_QUERY_ARGS_URL_LIMIT = 2000;

/** 构造带工具与参数预填的 MCP 深链。toolName 为空降级裸 /mcp（无落点的预填
 *  会被接收端整段忽略，不如不带）；args 空对象仍携带（`{}` 落进 02 重放框，
 *  用户可编辑补真值——「带着结构来」正是预填的意义）。 */
export function buildMcpQueryUrl(toolName: string, args: Record<string, string>): string {
  const tool = (toolName ?? '').trim();
  if (!tool) {
    return MCP_ACCESS_PATH;
  }
  const raw = JSON.stringify(args ?? {});
  let encoded = encodeURIComponent(raw);
  let truncated = false;
  if (encoded.length > MCP_QUERY_ARGS_URL_LIMIT) {
    encoded = encoded.slice(0, MCP_QUERY_ARGS_URL_LIMIT).replace(/%[0-9A-Fa-f]?$/, '');
    truncated = true;
  }
  return `${MCP_ACCESS_PATH}?mcp-tool=${encodeURIComponent(tool)}&mcp-args=${encoded}${truncated ? '&mcp-args-trunc=1' : ''}`;
}

/** 从连接记录推导「到资源中心找同资源」的筛选条件。 */
export function resourceQueryFromConnection(input: {
  keyword?: string | null;
  environments?: string[] | null;
  productTypes?: string[] | null;
  resourceTypes?: string[] | null;
}): InfrastructureResourceQuery {
  const query: InfrastructureResourceQuery = { pageNum: 1, pageSize: 20 };
  // 环境值域规范化：连接侧环境保留原始值（prd/prod/production 三变体并存），
  // 资源目录只认 prod/dev/qa/uat——不归一的话 env=prd 的过滤必然空结果且无解释
  const environments = collectValues(input.environments)?.map(catalogEnvironmentOf);
  if (environments) {
    query.environments = environments;
  }
  const productTypes = collectValues(input.productTypes);
  if (productTypes) {
    query.productTypes = productTypes as InfrastructureProductType[];
  }
  const resourceTypes = collectValues(input.resourceTypes);
  if (resourceTypes) {
    query.resourceTypes = resourceTypes as InfrastructureResourceQuery['resourceTypes'];
  }
  const keyword = (input.keyword || '').trim();
  if (keyword) {
    query.keyword = keyword;
  }
  return query;
}

/**
 * 连接侧环境值 → 资源目录值域（prod/dev/qa/uat）。目录侧枚举是闭集：
 * 值域外的（如未来新环境别名）原样返回，交由后端裁决。
 */
export function catalogEnvironmentOf(environment: string | null | undefined): string {
  const value = (environment || '').trim();
  if (value === 'prd' || value === 'production') {
    return 'prod';
  }
  return value;
}

/** 把资源中心筛选条件序列化为其自身可解析的 URL query（复用资源中心约定）。 */
export function serializeResourceQueryForNav(query: InfrastructureResourceQuery): string {
  const params = new URLSearchParams();
  const keyword = (query.keyword || '').trim();
  if (keyword) {
    params.set('q', keyword);
  }
  RESOURCE_URL_FIELDS.forEach(({ key, param }) => {
    const values = collectValues(query[key] as string[] | undefined);
    if (values) {
      params.set(param, values.join(','));
    }
  });
  return params.toString();
}

/** 连接中心跳转资源中心：返回带筛选 query 的目标路径。 */
export function buildConnectionToResourceUrl(
  input: Parameters<typeof resourceQueryFromConnection>[0],
): string {
  const query = resourceQueryFromConnection(input);
  const search = serializeResourceQueryForNav(query);
  return search ? `${RESOURCE_LOCATOR_PATH}?${search}` : RESOURCE_LOCATOR_PATH;
}
