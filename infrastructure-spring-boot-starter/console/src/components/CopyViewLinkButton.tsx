import { LinkOutlined } from '@ant-design/icons';
import { Button } from 'antd';
import { useState } from 'react';

/**
 * 「复制视图链接」按钮（2026-11-19）。
 *
 * <h3>为什么抽成组件</h3>
 * 三个中心都需要同一件事：把**当前这一屏**（命名空间/筛选/分组/页码，都在 URL 里）发给同事。
 * 配置中心先做了一个内联版本，另两个中心没有——这正是"同一能力只在某页有"的典型不一致。
 *
 * <h3>为什么不用 `message.success`</h3>
 * 实测 antd 6 的**静态 `message` 在没有 `App` 上下文时静默不显示**：点了没反应，
 * 用户会以为按钮坏了。改用按钮自身文案反馈（1.6s 内显示结果），不依赖 provider。
 * 而且**复制失败时不假装成功**——剪辑板在非安全上下文/iframe 里会拒绝，这时如实显示失败。
 */
export interface CopyViewLinkButtonProps {
  /** 按钮文案（默认「复制视图链接」）。 */
  label?: string;
  /** 复制成功后的文案。 */
  copiedLabel?: string;
  /** 复制失败后的文案（真实浏览器之外，如无剪贴板权限的自动化环境会走到这里）。 */
  failedLabel?: string;
  /** 覆盖被复制的 URL（默认取当前 location 的完整地址）。 */
  url?: () => string;
}

export function CopyViewLinkButton({
  label = '复制视图链接',
  copiedLabel = '已复制',
  failedLabel = '复制失败，请从地址栏复制',
  url,
}: CopyViewLinkButtonProps) {
  const [state, setState] = useState<'idle' | 'copied' | 'failed'>('idle');

  const settle = (ok: boolean) => {
    setState(ok ? 'copied' : 'failed');
    window.setTimeout(() => setState('idle'), 1600);
  };

  const copy = () => {
    const target = url
      ? url()
      : `${window.location.origin}${window.location.pathname}${window.location.search}${window.location.hash}`;
    if (navigator.clipboard?.writeText) {
      navigator.clipboard.writeText(target).then(() => settle(true)).catch(() => settle(false));
    } else {
      settle(false);
    }
  };

  return (
    <Button icon={<LinkOutlined />} onClick={copy} title="复制当前视图链接（含筛选条件）">
      {state === 'copied' ? copiedLabel : (state === 'failed' ? failedLabel : label)}
    </Button>
  );
}

export default CopyViewLinkButton;
