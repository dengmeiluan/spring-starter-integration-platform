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
 */
export const RESOURCE_DEFAULT_COLUMNS: ColumnDef[] = [
  { key: 'resourceName', title: '资源名称', width: 240, visible: true, fixed: 'left' },
  { key: 'resourceType', title: '资源类型', width: 150, visible: true },
  { key: 'productType', title: '产品', width: 170, visible: true },
  { key: 'environments', title: '环境', width: 190, visible: true },
  // 2026-11-22 V21：负责人列（用户标注，search 出参随行回填）。默认显示、可经列
  // 偏好关闭（存量 hidden 里没有该键 → mergeTablePrefs 判定 visible，新列对老用户
  // 默认点亮）；窄档 compact 列集不含（身份+状态四列优先）。
  { key: 'ownerName', title: '负责人', width: 110, visible: true },
  { key: 'parentPaths', title: '库/Schema', width: 170, visible: true },
  { key: 'instanceCount', title: '实例数', width: 100, visible: true },
  { key: 'catalogStatus', title: '目录状态', width: 130, visible: true },
  { key: 'structureStatus', title: '结构状态', width: 130, visible: true },
  { key: 'lastSeenAt', title: '最近发现', width: 190, visible: true },
];

export { widthOf };

export const mergeResourceTablePrefs = (raw: string | null): TablePrefs =>
  mergeTablePrefs(RESOURCE_DEFAULT_COLUMNS, raw);
