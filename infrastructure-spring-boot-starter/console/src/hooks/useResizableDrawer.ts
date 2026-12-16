import { useCallback, useRef, useState } from 'react';
import {
  readDrawerWidth,
  useConsolePrefsStore,
} from '../store/consolePrefs.ts';
import { balanceWidthToViewport } from './drawerWidthBalance.ts';

export const DRAWER_DEFAULT_WIDTH = 1080;
export const DRAWER_MIN_WIDTH = 420;
export const DRAWER_WIDTH_RANGE = [DRAWER_MIN_WIDTH, 1600] as const;

const clampWidth = (width: number): number => Math.min(
  DRAWER_WIDTH_RANGE[1],
  Math.max(DRAWER_WIDTH_RANGE[0], Math.round(width)),
);

const readStoredWidth = (storageKey: string): number | undefined => {
  const stored = readDrawerWidth(storageKey);
  if (stored === undefined || stored < DRAWER_WIDTH_RANGE[0] || stored > DRAWER_WIDTH_RANGE[1]) {
    return undefined;
  }
  if (typeof window !== 'undefined' && stored > window.innerWidth) {
    return balanceWidthToViewport(stored, window.innerWidth);
  }
  return stored;
};

export function useResizableDrawer(storageKey: string) {
  const [width, setWidth] = useState<number | undefined>(() => readStoredWidth(storageKey));
  const pendingWidthRef = useRef(width ?? DRAWER_DEFAULT_WIDTH);

  const onResize = useCallback((nextWidth: number) => {
    const balanced = typeof window === 'undefined'
      ? clampWidth(nextWidth)
      : balanceWidthToViewport(clampWidth(nextWidth), window.innerWidth);
    const next = clampWidth(balanced);
    pendingWidthRef.current = next;
    setWidth(next);
  }, []);

  const onResizeStart = useCallback(() => {
    pendingWidthRef.current = width ?? DRAWER_DEFAULT_WIDTH;
  }, [width]);

  const onResizeEnd = useCallback(() => {
    useConsolePrefsStore.getState().setDrawerWidth(storageKey, pendingWidthRef.current);
  }, [storageKey]);

  return { drawerWidth: width, onResize, onResizeStart, onResizeEnd };
}
