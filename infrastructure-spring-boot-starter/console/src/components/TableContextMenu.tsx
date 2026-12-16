import { Dropdown } from 'antd';
import type { MenuProps } from 'antd';
import type { ReactNode } from 'react';

export interface TableCellMenuItem {
  key: string;
  label: ReactNode;
  danger?: boolean;
  onClick?: () => void;
}

export function TableContextMenu(props: {
  x: number;
  y: number;
  items: TableCellMenuItem[];
  onClose: () => void;
}) {
  const menuItems: MenuProps['items'] = props.items.map((item) => ({
    key: item.key,
    label: item.label,
    danger: item.danger,
    onClick: () => {
      item.onClick?.();
      props.onClose();
    },
  }));

  return (
    <Dropdown
      trigger={['contextMenu']}
      placement="bottomLeft"
      autoFocus
      open
      onOpenChange={(open) => { if (!open) props.onClose(); }}
      menu={{ items: menuItems }}
    >
      <button
        type="button"
        aria-label="表格上下文菜单"
        tabIndex={-1}
        className="infra-context-menu-trigger"
        style={{ position: 'fixed', left: props.x, top: props.y, width: 1, height: 1, opacity: 0, pointerEvents: 'none' }}
      />
    </Dropdown>
  );
}
