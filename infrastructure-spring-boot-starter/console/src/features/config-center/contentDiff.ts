import { diffLines } from 'diff';
import type { DraftDiffLine } from './configPublishFlow.ts';

export interface DiffViewLine { kind: string }
export function diffLinesForView<T extends DiffViewLine>(lines: readonly T[], onlyDiff: boolean) {
  const changed = lines.filter((line) => {
    const kind = line.kind.trim().toUpperCase();
    return kind !== 'SAME' && kind !== 'EQUAL';
  });
  return { lines: onlyDiff ? changed : [...lines], changedCount: changed.length, identical: changed.length === 0 };
}

/** Myers 行差异，连续删除/新增配成 CHANGED，保留抽屉既有摘要口径。 */
export function diffDraftAgainstRemote(remote: string, draft: string): DraftDiffLine[] {
  const normalize = (text: string) => `${text.replace(/\r\n/g, '\n')}\n`;
  const changes = diffLines(normalize(remote), normalize(draft));
  const rows: DraftDiffLine[] = [];
  let leftNumber = 1;
  let rightNumber = 1;
  let index = 0;
  const linesOf = (value: string) => value.slice(0, -1).split('\n');

  while (index < changes.length) {
    const change = changes[index];
    if (!change.added && !change.removed) {
      for (const line of linesOf(change.value)) {
        rows.push({ kind: 'EQUAL', leftNumber: leftNumber++, rightNumber: rightNumber++, left: line, right: line });
      }
      index += 1;
      continue;
    }
    const removed: string[] = [];
    const added: string[] = [];
    while (index < changes.length && (changes[index].added || changes[index].removed)) {
      const current = changes[index++];
      (current.removed ? removed : added).push(...linesOf(current.value));
    }
    const count = Math.max(removed.length, added.length);
    for (let offset = 0; offset < count; offset += 1) {
      const left = removed[offset] ?? null;
      const right = added[offset] ?? null;
      rows.push({
        kind: left === null ? 'ADDED' : right === null ? 'REMOVED' : 'CHANGED',
        leftNumber: left === null ? 0 : leftNumber++,
        rightNumber: right === null ? 0 : rightNumber++,
        left,
        right,
      });
    }
  }
  return rows;
}

/** 服务端已经给出逐行原文，依原始行号还原两侧文本供 MergeView 渲染。 */
export function diffTextSides(lines: ReadonlyArray<{
  leftNumber: number;
  rightNumber: number;
  left: string | null;
  right: string | null;
}>): { original: string; modified: string } {
  return {
    original: lines.filter((line) => line.leftNumber > 0).map((line) => line.left ?? '').join('\n'),
    modified: lines.filter((line) => line.rightNumber > 0).map((line) => line.right ?? '').join('\n'),
  };
}
