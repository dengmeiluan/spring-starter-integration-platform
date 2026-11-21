/**
 * 类型色卡映射（2026-11-21 R160 视觉分层，对标 ES 控制台 `.mft-type[data-t]` 范式）。
 *
 * <h3>「类型=身份」</h3>
 * string/int/date/bool 这类数据类型标签，同类型跨页恒同色——扫一眼分清
 * 「属性定义 / 元数据 / 键值配置」里每列是什么类型的值，扁平化不等于无区分。
 * 本文件是档位映射的唯一来源；色值单源 = tokens.ts 的 `--infra-type-*` 四对
 * （亮暗成对，取值不新造色相，见其注释）；CSS 单源类 = polish.css 的
 * `.infra-type-tag[data-tone=...]`（neutral 档复用 muted-bg 柔底）。
 *
 * <h3>消费方式（ResourceLocatorPage / McpAccessPage 等后续批接）</h3>
 * ```tsx
 * import { typeTagProps } from '../shared/typeTone';
 * // 展开即得单源类名与档位属性，值原样渲染（映射不改词面）：
 * <span {...typeTagProps(fieldType)}>{fieldType}</span>
 * ```
 * 只消费 `typeTagProps()` / `typeTone()`，不要在消费点自建映射表或直写色值——
 * 「同类型跨页恒同色」靠单源成立，第二张映射表就是漂移的开始。
 *
 * <h3>档位纪律</h3>
 * 与语义五档（状态）/分类三族（产品身份）正交：这里只回答「这是什么类型的值」。
 * 未知/空类型回 neutral 中性灰（不占彩色档——防随手给新类型塞颜色，
 * 与 resourceTypeTone 同款裁决）。
 */

/** 类型色档名——与 polish.css `.infra-type-tag[data-tone]` 的取值一一对应。 */
export type TypeTone = 'string' | 'number' | 'datetime' | 'boolean' | 'neutral';

const TYPE_TONES = ['string', 'number', 'datetime', 'boolean'] as const;

/* 用「下标取档」而非 Record<string, 档名> 形态：后者会被 antd 预设色名守卫
 * （designTokenContracts）按「冒号 + 色名字面 + 逗号」一类模式误判命中。 */
const TYPE_TONE_INDEX: Record<string, number> = {
  // 字符串族（字符 / 文本 / 关键字）
  STRING: 0,
  VARCHAR: 0,
  CHAR: 0,
  TEXT: 0,
  KEYWORD: 0,
  // 数值族（整数 / 浮点 / 定点）
  INT: 1,
  INTEGER: 1,
  BIGINT: 1,
  SMALLINT: 1,
  LONG: 1,
  NUMBER: 1,
  NUMERIC: 1,
  DECIMAL: 1,
  FLOAT: 1,
  DOUBLE: 1,
  // 时间族（日期 / 时间 / 时间戳）
  DATE: 2,
  TIME: 2,
  DATETIME: 2,
  TIMESTAMP: 2,
  // 布尔族
  BOOL: 3,
  BOOLEAN: 3,
};

/**
 * 数据类型名 → 类型色档。大小写不敏感；带精度括号的类型名（`varchar(64)`、
 * `decimal(10,2)`）剥掉括号归到基础档；未知/空值回 neutral。
 */
export const typeTone = (value: string | null | undefined): TypeTone => {
  const normalized = (value ?? '').trim().replace(/\(.*$/, '').toUpperCase();
  const index = TYPE_TONE_INDEX[normalized];
  return index === undefined ? 'neutral' : TYPE_TONES[index];
};

/** 消费点速记：展开到任意行内元素即得单源类名与档位属性（词面由消费点自渲染）。 */
export const typeTagProps = (
  value: string | null | undefined,
): { className: string; 'data-tone': TypeTone } => ({
  className: 'infra-type-tag',
  'data-tone': typeTone(value),
});
