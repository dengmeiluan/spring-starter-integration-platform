/**
 * 结构变体间 diff（2026-11-21 波8 B3，任务7 纯前端）。
 *
 * <h3>为什么需要它</h3>
 * structureVariants 多变体（结构漂移）此前只能逐个切换看 DDL——「两个变体到底
 * 差在哪」要人肉记字段。本模块把两份表结构（InfrastructureTableMetadataVO 的
 * columns + indexes）对齐成逐字段差异行：字段名增删/类型变更/可空与备注变更
 * 各自着色，双选对比视图直接渲染。
 *
 * <h3>纯函数纪律</h3>
 * 无 React/运行时依赖（node:test 原生 type-stripping 直测，columnFunnelView
 * 同款惯例）；入参形态对齐 InfrastructureTableColumnVO 的可选字段（name/type/
 * nullable/comment），不 import antd 类型避免类型剥离负担。
 *
 * <h3>口径</h3>
 * - 对齐键 = 字段名（表内唯一，rowKey 同款）；
 * - type 判等用原值（`varchar(64)` 与 `varchar(128)` 是不同类型——长度变更
 *   也是结构漂移的一部分，不剥精度归并）；
 * - nullable/comment 的变更不改变「同字段」判定，只作为差异属性标注；
 * - 类型名大小写不敏感（PG 的 VARCHAR/varchar 同义）。
 */

/** 参与对比的字段最小形态（InfrastructureTableColumnVO 的结构子集）。 */
export interface StructureColumnLike {
  name: string;
  type?: string | null;
  nullable?: boolean | null;
  comment?: string | null;
}

/** 单字段差异行。 */
export interface StructureDiffRow {
  /** 字段名（两侧同名的对齐行/单侧新增删除行的名字）。 */
  name: string;
  /** added=B 侧独有（对 A 是新增）；removed=A 侧独有（对 B 是删除）；changed=两侧同名但属性不同；same=完全一致。（2026-11-21 兵蚁 P2-1：与实现/渲染「B 侧新增·A 侧独有」对齐订正） */
  kind: 'added' | 'removed' | 'changed' | 'same';
  /** A 侧类型（added/same/changed 有值；removed 为 null）。 */
  typeA: string | null;
  /** B 侧类型（removed/same/changed 有值；added 为 null）。 */
  typeB: string | null;
  /** 类型是否变更（kind=changed 且 typeA≠typeB 归一后）。 */
  typeChanged: boolean;
  /** 可空性是否变更（null 语义不比）。 */
  nullableChanged: boolean;
  /** 备注是否变更（null 与空串视为相同——备注缺席不是漂移）。 */
  commentChanged: boolean;
  /** 备注 A 侧值（差异 tooltip 用）。 */
  commentA: string | null;
  /** 备注 B 侧值。 */
  commentB: string | null;
}

const normalizeType = (value: string | null | undefined): string =>
  (value ?? '').trim().toLowerCase();

const normalizeComment = (value: string | null | undefined): string | null => {
  const text = (value ?? '').trim();
  return text ? text : null;
};

const nullableOf = (column: StructureColumnLike): boolean | null =>
  column.nullable == null ? null : Boolean(column.nullable);

/**
 * 两份字段清单的逐行 diff。行序稳定：先按 A 侧原序（B 侧独有字段按 B 侧原序
 * 缀尾）——保持表结构里字段的物理顺序，读者不必在差异视图里重新定位字段。
 */
export function diffStructureColumns(
  columnsA: readonly StructureColumnLike[] | null | undefined,
  columnsB: readonly StructureColumnLike[] | null | undefined,
): StructureDiffRow[] {
  const listA = columnsA || [];
  const listB = columnsB || [];
  const byNameB = new Map<string, StructureColumnLike>();
  for (const column of listB) {
    if (column && column.name) {
      byNameB.set(column.name, column);
    }
  }
  const seenA = new Set<string>();
  const rows: StructureDiffRow[] = [];
  for (const columnA of listA) {
    if (!columnA || !columnA.name) {
      continue;
    }
    seenA.add(columnA.name);
    const columnB = byNameB.get(columnA.name);
    if (!columnB) {
      rows.push({
        name: columnA.name,
        kind: 'removed',
        typeA: columnA.type ?? null,
        typeB: null,
        typeChanged: false,
        nullableChanged: false,
        commentChanged: false,
        commentA: normalizeComment(columnA.comment),
        commentB: null,
      });
      continue;
    }
    const typeA = columnA.type ?? null;
    const typeB = columnB.type ?? null;
    const typeChanged = normalizeType(typeA) !== normalizeType(typeB);
    const nullableA = nullableOf(columnA);
    const nullableB = nullableOf(columnB);
    const nullableChanged = nullableA !== null && nullableB !== null && nullableA !== nullableB;
    const commentA = normalizeComment(columnA.comment);
    const commentB = normalizeComment(columnB.comment);
    const commentChanged = commentA !== commentB;
    const changed = typeChanged || nullableChanged || commentChanged;
    rows.push({
      name: columnA.name,
      kind: changed ? 'changed' : 'same',
      typeA,
      typeB,
      typeChanged,
      nullableChanged,
      commentChanged,
      commentA,
      commentB,
    });
  }
  for (const columnB of listB) {
    if (!columnB || !columnB.name || seenA.has(columnB.name)) {
      continue;
    }
    rows.push({
      name: columnB.name,
      kind: 'added',
      typeA: null,
      typeB: columnB.type ?? null,
      typeChanged: false,
      nullableChanged: false,
      commentChanged: false,
      commentA: null,
      commentB: normalizeComment(columnB.comment),
    });
  }
  return rows;
}

