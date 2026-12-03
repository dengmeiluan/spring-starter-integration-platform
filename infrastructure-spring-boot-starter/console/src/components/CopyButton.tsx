import { CopyOutlined } from '@ant-design/icons';
import { Button, Tooltip } from 'antd';
import type { MouseEvent } from 'react';
import { useAuthStore } from '../store/auth';

/**
 * 「复制」行内按钮的唯一实现（2026-12-02 收敛同职责多实现）。
 *
 * 全站有 24 个「复制」入口，此前各页各写一段 `Tooltip + <Button type="text"
 * icon={<CopyOutlined/>} aria-label=… title=… onClick=…>`：尺寸档、aria 文案、是否
 * stopPropagation、复制通道（copyWithManualFallback / copyWithToast / 自写）都各写各的，
 * 已经出现过「点了没反应 / 无内容摘要 / 空串假成功」这几类分叉。
 *
 * 本组件只负责**按钮外壳与语义**（图标、尺寸、tooltip、可访问名、阻断冒泡）；复制动作
 * 由调用方传入 `onCopy`——这样既统一了外形，又不把各域复制口径（连接名去掩码、
 * 字段名、坐标拼接…）硬塞进一个函数。想走全站统一回执的调用方直接 `onCopy={() => copyWithToast(v, l)}`。
 */
export interface CopyButtonProps {
  /** 可访问名 + 默认 tooltip 文案，如「复制连接名」。 */
  label: string;
  /** 点击时执行复制（调用方决定走哪条复制通道）。 */
  onCopy: () => void;
  /** 覆盖 tooltip 文案（缺省用 label）。 */
  tooltip?: string;
  /** 不包 Tooltip（少量详情行只给 aria-label，悬停不弹气泡）。 */
  bare?: boolean;
  /** 按钮尺寸档：行内轻钮 small、详情区默认 md。 */
  size?: 'small' | 'middle';
  /** 是否阻断冒泡（可点行里用 true，防点复制误开抽屉）。 */
  stopPropagation?: boolean;
  className?: string;
  /** 禁用（如值为空/掩码时置灰而非隐藏）。 */
  disabled?: boolean;
  /** 按钮文字（带文字的复制按钮形态，如「复制契约」）；缺省为纯图标钮。 */
  text?: string;
  /** antd Button 类型：轻量行内用 text（缺省），链接样式用 link，主操作用 primary。 */
  type?: 'text' | 'link' | 'primary' | 'default';
  /** 复制通道是异步握手（如密钥解密）时置 true：按钮出 loading 并禁点。 */
  loading?: boolean;
  /**
   * 权限门（如 infra:connection:config）：无权限时不渲染——与 components/PermissionButton
   * 同一判据（permissions.includes，selector 返回原始布尔值以触发重渲染）。
   */
  permission?: string;
}

export function CopyButton({
  label,
  onCopy,
  tooltip,
  bare = false,
  size = 'small',
  stopPropagation = false,
  className,
  disabled,
  text,
  type = 'text',
  loading,
  permission,
}: CopyButtonProps) {
  const permitted = useAuthStore((state) => (permission ? state.permissions.includes(permission) : true));
  const handleClick = (event: MouseEvent) => {
    if (stopPropagation) {
      event.stopPropagation();
    }
    onCopy();
  };
  if (!permitted) {
    return null;
  }
  const button = (
    <Button
      /* 图标钮/文字钮都必须有可访问名：aria-label 恒取 label（图标形态没有可见文本）。 */
      aria-label={label}
      className={className}
      disabled={disabled}
      icon={<CopyOutlined />}
      loading={loading}
      size={size}
      type={type}
      onClick={handleClick}
    >
      {text}
    </Button>
  );
  return bare ? button : <Tooltip title={tooltip ?? label}>{button}</Tooltip>;
}

export default CopyButton;
