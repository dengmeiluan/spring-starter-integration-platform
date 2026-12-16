// 记忆性 #6 泛化（2026-09-04）：类型/纯函数下沉 tablePrefs.ts（资源中心同源复用），
// 本文件只保留连接中心域的默认列集与既有导出面（页面 import 零改动）。
// 2026-11-19 CMP R6（对标 ES 法则 7）：文末扩展「列布局命名 preset」内核——
// localStorage 动态键空间 infra.conn.tablePreset.v1:<name>（条目）/infra.conn.tablePresetIndex.v1
// （名册），不走 prefsAllowlist 字面量登记；⚠ 待 Lead 在 prefsKeys.ts 登记两个前缀（键空间
// 约定全文见文末节头注释）。
import {
  applyColumnOrder,
  DENSITIES,
  mergeTablePrefs,
  visibleColumns,
  scrollXOf,
  widthOf,
  type ColumnDef,
  type Density,
  type TablePrefs,
} from '../tablePrefs.ts';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';
export { DENSITIES, visibleColumns, scrollXOf, widthOf };
export type { ColumnDef, Density, TablePrefs };

/**
 * Plan2-B3 主行四槽位（设计文档 7.1）：连接名+环境 / 实例坐标 / 健康（仅异常时出现）/
 * 复制连接串（操作列首项即复制）。取消「验证」「解析」「环境」三列——环境并入连接名槽，
 * 验证与解析被健康槽取代；「凭据来源」降为连接名下方浅色后缀（溯源，不是状态）。
 * 健康列对 HEALTHY 行渲染零元素（健康即沉默的机械守卫在 connectionsView 测试与
 * 页面契约两侧钉死）。
 * 连接名 fixed left（规格 D6 冻结列，antd 6 在 scroll.x 存在时原生 sticky）。
 *
 * 2.0.53 列宽再平衡（DOM 实测驱动）：provider/凭据单元格改上下堆叠后，按各列内容
 * 真实需求定宽；架构列转默认隐藏——与工具栏架构分段器（同维筛选）信息重复，列设置
 * 可开。默认可见 7 列总宽 1132 + 勾选列 ≈1176，实测容器 1198 内无横向滚动条。
 */
export const DEFAULT_COLUMNS: ColumnDef[] = [
  // 坐标台（2026-11-13）：身份先行——连接名是行的主角，本就在左侧冻结列，
  // 顺序上也要排第一。Provider/产品退到身份之后，读一行先读「这是什么」再读「它从哪来」。
  // 2026-12-08：1280 档实测表内容宽 1006px，旧 7 列合计 1060 + 注入列 96 = 1156 把「凭据」腰斩、
  // 「操作」推出视口。按内容真实底宽收敛至 900 + 96 = 996px（1280 档零裁切零横滚；1440+ 档由
  // connectionColumns.computeLastColumnFill 将余宽全部自动补回「连接名」列），同时保住 PolarDB PostgreSQL（154px）完整展示。
  { key: 'name', title: '连接名', width: 188, visible: true, fixed: 'left' },
  { key: 'provider', title: '提供方', width: 84, visible: true },
  { key: 'product', title: '产品', width: 154, visible: true },
  { key: 'instance', title: '实例坐标', width: 134, visible: true },
  { key: 'health', title: '健康', width: 142, visible: true },
  { key: 'credential', title: '凭据', width: 116, visible: true },
  { key: 'architecture', title: '架构', width: 100, visible: false },
  { key: 'actions', title: '操作', width: 82, visible: true },
  { key: 'namespace', title: 'Namespace', width: 150, visible: false },
  { key: 'dataId', title: 'Data ID', width: 200, visible: false },
];

/** 窄档列集：Provider/产品并入名称行、操作列让位（行点击开详情），
    避免 390 下身份列被挤出视口或与右冻结操作列重叠。 */
export function compactColumns<T extends { key: string }>(columns: T[], compact: boolean): T[] {
  return compact
    ? columns.filter((column) => !['provider', 'product', 'actions'].includes(column.key))
    : columns;
}

/** 持久化载荷合并：hidden 列名数组 + density；非法载荷回退默认。localStorage 读写由组件层做。 */
const RESTORED_COL_MIN_WIDTHS: Record<string, number> = {
  product: 148,
  actions: 76,
};

export const mergeColumnPrefs = (raw: string | null): TablePrefs => {
  const merged = mergeTablePrefs(DEFAULT_COLUMNS, raw);
  if (!merged.widths) {
    return merged;
  }
  let adjusted: Record<string, number> | null = null;
  for (const [key, floor] of Object.entries(RESTORED_COL_MIN_WIDTHS)) {
    const saved = merged.widths[key];
    if (typeof saved === 'number' && saved < floor) {
      adjusted = adjusted ?? { ...merged.widths };
      adjusted[key] = floor;
    }
  }
  return adjusted ? { ...merged, widths: adjusted } : merged;
};

