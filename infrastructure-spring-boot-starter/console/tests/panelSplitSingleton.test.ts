import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 分栏宽度（拖拽 + 键盘 + 持久化）单一实现契约（2026-12-02）。
 *
 * <p>接入治理页 6 处（rail/检查器/工具目录/总览/客户端/资源面）+ 配置中心 rail
 * 此前各写一份同构机关（clamped localStorage 初值 + 写回 effect + beginDragResize +
 * handleResizeKeydown）。收进 features/usePanelSplitWidth 一份；本测试盯住
 * 「不再长出第二份」与钩子本体的机制齐全。</p>
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

test('两页都用 usePanelSplitWidth，且不再本地写宽度机关', () => {
  for (const file of ['pages/McpAccessPage.tsx', 'pages/ConfigCenterPage.tsx', 'pages/SourcesPage.tsx']) {
    const source = read(file);
    assert.match(source, /import \{ usePanelSplitWidth \} from '\.\.\/features\/usePanelSplitWidth'/, `${file}：未 import 共享钩子`);
    assert.doesNotMatch(source, /const \[railWidth, setRailWidth\] = useState/, `${file}：还本地持有 railWidth state`);
    assert.doesNotMatch(source, /const \[contractWidth, setContractWidth\] = useState/, `${file}：还本地持有 contractWidth state`);
    assert.doesNotMatch(source, /const startRailResize = useCallback/, `${file}：还本地写拖拽回调`);
    assert.doesNotMatch(source, /beginDragResize\(event, \{/, `${file}：还直接调 beginDragResize`);
    assert.doesNotMatch(source, /localStorage\.setItem\('infra\.(mcp|config)\.\w+Width\.v1'/, `${file}：还本地写宽度持久化`);
  }
  const mcp = read('pages/McpAccessPage.tsx');
  const calls = mcp.match(/usePanelSplitWidth\(\{/g) ?? [];
  assert.equal(calls.length, 6, `接入治理页应有 6 处钩子调用，实际 ${calls.length}`);
});

test('钩子本体：钳制读回 + 持久化 + 拖拽 + 键盘四段齐全', () => {
  const hook = read('features/usePanelSplitWidth.ts');
  assert.match(hook, /Number\.isFinite\(raw\) && raw >= minWidth && raw <= maxWidth \? Math\.round\(raw\) : defaultWidth/, '缺钳制读回');
  assert.match(hook, /window\.localStorage\.setItem\(storageKey, String\(width\)\)/, '缺持久化写回');
  assert.match(hook, /beginDragResize\(event, \{/, '缺统一拖拽');
  assert.match(hook, /cursor: 'ew-resize'/, '拖拽缺分栏光标');
  assert.match(hook, /handleResizeKeydown\(event, \{/, '缺键盘调宽');
  assert.match(hook, /defaultWidth,/, '键盘缺 Home 复位');
  assert.match(hook, /leftDelta,/, '键盘缺方向传递');
  assert.match(hook, /}, \[storageKey, width\]\);/, '持久化 effect 依赖不全');
});
