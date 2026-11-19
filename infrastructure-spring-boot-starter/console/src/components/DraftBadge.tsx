/**
 * 草稿恢复徽标（2026-11-19，React 版草稿三件套之二）。
 *
 * <p>useScopedDraft 挂载时复原了非默认草稿 → 调用方以 restored 控制显隐；
 * 「✕」只回调 onClear，清稿动作（回到哪组默认值、要不要重拉数据）归调用方——
 * 徽标不持有任何状态，保持纯展示（与被参照的 ES DraftBadge 同法则）。
 *
 * <p>视觉走最弱一档（mcp-muted 三级字 + 链接色 ✕）：提示「现场回来了」而非打扰。
 * 全部内联样式/复用既有类，零 CSS 净增——样式预算余量是全仓共享的稀缺资源。
 */
interface DraftBadgeProps {
  /** useScopedDraft 的 restored：确实从盘上恢复过非默认草稿才渲染。 */
  restored: boolean;
  /** 点 ✕：丢弃恢复的草稿，回到默认内容。 */
  onClear: () => void;
}

export default function DraftBadge({ restored, onClear }: DraftBadgeProps) {
  if (!restored) {
    return null;
  }
  return (
    <span
      className="mcp-muted"
      style={{ display: 'inline-flex', alignItems: 'center', gap: 'var(--infra-space-1)', whiteSpace: 'nowrap' }}
    >
      已恢复上次筛选
      <button
        type="button"
        className="mcp-link-button"
        aria-label="丢弃恢复的筛选，回到默认"
        title="丢弃恢复的筛选，回到默认"
        onClick={onClear}
      >
        ✕
      </button>
    </span>
  );
}
