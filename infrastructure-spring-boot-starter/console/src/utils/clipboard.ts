export interface ClipboardWriteOptions {
  primaryWrite?: (value: string) => Promise<void>;
  /** 223 批：fallback 返回值放宽为三分（'landed'/'forced'/false），兼容旧 boolean 形态 */
  fallbackWrite?: (value: string) => 'landed' | 'forced' | boolean | Promise<'landed' | 'forced' | boolean>;
  timeoutMs?: number;
}

const DEFAULT_CLIPBOARD_TIMEOUT_MS = 1200;

function browserClipboardWrite(value: string) {
  if (typeof navigator === 'undefined' || !navigator.clipboard?.writeText) {
    return Promise.reject(new Error('clipboard api unavailable'));
  }
  return navigator.clipboard.writeText(value);
}

function legacyClipboardWrite(value: string): 'landed' | 'forced' | false {
  if (typeof document === 'undefined' || !document.body) {
    return false;
  }
  // 222 批（产线插桩实锤）：真实点击链路里 execCommand 瞬间
  // window.getSelection()=空、activeElement=BUTTON——宿主（抽屉焦点陷阱/无焦
  // 文档）把 select() 的选区夺走了，写进去的是空选区（返回 true 的假成功）。
  // 根治三件套：①textarea 宿主优选「开着的抽屉 body」（焦点陷阱内部，选区
  // 不被夺）②select 后**就地验证选区落地**（selectionEnd+getSelection 双验），
  // 不中再 focus+select 重试 ③两击不中按原样发一发。
  // 223 批：返回值三分——'landed'（选区验证落地+execCommand true，可信）
  // /'forced'（两击未落地+execCommand true，非安全上下文才需 unverified 兜底）
  // /false（真失败落手动抽屉）。选区落地后 toast 不再拖「再次点击」长尾巴。
  const host = document.querySelector('.ant-drawer-open .ant-drawer-body') || document.body;
  const ta = document.createElement('textarea');
  ta.value = value;
  ta.style.cssText = 'position:fixed;left:-9999px;top:0;opacity:0';
  host.appendChild(ta);
  try {
    for (let attempt = 0; attempt < 2; attempt += 1) {
      if (attempt === 1) {
        // 第二击：选区被夺场景的升档——先把焦点压到 textarea 上再选
        ta.focus();
      }
      ta.select();
      const landed = ta.selectionEnd === value.length
        && window.getSelection()?.toString() === value;
      if (landed) {
        return document.execCommand('copy') ? 'landed' : false;
      }
    }
    // 两击不中：选区机制在此宿主彻底失效——按原样发一发（多数内核此处仍 true），
    // 真假由 unverified/重复点击逃生链兜底，不再静默恶化
    return document.execCommand('copy') ? 'forced' : false;
  } finally {
    host.removeChild(ta);
    window.getSelection()?.removeAllRanges();
  }
}

async function writeWithTimeout(
  value: string,
  write: (value: string) => Promise<void>,
  timeoutMs: number,
) {
  let timeoutHandle: ReturnType<typeof setTimeout> | undefined;
  try {
    await Promise.race([
      write(value),
      new Promise<void>((_, reject) => {
        timeoutHandle = setTimeout(
          () => reject(new Error('clipboard timeout')),
          timeoutMs,
        );
      }),
    ]);
  } finally {
    if (timeoutHandle !== undefined) {
      clearTimeout(timeoutHandle);
    }
  }
}

export type ClipboardWriteConfidence = 'verified' | 'unverified';

export async function writeClipboardText(
  value: string,
  options: ClipboardWriteOptions = {},
): Promise<ClipboardWriteConfidence> {
  const fallback = options.fallbackWrite || legacyClipboardWrite;
  const insecure = typeof window !== 'undefined' && window.isSecureContext === false;
  // 219b（用户复验「DDL 复制绿色成功但粘贴空，ES 项目同环境可用」终局）：
  // clipboard API 已知缺失（非安全上下文）时**同步直走 fallback**——
  // 先 await 一轮被拒的 clipboard API 再 fallback，execCommand 就落进微任务；
  // 老内核 WebView（IAB 内嵌）的用户手势令牌活不过微任务——返回 true 但
  // 写入被丢弃（假成功真根因之二）。ES console 零 await 同步直调同环境可用。
  // await fallback(value)：legacy 是同步函数，execCommand 在本同步栈内已完成。
  if (typeof navigator === 'undefined' || !navigator.clipboard?.writeText) {
    const copied = await fallback(value);
    return confidenceOfFallback(copied, insecure);
  }
  try {
    await writeWithTimeout(
      value,
      options.primaryWrite || browserClipboardWrite,
      options.timeoutMs ?? DEFAULT_CLIPBOARD_TIMEOUT_MS,
    );
    return 'verified';
  } catch {
    const copied = await fallback(value);
    return confidenceOfFallback(copied, insecure);
  }
}

/** 223 批：fallback 三分映射——landed（选区验证落地）一律 verified（toast 干净）；
 *  forced/旧布尔 true（声称成功但落地不可考）在非安全上下文仍 unverified（带
 *  「再次点击」自救尾巴）；false 抛错落手动抽屉。 */
function confidenceOfFallback(
  copied: 'landed' | 'forced' | boolean,
  insecure: boolean,
): ClipboardWriteConfidence {
  if (copied === 'landed') {
    return 'verified';
  }
  if (copied === 'forced' || copied === true) {
    return insecure ? 'unverified' : 'verified';
  }
  throw new Error('clipboard copy failed');
}
