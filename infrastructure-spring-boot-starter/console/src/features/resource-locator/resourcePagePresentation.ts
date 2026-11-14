import type {
  InfrastructureConsolePageType,
  InfrastructureResourceGroupVO,
  InfrastructureResourceType,
} from '../../api/infrastructure';
import {
  catalogStatusPresentation,
  databaseColumnText,
  errorPresentation,
  productTypeLabel,
  resourceTypeLabel,
  structureStatusPresentation,
} from './resourceLocatorView.ts';

/**
 * 资源中心页的纯展示助手（无 React 依赖）——从 ResourceLocatorPage 下沉，
 * 便于单测与复用。Phase C 逐页拆分的资源侧第一步。
 */
export const displayValue = (value: string | number | null | undefined) => (
  value === null || value === undefined || value === '' ? '-' : String(value)
);

/* 二百四十四批·校准（「所见即所搜/所导」，es ResultTable 显示文本口径）：
   格式化列的扫描/导出文本与其 render 展示文案同源——此前扫原始值，
   用户照着页面上的「索引 / 无需结构比对 / 目录已发现」搜不到任何行。
   键缺省=该列无格式化分歧，回退原始值（时间列保留 ISO 可搜可用）。 */
export const RESOURCE_COLUMN_SEARCH_TEXT: Record<string, (record: InfrastructureResourceGroupVO) => string> = {
  resourceName: (r) => displayValue(r.resourceName),
  resourceType: (r) => resourceTypeLabel(r.resourceType),
  productType: (r) => productTypeLabel(r.productType),
  environments: (r) => (r.environments ?? []).join(' '),
  parentPaths: (r) => databaseColumnText(r),
  catalogStatus: (r) => catalogStatusPresentation(r.catalogStatus).label,
  structureStatus: (r) => {
    if (r.structureStatus === 'STRUCTURE_DRIFT') return '结构漂移';
    if (!r.structureStatus) return '状态未上报';
    return structureStatusPresentation(r.structureStatus).label;
  },
};

export function consolePageType(resourceType: InfrastructureResourceType): InfrastructureConsolePageType {
  switch (resourceType) {
    case 'TOPIC':
    case 'CONSUMER_GROUP':
    case 'INDEX':
    case 'ALIAS':
    case 'DATA_STREAM':
      return resourceType;
    default:
      return 'INSTANCE';
  }
}

export function alertType(kind: ReturnType<typeof errorPresentation>['kind']) {
  return kind === 'forbidden' || kind === 'error' ? 'error' : 'warning';
}

/** 面板新鲜度：秒只在 1 分钟内出现，之后进分钟/小时/天（避免「23611 秒前」）。 */
export function panelAgeText(seconds: number | null): string | null {
  if (seconds == null) return null;
  if (seconds < 60) return `${seconds} 秒前生成`;
  if (seconds < 3600) return `${Math.round(seconds / 60)} 分钟前生成`;
  if (seconds < 86400) return `${Math.round(seconds / 3600)} 小时前生成`;
  return `${Math.round(seconds / 86400)} 天前生成`;
}
