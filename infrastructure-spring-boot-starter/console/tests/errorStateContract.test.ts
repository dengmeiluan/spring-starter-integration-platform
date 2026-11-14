import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **错误态必须有「出了什么问题 + 怎么办」**（2026-11-15）。
 *
 * <h3>为什么单独为错误态写守卫</h3>
 * 前十几轮改的都是正常态的视觉（字阶、留白、对比度…），**错误态一直没人看**。
 * 而错误态恰恰是「质感」最容易崩的地方：接口一挂，用户看到的是空白还是
 * 一句能照着做的话，决定了他觉得这个产品靠不靠得住。
 *
 * 实测（`verify-error-state.mjs`，让所有 API 返回 500）：
 * 六页在接口全挂时都仍有可用界面，且都给出了可行动指引。
 *
 * <h3>本守卫钉三条</h3>
 * <ol>
 *   <li>六页都必须有失败态的显式呈现（不能白屏、不能永远卡在骨架屏）；</li>
 *   <li>失败态必须给「怎么办」（重试 / 重新加载 / 回门户）；</li>
 *   <li>**必须区分「会话失效」与「网络失败」**——两者的处置完全不同：
 *       前者要回门户重新登录，后者重试即可。混在一起会让用户反复重试一个
 *       永远不会成功的请求。（`ConfigCenterPage` 曾经就缺这条）</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const SRC = join(HERE, '..', 'src');

const PAGES = [
  ['连接中心', 'pages/ConnectionsPage.tsx'],
  ['资源中心', 'pages/ResourceLocatorPage.tsx'],
  ['平台链接', 'pages/PlatformLinksPage.tsx'],
  ['接入与规则', 'pages/SourcesPage.tsx'],
  ['服务配置', 'pages/ConfigCenterPage.tsx'],
  ['MCP 工具面', 'pages/McpToolsPage.tsx'],
];

test('六页都必须有失败态的显式呈现', () => {
  const missing = [];
  for (const [label, rel] of PAGES) {
    const file = join(SRC, rel);
    assert.ok(existsSync(file), `页面文件不存在：${rel}`);
    const src = readFileSync(file, 'utf8');
    // 至少要有一种失败态呈现：Result / Alert / Failed 状态 / 失败文案
    const hasFailureUi = /<Result|<Alert|ant-alert|Failed|failed|加载失败|请求失败|读取失败|未加载/.test(src);
    if (!hasFailureUi) missing.push(`${label}（${rel}）`);
  }
  assert.deepEqual(
    missing,
    [],
    '这些页面没有失败态呈现——接口挂了会白屏或永远卡骨架屏：\n' + missing.join('\n'),
  );
});

test('失败态必须给出「怎么办」', () => {
  const missing = [];
  for (const [label, rel] of PAGES) {
    const src = readFileSync(join(SRC, rel), 'utf8');
    const hasAction = /重试|重新加载|再试|重新读取|重新进入/.test(src);
    if (!hasAction) missing.push(label);
  }
  assert.deepEqual(
    missing,
    [],
    '这些页面的失败态没有重试入口——用户只能刷新整个页面：\n' + missing.join('\n'),
  );
});

test('必须区分「会话失效」与「网络失败」（处置完全不同）', () => {
  // 会话失效要回门户重新登录；网络失败重试即可。
  // 混在一起 = 用户反复重试一个永远不会成功的请求。
  //
  // ⚠ 判据演进（两版都不对，这是第三版）：
  //   v1 匹配 /SessionExpiredNotice|sessionExpired|会话已失效|重新进入/
  //      → 删掉横幅后仍因 import 语句而通过（守卫失效）。
  //   v2 要求 `<SessionExpiredNotice />` 出现在 JSX
  //      → 误报：McpToolsPage / SourcesPage 用的是**内联 Result**而不是共享组件，
  //        但那不是缺陷——它们同样明确说了「会话已失效，请回门户重新进入」。
  //   v3（本版）改为验证**行为契约**：会话失效时必须有明确的「回门户」指引。
  //      「用不用某个组件」是实现选择，「有没有说清怎么办」才是契约。
  const missing = [];
  for (const [label, rel] of PAGES) {
    const src = readFileSync(join(SRC, rel), 'utf8');
    // 两种合法实现：共享组件，或内联文案里明确指向「回门户 / 重新进入」
    const usesSharedComponent = /<SessionExpiredNotice[^>]*\/?>/.test(src);
    const hasInlineGuidance = /会话已失效[\s\S]{0,40}(回|重新进入)|回到门户|从门户/.test(src);
    if (!usesSharedComponent && !hasInlineGuidance) missing.push(`${label}（${rel}）`);
  }
  assert.deepEqual(
    missing,
    [],
    '这些页面没有给出「会话失效 → 回门户重新进入」的指引——'
      + '登录过期时用户会反复重试一个永不成功的请求：\n' + missing.join('\n'),
  );
});

test('错误态验证脚本存在且能构造真实失败', () => {
  const script = join(HERE, '..', 'scripts', 'verify-error-state.mjs');
  assert.ok(existsSync(script), '缺少 scripts/verify-error-state.mjs');
  const src = readFileSync(script, 'utf8');
  // 必须排在 demo 数据层之后接管 XHR（否则会被它的合成数据绕过）
  assert.match(
    src,
    /XMLHttpRequest/,
    '错误态脚本必须接管 XMLHttpRequest——axios 走这条，只换 fetch 无效',
  );
  assert.match(
    src,
    /DOMContentLoaded[\s\S]{0,200}setTimeout/,
    '错误态脚本必须排在 demo 数据层之后（DOMContentLoaded + setTimeout 0），否则被绕过',
  );
  assert.match(src, /status['"]?\s*[,:]\s*500|define\('status',\s*500\)/, '脚本没有真的返回 500');
});
