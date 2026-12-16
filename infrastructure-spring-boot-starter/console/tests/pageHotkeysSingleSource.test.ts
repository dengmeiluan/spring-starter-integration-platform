import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

/*
 * 页面快捷键单源守卫（2026-12-03 收编）。
 *
 * 「⌘K 命令面板 / Ctrl+F 结果内查找」的 window keydown + KeepAlive 隐藏页让出
 * 此前在连接中心、资源中心、配置中心、PageQuickPalette 各写一份：
 *   组合键判定 → querySelector(根) → closest('.infra-keepalive-page')?.hasAttribute('hidden')
 *    → preventDefault → 翻状态
 * 四份守卫条件逐字相同，改一处漏三处 = 隐藏页与当前页同抢快捷键。
 *
 * 收编后契约：
 *   · 守卫只存在于 src/hooks/usePageHotkeys.ts；
 *   · 四个消费方统一用 usePageHotkeys(...) 接线；
 *   · 页面/组件源码里不得再出现 closest('.infra-keepalive-page')。
 *
 * 守卫带牙：下方负控证明「重复守卫会被抓、注释里的说明不算」。
 */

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

/** 纯函数：给定「文件 → 源码」，返回仍手写 KeepAlive 快捷键守卫的文件。 */
export function findHotkeyGuardDuplicates(sources: Record<string, string>): string[] {
  return Object.keys(sources)
    .filter((file) => /closest\(\s*['"]\.infra-keepalive-page['"]\s*\)/.test(stripComments(sources[file])))
    .sort();
}

test('负控：手写 KeepAlive 快捷键守卫必须被抓到，注释里的说明不算', () => {
  assert.deepEqual(
    findHotkeyGuardDuplicates({
      'Page.tsx': [
        'const root = document.querySelector(".infra-page");',
        'if (root?.closest(".infra-keepalive-page")?.hasAttribute("hidden")) return;',
      ].join('\n'),
    }),
    ['Page.tsx'],
    '负控失效：重复的隐藏页守卫抓不到',
  );
  assert.deepEqual(
    findHotkeyGuardDuplicates({
      'Doc.tsx': [
        '// KeepAlive：hidden 页让出（closest(".infra-keepalive-page")）',
        '/* 历史：if (root?.closest(".infra-keepalive-page")?.hasAttribute("hidden")) return; */',
        'export const A = 1;',
      ].join('\n'),
    }),
    [],
    '负控失效：注释里的守卫说明被误判（注释文化会制造假红）',
  );
});

test('KeepAlive 快捷键守卫只允许存在于 usePageHotkeys（单一实现）', () => {
  const sources: Record<string, string> = {};
  for (const full of walk(SRC)) {
    sources[path.relative(SRC, full).replace(/\\/g, '/')] = fs.readFileSync(full, 'utf8');
  }
  assert.ok(Object.keys(sources).length > 100, '源码扫描集异常小——walk 没扫到东西（防空跑假绿）');
  assert.deepEqual(
    findHotkeyGuardDuplicates(sources),
    ['hooks/usePageHotkeys.ts'],
    '页面快捷键的隐藏页守卫出现第二份——必须收敛到 usePageHotkeys',
  );
});

test('消费方统一使用 usePageHotkeys 接线（配置中心经 QuickCommandPalette 共享）', () => {
  const consumers = [
    'components/CommandPalette.tsx',
    'pages/ConnectionsPage.tsx',
    'pages/ResourceLocatorPage.tsx',
  ];
  for (const rel of consumers) {
    const code = rel === 'pages/ConnectionsPage.tsx'
      ? connectionsImplementationSource()
      : rel === 'pages/ResourceLocatorPage.tsx'
        ? resourceLocatorImplementationSource()
        : stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));
    assert.match(
      code,
      /usePageHotkeys\(/,
      `${rel} 没有走 usePageHotkeys——快捷键接线回潮成手写 window keydown`,
    );
    assert.match(code, /import \{ usePageHotkeys \} from '(?:\.\.\/)+hooks\/usePageHotkeys'/, `${rel} 缺少单源 hook 导入`);
  }
  const configCenter = stripComments(fs.readFileSync(path.join(SRC, 'pages/ConfigCenterPage.tsx'), 'utf8'));
  assert.match(configCenter, /<QuickCommandPalette\b/, 'ConfigCenterPage 未通过共享 QuickCommandPalette 接入 ⌘K');
});

test('hook 本体承载组合键判定与隐藏页让出（不是把实现搬走）', () => {
  const hook = fs.readFileSync(path.join(SRC, 'hooks/usePageHotkeys.ts'), 'utf8');
  assert.match(hook, /event\.metaKey \|\| event\.ctrlKey/, '组合键判定缺失');
  assert.match(hook, /closest\('\.infra-keepalive-page'\)\?\.hasAttribute\('hidden'\)/, '隐藏页让出守卫缺失');
  assert.match(hook, /event\.preventDefault\(\)/, '命中后必须 preventDefault');
  assert.match(hook, /hotkeysRef\.current = hotkeys/, '回调必须经 ref 取最新（页面重渲染不重绑监听）');
});
