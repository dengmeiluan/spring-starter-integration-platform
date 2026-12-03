import { Alert, Button } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import type { CSSProperties, ReactNode } from 'react';

/**
 * 面板 / 抽屉「加载失败 + 重试」的唯一实现（2026-12-02 收敛同职责多实现）。
 *
 * <h3>为什么抽</h3>
 * 全站有 14+ 处「`<Alert type="error" showIcon message=… description=… action={<Button>重试</Button>}>`」
 * 逐字同形，各写各的：标题属性一半用 `message=`（antd 6 已 deprecated）、一半用 `title=`，
 * 重试按钮有时带 ReloadOutlined 有时不带——同一个「面板失败了，点这里重试」语义三种长相。
 *
 * <h3>约定</h3>
 * - 标题走 antd 6 的 `title`（`message` 已 deprecated，同一 Alert 不再两种写法）；
 * - 重试按钮统一 `size="small"` + ReloadOutlined；
 * - `description` 必须写「这不代表没有数据」一类的诚实口径（调用方负责措辞，组件不管内容）。
 */
export interface LoadFailureAlertProps {
  /** 标题：什么没加载出来（如「历史列表未加载」）。 */
  title: ReactNode;
  /** 说明：为什么失败 / 失败不代表什么（诚实口径）。 */
  description?: ReactNode;
  /** 重试回调；缺省时不渲染重试按钮（少数场景重试入口在别处）。 */
  onRetry?: () => void;
  /** 重试按钮文字（缺省「重试」）。 */
  retryText?: string;
  className?: string;
  /** 外边距等布局微调（极少用；多数场景间距应由宿主容器 gap 承担）。 */
  style?: CSSProperties;
}

export function LoadFailureAlert({
  title,
  description,
  onRetry,
  retryText = '重试',
  className,
  style,
}: LoadFailureAlertProps) {
  return (
    <Alert
      type="error"
      showIcon
      className={className}
      style={style}
      title={title}
      description={description}
      action={onRetry ? (
        <Button size="small" icon={<ReloadOutlined />} onClick={onRetry}>
          {retryText}
        </Button>
      ) : undefined}
    />
  );
}

export default LoadFailureAlert;
