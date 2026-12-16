/*
 * 命中高亮的**唯一**切分实现（2026-12-03 收编）。
 *
 * 收编前全 console 有四套各自手写的「按关键词切段」：
 *   · components/HighlightText（分词高亮，页面关键词）
 *   · components/HitSegments + utils/table-core/splitMark（表内查找）
 *   · features/config-center/contentSearch（配置内容检索预览）
 *   · features/config-center/ConfigContentDrawer 内联 highlightText（配置原文）
 * 四套的偏移细节（trim、大小写、多命中）各写一遍，改一处要核四处。
 * 现统一为：本文件出段（纯函数、node:test 直测），
 * components/HighlightText 出 <mark> 节点（全站唯一渲染点）。
 *
 * 字面语义：大小写不敏感、多处全切、命中段保留原大小写、join 恒等于原串
 * （分段不吞字符，复制仍是原文）。trim 后为空的关键词视作「未检索」，原样单段。
 * 分词语义（页面关键词）：整串字面命中优先（snake_case 标识符连下划线整段点亮）；
 * 未整串命中才回落分词，≥2 码点的词才参与（单字误伤率高于收益），长词优先。
 * 通配符/容错命中靠后端打分，前端只对确定字面量高亮。
 */

export interface HighlightSegment {
  text: string;
  hit: boolean;
}

const escapeRegExp = (value: string) => value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** 字面子串分段：表内查找、配置原文/内容检索等「所见即所搜」场景的唯一实现。 */
export function splitLiteralHits(text: string, keyword?: string | null): HighlightSegment[] {
  const needle = (keyword || '').trim().toLowerCase();
  if (!needle || !text) {
    return [{ text, hit: false }];
  }
  const lower = text.toLowerCase();
  const parts: HighlightSegment[] = [];
  let from = 0;
  let at = lower.indexOf(needle);
  while (at >= 0) {
    if (at > from) {
      parts.push({ text: text.slice(from, at), hit: false });
    }
    parts.push({ text: text.slice(at, at + needle.length), hit: true });
    from = at + needle.length;
    at = lower.indexOf(needle, from);
  }
  if (from < text.length) {
    parts.push({ text: text.slice(from), hit: false });
  }
  return parts.length ? parts : [{ text, hit: false }];
}

/**
 * 页面关键词分段：整串字面优先，未整串命中回落分词高亮。
 * 纯分组不渲染——渲染统一交给 components/HighlightText。
 */
export function highlightSegments(text: string, keyword?: string | null): HighlightSegment[] {
  const raw = (keyword || '').trim();
  if (!raw) {
    return [{ text, hit: false }];
  }
  if (text.toLowerCase().includes(raw.toLowerCase())) {
    return splitLiteralHits(text, raw);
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
