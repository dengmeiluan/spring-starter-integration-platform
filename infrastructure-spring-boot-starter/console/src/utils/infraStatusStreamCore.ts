export type InfraStreamEventKind =
  | 'snapshot'
  | 'connection_progress'
  | 'scan_progress'
  | 'catalog_stats_updated'
  | 'heartbeat'
  | 'other';

export interface InfraStreamEvent {
  kind: InfraStreamEventKind;
  rawEvent: string;
  id?: string;
  data: Record<string, unknown> | null;
  rawData: string;
  receivedAt: number;
}

export type InfraStreamStatus =
  | 'idle'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'paused'
  | 'offline';

export interface ActiveTelemetryJob {
  kind: 'scan' | 'connection';
  label: string;
  percent?: number;
  detail?: string;
  running: boolean;
  updatedAt: number;
}

export interface InfraTelemetrySummary {
  connectionsTotal: number | null;
  resourcesTotal: number | null;
  activeScanCount: number;
}

export const EMPTY_TELEMETRY_SUMMARY: InfraTelemetrySummary = {
  connectionsTotal: null,
  resourcesTotal: null,
  activeScanCount: 0,
};

export interface RawSseFrame {
  event: string;
  data: string;
  id?: string;
}

export const SSE_RECONNECT_DELAYS_MS = [2_000, 5_000, 15_000, 30_000] as const;

export function nextReconnectDelayMs(attempt: number): number {
  const idx = Math.min(Math.max(0, Math.floor(attempt)), SSE_RECONNECT_DELAYS_MS.length - 1);
  return SSE_RECONNECT_DELAYS_MS[idx];
}

function asRecord(value: unknown): Record<string, unknown> | null {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    return null;
  }
  return value as Record<string, unknown>;
}

function unwrapPayload(data: Record<string, unknown> | null): Record<string, unknown> | null {
  if (!data) {
    return null;
  }
  const nested = asRecord(data.data);
  return nested ?? data;
}

function readUpperString(obj: Record<string, unknown> | null, ...keys: string[]): string {
  if (!obj) {
    return '';
  }
  for (const key of keys) {
    const val = obj[key];
    if (typeof val === 'string' && val.trim()) {
      return val.trim().toUpperCase();
    }
  }
  return '';
}

function readFinitePercent(obj: Record<string, unknown> | null): number | undefined {
  if (!obj) {
    return undefined;
  }
  const direct = obj.percent;
  if (typeof direct === 'number' && Number.isFinite(direct)) {
    return Math.min(100, Math.max(0, Math.round(direct)));
  }
  const completed = obj.completed ?? obj.completedCount ?? obj.done;
  const total = obj.total ?? obj.totalCount;
  if (
    typeof completed === 'number'
    && typeof total === 'number'
    && Number.isFinite(completed)
    && Number.isFinite(total)
    && total > 0
  ) {
    return Math.min(100, Math.max(0, Math.round((completed / total) * 100)));
  }
  return undefined;
}

export function normalizeStreamEventKind(
  rawEvent: string,
  data: Record<string, unknown> | null,
): InfraStreamEventKind {
  const fromHeader = rawEvent.trim().toLowerCase();
  const fromBody = readUpperString(data, 'type', 'eventType', 'event').toLowerCase();
  const key = fromHeader && fromHeader !== 'message' ? fromHeader : (fromBody || fromHeader);

  if (key === 'snapshot') return 'snapshot';
  if (key === 'heartbeat' || key === 'ping') return 'heartbeat';
  if (key === 'catalog_stats_updated') return 'catalog_stats_updated';
  if (
    key === 'connection_progress'
    || key === 'infra_connection_progress'
    || key === 'infra_connection_updated'
    || key === 'connection_refresh_completed'
    || key === 'verification_completed'
  ) {
    return 'connection_progress';
  }
  if (
    key === 'scan_progress'
    || key === 'resource_scan_progress'
    || key === 'resource_scan_completed'
    || key === 'catalog_scan_completed'
  ) {
    return 'scan_progress';
  }
  return 'other';
}

export function parseInfraStreamFrame(frame: RawSseFrame, now = Date.now()): InfraStreamEvent {
  const rawData = frame.data ?? '';
  let parsed: Record<string, unknown> | null = null;
  if (rawData.trim()) {
    try {
      parsed = asRecord(JSON.parse(rawData));
    } catch {
      parsed = null;
    }
  }
  const rawEvent = (frame.event || 'message').trim() || 'message';
  return {
    kind: normalizeStreamEventKind(rawEvent, parsed),
    rawEvent,
    ...(frame.id ? { id: frame.id } : {}),
    data: parsed,
    rawData,
    receivedAt: now,
  };
}

