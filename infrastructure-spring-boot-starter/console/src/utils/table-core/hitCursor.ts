/* 二百三十七批 I1：自 es console（useHitNav 229 批）平移的 1-based 命中游标纯函数。
   语义（与 es 逐字对齐）：
   — 初值/复位：count>0 落 1，否则 0（「0 命中」空态）；
   — next：到尾回绕到 1；prev：到头回绕到 count；
   — 收缩钳制：count 缩小且 current 超界→钳到新 count（保住「还在看的那条」尽量不跳）。 */

export function initialCursor(count: number): number {
  return count > 0 ? 1 : 0;
}

export function nextCursor(current: number, count: number): number {
  return count ? (current % count) + 1 : 0;
}

export function prevCursor(current: number, count: number): number {
  return count ? ((current - 2 + count) % count) + 1 : 0;
}

/** count 变化时的收缩钳制（等价 es useHitNav 的 watch(count) 规则） */
export function clampCursor(current: number, count: number): number {
  if (count <= 0) return 0;
  if (current === 0) return 1;
  return Math.min(current, count);
}
