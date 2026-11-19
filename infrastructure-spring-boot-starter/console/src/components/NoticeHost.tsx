// 左下角 toast 通知单源（2026-11-19，CMP R18）。
//
// <h3>为什么要有这个组件</h3>
// 对标 ES 控制台 toast 附动作按钮的能力（其 stores/app.ts 的 notify 第三参
// {action:{label,onClick}}）。infra 现状是两条反馈链路并存：antd 静态 message
// （无 App 上下文时**静默不显示**——CopyViewLinkButton 曾经踩过：点了没反应，
// 用户以为按钮坏了）+ 页头状态文字。R11（toast 附动作）因无载体一直后置，
// 本组件就是那个载体：ConsoleApp 挂一次，任意模块 `notify()` 即用。
//
// <h3>为什么走 window 自定义事件而不是全局 store</h3>
// notify 是模块级函数，非 React 模块（纯逻辑 .ts、工具函数）也要能发通知；
// 自定义事件不引状态库依赖、天然跨代码分包。事件名 infra-notify 是公开契约，
// 不得改动。Esc 不抢：本组件不监听任何键盘事件、不 preventDefault。
import { useEffect, useReducer } from 'react';

export type NoticeTone = 'info' | 'success' | 'warning';

/** notify 的可选项：语气色 / 附带动作按钮 / 停留时长。 */
export interface NotifyOptions {
  tone?: NoticeTone;
  action?: { label: string; onAction: () => void };
  durationMs?: number;
}

/** 一条已入队通知（id 由 NoticeHost 监听器分配，reducer 因此保持纯函数）。 */
export interface NoticeItem {
  id: number;
  text: string;
  tone: NoticeTone;
  action?: { label: string; onAction: () => void };
}

/** 两类事件：入队 / 消失。动作点击与超时移除共用 dismiss——语义都是「这条走了」。 */
export type NoticeEvent = { type: 'push'; item: NoticeItem } | { type: 'dismiss'; id: number };

const NOTICE_EVENT = 'infra-notify';
const NOTICE_CAP = 3;
const DEFAULT_DURATION_MS = 2600;
const ACTION_DURATION_MS = 5200;

/**
 * 通知队列纯函数 reducer（可测：tests/noticeHostContract.test.ts 抽出函数体
 * 用 new Function 直接执行，断言入队上限 / 移除 / tone 透传）。入队超上限
 * 挤掉最旧；dismiss 按 id 移除，id 不在队列时 no-op（超时回扫已消失的条目）。
 */
export function noticeReducer(state: NoticeItem[], event: NoticeEvent): NoticeItem[] {
  switch (event.type) {
    case 'push': {
      const merged = [...state, event.item];
      return merged.length > NOTICE_CAP ? merged.slice(merged.length - NOTICE_CAP) : merged;
    }
    case 'dismiss':
      return state.filter((item) => item.id !== event.id);
    default:
      return state;
  }
}

/** 单源通知入口：任意模块调用，由 ConsoleApp 挂载的 <NoticeHost /> 渲染。 */
export function notify(text: string, opts?: NotifyOptions): void {
  window.dispatchEvent(new CustomEvent<NotifyOptions & { text: string }>(NOTICE_EVENT, {
    detail: { text, tone: opts?.tone, action: opts?.action, durationMs: opts?.durationMs },
  }));
}

/** 语气色只走语义令牌：亮暗主题靠 data-theme 翻转变量，内联样式同样生效。 */
const TONE_ACCENT: Record<NoticeTone, string> = {
  info: 'var(--qh-primary)',
  success: 'var(--qh-success)',
  warning: 'var(--qh-warning)',
};

let noticeSeq = 0;

export function NoticeHost() {
  const [notices, dispatch] = useReducer(noticeReducer, [] as NoticeItem[]);

  useEffect(() => {
    const onNotify = (event: Event) => {
      const detail = (event as CustomEvent<NotifyOptions & { text: string }>).detail;
      const id = (noticeSeq += 1);
      dispatch({ type: 'push', item: { id, text: detail.text, tone: detail.tone ?? 'info', action: detail.action } });
      // 带动作默认 5200ms（给人多点时间点到按钮），否则 2600ms；到期按 id 移除。
      // 该条若已被挤掉或点掉，filter 无命中即 no-op。
      const duration = detail.durationMs ?? (detail.action ? ACTION_DURATION_MS : DEFAULT_DURATION_MS);
      window.setTimeout(() => dispatch({ type: 'dismiss', id }), duration);
    };
    window.addEventListener(NOTICE_EVENT, onNotify);
    return () => window.removeEventListener(NOTICE_EVENT, onNotify);
    // dispatch 来自 useReducer 引用恒定，挂一次监听即可（2026-11-19）
  }, []);

  if (notices.length === 0) {
    return null;
  }

  return (
    <div
      aria-live="polite"
      role="status"
      style={{
        position: 'fixed',
        left: 16,
        bottom: 16,
        zIndex: 1200,
        display: 'flex',
        flexDirection: 'column',
        gap: 8,
        maxWidth: 380,
      }}
    >
      {notices.map((item) => (
        <div
          key={item.id}
          style={{
            display: 'flex',
            alignItems: 'center',
            gap: 8,
            padding: '6px 10px',
            background: 'var(--qh-panel-bg)',
            border: '1px solid var(--qh-border)',
            borderLeft: `3px solid ${TONE_ACCENT[item.tone]}`,
            borderRadius: 6,
          }}
        >
          <span style={{ flex: 1, color: 'var(--qh-text)', fontSize: 12, lineHeight: 1.6 }}>{item.text}</span>
          {(() => {
            // 取出 const 再判空：可选属性的收窄进不了回调（TS18048），动作对象要先落定
            const action = item.action;
            if (!action) {
              return null;
            }
            return (
              <button
                type="button"
                onClick={() => {
                  action.onAction();
                  dispatch({ type: 'dismiss', id: item.id });
                }}
              style={{
                flexShrink: 0,
                padding: '2px 8px',
                fontSize: 12,
                color: 'var(--qh-primary)',
                background: 'transparent',
                border: '1px solid var(--qh-primary)',
                borderRadius: 4,
                cursor: 'pointer',
              }}
            >
                {action.label}
              </button>
            );
          })()}
        </div>
      ))}
    </div>
  );
}

export default NoticeHost;
