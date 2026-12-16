import { toast } from 'sonner';

export type NoticeTone = 'info' | 'success' | 'warning' | 'error';

export interface NotifyOptions {
  tone?: NoticeTone;
  action?: { label: string; onAction: () => void };
  durationMs?: number;
}

export interface NotifyPromiseMessages<T> {
  loading: string;
  success: string | ((value: T) => string);
  error: string | ((error: unknown) => string);
}

const TOAST_METHODS = {
  info: toast.info,
  success: toast.success,
  warning: toast.warning,
  error: toast.error,
} satisfies Record<NoticeTone, typeof toast.info>;

export function notify(text: string, options: NotifyOptions = {}): void {
  const method = TOAST_METHODS[options.tone ?? 'info'];
  method(text, {
    duration: options.durationMs,
    action: options.action
      ? { label: options.action.label, onClick: options.action.onAction }
      : undefined,
  });
}

export function notifyPromise<T>(
  promise: Promise<T>,
  messages: NotifyPromiseMessages<T>,
): Promise<T> {
  toast.promise(promise, messages);
  return promise;
}
