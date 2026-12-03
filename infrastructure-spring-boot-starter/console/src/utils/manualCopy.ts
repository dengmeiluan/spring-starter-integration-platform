import { create } from 'zustand';
import { writeClipboardText } from './clipboard.ts';
// notify 纯逻辑已拆到 components/notice.ts（无 JSX），.ts 工具可直接引用。
import { notify } from '../components/notice.ts';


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

export interface CopyToastOptions {
  /**
   * 内容摘要回显开关（默认开）。密钥/口令类复制必须传 false——toast 里出现密文
   * 前 40 字符等于把凭据抄到屏幕上（截图/投屏即泄露）。
   */
  preview?: boolean;
}

/** 复制成功 toast 文案统一出口：带内容摘要（53 批）+unverified 时给自救指引（216 批）。 */
export function copiedToastText(
  label: string,
  value: string,
  outcome: CopyOutcome,
  options: CopyToastOptions = {},
): string {
  const base = options.preview === false
    ? `${label}已复制到剪贴板`
    : `${label}已复制：${copiedPreview(value)}`;
  return outcome === 'copied-unverified' ? `${base}——${UNVERIFIED_COPY_HINT}` : base;
}

/**
 * 复制 + 反馈的唯一高层出口（2026-12-02 收敛同职责多实现）。
 *
 * 各页此前各写一段「copyWithManualFallback → if (outcome !== 'manual') notify(...)」：
 * 连接/资源/MCP 带内容摘要（`copiedToastText`），而 Sources/平台链接只弹「xx 已复制」——
 * 同一动作两种回执。空值守卫也只有部分页面有（空串照样「已复制」，粘贴为空）。
 * 现收敛为一条：空值给 warning（不打开剪贴板），成功按 `copiedToastText` 单源，
 * manual 落抽屉即反馈（不再叠加 error）。
 *
 * 返回是否真的进了剪贴板（供需要分支的调用方判断）。
 */
export async function copyWithToast(
  value: string | null | undefined,
  label: string,
  options: CopyToastOptions = {},
): Promise<{ ok: boolean; outcome: CopyOutcome | 'empty' }> {
  const normalized = value?.trim();
  if (!normalized || normalized === '-' || normalized === '—' || normalized === '••••••••') {
    notify(`${label}暂无可复制的值`, { tone: 'warning' });
    return { ok: false, outcome: 'empty' };
  }
  const outcome = await copyWithManualFallback(normalized, label);
  if (outcome !== 'manual') {
    notify(copiedToastText(label, normalized, outcome, options), {
      tone: outcome === 'copied-unverified' ? 'warning' : 'success',
    });
  }
  return { ok: outcome !== 'manual', outcome };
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
