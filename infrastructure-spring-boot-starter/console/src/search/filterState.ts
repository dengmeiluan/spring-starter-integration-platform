import type { InfrastructureConnectionQuery } from '../api/infrastructure';
import {
  CONNECTION_URL_FIELDS,
  buildConnectionUrlQuery,
  parseConnectionUrlQuery,
} from '../pages/crossModuleNav.ts';

/**
 * Plan2-C1：连接中心筛选状态机——chips ↔ palette tokens ↔ URL 三方同构的单一真源。
 *
 * 设计文档 7.2 的检索双入口（列表 chips 行 + 命令面板筛选流）必须操作同一份筛选状态，
 * 否则必然出现「面板里摘了条件、列表 chips 还在」的两套账。本模块把三向转换收成纯函数：
 * - chips（FilterChip[]）：UI 事实形态，一条件一 chip、可单独摘除；
 * - query（InfrastructureConnectionQuery）：发给后端列表接口的形态；
 * - tokens（`param:value` 字符串）：命令面板 token 的机器形态，参数名与 URL 同源
 *   （env/product/...；keyword 为 c-q）——三处用同一套名字，「看到的搜得到」。
 *
 * 往返不变量（tests/filterState.test.ts 逐条钉死）：
 * - chips → search → chips 逐字相同；
 * - query → chips → query 深相等；
 * - tokens → chips → tokens 逐字相同。
 *
 * 值的规范口径全链路一致：trim → 去空 → 去重（保序）→ 每维上限 8（与跨模块跳转的
 * MAX_CROSS_MODULE_VALUES 同口径，超限丢弃——否则内存态能带 9 个值而 URL 传不回来，
 * 三方同构就在第 9 个值上断裂）。
 */

/** keyword 是第 16 个可筛字段：URL 参数名 c-q，机器 token 前缀同名。 */
export type FilterField =
  | (typeof CONNECTION_URL_FIELDS)[number]['field']
  | 'keyword';

const KEYWORD_TOKEN_PREFIX = 'c-q';

/** chips 的事实单元：一个可筛字段上的一个值。 */
export interface FilterChip {
  field: FilterField;
  value: string;
}

/** 值规范口径：trim → 去空 → 去重（保序）→ 截到上限。
 *  记忆性审计#8（2026-09-05 收口）：8→10→25——后端资源查询 @Size(max=25) 与
 *  资源页 URL 白名单（MAX_LIST_VALUES=25）三方同口径；25 的依据是资源类型
 *  12 个/产品类型 11 个的全选场景（此前第 11 个值在内存态就被丢，「全类型筛选」
 *  实际选不全），取枚举总量+余量，不是任意大数 */
const MAX_FILTER_VALUES = 25;

function normalizeValues(values: readonly (string | null | undefined)[] | null | undefined): string[] {
  const seen: string[] = [];
  (values || []).forEach((raw) => {
    const value = (raw || '').trim();
    if (!value || seen.includes(value)) {
      return;
    }
    if (seen.length >= MAX_FILTER_VALUES) {
      return;
    }
    seen.push(value);
  });
  return seen;
}

function fieldValues(query: InfrastructureConnectionQuery, field: FilterField): string[] {
  if (field === 'keyword') {
    return normalizeValues([query.keyword]);
  }
  const raw = query[field];
  return Array.isArray(raw) ? normalizeValues(raw as string[]) : [];
}

/** query → chips（注册表序=chip 序，维内保持值序；keyword 恒在末位）。 */
export function chipsOfQuery(query: InfrastructureConnectionQuery): FilterChip[] {
  const chips: FilterChip[] = [];
  CONNECTION_URL_FIELDS.forEach(({ field }) => {
    fieldValues(query, field).forEach((value) => {
      chips.push({ field, value });
    });
  });
  fieldValues(query, 'keyword').forEach((value) => {
    chips.push({ field: 'keyword', value });
  });
  return chips;
}

