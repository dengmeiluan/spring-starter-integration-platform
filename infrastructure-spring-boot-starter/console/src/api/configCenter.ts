import request from './request';

/**
 * 服务配置中心 API 客户端。
 *
 * 与连接中心**刻意分开**：连接中心列的是「解析出来的连接」，这里列的是「配置文件本身」。
 * 前缀 `/config-center` 独立于连接中心，两边的权限点也不同
 * （`infra:config:view` vs `infra:connection:view`）——能看连接不等于能看配置原文。
 *
 * 注意：`request` 的响应拦截器已经把 `{code,data}` 解包成 `data` 本身，
 * 这里**不要再读一层 `.data`**（读了会得到 undefined，页面表现为「永远没有数据」）。
 */

/** 可见命名空间；scope 让调用方知道拿到的是全集还是子集。 */
export interface ConfigNamespace {
  namespaceId: string;
  namespaceName: string;
  environment: string | null;
  /** 可见配置文件条数；-1 表示不可知（不是 0——0 会被读成「没有配置」）。 */
  configCount: number;
  scope: 'REGISTERED' | 'ALL';
}

/** 一条配置文件（Data ID）。 */
export interface ConfigEntry {
  dataId: string;
  group: string;
  format: string;
  publicGroup: boolean;
  /** 未知大小时为 null，不编造 0。 */
  sizeBytes: number | null;
}

/** 单份配置原文。 */
export interface ConfigContent {
  namespaceId: string;
  group: string;
  dataId: string;
  format: string;
  content: string;
  sizeBytes: number;
  /** 为真表示 content 已被截断，界面必须明示。 */
  truncated: boolean;
  publicGroup: boolean;
  /**
   * 为真表示内容已脱敏：生产命名空间下账号/密钥类键的值被服务端打码为 `******`。
   *
   * 界面必须明示——否则读者会把 `******` 当成真实配置内容去比对。
   */
  masked?: boolean;
}

const BASE = '/infrastructure/config-center';

/** 对比结果的一行（并排展示）。left/right 为 null 表示该侧没有这一行。 */
export interface ConfigDiffLine {
  kind: 'SAME' | 'ADDED' | 'REMOVED' | 'CHANGED';
  leftNumber: number;
  rightNumber: number;
  left: string | null;
  right: string | null;
}

/**
 * 跨环境对比结果。
 *
 * `paired=false` 表示**没配上对**——界面必须说「未配对」，
 * 绝不能渲染成「无差异」（那会让用户以为比过了、两边一样）。
 */
export interface ConfigDiff {
  paired: boolean;
  pairingRule: 'EXACT' | 'ENVIRONMENT_NORMALIZED' | 'MANUAL' | 'NONE';
  leftNamespaceId: string;
  leftEnvironment: string | null;
  leftGroup: string;
  leftDataId: string;
  rightNamespaceId: string;
  rightEnvironment: string | null;
  rightGroup: string;
  rightDataId: string | null;
  addedLines: number;
  removedLines: number;
  changedLines: number;
  identical: boolean;
  truncated: boolean;
  lines: ConfigDiffLine[];
}

export async function listConfigNamespaces(): Promise<ConfigNamespace[]> {
  // 响应拦截器已把 `{code,data}` 解包成 data 本身，所以这里用 `get<unknown, T>` 直接声明
  // 解包后的类型（与 api/infrastructure.ts 的写法一致）。此前的 `(data ?? []) as T`
  // 是把 AxiosResponse 硬转成数组——tsc 会报 TS2352，只是构建不跑类型检查所以一直没被拦。
  const data = await request.get<unknown, ConfigNamespace[]>(`${BASE}/namespaces`);
  return data ?? [];
}

export async function listConfigEntries(params: {
  namespaceId: string;
  group?: string;
  keyword?: string;
  pageNum: number;
  pageSize: number;
}): Promise<{ records: ConfigEntry[]; total: number }> {
  const data = await request.get(`${BASE}/configs`, {
    params: {
      namespaceId: params.namespaceId,
      ...(params.group ? { group: params.group } : {}),
      ...(params.keyword ? { keyword: params.keyword } : {}),
      pageNum: params.pageNum,
      pageSize: params.pageSize,
    },
  });
  const body = (data ?? {}) as { records?: ConfigEntry[]; total?: number };
  return {
    records: body.records ?? [],
    total: Number(body.total ?? 0),
  };
}

/**
 * 跨命名空间的分组索引（服务端缓存 60s）。
 *
 * <p>这是「服务端 group 索引」的消费端：前端不再把各命名空间配置全量拉到浏览器过滤
 * （qa/uat/prd 合计约 1351 条），换关键字也不必重拉。索引非实时——每条带
 * `staleAfterMillis`，界面需要如实说明"结果有多新"。
 *
 * <p>语义边界：只匹配 **group 名**（不含 dataId）。要连 dataId 一起搜，仍需走配置列表接口。
 */
export async function listConfigGroups(keyword?: string): Promise<ConfigGroupRef[]> {
  const data = await request.get<unknown, ConfigGroupRef[]>(`${BASE}/groups`, {
    params: keyword && keyword.trim() ? { keyword: keyword.trim() } : {},
    timeout: 60_000,
  });
  return data ?? [];
}

export interface ConfigGroupRef {
  namespaceId: string;
  group: string;
  configCount: number;
  staleAfterMillis: number;
}
export async function getConfigContent(params: {
  namespaceId: string;
  group: string;
  dataId: string;
}): Promise<ConfigContent> {
  // 原文读取可能比普通列表慢：单独放宽超时。axios 全局默认 15s 先断的话，
  // 后端「数据面超时」的错误码永远到不了页面，用户看到的只是「网络异常」。
  return await request.get(`${BASE}/config`, {
    timeout: 60_000,
    params: {
      namespaceId: params.namespaceId,
      group: params.group,
      dataId: params.dataId,
    },
  }) as ConfigContent;
}

export async function diffConfig(params: {
  leftNamespaceId: string;
  leftGroup: string;
  leftDataId: string;
  rightNamespaceId: string;
  rightGroup?: string;
  /** 为空则让后端自动配对（严格同名 → 去环境前后缀） */
  rightDataId?: string;
}): Promise<ConfigDiff> {
  return await request.get(`${BASE}/diff`, {
    timeout: 60_000,
    params: {
      leftNamespaceId: params.leftNamespaceId,
      leftGroup: params.leftGroup,
      leftDataId: params.leftDataId,
      rightNamespaceId: params.rightNamespaceId,
      ...(params.rightGroup ? { rightGroup: params.rightGroup } : {}),
      ...(params.rightDataId ? { rightDataId: params.rightDataId } : {}),
    },
  }) as ConfigDiff;
}
