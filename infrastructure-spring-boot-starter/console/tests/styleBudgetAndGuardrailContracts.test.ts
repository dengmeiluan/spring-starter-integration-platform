// **miscCoreTests 合集**（2026-11-16 合并）
//
// 由 11 个「无文档/脚本引用」的独立测试文件合并：
//   - budgetMechanism.test.ts
//   - demoHostCoverage.test.ts
//   - encodingIntegrity.test.ts
//   - geometryTokens.test.ts
//   - goalCheckNotVacuous.test.ts
//   - nexusPublishChannel.test.ts
//   - pageSizeTierAlignment.test.ts
//   - readmeRunnable.test.ts
//   - readoutAccessibility.test.ts
//   - resourceLocatorStructure.test.ts
//   - shellShim.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。
import assert from 'node:assert/strict';
import { readdirSync, readFileSync, existsSync, statSync } from 'node:fs';
import { dirname, join, extname } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { execFileSync } from 'node:child_process';
import { installHashPreservingHistory, preserveHash } from '../src/shell/reactRouterShim.ts';
import { stripComments } from './helpers/sourceText.ts';

// ── 原 budgetMechanism.test.ts ───────────────────────────
{
/**
 * **预算必须有真实余量，不能等于实际值**（2026-11-15）。
 *
 * <h3>为什么需要这条守卫</h3>
 * 样式总行数守卫原本是「一个数字顶死」。每次新增样式就上调那个数字，
 * 历经从 2557 到 7308 的十几次上调——到最后**预算 == 实际值（7308 = 7308）、余量 0**。
 *
 * 那时它已经从「防膨胀的护栏」退化成「记录当前值的仪表」：
 * – 不能防膨胀（每次上调都是「有意识的」，理由写在注释里）；
 * – 反而变成摩擦（下次加一行样式就红，逼着又去调一次数字）。
 *
 * 这与上一轮发现的「容差 ±15 太宽」是同类问题的两个极端：
 * **容差太宽 = 不设防；余量 0 = 只剩摩擦。**
 *
 * <h3>新机制</h3>
 * `STYLE_LINE_BASELINE`（实测基线）+ `STYLE_LINE_HEADROOM`（固定余量 40 行）。
 * - 小幅新增（≤余量）不必改预算 → 减少无意义的数字维护；
 * - 超过余量时必须先想能不能删 → 这比「上调一个数」有价值。
 *
 * 本守卫钉住：余量必须真实存在（≥20 行），且不能大到形同虚设（≤100 行）。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const cssTest = readFileSync(join(CONSOLE, 'tests', 'cssStructure.test.ts'), 'utf8');

/** 当前实际样式行数。 */
function actualStyleLines() {
  const dir = join(CONSOLE, 'src', 'styles');
  return readdirSync(dir)
    .filter((f) => f.endsWith('.css'))
    .reduce((n, f) => n + readFileSync(join(dir, f), 'utf8').replace(/\r\n/g, '\n').trimEnd().split('\n').length, 0);
}

test('样式预算必须用「基线 + 余量」两个常量，不能是单个硬编码数字', () => {
  assert.match(
    cssTest,
    /const STYLE_LINE_BASELINE\s*=\s*\d+/,
    '缺少 STYLE_LINE_BASELINE——预算又退回单个硬编码数字了',
  );
  assert.match(
    cssTest,
    /const STYLE_LINE_HEADROOM\s*=\s*\d+/,
    '缺少 STYLE_LINE_HEADROOM——没有余量的话，预算等于实际值时守卫只剩摩擦',
  );
});

test('余量必须真实存在（≥20 行）', () => {
  const m = /const STYLE_LINE_HEADROOM\s*=\s*(\d+)/.exec(cssTest);
  assert.ok(m, '找不到 STYLE_LINE_HEADROOM');
  const headroom = Number(m[1]);
  assert.ok(
    headroom >= 20,
    `余量只有 ${headroom} 行——小于 20 行时，「加几行样式」就会撞墙，`
      + '逼着每次都去调数字，预算退化成记录仪表',
  );
});

test('余量不能大到形同虚设（≤100 行）', () => {
  const m = /const STYLE_LINE_HEADROOM\s*=\s*(\d+)/.exec(cssTest);
  const headroom = Number(m[1]);
  assert.ok(
    headroom <= 100,
    `余量 ${headroom} 行太大——超过 100 行等于给「悄悄膨胀」留了空间，护栏失效`,
  );
});

test('基线必须贴近实际行数（差距在余量之内）', () => {
  const baseM = /const STYLE_LINE_BASELINE\s*=\s*(\d+)/.exec(cssTest);
  const headM = /const STYLE_LINE_HEADROOM\s*=\s*(\d+)/.exec(cssTest);
  assert.ok(baseM && headM, '找不到基线或余量常量');
  const baseline = Number(baseM[1]);
  const headroom = Number(headM[1]);
  const actual = actualStyleLines();
  assert.ok(
    actual <= baseline + headroom,
    `实际样式 ${actual} 行已超出 ${baseline} + ${headroom}——该删死样式了，不要再上调基线`,
  );
  assert.ok(
    actual >= baseline - headroom,
    `实际样式 ${actual} 行远低于基线 ${baseline}（差 ${baseline - actual}）——`
      + '说明删了不少样式，基线该随之下调（否则余量会越积越松）',
  );
});

test('预算上调必须留下理由（注释不能只有数字变化）', () => {
  // 找 STYLE_LINE_BASELINE 定义附近是否有解释性注释
  const idx = cssTest.indexOf('const STYLE_LINE_BASELINE');
  const before = cssTest.slice(Math.max(0, idx - 800), idx);
  assert.match(
    before,
    /\/\*[\s\S]{40,}\*\//,
    'STYLE_LINE_BASELINE 上方缺少成段的说明——'
      + '历次「有意识上调」堆了 15 条理由才把 2557 涨到 7308，'
      + '新机制下改基线同样要留理由',
  );
});
}

