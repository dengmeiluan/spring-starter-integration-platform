import { create } from 'zustand';
import { writeClipboardText } from './clipboard.ts';


/**
 * 手动复制兜底（2026-08-31 产线实测驱动）：console 以 HTTP 非安全上下文嵌入门户
 * iframe——navigator.clipboard 不存在（isSecureContext=false），execCommand('copy')
 * 又强依赖 document.hasFocus()，门户侧焦点一离开 iframe 即返回 false。此前失败只有
 * 一条转瞬即逝的「复制失败」toast，用户 Ctrl+V 拿不到内容且无任何补救路径。
 *
 * copyWithManualFallback 是全站复制入口的统一高层 API：自动复制成功返回 'copied'；
 * 失败时打开 ManualCopyDrawer（textarea 全选 + 提示按 Ctrl+C）并返回 'manual'——
 * 调用方对 'manual' 不再弹 error（抽屉即反馈），仅成功时出 success toast。
 */
interface ManualCopyState {
  open: boolean;
  value: string;
  label: string;
  /** 关闭后残留内容会误导下一次 Ctrl+V——close 时一并清空。 */
  openManualCopy: (value: string, label: string) => void;
  closeManualCopy: () => void;
}

export const useManualCopyStore = create<ManualCopyState>((set) => ({
  open: false,
  value: '',
  label: '',
  openManualCopy: (value, label) => set({ open: true, value, label }),
  closeManualCopy: () => set({ open: false, value: '', label: '' }),
}));


/**
 * 第五十三批：复制成功 toast 的内容预览（单行化 + 截 40 字符 + 总长标注）。
 * 背景：execCommand 在跨 origin iframe 偶发「假成功」（返回 true 但写入被丢弃），
 * 用户 Ctrl+V 才发现为空——toast 带上内容摘要可当场核对，假成功立现形。
 */
export function copiedPreview(value: string): string {
  const oneLine = value.replace(/\s+/g, ' ').trim();
  if (!oneLine) return '(空内容)';
  const cut = oneLine.length > 40 ? oneLine.slice(0, 40) + '…' : oneLine;
  return oneLine.length > 40 ? `${cut}（共 ${value.length} 字符）` : cut;
}

export type CopyOutcome = 'copied' | 'copied-unverified' | 'manual';

/** 216 批：unverified（非安全上下文 execCommand 假成功不可信）后的确定性逃生——
 *  同值同标签 60s 内再次点击复制，不再重复乐观尝试，直接开手动复制抽屉。 */
const UNVERIFIED_RETRY_WINDOW_MS = 60_000;
let lastUnverified: { value: string; label: string; at: number } | null = null;

/** unverified 复制 toast 的自救指引（粘贴为空时的下一步动作） */
export const UNVERIFIED_COPY_HINT = '如粘贴内容为空，请再次点击复制（将打开手动复制窗）';

/** 复制成功 toast 文案统一出口：带内容摘要（53 批）+unverified 时给自救指引（216 批）。 */
export function copiedToastText(label: string, value: string, outcome: CopyOutcome): string {
  const base = `${label}已复制：${copiedPreview(value)}`;
  return outcome === 'copied-unverified' ? `${base}——${UNVERIFIED_COPY_HINT}` : base;
}

export async function copyWithManualFallback(
  value: string,
  label: string,
): Promise<CopyOutcome> {
  try {
    const confidence = await writeClipboardText(value);
    if (confidence === 'unverified') {
      const repeat = lastUnverified
        && lastUnverified.value === value
        && lastUnverified.label === label
        && Date.now() - lastUnverified.at < UNVERIFIED_RETRY_WINDOW_MS;
      if (repeat) {
        // 用户按 toast 指引再次点击——乐观路径已证明不可信，确定性落抽屉
        lastUnverified = null;
        useManualCopyStore.getState().openManualCopy(value, label);
        return 'manual';
      }
      lastUnverified = { value, label, at: Date.now() };
      return 'copied-unverified';
    }
    lastUnverified = null;
    return 'copied';
  } catch {
    lastUnverified = null;
    useManualCopyStore.getState().openManualCopy(value, label);
    return 'manual';
  }
}
