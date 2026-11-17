// visualQualityContracts：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

// ── 原 visualHierarchy.test.ts ────────────────────────────
{
/**
 * **视觉层次：判断依据必须比标签更重**（2026-11-15）。
 *
 * <h3>发现方式</h3>
 * 前几轮量了对比度、字号层级、间距、行宽——都合格。这轮量「视觉权重分层」，
 * 才看出一个层次倒置：
 *
 * ```
 * 表头：    12px / 600
 * 环境徽标：11px / 400   ← 用户首先要看的信息，比表头还轻
 * ```
 *
 * 「生产 / QA / UAT」是**「这个连接能不能动」的第一判断依据**，
 * 却在视觉上最弱。这不是对比度问题（徽标对比度达标 5.43:1），是**权重问题**。
 *
 * 修正：字重 400→600、高度 18→20px、生产态加描边。
 *
 * <h3>本守卫钉什么</h3>
 * 承载「判断」的徽标（环境、语义），其字重不得低于表头，
 * 否则同一屏里「说明性文字」比「判断依据」更醒目，读者会先看到标签再看结论。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const STYLES = join(HERE, '..', 'src', 'styles');
const polish = readFileSync(join(STYLES, 'polish.css'), 'utf8');

/** 取一个选择器块的内容。 */
function block(selector) {
  const re = new RegExp(`${selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\s*\\{([^}]*)\\}`);
  const m = re.exec(polish);
  assert.ok(m, `polish.css 里找不到 ${selector}`);
  return m[1];
}

test('环境徽标字重必须 ≥ 600（它是第一判断依据）', () => {
  const b = block('.infra-env-tag.ant-tag');
  assert.match(b, /font-weight:\s*(600|700)/, '环境徽标字重低于 600——会比表头还轻，层次倒置');
});

test('语义徽标字重必须 ≥ 600', () => {
  const b = block('.infra-semantic-tag.ant-tag');
  assert.match(b, /font-weight:\s*(600|700)/, '语义徽标字重低于 600');
});

test('徽标高度不得低于 20px（18px 在表格行里太薄）', () => {
  for (const sel of ['.infra-env-tag.ant-tag', '.infra-semantic-tag.ant-tag']) {
    const b = block(sel);
    const m = /line-height:\s*(\d+)px/.exec(b);
    assert.ok(m, `${sel} 没有显式 line-height`);
    assert.ok(
      Number(m[1]) >= 20,
      `${sel} 的 line-height 是 ${m[1]}px，低于 20px——徽标会显得「薄」，撑不起判断权重`,
    );
  }
});

test('生产态环境徽标靠底色与字重被看见，不靠描边', () => {
  const b = block('.infra-env-tag--production.ant-tag');
  // 2026-11-17 扁平语言 v2：原判据要求这一块里必须有 `box-shadow:`（用 inset 1px 环
  // 冒充描边）。审计把它列为「空心小签」反例：一屏里多个空环就是小签墙，而「注意」
  // 语义本来就能由**不透明琥珀底 + 字重 600** 表达。判据反向钉住：不许再出现环。
  assert.doesNotMatch(b, /box-shadow:/, '生产态又用阴影画描边（扁平语言 v2：小签不空心）');
  assert.match(b, /background:\s*var\(--qh-warning-bg\)/, '生产态丢了琥珀柔底——它与「测试」的唯一区分没了');
  assert.match(
    block('.infra-env-tag.ant-tag'),
    /font-weight:\s*600/,
    '环境徽标字重不是 600——「被看见」的第二个通道也没了',
  );
});

test('徽标字重不得低于表头字重（防回退成「标签比结论重」）', () => {
  // 表头字重从 connections.css / polish.css 里取（12px/600 是当前实现）
  const envWeight = Number(/font-weight:\s*(\d+)/.exec(block('.infra-env-tag.ant-tag'))[1]);
  // 表头基准 600（见 .ant-table-thead th 的 12px/600）
  assert.ok(
    envWeight >= 600,
    `环境徽标字重 ${envWeight} < 表头字重 600——判断依据被标签压过`,
  );
});
}

// ── 原 visualAuditSelfCheck.test.ts ────────────────────────────
{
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
}