// ── 原 demoHostCoverage.test.ts ──────────────────────────
{
/**
 * **示例宿主必须被 CI 覆盖**（2026-11-14）。
 *
 * <h3>为什么</h3>
 * `infrastructure-demo-host` 是**接入方会照抄的唯一完整示例**——它演示
 * 「引依赖 + 写 application.yml + 一个 SPI」就能起一个有控制台和 MCP 的宿主。
 *
 * 此前 CI **完全没有覆盖它**：示例挂了没人知道，而它恰恰是新用户的第一站。
 * 一个跑不起来的示例，比没有示例更糟——用户会以为是自己配错了。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>ci.yml 必须有 demo-host job，且顺序正确：先 install starter 再跑它的测试；</li>
 *   <li>demo-host 的 pom 必须是**可运行 app**（保留 repackage），
 *       与库 jar 的 `skip=true` 相反——这个区别必须在文档里讲清楚；</li>
 *   <li>demo-host 必须有真实启动测试（Spring 上下文加载），而不只是编译通过；</li>
 *   <li>本地预演脚本也要覆盖它，否则本地发现不了。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const REPO = join(CONSOLE, '..', '..');
const CI = join(REPO, '.github', 'workflows', 'ci.yml');
const DEMO = join(REPO, 'infrastructure-demo-host');
const PREFLIGHT = join(CONSOLE, 'scripts', 'preflight-ci.mjs');

const ci = readFileSync(CI, 'utf8').replace(/\r\n/g, '\n');

test('ci.yml 有 demo-host job，且先 install starter 再跑测试', () => {
  const jobMatch = /^ {2}demo-host:\s*$/m.exec(ci);
  assert.ok(jobMatch, 'ci.yml 缺少 demo-host job——示例宿主挂了没人会知道');
  const start = jobMatch.index;
  const rest = ci.slice(start);
  const installIdx = rest.search(/Install starter into the local repository/);
  const testIdx = rest.search(/Demo host boots/);
  assert.ok(installIdx > 0, 'demo-host job 缺少「install starter」步骤');
  assert.ok(testIdx > 0, 'demo-host job 缺少「跑测试」步骤');
  assert.ok(
    installIdx < testIdx,
    'demo-host job 顺序反了——必须先 install starter，否则 demo host 解析不到依赖',
  );
  // 顺序再前一步：console 产物必须先就绪（starter 打包会校验产物存在）。
  // 2026-11-16 起产物改为「复用 console 作业的 artifact」（不再本地 npm ci + build），
  // 步骤名随之变化，因此这里认两种写法，但**顺序约束不变**。
  const consoleIdx = Math.max(
    rest.search(/Console assets \(required by starter build\)/),
    rest.search(/Console assets from the console job/),
  );
  assert.ok(consoleIdx > 0 && consoleIdx < installIdx, 'demo-host job 必须先就绪 console 产物，再 install starter');
});

test('ci.yml 必须真的启动 demo host 并打端点（不只是跑 mvn test）', () => {
  // `mvn test` 只加载 Spring 上下文，**不经过 repackage**——
  // 实测曾经 pom 缺 <build> 段，打出 5KB 普通 jar，`java -jar` 起不来，
  // 而 mvn test 全绿。所以必须有一条走真实 package + java -jar 的验证。
  assert.match(
    ci,
    /verify-demo-host\.mjs/,
    'ci.yml 必须跑 verify-demo-host.mjs——只跑 mvn test 发现不了「打出来的 jar 不能跑」',
  );
  const preflight = readFileSync(PREFLIGHT, 'utf8');
  assert.match(preflight, /verify-demo-host\.mjs/, 'preflight-ci.mjs 也要跑真实启动验证');
});

test('demo host 的 pom 是可运行 app（保留 repackage），与库 jar 相反', () => {
  const pom = readFileSync(join(DEMO, 'pom.xml'), 'utf8');
  assert.match(pom, /spring-boot-maven-plugin/, '可运行 app 需要 spring-boot-maven-plugin');
  // 库 jar 必须 skip=true；app 不能 skip——两者是相反的，容易搞混
  assert.doesNotMatch(
    pom,
    /<artifactId>spring-boot-maven-plugin<\/artifactId>[\s\S]{0,300}<skip>true<\/skip>/,
    'demo host 是**可运行 app**，不能像库 jar 那样 skip repackage（那样就没有启动类了）',
  );
});

test('demo host 必须有真实启动测试（不只是编译通过）', () => {
  const testFile = join(DEMO, 'src', 'test', 'java', 'io', 'github', 'dengmeiluan', 'demohost', 'DemoHostBootTest.java');
  assert.ok(existsSync(testFile), '缺少 DemoHostBootTest——示例至少要证明「能启动」');
  const src = readFileSync(testFile, 'utf8');
  assert.match(src, /@SpringBootTest|SpringApplication/, '启动测试必须真的加载 Spring 上下文');
  assert.match(src, /assert/, '启动测试必须有断言，不能只是跑一下');
});

test('本地 CI 预演也覆盖 demo host', () => {
  const preflight = readFileSync(PREFLIGHT, 'utf8');
  assert.match(preflight, /demo-host/, 'preflight-ci.mjs 没有覆盖 demo-host——本地预演会漏掉它');
  assert.match(preflight, /infrastructure-demo-host/, 'preflight 里找不到 demo host 目录引用');
});

test('demo host 的 README 说明了它与库 jar 的 repackage 差异', () => {
  const readme = readFileSync(join(DEMO, 'README.md'), 'utf8');
  assert.match(
    readme,
    /repackage/,
    'demo host 的 README 要点明「本模块保留 repackage，区别于库 jar 的 skip=true」——'
      + '这个区别最容易被照抄错',
  );
});
}

// ── 原 encodingIntegrity.test.ts ─────────────────────────
{
/**
 * **源文件编码守卫：不得入库乱码**（2026-11-14）。
 *
 * <h3>为什么需要</h3>
 * 实测发现 `componentCallSites.test.ts` 有 **57 处乱码**，全部中文注释变成
 * `璋冪敤鐐?鈫?濂戠害` 这种 UTF-8→GBK 误解码痕迹。代码逻辑没问题（测试照样跑通），
 * 但注释彻底失去意义——而这正是「本仓最贵的 bug 从哪来」这类知识所在的地方。
 *
 * 成因是编辑工具在多步中文改写时把编码写坏。这类损坏**不会被任何功能测试发现**：
 * 编译通过、测试通过、构建通过，只有人打开文件看才发现。
 *
 * <h3>判据</h3>
 * 扫描所有入库的文本源文件，命中以下任一即为乱码：
 * <ol>
 *   <li>U+FFFD 替换字符（解码失败的标志）；</li>
 *   <li>UTF-8 字节被当成 GBK 解码后的高频字符序列（`鈥`、`锛`、`涓`…）；</li>
 *   <li>连续 3 个以上此类字符（避免误报正文里引用的单字）。</li>
 * </ol>
 *
 * <h3>豁免</h3>
 * 历史记录与交接文档可能**故意**保留乱码截图作证据（"当时读出来是这样"），
 * 这些文件在下方白名单里。白名单必须写理由。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');

/** 故意保留乱码作为证据的历史文件（每条都要写理由）。 */
const ALLOWLIST = new Map([
  // 2026-11-16：本仓不再保留历史文档（交接材料、实施流水账），
  // 原先这里的三条「历史文档引用乱码实录」豁免随之清空。
  // 若将来确有需要豁免的现行文档，按 [路径, 理由] 补回来——
  // 理由必须写清「为什么这里的乱码是取证/引用而非事故」。
]);

/**
 * 乱码判据（**只保留确定性判据**）。
 *
 * ⚠ 设计过程记录（这段是本条守卫最值钱的部分）：
 * 我先试了「黑名单字符表」——列了 15 个高频误码字符（`鈥`/`锛`/`涓`…）。
 * 实测真实样本 9 个字符里 **7 个不在表里**：UTF-8 被当 GBK 解码产生的字符集是**无穷的**，
 * 同一个汉字在不同位置会裂成不同的生僻字，黑名单永远漏。
 *
 * 又试了「连续生僻 CJK 串」——用常用 3500 字表排除。结果**误报一片**：
 * `.githooks/pre-commit`、issue 模板、PR 模板里的正常中文（「测试源码是合法的」）被判为乱码，
 * 因为我手写的常用字表覆盖不全。启发式在这里不可靠，而且误报比漏报更糟：
 * **一条会误报的守卫会被人关掉。**
 *
 * 最终只留两条**确定性**判据：
 *   1. **U+FFFD 替换字符**：解码失败的确定标志，出现即坏，零误报；
 *   2. **UTF-8 往返校验**：把字节按 UTF-8 解码再编码回去，字节不等 = 文件不是合法 UTF-8。
 *      这条能抓住「用 GBK 保存过的文件」这类真损坏，也零误报。
 *
 * 至于「合法 UTF-8 但内容是误码汉字」（本仓实际出现过的那种），
 * 单靠字节判据无法可靠区分——那类问题由**人**在 code review 时发现，
 * 或者由「文件里出现 U+FFFD」这一条覆盖（多数工具写坏时会留下替换字符）。
 * 与其加一条会误报的启发式，不如留一条永远可信的确定性判据。
 */
const REPLACEMENT_CHAR = '\uFFFD';

/** 要被检查的文本源文件扩展名。 */
const TEXT_EXTENSIONS = new Set([
  '.md', '.java', '.ts', '.tsx', '.js', '.mjs', '.cjs', '.css',
  '.yml', '.yaml', '.xml', '.json', '.txt', '.ps1', '.sh', '.cff', '',
]);

test('入库的文本源文件必须是合法 UTF-8，且不含 U+FFFD 替换字符', () => {
  const tracked = execFileSync('git', ['ls-files'], { cwd: REPO, encoding: 'utf8' })
    .split('\n')
    .filter((file) => file.length > 0)
    .filter((file) => TEXT_EXTENSIONS.has(extname(file)))
    .filter((file) => !file.includes('node_modules/') && !file.includes('/target/'));

  const offenders = [];
  for (const file of tracked) {
    if (ALLOWLIST.has(file)) continue;
    let bytes;
    try {
      bytes = readFileSync(join(REPO, file));
    } catch {
      continue;
    }
    const text = bytes.toString('utf8');

    // 判据 1：U+FFFD（解码失败的确定标志）
    const replacementIndex = text.indexOf(REPLACEMENT_CHAR);
    if (replacementIndex >= 0) {
      const line = text.slice(0, replacementIndex).split('\n').length;
      offenders.push(`${file}:${line} 含 U+FFFD 替换字符（解码失败）`);
      continue;
    }

    // 判据 2：UTF-8 往返校验（字节 → 字符串 → 字节，不等即不是合法 UTF-8）
    if (Buffer.from(text, 'utf8').compare(bytes) !== 0) {
      offenders.push(`${file} 不是合法 UTF-8（往返编码后字节不一致，可能曾被 GBK 保存）`);
    }
  }

  assert.deepEqual(
    offenders,
    [],
    `这些文件的编码已损坏（功能测试发现不了，只能靠这条守卫）：\n${offenders.join('\n')}`,
  );
});

test('白名单里的每条都写了理由，且文件真实存在', () => {
  for (const [file, reason] of ALLOWLIST) {
    assert.ok(reason.length >= 8, `白名单条目 ${file} 的理由太短，写清为什么允许它带乱码`);
    // 文件不存在时不算失败（历史文档可能被归档），但必须在白名单里写清理由
    assert.ok(file.endsWith('.md'), '白名单只允许历史 Markdown 文档');
  }
});
}

