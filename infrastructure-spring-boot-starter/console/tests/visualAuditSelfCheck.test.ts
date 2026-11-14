import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **视觉质量审计脚本必须自证有效**（2026-11-15）。
 *
 * <h3>为什么需要这条守卫</h3>
 * 这一轮连续踩了**两次「假绿」**，都是审计脚本自己有问题：
 *
 * 1. **第一次**：用「导航后 `setAttribute('data-theme','dark')`」切换深色，
 *    跑了得到「深色 0 处不达标」——其实 React 后续渲染把属性改回了 light，
 *    量到的仍是亮色。**测的是亮色，结论却写成深色。**
 * 2. **第二次**：改成注入 localStorage 的 JSON 格式 → 属性仍是 light。
 *    真相在 `src/main.tsx`：主题存的是**纯字符串** `'dark'`，不是 zustand persist 的 JSON。
 *
 * 两次都是「脚本跑通了、输出 0、但不是想测的东西」。
 * 所以审计脚本必须内置**自证**：
 * <ul>
 *   <li>样本量断言（681 个文本节点，太少说明没扫到内容）；</li>
 *   <li>主题生效断言（属性必须是 dark，否则量的是亮色）；</li>
 *   <li>结论里必须报告样本量（让读的人能判断是否合理）。</li>
 * </ul>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const SCRIPT = join(CONSOLE, 'scripts', 'verify-visual-quality.mjs');

test('视觉审计脚本存在且可读', () => {
  assert.ok(existsSync(SCRIPT), '缺少 scripts/verify-visual-quality.mjs');
});

test('深色审计必须断言主题真的生效（否则量的是亮色）', () => {
  const src = readFileSync(SCRIPT, 'utf8');
  // 必须读取 data-theme / dataset.theme 并比对 'dark'
  assert.match(
    src,
    /data-theme.*!==\s*'dark'|dataset\.theme/,
    '深色审计没有校验主题属性——测到亮色却报告「深色达标」是假绿',
  );
  assert.match(
    src,
    /深色主题确实生效/,
    '缺少「深色主题确实生效」这条断言',
  );
});

test('主题注入必须用真实存储格式（纯字符串，不是 JSON）', () => {
  // ⚠ 先剥注释：脚本注释里**解释了**为什么不用 JSON 格式，
  // 不剥会把这段解释当成真代码误报（本仓 antdComponentTokens 守卫踩过同样的坑）。
  const src = readFileSync(SCRIPT, 'utf8')
    .split('\n')
    .filter((line) => !/^\s*(\/\/|\*|\/\*)/.test(line))
    .join('\n');
  const mainTsx = readFileSync(join(CONSOLE, 'src', 'main.tsx'), 'utf8');
  // 从 main.tsx 里取真实读取方式
  const usesPlainString = /localStorage\.getItem\('infra-console-theme'\)\s*===\s*'dark'/.test(mainTsx);
  assert.ok(usesPlainString, 'main.tsx 的主题存储格式变了——审计脚本的注入方式需要同步');
  assert.match(
    src,
    /localStorage\.setItem\('infra-console-theme',\s*'dark'\)/,
    '审计脚本注入的主题格式与 main.tsx 不一致——注入会静默失效',
  );
  // 反向：不得用 JSON 格式注入
  assert.doesNotMatch(
    src,
    /infra-console-theme',\s*JSON\.stringify\(\{\s*state:\s*\{mode:/,
    '用了 zustand persist 的 JSON 格式注入——但 main.tsx 读的是纯字符串，注入无效',
  );
});

test('每项审计都必须报告样本量（让人能判断是否合理）', () => {
  const src = readFileSync(SCRIPT, 'utf8');
  assert.match(src, /样本量/, '审计脚本没有报告样本量——无法判断「0 处」是真达标还是没扫到');
  // 样本量下限断言：脚本里写成 `<变量>Checked > 300` 的形式
  assert.match(src, /Checked\s*>\s*\d{3}/, '缺少样本量下限断言（太少说明脚本可能静默失败）');
});

test('窄视口审计必须排除表格内部溢出（那是允许的横滚）', () => {
  const src = readFileSync(SCRIPT, 'utf8');
  assert.match(
    src,
    /ant-table-content.*ant-table-body|closest\(['"]\.ant-table/,
    '窄视口审计没有排除表格容器——表格允许横滚，其内部超出不是布局崩坏',
  );
});
