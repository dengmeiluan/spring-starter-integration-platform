/**
 * 2026-09-07 第四十三轮：抽屉内面板子表交互升级的纯函数层。
 * 用户反馈「弹窗里的表格太简陋」——面板子表此前无排序；这里提供统一的
 * 单元格比较器：千分位数值按数值序，'—'/空恒沉尾，文本按中文 locale。
 * 排序是纯视图层（antd sorter 基于 dataSource record 比较），不改服务端
 * 下发的展示序语义（未排序时保持原数组序——堆积降序等）。
 */
import { parsePanelNumber } from './panelSparkline.ts';

/* 第四十四轮（2026-09-07 可视化轴第三批）：存储分布占比条纯函数层。
   服务端 formatBytes 输出形态固定（"<x> B" / "%.1f KiB|MiB|GiB|TiB|PiB"，
   二进制进位 1 位小数），这里做精确逆解析——与 41/42 轮同哲学：客户端解析
   服务端格式化值只做相对/占比编码，不重新格式化（图例仍展示服务端原文）。 */

const BYTE_UNITS: Record<string, number> = {
  B: 1,
  KiB: 1024,
  MiB: 1024 ** 2,
  GiB: 1024 ** 3,
  TiB: 1024 ** 4,
  PiB: 1024 ** 5,
};

/** 逆解析服务端 formatBytes 输出为字节数（十进制单位 GB/MB 等不认识→null）。 */
export function parseByteSizeText(raw: string | undefined): number | null {
  if (!raw) {
    return null;
  }
  const match = raw.trim().match(/^([\d.]+)\s*(B|KiB|MiB|GiB|TiB|PiB)$/);
  if (!match) {
    return null;
  }
  const value = Number(match[1]);
  if (!Number.isFinite(value)) {
    return null;
  }
  return Math.round(value * BYTE_UNITS[match[2]]);
}

export const STORAGE_DATA_LABELS = ['数据大小', '数据体量'];
export const STORAGE_INDEX_LABELS = ['索引大小', '索引体量'];

export interface StorageSplit {
  dataLabel: string;
  dataText: string;
  dataBytes: number;
  indexLabel: string;
  indexText: string;
  indexBytes: number;
}

/**
 * 从同一 KV section 中提取成对的「数据/索引」存储值（TABLE 概览与 DATABASE
 * 汇总两套 label 集合；缺边或不可逆解析返回 null——诚实降级为不画条）。
 */
export function storageSplitOf(
  entries: { label: string; value: string }[] | null | undefined,
): StorageSplit | null {
  if (!entries) {
    return null;
  }
  let data: { label: string; text: string; bytes: number } | null = null;
  let index: { label: string; text: string; bytes: number } | null = null;
  for (const entry of entries) {
    if (STORAGE_DATA_LABELS.includes(entry.label) && !data) {
      const bytes = parseByteSizeText(entry.value);
      if (bytes !== null) {
        data = { label: entry.label, text: entry.value, bytes };
      }
    } else if (STORAGE_INDEX_LABELS.includes(entry.label) && !index) {
      const bytes = parseByteSizeText(entry.value);
      if (bytes !== null) {
        index = { label: entry.label, text: entry.value, bytes };
      }
    }
  }
  if (!data || !index) {
    return null;
  }
  return {
    dataLabel: data.label,
    dataText: data.text,
    dataBytes: data.bytes,
    indexLabel: index.label,
    indexText: index.text,
    indexBytes: index.bytes,
  };
}

/** 占位/空值判定：服务端用 '—' 表示无值，空串同义。 */
export function isEmptyCellValue(value: string | undefined): boolean {
  return value === undefined || value === null || value === ''
    || value.trim() === '' || value.trim() === '—';
}

/** 面板子表单元格比较器（千分位数值→数值序；空/占位沉尾；其余中文 locale）。 */
export function compareCellValues(a: string | undefined, b: string | undefined): number {
  const emptyA = isEmptyCellValue(a);
  const emptyB = isEmptyCellValue(b);
  if (emptyA && emptyB) {
    return 0;
  }
  if (emptyA) {
    return 1;
  }
  if (emptyB) {
    return -1;
  }
  const numericA = parsePanelNumber(a) ?? parseByteSizeText(a);
  const numericB = parsePanelNumber(b) ?? parseByteSizeText(b);
  if (numericA !== null && numericB !== null) {
    return numericA - numericB;
  }
  // 混合列（数值+文本）数值在前，其余按中文 locale 稳定比较
  if (numericA !== null) {
    return -1;
  }
  if (numericB !== null) {
    return 1;
  }
  return String(a).localeCompare(String(b), 'zh-Hans-CN');
}

/**
 * 条形编码值解析（第四十六轮）：千分位纯数值（堆积）优先，字节格式化文本
 * （数据量/索引量/总量等 formatBytes 输出）兜底——两类量纲列共用同一相对
 * 条形编码，列内归一化口径不变。
 */
export function barValueOf(raw: string | undefined): number | null {
  return parsePanelNumber(raw) ?? parseByteSizeText(raw);
}

/* 第四十七轮：面板子表列宽拖拽+记忆。widthKey=panelKind|sectionKey|columnIndex
   （同类型面板共享列宽记忆，与资源无关）；宽度合法域 [60,800]，脏值丢弃。
   存储载荷 JSON：{ [widthKey]: px }。 */

export const PANEL_COL_WIDTHS_STORAGE_KEY = 'infra.panel.colWidths.v1';
export const PANEL_COL_MIN_WIDTH = 60;
export const PANEL_COL_MAX_WIDTH = 800;

export function panelWidthKey(
  panelKind: string,
  sectionKey: string,
  columnIndex: number,
): string {
  return `${panelKind}|${sectionKey}|${columnIndex}`;
}

export function clampPanelColWidth(px: number): number {
  return Math.min(PANEL_COL_MAX_WIDTH, Math.max(PANEL_COL_MIN_WIDTH, Math.round(px)));
}

/** 解析存储载荷（脏值静默丢弃回默认——与 tablePrefs 同守卫纪律）。 */
export function parsePanelColWidths(raw: string | null): Record<string, number> {
  if (!raw) {
    return {};
  }
  try {
    const parsed = JSON.parse(raw) as Record<string, unknown>;
    const widths: Record<string, number> = {};
    Object.keys(parsed || {}).forEach((key) => {
      const value = parsed[key];
      if (typeof value === 'number' && Number.isFinite(value)
        && value >= PANEL_COL_MIN_WIDTH && value <= PANEL_COL_MAX_WIDTH) {
        widths[key] = value;
      }
    });
    return widths;
  } catch {
    return {};
  }
}