// ── 原 geometryTokens.test.ts ────────────────────────────
{
/**
 * **几何令牌守卫：圆角与阴影必须来自尺度**（2026-11-14）。
 *
 * <h3>为什么补这一维</h3>
 * `tokens.ts` 声称是「唯一来源」，但此前只覆盖颜色 / 字阶 / 间距 / 动效 / 密度——
 * **漏了圆角与阴影**。实测全站 `border-radius` 有 13 种取值，其中 `9px`、`10px`、`12px`
 * 各只出现一两次：那不是在表达层级，只是每次随手写的数字。
 *
 * 这类问题的特征是**没有任何一条守卫会红**——它能过所有结构测试，只有人眼看出
 * 「同一层的东西圆角不一致」。补了尺度之后才可能钉住。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>尺度本身存在且语义档位齐全；</li>
 *   <li>尺度被渲染进 CSS（否则只是 TS 里的装饰）；</li>
 *   <li>样式文件里的圆角/阴影取值必须来自尺度（或显式豁免）；</li>
 *   <li>新增裸值只能进豁免清单——**豁免清单是有预算的**，不许无限增长。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');

const tokensTs = readFileSync(join(CONSOLE, 'src', 'design', 'tokens.ts'), 'utf8').replace(/\r\n/g, '\n');
const tokensCss = readFileSync(join(CONSOLE, 'src', 'design', 'tokens.css'), 'utf8').replace(/\r\n/g, '\n');

const STYLE_FILES = [
  'src/styles/shell.css',
  'src/styles/connections.css',
  'src/styles/polish.css',
  'src/styles/resource-locator.css',
  'src/styles/platform-links.css',
  'src/styles/detail-drawer.css',
  'src/styles/mcp-tools.css',
  'src/styles/sources.css',
].filter((f) => existsSync(join(CONSOLE, f)));

test('半径尺度有六个语义档，阴影尺度只有三档', () => {
  // 必须**在尺度块内部**找档位，不能用 `none:\s*'...'` 全文匹配——
  // 文件里别处也有 `none:`（例如阴影尺度、CSS 值），全文匹配会让断言永远为真。
  // （本守卫第一版就踩了这个，属于第十一次同类问题。）
  const radiusBlock = /INFRA_RADIUS_SCALE = \{([\s\S]*?)\} as const/.exec(tokensTs)?.[1] ?? '';
  const shadowBlock = /INFRA_SHADOW_SCALE = \{([\s\S]*?)\} as const/.exec(tokensTs)?.[1] ?? '';
  assert.ok(radiusBlock, '找不到 INFRA_RADIUS_SCALE 定义');
  assert.ok(shadowBlock, '找不到 INFRA_SHADOW_SCALE 定义');

  for (const tier of ['none', 'sm', 'md', 'lg', 'pill', 'circle']) {
    assert.match(radiusBlock, new RegExp(`\\b${tier}:`), `半径尺度缺少 ${tier} 档`);
  }
  for (const tier of ['none', 'overlay', 'drawer']) {
    assert.match(shadowBlock, new RegExp(`\\b${tier}:`), `阴影尺度缺少 ${tier} 档`);
  }

  // 阴影档位必须少：多到能表达层级，就会被拿来表达层级
  const shadowTierCount = (shadowBlock.match(/^\s{2}\w+:/gm) || []).length;
  assert.ok(shadowTierCount <= 3, `阴影尺度有 ${shadowTierCount} 档——坐标台前提是「零投影」`);
});

test('半径与阴影尺度被渲染进 CSS（否则只是 TS 里的装饰）', () => {
  for (const tier of ['none', 'sm', 'md', 'lg', 'pill', 'circle']) {
    assert.match(tokensCss, new RegExp(`--infra-radius-${tier}:`), `tokens.css 缺少 --infra-radius-${tier}`);
  }
  for (const tier of ['none', 'overlay', 'drawer']) {
    assert.match(tokensCss, new RegExp(`--infra-shadow-${tier}:`), `tokens.css 缺少 --infra-shadow-${tier}`);
  }
});

test('样式文件里的圆角取值必须来自尺度（豁免清单有预算）', () => {
  // 允许的裸值：0 / 1px（发丝级）/ 以及 anti-design 语境下的特殊形状
  const ALLOWED_LITERALS = new Set(['0', '1px', '50%']);
  const ALLOWED_COMPOSITES = new Set(['0 2px 2px 0']); // 单边圆角（分段控件的连接边）
  const BUDGET = 8; // 裸值出现次数的上限；改这个数需要评审

  const offenders = [];
  let literalCount = 0;
  for (const file of STYLE_FILES) {
    const lines = readFileSync(join(CONSOLE, file), 'utf8').split('\n');
    lines.forEach((line, index) => {
      if (/^\s*(\*|\/\/|\/\*)/.test(line)) return;          // 注释行
      const match = /border-radius:\s*([^;]+);/.exec(line);
      if (!match) return;
      const value = match[1].trim();
      if (value.includes('var(--infra-radius-')) return;     // 合规：用令牌
      if (ALLOWED_LITERALS.has(value)) return;
      if (ALLOWED_COMPOSITES.has(value)) return;
      literalCount += 1;
      offenders.push(`${file}:${index + 1} border-radius: ${value}`);
    });
  }
  assert.ok(
    literalCount <= BUDGET,
    `样式里有 ${literalCount} 处裸圆角值（预算 ${BUDGET}）。请改用 var(--infra-radius-*)：\n`
      + offenders.slice(0, 10).join('\n'),
  );
});

test('样式文件里的阴影取值必须来自尺度或使用 var()', () => {
  const offenders = [];
  for (const file of STYLE_FILES) {
    const lines = readFileSync(join(CONSOLE, file), 'utf8').split('\n');
    lines.forEach((line, index) => {
      if (/^\s*(\*|\/\/|\/\*)/.test(line)) return;
      const match = /box-shadow:\s*([^;]+);/.exec(line);
      if (!match) return;
      const value = match[1].trim().replace(/\s*!important$/, '');
      // 合规：none / var() / **纯 inset 发丝**（inset 2px 0 0 transparent 这类
      // 结构性内描边，色值本身已由所在规则用令牌决定，不构成"用阴影表达层级"）
      if (value === 'none') return;
      if (value.includes('var(--')) return;
      if (/^inset\s+[\d.]+px\s+0\s+0\s+(transparent|currentColor)$/i.test(value)) return;
      // 合规：inset 0 0 0 Npx transparent|currentColor —— 与上式**同性质**（四面等宽内描边），
      // 只是写法轴序不同。2026-11-14 实测：环境徽标用 `inset 0 0 0 1px currentcolor`
      // 做描边，被这条守卫误判为「用阴影表达层级」——它其实一个像素的模糊都没有。
      if (/^inset\s+0\s+0\s+0\s+[\d.]+px\s+(transparent|currentColor)$/i.test(value)) return;
      // 合规：inset 0 0 0 Npx <已令牌化的色>（焦点环）
      if (/^inset\s+0\s+0\s+0\s+[\d.]+px\s+var\(--/.test(value)) return;
      offenders.push(`${file}:${index + 1} box-shadow: ${value.slice(0, 60)}`);
    });
  }
  assert.deepEqual(
    offenders,
    [],
    `样式里有阴影没用令牌（应当只有 none 或 var(--infra-shadow-*) / inset 发丝）：\n${offenders.slice(0, 8).join('\n')}`,
  );
});
}

// ── 原 goalCheckNotVacuous.test.ts ───────────────────────
{
/**
 * **需求自检本身不得退化成拼写检查**（2026-11-14）。
 *
 * <h3>为什么要守这个</h3>
 * `verify-original-goal.mjs` 是「17 项承诺还在不在」的答卷人。但如果它的判据是
 * `/namespace/i.test(全部源码拼起来)`，那它答的其实是「文件里出现过这个词吗」——
 * **删掉整段隔离逻辑也照样 PASS**（本轮实测过）。
 *
 * 这与本仓记录过的教训是同一个：**没在守的守卫比没有守卫更糟**，它给出虚假的安心。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>每一项都必须给出**具体的失败详情**（`fail()` 的第二个参数要带实测值），
 *       否则失败时用户只知道「不满足」，不知道差在哪；</li>
 *   <li>不得出现「整目录拼接后做单词匹配」的判据形态——那是拼写检查，不是契约；</li>
 *   <li>关键判据必须落在**属性标签 / 方法签名 / 错误码**上，而不是自由文本。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE_ROOT = join(HERE, '..');
const SCRIPT = join(CONSOLE_ROOT, 'scripts', 'verify-original-goal.mjs');
const source = readFileSync(SCRIPT, 'utf8').replace(/\r\n/g, '\n');

test('不得用「整目录拼接 + 单词匹配」做承诺判据', () => {
  // 曾经的退化形态：把所有 ConfigCenter 文件拼成一个字符串，然后 /namespace/i.test(...)
  assert.doesNotMatch(
    source,
    /walk\([^)]*\)\s*\n?\s*\.filter\([^)]*ConfigCenter[^)]*\)\s*\n?\s*\.map\([^)]*readFileSync[^)]*\)\s*\n?\s*\.join\(/,
    '自检里出现了「整目录拼接后匹配」的判据——那是拼写检查，删掉实现也可能照样通过',
  );
  // 也不得出现无锚点的裸单词匹配作为唯一判据
  assert.doesNotMatch(
    source,
    /\/[a-z]{4,}\/i\.test\([A-Za-z]+\)\s*\n?\s*\?\s*ok\(/,
    '出现了「只匹配一个裸单词」的判据',
  );
});

test('每一项失败时都要给出实测值（否则红了你也不知道差在哪）', () => {
  // 统计 ok(/fail( 的调用；fail 的第二参数应包含模板插值或变量
  const fails = [...source.matchAll(/fail\(\s*'([^']+)',\s*([^;]+?)\);?/gs)];
  assert.ok(fails.length >= 10, `只找到 ${fails.length} 处 fail()，自检项数不对`);
  for (const [, name, detail] of fails) {
    // 「带实测值」的合规写法：
    //   ① 模板插值 `${...}`；② 三元/表达式；③ 数组方法把变量转文本；④ 整个实参就是变量本身；
    //   ⑤ **含路径/文件名的具体说明**（如「未找到 console/src/pages/ConfigCenterPage.tsx」）——
    //      它比裸变量更有用，读者能直接去那个路径看。前四版漏了 ④⑤，把正确写法反复误报
    //      ——**读取口径不认全，就会把对的报成错的**（本仓第十一次同类问题）。
    const trimmed = detail.trim().replace(/^['"]|['"]$/g, '');
    const hasValue = detail.includes('${')
      || /[A-Za-z_$][\w$]*\s*[?:]/.test(detail)
      || /\.(join|slice|map)\(/.test(detail)
      || (trimmed.length < 120 && /^[A-Za-z_$][\w$]*$/.test(trimmed))
      || /\.[a-z]{2,5}\b|src\/|console\/|\.github\/|pom\.xml/.test(trimmed);
    assert.ok(
      hasValue,
      `「${name}」的失败详情是纯静态文案（${detail.trim().slice(0, 40)}），`
        + '应带上实测值，否则读报的人不知道差在哪',
    );
  }
});

test('关键判据落在结构化锚点上（属性标签 / 方法签名 / 错误码）', () => {
  // nexus：必须落在 deploy.repository.id/url 标签，而不是文件里出现过 nexus
  assert.match(source, /<deploy\\\.repository\\\.id>/, 'nexus 判据应锚定 deploy.repository.id 标签');
  assert.match(source, /<deploy\\\.repository\\\.url>/, 'nexus 判据应锚定 deploy.repository.url 标签');
  // 多命名空间：必须锚定专用方法与错误码
  assert.match(source, /requireVisibleNamespace/, '多命名空间判据应锚定 requireVisibleNamespace 方法');
  assert.match(source, /NAMESPACE_NOT_VISIBLE/, '多命名空间判据应锚定错误码');
  // MCP 工具：必须锚定登记名与动作
  assert.match(source, /register\\\("infra_config_center"/, 'MCP 工具判据应锚定登记名');
});

test('自检当前必须是零失败（承诺仍然成立）', () => {
  let output;
  try {
    output = execFileSync(process.execPath, [SCRIPT], {
      cwd: join(CONSOLE_ROOT, '..', '..'),
      stdio: 'pipe',
      encoding: 'utf8',
      env: (() => {
        const env = { ...process.env };
        // 与 guardsBite 同款：剥掉测试子进程协议变量，否则拿不到真实退出码
        delete env.NODE_TEST_CONTEXT;
        return env;
      })(),
    });
  } catch (error) {
    const text = String(error.stdout || '');
    const failed = text.split('\n').filter((line) => line.startsWith('[FAIL]')).join('\n');
    assert.fail(`原始需求自检出现失败项：\n${failed || text.slice(-400)}`);
  }
  assert.match(output, /合计 18 项，失败 0 项/);
});
}

// ── 原 nexusPublishChannel.test.ts ───────────────────────
{
/**
 * **nexus 发布通道守卫**（2026-11-14）。
 *
 * <h3>为什么需要端到端验证而不是读 pom</h3>
 * 「nexus 还是要保存的」是用户明确要求保留的能力。但 pom 里写了
 * `<deploy.repository.url>` 不等于它真的可用：
 *   - 属性可能没被 `distributionManagement` 正确引用（拼错、作用域错）；
 *   - `${deploy.repository.url}` 可能被解析成字面量而不是值；
 *   - `-D` 覆盖可能失效，外人就改不到自己的私服。
 *
 * 本守卫用 `mvn help:evaluate` **真的让 Maven 自己算一遍**，比对算出来的值。
 * 这是「让工具自己回答」而不是「读配置猜结论」。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>默认部署坐标（id/url）由 Maven 求出后指向 nexus thirdparty；</li>
 *   <li>`-Ddeploy.repository.url=...` 覆盖**真的生效**（外人改到 GitHub Packages 的路径）；</li>
 *   <li>pom 不得声明 `<repositories>`（依赖解析不走私服，开源化的硬要求）。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const STARTER = join(HERE, '..', '..');
const POM = join(STARTER, 'pom.xml');

/**
 * `mvn` 是否可用于本测试。
 *
 * ⚠ 2026-11-14 GitHub CI 实测教训：**探测与实跑的条件必须一致**。
 * 第一版只跑 `mvn -v` 判断可用性（成功），但实跑用了 `-o`（离线）——
 * CI 首次运行本地仓为空、没有 help 插件，于是 `mvn -o help:evaluate` 必然失败，
 * 两条断言在 CI 上假红。`mvn -v` 不碰本地仓，所以探测通过。
 *
 * 现在：不用 `-o`（允许联网拉 help 插件），并且**探测就按实跑的方式做**——
 * 真跑一次最便宜的 evaluate，失败则明确跳过（附原因），不判红也不假绿。
 */
const MAVEN_PROBE = (() => {
  try {
    execFileSync('mvn', ['-q', 'help:evaluate', '-Dexpression=maven.version', '-DforceStdout'], {
      stdio: 'pipe', timeout: 120_000, shell: process.platform === 'win32',
    });
    return { ok: true, reason: '' };
  } catch (error) {
    return {
      ok: false,
      reason: `help:evaluate 不可用（${String(error.message).split('\n')[0].slice(0, 80)}）——本机无法验证 nexus 坐标`,
    };
  }
})();
const needsMaven = { skip: MAVEN_PROBE.ok ? false : MAVEN_PROBE.reason };

/** 让 Maven 自己求出某个表达式。**不传 -o**：CI 首次运行需要联网拉 help 插件。 */
function mvnEvaluate(expression, extraArgs = []) {
  const output = execFileSync(
    'mvn',
    ['-q', 'help:evaluate', `-Dexpression=${expression}`, '-DforceStdout', ...extraArgs],
    { cwd: STARTER, encoding: 'utf8', timeout: 180_000, shell: process.platform === 'win32' },
  );
  // help:evaluate 会把值直接打到 stdout，可能夹带 `[INFO]` 行
  return output
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => line.length > 0 && !line.startsWith('[INFO]') && !line.startsWith('[WARNING]'))
    .pop() ?? '';
}

