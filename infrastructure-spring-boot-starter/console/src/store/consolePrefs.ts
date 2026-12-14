import { create } from 'zustand';
import { createJSONStorage, persist } from 'zustand/middleware';
import type { TablePrefs } from '../features/tablePrefs';

export const CONSOLE_PREFS_STORAGE_KEY = 'infra.console.prefs.v1';
export const CONSOLE_PREFS_VERSION = 1;

export type ConsoleTheme = 'light' | 'dark';

interface ConsolePrefsState {
  theme: ConsoleTheme;
  chromeCollapsed: Record<string, boolean>;
  drawerWidths: Record<string, number>;
  panelSplitWidths: Record<string, number>;
  tablePrefs: Record<string, TablePrefs>;
  expanded: Record<string, boolean>;
  values: Record<string, string>;
  setTheme: (theme: ConsoleTheme) => void;
  setChromeCollapsed: (key: string, collapsed: boolean) => void;
  setDrawerWidth: (key: string, width: number) => void;
  removeDrawerWidth: (key: string) => void;
  setPanelSplitWidth: (key: string, width: number) => void;
  setTablePrefs: (key: string, prefs: TablePrefs) => void;
  setExpanded: (key: string, expanded: boolean) => void;
  setPreferenceValue: (key: string, value: string) => void;
  removePreferenceValue: (key: string) => void;
}

const volatileValues = new Map<string, string>();
const volatileStorage: Storage = {
  get length() { return volatileValues.size; },
  clear: () => volatileValues.clear(),
  getItem: (key) => volatileValues.get(key) ?? null,
  key: (index) => [...volatileValues.keys()][index] ?? null,
  removeItem: (key) => { volatileValues.delete(key); },
  setItem: (key, value) => { volatileValues.set(key, String(value)); },
};

const preferenceStorage: Storage = {
  get length() { return (globalThis.localStorage ?? volatileStorage).length; },
  clear: () => (globalThis.localStorage ?? volatileStorage).clear(),
  getItem: (key) => (globalThis.localStorage ?? volatileStorage).getItem(key),
  key: (index) => (globalThis.localStorage ?? volatileStorage).key(index),
  removeItem: (key) => (globalThis.localStorage ?? volatileStorage).removeItem(key),
  setItem: (key, value) => (globalThis.localStorage ?? volatileStorage).setItem(key, value),
};

const readLegacy = (key: string): string | null => {
  try {
    return preferenceStorage.getItem(key);
  } catch {
    return null;
  }
};

const storeExistedBeforeInitialization = readLegacy(CONSOLE_PREFS_STORAGE_KEY) !== null;

const removeLegacy = (key: string) => {
  try {
    preferenceStorage.removeItem(key);
  } catch {
    // Storage migration must not prevent the current session from working.
  }
};

export const useConsolePrefsStore = create<ConsolePrefsState>()(persist(
  (set) => ({
    theme: 'light',
    chromeCollapsed: {},
    drawerWidths: {},
    panelSplitWidths: {},
    tablePrefs: {},
    expanded: {},
    values: {},
    setTheme: (theme) => set({ theme }),
    setChromeCollapsed: (key, collapsed) => set((state) => ({
      chromeCollapsed: { ...state.chromeCollapsed, [key]: collapsed },
    })),
    setDrawerWidth: (key, width) => set((state) => ({
      drawerWidths: { ...state.drawerWidths, [key]: width },
    })),
    removeDrawerWidth: (key) => set((state) => {
      const drawerWidths = { ...state.drawerWidths };
      delete drawerWidths[key];
      return { drawerWidths };
    }),
    setPanelSplitWidth: (key, width) => set((state) => ({
      panelSplitWidths: { ...state.panelSplitWidths, [key]: width },
    })),
    setTablePrefs: (key, prefs) => set((state) => ({
      tablePrefs: { ...state.tablePrefs, [key]: prefs },
    })),
    setExpanded: (key, expanded) => set((state) => ({
      expanded: { ...state.expanded, [key]: expanded },
    })),
    setPreferenceValue: (key, value) => set((state) => ({
      values: { ...state.values, [key]: value },
    })),
    removePreferenceValue: (key) => set((state) => {
      const values = { ...state.values };
      delete values[key];
      return { values };
    }),
  }),
  {
    name: CONSOLE_PREFS_STORAGE_KEY,
    version: CONSOLE_PREFS_VERSION,
    storage: createJSONStorage(() => preferenceStorage),
    migrate: (persisted) => persisted as ConsolePrefsState,
  },
));

