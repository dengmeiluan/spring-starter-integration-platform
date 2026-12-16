import { describe, expect, it } from 'vitest';
import { diffDraftAgainstRemote, summarizeDraftDiff } from '../features/config-center/configPublishFlow';

describe('配置文本差异', () => {
  it('万行文本中插入一行只计一次新增并保留后续行号', () => {
    const lines = Array.from({ length: 10_000 }, (_, index) => `key${index}=value${index}`);
    const modified = [...lines.slice(0, 100), 'inserted=1', ...lines.slice(100)];
    const result = diffDraftAgainstRemote(lines.join('\n'), modified.join('\n'));
    expect(summarizeDraftDiff(result)).toEqual({ added: 1, removed: 0, changed: 0, identical: false });
    expect(result.at(-1)).toMatchObject({ kind: 'EQUAL', leftNumber: 10_000, rightNumber: 10_001 });
  });

  it('替换、空行和 CRLF 保持既有摘要语义', () => {
    const result = diffDraftAgainstRemote('a=1\r\n\r\nb=2', 'a=3\n\nb=2');
    expect(summarizeDraftDiff(result)).toEqual({ added: 0, removed: 0, changed: 1, identical: false });
    expect(result[1]).toMatchObject({ kind: 'EQUAL', left: '', right: '' });
  });
});
