// 记忆性第二批 #6（2026-09-04）：资源中心表格列显隐/密度记忆——泛化 tablePrefs 范式
// （core 在 features/tablePrefs.ts，连接中心同源）。storage key 走资源域命名空间。
// 资源名称/操作是结构列（fixed，行身份与行动作最小集），不进可隐藏集。
import {
  mergeTablePrefs,
  widthOf,
  type ColumnDef,
  type TablePrefs,
} from '../tablePrefs.ts';

export const RESOURCE_TABLE_PREFS_STORAGE_KEY = 'infra.locator.tablePrefs.v1';

/**
 * 与 ResourceLocatorPage 列装配层一一对应的可记忆列集（key=列 dataIndex/key）。
 * 宽度取装配层现值——prefs 的 width 不回写装配层（装配层是宽度的单一事实源）。
 *
 * 2026-11-27：本表曾与装配层写死的默认宽**双源**（240/150/170… vs 220/110/120…），
 * 且漏登记「成员数」——首次键盘调宽按本表算基宽，未操作列整表跳变。现两处同值，
 * 装配层也从本表取默认（`widthFor`），不再各写一份。
 */
export const RESOURCE_DEFAULT_COLUMNS: ColumnDef[] = [
  { key: 'resourceName', title: '资源名称', width: 220, visible: true, fixed: 'left' },
  { key: 'resourceType', title: '资源类型', width: 110, visible: true },
  // 2026-12-08：产品列 120→148 防 PolarDB PostgreSQL 截断；最近发现相对时间列 160→136 收紧让位。
  { key: 'productType', title: '产品', width: 148, visible: true },
  { key: 'environments', title: '环境', width: 150, visible: true },
  { key: 'parentPaths', title: '库/Schema', width: 150, visible: true },
  { key: 'instanceCount', title: '实例数', width: 90, visible: true },
  { key: 'physicalResourceCount', title: '成员数', width: 90, visible: true },
  { key: 'catalogStatus', title: '目录状态', width: 110, visible: true },
  { key: 'structureStatus', title: '结构状态', width: 110, visible: true },
  { key: 'lastSeenAt', title: '最近发现', width: 136, visible: true },
];

const RESTORED_COL_MIN_WIDTHS: Record<string, number> = {
  productType: 148,
};

export { widthOf };

export const mergeResourceTablePrefs = (raw: string | null): TablePrefs => {
  const merged = mergeTablePrefs(RESOURCE_DEFAULT_COLUMNS, raw);
  if (!merged.widths) {
    return merged;
  }
  let adjusted: Record<string, number> | null = null;
  for (const [key, floor] of Object.entries(RESTORED_COL_MIN_WIDTHS)) {
    const saved = merged.widths[key];
    if (typeof saved === 'number' && saved < floor) {
      adjusted = adjusted ?? { ...merged.widths };
      adjusted[key] = floor;
    }
  }
  return adjusted ? { ...merged, widths: adjusted } : merged;
};
