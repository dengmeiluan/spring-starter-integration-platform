import { Button, Dropdown, Segmented, Tooltip } from 'antd';
import { ColumnHeightOutlined } from '@ant-design/icons';
import { DENSITIES, type Density } from './tablePrefs.ts';

/**
 * 表格密度切换的唯一组件（2026-12-02 收编）。
 *
 * <h3>为什么两形态而不是两实现</h3> 同一职责「选行高三档」此前有两套：
 * 连接中心是图标钮 + Dropdown（工具栏挤——五个文字钮占 ~500px 会把查询行挤成
 * 第二行），资源中心是 Segmented 文字三档（工具栏宽裕）。选项映射、当前档
 * Tooltip、aria-label 各写一遍，档位口径靠 DENSITIES 碰巧一致。现在选项/
 * 提示/无障碍名只有这一份，形态差异是 variant 而非第二套控件：
 *   - `icon`：窄工具栏用（图标钮，hover 报当前档）；
 *   - `segmented`：宽工具栏用（三档平铺，一眼可选）。
 */
export const DENSITY_SWITCH_ARIA_LABEL = '表格密度';

const SEGMENT_OPTIONS = DENSITIES.map((density) => ({ label: density.label, value: density.key }));
const MENU_ITEMS = DENSITIES.map((density) => ({ key: density.key, label: density.label }));

export function DensitySwitch({
  value,
  onChange,
  variant = 'segmented',
}: {
  value: Density;
  onChange: (density: Density) => void;
  variant?: 'segmented' | 'icon';
}): React.JSX.Element {
  if (variant === 'icon') {
    const currentLabel = DENSITIES.find((item) => item.key === value)?.label ?? '标准';
    return (
      <Tooltip title={`表格密度：${currentLabel}`}>
        <Dropdown
          trigger={['click']}
          menu={{
            items: MENU_ITEMS,
            selectable: true,
            selectedKeys: [value],
            onClick: (info) => onChange(info.key as Density),
          }}
        >
          <Button icon={<ColumnHeightOutlined />} aria-label={DENSITY_SWITCH_ARIA_LABEL} />
        </Dropdown>
      </Tooltip>
    );
  }
  return (
    <Segmented
      aria-label={DENSITY_SWITCH_ARIA_LABEL}
      size="small"
      value={value}
      onChange={(next) => onChange(next as Density)}
      options={SEGMENT_OPTIONS}
    />
  );
}

export default DensitySwitch;
