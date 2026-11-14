import { useEffect, useRef, useState } from 'react';

/* 二百四十四批·校准（es useGridSearch debounceMs=150 + ResultTable 关闭立即清语义，
   2026-09-11 校准审计补）：表内查找的输入即时回显与扫描生效词分离——
   kw 逐键回显（受控输入），appliedKw 延迟 150ms 跟随（防逐键重扫）；
   关闭查找时挂起作废、生效词立即清（es RT:906-913 关闭不等防抖）。
   核心为纯对象（注入调度器，mock.timers 可直测），hook 只做 state 接线。 */

export const SEARCH_DEBOUNCE_MS = 150;

export type ScheduleFn = (fn: () => void, ms: number) => () => void;

const defaultSchedule: ScheduleFn = (fn, ms) => {
  const t = setTimeout(fn, ms);
  return () => clearTimeout(t);
};

export interface SearchDebounceCore {
  /** 键入：重置挂起计时，delayMs 后 onApply(v) */
  input(v: string): void;
  /** 关闭查找：挂起作废+立即生效空词 */
  reset(): void;
  /** 卸载清计时 */
  dispose(): void;
  pending(): boolean;
}

export function createSearchDebounceCore(
  delayMs: number,
  onApply: (kw: string) => void,
  schedule: ScheduleFn = defaultSchedule,
): SearchDebounceCore {
  let cancel: (() => void) | null = null;
  const clearPending = () => {
    if (cancel) {
      cancel();
      cancel = null;
    }
  };
  return {
    input(v) {
      clearPending();
      cancel = schedule(() => {
        cancel = null;
        onApply(v);
      }, delayMs);
    },
    reset() {
      clearPending();
      onApply('');
    },
    dispose() {
      clearPending();
    },
    pending() {
      return cancel !== null;
    },
  };
}

/** React 薄壳：kw（回显）/appliedKw（生效）二元组 + onChange/reset 通道 */
export function useSearchDebounce(delayMs = SEARCH_DEBOUNCE_MS) {
  const [kw, setKw] = useState('');
  const [appliedKw, setAppliedKw] = useState('');
  const coreRef = useRef<SearchDebounceCore | null>(null);
  if (coreRef.current === null) {
    coreRef.current = createSearchDebounceCore(delayMs, setAppliedKw);
  }
  useEffect(() => () => coreRef.current?.dispose(), []);
  return {
    kw,
    appliedKw,
    onChange: (v: string) => {
      setKw(v);
      coreRef.current?.input(v);
    },
    reset: () => {
      coreRef.current?.reset();
      setKw('');
    },
  };
}