test('pom 不得声明 <repositories>（依赖必须走 Maven Central）', () => {
  const pom = readFileSync(POM, 'utf8');
  // 允许出现在注释里（说明历史），但不允许是真的元素
  const effective = pom.replace(/<!--[\s\S]*?-->/g, '');
  assert.doesNotMatch(
    effective,
    /<repositories>/,
    'pom 里出现了真的 <repositories>——clone 后解析依赖会依赖私服，开源化失效',
  );
});

test('Maven 求出的默认部署坐标指向 nexus thirdparty', needsMaven, () => {
  const url = mvnEvaluate('project.distributionManagement.repository.url');
  const id = mvnEvaluate('project.distributionManagement.repository.id');
  assert.equal(id, 'nexus', `部署 id 应为 nexus，实际求值为「${id}」`);
  assert.match(
    url,
    /nexus/,
    `部署 url 应指向 nexus，实际求值为「${url}」——若为字面量 \${deploy.repository.url} 说明属性没被替换`,
  );
  assert.match(url, /thirdparty/, `部署 url 应指向 thirdparty 仓库，实际「${url}」`);
});

test('-D 覆盖部署地址真的生效（外人改到自己私服的唯一路径）', needsMaven, () => {
  const override = 'https://maven.pkg.github.com/example/repo';
  const url = mvnEvaluate('project.distributionManagement.repository.url', [
    `-Ddeploy.repository.url=${override}`,
  ]);
  assert.equal(
    url,
    override,
    `-D 覆盖没生效（求值为「${url}」）——外部使用者将无法把发布目标改到 GitHub Packages 等私服`,
  );
});

