// 记忆性 #6 泛化（2026-09-04）：类型/纯函数下沉 tablePrefs.ts（资源中心同源复用），
// 本文件只保留连接中心域的默认列集与既有导出面（页面 import 零改动）。
import {
  DENSITIES,
  mergeTablePrefs,
  visibleColumns,
  scrollXOf,
  widthOf,
  type ColumnDef,
  type Density,
  type TablePrefs,
} from '../tablePrefs.ts';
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
  { key: 'name', title: '连接名', width: 252, visible: true, fixed: 'left' },
  { key: 'provider', title: '提供方', width: 130, visible: true },
  { key: 'product', title: '产品', width: 116, visible: true },
  { key: 'instance', title: '实例坐标', width: 164, visible: true },
  { key: 'health', title: '健康', width: 200, visible: true },
  { key: 'credential', title: '凭据', width: 150, visible: true },
  { key: 'architecture', title: '架构', width: 100, visible: false },
  { key: 'actions', title: '操作', width: 64, visible: true },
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
export const mergeColumnPrefs = (raw: string | null): TablePrefs =>
  mergeTablePrefs(DEFAULT_COLUMNS, raw);
