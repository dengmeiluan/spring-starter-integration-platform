/*
 * 列宽按容器收缩（2026-12-02，收编自配置中心旧实现 fitCcColWidths）。
 *
 * 背景：配置中心主列表在 1024 档曾按容器预算等比收缩列宽（旧自绘网格时期），
 * 收编到统一表格引擎后这条行为丢了 —— 220+170+200+120+100=810 在 627 宽容器里
 * 横滚 183px（断点门禁实测 198）。收缩规则必须与列宽手柄/偏好共存：
 *
 *  - 用户手动调过任一列 → 不收缩（偏好优先，允许横滚）；
 *  - 声明总宽 ≤ 容器 → 不收缩；
 *  - 否则等比收缩到容器宽，但每列不低于 minWidth。
 */
export function fitColumnWidths(
  declared: Record<string, number>,
  containerWidth: number,
  minWidth: number,
  userOverrides: Record<string, number>,
  /** 按列下限（可选）：短枚举/标识列不能被等比收缩裁成同前缀（如格式列 PROPERTIES）。
   *  给了下限的列视为**固定宽**（取该值，不再参与余量分配）；未给的列吃剩余宽、按声明比例分。
   *  未传该参数时保持原「等比 + 全局 minWidth」算法（向后兼容）。 */
  perColumnMinWidths?: Record<string, number>,
): Record<string, number> | null {
  const keys = Object.keys(declared);
  if (keys.length === 0 || containerWidth <= 0) return null;
  if (keys.some((key) => userOverrides[key] !== undefined)) return null;
  const total = keys.reduce((sum, key) => sum + declared[key], 0);
  if (total <= containerWidth) return null;

  const fixedKeys = perColumnMinWidths
    ? keys.filter((key) => (perColumnMinWidths[key] ?? 0) > 0)
    : [];
  if (fixedKeys.length > 0) {
    // 固定列优先：先按声明的固定下限落定，余量按声明比例分给弹性列；
    // 每列仍不低于全局 minWidth。总宽贴近容器、不额外横滚。
    const fitted: Record<string, number> = {};
    fixedKeys.forEach((key) => {
      fitted[key] = Math.max(minWidth, perColumnMinWidths![key]);
    });
    const flexKeys = keys.filter((key) => !fixedKeys.includes(key));
    const fixedSum = fixedKeys.reduce((sum, key) => sum + fitted[key], 0);
    const remaining = containerWidth - fixedSum;
    if (flexKeys.length > 0) {
      const flexDeclared = flexKeys.reduce((sum, key) => sum + declared[key], 0);
      flexKeys.forEach((key) => {
        const share = flexDeclared > 0 ? remaining * (declared[key] / flexDeclared) : 0;
        fitted[key] = Math.max(minWidth, Math.floor(share));
      });
    }
    return fitted;
  }

  // 原算法：纯等比收缩 + 全局 minWidth 垫底。
  const scale = containerWidth / total;
  const fitted: Record<string, number> = {};
  keys.forEach((key) => {
    fitted[key] = Math.max(minWidth, Math.floor(declared[key] * scale));
  });
  return fitted;
}
