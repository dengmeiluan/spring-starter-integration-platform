import copyToClipboard from 'copy-to-clipboard';

export interface ClipboardWriteOptions {
  primaryWrite?: (value: string) => Promise<void>;
  fallbackWrite?: (value: string) => 'landed' | 'forced' | boolean | Promise<'landed' | 'forced' | boolean>;
  timeoutMs?: number;
}

const DEFAULT_CLIPBOARD_TIMEOUT_MS = 1200;

function browserClipboardWrite(value: string): Promise<void> {
  if (typeof navigator === 'undefined' || !navigator.clipboard?.writeText) {
    return Promise.reject(new Error('clipboard api unavailable'));
  }
  return navigator.clipboard.writeText(value);
}

async function libraryClipboardWrite(value: string): Promise<boolean> {
  return copyToClipboard(value);
}

async function writeWithTimeout(
  value: string,
  write: (value: string) => Promise<void>,
  timeoutMs: number,
): Promise<void> {
  let timeoutHandle: ReturnType<typeof setTimeout> | undefined;
  try {
    await Promise.race([
      write(value),
      new Promise<void>((_, reject) => {
        timeoutHandle = setTimeout(() => reject(new Error('clipboard timeout')), timeoutMs);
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
  const fallback = options.fallbackWrite || libraryClipboardWrite;
  const insecure = typeof window !== 'undefined' && window.isSecureContext === false;
  if (typeof navigator === 'undefined' || !navigator.clipboard?.writeText) {
    return confidenceOfFallback(await fallback(value), insecure);
  }
  try {
    await writeWithTimeout(
      value,
      options.primaryWrite || browserClipboardWrite,
      options.timeoutMs ?? DEFAULT_CLIPBOARD_TIMEOUT_MS,
    );
    return 'verified';
  } catch {
    return confidenceOfFallback(await fallback(value), insecure);
  }
}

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
