/**
 * 配置中心列表导出（2026-11-19）：CSV 文本组装的纯函数。
 *
 * <h3>为什么自己写转义而不直接用 tableExport.toCsv</h3>
 * table-align 那套是**全字段无条件包双引号**（表格通用），本页按 RFC 4180 的
 * 最小转义写实一遍：只有含逗号/引号/换行的字段才包引号、内部引号翻倍——
 * 导出的 dataId/group 是给人在 Excel 里读的，无特殊字符的字段裸写更省列宽，
 * 规则也和 Nacos 控制台导出的习惯一致。下载与 BOM 仍复用 tableExport.downloadText
 * （bom: true），不在本模块重做。
 */
import type { ConfigEntry, ConfigGroupRef } from '../../api/configCenter';

/**
 * 单元格转义（RFC 4180）：含逗号 / 双引号 / 换行才包双引号，内部双引号翻倍。
 * 纯字段（绝大多数 dataId）保持裸文本——这是与 tableExport.csvCell
 * （全字段包引号）唯一的口径差异，规则钉在单测里。
 */
function escapeCell(value: string): string {
  if (/[",\r\n]/.test(value)) {
    return '"' + value.replace(/"/g, '""') + '"';
  }
  return value;
}

/** 主列表导出表头：中文对齐列头文案（数据文件/分组/格式），「是否 public」「大小」为页面标签语义。 */
export const CONFIG_LIST_EXPORT_HEAD = ['数据文件', '分组', '是否 public', '格式', '大小（字符）'] as const;

/**
 * 主列表 → CSV 文本。所见即所导：调用方传**当前排序 + 筛选后**的行集
 * （页面上的 visibleEntries），本函数不做任何再过滤/再排序。
 *
 * 口径：
 * - publicGroup 布尔 → 「是/否」（与页面 public/非 public 标签同义，Excel 可直接筛）；
 * - sizeBytes 为 null → 空串。列表端点恒返 null（见 api 注释），**不编造 0**——
 *   0 会被读成「空文件」，与「大小未知」是两回事；
 * - 空列表 → 只有表头行（诚实导出：筛选没命中就是 0 条，不是禁用按钮让人猜）。
 */
export function entriesToCsv(rows: readonly ConfigEntry[]): string {
  return [
    CONFIG_LIST_EXPORT_HEAD.map(escapeCell).join(','),
    ...rows.map((entry) => [
      escapeCell(entry.dataId),
      escapeCell(entry.group),
      entry.publicGroup ? '是' : '否',
      escapeCell(entry.format),
      entry.sizeBytes == null ? '' : String(entry.sizeBytes),
    ].join(',')),
  ].join('\n');
}

/** 跨命名空间（xns）导出表头：该视图的一行是「分组索引」不是「配置文件」，列集不同。 */
export const XNS_LIST_EXPORT_HEAD = ['命名空间', '分组', '配置数'] as const;

/**
 * 跨命名空间分组索引 → CSV 文本。
 *
 * 口径：xns 模式的数据形态是**服务端 group 索引**（命名空间 × 分组 × 配置数），
 * 没有 dataId/format/publicGroup/sizeBytes——导出的是当前可见的索引形态本身，
 * 不为凑主列表列集去逐命名空间再拉配置（那会把一次导出变成几十次数据面请求）。
 * 行集同样由调用方决定（命名空间 chips + 前缀族过滤后的结果，见页面注释）。
 */
export function xnsGroupsToCsv(rows: readonly ConfigGroupRef[]): string {
  return [
    XNS_LIST_EXPORT_HEAD.map(escapeCell).join(','),
    ...rows.map((row) => [
      escapeCell(row.namespaceId),
      escapeCell(row.group),
      String(row.configCount),
    ].join(',')),
  ].join('\n');
}
