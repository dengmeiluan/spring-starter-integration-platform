import { highlightSegments, splitLiteralHits } from '../utils/highlightText';

/**
 * 命中高亮：把关键词命中的片段以 <mark> 包裹。
 *
 * **全站唯一 <mark> 渲染点**：切分语义在 utils/highlightText.ts（纯函数、可直测），
 * 本组件只负责映射节点。页面关键词（分词、整串优先）与表内查找/配置原文（字面）
 * 共用同一渲染，视觉由全局 mark 令牌统一（polish.css 兜底 + .infrastructure-table
 * / .config-center-content 两条作用域规则，取值同源）。
 *
 * literal：表内查找、配置原文/内容检索等「所见即所搜」场景用字面切分；
 *          默认走页面关键词的分词切分（整串优先、≥2 码点分词）。
 * active：表内查找未激活时直接原样返回，零切分开销。
 */
export function HighlightText({
  text,
  keyword,
  literal = false,
  active = true,
  matchIndexes,
  hitClassName,
}: {
  text: string;
  keyword?: string | null;
  literal?: boolean;
  active?: boolean;
  matchIndexes?: readonly number[];
  hitClassName?: string;
}) {
  if (!active) {
    return <>{text}</>;
  }
  const segments = matchIndexes
    ? text.split('').reduce<Array<{ text: string; hit: boolean }>>((parts, character, index) => {
      const hit = matchIndexes.includes(index);
      const previous = parts[parts.length - 1];
      if (previous?.hit === hit) {
        previous.text += character;
      } else {
        parts.push({ text: character, hit });
      }
      return parts;
    }, [])
    : literal ? splitLiteralHits(text, keyword) : highlightSegments(text, keyword);
  return (
    <>
      {segments.map((segment, i) => (
        segment.hit
          ? <mark key={i} className={hitClassName}>{segment.text}</mark>
          : <span key={i}>{segment.text}</span>
      ))}
    </>
  );
}

export default HighlightText;
