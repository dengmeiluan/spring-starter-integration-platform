import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

const readSource = (path: string) => stripComments(readFileSync(new URL(path, import.meta.url), 'utf8'));
const consoleTable = readSource('../src/components/table/ConsoleTable.tsx');
const tableWindow = readSource('../src/components/table/useTableWindow.ts');
const tbody = readSource('../src/features/windowedTableTbody.tsx');
const connectionsTable = readSource('../src/features/connections/ConnectionsTable.tsx');
const resourceContent = resourceLocatorImplementationSource();

test('virtualization threshold preserves the small-table render path', () => {
  assert.match(tableWindow, /export const TABLE_WINDOWING_MIN_ROWS = 80;/);
  assert.match(tableWindow, /const active = enabled && total > TABLE_WINDOWING_MIN_ROWS;/);
  assert.equal(80 > 80, false);
  assert.equal(81 > 80, true);
  assert.match(connectionsTable, /virtual=\{\{ estimatedRowHeight: 87 \}\}/);
  assert.match(resourceContent, /virtual=\{\{ estimatedRowHeight: 65 \}\}/);
});

test('TanStack Virtual owns a buffered range and measures dynamic row heights', () => {
  assert.match(tableWindow, /useVirtualizer\(\{/);
  assert.match(tableWindow, /count:\s*active \? total : 0/);
  assert.match(tableWindow, /overscan:\s*OVERSCAN_ROWS/);
  assert.match(tableWindow, /measureElement:\s*\(element\) => element\.getBoundingClientRect\(\)\.height/);
  assert.match(tableWindow, /defaultRangeExtractor/);
  assert.match(tableWindow, /virtualizer\.getTotalSize\(\)/);
  assert.match(tableWindow, /virtualizer\.scrollToIndex\(index, \{ align: 'auto', behavior: 'smooth' \}\)/);
});

test('ConsoleTable keeps row offsets and table-body spacer integration inside the shared engine', () => {
  assert.match(consoleTable, /useTableWindow<Row>\(\{\s*enabled: Boolean\(virtual\),\s*total: pageRows\.length,/);
  assert.match(consoleTable, /'data-index': windowState\.base \+ \(index \?\? 0\)/);
  assert.match(consoleTable, /'data-find-row': String\(fullIndex\)/);
  assert.match(tbody, /windowSpacersRef\.current\.top/);
  assert.match(tbody, /windowSpacersRef\.current\.bottom/);
  assert.match(tbody, /measureElementRef\.current\?\.\(node\)/);
  assert.match(tbody, /\}\), \[\]\);/);
});