const TERMINAL_STATUSES = new Set(['COMPLETED', 'PARTIAL', 'FAILED', 'CANCELLED', 'DONE', 'IDLE']);

export function isConnectionRefreshSignal(event: InfraStreamEvent): boolean {
  const upperEvent = event.rawEvent.trim().toUpperCase();
  const bodyType = readUpperString(event.data, 'type', 'eventType');
  if (
    upperEvent === 'INFRA_CONNECTION_UPDATED'
    || upperEvent === 'CONNECTION_REFRESH_COMPLETED'
    || upperEvent === 'VERIFICATION_COMPLETED'
    || bodyType === 'INFRA_CONNECTION_UPDATED'
    || bodyType === 'CONNECTION_REFRESH_COMPLETED'
    || bodyType === 'VERIFICATION_COMPLETED'
  ) {
    return true;
  }
  if (event.kind !== 'connection_progress') {
    return false;
  }
  const body = unwrapPayload(event.data);
  const status = readUpperString(body, 'status', 'state');
  return TERMINAL_STATUSES.has(status);
}

export function isCatalogRefreshSignal(event: InfraStreamEvent): boolean {
  if (event.kind === 'catalog_stats_updated') {
    return true;
  }
  const upperEvent = event.rawEvent.trim().toUpperCase();
  const bodyType = readUpperString(event.data, 'type', 'eventType');
  if (
    upperEvent === 'RESOURCE_SCAN_COMPLETED'
    || upperEvent === 'CATALOG_SCAN_COMPLETED'
    || upperEvent === 'CATALOG_STATS_UPDATED'
    || bodyType === 'RESOURCE_SCAN_COMPLETED'
    || bodyType === 'CATALOG_SCAN_COMPLETED'
    || bodyType === 'CATALOG_STATS_UPDATED'
  ) {
    return true;
  }
  if (event.kind !== 'scan_progress') {
    return false;
  }
  const body = unwrapPayload(event.data);
  if (body?.scanRunning === false) {
    return true;
  }
  const status = readUpperString(body, 'status', 'state');
  return status === 'COMPLETED' || status === 'PARTIAL' || status === 'DONE';
}

export function extractActiveJob(event: InfraStreamEvent): ActiveTelemetryJob | null | 'clear' {
  if (event.kind === 'snapshot') {
    const resources = asRecord(event.data?.resources);
    if (resources?.scanRunning === true) {
      return {
        kind: 'scan',
        label: '目录扫描',
        running: true,
        detail: '后台正在扫描资源目录',
        updatedAt: event.receivedAt,
      };
    }
    return 'clear';
  }

  if (event.kind === 'scan_progress') {
    if (isCatalogRefreshSignal(event)) {
      return 'clear';
    }
    const body = unwrapPayload(event.data);
    const status = readUpperString(body, 'status', 'state');
    if (TERMINAL_STATUSES.has(status)) {
      return 'clear';
    }
    const percent = readFinitePercent(body);
    const detail = typeof body?.message === 'string' && body.message.trim()
      ? body.message.trim()
      : (typeof event.data?.message === 'string' && event.data.message.trim()
        ? event.data.message.trim()
        : '后台目录扫描进行中');
    return {
      kind: 'scan',
      label: '目录扫描',
      percent,
      detail,
      running: true,
      updatedAt: event.receivedAt,
    };
  }

  if (event.kind === 'connection_progress') {
    if (isConnectionRefreshSignal(event)) {
      return 'clear';
    }
    const body = unwrapPayload(event.data);
    const action = readUpperString(body, 'action');
    const percent = readFinitePercent(body);
    const label = action === 'VERIFY' ? '连接验证' : '连接刷新';
    const detail = typeof body?.message === 'string' && body.message.trim()
      ? body.message.trim()
      : (typeof event.data?.message === 'string' && event.data.message.trim()
        ? event.data.message.trim()
        : `${label}进行中`);
    return {
      kind: 'connection',
      label,
      percent,
      detail,
      running: true,
      updatedAt: event.receivedAt,
    };
  }

  return null;
}

function readFiniteCount(obj: Record<string, unknown> | null, ...keys: string[]): number | null {
  if (!obj) {
    return null;
  }
  for (const key of keys) {
    const val = obj[key];
    if (typeof val === 'number' && Number.isFinite(val) && val >= 0) {
      return Math.round(val);
    }
  }
  return null;
}

