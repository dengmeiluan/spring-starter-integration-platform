import { SettingOutlined } from '@ant-design/icons';
import { Button, Checkbox, Popover, Tooltip } from 'antd';
import type { ReactNode } from 'react';

export interface ColumnSettingsOption {
  key: string;
  title: ReactNode;
  /** 冻结列等核心列不可隐藏。 */
  locked?: boolean;
}

export interface ColumnSettingsPopoverProps {
  columns: ColumnSettingsOption[];
  visibleKeys: string[];
  onChangeVisible: (keys: string[]) => void;
  onResetColumns: () => void;
  hasCustomWidths?: boolean;
  onResetWidths?: () => void;
  /** 额外动作（如列布局视图入口）。 */
  extra?: ReactNode;
  buttonLabel?: string;
}

/**
 * 表格列显隐与列宽复位弹层（2026-12-07 收编唯一实现）。
 * 此前连接页（ConnectionListControls）与资源页（ResourceLocatorPage）各写了一份
 * Popover + Checkbox.Group + 重置列/恢复默认列宽。现在只保留这一个组件。
 */
export function ColumnSettingsPopover({
  columns,
  visibleKeys,
  onChangeVisible,
  onResetColumns,
  hasCustomWidths = false,
  onResetWidths,
  extra,
  buttonLabel = '列设置',
}: ColumnSettingsPopoverProps) {
  return (
    <Popover
      trigger="click"
      placement="bottomRight"
      content={(
        <div className="console-column-settings connection-column-settings">
          <Checkbox.Group
            aria-label="表格列"
            value={visibleKeys}
            onChange={(values) => onChangeVisible(values as string[])}
            options={columns.map((column) => ({
              label: column.title,
              value: column.key,
              disabled: Boolean(column.locked),
            }))}
          />
          <div className="console-column-settings-actions">
            <Button size="small" onClick={onResetColumns}>
              重置列
            </Button>
            {hasCustomWidths && onResetWidths ? (
              <Button size="small" onClick={onResetWidths}>
                恢复默认列宽
              </Button>
            ) : null}
            {extra}
          </div>
        </div>
      )}
    >
      <Tooltip title={buttonLabel}>
        <Button icon={<SettingOutlined />} aria-label={buttonLabel} />
      </Tooltip>
    </Popover>
  );
}

export default ColumnSettingsPopover;
