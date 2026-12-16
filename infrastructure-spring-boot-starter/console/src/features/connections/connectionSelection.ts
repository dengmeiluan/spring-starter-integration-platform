import type { InfrastructureConnectionQuery } from '../../api/infrastructure';

export type ConnectionSelection =
  | { mode: 'EXPLICIT_IDS'; connectionIds: string[] }
  | {
      mode: 'FILTER_ALL';
      filter: InfrastructureConnectionQuery;
      excludedIds: string[];
      snapshotVersion: string;
      matchedCount: number;
    };

export type ConnectionSelectionAction =
  | { type: 'TOGGLE_ONE'; connectionId: string; selected: boolean }
  | { type: 'SELECT_PAGE'; connectionIds: string[] }
  | {
      type: 'SELECT_FILTER_ALL';
      filter: InfrastructureConnectionQuery;
      snapshotVersion: string;
      matchedCount: number;
    }
  | { type: 'CLEAR' }
  | { type: 'SNAPSHOT_CHANGED'; snapshotVersion: string };

const QUERY_ARRAY_FIELDS: Array<keyof InfrastructureConnectionQuery> = [
  'regions', 'instances', 'namespaces', 'groups', 'categories', 'productTypes',
  'environments', 'providerTypes', 'architectureTypes', 'accessModes',
  'parseStatuses', 'connectivityStatuses', 'credentialStatuses', 'exportFormats',
];

export const emptyConnectionSelection = (): ConnectionSelection => ({
  mode: 'EXPLICIT_IDS',
  connectionIds: [],
});

const uniqueIds = (ids: string[]) => Array.from(new Set(
  ids.map((id) => id.trim()).filter(Boolean),
));

const frozenFilter = (filter: InfrastructureConnectionQuery) => {
  const copy: InfrastructureConnectionQuery = { ...filter };
  QUERY_ARRAY_FIELDS.forEach((field) => {
    const value = filter[field];
    if (Array.isArray(value)) {
      (copy as Record<string, unknown>)[field] = [...value];
    }
  });
  return copy;
};

export const connectionSelectionReducer = (
  state: ConnectionSelection,
  action: ConnectionSelectionAction,
): ConnectionSelection => {
  if (action.type === 'CLEAR') {
    return emptyConnectionSelection();
  }
  if (action.type === 'SNAPSHOT_CHANGED') {
    return state.mode === 'FILTER_ALL' && state.snapshotVersion !== action.snapshotVersion
      ? emptyConnectionSelection()
      : state;
  }
  if (action.type === 'SELECT_FILTER_ALL') {
    return {
      mode: 'FILTER_ALL',
      filter: frozenFilter(action.filter),
      excludedIds: [],
      snapshotVersion: action.snapshotVersion,
      matchedCount: Math.max(0, Math.floor(action.matchedCount)),
    };
  }
  if (action.type === 'SELECT_PAGE') {
    const pageIds = uniqueIds(action.connectionIds);
    if (state.mode === 'FILTER_ALL') {
      return {
        ...state,
        excludedIds: state.excludedIds.filter((id) => !pageIds.includes(id)),
      };
    }
    return {
      mode: 'EXPLICIT_IDS',
      connectionIds: uniqueIds([...state.connectionIds, ...pageIds]),
    };
  }

  const connectionId = action.connectionId.trim();
  if (!connectionId) return state;
  if (state.mode === 'FILTER_ALL') {
    const excludedIds = action.selected
      ? state.excludedIds.filter((id) => id !== connectionId)
      : uniqueIds([...state.excludedIds, connectionId]);
    return excludedIds.length === state.excludedIds.length
      && excludedIds.every((id, index) => id === state.excludedIds[index])
      ? state
      : { ...state, excludedIds };
  }
  const connectionIds = action.selected
    ? uniqueIds([...state.connectionIds, connectionId])
    : state.connectionIds.filter((id) => id !== connectionId);
  return { mode: 'EXPLICIT_IDS', connectionIds };
};

export const selectedConnectionCount = (selection: ConnectionSelection) => (
  selection.mode === 'EXPLICIT_IDS'
    ? selection.connectionIds.length
    : Math.max(0, selection.matchedCount - selection.excludedIds.length)
);

// A frozen 全部筛选结果 range is the one selection the reducer has to drop on a new snapshot:
// its filter was frozen against the old snapshot version, so silently keeping it would
// batch-export the wrong rows. Dropping it silently is just as bad -- a 483-row range the
// UI itself calls “已冻结” disappears while the user is still choosing export targets.
export const frozenSelectionDroppedBySnapshot = (
  selection: ConnectionSelection,
  nextSnapshotVersion: string,
) => (
  selection.mode === 'FILTER_ALL'
  && selection.snapshotVersion !== nextSnapshotVersion
  && selectedConnectionCount(selection) > 0
);
