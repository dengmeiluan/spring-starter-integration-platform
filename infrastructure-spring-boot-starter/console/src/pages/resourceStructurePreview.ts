import type { InfrastructureResourceGroupVO } from '../api/infrastructure';

/**
 * Plan2-D2：抽屉「结构预览」视图模型。
 *
 * 字段表从 5 列横排表格改为纵向列表：字段名等宽 + 类型灰色后缀 + 主键/索引角标；
 * 保留「表格视图」开关给需要横向比对的重度用户（切换是纯视图态，不回读后端）。
 * 主键/索引角标由索引列成员关系推导（列在主键索引里 = 主键；出现在任何索引 = 有索引），
 * 数据只来自既有 tableMetadata，不新增请求。
 */

export interface StructureColumn {
  name: string;
  type?: string | null;
  length?: number | null;
  nullable?: boolean | null;
  comment?: string | null;
}

export interface StructureIndex {
  name: string;
  primary?: boolean | null;
  unique?: boolean | null;
  columns?: string[] | null;
}

export interface StructurePreviewItem {
  key: string;
  name: string;
  /** 类型含长度后缀（varchar(64)），渲染为灰色后缀。 */
  typeText: string;
  nullable: boolean;
  comment: string;
  primaryKey: boolean;
  indexed: boolean;
  /** 角标文案：主键 / 索引（主键行不再重复标「索引」）。 */
  badges: string[];
}

function typeTextOf(column: StructureColumn): string {
  const base = (column.type || '').trim();
  const length = typeof column.length === 'number' && column.length > 0
    ? `(${column.length})` : '';
  return `${base}${length}`;
}

export function structurePreviewItems(
  columns: readonly StructureColumn[],
  indexes: readonly StructureIndex[] | null | undefined,
): StructurePreviewItem[] {
  const indexColumns = new Set<string>();
  let primaryColumns = new Set<string>();
  (indexes || []).forEach((index) => {
    (index.columns || []).forEach((name) => {
      indexColumns.add(name);
      if (index.primary) {
        primaryColumns.add(name);
      }
    });
  });
  primaryColumns = primaryColumns || new Set<string>();
  return columns.map((column) => {
    const primaryKey = primaryColumns.has(column.name);
    const indexed = indexColumns.has(column.name);
    const badges = [
      primaryKey ? '主键' : '',
      !primaryKey && indexed ? '索引' : '',
    ].filter(Boolean);
    return {
      key: column.name,
      name: column.name,
      typeText: typeTextOf(column),
      nullable: column.nullable !== false,
      comment: (column.comment || '').trim(),
      primaryKey,
      indexed,
      badges,
    };
  });
}

export type StructureViewMode = 'preview' | 'table';

/** 视图切换的合法值收敛（URL/状态恢复的防御口径）。 */
export function normalizeStructureView(value: string | null | undefined): StructureViewMode {
  return value === 'table' ? 'table' : 'preview';
}

export type _Unused = InfrastructureResourceGroupVO;