export function extractTelemetrySummary(
  event: InfraStreamEvent,
  prev: InfraTelemetrySummary = EMPTY_TELEMETRY_SUMMARY,
): InfraTelemetrySummary {
  if (event.kind === 'snapshot') {
    const connections = asRecord(event.data?.connections);
    const resources = asRecord(event.data?.resources);
    const connectionsTotal = readFiniteCount(connections, 'total', 'totalConnections') ?? prev.connectionsTotal;
    const resourcesTotal = readFiniteCount(
      resources,
      'catalogLogicalCount',
      'logicalCount',
      'totalResources',
      'catalogPhysicalCount',
      'physicalCount',
    ) ?? prev.resourcesTotal;
    let activeScanCount = prev.activeScanCount;
    if (resources?.scanRunning === true) {
      const explicit = readFiniteCount(resources, 'activeScanCount', 'runningScans', 'lastScanSubmittedSources');
      activeScanCount = explicit !== null && explicit > 0 ? explicit : 1;
    } else if (resources?.scanRunning === false) {
      activeScanCount = 0;
    } else {
      const explicit = readFiniteCount(resources, 'activeScanCount', 'runningScans');
      if (explicit !== null) {
        activeScanCount = explicit;
      }
    }
    return { connectionsTotal, resourcesTotal, activeScanCount };
  }

  if (event.kind === 'catalog_stats_updated') {
    const body = unwrapPayload(event.data);
    const resourcesTotal = readFiniteCount(
      body,
      'logicalCount',
      'totalResources',
      'catalogLogicalCount',
      'physicalCount',
    ) ?? prev.resourcesTotal;
    return { ...prev, resourcesTotal };
  }

  if (event.kind === 'scan_progress') {
    const body = unwrapPayload(event.data);
    const status = readUpperString(body, 'status', 'state');
    if (isCatalogRefreshSignal(event) || TERMINAL_STATUSES.has(status)) {
      return { ...prev, activeScanCount: 0 };
    }
    const explicit = readFiniteCount(body, 'activeScanCount', 'runningScans');
    if (explicit !== null) {
      return { ...prev, activeScanCount: Math.max(1, explicit) };
    }
    const total = readFiniteCount(body, 'total', 'totalCount');
    const completed = readFiniteCount(body, 'completed', 'completedCount', 'done');
    if (total !== null && completed !== null && total >= completed) {
      return { ...prev, activeScanCount: Math.max(1, total - completed) };
    }
    return { ...prev, activeScanCount: Math.max(1, prev.activeScanCount) };
  }

  return prev;
}

/**
 * 轻量流式 SSE 帧解析器：兼容 LF / CRLF、注释心跳行（`:ping`）与多行 `data:` 拼接。
 */
export function createSseParser(onFrame: (frame: RawSseFrame) => void) {
  let buffer = '';
  let eventName = 'message';
  let eventId: string | undefined;
  let dataLines: string[] = [];

  const dispatch = () => {
    if (dataLines.length === 0) {
      eventName = 'message';
      eventId = undefined;
      return;
    }
    const frame: RawSseFrame = {
      event: eventName || 'message',
      data: dataLines.join('\n'),
      ...(eventId !== undefined ? { id: eventId } : {}),
    };
    eventName = 'message';
    eventId = undefined;
    dataLines = [];
    onFrame(frame);
  };

  const processLine = (rawLine: string) => {
    const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine;
    if (line === '') {
      dispatch();
      return;
    }
    if (line.startsWith(':')) {
      return;
    }
    const colon = line.indexOf(':');
    const field = colon >= 0 ? line.slice(0, colon) : line;
    let value = colon >= 0 ? line.slice(colon + 1) : '';
    if (value.startsWith(' ')) {
      value = value.slice(1);
    }
    if (field === 'event') {
      eventName = value || 'message';
    } else if (field === 'data') {
      dataLines.push(value);
    } else if (field === 'id') {
      eventId = value;
    }
  };

  return {
    push(chunk: string) {
      if (!chunk) return;
      buffer += chunk;
      let nlIndex = buffer.indexOf('\n');
      while (nlIndex >= 0) {
        const line = buffer.slice(0, nlIndex);
        buffer = buffer.slice(nlIndex + 1);
        processLine(line);
        nlIndex = buffer.indexOf('\n');
      }
    },
    flush() {
      if (buffer.length > 0) {
        processLine(buffer);
        buffer = '';
      }
      dispatch();
    },
  };
}
