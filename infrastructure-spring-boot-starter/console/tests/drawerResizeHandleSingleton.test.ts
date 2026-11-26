import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 抽屉拖拽手柄单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 此前 18 个抽屉各写一份相同 div，并分叉出两种 tooltip：
 * 「拖拽调整抽屉宽度，双击恢复默认宽度」13 处 vs「拖拽调整宽度，双击恢复默认宽度」5 处。
 * 现统一 components/DrawerResizeHandle（语义属性与文案单源），宿主只传两个处理器。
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

test('手柄标记只存在于组件内，宿主全部使用 <DrawerResizeHandle />', () => {
  let hosts = 0;
  for (const file of walk(consoleRoot)) {
    const source = stripComments(readFileSync(file, 'utf8')).replace(/\r\n/g, '\n');
    if (file.endsWith('DrawerResizeHandle.tsx')) {
      assert.match(source, /className="infra-drawer-resize-handle"/, '组件自身必须持类名');
      continue;
    }
    assert.doesNotMatch(
      source,
      /className="infra-drawer-resize-handle"/,
      `${file.replace(/\\/g, '/')}：又手写了一份拖拽手柄——应使用 <DrawerResizeHandle />`,
    );
    if (/<DrawerResizeHandle\b/.test(source)) {
      hosts += 1;
      assert.match(source, /import \{ DrawerResizeHandle \}/, `${file}：使用点缺 import`);
    }
  }
  assert.ok(hosts >= 15, `使用方 ${hosts} 个少于迁移时的 18 处（有抽屉退回了手写？）`);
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
