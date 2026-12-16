/**
 * 配置原文的行分类（2026-11-19）。
 *
 * <h3>为什么要单独一个纯函数</h3>
 * 抽屉原本在渲染函数里内联判断，只认 `key=value`（properties 形态）。**YAML 的
 * `key: value` 完全落在"普通行"分支**，于是 YAML 配置在抽屉里没有键/值区分——
 * 而目录里确实有 yaml 配置（如 `dws-csi-market-time-rule.yaml`）。
 * 用户说的「键值配置没有高亮区分」，在这一块是真实存在的。
 *
 * <h3>边界为什么要抠</h3>
 * 冒号在配置里到处都是：`url: jdbc:mysql://host`、`image: registry:5000/x`。
 * 判据必须是「第一个冒号是键值分隔符」而不是「行里有冒号」：
 * - 键里不能有空白（否则是句子/列表项 `- name: x`）；
 * - 冒号后必须是行尾或空白（`jdbc:mysql` 这种紧贴的不算）；
 * - 注释与 `!` 开头的行优先判为注释。
 */
export type ConfigLineKind = 'comment' | 'kv' | 'plain';

export interface ConfigLineToken {
  kind: ConfigLineKind;
  /** 键原文（仅 kind=kv）。 */
  key?: string;
  /** 值原文（仅 kind=kv，可能为空串）。 */
  value?: string;
  /** 分隔符：`=`（properties）或 `:`（yaml）。 */
  separator?: '=' | ':';
}

export function classifyConfigLine(line: string): ConfigLineToken {
  const trimmed = (line ?? '').trimStart();
  if (trimmed.startsWith('#') || trimmed.startsWith('!')) {
    return { kind: 'comment' };
  }

  // ① properties：key=value（键里无空白、等号不在首位）
  const eq = (line ?? '').indexOf('=');
  if (eq > 0 && !/\s/.test(line.slice(0, eq).trim())) {
    return { kind: 'kv', key: line.slice(0, eq), value: line.slice(eq + 1), separator: '=' };
  }

  // ② yaml：key: value —— 第一个冒号后必须是行尾或空白，否则是 url/镜像地址里的冒号
  const colon = (line ?? '').indexOf(':');
  if (colon > 0) {
    const key = line.slice(0, colon);
    const after = line[colon + 1];
    // 2026-11-19：JSON 压缩写法 `"key":{...}` / `"key":[...]` 冒号后紧跟括号、无空格，
    // 只认空格会漏判。这里放行 `[` `{` `"`，但仍不放行字母/数字——
    // 那样才不会把 `jdbc:mysql://…`、`registry:5000/app` 当成键值。
    const colonIsSeparator = after === undefined || after === ' ' || after === '\t'
      || after === '[' || after === '{' || after === '"';
    if (colonIsSeparator && key.trim() !== '' && !/\s/.test(key.trim())) {
      return { kind: 'kv', key, value: line.slice(colon + 1), separator: ':' };
    }
  }

  return { kind: 'plain' };
}

/*
 * 值类型三态（2026-11-19，口径变更）。
 * ConfigContentDrawer 头注释原口径是「不做值内部语法高亮」；2026-11-19 用户明示
 * 「全部做完，全部升级」，该口径被推翻——properties/yaml 的值按**类型**分色。
 * 但仍只做**类型级**三态（布尔/数字/字符串，值整体一种颜色），不做引号内转义、
 * 字符串内部再拆词等深层语法（那是编辑器的事，排障抽屉要克制）。
 * 判据：
 * - 布尔：整个值（trim 后）是 true/false，大小写不敏感——生产里 TRUE/True 都见过；
 * - 数字：可选负号 + 整数/小数（-30、3.14）。科学计数（1e3）、前导点（.5）、
 *   正号（+5）不认：properties 里这些写法多半是版本号/标签片段，宁可少标不可错标；
 * - 其余（含空值、带=的值、混合串）：字符串，沿用原色。
 */
export type ConfigValueKind = 'boolean' | 'number' | 'string';

export function configValueKind(value: string): ConfigValueKind {
  const v = (value ?? '').trim();
  if (/^(true|false)$/i.test(v)) {
    return 'boolean';
  }
  if (/^-?\d+(\.\d+)?$/.test(v)) {
    return 'number';
  }
  return 'string';
}

/*
 * JSON 行分词（2026-11-19）。
 *
 * 来源：复制自 resource-locator/resourceLocatorView.ts 的 `jsonHighlightTokens`（L2112 附近，
 * 2026-09-02 落地），逻辑一字未改，只改名 `jsonLineTokens` 并收窄了 kind 类型。
 *
 * 为什么复制而不 import：resourceLocatorView.ts 是资源定位特性的**视图模型**，携带
 * 页面级运行时依赖（INFRA_TERMS、useServerPagination 等）。config-center 若从它 import，
 * 两个特性从此在模块图上焊死——为一个 60 行纯函数引入跨 feature 耦合不值。
 * 待 Lead 将来若把该函数下沉到共享层，这里应改为引用并删除副本。
 *
 * 语义（与 §10.16 一致的"格式级"四态，配 .infra-ddl-token-* 既有类）：
 * - 键名（字符串后跳空白遇 `:`）→ identifier
 * - 字符串值 → string
 * - 数字（含负号/小数/科学计数）→ number
 * - true/false/null → keyword
 * - 结构符与其余 → plain（非 JSON 文本无害降级）
 */
export type JsonTokenKind = 'identifier' | 'string' | 'number' | 'keyword' | 'plain';

export interface JsonLineToken {
  text: string;
  kind: JsonTokenKind;
}

export function jsonLineTokens(json: string): JsonLineToken[] {
  const tokens: JsonLineToken[] = [];
  let buffer = '';
  const flush = () => {
    if (buffer) {
      tokens.push({ text: buffer, kind: 'plain' });
      buffer = '';
    }
  };
  let i = 0;
  while (i < json.length) {
    const ch = json[i];
    if (ch === '"') {
      flush();
      let j = i + 1;
      while (j < json.length) {
        if (json[j] === '\\') {
          j += 2;
          continue;
        }
        if (json[j] === '"') {
          j += 1;
          break;
        }
        j += 1;
      }
      const raw = json.slice(i, j);
      let k = j;
      while (k < json.length && (json[k] === ' ' || json[k] === '\n' || json[k] === '\r' || json[k] === '\t')) {
        k += 1;
      }
      tokens.push({ text: raw, kind: json[k] === ':' ? 'identifier' : 'string' });
      i = j;
      continue;
    }
    if (/[0-9]/.test(ch) || (ch === '-' && /[0-9]/.test(json[i + 1] ?? ''))) {
      flush();
      let j = i + 1;
      while (j < json.length && /[0-9.eE+-]/.test(json[j])) {
        j += 1;
      }
      tokens.push({ text: json.slice(i, j), kind: 'number' });
      i = j;
      continue;
    }
    if (/[a-z]/.test(ch)) {
      flush();
      let j = i;
      while (j < json.length && /[a-z_]/.test(json[j])) {
        j += 1;
      }
      const word = json.slice(i, j);
      tokens.push({ text: word, kind: word === 'true' || word === 'false' || word === 'null' ? 'keyword' : 'plain' });
      i = j;
      continue;
    }
    buffer += ch;
    i += 1;
  }
  flush();
  return tokens;
}
