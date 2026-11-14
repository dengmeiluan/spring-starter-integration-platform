/**
 * 命中高亮：把 query 的分词片段以 <mark> 包裹。
 * 整串字面命中优先：snake_case 标识符连下划线整段点亮（com_filter_result 不再被
 * 分词拆成 com/filter/result 三段、`_` 永不高亮）；未整串命中才走分词路径。
 * 分词规则与搜索语法对齐（空白 / 通配符 / 容错标记都当分隔符）；
 * 通配符与容错命中靠后端打分（前端无法本地复现匹配），只对确定字面量高亮。
 * 单字分词不参与高亮：误伤率高于收益（如 "a" 会点亮所有含 a 的文本）；
 * 计数按码点（Array.from）——emoji 代理对 length=2 恰好穿透会被当双字放行。
 */

const escapeRegExp = (value: string) => value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * 纯函数：把 text 按 keyword 切成 { text, hit } 段。
 * 整串字面优先：text 含完整关键词（大小写不敏感）时按字面整段点亮，`_` 不当分隔符；
 * 未整串命中回落历史分词路径（行为与旧版完全一致）。
 */
export function highlightSegments(
  text: string,
  keyword?: string | null,
): Array<{ text: string; hit: boolean }> {
  const raw = (keyword || '').trim();
  if (!raw) {
    return [{ text, hit: false }];
  }
  if (text.toLowerCase().includes(raw.toLowerCase())) {
    const parts = text.split(new RegExp(`(${escapeRegExp(raw)})`, 'gi'));
    return parts.map((part, i) => ({ text: part, hit: i % 2 === 1 }));
  }
  const tokens = raw
    .split(/[\s*_?~]+/)
    .filter((t) => Array.from(t).length >= 2)
    // 长词优先：正则交替取最左命中分支，"na nacos" 不排序只会点亮 "na"（高亮残缺）
    .sort((a, b) => Array.from(b).length - Array.from(a).length);
  if (!tokens.length) {
    return [{ text, hit: false }];
  }
  const parts = text.split(new RegExp(`(${tokens.map(escapeRegExp).join('|')})`, 'gi'));
  return parts.map((part, i) => ({ text: part, hit: i % 2 === 1 }));
}

export function HighlightText({ text, keyword }: { text: string; keyword?: string | null }) {
  const segments = highlightSegments(text, keyword);
  return (
    <>
      {segments.map((segment, i) => (
        segment.hit
          ? <mark key={i}>{segment.text}</mark>
          : <span key={i}>{segment.text}</span>
      ))}
    </>
  );
}

export default HighlightText;