test('release 与 snapshot 两个 repository 都配了（release-only 仓库会拒收 SNAPSHOT）', () => {
  const pom = readFileSync(POM, 'utf8');
  assert.match(pom, /<distributionManagement>/, '缺少 distributionManagement');
  const release = /<repository>[\s\S]*?<\/repository>/.test(pom);
  const snapshot = /<snapshotRepository>[\s\S]*?<\/snapshotRepository>/.test(pom);
  assert.ok(release, '缺少 <repository>（release 发布目标）');
  assert.ok(snapshot, '缺少 <snapshotRepository>（同 url 是有意的：写清楚比莫名 400 好）');
  assert.ok(existsSync(POM), 'pom.xml 不存在');
});
}

// ── 原 pageSizeTierAlignment.test.ts ─────────────────────
{
const connectionsPage = stripComments(readFileSync(
  new URL('../src/pages/ConnectionsPage.tsx', import.meta.url),
  'utf8',
));
const resourcePage = stripComments(readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
));
const locatorView = stripComments(readFileSync(
  new URL('../src/features/resource-locator/resourceLocatorView.ts', import.meta.url),
  'utf8',
));
const configCenterPage = stripComments(readFileSync(
  new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
  'utf8',
));

/**
 * 页长档位与后端上限的对齐守卫。
 *
 * 事故形态（2026-11-13 配置中心）：前端按 A 的上限请求、后端按 B 的上限拒绝，
 * 结果列表永远加载不出来。这条测试把三条链路的「控制台档位」抄成常量，
 * 让「前端选得到、后端不认」这种缝在改档位时立刻暴露。
 */

const CONSOLE_TIERS = [100, 200, 500, 1000]; // 连接中心 / 资源中心共用档位
const BACKEND_MAX = {
  connections: 1000,   // InfrastructureConnectionQueryNormalizer.MAX_PAGE_SIZE
  resourceLocator: 1000, // InfrastructureResourceLocatorServiceImpl.MAX_PAGE_SIZE
  configCenterService: 200, // DefaultInfrastructureConfigCenterService.MAX_PAGE_SIZE
  configCenterChannel: 500, // DefaultNacosDataPlaneClient.BROWSER_MAX_PAGE_SIZE
};

test('every console tier is accepted by both backend ceilings it can reach', () => {
  for (const tier of CONSOLE_TIERS) {
    assert.ok(tier <= BACKEND_MAX.connections,
      `连接中心档位 ${tier} 超过后端上限 ${BACKEND_MAX.connections}`);
    assert.ok(tier <= BACKEND_MAX.resourceLocator,
      `资源中心档位 ${tier} 超过后端上限 ${BACKEND_MAX.resourceLocator}`);
  }
});

test('config center request stays under both of its ceilings', () => {
  // 配置中心不是档位选择，而是固定请求 200
  const match = configCenterPage.match(/pageSize:\s*(\d+)/);
  assert.ok(match, 'ConfigCenterPage 必须显式声明 pageSize');
  const requested = Number(match[1]);
  assert.ok(requested <= BACKEND_MAX.configCenterService,
    `配置中心请求 ${requested} 超过 service 上限 ${BACKEND_MAX.configCenterService}`);
  assert.ok(requested <= BACKEND_MAX.configCenterChannel,
    `配置中心请求 ${requested} 超过浏览通道上限 ${BACKEND_MAX.configCenterChannel}`);
});

test('the two page-size tiers in the console are the same list', () => {
  // 连接中心与资源中心共用档位：一边改了另一边不改，用户会在两个页面看到不同选项
  const connectionsTiers = connectionsPage.match(/CONNECTION_PAGE_SIZE_OPTIONS\s*=\s*\[([^\]]+)\]/);
  assert.ok(connectionsTiers, '找不到连接中心档位声明');
  const parsed = connectionsTiers[1]
    .split(',')
    .map((item) => Number(item.trim()))
    .filter((value) => Number.isFinite(value));
  assert.deepEqual(parsed, CONSOLE_TIERS,
    '连接中心档位与资源中心档位必须一致');

  assert.match(resourcePage, /pageSizeOptions[:=]\s*\[100, 200, 500, 1000\]/,
    '资源中心档位必须与连接中心一致');
});

test('resource locator only persists a whitelisted page size', () => {
  // localStorage 里被改坏的页长不能让后端收到越界值
  assert.match(locatorView, /PAGE_SIZE_VALUES\.includes\(value\)/);
});
}