/** chips → query（注册表序分组；空维不产出键，keyword 单值）。 */
export function queryOfChips(chips: readonly FilterChip[]): InfrastructureConnectionQuery {
  const query: InfrastructureConnectionQuery = {};
  CONNECTION_URL_FIELDS.forEach(({ field }) => {
    const values = normalizeValues(
      chips.filter((chip) => chip.field === field).map((chip) => chip.value),
    );
    if (values.length) {
      (query as Record<string, unknown>)[field] = values;
    }
  });
  const keyword = normalizeValues(
    chips.filter((chip) => chip.field === 'keyword').map((chip) => chip.value),
  ).join(' ');
  if (keyword) {
    query.keyword = keyword;
  }
  return query;
}

/**
 * chips → palette tokens：`param:value`（参数名与 URL 同源；keyword 用 c-q 前缀）。
 * 值里允许出现冒号（解析只切第一个冒号），逐字往返不受影响。
 */
export function tokensOfChips(chips: readonly FilterChip[]): string[] {
  return chips.map((chip) => {
    if (chip.field === 'keyword') {
      return `${KEYWORD_TOKEN_PREFIX}:${chip.value}`;
    }
    const entry = CONNECTION_URL_FIELDS.find(({ field }) => field === chip.field);
    return `${entry ? entry.param : chip.field}:${chip.value}`;
  });
}

/** palette tokens → chips。未知前缀与空值丢弃（闭合契约：外来 token 不产生野筛选）。 */
export function chipsOfTokens(tokens: readonly string[]): FilterChip[] {
  const chips: FilterChip[] = [];
  tokens.forEach((token) => {
    const trimmed = (token || '').trim();
    const sep = trimmed.indexOf(':');
    if (sep <= 0) {
      return;
    }
    const prefix = trimmed.slice(0, sep);
    const value = trimmed.slice(sep + 1).trim();
    if (!value) {
      return;
    }
    if (prefix === KEYWORD_TOKEN_PREFIX) {
      chips.push({ field: 'keyword', value });
      return;
    }
    const entry = CONNECTION_URL_FIELDS.find(({ param }) => param === prefix);
    if (entry) {
      chips.push({ field: entry.field, value });
    }
  });
  return chips;
}

/** chips → URL search（`?` 后的部分）。产出口径与跨模块跳转共用 buildConnectionUrlQuery。 */
export function searchOfChips(chips: readonly FilterChip[]): string {
  return buildConnectionUrlQuery(queryOfChips(chips));
}

/** URL search → chips。只识别白名单参数，from 等元信息天然不进筛选状态。 */
export function chipsOfSearch(search: string): FilterChip[] {
  const { from: _from, ...query } = parseConnectionUrlQuery(search);
  return chipsOfQuery(query);
}

/** 摘除一枚 chip：字段值清空则整键不产出（与 queryOfChips 口径一致）。 */
export function withoutChipValue(
  query: InfrastructureConnectionQuery,
  field: FilterField,
  value: string,
): InfrastructureConnectionQuery {
  const rest = { ...query };
  if (field === 'keyword') {
    delete rest.keyword;
    return rest;
  }
  const values = fieldValues(query, field).filter((item) => item !== value);
  delete (rest as Record<string, unknown>)[field];
  if (values.length) {
    (rest as Record<string, unknown>)[field] = values;
  }
  return rest;
}

/** 翻转一枚 chip（chips 行与面板「落定 token」共用同一入口，两处行为必然一致）。 */
export function withToggledChipValue(
  query: InfrastructureConnectionQuery,
  field: FilterField,
  value: string,
): InfrastructureConnectionQuery {
  if (field === 'keyword') {
    // keyword 单值：同词再敲=清除（与 chips 摘除同一语义）
    return (query.keyword || '').trim() === value
      ? withoutChipValue(query, field, value)
      : { ...query, keyword: value };
  }
  const values = fieldValues(query, field);
  return values.includes(value)
    ? withoutChipValue(query, field, value)
    : { ...query, [field]: [...values, value] };
}

/** 当前筛选是否为空（空态判定与「重置全部」的可用性共用）。 */
export function hasActiveChips(query: InfrastructureConnectionQuery): boolean {
  return chipsOfQuery(query).length > 0;
}
