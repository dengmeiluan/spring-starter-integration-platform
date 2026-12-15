import { useEffect, useRef, useState } from 'react';
import { fetchEventSource } from '@microsoft/fetch-event-source';
import { resolveContextPath } from '../api/request';
import { useAuthStore } from '../store/auth';
import {
  EMPTY_TELEMETRY_SUMMARY,
  extractActiveJob,
  extractTelemetrySummary,
  nextReconnectDelayMs,
  parseInfraStreamFrame,
  type ActiveTelemetryJob,
  type InfraStreamEvent,
  type InfraStreamStatus,
  type InfraTelemetrySummary,
} from './infraStatusStreamCore';

export {
  EMPTY_TELEMETRY_SUMMARY,
  SSE_RECONNECT_DELAYS_MS,
  createSseParser,
  extractActiveJob,
  extractTelemetrySummary,
  isCatalogRefreshSignal,
  isConnectionRefreshSignal,
  nextReconnectDelayMs,
  normalizeStreamEventKind,
  parseInfraStreamFrame,
} from './infraStatusStreamCore';
export type {
  ActiveTelemetryJob,
  InfraStreamEvent,
  InfraStreamEventKind,
  InfraStreamStatus,
  InfraTelemetrySummary,
  RawSseFrame,
} from './infraStatusStreamCore';

export interface InfraStatusStreamSnapshot {
  status: InfraStreamStatus;
  connected: boolean;
  demoMode: boolean;
  activeJob: ActiveTelemetryJob | null;
  lastEventAt: number | null;
  telemetry?: InfraTelemetrySummary;
  liveEventCount?: number;
}

export interface UseInfraStatusStreamOptions {
  enabled?: boolean;
  onEvent?: (event: InfraStreamEvent) => void;
}

type StateListener = (snapshot: InfraStatusStreamSnapshot) => void;
type EventListener = (event: InfraStreamEvent) => void;

const NON_RETRYABLE_STATUSES = new Set([401, 403, 404, 405, 501]);

export function infraStreamHeaders(token: string, lastEventId?: string): Record<string, string> {
  return {
    Accept: 'text/event-stream',
    Authorization: `Bearer ${token}`,
    ...(lastEventId ? { 'Last-Event-ID': lastEventId } : {}),
  };
}

export function markInfraStreamSessionExpired(): void {
  useAuthStore.getState().markSessionExpired();
}

export function infraStreamRetryDelay(attempt: number, random = Math.random): number {
  const base = nextReconnectDelayMs(attempt);
  return Math.round(base * (0.8 + random() * 0.4));
}

class FatalSseError extends Error {}

export function validateInfraStreamResponse(response: Pick<Response, 'ok' | 'status' | 'headers'>): void {
  const contentType = (response.headers.get('content-type') || '').toLowerCase();
  if (response.status === 401) markInfraStreamSessionExpired();
  if (NON_RETRYABLE_STATUSES.has(response.status)) throw new FatalSseError(`HTTP ${response.status}`);
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  if (!contentType.includes('text/event-stream')) throw new FatalSseError('Invalid event stream content type');
}

function resolveStreamEndpoint(): string {
  return `${resolveContextPath()}/api/infrastructure/events/stream`;
}

class InfraStatusStreamManager {
  private snapshot: InfraStatusStreamSnapshot = {
    status: 'idle',
    connected: false,
    demoMode: false,
    activeJob: null,
    lastEventAt: null,
    telemetry: EMPTY_TELEMETRY_SUMMARY,
    liveEventCount: 0,
  };

  private stateListeners = new Set<StateListener>();
  private eventListeners = new Set<EventListener>();
  private subscriberCount = 0;
  private abortController: AbortController | null = null;
  private reconnectTimer: number | null = null;
  private stopTimer: number | null = null;
  private reconnectAttempt = 0;
  private running = false;
  private currentToken: string | null = null;
  private sessionExpired = false;
  private lastEventId: string | undefined;
  private unsubAuth: (() => void) | null = null;
  private visibilityBound = false;
  private networkBound = false;

  getSnapshot(): InfraStatusStreamSnapshot {
    return this.snapshot;
  }

  subscribe(onState: StateListener, onEvent?: EventListener): () => void {
    this.clearStopTimer();
    this.stateListeners.add(onState);
    if (onEvent) {
      this.eventListeners.add(onEvent);
    }
    this.subscriberCount += 1;
    onState(this.snapshot);

    if (this.subscriberCount === 1) {
      this.startWatching();
    }

    return () => {
      this.stateListeners.delete(onState);
      if (onEvent) {
        this.eventListeners.delete(onEvent);
      }
      this.subscriberCount = Math.max(0, this.subscriberCount - 1);
      if (this.subscriberCount === 0) {
        this.stopTimer = window.setTimeout(() => {
          this.stopTimer = null;
          this.stopWatching();
        }, 400);
      }
    };
  }

