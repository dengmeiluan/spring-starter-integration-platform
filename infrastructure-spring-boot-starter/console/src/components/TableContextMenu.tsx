import { useEffect, useRef } from 'react';
import type { ReactNode } from 'react';

/* 二百三十八批 I4：表格右键菜单壳（es CellContextMenu 对位——mask+定位+动作后自动关闭）。
   自绘列表（不依赖 Dropdown），Esc/mask 点击关闭，动作执行后自动关。 */

export interface TableCellMenuItem {
  key: string;
  // ReactNode 而非 string：列头菜单项里有带图标/多段的标签（调用方传 JSX），
  // 原先声明成 string 只是把不匹配藏在「构建不查类型」里。
  label: ReactNode;
  danger?: boolean;
  onClick?: () => void;
}

export function TableContextMenu(props: { x: number; y: number; items: TableCellMenuItem[]; onClose: () => void }) {
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') props.onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [props]);

  const left = Math.min(props.x, window.innerWidth - 200);
  const top = Math.min(props.y, window.innerHeight - Math.min(props.items.length * 32 + 16, 400));

  return (
    <div
      role="presentation"
      style={{ position: 'fixed', inset: 0, zIndex: 1200 }}
      onClick={props.onClose}
      onContextMenu={(e) => { e.preventDefault(); props.onClose(); }}
    >
      <div
        ref={ref}
        role="menu"
        tabIndex={-1}
        /* 二百四十四批：类名补挂（冒烟/CSS 可定位）+ 令牌改既有语义键——
           此前 --infra-bg-elevated/--infra-danger 两键不存在（未登记进色板），
           暗色下 fallback #fff 让菜单白底黑字（fallback 漂移病类，216/53 批同款） */
        className="infra-ctx-menu"
        style={{
          position: 'fixed', left, top, zIndex: 1201, minWidth: 176, padding: 5,
          background: 'var(--infra-card-bg)', border: '1px solid var(--infra-border)',
          borderRadius: 8, boxShadow: '0 6px 24px rgba(0,0,0,.18)',
        }}
        onClick={(e) => e.stopPropagation()}
        onKeyDown={(e) => { if (e.key === 'Escape') props.onClose(); }}
      >
        {props.items.map((it) => (
          <button
            key={it.key}
            style={{
              display: 'flex', alignItems: 'center', width: '100%', padding: '6px 10px',
              border: 0, background: 'transparent', borderRadius: 5, cursor: 'pointer',
              fontSize: 12.5, textAlign: 'left', color: it.danger ? 'var(--infra-error)' : 'inherit',
            }}
            onClick={() => { it.onClick?.(); props.onClose(); }}
          >
            {it.label}
          </button>
        ))}
      </div>
    </div>
  );
}
