import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

const HERE = fileURLToPath(new URL('../src', import.meta.url));
const read = (...parts: string[]) => stripComments(readFileSync(join(HERE, ...parts), 'utf8'));

function* walk(dir: string): Generator<string> {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) {
      yield* walk(full);
    } else if (/\.(ts|tsx)$/.test(name) && !name.endsWith('.d.ts')) {
      yield full;
    }
  }
}

test('notification adapter maps every semantic tone and supports promise lifecycle', () => {
  const notice = read('components', 'notice.ts');
  assert.match(notice, /import \{ toast \} from 'sonner'/);
  for (const tone of ['info', 'success', 'warning', 'error']) {
    assert.match(notice, new RegExp(`${tone}: toast\\.${tone}`));
  }
  assert.match(notice, /export function notify\(text: string, options: NotifyOptions = \{\}\)/);
  assert.match(notice, /export function notifyPromise/);
  assert.match(notice, /toast\.promise\(promise, messages\)/);
  assert.doesNotMatch(notice, /CustomEvent|dispatchEvent|setTimeout/);
});

test('ConsoleApp mounts one theme-aware sonner Toaster inside Ant Design App context', () => {
  const app = read('ConsoleApp.tsx');
  assert.match(app, /import \{ Toaster \} from 'sonner'/);
  assert.match(app, /<AntdApp>/);
  assert.match(app, /<Toaster position="bottom-left" richColors closeButton theme=\{theme\} \/>/);
  assert.equal((app.match(/<Toaster\b/g) ?? []).length, 1);
  assert.doesNotMatch(app, /NoticeHost/);
});

test('notification consumers use the sonner adapter path and no removed NoticeHost module remains', () => {
  const files = [...walk(HERE)];
  const sources = files.map((file) => readFileSync(file, 'utf8'));
  assert.equal(files.some((file) => file.endsWith('components/NoticeHost.tsx')), false);
  const staleImports = sources.filter((source) => /from ['"][^'"]*NoticeHost['"]/.test(stripComments(source)));
  assert.deepEqual(staleImports, [], '通知 consumer 不得保留已删除 NoticeHost 路径');
  assert.ok(sources.some((source) => /from ['"][^'"]*components\/notice['"]/.test(stripComments(source))));
});

test('network errors use error tone, cancelled requests remain silent, and copy feedback stays on manualCopy', () => {
  const request = read('api', 'request.ts');
  assert.equal((request.match(/notify\(apiError\.message, \{ tone: 'error' \}\)/g) ?? []).length, 2);
  assert.match(request, /else if \(!cancelled && shouldPresentRequestError\(error\.config\)\)/);
  const copyButton = read('components', 'CopyButton.tsx');
  assert.match(copyButton, /from '\.\.\/utils\/manualCopy'/);
  assert.match(copyButton, /copyWithToast\(/);
  assert.doesNotMatch(copyButton, /navigator\.clipboard|message\.(success|error|warning)/);
});
