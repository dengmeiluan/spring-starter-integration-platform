import { ClearOutlined } from '@ant-design/icons';
import { Button } from 'antd';

/**
 * 「清除全部筛选」：全站唯一的重置筛选动作组件（2026-12-03）。
 *
 * <h3>为什么收编</h3>
 * 同一动作在 12 处有四种文案（清除筛选 / 清空筛选 / 清除全部筛选 / 重置筛选）
 * 与三种形态（antd 默认钮 + 清除图标 / 默认小钮 / text·link 文字钮）。资源中心
 * 2026-11-29 已定口径：全站同一动作同一词——用户要能确认「清除」连关键词一起清
 * （实际都清）。文案与图标不该由各页各抄一份。
 *
 * <h3>两档形态</h3>
 * - **action**（默认）：空态/引导区的下一步动作——默认档按钮 + 清除图标，可 `size="small"`。
 * - **quiet**：工具栏/筛选行里的次级出口——`text` 小字钮，不抢主操作。
 *
 * 只在动作真的会清空**全部**筛选时使用；单维度清空（如「清除来源筛选」）不是本组件。
 */
export function ResetFiltersButton({
  onClick,
  variant = 'action',
  size = 'middle',
  disabled = false,
}: {
  onClick: () => void;
  variant?: 'action' | 'quiet';
  size?: 'small' | 'middle';
  disabled?: boolean;
}) {
  if (variant === 'quiet') {
    return (
      <Button type="text" size="small" disabled={disabled} onClick={onClick}>
        清除全部筛选
      </Button>
    );
  }
  return (
    <Button icon={<ClearOutlined />} size={size} disabled={disabled} onClick={onClick}>
      清除全部筛选
    </Button>
  );
}

export default ResetFiltersButton;
