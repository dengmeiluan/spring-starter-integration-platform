/**
 * 通知单源的**纯逻辑**部分（2026-12-02 从 NoticeHost.tsx 拆出）。
 *
 * 为什么拆：`notify()` 只是 dispatch 一个 window 自定义事件，没有任何 React 依赖，
 * 却和 `<NoticeHost />` 渲染器住在同一个 .tsx 里。后果是**纯 .ts 工具模块不能引用它**
 * （node --test 直跑 .ts 解析不了 JSX），于是 utils/manualCopy 这类模块只能把
 * 「复制成功文案」的决定权交回各页面——Sources/平台链接因此漏掉了内容摘要，
 * 与连接/资源/MCP 分叉成两套回执。
 *
 * 现在：事件名 + 类型 + notify() 在 .ts（任意模块可引），NoticeHost.tsx 只负责渲染，
 * 并原样 re-export 这几个名字，既有 21 个 import 方无需改动。
 *
 * 事件名 `infra-notify` 是公开契约，不得改动。
 */

export type NoticeTone = 'info' | 'success' | 'warning';

/** notify 的可选项：语气色 / 附带动作按钮 / 停留时长。 */
export interface NotifyOptions {
  tone?: NoticeTone;
  action?: { label: string; onAction: () => void };
  durationMs?: number;
}

export const NOTICE_EVENT = 'infra-notify';

/** 单源通知入口：任意模块调用，由 ConsoleApp 挂载的 <NoticeHost /> 渲染。 */
export function notify(text: string, opts?: NotifyOptions): void {
  window.dispatchEvent(new CustomEvent<NotifyOptions & { text: string }>(NOTICE_EVENT, {
    detail: { text, tone: opts?.tone, action: opts?.action, durationMs: opts?.durationMs },
  }));
}
