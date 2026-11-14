import type {
  InfrastructureConnectionQuery,
  InfrastructureConnectionSelectionRequest,
  InfrastructureConnectionVO,
} from '../../api/infrastructure';
import type { ConnectionWorkbenchMode } from './connectionsView';
import { canVerifyConnection } from './connectionCapabilities.ts';

export interface ConnectionWorkbenchGuidanceInput {
  total: number;
  notVerified: number;
  directlyUsable: number;
  approvedProductionReadOnly: number;
  unavailableSourceCount: number;
  snapshotExpired: boolean;
  socketConnected: boolean;
  refreshInFlight?: boolean;
}

export interface ConnectionWorkbenchGuidance {
  tone: 'info' | 'warning';
  title: string;
  description: string;
  productionNote: string | null;
}

export interface ConnectionVerificationTarget {
  selection: InfrastructureConnectionSelectionRequest;
  count: number;
}

const uniqueConnectionIds = (records: InfrastructureConnectionVO[]) => Array.from(new Set(
  records.map((record) => record.connectionId.trim()).filter(Boolean),
));

const freezeQuery = (query: InfrastructureConnectionQuery): InfrastructureConnectionQuery => {
  const frozen: InfrastructureConnectionQuery = { ...query };
  Object.entries(query).forEach(([key, value]) => {
    if (Array.isArray(value)) {
      (frozen as Record<string, unknown>)[key] = [...value];
    }
  });
  return frozen;
};

export const connectionWorkbenchGuidance = (
  input: ConnectionWorkbenchGuidanceInput,
): ConnectionWorkbenchGuidance | null => {
  if (input.snapshotExpired) {
    return {
      tone: 'warning',
      title: '连接快照已过期',
      // Never ask for a refresh that is already running.
      description: input.refreshInFlight
        ? '刷新来源进行中，完成后可继续只读验证或导出。当前安全元数据仍可查看。'
        : '先刷新来源生成新快照，再执行只读验证或导出。当前安全元数据仍可查看。',
      productionNote: null,
    };
  }
  if (!input.socketConnected) {
    return {
      tone: 'warning',
      title: '实时通道正在重连',
      description: '连接列表仍可浏览；通道恢复后才能启动只读验证、刷新来源或导出预检。',
      productionNote: null,
    };
  }
  if (input.total > 0 && input.notVerified > 0) {
    return {
      tone: 'info',
      title: `${input.notVerified} 条连接等待只读验证`,
      description: '目录发现已完成，连通性和只读权限尚未确认。验证只执行只读探测，不写入基础设施。',
      productionNote: input.approvedProductionReadOnly === 0
        ? '生产只读为 0 表示当前没有记录通过生产只读分类，不代表生产来源不可用。'
        : null,
    };
  }
  return null;
};

export const currentPageVerificationTarget = (
  records: InfrastructureConnectionVO[],
  snapshotVersion: string,
): ConnectionVerificationTarget | null => {
  const connectionIds = uniqueConnectionIds(records.filter(canVerifyConnection));
  if (!snapshotVersion || connectionIds.length === 0) return null;
  return {
    count: connectionIds.length,
    selection: {
      selectionMode: 'EXPLICIT_IDS',
      connectionIds,
      snapshotVersion,
    },
  };
};

export const filteredVerificationTarget = (
  records: InfrastructureConnectionVO[],
  query: InfrastructureConnectionQuery,
  snapshotVersion: string,
  workbenchMode: ConnectionWorkbenchMode,
): ConnectionVerificationTarget | null => {
  const eligibleRecords = records.filter(canVerifyConnection);
  if (!snapshotVersion || eligibleRecords.length === 0) return null;
  if (workbenchMode !== 'all') {
    return currentPageVerificationTarget(eligibleRecords, snapshotVersion);
  }
  return {
    count: eligibleRecords.length,
    selection: {
      selectionMode: 'FILTER_ALL',
      filter: freezeQuery(query),
      excludedIds: [],
      snapshotVersion,
    },
  };
};

export const rebaseVerificationTarget = (
  target: ConnectionVerificationTarget | null,
  snapshotVersion: string,
): ConnectionVerificationTarget | null => {
  if (!target || !snapshotVersion) return null;
  if (target.selection.selectionMode === 'EXPLICIT_IDS') {
    return {
      count: target.count,
      selection: {
        ...target.selection,
        connectionIds: [...target.selection.connectionIds],
        snapshotVersion,
      },
    };
  }
  return {
    count: target.count,
    selection: {
      ...target.selection,
      filter: freezeQuery(target.selection.filter),
      excludedIds: [...target.selection.excludedIds],
      snapshotVersion,
    },
  };
};
