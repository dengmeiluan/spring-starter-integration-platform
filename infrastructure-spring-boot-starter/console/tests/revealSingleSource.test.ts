import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 「显示更多 / 显示全部 / 收起」出口单源守卫（2026-12-03）。
 *
 * <p>ShowMoreRow 自 2026-11-27 起就是这类出口的唯一组件，但 MCP 页 8 处
 * （工具组/动作/资源/提示词/客户端/白名单/密钥/callsMini）仍是手写 `<button class="mcp-link-button">`，
 * 资源页两处是 antd `<Button type="link">`，连接页验证历史是 `<Button type="text">`——
 * 同一件事三种形态：主色链接 / 深色链接钮 / 灰色文字钮，字阶、悬停、禁用语义全不同。</p>
 *
 * <p>判据：产品代码里除 ShowMoreRow 自身外，任何 `<button>` / `<Button>` 元素体内
 * 不得出现下列文案——那意味着又手写了一个展开出口：
 * 「显示更多（还有」「显示全部 ${」「收起（只列前」「展开（不限高）」。</p>
 */
const here = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(here, '../src');

const REVEAL_PHRASE = /(显示更多（还有|显示全部 \$\{|收起（只列前|展开（不限高）)/;
const BUTTON_ELEMENT = /<(button|Button)\b[\s\S]{0,600}?<\/(?:button|Button)>/g;

const listSources = (): string[] => fs.readdirSync(SRC, { recursive: true })
  .map((p) => String(p).replace(/\\/g, '/'))
  .filter((p) => p.endsWith('.tsx'));

/** 手写出口：button 元素体内出现展开文案（显示更多/显示全部/收起前 N/展开不限高）。 */
const handwrittenExits = (source: string): string[] => {
  const found: string[] = [];
  for (const match of source.matchAll(BUTTON_ELEMENT)) {
    if (REVEAL_PHRASE.test(match[0])) {
      found.push(match[0].replace(/\s+/g, ' ').slice(0, 120));
    }
  }
  return found;
};

test('「显示更多/显示全部/收起」出口只允许 ShowMoreRow', () => {
  const offenders: string[] = [];
  for (const rel of listSources()) {
    if (rel === 'components/console/ShowMoreRow.tsx') continue;
    const src = stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));
    for (const block of handwrittenExits(src)) {
      offenders.push(`${rel} :: ${block}`);
    }
  }
  assert.deepEqual(offenders, [], `手写展开出口回潮（改用 components/console/ShowMoreRow，两态加 ariaExpanded）：\n${offenders.join('\n')}`);
});

test('ShowMoreRow 支持展开态语义（两态出口不是绕道理由）', () => {
  const src = fs.readFileSync(path.join(SRC, 'components/console/ShowMoreRow.tsx'), 'utf8');
  assert.match(src, /ariaExpanded\?: boolean;/, '缺 ariaExpanded 参数');
  assert.match(src, /aria-expanded=\{ariaExpanded\}/, 'aria-expanded 没有落到按钮上');
});

test('守卫带牙：手写 <button> 展开出口必须被抓到（负向对照）', () => {
  const legacy = '<button type="button" className="mcp-link-button" onClick={go}>显示更多（还有 3 组）</button>';
  assert.equal(handwrittenExits(legacy).length, 1);
});
