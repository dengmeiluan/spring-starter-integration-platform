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
    // 向右拖：只压紧邻的右邻一列；它触底就停（本列只吃到让出的量）。
    // 2026-12-01 收敛（用户实报「拖首列，右邻两列被改」）：此前「依次扣减」会把
    // 增量继续摊给第 3/4…列，一次拖动改动 3+ 列，用户看不出规律。只压右邻一列，
    // 触底即停——本列增长上限 = delta 或右邻可让量，二者取小。
    const rightIndex = index + 1;
    const right = next[rightIndex];
    if (!right) {
      next[index].width = desired - delta; // 末列无右邻：不允许增长
      return next;
    }
    const spare = Math.max(0, right.width - right.min);
    const take = Math.min(spare, delta);
    right.width -= take;
    if (take < delta) {
      next[index].width = desired - (delta - take);
    }
  } else {
    // 向左拖：减量还给紧邻右邻一列（对称：只动一格）。
    const right = next[index + 1];
    if (!right) {
      next[index].width = desired + (-delta);
      return next;
    }
    const give = -delta;
    const room = Math.max(0, (right.max ?? Number.POSITIVE_INFINITY) - right.width);
    const put = Math.min(room, give);
    right.width += put;
    if (put < give) {
      next[index].width = desired + (give - put);
    }
  }
  return next;
}