  private emitState(patch: Partial<InfraStatusStreamSnapshot>) {
    const next: InfraStatusStreamSnapshot = {
      ...this.snapshot,
      ...patch,
    };
    next.connected = next.status === 'connected';
    this.snapshot = next;
    for (const listener of this.stateListeners) {
      listener(next);
    }
  }

  private emitEvent(event: InfraStreamEvent) {
    const jobDelta = extractActiveJob(event);
    const isDemoSnapshot = event.kind === 'snapshot' && event.data?.demo === true;
    const telemetry = extractTelemetrySummary(event, this.snapshot.telemetry ?? EMPTY_TELEMETRY_SUMMARY);
    const nextPatch: Partial<InfraStatusStreamSnapshot> = {
      lastEventAt: event.receivedAt,
      telemetry,
      ...(isDemoSnapshot ? { demoMode: true } : { liveEventCount: (this.snapshot.liveEventCount ?? 0) + 1 }),
    };
    if (jobDelta === 'clear') {
      nextPatch.activeJob = null;
    } else if (jobDelta !== null) {
      nextPatch.activeJob = jobDelta;
    }
    this.emitState(nextPatch);
    for (const listener of this.eventListeners) {
      listener(event);
    }
  }

  private handleVisibilityChange = () => {
    if (typeof document === 'undefined' || this.subscriberCount === 0) {
      return;
    }
    if (document.visibilityState === 'hidden') {
      this.clearReconnectTimer();
      this.abortActive();
      if (this.snapshot.status !== 'offline' && !this.snapshot.demoMode) {
        this.emitState({ status: 'paused' });
      }
      return;
    }
    if (this.snapshot.demoMode || this.snapshot.status === 'offline') {
      return;
    }
    this.reconnectAttempt = 0;
    this.connectIfEligible();
  };

  private handleOnline = () => {
    if (this.snapshot.status === 'offline' && this.subscriberCount > 0) {
      this.reconnectAttempt = 0;
      this.connectIfEligible();
    }
  };

  private handleOffline = () => {
    this.clearReconnectTimer();
    this.abortActive();
    if (this.subscriberCount > 0) this.emitState({ status: 'offline' });
  };

  private handlePageHide = () => {
    this.clearStopTimer();
    this.clearReconnectTimer();
    this.abortActive();
    this.emitState({ status: 'idle', activeJob: null });
    if (this.subscriberCount === 0) this.stopWatching();
  };

  private handlePageShow = () => {
    this.connectIfEligible();
  };

  private startWatching() {
    if (typeof window === 'undefined') {
      return;
    }
    const auth = useAuthStore.getState();
    this.currentToken = auth.token.trim();
    this.sessionExpired = auth.sessionExpired;
    if (!this.unsubAuth) {
      this.unsubAuth = useAuthStore.subscribe((state) => {
        const nextToken = state.token.trim();
        if (nextToken === this.currentToken && state.sessionExpired === this.sessionExpired) {
          return;
        }
        this.currentToken = nextToken;
        this.sessionExpired = state.sessionExpired;
        this.lastEventId = undefined;
        this.clearReconnectTimer();
        this.abortActive();
        this.reconnectAttempt = 0;
        if (!nextToken || state.sessionExpired) {
          this.emitState({
            status: 'idle',
            demoMode: false,
            activeJob: null,
            telemetry: EMPTY_TELEMETRY_SUMMARY,
            liveEventCount: 0,
          });
          if (this.subscriberCount === 0) this.stopWatching();
        } else {
          this.emitState({ demoMode: false });
          this.connectIfEligible();
        }
      });
    }
    if (!this.visibilityBound && typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', this.handleVisibilityChange);
      this.visibilityBound = true;
    }
    if (!this.networkBound) {
      window.addEventListener('online', this.handleOnline);
      window.addEventListener('offline', this.handleOffline);
      window.addEventListener('pagehide', this.handlePageHide);
      window.addEventListener('pageshow', this.handlePageShow);
      this.networkBound = true;
    }
    this.connectIfEligible();
  }

  private stopWatching() {
    this.clearStopTimer();
    this.clearReconnectTimer();
    this.abortActive();
    if (this.unsubAuth) {
      this.unsubAuth();
      this.unsubAuth = null;
    }
    if (this.visibilityBound && typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', this.handleVisibilityChange);
      this.visibilityBound = false;
    }
    if (this.networkBound && typeof window !== 'undefined') {
      window.removeEventListener('online', this.handleOnline);
      window.removeEventListener('offline', this.handleOffline);
      window.removeEventListener('pagehide', this.handlePageHide);
      window.removeEventListener('pageshow', this.handlePageShow);
      this.networkBound = false;
    }
    this.reconnectAttempt = 0;
    this.emitState({ status: 'idle', activeJob: null, telemetry: EMPTY_TELEMETRY_SUMMARY, liveEventCount: 0 });
  }

