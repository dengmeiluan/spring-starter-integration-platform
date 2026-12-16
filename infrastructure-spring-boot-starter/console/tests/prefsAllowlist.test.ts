import assert from 'node:assert/strict';
import test from 'node:test';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { PREF_KEYS } from '../src/features/prefsKeys.ts';

/* 二百四十四批（质感工作流 #5）：偏好键白名单守卫——扫 src/ 全部
   localStorage.setItem 与「键注入型 hook」调用点，与 prefsKeys.ts 注册表
   双向对账。没登记的新键直接红（防键空间静默漂移）。 */

const SRC_ROOT = join(import.meta.dirname, '..', 'src');

function* walk(dir: string): Generator<string> {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) {
      yield* walk(full);
    } else if (full.endsWith('.ts') || full.endsWith('.tsx')) {
      yield full;
    }
  }
}

const sources = new Map<string, string>();
for (const file of walk(SRC_ROOT)) {
  sources.set(file, readFileSync(file, 'utf8'));
}

test('偏好键白名单：源码 setItem 键全部登记', () => {
  const used = new Set<string>();
  for (const [, source] of sources) {
    // 1) 直接字面量：localStorage.setItem('xxx', …)
    for (const match of source.matchAll(/localStorage\.setItem\(\s*'([^']+)'/g)) {
      used.add(match[1]);
    }
    // 2) 键注入型 hook：useColumnWidths('xxx') / useResizableDrawer('xxx') /
    //    useTripleColWidths('xxx')（2026-11-21 波8 兵蚁 P1-2：scanSnapshot 同款漏网补进正则）
    for (const match of source.matchAll(/use(?:ColumnWidths|TripleColWidths|ResizableDrawer)\(\s*'([^']+)'/g)) {
      used.add(match[1]);
    }
    // 3) 模块级键常量 → 字面量（同文件内 `const X = 'yyy'` 再 setItem(X,…)）
    for (const match of source.matchAll(/localStorage\.setItem\(\s*([A-Z_]+)\s*,/g)) {
      const literal = source.match(new RegExp(`const ${match[1]}\\s*=\\s*'([^']+)'`));
      if (literal) {
        used.add(literal[1]);
      }
    }
  }
  const registered = new Set(PREF_KEYS.map((entry) => entry.key));
  const unregistered = [...used].filter((key) => !registered.has(key));
  assert.deepEqual(unregistered, [], `未登记的 localStorage 键（请登记进 src/features/prefsKeys.ts）: ${unregistered.join(', ')}`);
});

test('偏好键白名单：注册表无死键（双向对账）', () => {
  const flattened = [...sources.values()].join('\n');
  const dead = PREF_KEYS.filter((entry) => !flattened.includes(`'${entry.key}'`))
    .map((entry) => entry.key);
  assert.deepEqual(dead, [], `注册表里的键已无消费方（请清理或确认）: ${dead.join(', ')}`);
});

test('偏好键命名约定：infra.<域>.<语义>.v<N>', () => {
  const offenders = PREF_KEYS
    .filter((entry) => entry.key !== 'infra-console-theme')
    .filter((entry) => !/^infra\.[a-z-]+\.[a-zA-Z.]+\.v\d+$/.test(entry.key))
    .map((entry) => entry.key);
  assert.deepEqual(offenders, [], `键名违反命名约定: ${offenders.join(', ')}`);
});
