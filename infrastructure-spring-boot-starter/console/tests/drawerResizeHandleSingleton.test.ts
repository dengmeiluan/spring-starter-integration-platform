import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

const consoleRoot = fileURLToPath(new URL('../src', import.meta.url));

function* walk(dir: string): Generator<string> {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) {
      yield* walk(full);
    } else if (/\.tsx$/.test(name)) {
      yield full;
    }
  }
}

test('ConsoleDrawer uses Ant Design native resizing and the shared width hook', () => {
  const consoleDrawer = stripComments(readFileSync(new URL('../src/components/ConsoleDrawer.tsx', import.meta.url), 'utf8'));
  assert.match(consoleDrawer, /DRAWER_DEFAULT_WIDTH,[\s\S]*?useResizableDrawer/);
  assert.match(consoleDrawer, /resizable=\{canResize \? \{ onResize, onResizeStart, onResizeEnd \} : false\}/);
  assert.match(consoleDrawer, /maxSize=\{canResize \? maximumResizableWidth\(\) : undefined\}/);
  assert.match(consoleDrawer, /defaultSize=\{canResize \? numericSize\(defaultWidth\) : undefined\}/);

  const hookUsers: string[] = [];
  const legacyHandleReferences: string[] = [];
  for (const full of walk(consoleRoot)) {
    const relative = full.replace(/\\/g, '/').split('/src/')[1];
    const source = stripComments(readFileSync(full, 'utf8'));
    if (/\buseResizableDrawer\(/.test(source)) {
      hookUsers.push(relative);
    }
    if (/DrawerResizeHandle|infra-drawer-resize-handle|startDrawerResize|resetDrawerWidth/.test(source)) {
      legacyHandleReferences.push(relative);
    }
  }

  assert.deepEqual(hookUsers, ['components/ConsoleDrawer.tsx']);
  assert.deepEqual(legacyHandleReferences, []);
});
