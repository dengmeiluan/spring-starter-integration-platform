import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../src');

function walk(dir: string, out: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walk(full, out);
    } else if (/\.(ts|tsx)$/.test(entry.name)) {
      out.push(full);
    }
  }
  return out;
}

test('legacy palette expansion controls and fuzzy scorer have no source or import references', () => {
  const sources = walk(SRC);
  const joined = sources.map((file) => stripComments(fs.readFileSync(file, 'utf8'))).join('\n');
  assert.doesNotMatch(joined, /PaletteExpandButton|paletteScore/);
  assert.doesNotMatch(joined, /<PaletteExpandButton/);
  assert.equal(fs.existsSync(path.join(SRC, 'components/console/PaletteExpandButton.tsx')), false);
  assert.equal(fs.existsSync(path.join(SRC, 'utils/paletteScore.ts')), false);
});

test('palette result lists remain scrollable and expose one command list per palette', () => {
  const palette = stripComments(fs.readFileSync(path.join(SRC, 'components/CommandPalette.tsx'), 'utf8'));
  assert.match(palette, /<Command\.List className="command-palette-list"/);
  assert.match(palette, /className="command-palette-scroll"/);
  assert.match(palette, /vimBindings=\{false\}/);
});
