import type { NotifyOptions } from '../components/NoticeHost';

/**
 * 保存视图的反馈通道（2026-12-02 合并重复实现）。
 *
 * <p>`SavedViewsFeedback` 接口与 `notify` 收口构造此前在
 * useConnectionSavedViews / useResourceSavedViews 及其页面各写一份（逐行同构）。
 * 收口理由保留：error 落 warning 档（tone 无 error，2026-11-19 R36 先例）；
 * 且 notify 是模块级函数引用恒定，useMemo([]) 依赖它不会每帧重建。</p>
 */
export interface SavedViewsFeedback {
  success: (message: string) => void;
  error: (message: string) => void;
}

export function savedViewNotifier(notify: (text: string, opts?: NotifyOptions) => void): SavedViewsFeedback {
  return {
    success: (text) => notify(text, { tone: 'success' }),
    error: (text) => notify(text, { tone: 'warning' }),
  };
}
