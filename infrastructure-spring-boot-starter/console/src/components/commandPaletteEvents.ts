export const INFRA_OPEN_PALETTE_EVENT = 'infra:open-palette';

let pendingPaletteRoute: string | null = null;

export function requestCommandPaletteOpen(): void {
  pendingPaletteRoute = window.location.hash;
  window.dispatchEvent(new Event(INFRA_OPEN_PALETTE_EVENT));
}

export function consumePendingPaletteOpen(canOpen: boolean): boolean {
  if (pendingPaletteRoute === null) {
    return false;
  }
  if (pendingPaletteRoute !== window.location.hash) {
    pendingPaletteRoute = null;
    return false;
  }
  if (!canOpen) {
    return false;
  }
  pendingPaletteRoute = null;
  return true;
}

export function navigateToConsoleRoute(hash: string): void {
  window.history.pushState(null, '', window.location.pathname + hash);
  window.dispatchEvent(new HashChangeEvent('hashchange'));
}
