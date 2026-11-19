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
