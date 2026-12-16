import { CopyOutlined, LinkOutlined } from '@ant-design/icons';
import { Button, Tooltip } from 'antd';
import type { MouseEvent, ReactNode } from 'react';
import { useAuthStore } from '../store/auth';
import { copyWithToast } from '../utils/manualCopy';

/**
 * 全站复制按钮单源（2026-12-07 合并 CopyButton + CopyViewLinkButton + MCP copyText 链接钮）。
 *
 * <p>两种接入方式：</p>
 * <ul>
 *   <li>直接传 `value`（+ 可选 `subject` / `preview`）：走全站唯一通道 {@link copyWithToast}
 *       （剪贴板 + execCommand 验真 + 失败落 ManualCopyDrawer + 统一 toast 回执）；</li>
 *   <li>传 `onCopy`：宿主需要异步解密或自定义拼接时自管执行，仍复用统一按钮外壳与权限门。</li>
 * </ul>
 */
export interface CopyButtonProps {
  /** 可访问名 + 默认 tooltip 文案，如「复制连接名」。 */
  label: string;
  /** 复制动作（与 `value` 二选一；`onCopy` 优先）。 */
  onCopy?: () => void;
  /** 直接要复制的文本（提供即走 copyWithToast 单源兜底链）。 */
  value?: string | null;
  /** copyWithToast 里的对象名称（缺省用 label）。 */
  subject?: string;
  /** 密钥/口令类必须传 false，避免 toast 回显密文片段。 */
  preview?: boolean;
  /** 覆盖 tooltip 文案（缺省用 label）。 */
  tooltip?: string;
  /** 不包 Tooltip（少量详情行只给 aria-label）。 */
  bare?: boolean;
  /** 按钮尺寸档：行内轻钮 small、详情区/工具栏 middle。 */
  size?: 'small' | 'middle';
  /** 是否阻断冒泡（可点行里用 true，防点复制误开抽屉）。 */
  stopPropagation?: boolean;
  className?: string;
  disabled?: boolean;
  /** 按钮文字（带文字的复制按钮形态）；缺省为纯图标钮。 */
  text?: string;
  /** 覆盖图标（缺省 CopyOutlined；视图链接用 LinkOutlined）。 */
  icon?: ReactNode;
  type?: 'text' | 'link' | 'primary' | 'default';
  loading?: boolean;
  /** 权限门：无权限时不渲染。 */
  permission?: string;
}

export function CopyButton({
  label,
  onCopy,
  value,
  subject,
  preview,
  tooltip,
  bare = false,
  size = 'small',
  stopPropagation = false,
  className,
  disabled,
  text,
  icon,
  type = 'text',
  loading,
  permission,
}: CopyButtonProps) {
  const permitted = useAuthStore((state) => (permission ? state.permissions.includes(permission) : true));
  const handleClick = (event: MouseEvent) => {
    if (stopPropagation) {
      event.stopPropagation();
    }
    if (onCopy) {
      onCopy();
      return;
    }
    void copyWithToast(value, subject ?? label, preview === false ? { preview: false } : undefined);
  };
  if (!permitted) {
    return null;
  }
  const button = (
    <Button
      aria-label={text && !label.includes(text) ? `${text}（${label}）` : label}
      className={className}
      disabled={disabled}
      icon={icon ?? <CopyOutlined />}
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

/** 视图链接复制预设（复制当前页面完整 URL 含筛选参数）。 */
export function CopyViewLinkButton({
  label = '复制视图链接',
  url,
}: {
  label?: string;
  url?: () => string;
}) {
  return (
    <CopyButton
      className="infra-copy-view-link"
      icon={<LinkOutlined />}
      type="default"
      size="middle"
      label={label}
      text={label}
      tooltip="复制当前视图链接（含筛选条件）"
      onCopy={() => {
        const target = url
          ? url()
          : `${window.location.origin}${window.location.pathname}${window.location.search}${window.location.hash}`;
        void copyWithToast(target, '视图链接');
      }}
    />
  );
}

export default CopyButton;
