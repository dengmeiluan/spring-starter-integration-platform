/**
 * 表格偏好核心（记忆性第二批 #6 泛化，2026-09-04）：列定义/密度/可见性纯函数，
 * 连接中心与资源中心共用——「泛化 connectionTablePrefs」的落点。持久化载荷形状
 * （hidden 列名数组 + density）也在此固定，各域只提供默认列集与 storage key。
 * 二百四十四批（E 批）：载荷扩展 order/freezeN（列序/前 N 列冻结），读旧载荷默认 undefined。
 */
export interface ColumnDef {
  key: string; title: string; width: number; visible: boolean; fixed?: 'left';
}
export type Density = 'compact' | 'standard' | 'loose';
export interface TablePrefs {
  columns: ColumnDef[]; density: Density; widths?: Record<string, number>;
  /* 二百四十四批（E 批）：列序偏好——注册表键的全序/部分序数组（所见列序=渲染口径）；
     freezeN——前 N 列左冻结（名称列恒冻结为行身份，有效值=max(freezeN,1)） */
  order?: string[]; freezeN?: number;
}

export const DENSITIES = [
  { key: 'compact' as const, label: '紧凑', rowHeight: 36 },
  { key: 'standard' as const, label: '标准', rowHeight: 48 },
  // 二百四十四批（H 批）：行高三档对位 es 239 批（es_tbl_rowh compact/standard/cozy）
  { key: 'loose' as const, label: '宽松', rowHeight: 56 },
];

export const visibleColumns = (prefs: TablePrefs): ColumnDef[] =>
  prefs.columns.filter((c) => c.visible);

/** 按 order 稳定重排：order 未覆盖的键保持原相对序缀后（部分序合法）。
 *  列头菜单「置首/左移/右移」的渲染口径与 prefs.order 的唯一桥。 */
export const applyColumnOrder = <T extends { key: string }>(cols: T[], order?: string[]): T[] => {
  if (!order || order.length === 0) return cols;
  const pos = new Map<string, number>();
  order.forEach((k, i) => {
    if (!pos.has(k)) pos.set(k, i);
  });
  return cols
    .map((c, i) => ({ c, rank: pos.get(c.key) ?? order.length + i }))
    .sort((x, y) => x.rank - y.rank)
    .map(({ c }) => c);
};

export const scrollXOf = (cols: ColumnDef[], widths?: Record<string, number>): number =>
  cols.reduce((sum, c) => sum + (widths?.[c.key] ?? c.width), 0);

/** 列实际渲染宽度：用户拖拽值（合法正数）优先，否则注册表默认值。
 *  参数窄化为 {key,width}——页面字面量列无需构造完整 ColumnDef。 */
export const widthOf = (def: { key: string; width: number }, widths?: Record<string, number>): number => {
  const userWidth = widths?.[def.key];
  return typeof userWidth === 'number' && Number.isFinite(userWidth)
    && userWidth >= 40 && userWidth <= 1200 ? userWidth : def.width;
};

/** 持久化载荷合并：hidden 列名数组 + density + widths（列宽拖拽记忆，2026-09-06）；
 *  非法载荷回退默认。localStorage 读写由组件层做。 */
export const mergeTablePrefs = (
  defaultColumns: ColumnDef[], raw: string | null,
): TablePrefs => {
  try {
    const parsed = JSON.parse(raw || '') as {
      hidden?: string[]; density?: string; widths?: Record<string, unknown>;
      order?: unknown; freezeN?: unknown;
    };
    const hidden = new Set(Array.isArray(parsed.hidden) ? parsed.hidden : []);
    const widths: Record<string, number> = {};
    if (parsed.widths && typeof parsed.widths === 'object') {
      for (const [key, value] of Object.entries(parsed.widths)) {
        // 只收合法数字且与注册表列对得上——脏 key/脏值静默丢弃，回退默认宽
        if (typeof value === 'number' && Number.isFinite(value)
          && value >= 40 && value <= 1200
          && defaultColumns.some((c) => c.key === key)) {
          widths[key] = value;
        }
      }
    }
    // 二百四十四批（E 批）：order 只收注册表内的键（脏 key 静默丢弃）；freezeN 钳 [0, 列数]
    const order = Array.isArray(parsed.order)
      ? parsed.order.filter((k): k is string =>
        typeof k === 'string' && defaultColumns.some((c) => c.key === k))
      : undefined;
    const freezeN = typeof parsed.freezeN === 'number' && Number.isInteger(parsed.freezeN)
      && parsed.freezeN >= 0 && parsed.freezeN <= defaultColumns.length
      ? parsed.freezeN
      : undefined;
    return {
      columns: defaultColumns.map((c) => ({ ...c, visible: !hidden.has(c.key) })),
      density: (['compact', 'standard', 'loose'] as const).includes(parsed.density as Density)
        ? (parsed.density as Density)
        : 'standard',
      widths: Object.keys(widths).length ? widths : undefined,
      order: order && order.length ? order : undefined,
      freezeN,
    };
  } catch {
    return { columns: defaultColumns, density: 'standard' };
  }
};
