import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 配置中心两个抽屉的接线层契约锁（2026-11-19，兵蚁 P2#3）。
 *
 * 为什么读源码文本而不是渲染 DOM：两个抽屉都是 antd Drawer + React 组件树，
 * node:test 无浏览器环境，为「接线在不在」拉起整套 JSX 得不偿失。这里锁的是
 * 四处关键接线——分词器复用、摘要语义色、JSON 分流、值类型分色——任何一处
 * 被顺手改掉（换成内联判断/裸色值/删掉传参），下一个人就要重新排障。
 * 一律先 stripComments：本仓注释文化会把同样的字面量写进解释文字，不去注释就是假绿。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const contentDrawer = read('../src/features/config-center/ConfigContentDrawer.tsx');
const diffDrawer = read('../src/features/config-center/ConfigDiffDrawer.tsx');
const tokenizer = read('../src/features/config-center/configLineTokenize.ts');
const contentCss = read('../src/styles/config-center.css');

test('契约①：diff 单元格走 classifyConfigLine，并保留 cc-key/cc-val 语义类名', () => {
  assert.match(diffDrawer, /classifyConfigLine\(/, 'diff 抽屉必须复用同一分词器，不得另写行判断');
  assert.match(diffDrawer, /cc-key/, '键段类名是探针/测试的 querySelector 锚点，不能丢');
  assert.match(diffDrawer, /cc-val/, '值段类名同上，不能丢');
});

test('契约②：差异摘要语义色三令牌齐备（+success/−error/~warning）', () => {
  for (const token of ['--qh-success', '--qh-error', '--qh-warning']) {
    assert.ok(diffDrawer.includes(token), `摘要缺少语义令牌 ${token}——增/删/改又回到共用一个灰字`);
  }
});

test('契约③：JSON 分流接线——原文抽屉调 jsonLineTokens 且 format 真正传参', () => {
  assert.match(contentDrawer, /jsonLineTokens\(/, 'JSON 四态分词没接线');
  // 2026-11-20 W19：content.format → displayed.format（历史版优先展示，
  // 非历史态 displayed 与 content 同引用，format 参与分流的语义不变）
  assert.match(contentDrawer, /displayed\.format/, 'format 没有参与分流——json 会被当普通行渲染');
});

test('契约④：值类型分色三态——布尔/数字走代码令牌，两抽屉同款', () => {
  for (const [name, source] of [['原文抽屉', contentDrawer], ['diff 抽屉', diffDrawer]] as const) {
    assert.ok(source.includes('var(--infra-code-type)'), `${name}布尔值缺 var(--infra-code-type)`);
    assert.ok(source.includes('var(--infra-code-string)'), `${name}数字值缺 var(--infra-code-string)`);
    assert.match(source, /configValueKind\(/, `${name}必须走类型判定纯函数，不得内联正则`);
  }
  assert.match(tokenizer, /export function configValueKind/, '类型判定纯函数 configValueKind 必须存在于分词器');
});

test('契约⑤（防回归）：超长值折叠阈值仍是 200 字符且被真实引用', () => {
  assert.match(
    contentDrawer,
    /VALUE_COLLAPSE_CHARS = 200/,
    '折叠阈值被改动——实测单行 1861 字符的配置会重新撑爆抽屉',
  );
  const uses = (contentDrawer.match(/VALUE_COLLAPSE_CHARS/g) ?? []).length;
  assert.ok(uses >= 2, '阈值常量没有被真正引用（折叠逻辑可能被删）');
});

test('契约⑥（2026-11-19 弱化档，对标 ES .sg-def #7）：脱敏全星值只降透明度，不加新徽标', () => {
  // 判定必须按值的形态（全星串），不得只看整份 content.masked——那是「本份有脱敏」，
  // 逐行谁是占位仍要看值本身
  assert.match(contentDrawer, /isMaskedValue = \/\^\\\*\+\$\/\.test\(valueText\)/, '缺全星形态判定 isMaskedValue');
  assert.match(contentDrawer, /cc-val\$\{isMaskedValue \? ' is-masked' : ''\}/, 'is-masked 类没挂到值段上');
  // 克制口径：只降透明度（不加徽标/不改色——顶部已有「生产凭据已脱敏」Alert 常驻）
  const rule = /\.cc-val\.is-masked\s*\{[^}]*\}/.exec(contentCss)?.[0] ?? '';
  assert.match(rule, /opacity:\s*\.55/, 'is-masked 弱化规则缺 opacity:.55');
  assert.doesNotMatch(rule, /background|border/, '弱化档越界加了底色/边框——那是徽标语言，超出「只降权」口径');
});

/*
 * 契约⑦（2026-11-21 R149-FE）：忽略空白/注释开关。排障时注释漂移会淹没真实键值差异，
 * 两个口径开关把对应差异从结果里剔除。锁三件事：开关存在（常驻工具行——「忽略注释」
 * 可把「有差异」翻成「一致」，开关若只住在 diff-head 里会随一致视图一起消失，关不掉）、
 * 查询参数名逐字（ignoreWhitespace/ignoreComments，与后端同契约）、会话态默认关。
 */
test('契约⑦（R149-FE）：忽略空白/注释开关存在、参数名逐字接线、会话态默认关', () => {
  assert.match(diffDrawer, /忽略空白/, '缺「忽略空白」开关');
  assert.match(diffDrawer, /忽略注释/, '缺「忽略注释」开关');
  // 语义 tooltip 逐字：什么被忽略必须说清，不是悬而未决的「智能忽略」
  assert.match(diffDrawer, /忽略行首行尾空白差异/, '「忽略空白」缺语义 tooltip');
  assert.match(diffDrawer, /# 或 \/\/ 起头的注释行变更不计入差异/, '「忽略注释」缺语义 tooltip');
  // 参数接线逐字：REST GET /api/infrastructure/config-center/diff + ignoreWhitespace/ignoreComments=true
  assert.match(diffDrawer, /'\/infrastructure\/config-center\/diff'/, '忽略口径请求没有打 config-center/diff 端点');
  assert.match(diffDrawer, /ignoreWhitespace: true/, '查询参数名必须逐字 ignoreWhitespace=true');
  assert.match(diffDrawer, /ignoreComments: true/, '查询参数名必须逐字 ignoreComments=true');
  // 会话态默认关（useState(false)，不持久化）；开时摘要/+N−N 基于重发结果重算
  assert.match(diffDrawer, /const \[ignoreWhitespace, setIgnoreWhitespace\] = useState\(false\)/, '「忽略空白」必须会话态默认关');
  assert.match(diffDrawer, /const \[ignoreComments, setIgnoreComments\] = useState\(false\)/, '「忽略注释」必须会话态默认关');
  assert.match(diffDrawer, /const effectiveDiff = ignoreActive \? \(overrideDiff \?\? diff\) : diff;/,
    '摘要/+N−N 没有基于生效口径（重发结果）重算');
  // 重发必须随开关自动触发（useEffect 依赖两个开关），失败回落原口径并明示（不许冒充一致）
  assert.match(diffDrawer, /\}, \[ignoreActive, ignoreWhitespace, ignoreComments, diff\]\);/, '重发没有挂在开关变化上');
  assert.match(diffDrawer, /按忽略口径重新对比失败/, '忽略口径请求失败没有显式提示');
});
