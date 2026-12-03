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

test('服务配置的 Data ID 搜索框有 aria-label', () => {
  const source = readFileSync(CONFIG_PAGE, 'utf8');
  const lines = source.split(/\r?\n/);
  // 2026-11-19：按**语义**定位，不锁死旧文案——文案会随能力描述调整
  //（本轮由「按 Data ID 过滤」改为「搜索 Data ID（跨页检索，不含内容）」：
  // 实测该框是服务端跨页检索、且不匹配配置内容，旧文案会让用户以为能搜内容）。
  const index = lines.findIndex((line) => /placeholder="(搜索|按) Data ID/.test(line));
  assert.ok(index > 0, '找不到 Data ID 过滤框');
  // 2026-11-19：窗口放宽到 14 行——同一 Input 里加了说明注释后，aria-label 会被推远，
  // 原来 ±6 行会漏判成"没有可访问名"（守卫本身误报过一次）。
  const block = lines.slice(Math.max(0, index - 14), index + 4).join('\n');
  // 2026-12-03 收编 InlineSearch：可访问名改由组件 ariaLabel 属性落到输入框（DOM 仍是 aria-label）。
  assert.ok(block.includes('aria-label=') || block.includes('ariaLabel='), 'Data ID 过滤框只有占位符，没有可访问名');
});
