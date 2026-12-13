import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 抽屉拖拽手柄单例契约（2026-11-27「同类数据同一组件」；2026-12-07 收编进 ConsoleDrawer）。
 *
 * 此前 18 个抽屉各写一份相同 div（并分叉出两种 tooltip），后收编为
 * `components/DrawerResizeHandle`；2026-12-07 进一步把 `DrawerResizeHandle` 与
 * `useResizableDrawer` 收归唯一外壳 `components/ConsoleDrawer.tsx` 独占——宿主只传
 * `storageKey` 即可自动获得拖拽调宽、记忆与双击复位，零手写手柄/调宽钩子。
 */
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

test('手柄标记只在 DrawerResizeHandle 内，且由 ConsoleDrawer 独占挂载，宿主全走 <ConsoleDrawer />', () => {
  const handleUsers: string[] = [];
  const resizeHookUsers: string[] = [];
  let resizableConsoleDrawers = 0;

  for (const file of walk(consoleRoot)) {
    const rel = file.replace(/\\/g, '/').split('/src/')[1];
    const source = stripComments(readFileSync(file, 'utf8')).replace(/\r\n/g, '\n');
    if (rel === 'components/DrawerResizeHandle.tsx') {
      assert.match(source, /className="infra-drawer-resize-handle"/, '组件自身必须持类名');
      continue;
    }
    assert.doesNotMatch(
      source,
      /className="infra-drawer-resize-handle"/,
      `${rel}：又手写了一份拖拽手柄——应交给 ConsoleDrawer / DrawerResizeHandle`,
    );
    if (/<DrawerResizeHandle\b/.test(source)) {
      handleUsers.push(rel);
      assert.match(source, /import \{ DrawerResizeHandle \}/, `${rel}：使用点缺 import`);
    }
    if (/\buseResizableDrawer\(/.test(source)) {
      resizeHookUsers.push(rel);
    }
    for (const match of source.matchAll(/<ConsoleDrawer\b[^>]*>/g)) {
      if (/\bstorageKey=/.test(match[0])) {
        resizableConsoleDrawers += 1;
      }
    }
  }
  assert.deepEqual(
    handleUsers,
    ['components/ConsoleDrawer.tsx'],
    `DrawerResizeHandle 只允许由 ConsoleDrawer 独占挂载（宿主不得各自拼装）：${handleUsers.join('、')}`,
  );
  assert.deepEqual(
    resizeHookUsers,
    ['components/ConsoleDrawer.tsx'],
    `useResizableDrawer 只允许由 ConsoleDrawer 独占调用（宿主传 storageKey 即可）：${resizeHookUsers.join('、')}`,
  );
  assert.ok(
    resizableConsoleDrawers >= 15,
    `可调宽 ConsoleDrawer 仅 ${resizableConsoleDrawers} 处（少于 15 处，有抽屉丢失 storageKey 或退回手写？）`,
  );
});

test('手柄语义与文案单源（role=separator / 纵向 / 一句 tooltip）', () => {
  const raw = readFileSync(new URL('../src/components/DrawerResizeHandle.tsx', import.meta.url), 'utf8');
  const source = stripComments(raw);
  assert.match(source, /role="separator"/);
  assert.match(source, /aria-orientation="vertical"/);
  assert.match(source, /aria-label="拖拽调整抽屉宽度，双击恢复默认宽度"/);
  assert.match(source, /title="拖拽调整抽屉宽度，双击恢复默认宽度"/);
  assert.equal(
    (source.match(/拖拽调整宽度，双击/g) ?? []).length,
    0,
    '短文案变体回潮（同一控件两种说法；注：本判据只查 JSX/代码，注释里的历史对比不算）',
  );
});
