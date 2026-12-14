export interface JsonTreeMatch {
  path: string;
  ancestors: string[];
}

export interface JsonTreeInspection {
  value: object | null;
  nodeCount: number;
  hits: JsonTreeMatch[];
}

export function inspectJsonTree(raw: string, needle = ''): JsonTreeInspection {
  let value: unknown;
  try {
    value = JSON.parse(raw) as unknown;
  } catch {
    return { value: null, nodeCount: 0, hits: [] };
  }
  if (!value || typeof value !== 'object') {
    return { value: null, nodeCount: 0, hits: [] };
  }

  const lowered = needle.trim().toLowerCase();
  const hits: JsonTreeMatch[] = [];
  const stack: Array<{ value: unknown; keys: Array<string | number>; ancestors: string[] }> = [
    { value, keys: [], ancestors: [] },
  ];
  let nodeCount = 0;

  while (stack.length) {
    const current = stack.pop();
    if (!current) continue;
    nodeCount += 1;
    const path = encodeURIComponent(JSON.stringify(current.keys));
    const key = String(current.keys[current.keys.length - 1] ?? '');
    const text = current.value === null || typeof current.value === 'object'
      ? ''
      : String(current.value);
    if (lowered && (key.toLowerCase().includes(lowered) || text.toLowerCase().includes(lowered))) {
      hits.push({ path, ancestors: current.ancestors });
    }
    if (!current.value || typeof current.value !== 'object') continue;

    const entries = Array.isArray(current.value)
      ? current.value.map((child, index) => [index, child] as const)
      : Object.entries(current.value);
    for (let index = entries.length - 1; index >= 0; index -= 1) {
      const [childKey, childValue] = entries[index];
      stack.push({
        value: childValue,
        keys: [...current.keys, childKey],
        ancestors: [...current.ancestors, path],
      });
    }
  }
  return { value, nodeCount, hits };
}

export function jsonPath(keys: readonly (string | number)[]): string {
  return `$${keys.map((key) => `[${JSON.stringify(key)}]`).join('')}`;
}