/**
 * 差异摘要（对比视图标题行）：「3 处差异：1 新增 / 1 删除 / 1 变更」。
 * 零差异返回「两变体结构一致」——这是用户最想先看到的结论。
 */
export function structureDiffSummary(rows: readonly StructureDiffRow[]): string {
  const added = rows.filter((row) => row.kind === 'added').length;
  const removed = rows.filter((row) => row.kind === 'removed').length;
  const changed = rows.filter((row) => row.kind === 'changed').length;
  if (!added && !removed && !changed) {
    return '两变体结构一致';
  }
  return `${added + removed + changed} 处差异：${added} 新增 / ${removed} 删除 / ${changed} 变更`;
}

/** 参与对比的索引最小形态（InfrastructureTableIndexVO 的结构子集）。 */
export interface StructureIndexLike {
  name: string;
  primary?: boolean | null;
  unique?: boolean | null;
  columns?: readonly string[] | null;
  prefixLengths?: readonly (number | null)[] | null;
}

/** 单索引差异行。 */
export interface StructureIndexDiffRow {
  name: string;
  kind: 'added' | 'removed' | 'changed' | 'same';
  summaryA: string | null;
  summaryB: string | null;
  columnsA: string[];
  columnsB: string[];
  primaryChanged: boolean;
  uniqueChanged: boolean;
  columnsChanged: boolean;
}

const formatIndexColumns = (index: StructureIndexLike): string[] => {
  const cols = index.columns || [];
  const prefixes = index.prefixLengths || [];
  return cols.map((col, idx) => {
    const len = prefixes[idx];
    return typeof len === 'number' && Number.isFinite(len) && len > 0 ? `${col}(${len})` : col;
  });
};

export function formatStructureIndexSummary(index: StructureIndexLike | null | undefined): string | null {
  if (!index) return null;
  const tag = index.primary ? 'PRIMARY' : index.unique ? 'UNIQUE' : 'INDEX';
  const cols = formatIndexColumns(index);
  return `${tag} (${cols.join(', ')})`;
}

/** 两份索引清单的逐行 diff：按索引名对齐，对比主/唯一约束与列序（含前缀长度）。 */
export function diffStructureIndexes(
  indexesA: readonly StructureIndexLike[] | null | undefined,
  indexesB: readonly StructureIndexLike[] | null | undefined,
): StructureIndexDiffRow[] {
  const listA = indexesA || [];
  const listB = indexesB || [];
  const byNameB = new Map<string, StructureIndexLike>();
  for (const idx of listB) {
    if (idx && idx.name) {
      byNameB.set(idx.name, idx);
    }
  }
  const seenA = new Set<string>();
  const rows: StructureIndexDiffRow[] = [];
  for (const idxA of listA) {
    if (!idxA || !idxA.name) continue;
    seenA.add(idxA.name);
    const colsA = formatIndexColumns(idxA);
    const idxB = byNameB.get(idxA.name);
    if (!idxB) {
      rows.push({
        name: idxA.name,
        kind: 'removed',
        summaryA: formatStructureIndexSummary(idxA),
        summaryB: null,
        columnsA: colsA,
        columnsB: [],
        primaryChanged: false,
        uniqueChanged: false,
        columnsChanged: false,
      });
      continue;
    }
    const colsB = formatIndexColumns(idxB);
    const primaryChanged = Boolean(idxA.primary) !== Boolean(idxB.primary);
    const uniqueChanged = Boolean(idxA.unique) !== Boolean(idxB.unique);
    const columnsChanged = colsA.map((c) => c.toLowerCase()).join(',') !== colsB.map((c) => c.toLowerCase()).join(',');
    const changed = primaryChanged || uniqueChanged || columnsChanged;
    rows.push({
      name: idxA.name,
      kind: changed ? 'changed' : 'same',
      summaryA: formatStructureIndexSummary(idxA),
      summaryB: formatStructureIndexSummary(idxB),
      columnsA: colsA,
      columnsB: colsB,
      primaryChanged,
      uniqueChanged,
      columnsChanged,
    });
  }
  for (const idxB of listB) {
    if (!idxB || !idxB.name || seenA.has(idxB.name)) continue;
    rows.push({
      name: idxB.name,
      kind: 'added',
      summaryA: null,
      summaryB: formatStructureIndexSummary(idxB),
      columnsA: [],
      columnsB: formatIndexColumns(idxB),
      primaryChanged: false,
      uniqueChanged: false,
      columnsChanged: false,
    });
  }
  return rows;
}

/** 索引差异摘要。 */
export function structureIndexDiffSummary(rows: readonly StructureIndexDiffRow[]): string {
  const added = rows.filter((row) => row.kind === 'added').length;
  const removed = rows.filter((row) => row.kind === 'removed').length;
  const changed = rows.filter((row) => row.kind === 'changed').length;
  if (!added && !removed && !changed) {
    return '索引一致';
  }
  return `${added + removed + changed} 处索引差异：${added} 新增 / ${removed} 删除 / ${changed} 变更`;
}
