import { type SortKind } from '../../components/console/tableKit';
import type { InfrastructureConnectionOptionsVO, InfrastructureConnectionVO } from '../../api/infrastructure';
import { connectionCopyFieldOptions } from './connectionTableActions';
import { canReveal } from './connectionsView';
import { CONNECTION_DEFAULT_PAGE_SIZE } from './connectionPager';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';
import { CONNECTION_URL_FIELDS } from '../../pages/crossModuleNav';
import { type ConnectionSortField } from './connectionColumns';
import { MASKED_SECRET } from '../../pages/secretVisibility';
import { MASK_PATTERN, SECRET_FIELD_PATTERN, connectivityTone } from './connectionPagePresentation';


export const EMPTY_OPTIONS: InfrastructureConnectionOptionsVO = {
  regions: [],
  instances: [],
  namespaces: [],
  groups: [],
  categories: [],
  productTypes: [],
  environments: [],
  providerTypes: [],
  architectureTypes: [],
  accessModes: [],
  parseStatuses: [],
  connectivityStatuses: [],
  exportFormats: [],
};

// 常量/选项/颜色/reveal-copy 文案等纯展示助手已下沉至
// features/connections/connectionPagePresentation（无跨模块运行时依赖，便于单测）。
/* 2.0.31 潜伏修复：2.0.21 的「只读验证并解锁」CTA 引用了本文件从未声明的
   CONFIG_PERMISSION（vite 不做类型检查未暴露；tsc 检出）——打开 PENDING_PROOF
   连接的「数据库与客户端」tab 即 ReferenceError 白屏。与页面其余配置钮同权限位。 */
export const CONFIG_PERMISSION = 'infra:connection:config';
/**
 * 2.0.51：刷新来源触发全量发现+快照轮转+验证，服务端已收紧为专属 refresh 权限
 * （宿主仅授超级管理员）；前端同权限门控可见性——无权者不渲染刷新入口。
 */
export const REFRESH_PERMISSION = 'infra:connection:refresh';
export const CONNECTION_COPY_FIELD_OPTIONS = connectionCopyFieldOptions();

/**
 * 2026-11-19 R65 通用状态圆点批接：验证历史连通性标签只靠 SemanticTag 文字色承载，
 * 红绿色盲两态不可辨——值前补 .infra-dot 圆点做冗余色标（色与文字同走 connectivityTone；
 * info/neutral 非告警色走基础类灰档）。类名拼装/渲染统一走 components/infraDot + StatusDot。
 */
export function connectivityDotTone(status: string): string {
  const tone = connectivityTone(status);
  return tone === 'success' ? 'ok' : tone === 'warning' ? 'warn' : tone === 'error' ? 'err' : '';
}


export function maskedDetailValue(record: InfrastructureConnectionVO, field: string, value: string) {
  if (
    canReveal(record, field)
    || SECRET_FIELD_PATTERN.test(field)
    || MASK_PATTERN.test(value.trim())
  ) {
    return MASKED_SECRET;
  }
  return value || '-';
}

// revealLabel / copyLabel / 状态颜色助手已下沉至 connectionPagePresentation。

// VERIFICATION_FAILED_CONNECTIVITY_STATUSES / ANT_TABLE_INJECTED_COLUMN_WIDTH 已下沉至
// connectionPagePresentation（只读验证失败口径与表格注入列宽常量的单点）。

// W3：服务端支持的数组筛选字段（六类 regions/instances/namespaces/groups/accessModes/
// exportFormats 服务端不下推，入口退役——信息仍在列与抽屉中）。
export type ConnectionArrayFilterField =
  | 'environments'
  | 'providerTypes'
  | 'architectureTypes'
  | 'productTypes'
  | 'parseStatuses'
  | 'connectivityStatuses'
  | 'credentialStatuses';

