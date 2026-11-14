import { useAuthStore } from '../store/auth';
import { resolveContextPath } from '../api/request';

/**
 * 基础设施事件 WebSocket（以 quotehub utils/userEventSocket.ts 为蓝本裁剪）：
 * - 端点改为 `<contextPath>/ws/infrastructure`；
 * - 事件类型常量并入本文件（userEventRequestProtocol.ts 不迁），requestUserEvent
 *   固化使用 INFRA_CONNECTION_REQUEST/RESPONSE；
 * - 只保留 infra 事件分发（subscribeUserEvent/onStatusChange/重连/pending 照抄），
 *   账号踢下线、权限变更、系统通知等门户级分支不迁。
 */

export interface UserEventMessage {
  type: string;
  title?: string;
  content?: string;
  data?: Record<string, unknown>;
}

const INFRASTRUCTURE_USER_EVENT_TYPES = Object.freeze({
  request: 'INFRA_CONNECTION_REQUEST',
  response: 'INFRA_CONNECTION_RESPONSE',
});

function pendingUserEventRequestKey(responseType: string, requestId: string) {
  return `${responseType.length}:${responseType}${requestId}`;
}

function isKnownUserEventResponseType(type: string) {
  return type === INFRASTRUCTURE_USER_EVENT_TYPES.response;
}

/**
 * 离线判定（quotehub utils/userEventSocketStatus.ts 并入）：
 * - 已连接：不离线；
 * - 首次连接成功前（页面刚加载、后端尚未就绪）：不离线，避免页面加载就闪横幅；
 * - 主动关闭：不离线；
 * - 其余（曾连接成功、当前断开且自动重连中）：离线。
 */
function isUserEventSocketOffline(
  state: UserEventConnectionState,
  everConnected: boolean,
  manuallyClosed: boolean,
): boolean {
  if (state === 'CONNECTED' || !everConnected) {
    return false;
  }
  return !manuallyClosed;
}

type UserEventListener = (event: UserEventMessage) => void;
type UserEventConnectionListener = () => void;
export type UserEventConnectionState = 'CONNECTED' | 'CONNECTING' | 'DISCONNECTED';
type UserEventConnectionStateListener = (state: UserEventConnectionState) => void;
type UserEventStatusListener = (connected: boolean) => void;

interface PendingRequest {
  resolve: (payload: unknown) => void;
  reject: (error: Error) => void;
  timer: number;
  connectionListener: UserEventConnectionListener;
}

let socket: WebSocket | null = null;
let reconnectTimer: number | null = null;
let manuallyClosed = false;
let connectionState: UserEventConnectionState = 'DISCONNECTED';
let everConnected = false;
let lastStatusConnected = true;
const listeners = new Set<UserEventListener>();
const connectionListeners = new Set<UserEventConnectionListener>();
const connectionStateListeners = new Set<UserEventConnectionStateListener>();
const statusListeners = new Set<UserEventStatusListener>();
const pendingRequests = new Map<string, PendingRequest>();

function updateConnectionState(state: UserEventConnectionState) {
  if (connectionState === state) {
    return;
  }
  if (state === 'CONNECTED') {
    everConnected = true;
  }
  connectionState = state;
  connectionStateListeners.forEach((listener) => listener(state));
  const connected = !isUserEventSocketOffline(state, everConnected, manuallyClosed);
  if (connected !== lastStatusConnected) {
    lastStatusConnected = connected;
    statusListeners.forEach((listener) => listener(connected));
  }
}

