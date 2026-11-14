import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **深色模式横幅守卫**（2026-11-14）。
 *
 * <h3>为什么补这条</h3>
 * 实测深色模式下 `infra-slim-alert` 系列（连接页 5 处 Alert：离线条 / 来源横幅 /
 * 加载失败 / 快照横幅 / 来源健康详情）**仍是浅色底 + 深色字**，与整页深色画面割裂。
 *
 * 根因不是"忘了写样式"，而是**作用域错位**：`antd-dark-vars.css` 的暗色变量只作用于
 * `html[data-theme='dark'] [class*='css-var-']`，而这些 Alert 渲染在 ConfigProvider
 * 容器之外，拿不到翻转后的 `--ant-color-*-bg`。
 *
 * 这类问题**所有现存守卫都看不见**：源码里有暗色变量（断言通过）、有 Alert（断言通过）、
 * 构建通过——只有真的截一张深色图才看得出来。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>`infra-slim-alert` 必须有 `html[data-theme='dark']` 作用域的底色覆盖；</li>
 *   <li>覆盖值必须来自语义令牌或 color-mix 派生，**不得硬编码 hex**；</li>
 *   <li>warning / error / info 三种语气都要覆盖（少一种就会有一处漏白）。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const polish = readFileSync(join(CONSOLE, 'src', 'styles', 'polish.css'), 'utf8').replace(/\r\n/g, '\n');

test('深色下横幅必须有作用域覆盖（否则浅色底与整页割裂）', () => {
  assert.match(
    polish,
    /html\[data-theme='dark'\] \.infra-slim-alert/,
    'infra-slim-alert 缺少 html[data-theme=dark] 作用域的覆盖——深色下会保持浅色底',
  );
});

test('警告 / 错误 / 信息三种语气都要覆盖（少一种就有一处漏白）', () => {
  for (const tone of ['warning', 'error', 'info']) {
    assert.match(
      polish,
      new RegExp(`html\\[data-theme='dark'\\][^{]*ant-alert-${tone}`),
      `深色下缺少 ${tone} 语气的横幅底色覆盖`,
    );
  }
});

test('覆盖值来自令牌或 color-mix，不得硬编码颜色', () => {
  // 抽出所有深色横幅规则块
  const blocks = [...polish.matchAll(/html\[data-theme='dark'\][^{]*\.infra-slim-alert[^{]*\{([^}]*)\}/g)]
    .map((m) => m[1]);
  assert.ok(blocks.length > 0, '找不到深色横幅规则块');
  for (const block of blocks) {
    assert.doesNotMatch(
      block,
      /#[0-9a-fA-F]{3,8}\b|rgba?\(/,
      `深色横幅规则里出现硬编码颜色（应走 var(--qh-*) 或 color-mix）：${block.trim().slice(0, 80)}`,
    );
  }
});

test('深色横幅用到的每个 var() 都在 tokens.css 里声明过', () => {
  const tokens = readFileSync(join(CONSOLE, 'src', 'design', 'tokens.css'), 'utf8');
  const blocks = [...polish.matchAll(/html\[data-theme='dark'\][^{]*\.infra-slim-alert[^{]*\{([^}]*)\}/g)]
    .map((m) => m[1])
    .join('\n');
  const used = [...new Set([...blocks.matchAll(/var\((--[\w-]+)\)/g)].map((m) => m[1]))];
  assert.ok(used.length > 0, '深色横幅规则没有引用任何令牌');
  const missing = used.filter((name) => !tokens.includes(`${name}:`));
  assert.deepEqual(missing, [], `这些令牌没在 tokens.css 里声明（会静默回退成透明）：${missing.join(', ')}`);
});
