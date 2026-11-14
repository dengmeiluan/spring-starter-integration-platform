/* 二百三十七批 I1：自 es console（useColDrag 231 批）平移的列重排纯函数。
   同列/未知列 no-op 返回原数组（引用相等，调用方据此跳过赋值）；
   minIdx=新位置下限（冻结首列占死 0 号位时传 1）。 */

export function reorderArr(arr: string[], from: string, to: string, place: 'before' | 'after', minIdx = 0): string[] {
  if (from === to) return arr;
  const fi = arr.indexOf(from), ti = arr.indexOf(to);
  if (fi < 0 || ti < 0) return arr;
  const rest = arr.filter(c => c !== from);
  let idx = rest.indexOf(to) + (place === 'after' ? 1 : 0);
  idx = Math.max(minIdx, Math.min(idx, rest.length));
  const out = [...rest];
  out.splice(idx, 0, from);
  return out;
}
