import { LinkOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import { notify } from './NoticeHost';

/**
 * 「复制视图链接」按钮（2026-11-19）。
 *
 * <h3>为什么抽成组件</h3>
 * 三个中心都需要同一件事：把**当前这一屏**（命名空间/筛选/分组/页码，都在 URL 里）发给同事。
 * 配置中心先做了一个内联版本，另两个中心没有——这正是"同一能力只在某页有"的典型不一致。
 *
 * <h3>反馈为什么走 notify（2026-11-19 R18 首迁）</h3>
 * 最初用按钮自身文案切换（1.6s 内显示结果），因为 antd 6 静态 `message` 在没有
 * `App` 上下文时**静默不显示**——点了没反应，用户以为按钮坏了（既知坑）。
 * 现在控制台有了单源 NoticeHost（左下角 toast，不依赖 antd App 上下文），
 * 本组件作为第一个消费方迁入，旧的 1.6s 文案状态链路（useState + setTimeout）随之清除。
 * 而且**复制失败时不假装成功**——剪贴板在非安全上下文/iframe 里会拒绝，这时如实提示。
 */
export interface CopyViewLinkButtonProps {
  /** 按钮文案（默认「复制视图链接」）。 */
  label?: string;
  /** 覆盖被复制的 URL（默认取当前 location 的完整地址）。 */
  url?: () => string;
}

export function CopyViewLinkButton({ label = '复制视图链接', url }: CopyViewLinkButtonProps) {
  const copy = () => {
    const target = url
      ? url()
      : `${window.location.origin}${window.location.pathname}${window.location.search}${window.location.hash}`;
    if (navigator.clipboard?.writeText) {
      navigator.clipboard.writeText(target)
        .then(() => notify('视图链接已复制', { tone: 'success' }))
        .catch(() => notify('复制失败，请从地址栏复制', { tone: 'warning' }));
    } else {
      notify('复制失败，请从地址栏复制', { tone: 'warning' });
    }
  };

  return (
    <Button
      className="infra-copy-view-link"
      icon={<LinkOutlined />}
      onClick={copy}
      title="复制当前视图链接（含筛选条件）"
      aria-label={label}
    >
      {label}
    </Button>
  );
}

export default CopyViewLinkButton;