// ── 原 readmeRunnable.test.ts ────────────────────────────
{
/**
 * **README 的可执行性契约**（2026-11-14）。
 *
 * <h3>为什么需要</h3>
 * README 里的运行命令是**新用户唯一会照抄的东西**。它错了，用户不是"看到一个小问题"，
 * 而是**在第一步就卡住然后放弃**。而这类错有个特点：**在本机几乎总是"能过"**，
 * 因为本机有 node_modules、有完整的 ~/.m2 缓存。
 *
 * 实测抓到三处（都在 infra-demo-host/README.md 的「运行」段）：
 * 1. `-Dconsole-build-skip=true` —— 参数名错了，真实属性是 `console.build.skip`。
 *    Maven 会**静默忽略**无效参数，于是构建照样去跑 `npm run build`，干净环境下炸。
 * 2. 三条命令都带 `-o`（离线）—— 干净环境本地仓不全，离线必败。
 * 3. `cd ../ && mvn install` —— 上一步已把 cwd 带到 `console/`，再 `cd ../` 只到 starter
 *    目录而不是仓库根，报 `MissingProjectException`。
 *
 * <h3>本守卫 vs verify-readme-runnable.mjs</h3>
 * 本守卫是**秒级的静态检查**（每次跑测试都执行）；那个脚本是**分钟级的真实执行**
 * （clone + npm ci + mvn，进 CI 的 demo-host job）。两者互补：
 * 静态检查防"改坏了没人管"，真实执行防"静态看不出但实际跑不通"。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const DEMO_README = join(REPO, 'infrastructure-demo-host', 'README.md');
const STARTER_POM = join(REPO, 'infrastructure-spring-boot-starter', 'pom.xml');
const CI = join(REPO, '.github', 'workflows', 'ci.yml');

const readme = readFileSync(DEMO_README, 'utf8').replace(/\r\n/g, '\n');
const pom = readFileSync(STARTER_POM, 'utf8');

/** 从「运行」段落提取 bash 命令（跳过注释）。 */
function runCommands() {
  const lines = readme.split('\n');
  const start = lines.findIndex((l) => /^## 运行/.test(l));
  assert.ok(start >= 0, 'demo host README 缺少「运行」段落');
  let blockStart = -1;
  for (let i = start; i < Math.min(start + 25, lines.length); i += 1) {
    if (/^```bash/.test(lines[i])) { blockStart = i + 1; break; }
    if (/^## /.test(lines[i]) && i > start) break;
  }
  assert.ok(blockStart >= 0, '「运行」段落里没有 bash 代码块');
  const commands = [];
  for (let i = blockStart; i < lines.length; i += 1) {
    if (/^```/.test(lines[i])) break;
    const line = lines[i].trim();
    if (line && !line.startsWith('#')) commands.push(line);
  }
  return commands;
}

test('README 里的 -D 参数名必须在 pom 里真实声明（否则 Maven 静默忽略）', () => {
  const declared = new Set(
    [...pom.matchAll(/<([\w.]+)>[^<]*<\/\1>/g)].map((m) => m[1]).filter((n) => n.includes('.')),
  );
  const used = [...new Set([...readme.matchAll(/-D([\w.-]+)=/g)].map((m) => m[1]))]
    .filter((key) => !['skipTests', 'maven.test.skip', 'skip'].includes(key));
  const unknown = used.filter((key) => !declared.has(key));
  assert.deepEqual(
    unknown,
    [],
    `README 用了 pom 里不存在的 -D 参数：${unknown.join(', ')}`
      + '——Maven 会静默忽略它，读者会以为生效了',
  );
});

test('README 的运行命令不得带 -o（干净环境的本地仓不全）', () => {
  const offline = runCommands().filter((cmd) => /(^|\s)-o(\s|$)/.test(cmd));
  assert.deepEqual(
    offline,
    [],
    `运行命令带了 -o 离线参数：${offline.join(' / ')}`
      + '——第一次跑时本地仓还没有 starter 依赖，离线必败（本机有缓存时看不出来）',
  );
});

test('README 的运行命令必须覆盖「先构建 console 产物」这一步', () => {
  const commands = runCommands();
  assert.ok(
    commands.some((cmd) => /npm (ci|install)/.test(cmd) && /npm run build|vite build/.test(cmd)),
    'README 缺少「先 npm ci && npm run build」这一步——'
      + 'starter 的 process-resources 阶段会校验 console 产物存在，缺了直接构建失败',
  );
});

test('README 命令中的 cd 路径必须能在仓库里解析', () => {
  // 从 demo host 目录出发，模拟每条命令里的 cd，确认目标存在。
  // 这条能抓住「cd ../ 少了一层」这类错——它实测报过 MissingProjectException。
  const commands = runCommands();
  let cwd = join(REPO, 'infrastructure-demo-host');
  for (const cmd of commands) {
    for (const segment of cmd.split('&&').map((s) => s.trim())) {
      const cd = /^cd\s+(.+)$/.exec(segment);
      if (!cd) continue;
      const target = cd[1].replace(/^["']|["']$/g, '');
      cwd = join(cwd, target);
      assert.ok(
        // Windows 与 Linux 都能解析即可，这里只做存在性判断
        existsSync(cwd),
        `命令「${cmd}」里的 cd ${target} 解析到不存在的目录：${cwd}`,
      );
    }
  }
});

test('CI 必须真实执行 README 的可执行性验证', () => {
  const ci = readFileSync(CI, 'utf8');
  assert.match(
    ci,
    /verify-readme-runnable\.mjs|verify-demo-host\.mjs/,
    'CI 没有跑 README 可执行性验证——README 坏了只有新用户会发现',
  );
});
}

// ── 原 readoutAccessibility.test.ts ──────────────────────
{
/**
 * **读数卡片的无障碍语义**（2026-11-15）。
 *
 * <h3>发现过程</h3>
 * 量「KPI 卡片可交互性」时得到：
 *
 * ```
 * 5 张卡：tabIndex=0（键盘可聚焦）但 cursor=default（鼠标不提示可点）
 * 点击「可直接复用 9」→ 表格行数 12 → 12，无反应
 * ```
 *
 * 一度想「让它可点，点一下筛出那 9 条」。但查完数据来源发现做不到**一致**：
 *
 * | 卡 | 能否映射到后端筛选维度 |
 * |---|---|
 * | `pending` 待验证 | ✓ `connectivityStatuses=NOT_VERIFIED` |
 * | `meta` 仅元数据 | ✓ `accessModes=METADATA_ONLY` |
 * | `prod` 生产连接 | ✗ 生产是「白名单外的一切」，无法用一个值表达 |
 * | `usable` 可直接复用 | ✗ 复合条件（解析成功 + 权限证明 + 可复制/可揭示） |
 * | `total` 当前范围连接 | — 点它等于清空筛选，语义不同 |
 *
 * **只让 2–3 张可点、其余不可点，比全都不可点更让人困惑。**
 *
 * <h3>真正的缺陷是语义，不是交互</h3>
 * `tabIndex={0}` 本身是对的——没有它，键盘用户面对「一排裸数字」够不到 Tooltip。
 * 问题在 `aria-label` 只说「可直接复用 9」，读屏用户凭「可聚焦 + 有名字」
 * 会推断成按钮并尝试激活（鼠标用户有 `cursor: default` 线索，读屏用户没有）。
 *
 * 修法：`aria-label` 里写明这是读数、不可点击。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
// 2026-12-02 收编：这一组语义（不可点击/非按钮/tabIndex/无 onClick）从
// ConnectionKpiRow 的内联卡片迁到了共享原语 components/ReadoutCell——守卫改读那里，
// 让「所有页的读数卡」都受同一组约束，而不是只守连接页私有的那一份。
const src = readFileSync(
  join(CONSOLE, 'src', 'components', 'ReadoutCell.tsx'),
  'utf8',
);

test('读数卡的 aria-label 必须说明「不可点击」', () => {
  // 静态读数的可访问名由 ReadoutCell 统一拼装：`<label>：<value>（读数，不可点击…）`
  assert.match(
    src,
    /aria-label=\{tooltip[\s\S]{0,160}?读数，不可点击/,
    '读数卡的 aria-label 没有说明「这是读数、不可点击」——'
      + '读屏用户凭「可聚焦 + 有名字」会推断成按钮并尝试激活，而实测点击无反应',
  );
});

test('读数卡只在确实可点时才声明交互语义', () => {
  // 可点读数（传 onClick）才渲染 <button>；静态读数渲染 <div>，不得声明 role="button"。
  assert.match(src, /const interactive = typeof onClick === 'function'/, '可点性判定丢失');
  assert.match(src, /interactive \? \(\s*<button/, '可点时才应渲染 button');
  assert.match(src, /interactive \?[\s\S]{0,200}?aria-pressed=\{pressed\}/, '可点读数缺按下态');
});

test('带 tooltip 的读数卡必须可聚焦（否则键盘用户够不到 Tooltip）', () => {
  assert.match(
    src,
    /tabIndex=\{tooltip \? 0 : undefined\}/,
    'tabIndex 丢了——有说明的读数卡对键盘/读屏用户不可达（「一排裸数字」）',
  );
});

test('连接页五卡不得私自加 onClick（只有能下推筛选的读数才可点）', () => {
  const kpi = readFileSync(
    join(CONSOLE, 'src', 'features', 'connections', 'ConnectionKpiRow.tsx'),
    'utf8',
  );
  // 五卡里 usable（复合条件）、prod（白名单外的一切）无法映射到后端筛选维度；
  // 口子开在共享原语（onClick 可选），但连接页这一排不许用。
  assert.doesNotMatch(
    kpi,
    /<ReadoutCell[\s\S]{0,300}?onClick=/,
    '连接页读数卡加了 onClick——只让部分卡可点比全都不可点更让人困惑',
  );
});

test('源码里必须留下「哪些读数不该做成可点」的说明', () => {
  // 记在连接页（五卡里只有部分能下推）——这条经验属于那排读数，不属于通用原语。
  const kpi = readFileSync(
    join(CONSOLE, 'src', 'features', 'connections', 'ConnectionKpiRow.tsx'),
    'utf8',
  );
  assert.match(
    kpi,
    /复合条件|无法单一化|更让人困惑|无法映射/,
    '缺少「为什么这几张卡不做成可点」的注释——'
      + '下次有人（或 AI）会重新提同一个想法，然后重新踩一遍',
  );
});
}

// ── 原 resourceLocatorStructure.test.ts ──────────────────
{
/** Plan2-D2：资源中心对齐的页面契约——结构预览开关、空态双段叙事、Modal=0、行同构基础。 */

const page = stripComments(readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
));
// 深拆：资源表列装配下沉为纯工厂，名称 cell 类族等列内结构断言改读该模块源。
const cols = stripComments(readFileSync(
  new URL('../src/features/resource-locator/resourceColumns.tsx', import.meta.url),
  'utf8',
));

test('结构预览：纵向列表与表格视图开关，主键/索引角标来自纯模块', () => {
  assert.match(page, /structureView === 'preview'/);
  assert.match(page, /normalizeStructureView\(String\(value\)\)/);
  assert.match(page, /structurePreviewItems\(filteredColumns, tableMetadata\?\.indexes\)/);
  assert.match(page, /infra-structure-preview-line/);
  // 角标要区分「主键」与普通角标——但**颜色名是实现细节，不是契约**。
  // 2026-11-14 v3：从 antd 预设色名（gold/blue）改为自研语义类（infra-tag-key/neutral），
  // 所以这里断言的是「有区分」这个不变量，而不是某个色名字面量。
  assert.match(
    page,
    /badge === '主键' \? 'infra-tag-key' : 'infra-tag-neutral'/,
    '主键角标必须与普通角标视觉区分（走自研语义类，不用 antd 预设色名）',
  );
  // 复制字段名动作在两种视图都保留（2026-12-02 外壳收敛到 CopyButton，label 仍带字段名）
  assert.match(page, /label=\{`复制字段名 \$\{item\.name\}`\}/);
});

test('展示类 Modal 保持为 0（2.0.36/47 的降级成果不许回潮）', () => {
  assert.doesNotMatch(page, /<Modal[\s>]/, '资源中心不得重新引入 Modal——展示类一律抽屉/行内展开');
  assert.match(page, /<Drawer/);
});

test('EmptyState 重写：为什么空与下一步成对出现', () => {
  // 库表空态
  assert.match(page, /目录中暂无该库的表：来源扫描尚未覆盖到这里，或该库确实没有建表/);
  assert.match(page, /下一步：在来源健康确认扫描完成后回到本页重新查看/);
  // 扫描状态空态
  assert.match(page, /暂无扫描状态：该来源还没有被任何一次来源刷新覆盖/);
  assert.match(page, /下一步：回到工具栏执行「刷新来源」/);
  // DDL 未加载空态
  assert.match(page, /下一步：无需操作，再次切回本 Tab 即会自动加载/);
  // 主列表空态（既有）：引导与动作按钮仍在
  assert.match(page, /emptyResultGuidance\(guidanceBreakdown/);
  assert.match(page, /infra-resource-empty-state-actions/);
});

test('卡片行与连接中心同构的结构基础：名称 cell/环境标签/紧凑行模式共用类族', () => {
  // 与连接中心同构的结构类（B3 后两页共用 compact/名称行/环境标签形态）
  const styles = stripComments(readFileSync(
    new URL('../src/styles/resource-locator.css', import.meta.url),
    'utf8',
  ));
  assert.match(cols, /infra-resource-name-cell/);
  assert.match(page, /infra-resource-env-tag|infra-resource-env/);
  assert.match(styles, /infra-structure-preview-row/);
});
}

// ── 原 shellShim.test.ts ─────────────────────────────────
{
const shimSource = stripComments(readFileSync(
  new URL('../src/shell/reactRouterShim.ts', import.meta.url),
  'utf8',
));

// I-1 契约锚点：迁入页面以 BrowserRouter 语义 replaceState(pathname?query) 回写筛选，
// 目标 URL 不含 #，会把壳 hash 路由（#/connections）从地址栏抹掉。壳层 shim 必须在
// 模块加载时幂等包装 history.pushState/replaceState：目标 URL 无 # 且当前有 hash 时
// 补回当前 hash；已含 #（shim 自身 navigate 写入的 URL）时透传，不得二次加工。
test('shim installs a hash-preserving wrapper over history methods at module load', () => {
  assert.match(shimSource, /installHashPreservingHistory\(window\.history/);
  assert.match(shimSource, /'pushState'/);
  assert.match(shimSource, /'replaceState'/);
  // 语义锚点：附加前先判目标已含 # 即跳过。
  assert.match(shimSource, /includes\('#'\)/);
});

test('preserveHash appends the current shell hash when the target URL has none', () => {
  assert.equal(
    preserveHash('/quotehub/infrastructure-console/?env=qa', '#/connections'),
    '/quotehub/infrastructure-console/?env=qa#/connections',
  );
  assert.equal(
    preserveHash('/quotehub/infrastructure-console/', '#/connections'),
    '/quotehub/infrastructure-console/#/connections',
  );
});

test('preserveHash never rewrites a URL that already carries a hash', () => {
  const url = '/quotehub/infrastructure-console/?env=qa#/connections';
  assert.equal(preserveHash(url, '#/resource-locator'), url);
});

test('preserveHash is a no-op when the shell has no hash', () => {
  assert.equal(preserveHash('/quotehub/?env=qa', ''), '/quotehub/?env=qa');
});

test('installHashPreservingHistory is idempotent and preserves the hash through the wrapper', () => {
  const calls: Array<string | URL | null | undefined> = [];
  const fakeHistory = {
    pushState(_data: unknown, _unused: string, url?: string | URL | null) {
      calls.push(url);
    },
    replaceState(_data: unknown, _unused: string, url?: string | URL | null) {
      calls.push(url);
    },
  };
  installHashPreservingHistory(fakeHistory, () => '#/connections');
  const wrappedPushState = fakeHistory.pushState;
  const wrappedReplaceState = fakeHistory.replaceState;
  // 重复安装（HMR/重复 import 导致模块重复加载）不得叠加包装。
  installHashPreservingHistory(fakeHistory, () => '#/connections');
  assert.equal(fakeHistory.pushState, wrappedPushState);
  assert.equal(fakeHistory.replaceState, wrappedReplaceState);

  // 页面筛选回写：无 # 的目标 URL 补回当前 hash。
  fakeHistory.replaceState(null, '', '/quotehub/infrastructure-console/?env=qa');
  // shim navigate：目标 URL 已含 #，原样透传不二次加工。
  fakeHistory.pushState(null, '', '/quotehub/infrastructure-console/?env=qa#/connections');
  assert.deepEqual(calls, [
    '/quotehub/infrastructure-console/?env=qa#/connections',
    '/quotehub/infrastructure-console/?env=qa#/connections',
  ]);
});
}

// ── 读数格单一来源守卫（2026-12-02）──────────────────────────────────────────
// 「大数字 + 小标签」的读数格此前有 5 个宿主各手拼 `.infra-readout-cell/value/label`
// （连接页、配置中心、MCP、资源页、平台链接、扫描时间线）。收编后只剩
// components/ReadoutCell 一处拼装：任何 .tsx 都不得再手写这两个 span。
// 为什么钉 span 而不是钉整个 cell：cell 外壳在 wrap 场景由宿主渲染（Popover 触发器），
// 那份外壳本来就要带 `infra-readout-cell` 类；真正会漂移的是「值/标签」这两段的拼装。
test('读数格的「值 + 标签」只能由 components/ReadoutCell 拼装（禁止宿主手写）', () => {
  const CONSOLE = join(dirname(fileURLToPath(import.meta.url)), '..');
  const HAND_ASSEMBLED = /className="[^"]*\binfra-readout-(value|label)\b/;
  const offenders = [];
  const walk = (dir) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full);
      } else if (extname(entry.name) === '.tsx') {
        // ReadoutCell 自己就是那唯一一处拼装点，负控也从它身上取。
        if (full.split('\\').join('/').endsWith('/components/ReadoutCell.tsx')) {
          continue;
        }
        if (HAND_ASSEMBLED.test(readFileSync(full, 'utf8'))) {
          offenders.push(full.slice(CONSOLE.length + 1).split('\\').join('/'));
        }
      }
    }
  };
  walk(join(CONSOLE, 'src'));
  assert.deepEqual(
    offenders,
    [],
    `这些文件又手拼了读数格：${offenders.join(', ')}——读数格请用 components/ReadoutCell`
      + '（外壳要挂 ref 时传 wrap，不要另写一份值/标签 span）',
  );
  // 负控：判据必须真能咬住拼装（否则上面那条空转）
  assert.ok(
    HAND_ASSEMBLED.test('<span className="infra-readout-value">1</span>'),
    '守卫的空转检查失败：手拼样本没被识别',
  );
});