  private clearStopTimer() {
    if (this.stopTimer !== null) {
      window.clearTimeout(this.stopTimer);
      this.stopTimer = null;
    }
  }

  private clearReconnectTimer() {
    if (this.reconnectTimer !== null && typeof window !== 'undefined') {
      window.clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
  }

  private abortActive() {
    if (this.abortController) {
      this.abortController.abort();
      this.abortController = null;
    }
    this.running = false;
  }

  private scheduleReconnect() {
    if (
      typeof window === 'undefined'
      || this.subscriberCount === 0
      || this.snapshot.demoMode
      || !this.currentToken
      || this.sessionExpired
      || (typeof document !== 'undefined' && document.visibilityState === 'hidden')
    ) {
      return;
    }
    this.clearReconnectTimer();
    const delay = infraStreamRetryDelay(this.reconnectAttempt);
    this.reconnectAttempt += 1;
    this.emitState({ status: 'reconnecting' });
    this.reconnectTimer = window.setTimeout(() => {
      this.reconnectTimer = null;
      this.connectIfEligible();
    }, delay);
  }

  private connectIfEligible() {
    if (typeof window === 'undefined' || typeof fetch !== 'function') {
      return;
    }
    if (this.subscriberCount === 0 || this.running || this.snapshot.demoMode) {
      return;
    }
    const auth = useAuthStore.getState();
    const token = auth.token.trim();
    this.currentToken = token;
    this.sessionExpired = auth.sessionExpired;
    if (!token || auth.sessionExpired) {
      this.emitState({ status: 'idle', activeJob: null });
      return;
    }
    if (typeof document !== 'undefined' && document.visibilityState === 'hidden') {
      this.emitState({ status: 'paused' });
      return;
    }
    void this.openStream(token);
  }

  private async openStream(token: string) {
    this.clearReconnectTimer();
    this.abortActive();
    const controller = new AbortController();
    this.abortController = controller;
    this.running = true;
    this.emitState({
      status: this.reconnectAttempt > 0 ? 'reconnecting' : 'connecting',
    });

    try {
      await fetchEventSource(resolveStreamEndpoint(), {
        method: 'GET',
        headers: infraStreamHeaders(token, this.lastEventId),
        credentials: 'same-origin',
        cache: 'no-store',
        signal: controller.signal,
        openWhenHidden: false,
        async onopen(response) {
          validateInfraStreamResponse(response);
        },
        onmessage: (message) => {
          if (message.id) this.lastEventId = message.id;
          this.reconnectAttempt = 0;
          if (this.snapshot.status !== 'connected') this.emitState({ status: 'connected' });
          this.emitEvent(parseInfraStreamFrame({ event: message.event, data: message.data, id: message.id }));
        },
        onclose: () => { throw new Error('Event stream closed'); },
        onerror: (error) => {
          if (controller.signal.aborted || error instanceof FatalSseError) throw error;
          this.emitState({ status: 'reconnecting' });
          const delay = infraStreamRetryDelay(this.reconnectAttempt);
          this.reconnectAttempt += 1;
          return delay;
        },
      });
      if (!controller.signal.aborted && this.snapshot.demoMode) {
        this.emitState({ status: 'idle', activeJob: null });
      }
    } catch (error) {
      if (!controller.signal.aborted && error instanceof FatalSseError) {
        this.emitState({ status: 'offline', activeJob: null });
      } else if (!controller.signal.aborted) {
        this.scheduleReconnect();
      }
    } finally {
      if (this.abortController === controller) {
        this.running = false;
        this.abortController = null;
      }
    }
  }
}

const sharedStreamManager = new InfraStatusStreamManager();

export function useInfraStatusStream(
  options?: UseInfraStatusStreamOptions,
): InfraStatusStreamSnapshot {
  const enabled = options?.enabled ?? true;
  const onEventRef = useRef(options?.onEvent);
  onEventRef.current = options?.onEvent;

  const [snapshot, setSnapshot] = useState<InfraStatusStreamSnapshot>(() => (
    enabled
      ? sharedStreamManager.getSnapshot()
      : {
        status: 'idle',
        connected: false,
        demoMode: false,
        activeJob: null,
        lastEventAt: null,
        telemetry: EMPTY_TELEMETRY_SUMMARY,
        liveEventCount: 0,
      }
  ));

  useEffect(() => {
    if (!enabled) {
      return undefined;
    }
    return sharedStreamManager.subscribe(
      (next) => setSnapshot(next),
      (event) => onEventRef.current?.(event),
    );
  }, [enabled]);

  return snapshot;
}
