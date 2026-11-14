/**
 * 搜索语法识别（规格 D6）：传后端始终用原始输入（后端 Router 自行识别 ~/* 等语法）；
 * syntax.value 仅用于前端展示层（如 Tag 文案），不作为请求参数。
 */

export type SearchSyntaxKind = 'empty' | 'plain' | 'all' | 'wildcard' | 'fuzzy';
export interface SearchSyntax {
  kind: SearchSyntaxKind;
  value: string;
}

/** 识别输入的搜索模式：空 / 单关键词 / 多词 AND / 通配符 / 容错（~ 前缀）。 */
export const parseSearchSyntax = (raw: string): SearchSyntax => {
  const value = raw.trim();
  if (!value) {
    return { kind: 'empty', value: '' };
  }
  if (value.startsWith('~')) {
    return { kind: 'fuzzy', value: value.slice(1) };
  }
  if (value.includes('*') || value.includes('?')) {
    return { kind: 'wildcard', value };
  }
  if (value.includes(' ')) {
    return { kind: 'all', value };
  }
  return { kind: 'plain', value };
};

/** 模式指示器文案；empty 无文案（不渲染 Tag）。 */
export const SYNTAX_LABELS: Record<SearchSyntaxKind, string> = {
  empty: '', plain: '关键词', all: '全部包含', wildcard: '通配符', fuzzy: '容错',
};
