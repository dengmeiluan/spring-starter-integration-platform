import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import test from 'node:test';

import { stripComments } from './helpers/sourceText.ts';

/**
 * 门禁脚本选择器健康守卫（2026-12-03）。
 *
 * <p>事故模式：表格收编引擎后，`verify-table-consistency` / `verify-load-budget` /
 * `probe-mcp-perf` 等脚本仍按旧自绘类的选择器等就绪（`.config-center-row`、
 * `.mcp-audit-row`…），元素永远等不到——门禁要么超时红、要么「0 行」假绿，
 * 而类名迁移本身没有任何提示。同一天还发现主题开关、sr-only、find-hit 底色
 * 三处同类失配。这类失效的共同点是：**脚本引用的自有类名在 src 里已不存在**。</p>
 *
 * <p>判据：scripts/*.mjs 里出现的 `.<自有前缀>-…` 类名（config-center / mcp- /
 * sources- / pipeline / infra- / connection- / platform-link / resource- /
 * console- / cc-），必须在 src 的 TSX/TS/CSS 文本中出现。antd 类与动态拼接的
 * 片段（`mcp-stage-` 尾连字符）不在检查范围。注释先经 stripComments 剔除，
 * 避免「解释性文字里的旧类名」误报；仅 allowlist 的个别文案键名例外。</p>
 */
const CLASS_PREFIX = /^(config-center|mcp-|sources-|pipeline|infra-|connection-|platform-link|resource-|console-|cc-)/;

/**
 * 不是选择器的命中，逐条写清原因（新增前先确认它真的不是选择器）。
 */
const NOT_A_SELECTOR = new Map<string, string>([
  ['console-base-url', '宿主配置键名（infrastructure.console-base-url）出现在 skip 文案里'],
]);

const walk = (url: URL): URL[] => readdirSync(url, { withFileTypes: true }).flatMap((entry) => (
  entry.isDirectory()
    ? walk(new URL(`${entry.name}/`, url))
    : [new URL(entry.name, url)]
));

const srcText = walk(new URL('../src/', import.meta.url))
  .map((file) => readFileSync(file, 'utf8'))
  .join('\n');

const staleClasses = (scriptSource: string, sources: string): string[] => {
  const code = stripComments(scriptSource);
  const stale = new Set<string>();
  for (const match of code.matchAll(/\.([a-zA-Z][\w-]*)/g)) {
    const token = match[1];
    if (!CLASS_PREFIX.test(token)) continue;
    if (token.endsWith('-')) continue;
    if (NOT_A_SELECTOR.has(token)) continue;
    if (!sources.includes(token)) stale.add(token);
  }
  return [...stale];
};

test('门禁脚本引用的自有类名必须仍存在于 src（防类名迁移后的静默失效）', () => {
  const scriptsDir = new URL('../scripts/', import.meta.url);
  const offenders: string[] = [];
  for (const name of readdirSync(scriptsDir).filter((file) => file.endsWith('.mjs'))) {
    const source = readFileSync(new URL(name, scriptsDir), 'utf8');
    for (const token of staleClasses(source, srcText)) {
      offenders.push(`${name}: .${token}`);
    }
  }
  assert.deepEqual(offenders, [], `以下脚本选择器在 src 中已不存在：\n${offenders.join('\n')}`);
});

test('守卫带牙：伪造一个不存在的类名必须被抓到（负向对照）', () => {
  const fakeScript = "document.querySelector('.config-center-vanished-row');\n";
  assert.deepEqual(staleClasses(fakeScript, srcText), ['config-center-vanished-row']);
});

test('守卫不误报：注释里的旧类名与 antd/动态类不参与判定', () => {
  const sample = [
    '// 旧选择器 .mcp-audit-row 已退役',
    "document.querySelector('.ant-table-row');",
    "const busy = '.mcp-stage-';",
    "document.querySelector('.infra-spine-theme .ant-switch');",
  ].join('\n');
  assert.deepEqual(staleClasses(sample, srcText), []);
});