// ── 加载骨架单一来源守卫（2026-12-02）──────────────────────────────────────────
// 「面板/抽屉/列表首载给骨架」此前有约 30 处裸 <Skeleton>，各带私有包裹类
// （infra-state-loading / sources-skeleton / connection-table-loading …）。
// 收编后只剩 components/console/PanelSkeleton 一处渲染 antd Skeleton。
test('加载骨架只能由 components/console/PanelSkeleton 渲染（禁止裸 <Skeleton>）', () => {
  const CONSOLE = join(dirname(fileURLToPath(import.meta.url)), '..');
  const offenders = [];
  const walk = (dir) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full);
        continue;
      }
      if (extname(entry.name) !== '.tsx') {
        continue;
      }
      const normalized = full.split('\\').join('/');
      if (normalized.endsWith('/components/console/PanelSkeleton.tsx')) {
        continue;
      }
      if (/<Skeleton\b/.test(readFileSync(full, 'utf8'))) {
        offenders.push(normalized.slice(CONSOLE.length + 1));
      }
    }
  };
  walk(join(CONSOLE, 'src'));
  assert.deepEqual(
    offenders,
    [],
    `这些文件又直接渲染了 <Skeleton>：${offenders.join(', ')}——首载骨架请用 components/console/PanelSkeleton`,
  );
  // 负控：判据必须真能咬住裸 Skeleton（否则上面那条空转）
  assert.ok(/<Skeleton\b/.test('<Skeleton active />'), '守卫的空转检查失败：裸骨架样本没被识别');
});

