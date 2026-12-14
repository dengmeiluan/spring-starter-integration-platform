import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

const palette = stripComments(readFileSync(
  new URL('../src/components/CommandPalette.tsx', import.meta.url),
  'utf8',
));
const sources = stripComments(readFileSync(
  new URL('../src/pages/SourcesPage.tsx', import.meta.url),
  'utf8',
));
const links = stripComments(readFileSync(
  new URL('../src/pages/PlatformLinksPage.tsx', import.meta.url),
  'utf8',
));

test('cmdk QuickCommandPalette filters, highlights, and executes selected commands', () => {
  assert.match(palette, /import \{ Command \} from 'cmdk'/);
  assert.match(palette, /import fuzzysort from 'fuzzysort'/);
  assert.match(palette, /match: fuzzysort\.single\(/);
  assert.match(palette, /<Command\.Input[\s\S]*?aria-label=\{ariaLabel\}/);
  assert.match(palette, /<Command\.List/);
  assert.match(palette, /onSelect=\{\(\) => runAction\(action\)\}/);
  assert.match(palette, /<HighlightMatch text=\{action\.label\} query=\{query\}/);
  assert.match(palette, /QUICK_NAV_ACTIONS/);
  assert.doesNotMatch(palette, /PaletteExpandButton|paletteScore/);
});

test('Sources and Platform Links retain their existing QuickCommandPalette action wiring', () => {
  assert.match(sources, /<QuickCommandPalette actions=\{quickActions\} \/>/);
  assert.match(sources, /run: toggleContractWrap/);
  assert.match(sources, /run: \(\) => \{ void load\(\); \}/);
  assert.match(links, /<QuickCommandPalette actions=\{quickActions\} \/>/);
  assert.match(links, /run: openCreate/);
  assert.match(links, /run: toggleOverview/);
});

test('Page command palette registration uses the shared hotkey catalog', () => {
  assert.match(palette, /usePageHotkeys\(hostRef, \[\{\s*id: 'palette'/);
});
