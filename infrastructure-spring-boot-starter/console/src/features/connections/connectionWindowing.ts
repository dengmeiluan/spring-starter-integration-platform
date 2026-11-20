/**
 * 连接表窗口化开关（W22 性能根治，2026-11-20）：小表零成本路径直渲。
 *
 * <h3>阈值依据</h3>
 * 产线实测（CPU 6× 节流、326 条/页 100）：滚动成本不在行数本身，而在
 * 「窗口滑移触发重渲」这一动作——小表开窗口化只收获监听器/切片/占位的
 * 常驻开销，收获不到重渲收敛。80 行 ≈ 密度档下三~四屏，直渲 DOM 成本
 * 可忽略（配置中心 486 行不窗口化滚动 p95 10ms 的对照判例）。
 */
export const CONNECTION_WINDOWING_MIN_ROWS = 80;

/**
 * 是否开启窗口化渲染。≤阈值（含空表）一律直渲：
 * 渲染窗口不生效、滚动监听不挂、占位行为零，dataSource 原引用直通。
 */
export function shouldWindowTable(totalRows: number): boolean {
  return totalRows > CONNECTION_WINDOWING_MIN_ROWS;
}