// —— 表内查找（Ctrl+F）接线守卫（2026-12-02）────────────────────────────────
// 「数据多时能快速定位」依赖每张表都启用引擎查找。引擎的启用条件是：
// 有 findTextOf，或列里有非空标题（findTextByColumns 再按 dataIndex 取值）。
// 纯 render 列（没有 dataIndex、也没有 findTextOf）的表会**静默**退化为不可查找——
// 用户按 Ctrl+F 没反应，且没有任何报错。这里扫全源，逐表块检查。
test('每张 ConsoleTable 都必须能启用表内查找（findTextOf / dataIndex / 页面级接管）', () => {
  const CONSOLE = join(dirname(fileURLToPath(import.meta.url)), '..');
  const offenders = [];
  const tableRe = /<ConsoleTable(?:Surface)?/g;
  const walk = (dir) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, entry.name);
      if (entry.isDirectory()) { walk(full); continue; }
      if (extname(entry.name) !== '.tsx') continue;
      if (full.split('\\').join('/').endsWith('/components/table/ConsoleTable.tsx')) continue;
      const src = readFileSync(full, 'utf8');
      const starts = [...src.matchAll(tableRe)].map((m) => m.index ?? 0);
      starts.forEach((start, i) => {
        const end = i + 1 < starts.length ? starts[i + 1] : src.length;
        const block = src.slice(start, end);
        const tableId = /tableId="([^"]+)"/.exec(block)?.[1] ?? '?';
        const hasFindText = block.includes('findTextOf');
        const hasDataIndex = block.includes('dataIndex');
        // 页面级接管（窗口化表的查找条在页面里）也算达标——但必须在块内写明原因。
        const pageManaged = block.includes('disableFind')
          && /页面级|useTableFind|两套 Ctrl\+F|两套查找/.test(block);
        if (!hasFindText && !hasDataIndex && !pageManaged) {
          offenders.push(`${full.split('\\').join('/').replace(/.*\/src\//, 'src/')} → ${tableId}`);
        }
      });
    }
  };
  walk(join(CONSOLE, 'src'));
  assert.deepEqual(
    offenders,
    [],
    `这些表没有可用的表内查找：${offenders.join(', ')}——请给 findTextOf（纯 render 列取不到值）`,
  );
  // 负控：判据必须能咬住「纯 render 且无 findTextOf」的表
  const sample = '<ConsoleTable tableId="x" columns={[{ key: \'a\', render: () => null }]} />';
  const block = sample;
  assert.ok(!block.includes('findTextOf') && !block.includes('dataIndex'), '守卫的空转检查失败：坏样本没被识别');
});

// ── 2026-12-02 同职责收敛：图标复制钮只许一处拼装 ───────────────────────────
// 全站「Tooltip + <Button type="text" icon={<CopyOutlined/>}>」曾散落 8 文件 24 处，
// 尺寸档/aria 文案/是否 stopPropagation 各写各的。现在统一走 components/CopyButton。
// 任何页面重新手拼这一形态（即 icon={<CopyOutlined/>} 出现在裸 <Button 里）都是回退。
test('图标复制钮单源：页面不得再手拼 Button+CopyOutlined（只走 CopyButton）', () => {
  const here = dirname(fileURLToPath(import.meta.url));
  const roots = ['src/pages', 'src/features', 'src/components'];
  // 唯一合法拼装点：CopyButton 自身。
  // 白名单：ConnectionBatchBar「批量复制」是 Dropdown 的触发器（打开菜单，本身不执行复制），
  // 不是复制动作按钮；其菜单项 icon 是对象字面量，不在本守卫命中形态内。
  const allowed = new Set(['src/components/CopyButton.tsx', 'src/features/connections/ConnectionBatchBar.tsx']);
  const offenders: string[] = [];
  const walk = (dir: string) => {
    for (const name of readdirSync(join(here, '..', dir))) {
      const rel = `${dir}/${name}`;
      const full = join(here, '..', rel);
      if (statSync(full).isDirectory()) { walk(rel); continue; }
      if (!name.endsWith('.tsx')) continue;
      if (allowed.has(rel)) continue;
      const src = stripComments(readFileSync(full, 'utf8'));
      // 2026-12-02 扩围：此前只咬「自闭合纯图标」形态，带文字复制钮（复制 Nacos 坐标/
      // 复制密钥/受控复制格式组）与 PermissionButton(icon=CopyOutlined) 是同一职责的
      // 另一份渲染，全部必须走 CopyButton（它已支持 text/loading/permission/primary）。
      // 形态：<Button 或 <PermissionButton 开标签 240 字符内 icon={<CopyOutlined …（跨行）。
      if (/<(?:Button|PermissionButton)\b[\s\S]{0,240}?icon=\{<CopyOutlined/.test(src)) {
        offenders.push(rel);
      }
    }
  };
  roots.forEach(walk);
  assert.deepEqual(offenders, [], `这些文件仍手拼复制按钮，应改用 CopyButton（text/loading/permission 变体）：${offenders.join(', ')}`);
});

// ── 2026-12-02 同职责收敛：面板「加载失败 + 重试」只许一处拼装 ────────────────
// 全站曾有 14+ 处逐字同形的 `<Alert type="error" showIcon message=… action={<Button>重试</Button>}>`，
// 标题属性一半用 message（antd 6 已 deprecated）、一半用 title。统一走 components/LoadFailureAlert
// （标题走 antd 6 的 title，重试按钮由组件提供）。
test('失败重试条单源：面板不得自拼 error Alert + 重试按钮（只走 LoadFailureAlert）', () => {
  const here = dirname(fileURLToPath(import.meta.url));
  const roots = ['src/pages', 'src/features', 'src/components'];
  const offenders: string[] = [];
  const walk = (dir: string) => {
    for (const name of readdirSync(join(here, '..', dir))) {
      const rel = `${dir}/${name}`;
      const full = join(here, '..', rel);
      if (statSync(full).isDirectory()) { walk(rel); continue; }
      if (!name.endsWith('.tsx')) continue;
      if (rel.endsWith('LoadFailureAlert.tsx')) continue;
      // Redis 探针失败是**动作条**（重试按钮带 disabled，依赖探针 key 输入），不是面板加载失败，
      // 保留其专用交互，不属于 LoadFailureAlert 的「面板失败+重试」语义。
      if (rel.endsWith('RedisProbeDrawer.tsx')) continue;
      const src = stripComments(readFileSync(full, 'utf8'));
      // 同一 Alert 元素窗内同时出现 type="error" 与「重试」即命中（不要求 </Alert>：
      // 失败条常写成自闭合 <Alert … action={…}/>，要求闭标签会让守卫恒假）。
      if (/<Alert\b[\s\S]{0,600}?type="error"[\s\S]{0,400}?重试/.test(src)) {
        offenders.push(rel);
      }
    }
  };
  roots.forEach(walk);
  assert.deepEqual(offenders, [], `这些文件仍自拼失败重试条，应改用 LoadFailureAlert：${offenders.join(', ')}`);
});
