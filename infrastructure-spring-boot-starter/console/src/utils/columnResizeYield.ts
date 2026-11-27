/**
 * 列宽拖拽的「右侧让位」算法（2026-11-27 用户实报定位）。
 *
 * 现象：拖某列右缘向右 → 目标列只宽了一点，**左边第一列（1fr 数据文件）被压窄**，
 * 右侧邻列纹丝不动。根因是各表的宽度模型让「左侧弹性轨/预算 fit」吸收增量。
 *
 * 统一语义（四类可拖表共用）：
 *  - 向右拖：本列变宽，增量**从右侧邻列依次扣减**（每列不低于 min），左侧列不动；
 *  - 右侧已全部触底：本列只增长到已让出的量（绝不向左借宽，也不撑破容器）；
 *  - 向左拖：本列变窄，减量**还给右侧邻列**（对称，保持总宽不变）；
 *  - 结果保持「总宽不变」，因此容器 fit/预算不会再把左侧列压扁。
 *
 * 纯函数便于单测；宿主只负责把列序/当前宽/最小宽映射进来，再把结果落 state。
 */
export interface YieldColumn {
  key: string;
  width: number;
  /** 该列允许的最小宽度（右邻让位到此为止）。 */
  min: number;
  /** 该列允许的最大宽度（向左拖时右邻最多吃回的量；缺省不限）。 */
  max?: number;
}

const clamp = (value: number, min: number, max: number) => Math.min(max, Math.max(min, value));

export function yieldResizeWidths(
  columns: readonly YieldColumn[],
  index: number,
  requestedWidth: number,
): YieldColumn[] {
  if (index < 0 || index >= columns.length) {
    return columns.map((column) => ({ ...column }));
  }
  const target = columns[index];
  const desired = clamp(requestedWidth, target.min, target.max ?? Number.POSITIVE_INFINITY);
  const delta = desired - target.width;
  const next = columns.map((column) => ({ ...column }));
  if (Math.abs(delta) < 0.5) {
    return next;
  }
  next[index].width = desired;
  if (delta > 0) {
    // 向右拖：从右邻依次扣减
    let need = delta;
    for (let j = index + 1; j < next.length && need > 0.5; j += 1) {
      const spare = next[j].width - next[j].min;
      const take = Math.min(Math.max(spare, 0), need);
      next[j].width -= take;
      need -= take;
    }
    if (need > 0.5) {
      // 右侧无可让空间：本列只增长已让出的部分（不回借左侧）
      next[index].width = desired - need;
    }
  } else {
    // 向左拖：把减量还给右邻（保持总宽不变）
    let give = -delta;
    for (let j = index + 1; j < next.length && give > 0.5; j += 1) {
      const room = (next[j].max ?? Number.POSITIVE_INFINITY) - next[j].width;
      const put = Math.min(Math.max(room, 0), give);
      next[j].width += put;
      give -= put;
    }
    if (give > 0.5) {
      next[index].width = desired + give;
    }
  }
  return next;
}
