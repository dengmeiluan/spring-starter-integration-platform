export function includeVirtualAnchor(
  indices: number[],
  anchorIndex: number | null,
  itemCount: number,
): number[] {
  if (anchorIndex === null || anchorIndex < 0 || anchorIndex >= itemCount || indices.includes(anchorIndex)) {
    return indices;
  }
  return [...indices, anchorIndex].sort((left, right) => left - right);
}
