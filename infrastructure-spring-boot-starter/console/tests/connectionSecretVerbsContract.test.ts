import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 秘密动作**具名动词**守卫（2026-11-14）。
 *
 * 背景：`secretActions` 曾是页面最大耦合中心——`refreshList` / `changeFilter` / `closeDrawer`
 * 三个方法实现一行不差，调用点各挑一个名字最像的，于是「为什么清凭据」这个信息**在调用点丢失**。
 *
 * 现在页面只说动词：`invalidateForSnapshotExpiry` / `invalidateForReload` / `invalidateForFilterChange` /
 * `invalidateForSelectionChange` / `invalidateAll`。本守卫钉两件事：
 *
 * 1. **动词只能由 hook 暴露**，页面不得再出现底层方法名（否则意图又丢了）；
 * 2. **每个动词对应哪个底层方法**是写死的映射——将来任一条要分叉，只改映射，不改调用点。
 */
const hook = readFileSync(
  new URL('../src/hooks/useConnectionSecretActions.ts', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

const page = connectionsImplementationSource().replace(/\r\n/g, '\n');

test('页面不得再出现底层方法名（意图必须在调用点可见）', () => {
  for (const raw of ['refreshList', 'changeFilter', 'closeDrawer', 'selectConnection']) {
    assert.doesNotMatch(
      page,
      new RegExp(`secretActions\\.${raw}\\(`),
      `页面又直接调了 ${raw}()——请改用表达意图的具名动词`,
    );
  }
});

test('五个动词与底层方法的映射写死在 hook 里', () => {
  const expected = [
    ['invalidateForSnapshotExpiry', 'instance.refreshList()'],
    ['invalidateForReload', 'instance.refreshList()'],
    ['invalidateForFilterChange', 'instance.changeFilter()'],
    ['invalidateForSelectionChange', 'instance.selectConnection(connectionId)'],
    ['invalidateAll', 'instance.closeDrawer()'],
  ];
  for (const [verb, impl] of expected) {
    const re = new RegExp(`${verb} = useCallback\\(\\s*\\(?[^)]*\\)?\\s*=>\\s*${impl.replace(/[()]/g, '\\$&')}`);
    assert.match(hook, re, `动词 ${verb} 的映射变了（应为 ${impl}）——这是行为变更，需单独评审`);
  }
});

test('hook 只封装，不改工厂语义：不得出现自己的 generation / 计时器', () => {
  // 只在**代码行**里查，注释里提到「工厂闭包持有 generation」是解释，不是实现。
  // （守卫第一版把注释也算进来，误报了一次——读取口径要剔除注释。）
  const code = hook
    .split('\n')
    .filter((line) => !/^\s*(\*|\/\/|\/\*)/.test(line))
    .join('\n');
  assert.doesNotMatch(code, /\bgeneration\b/);
  assert.doesNotMatch(code, /\btimers\b/);
  assert.doesNotMatch(code, /\bsetTimeout\(/);
});

test('mount / unmount 由页面在既有生命周期里调用（顺序不变）', () => {
  assert.match(page, /mountSecretActions\(\)/);
  assert.match(page, /unmountSecretActions\(\)/);
  // 仍在同一个 effect 里（原实现如此）
  const effect = /useEffect\(\(\) => \{\s*\n\s*mountedRef\.current = true;\s*\n\s*mountSecretActions\(\);/.exec(page);
  assert.ok(effect, 'mount 不在原来的生命周期 effect 里了——顺序变化需单独评审');
});