// 凭据状态筛选：下推列 credential_status 的值域=验证证明枚举（与后端
// InfrastructureFacetValueRebuilder 的中文表逐字一致）——二百九十八批修正：
// 此前值域错位成凭据列呈现枚举（ACTIONABLE 等），筛选恒空且下拉裸英文。
export const CREDENTIAL_STATUS_FILTER_OPTIONS: Array<{ label: string; value: string }> = [
  { label: '权限未验证', value: 'UNPROVEN' },
  { label: '已验证只读', value: 'PROVEN_OBSERVE_ONLY' },
  { label: '已验证可写', value: 'PROVEN_READ_WRITE' },
  { label: '权限无法验证', value: 'UNVERIFIABLE' },
  { label: '已验证可达', value: 'PROVEN_REACHABLE' },
  { label: '生产待只读预检', value: 'UNPROVEN_PRECHECK' },
  { label: '验证未通过·不可达', value: 'UNPROVEN_UNREACHABLE' },
];
export const CREDENTIAL_STATUS_LABELS: Record<string, string> = Object.fromEntries(
  CREDENTIAL_STATUS_FILTER_OPTIONS.map((option) => [option.value, option.label]),
);

// W3：服务端排序（sortBy 白名单 name/verifiedAt/latency 由后端约束）。前端只持
// 状态并映射 sortBy/sortOrder；列头 sorter 布尔形式，排序变更回第一页并重载。
export type TableSortState = {
  field: ConnectionSortField;
  order: 'ascend' | 'descend';
};
export const TABLE_SORT_FIELD_LABELS: Record<TableSortState['field'], string> = {
  name: '连接名',
  verifiedAt: '最近验证',
  latency: '最近延迟',
};
// 列 key → sortBy 白名单字段（'verified' 列对应投影列 verified_at）。
// latency 为后端-only 排序能力（UI 无入口，12 列定义中无「最近延迟」列）；
// 如需入口在隐藏列加「最近延迟」列并挂 sorter。
export const TABLE_SORT_KIND: Record<TableSortState['field'], SortKind> = {
  name: 'text',
  verifiedAt: 'time',
  latency: 'number',
};
/** 列 key→排序字段映射的唯一来源在列构建处（受控 sortOrder 点亮同用一份）。 */

/** 前序列表请求被新请求 abort 时的哨兵：axios CanceledError 经拦截器已丢失 code，
 * 在 fetcher 包装层判 signal.aborted 后抛出，页面静默让位（loading 保持，新请求在途）。 */
export class CancelledListLoad extends Error {
  constructor() {
    super('connections page load superseded');
    this.name = 'CancelledListLoad';
  }
}

// W3 规格D6：密度与列可见性持久化键（读写由组件层做，merge 纯函数在 connectionTablePrefs）。
// 2.0.53 bump v2：architecture 转默认隐藏（与架构分段器信息重复），旧 v1 存量 hidden
// 数组不含该默认会被 merge 还原成可见——键版本切割，列偏好重新沉淀。
export const TABLE_PREFS_STORAGE_KEY = 'infra.conn.tablePrefs.v2';

// 2.0.18 产品化分页：默认 100 条/页，档位 100/200/500/1000；选择持久化到
// localStorage（与表格密度/列偏好同策略），非法存量值回默认。
// 2.0.19：URL size 参数（与资源中心对齐，分享/刷新不丢）优先级最高：
// URL 显式意图 > 本机偏好 > 默认。
export const CONNECTION_PAGE_SIZE_STORAGE_KEY = 'infra.conn.pageSize.v1';
export const CONNECTION_PAGE_SIZE_OPTIONS = [100, 200, 500, 1000] as const;

/* KeepAlive 二次进入 URL 重读（usePageUrlParamSync）：本页认领键集 = parseConnectionUrlQuery
   认的键——筛选白名单 CONNECTION_URL_FIELDS 的参数名 + 关键词 c-q。from 是首跳来源条
   元信息、page/size 由挂载路径各自消费，均不进键集（键集漂移由 usePageUrlParamSync.test.ts
   契约钉住）。 */
export const CONNECTION_URL_KEYS = [...CONNECTION_URL_FIELDS.map(({ param }) => param), 'c-q'];

const isValidPageSize = (value: number): boolean =>
  (CONNECTION_PAGE_SIZE_OPTIONS as readonly number[]).includes(value);

const readPersistedPageSize = (): number => {
  const raw = consolePrefsStorage.getItem(CONNECTION_PAGE_SIZE_STORAGE_KEY);
  const value = Number(raw);
  return isValidPageSize(value) ? value : CONNECTION_DEFAULT_PAGE_SIZE;
};

export const readInitialPageSize = (): number => {
  const raw = new URLSearchParams(window.location.search).get('size');
  if (raw) {
    const value = Number(raw);
    if (isValidPageSize(value)) {
      return value;
    }
  }
  return readPersistedPageSize();
};