/* ── 列布局命名 preset（2026-11-19，CMP R6 内核先行：对标 ES 法则 7）──
   为什么：tablePrefs.v2 只有「当前一份」，列被调乱后没有「一键回到我上次调好的
   那版」的救急出口——preset 把整套列布局（五件套）存成命名快照，随存随回。
   （ES 参照：ui/src/composables/useTablePrefs.ts:191-272，快照/应用/删除三操作，
   apply 时对当前列集过滤失效列防陈旧污染——本节同口径。）
   ── 键空间约定 ──
   条目键 infra.conn.tablePreset.v1:<name> + 名册键 infra.conn.tablePresetIndex.v1。
   动态键经下方小写取键函数拼出，prefsAllowlist 的字面量/大写常量扫描有意不覆盖
   （与 infra.draft.v1 前缀同一豁免形态）；载荷破坏性变更升 v2 前缀，不原地改语义。
   ⚠ 待 Lead 登记：infra.conn.tablePreset.v1 / infra.conn.tablePresetIndex.v1 两个前缀
   进 prefsKeys.ts——本节不越权改注册表（注意 :<name> 后缀不匹配现有命名约定正则，
   登记形态由 Lead 裁决）。
   ⚠ React 接线（工具栏 ⋯ 菜单）由 Lead 后续裁决——本节纯函数+存储，零 React 依赖。 */

/** preset 快照（八字段）：五件套（列显隐 hidden / 密度 density / 列宽 widths /
 *  列序 order / 冻结 freezeN）+ 可见列顺序 visibleOrder（列序×显隐的渲染口径，
 *  审计回放「当时长什么样」）+ 版本 v + 落档时间 savedAt。全按现有类型拼，
 *  不发明新形状；可选字段在快照端统一转非可选（空值归 []/{}/0），形状稳定可往返。 */
export interface TablePrefsSnapshot {
  v: 1;
  hidden: string[];
  density: Density;
  widths: Record<string, number>;
  order: string[];
  freezeN: number;
  visibleOrder: string[];
  savedAt: string;
}

/** 名册条目：UI 下拉只需要的两样——名字 + 落档时间。 */
export interface PresetCatalogEntry {
  name: string;
  savedAt: string;
}
/** 名册：按首次登记顺序排列的 preset 目录。 */
export type PresetCatalog = PresetCatalogEntry[];

// 小写取键函数（非全大写常量）：动态键空间不触发 prefsAllowlist 字面量扫描（见节头注释）。
const presetEntryKey = (name: string) => `infra.conn.tablePreset.v1:${name}`;
const presetIndexKey = () => 'infra.conn.tablePresetIndex.v1';

/** 当前偏好 → 八字段快照（除取钟外纯函数）。 */
export function snapshotOf(prefs: TablePrefs): TablePrefsSnapshot {
  return {
    v: 1,
    hidden: prefs.columns.filter((c) => !c.visible).map((c) => c.key),
    density: prefs.density,
    widths: { ...prefs.widths },
    order: [...prefs.order ?? []],
    freezeN: prefs.freezeN ?? 0,
    visibleOrder: applyColumnOrder(prefs.columns, prefs.order)
      .filter((c) => c.visible)
      .map((c) => c.key),
    savedAt: new Date().toISOString(),
  };
}

/** 名册原始读（私有）：坏 JSON/非数组/非字符串项全静默回落空名册——手改过的
 *  localStorage 不该炸页面（与 mergeTablePrefs 的回落纪律同源）。 */
function readPresetNames(): string[] {
  try {
    const parsed: unknown = JSON.parse(consolePrefsStorage.getItem(presetIndexKey()) ?? '[]');
    return Array.isArray(parsed) ? parsed.filter((x): x is string => typeof x === 'string') : [];
  } catch {
    return [];
  }
}

function writePresetNames(names: string[]): void {
  try {
    consolePrefsStorage.setItem(presetIndexKey(), JSON.stringify(names));
  } catch {
    // 存储不可用（隐私模式/SSR）：写失败静默——读侧永远有空名册回落
  }
}

/** 读单条快照：缺失 / 坏 JSON / 形状不对（v≠1、数组/字符串字段缺位）→ null；
 *  更深的净化（失效列过滤、宽度边界）由 applyPreset 对着当前列集做。 */