const migrateLegacyPreferences = () => {
  const legacyEntries: Record<string, string> = {};
  const keys: string[] = [];
  try {
    for (let index = 0; index < preferenceStorage.length; index += 1) {
      const key = preferenceStorage.key(index);
      if (key && key !== CONSOLE_PREFS_STORAGE_KEY
        && (key.startsWith('infra.') || key === 'infra-console-theme')) {
        const value = preferenceStorage.getItem(key);
        if (value !== null) {
          legacyEntries[key] = value;
          keys.push(key);
        }
      }
    }
  } catch {
    return;
  }
  const legacyTheme = legacyEntries['infra-console-theme'];
  delete legacyEntries['infra-console-theme'];
  if (keys.length) {
    const current = useConsolePrefsStore.getState();
    useConsolePrefsStore.setState({ values: { ...current.values, ...legacyEntries } });
  }
  if (!storeExistedBeforeInitialization && (legacyTheme === 'light' || legacyTheme === 'dark')) {
    useConsolePrefsStore.getState().setTheme(legacyTheme);
  }
  keys.forEach(removeLegacy);
};

migrateLegacyPreferences();

function takeLegacyValue(key: string): string | null {
  const legacy = readLegacy(key);
  if (legacy !== null) {
    useConsolePrefsStore.getState().setPreferenceValue(key, legacy);
    removeLegacy(key);
    return legacy;
  }
  return useConsolePrefsStore.getState().values[key] ?? null;
}

export const consolePrefsStorage = {
  getItem(key: string): string | null {
    return takeLegacyValue(key);
  },
  setItem(key: string, value: string): void {
    useConsolePrefsStore.getState().setPreferenceValue(key, value);
  },
  removeItem(key: string): void {
    useConsolePrefsStore.getState().removePreferenceValue(key);
    removeLegacy(key);
  },
};

const consumeLegacyValue = (key: string): string | null => {
  const value = takeLegacyValue(key);
  if (value !== null) {
    useConsolePrefsStore.getState().removePreferenceValue(key);
  }
  return value;
}

export function readChromeCollapse(key: string): boolean | undefined {
  const stored = useConsolePrefsStore.getState().chromeCollapsed[key];
  if (stored !== undefined) {
    return stored;
  }
  const legacy = consumeLegacyValue(key);
  if (legacy === null) {
    return undefined;
  }
  const collapsed = legacy === '1';
  useConsolePrefsStore.getState().setChromeCollapsed(key, collapsed);
  removeLegacy(key);
  return collapsed;
}

export function readDrawerWidth(key: string): number | undefined {
  const stored = useConsolePrefsStore.getState().drawerWidths[key];
  if (stored !== undefined) {
    return stored;
  }
  const legacy = consumeLegacyValue(key);
  if (legacy === null) {
    return undefined;
  }
  const width = Number(legacy);
  if (Number.isFinite(width)) {
    useConsolePrefsStore.getState().setDrawerWidth(key, width);
  }
  removeLegacy(key);
  return Number.isFinite(width) ? width : undefined;
}

export function readPanelSplitWidth(key: string): number | undefined {
  const stored = useConsolePrefsStore.getState().panelSplitWidths[key];
  if (stored !== undefined) {
    return stored;
  }
  const legacy = consumeLegacyValue(key);
  if (legacy === null) {
    return undefined;
  }
  const width = Number(legacy);
  if (Number.isFinite(width)) {
    useConsolePrefsStore.getState().setPanelSplitWidth(key, width);
  }
  removeLegacy(key);
  return Number.isFinite(width) ? width : undefined;
}

export function readExpandedPreference(key: string): boolean {
  const stored = useConsolePrefsStore.getState().expanded[key];
  if (stored !== undefined) {
    return stored;
  }
  const legacy = consumeLegacyValue(key);
  if (legacy === null) {
    return false;
  }
  const expanded = legacy === '1';
  useConsolePrefsStore.getState().setExpanded(key, expanded);
  removeLegacy(key);
  return expanded;
}

export function readTablePrefs(
  key: string,
  parseLegacy: (raw: string | null) => TablePrefs,
): TablePrefs | undefined {
  const stored = useConsolePrefsStore.getState().tablePrefs[key];
  if (stored) {
    return stored;
  }
  const legacy = consumeLegacyValue(key);
  if (legacy === null) {
    return undefined;
  }
  const prefs = parseLegacy(legacy);
  useConsolePrefsStore.getState().setTablePrefs(key, prefs);
  removeLegacy(key);
  return prefs;
}
