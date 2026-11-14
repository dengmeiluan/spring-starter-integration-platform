import assert from 'node:assert/strict';
import test from 'node:test';
import {
  connectionSelectionReducer,
  emptyConnectionSelection,
  frozenSelectionDroppedBySnapshot,
  selectedConnectionCount,
} from '../src/features/connections/connectionSelection.ts';

test('select page deduplicates stable connection ids without mutating prior state', () => {
  const initial = emptyConnectionSelection();
  const first = connectionSelectionReducer(initial, {
    type: 'SELECT_PAGE',
    connectionIds: ['connection-a', 'connection-a', 'connection-b', ''],
  });
  const second = connectionSelectionReducer(first, {
    type: 'SELECT_PAGE',
    connectionIds: ['connection-b', 'connection-c'],
  });

  assert.deepEqual(initial, { mode: 'EXPLICIT_IDS', connectionIds: [] });
  assert.deepEqual(first, {
    mode: 'EXPLICIT_IDS',
    connectionIds: ['connection-a', 'connection-b'],
  });
  assert.deepEqual(second, {
    mode: 'EXPLICIT_IDS',
    connectionIds: ['connection-a', 'connection-b', 'connection-c'],
  });
});

test('select all filtered results freezes filter arrays and snapshot identity', () => {
  const filter = {
    environments: ['uat'],
    productTypes: ['MYSQL'],
    keyword: 'orders',
  };
  const selected = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter,
    snapshotVersion: 'snapshot-1',
    matchedCount: 42,
  });

  filter.environments.push('prod');
  filter.keyword = 'changed';

  assert.deepEqual(selected, {
    mode: 'FILTER_ALL',
    filter: {
      environments: ['uat'],
      productTypes: ['MYSQL'],
      keyword: 'orders',
    },
    excludedIds: [],
    snapshotVersion: 'snapshot-1',
    matchedCount: 42,
  });
  assert.equal(selectedConnectionCount(selected), 42);
});

test('deselect and reselect under filter-all update only the exclusion set', () => {
  const selected = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: { environments: ['uat'] },
    snapshotVersion: 'snapshot-1',
    matchedCount: 3,
  });
  const excluded = connectionSelectionReducer(selected, {
    type: 'TOGGLE_ONE', connectionId: 'connection-b', selected: false,
  });
  const duplicateExclusion = connectionSelectionReducer(excluded, {
    type: 'TOGGLE_ONE', connectionId: 'connection-b', selected: false,
  });
  const restored = connectionSelectionReducer(duplicateExclusion, {
    type: 'TOGGLE_ONE', connectionId: 'connection-b', selected: true,
  });

  assert.deepEqual(excluded.mode === 'FILTER_ALL' ? excluded.excludedIds : [], ['connection-b']);
  assert.deepEqual(duplicateExclusion, excluded);
  assert.equal(selectedConnectionCount(excluded), 2);
  assert.deepEqual(restored, selected);
});

test('snapshot change clears filter-all but leaves explicit selection untouched', () => {
  const filterAll = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: { providerTypes: ['ALIYUN_MSE'] },
    snapshotVersion: 'snapshot-1',
    matchedCount: 8,
  });
  const sameSnapshot = connectionSelectionReducer(filterAll, {
    type: 'SNAPSHOT_CHANGED', snapshotVersion: 'snapshot-1',
  });
  const changedSnapshot = connectionSelectionReducer(filterAll, {
    type: 'SNAPSHOT_CHANGED', snapshotVersion: 'snapshot-2',
  });
  const explicit = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'TOGGLE_ONE', connectionId: 'connection-a', selected: true,
  });

  assert.deepEqual(sameSnapshot, filterAll);
  assert.deepEqual(changedSnapshot, emptyConnectionSelection());
  assert.deepEqual(connectionSelectionReducer(explicit, {
    type: 'SNAPSHOT_CHANGED', snapshotVersion: 'snapshot-2',
  }), explicit);
});

test('clear always returns a fresh empty explicit selection', () => {
  const selected = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: { accessModes: ['READ_ONLY'] },
    snapshotVersion: 'snapshot-1',
    matchedCount: 6,
  });

  assert.deepEqual(connectionSelectionReducer(selected, { type: 'CLEAR' }), {
    mode: 'EXPLICIT_IDS', connectionIds: [],
  });
});

test('a frozen filter range that a new snapshot drops is reported, not lost in silence', () => {
  // Observed in the browser: 483 rows frozen as “已冻结筛选范围” vanished from the batch bar
  // the moment a refresh landed, while the user was still picking export targets.
  const frozen = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: { environments: ['qa'] },
    snapshotVersion: 'snapshot-1',
    matchedCount: 483,
  });

  assert.equal(frozenSelectionDroppedBySnapshot(frozen, 'snapshot-2'), true);
  assert.equal(
    selectedConnectionCount(connectionSelectionReducer(frozen, {
      type: 'SNAPSHOT_CHANGED', snapshotVersion: 'snapshot-2',
    })),
    0,
  );
});

test('an unchanged snapshot or an explicit selection never raises a false loss warning', () => {
  const frozen = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: {},
    snapshotVersion: 'snapshot-1',
    matchedCount: 12,
  });
  const explicit = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_PAGE',
    connectionIds: ['connection-a'],
  });

  assert.equal(frozenSelectionDroppedBySnapshot(frozen, 'snapshot-1'), false);
  assert.equal(frozenSelectionDroppedBySnapshot(explicit, 'snapshot-2'), false);
  assert.equal(
    frozenSelectionDroppedBySnapshot(emptyConnectionSelection(), 'snapshot-2'),
    false,
  );
});

test('a frozen range fully excluded by hand is already empty, so it reports no loss', () => {
  let selection = connectionSelectionReducer(emptyConnectionSelection(), {
    type: 'SELECT_FILTER_ALL',
    filter: {},
    snapshotVersion: 'snapshot-1',
    matchedCount: 1,
  });
  selection = connectionSelectionReducer(selection, {
    type: 'TOGGLE_ONE', connectionId: 'connection-a', selected: false,
  });

  assert.equal(selectedConnectionCount(selection), 0);
  assert.equal(frozenSelectionDroppedBySnapshot(selection, 'snapshot-2'), false);
});