export function readPreset(name: string): TablePrefsSnapshot | null {
  try {
    const parsed: unknown = JSON.parse(consolePrefsStorage.getItem(presetEntryKey(name)) ?? 'null');
    if (parsed === null || typeof parsed !== 'object') {
      return null;
    }
    const snap = parsed as Partial<TablePrefsSnapshot>;
    if (snap.v !== 1 || !Array.isArray(snap.hidden) || !Array.isArray(snap.order)
      || !Array.isArray(snap.visibleOrder) || typeof snap.density !== 'string'
      || typeof snap.savedAt !== 'string') {
      return null;
    }
    return snap as TablePrefsSnapshot;
  } catch {
    return null;
  }
}

/** 名册目录（按名册序）：名册里有名但条目缺失/损坏 → 该条不进目录——比渲染一行
 *  点了没反应的空 preset 体面。 */
export function loadPresets(): PresetCatalog {
  return readPresetNames()
    .map((name) => {
      const snap = readPreset(name);
      return snap ? { name, savedAt: snap.savedAt } : null;
    })
    .filter((entry): entry is PresetCatalogEntry => entry !== null);
}

/** 存 preset：空白名拒收（不写盘、名册不变）；同名覆盖条目但**保位**——名册顺序
 *  = 首次登记顺序（ES 实现是覆盖后移到末尾；这里选保位：「我调好的那版」不该在
 *  列表里跳来跳去）。返回写后名册。 */
export function savePreset(name: string, current: TablePrefs): PresetCatalog {
  const trimmed = name.trim();
  if (!trimmed) {
    return loadPresets();
  }
  try {
    consolePrefsStorage.setItem(presetEntryKey(trimmed), JSON.stringify(snapshotOf(current)));
  } catch {
    return loadPresets(); // 存储不可用：条目没写上，名册不动
  }
  const names = readPresetNames();
  if (!names.includes(trimmed)) {
    writePresetNames([...names, trimmed]);
  }
  return loadPresets();
}

/** 删 preset：名册移名 + 条目键清除两同步（防「名册没了点得到」/孤儿条目占键空间）；
 *  不存在的名字 = 无操作。返回删后名册。 */
export function deletePreset(name: string): PresetCatalog {
  const names = readPresetNames();
  if (!names.includes(name)) {
    return loadPresets();
  }
  writePresetNames(names.filter((n) => n !== name));
  try {
    consolePrefsStorage.removeItem(presetEntryKey(name));
  } catch {
    // 名册已无此名，loadPresets 不会再渲染它；孤儿条目无害
  }
  return loadPresets();
}

/** 应用快照到当前列集（纯函数、不可变、不落盘——落盘走既有 tablePrefs.v2 通道，
 *  由接线方做）：快照里的列不在当前注册表 → 剔除（失效列过滤，防陈旧污染——列
 *  下线后老快照不该把死列名写回偏好；键匹配大小写敏感，与注册表口径一致）；
 *  宽/序/冻结按 mergeTablePrefs 同一口径规范化。全部列被 hidden 覆盖时回落注册表
 *  默认可见——救急出口永远不能把表格清成空。 */
export function applyPreset(snapshot: TablePrefsSnapshot, liveColumns: ColumnDef[]): TablePrefs {
  const liveKeys = new Set(liveColumns.map((c) => c.key));
  const hidden = new Set(snapshot.hidden.filter((k) => typeof k === 'string' && liveKeys.has(k)));
  let columns = liveColumns.map((c) => ({ ...c, visible: !hidden.has(c.key) }));
  if (columns.every((c) => !c.visible)) {
    columns = liveColumns.map((c) => ({ ...c })); // 全隐/全失效：回落注册表默认
  }
  const widths: Record<string, number> = {};
  for (const [key, value] of Object.entries(snapshot.widths ?? {})) {
    if (typeof value === 'number' && Number.isFinite(value)
      && value >= 40 && value <= 1200 && liveKeys.has(key)) {
      widths[key] = value;
    }
  }
  const order = snapshot.order.filter((k) => typeof k === 'string' && liveKeys.has(k));
  const freezeN = Number.isInteger(snapshot.freezeN)
    ? Math.min(Math.max(snapshot.freezeN, 0), liveColumns.length)
    : 0;
  return {
    columns,
    density: (['compact', 'standard', 'loose'] as const).includes(snapshot.density as Density)
      ? (snapshot.density as Density)
      : 'standard',
    widths: Object.keys(widths).length ? widths : undefined,
    order: order.length ? order : undefined,
    // 0 与 undefined 同义（不显式冻结），统一回 undefined——快照往返深相等的关键
    freezeN: freezeN || undefined,
  };
}
