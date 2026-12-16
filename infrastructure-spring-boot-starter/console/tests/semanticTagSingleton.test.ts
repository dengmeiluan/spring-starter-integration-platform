/*
 * 语义徽标单源契约（2026-12-02）：
 * SemanticTag 组件的注释就写着「className 只透传布局类，防宿主持有调色板类」，
 * 但资源目录「结构漂移」列曾直接 <Tag className="infra-semantic-tag infra-semantic-tag--warning">
 * 手拼调色板类（要可点，组件当时不透传交互属性）。现组件支持 role/tabIndex/onClick/
 * onKeyDown/ariaLabel 透传，宿主改用它；调色板类只允许在 SemanticTag.tsx 内拼装。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';

const read = (url: URL) => stripComments(readFileSync(url, 'utf8'));

const SRC = new URL('../src/', import.meta.url);
const files = readdirSync(SRC, { recursive: true })
  .map((p) => String(p).replace(/\\/g, '/'))
  .filter((p) => /\.(tsx?|jsx?)$/.test(p) && !p.endsWith('.d.ts'))
  .map((rel) => ({ rel, url: new URL(rel, SRC) }));

test('infra-semantic-tag 调色板类只在 SemanticTag.tsx 拼装', () => {
  const assemblers = files.filter(({ url }) => {
    const src = read(url);
    // 允许 CSS 选择器风格引用（样式文件不在本扫描内），源码里出现拼装即违规
    return /infra-semantic-tag--\$\{tone\}|infra-semantic-tag infra-semantic-tag--/.test(src);
  });
  assert.deepEqual(assemblers.map((f) => f.rel), ['components/SemanticTag.tsx'],
    `调色板类出现多源：${assemblers.map((f) => f.rel).join(', ')}`);
  const tag = read(new URL('../src/components/SemanticTag.tsx', import.meta.url));
  assert.match(tag, /infra-semantic-tag infra-semantic-tag--\$\{tone\}/);
  // 交互透传能力（结构漂移列可点进抽屉的前提）
  for (const prop of ['role', 'tabIndex', 'onClick', 'onKeyDown', 'ariaLabel']) {
    assert.ok(tag.includes(`${prop},`), `SemanticTag 缺交互透传 prop ${prop}`);
  }
});

test('资源目录「结构漂移」用 SemanticTag，不再手拼 antd Tag', () => {
  const src = read(new URL('../src/features/resource-locator/resourceColumns.tsx', import.meta.url));
  assert.match(src, /<SemanticTag\s+tone="warning"\s+className="infra-structure-tag-action"/, '结构漂移徽标未走 SemanticTag');
  assert.match(src, /ariaLabel="查看结构变体"/, '结构漂移徽标的读屏名丢了');
  assert.doesNotMatch(src, /infra-semantic-tag--warning/, '仍手拼调色板类');
});
