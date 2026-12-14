export interface TableColumnWidthLike {
  width?: number | string;
}

/** Expand the last flexible column to fill the available table width. */
export function computeLastColumnFill(containerWidth: number, columnWidths: number[]): number {
  if (containerWidth <= 0 || columnWidths.length < 2) return 0;
  const lastSpecified = Math.max(columnWidths[columnWidths.length - 1] || 0, 0);
  const others = columnWidths.slice(0, -1).reduce((sum, width) => sum + Math.max(width || 0, 0), 0);
  return Math.max(Math.floor(containerWidth) - others - lastSpecified, 0);
}
