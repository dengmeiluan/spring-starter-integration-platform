/**
 * 树/列表的键盘导航索引计算（2026-11-18）。
 *
 * <h3>为什么要它</h3>
 * 资源中心的表格行早就支持 ↑↓/Home/End 导航，而配置中心的「命名空间树」与「分组树」
 * **完全没有键盘导航**——只能用 Tab 一个个过。Tab 会遍历整页所有可聚焦元素，
 * 在几百个分组的目录里等于不可用。这是"可操作性"上的明显缺口，也是三页之间的不一致。
 *
 * <h3>为什么抽成纯函数</h3>
 * 键盘导航的边界最容易错（首行按 ↑ 该不该绕到末行？只有一项时呢？未知按键呢？），
 * 而这些错误在 UI 上很难被注意到。纯函数可以让每个边界都被单测钉住。
 *
 * <p>约定：越界**不环绕**（首行再按 ↑ 仍是首行）——环绕会让"按错了就飞到另一端"，
 * 在长列表里尤其恼人。返回 `null` 表示"这个键不该改变焦点"，调用方保持原样。
 */
export type TreeNavKey = 'ArrowDown' | 'ArrowUp' | 'Home' | 'End' | string;

export function nextTreeIndex(current: number, total: number, key: TreeNavKey): number | null {
  if (total <= 0) {
    return null;
  }
  const clampedCurrent = Math.min(Math.max(current, 0), total - 1);
  switch (key) {
    case 'ArrowDown':
      return Math.min(clampedCurrent + 1, total - 1);
    case 'ArrowUp':
      return Math.max(clampedCurrent - 1, 0);
    case 'Home':
      return 0;
    case 'End':
      return total - 1;
    default:
      return null;
  }
}