function createRequestId() {
  if (typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

function rejectPendingRequests(message: string) {
  pendingRequests.forEach(({ reject, timer, connectionListener }) => {
    clearTimeout(timer);
    connectionListeners.delete(connectionListener);
    reject(new Error(message));
  });
  pendingRequests.clear();
}

function buildWebSocketUrl(token: string) {
  // 安全注记：token 经 URL query 传递（浏览器 WebSocket API 无法设置请求头）；
  // URL 可能进入代理/服务端访问日志，依赖 token 短期有效性兜底。
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${protocol}//${window.location.host}${resolveContextPath()}/ws/infrastructure?token=${encodeURIComponent(token)}`;
}

function clearReconnectTimer() {
  if (reconnectTimer) {
    clearTimeout(reconnectTimer);
    reconnectTimer = null;
  }
}

function handleEvent(event: UserEventMessage) {
  listeners.forEach((listener) => listener(event));
}

function handleRequestResponse(event: UserEventMessage) {
  if (!isKnownUserEventResponseType(event.type)) {
    return false;
  }
  const requestId = typeof event.data?.requestId === 'string' ? event.data.requestId : '';
  const pendingKey = pendingUserEventRequestKey(event.type, requestId);
  const pending = pendingRequests.get(pendingKey);
  if (!pending) {
    return true;
  }
  clearTimeout(pending.timer);
  connectionListeners.delete(pending.connectionListener);
  pendingRequests.delete(pendingKey);
  if (event.data?.success === true) {
    pending.resolve(event.data.payload);
  } else {
    pending.reject(new Error(
      typeof event.data?.error === 'string' ? event.data.error : 'WebSocket 请求失败',
    ));
  }
  return true;
}

function scheduleReconnect() {
  // 1008（POLICY_VIOLATION）由 onclose 置会话失效位、清 token，不再到达此处；
  // 其余断连按 3s 固定间隔重连，token 为空时守卫自然停止。指数退避为后续优化项。
  clearReconnectTimer();
  if (manuallyClosed || !useAuthStore.getState().token) {
    return;
  }
  reconnectTimer = window.setTimeout(() => {
    connect();
  }, 3000);
}

function connect() {
  const token = useAuthStore.getState().token;
  if (!token) {
    updateConnectionState('DISCONNECTED');
    return;
  }
  updateConnectionState('CONNECTING');
  const currentSocket = new WebSocket(buildWebSocketUrl(token));
  socket = currentSocket;
  currentSocket.onopen = () => {
    updateConnectionState('CONNECTED');
    connectionListeners.forEach((listener) => listener());
  };
  currentSocket.onmessage = (message) => {
    try {
      const event = JSON.parse(message.data) as UserEventMessage;
      if (!handleRequestResponse(event)) {
        handleEvent(event);
      }
    } catch (error) {
      console.error('基础设施事件解析失败', error);
    }
  };
  currentSocket.onclose = (event) => {
    if (socket === currentSocket) {
      socket = null;
    }
    updateConnectionState('DISCONNECTED');
    rejectPendingRequests('WebSocket 连接已断开');
    if (event.code === 1008) {
      // D1：握手被 POLICY_VIOLATION 拒绝 = 门户会话已失效。置位后 token 清空，
      // scheduleReconnect 的 token 守卫自然停止重连（不再 3s 必败死循环）。
      useAuthStore.getState().markSessionExpired();
      return;
    }
    scheduleReconnect();
  };
  currentSocket.onerror = () => {
    currentSocket.close();
  };
}

export function startUserEventSocket() {
  stopUserEventSocket();
  manuallyClosed = false;
  everConnected = false;
  connect();
}

export function stopUserEventSocket() {
  manuallyClosed = true;
  clearReconnectTimer();
  rejectPendingRequests('WebSocket 连接已关闭');
  if (socket) {
    const currentSocket = socket;
    socket = null;
    currentSocket.onopen = null;
    currentSocket.onmessage = null;
    currentSocket.onclose = null;
    currentSocket.onerror = null;
    currentSocket.close();
  }
  updateConnectionState('DISCONNECTED');
}

export function requestUserEvent<T>(
  action: string,
  payload: Record<string, unknown> = {},
  timeoutMs = 15000,
): Promise<T> {
  const requestId = createRequestId();
  const pendingKey = pendingUserEventRequestKey(INFRASTRUCTURE_USER_EVENT_TYPES.response, requestId);
  const message = JSON.stringify({
    type: INFRASTRUCTURE_USER_EVENT_TYPES.request,
    data: { requestId, action, payload },
  });

  return new Promise<T>((resolve, reject) => {
    const send = () => {
      if (socket?.readyState !== WebSocket.OPEN) {
        return;
      }
      connectionListeners.delete(send);
      try {
        socket.send(message);
      } catch (error) {
        const pending = pendingRequests.get(pendingKey);
        if (pending) {
          clearTimeout(pending.timer);
          pendingRequests.delete(pendingKey);
        }
        reject(error instanceof Error ? error : new Error('WebSocket 请求发送失败'));
      }
    };
    const timer = window.setTimeout(() => {
      connectionListeners.delete(send);
      pendingRequests.delete(pendingKey);
      reject(new Error('WebSocket 请求超时'));
    }, timeoutMs);
    pendingRequests.set(pendingKey, {
      resolve: (value) => resolve(value as T),
      reject,
      timer,
      connectionListener: send,
    });

    if (socket?.readyState === WebSocket.OPEN) {
      send();
    } else {
      connectionListeners.add(send);
    }
  });
}

export function subscribeUserEvent(listener: UserEventListener) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export function subscribeUserEventConnection(listener: UserEventConnectionListener) {
  connectionListeners.add(listener);
  return () => {
    connectionListeners.delete(listener);
  };
}

export function getUserEventConnectionState() {
  return connectionState;
}

export function subscribeUserEventConnectionState(
  listener: UserEventConnectionStateListener,
) {
  connectionStateListeners.add(listener);
  listener(connectionState);
  return () => {
    connectionStateListeners.delete(listener);
  };
}

/**
 * 离线细条专用订阅：连接建立/断开（曾连接过且非主动关闭）时通知。
 * 首次连接成功前不算断开，页面加载不会闪横幅；返回取消订阅函数。
 */
export function onStatusChange(listener: UserEventStatusListener): () => void {
  statusListeners.add(listener);
  listener(lastStatusConnected);
  return () => {
    statusListeners.delete(listener);
  };
}
