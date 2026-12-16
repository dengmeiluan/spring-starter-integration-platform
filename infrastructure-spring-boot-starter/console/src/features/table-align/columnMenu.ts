/**
 * 列头右键菜单（2026-12-02 合并重复实现）。
 *
 * <p>连接中心与资源中心此前各写一份 `columnMenuItems`（约 35 行），逻辑逐行同构：
 * 复制列名 → 隐藏此列 → 置首/左移/右移 → 冻结到此列 → 取消冻结；差异只在
 * 「列定义查找」「可见序来源」「复制动作」三处。用户令「多套相同职责组件必须合并
 * 单一组件」，故此处收成唯一实现，宿主只提供这三处与动作回调。</p>
 */
export interface ColumnMenuContext {
  /** 列定义（仅用 title / fixed 两个字段；fixed 在 antd 里是 'left'|'right'，只判真值）。 */
  def?: { title?: string; fixed?: unknown } | null;
  /** 声明的列序（已按用户顺序排好）的 key 列表。 */
  orderedKeys: string[];
  /** 本列在**渲染**结果中的序号；-1 表示当前不可见（被隐藏 / 不在表内）。 */
  renderedIndex: number;
  /** 当前冻结列数（未设置有 1 的恒冻结语义）。 */
  freezeN: number;
}

export interface ColumnMenuActions {
  copyTitle: () => void;
  hide: () => void;
  move: (direction: 'first' | 'prev' | 'next') => void;
  freeze: (n: number) => void;
  unfreeze: () => void;
}

export interface ColumnMenuItem {
  key: string;
  label: string;
  disabled?: boolean;
  onClick: () => void;
}

export function buildColumnMenuItems(
  colKey: string,
  ctx: ColumnMenuContext,
  actions: ColumnMenuActions,
): ColumnMenuItem[] {
  const { def, orderedKeys, renderedIndex, freezeN } = ctx;
  const idx = orderedKeys.indexOf(colKey);
  const freezeCount = Math.max(freezeN ?? 0, 1);
  const isVisible = renderedIndex >= 0;
  const items: ColumnMenuItem[] = [
    { key: 'copy-title', label: '复制列名', onClick: actions.copyTitle },
  ];
  if (isVisible && !def?.fixed) {
    items.push({ key: 'hide', label: '隐藏此列', onClick: actions.hide });
  }
  if (isVisible) {
    items.push(
      { key: 'first', label: '此列置首', disabled: idx <= 0, onClick: () => actions.move('first') },
      { key: 'prev', label: '左移一列', disabled: idx <= 0, onClick: () => actions.move('prev') },
      { key: 'next', label: '右移一列', disabled: idx >= orderedKeys.length - 1, onClick: () => actions.move('next') },
    );
  }
  if (isVisible && renderedIndex + 1 > freezeCount) {
    items.push({ key: 'freeze', label: '冻结到此列', onClick: () => actions.freeze(renderedIndex + 1) });
  }
  if ((freezeN ?? 0) > 0) {
    items.push({ key: 'unfreeze', label: '取消冻结', onClick: actions.unfreeze });
  }
  return items;
}
