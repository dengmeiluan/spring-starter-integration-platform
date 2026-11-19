import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * **全局搜索框必须有可访问名**。
 *
 * <p>2026-11-19 用无障碍树普查六个页面，发现连接中心 / 资源中心 / 平台链接 / 服务配置
 * 各有一个搜索框在无障碍树里**没有名字**（读屏只念「编辑框，空白」）。前三处是同一个
 * `SearchBox` 组件，它只有 `placeholder` 没有 `ariaLabel`；第四处是手写的 `<Input>`。
 *
 * <p>占位符不是标签：一旦输入内容它就消失了，读屏用户回头再看就失去了这框是干什么的线索。
 * 所以组件层兜底（`ariaLabel ?? placeholder`）+ 调用点可覆盖，是比「每个调用点自己记得加」
 * 更稳的做法。
 */

const COMPONENT = new URL('../src/components/SearchBox.tsx', import.meta.url);
const CONFIG_PAGE = new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url);

test('SearchBox 的 Input 一定带 aria-label（不传时退回 placeholder）', () => {
  const source = readFileSync(COMPONENT, 'utf8');
  assert.match(
    source,
    /aria-label=\{ariaLabel \?\? placeholder/,
    'SearchBox 没有给内层 Input 设 aria-label（读屏拿不到名字）',
  );
  assert.match(source, /ariaLabel\?: string;/, 'SearchBox 没有暴露 ariaLabel 参数供调用点精确命名');
});

test('服务配置的 Data ID 过滤框有 aria-label', () => {
  const source = readFileSync(CONFIG_PAGE, 'utf8');
  const lines = source.split(/\r?\n/);
  const index = lines.findIndex((line) => line.includes('placeholder="按 Data ID 过滤"'));
  assert.ok(index > 0, '找不到 Data ID 过滤框');
  const block = lines.slice(Math.max(0, index - 6), index + 6).join('\n');
  assert.ok(block.includes('aria-label='), 'Data ID 过滤框只有占位符，没有可访问名');
});
