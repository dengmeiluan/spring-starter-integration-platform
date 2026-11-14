import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

/**
 * 设计评审取证器的机械守卫（2026-11-13）。
 *
 * 「设计怎么验收」不能只靠人眼：取证脚本一旦退化（少拍一个视口、不判横滚、
 * 产物落进仓），下一个人就失去了复查的锚点。这里钉住取证的三条底线。
 */

const script = readFileSync(
  new URL('../scripts/capture-design-review.mjs', import.meta.url), 'utf8',
).replace(/\r\n/g, '\n');
const pkg = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8'));
const gitignore = readFileSync(new URL('../../../.gitignore', import.meta.url), 'utf8');

test('取证脚本登记为 npm script，且零依赖（只用 node: 内置模块）', () => {
  assert.equal(pkg.scripts['design-review'], 'node scripts/capture-design-review.mjs');
  const imports = [...script.matchAll(/^import .* from '([^']+)';$/gm)].map((m) => m[1]);
  assert.ok(imports.length >= 2);
  for (const specifier of imports) {
    assert.ok(
      specifier.startsWith('node:') || specifier.startsWith('.'),
      `取证脚本引入了第三方依赖 ${specifier}——它必须能在无 npm install 的环境里跑`,
    );
  }
});

test('取证覆盖：每个已登记页面 × 三档视口 × 双主题，缺一档就失去对比基线', () => {
  // 逐面点名，而不是数「四面」：新页上线时漏登记是常事，而漏一面 = 那一面没有任何视觉证据。
  // 2026-11-13：service 配置中心与 MCP 工具面各自补进来后，面积从四面 → 六面。
  for (const route of [
    "'#/connections'",
    "'#/resource-locator'",
    "'#/platform-links'",
    "'#/sources'",
    "'#/config-center'",
    "'#/mcp'",
  ]) {
    assert.ok(script.includes(route), `取证器漏了路由 ${route}——那一面就没有任何视觉证据`);
  }
  assert.match(script, /\[\[1440, 900\], \[1024, 768\], \[390, 844\]\]/, '三档视口被改动了');
  assert.match(script, /\['light', 'dark'\]/);
});

test('取证判据：横向溢出即失败；几何写进 manifest（读数带/行高/读数行数）', () => {
  assert.match(script, /horizontalOverflow/);
  assert.match(script, /docWidth > metrics\.winWidth/);
  assert.match(script, /process\.exit\(1\)/, '溢出时必须以非零码退出（否则 CI 不拦）');
  for (const metric of ['bandHeight', 'rowHeight', 'readoutRows']) {
    assert.ok(script.includes(metric), `manifest 缺 ${metric}——几何断言断了一条`);
  }
  assert.match(script, /manifest\.json/);
});

test('产物不入库：.design-review/ 在仓根 .gitignore 里', () => {
  assert.match(gitignore, /^\.design-review\/$/m);
  assert.match(script, /OUT_DIR/);
});

test('联系表：24 格全覆盖 + 索引含几何断言 + 缺 Pillow 不阻断', () => {
  const sheet = readFileSync(
    new URL('../scripts/build-design-review-sheet.mjs', import.meta.url), 'utf8',
  ).replace(/\r\n/g, '\n');
  assert.equal(pkg.scripts['design-review:sheet'], 'node scripts/build-design-review-sheet.mjs');
  // 四面 × 三档 × 亮暗 = 24（与取证器同一矩阵；少一档联系表就缺证据）
  assert.match(sheet, /\[1440, 1024, 390\]/);
  assert.match(sheet, /\['light', 'dark'\]/);
  assert.match(sheet, /review-index\.md/);
  assert.match(sheet, /band \$\{entry\.bandHeight/);
  // 合成器缺失时必须降级（只出 spec/索引），不能把评审流程整条打断
  assert.match(sheet, /未找到 Pillow\/python/);
  assert.match(sheet, /contact-sheet\.spec\.json/);
});
