import { useEffect, useRef, useState } from 'react';
import { resolveContextPath } from '../api/request';
import { useAuthStore } from '../store/auth';
import {
  EMPTY_TELEMETRY_SUMMARY,
  createSseParser,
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
  private reconnectAttempt = 0;
  private running = false;
  private currentToken: string | null = null;
  private unsubAuth: (() => void) | null = null;
  private visibilityBound = false;

  getSnapshot(): InfraStatusStreamSnapshot {
    return this.snapshot;
  }

  subscribe(onState: StateListener, onEvent?: EventListener): () => void {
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
        this.stopWatching();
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

  private startWatching() {
    if (typeof window === 'undefined') {
      return;
    }
    this.currentToken = useAuthStore.getState().token;
    if (!this.unsubAuth) {
      this.unsubAuth = useAuthStore.subscribe((state) => {
        const nextToken = state.token;
        if (nextToken === this.currentToken) {
          return;
        }
        this.currentToken = nextToken;
        this.clearReconnectTimer();
        this.abortActive();
        this.reconnectAttempt = 0;
        if (!nextToken) {
          this.emitState({
            status: 'idle',
            demoMode: false,
            activeJob: null,
            telemetry: EMPTY_TELEMETRY_SUMMARY,
            liveEventCount: 0,
          });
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
    this.connectIfEligible();
  }

  private stopWatching() {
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
    this.reconnectAttempt = 0;
    this.emitState({ status: 'idle', activeJob: null, telemetry: EMPTY_TELEMETRY_SUMMARY, liveEventCount: 0 });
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
      || (typeof document !== 'undefined' && document.visibilityState === 'hidden')
    ) {
      return;
    }
    this.clearReconnectTimer();
    const delay = nextReconnectDelayMs(this.reconnectAttempt);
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
    const token = useAuthStore.getState().token;
    this.currentToken = token;
    if (!token) {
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
      const headers: Record<string, string> = {
        Accept: 'text/event-stream',
        Authorization: `Bearer ${token}`,
      };
      const response = await fetch(resolveStreamEndpoint(), {
        method: 'GET',
        headers,
        credentials: 'same-origin',
        cache: 'no-store',
        signal: controller.signal,
      });

      if (controller.signal.aborted) {
        return;
      }

      if (!response.ok) {
        this.running = false;
        if (NON_RETRYABLE_STATUSES.has(response.status)) {
          this.emitState({ status: 'offline', activeJob: null });
          return;
        }
        this.scheduleReconnect();
        return;
      }

      const contentType = (response.headers.get('content-type') || '').toLowerCase();
      if (!contentType.includes('text/event-stream')) {
        this.running = false;
        this.emitState({ status: 'offline', activeJob: null });
        return;
      }

      this.reconnectAttempt = 0;
      this.emitState({ status: 'connected' });

      const parser = createSseParser((frame) => {
        const event = parseInfraStreamFrame(frame);
        this.emitEvent(event);
      });

      if (response.body && typeof response.body.getReader === 'function') {
        const reader = response.body.getReader();
        const decoder = new TextDecoder('utf-8');
        while (true) {
          const { value, done } = await reader.read();
          if (controller.signal.aborted) {
            return;
          }
          if (done) {
            break;
          }
          if (value) {
            parser.push(decoder.decode(value, { stream: true }));
          }
        }
        const tail = decoder.decode();
        if (tail) {
          parser.push(tail);
        }
        parser.flush();
      } else {
        const text = await response.text();
        if (controller.signal.aborted) {
          return;
        }
        parser.push(text);
        parser.flush();
      }

      this.running = false;
      if (this.snapshot.demoMode) {
        this.emitState({ status: 'idle', activeJob: null });
        return;
      }
      this.scheduleReconnect();
    } catch {
      this.running = false;
      if (controller.signal.aborted) {
        return;
      }
      this.scheduleReconnect();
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
