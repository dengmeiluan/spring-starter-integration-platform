import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
// appCrossCuttingContracts：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

// ── 原 miscContract1Tests.test.ts ────────────────────────────
{
// **miscContract1Tests 合集**（2026-11-16 合并）
//
// 由 11 个「无文档/脚本引用」的独立测试文件合并：
//   - architectureDocContract.test.ts
//   - connectionColumnRenderersContract.test.ts
//   - demoSiteContract.test.ts
//   - faultMatrixContract.test.ts
//   - heroHealthGridContract.test.ts
//   - infrastructureApiContract.test.ts
//   - issueTemplatesContract.test.ts
//   - readmeParityContract.test.ts
//   - searchDebounceContract.test.ts
//   - sourcesPageContract.test.ts
//   - spiContractAccuracy.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。

// ── 原 architectureDocContract.test.ts ───────────────────
{
/**
 * **架构文档不得脱离代码**（2026-11-14）。
 *
 * <h3>为什么需要</h3>
 * 架构图是最容易腐烂的一类文档：代码拆包了、改类名了，图还画着老样子。
 * 而它对读者的伤害更大——新人按图去找 `connection/` 包，找不到，
 * 就会怀疑整个文档都不可信。
 *
 * 本仓实际发生过一次：初版架构文档写了 `connection/` 包（凭印象），
 * 真实目录是 `core/`。**靠人工核对才发现**，所以现在把它变成守卫。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>文档目录树里出现的每个 Java 包名，必须是真实存在的目录；</li>
 *   <li>文档点名的每个类文件，必须真实存在；</li>
 *   <li>文档提到的资源目录（mapper / 迁移脚本）必须存在。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const JAVA_ROOT = join(
  REPO,
  'infrastructure-spring-boot-starter',
  'src',
  'main',
  'java',
  'io',
  'github',
  'dengmeiluan',
  'infra',
);
const RES_ROOT = join(REPO, 'infrastructure-spring-boot-starter', 'src', 'main', 'resources');
const DOC = join(REPO, 'docs', 'ARCHITECTURE.md');

const source = stripComments(readFileSync(DOC, 'utf8')).replace(/\r\n/g, '\n');

test('架构文档目录树里的每个 Java 包都真实存在', () => {
  // 目录树里形如 `│   ├── core/` 或 `│   ├── entity/  mapper/` 的行
  const treeLines = source.split('\n').filter((line) => /^\s*[│├└]/.test(line));
  const names = new Set();
  for (const line of treeLines) {
    for (const match of line.matchAll(/(\w+)\//g)) {
      names.add(match[1]);
    }
  }

  // ⚠ 用**黑名单排除**而不是白名单挑选（2026-11-14 实测踩到）：
  // 第一版写了一个 JAVA_ONLY 白名单，只校验「我认识的包名」。
  // 于是把文档里的 `core/` 改成不存在的 `zzznotapkg/` 时，守卫照样绿——
  // **他根本不检查不认识的包名**。白名单在这里是错的：它的作用方向反了。
  // 正确做法是排除明确不是 Java 包的目录（资源/路径片段），其余一律当包名校验。
  const NOT_JAVA_PACKAGE = new Set([
    // 资源目录与构建产物
    'resources', 'static', 'mapper', 'infrastructure', 'console', 'pg', 'src', 'main', 'java',
    // 路径片段
    'io', 'github', 'dengmeiluan', 'infra',
    // URL / 端点
    'api', 'ws', 'quotehub',
    // 环境名
    'dev', 'qa', 'uat',
  ]);

  const checked = [...names].filter((name) => !NOT_JAVA_PACKAGE.has(name));
  assert.ok(checked.length >= 10, `只提取到 ${checked.length} 个待校验的包名，解析逻辑可能失效`);

  const missing = checked.filter((name) => !existsSync(join(JAVA_ROOT, name)));
  assert.deepEqual(
    missing,
    [],
    `架构文档写了这些包但目录不存在（文档已脱离代码）：${missing.join(', ')}`,
  );
});

test('架构文档点名的资源目录真实存在', () => {
  for (const [label, path] of [
    ['mapper/infrastructure/', join(RES_ROOT, 'mapper', 'infrastructure')],
    ['infra-schema-pg/', join(RES_ROOT, 'infra-schema-pg')],
  ]) {
    assert.ok(source.includes(label), `架构文档应提到 ${label}（存储层是理解系统的关键一环）`);
    assert.ok(existsSync(path), `文档提到 ${label} 但目录不存在`);
  }
});

test('架构文档点名的关键类真实存在', () => {
  // 形如 `mcp/McpProductionGuard.java` 的写法。
  // ⚠ 正则要求「包名以字母数字开头」：第一版写成 `[\w/]+\.java`，
  // 把文档里 `*AutoConfiguration.java` 这种**通配说法**也当成类名，
  // 于是报「文件不存在」——**守卫自己的读取口径错，会误报正确文档**。
  const named = [...source.matchAll(/(?:^|[\s`|(])([a-z][\w]*(?:\/[A-Z][\w]*)*\/[A-Z][\w]*\.java)/gm)]
    .map((m) => m[1]);
  const unique = [...new Set(named)];
  assert.ok(unique.length >= 3, `只从架构文档里提取到 ${unique.length} 个类名，解析逻辑可能失效`);
  const missing = unique.filter((rel) => !existsSync(join(JAVA_ROOT, rel)));
  assert.deepEqual(missing, [], `架构文档点名了但文件不存在：${missing.join(', ')}`);
});

test('架构文档必须有分层图、请求链路与设计取舍三部分', () => {
  for (const heading of ['分层', '一次请求怎么走', '为什么这样切']) {
    assert.match(source, new RegExp(`##[^\\n]*${heading}`), `架构文档缺少「${heading}」一节——那是最该讲清的部分`);
  }
  // MCP 生产写禁令必须出现在架构层面（它是理解这个系统的前提，不是细节）
  assert.match(source, /fail-closed|白名单/, '架构文档必须说明生产写禁令用的是 fail-closed 白名单');
});
}

// ── 原 connectionColumnRenderersContract.test.ts ─────────
{
/**
 * 列渲染器的**界面契约**守卫（2026-11-13 自 4k 行页面下沉时随实现搬走的）。
 *
 * 这三条不是样式偏好，每一条都对应一次用户实测事故，搬走时必须原样保住：
 *
 * 1. **健康即沉默**：HEALTHY 行渲染 `null`。主行一旦给健康行加状态元素，
 *    「一眼看出哪条要人管」就失效了——满屏绿色徽标等于没有信号。
 * 2. **行内动作阻断冒泡**：行点击开抽屉；复制/验证钮不 `stopPropagation` 会
 *    「点一下就跳到抽屉」（用户实测原话）。
 * 3. **不可用要说明原因**：客户端配置复制不可用时，Tooltip 必须挂在 guard `<span>` 上
 *    （disabled 按钮不派发鼠标事件），且 hint 必须可聚焦——键盘用户也要能看到原因。
 */
const raw = stripComments(readFileSync(
  new URL('../src/features/connections/connectionColumnRenderers.tsx', import.meta.url),
  'utf8',
));
const source = raw.replace(/\r\n/g, '\n');

test('健康即沉默：silent 行直接返回 null，不渲染任何状态元素', () => {
  assert.match(source, /if \(row\.silent\) return null;/);
  // 顺序约束：silent 判定必须在 quiet 判定之前——反了就先渲染出弱化徽标了
  const silentAt = source.indexOf('if (row.silent) return null;');
  const quietAt = source.indexOf('if (row.quiet)');
  assert.ok(silentAt >= 0 && quietAt > silentAt, 'silent 判断必须在 quiet 之前');
});

test('行内动作必须阻断冒泡（否则点一下就跳抽屉）', () => {
  // 2026-12-02：复制钮外壳收敛到 <CopyButton stopPropagation>（组件内 event.stopPropagation()），
  // 源文件里的行内 onClick={(event)=>…} 变少属预期。判据改为：CopyButton 仍显式阻断冒泡，
  // 且剩余的内联行内处理器（若有）仍各自阻断——两边都不允许出现「未阻断」。
  const copyButtons = [...source.matchAll(/<CopyButton\b[\s\S]*?\/>/g)];
  assert.ok(copyButtons.length >= 3, `CopyButton 只有 ${copyButtons.length} 处，行内复制动作可能被删/未统一`);
  for (const btn of copyButtons) {
    assert.match(btn[0], /stopPropagation/, 'CopyButton 行内复制钮必须 stopPropagation（防点一下跳抽屉）');
  }
  const handlers = [...source.matchAll(/onClick=\{\(event\) => \{([\s\S]{0,200}?)\}\}/g)];
  for (const handler of handlers) {
    assert.match(handler[1], /event\.stopPropagation\(\)/, '存在未阻断冒泡的行内动作');
  }
});

test('复制不可用时的原因必须可到达：guard span + 可聚焦 hint', () => {
  assert.match(source, /className="connection-quick-action-guard"/);
  assert.match(source, /tabIndex=\{copyDisabled \? 0 : -1\}/);
  assert.match(source, /className="connection-quick-action-hint"/);
  assert.match(source, /tabIndex=\{0\}/);
  // 不可用原因来自记录的 reasonCode，不是一句泛泛的「不可用」
  assert.match(source, /connectionClientConfigBlockedReason\(record\)/);
});

test('写死的文案不许出现未包装的 error.message（错误一律走统一口径）', () => {
  assert.doesNotMatch(source, /error\.message/);
});

test('模块不持有状态：不得出现 useState / useEffect（它只负责「怎么画一格」）', () => {
  assert.doesNotMatch(source, /\buseState\(/);
  assert.doesNotMatch(source, /\buseEffect\(/);
  assert.doesNotMatch(source, /\bfetch\(/);
});
}

// ── 原 demoSiteContract.test.ts ──────────────────────────
{
/**
 * **演示站合成数据层守卫**（2026-11-14）。
 *
 * <h3>这三条断言都来自实测踩到的坑</h3>
 * 在线演示站（GitHub Pages）用「同一份构建产物 + 浏览器内合成数据层」实现。
 * 搭建过程中连续踩了三个坑，每一个都**构建全绿、页面却是残的**：
 *
 * <ol>
 *   <li>**只拦 fetch 不够**：控制台 HTTP 层是 axios，走 XMLHttpRequest。
 *       实测六页里三页停在骨架屏，18 次真实请求漏到静态服务器（404）。</li>
 *   <li>**axios 靠 onreadystatechange，不是 load**：只派发 load 时 axios 永远等不到
 *       readyState=4，请求悬着，页面显示「会话或权限状态不可用」。</li>
 *   <li>**响应必须包 `{ code, data }` 信封**：控制台的 axios 拦截器按后端统一信封解包，
 *       返回裸对象时 `data.data` 是 undefined，每页都显示「数据未加载」。
 *       实测对照：官方预览服务器 2156 字符，未包信封的 demo 站只有 319 字符。</li>
 * </ol>
 *
 * 这三条都不改变代码逻辑，只改变「数据能不能到达页面」——
 * **功能测试发现不了，只能靠这条守卫把契约钉住。**
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const SCRIPTS = join(HERE, '..', 'scripts');
const demoBackend = stripComments(readFileSync(join(SCRIPTS, 'demo-backend.mjs'), 'utf8'));
const pkg = JSON.parse(stripComments(readFileSync(join(HERE, '..', 'package.json'), 'utf8')));

test('同时拦截 fetch 与 XMLHttpRequest（axios 走 XHR）', () => {
  assert.match(demoBackend, /window\.fetch\s*=/, '缺少 fetch 拦截');
  assert.match(
    demoBackend,
    /window\.XMLHttpRequest\s*=/,
    '缺少 XMLHttpRequest 拦截——控制台的 axios 走 XHR，只拦 fetch 会让页面停在骨架屏',
  );
});

test('XHR 响应必须触发 onreadystatechange（axios 靠它推进状态机）', () => {
  assert.match(
    demoBackend,
    /onreadystatechange/,
    'XHR 模拟响应必须触发 onreadystatechange；只派发 load 会让 axios 一直等',
  );
  assert.match(demoBackend, /readyState['"]?\s*,\s*(\{\s*value:\s*)?4/, '必须把 readyState 置为 4（DONE）');
});

test('API 响应必须包 { code, data } 信封（控制台按统一信封解包）', () => {
  assert.match(
    demoBackend,
    /JSON\.stringify\(\{\s*code:\s*200,\s*data:/,
    'API 响应缺少 { code: 200, data } 信封——页面会把数据当成 undefined，显示「数据未加载」',
  );
});

test('演示站必须有「无后端渲染」守卫，且接入 npm 与 Pages 工作流', () => {
  assert.ok(pkg.scripts['build:demo'], '缺少 npm run build:demo');
  assert.ok(pkg.scripts['verify:demo'], '缺少 npm run verify:demo');
  const workflow = stripComments(readFileSync(
    join(HERE, '..', '..', '..', '.github', 'workflows', 'pages.yml'),
    'utf8',
  ));
  assert.match(workflow, /verify-demo-site\.mjs/, 'pages.yml 必须跑无后端渲染守卫——否则可能发布白屏');
  assert.match(workflow, /workflow_dispatch/, 'Pages 应手动触发，不随每次 push 产生 deployment 记录');
  assert.match(workflow, /upload-pages-artifact/, '缺少 Pages 产物上传步骤');
});
}

// ── 原 faultMatrixContract.test.ts ───────────────────────
{
/**
 * **故障形态矩阵：验证脚本必须覆盖四种真实故障，且判定标准正确**（2026-11-15）。
 *
 * <h3>为什么错误态要分「形态」而不是只测 500</h3>
 * 真实故障不止一种：服务崩（500）、网关超时（504）、后端 hang（timeout）、
 * 部分接口挂（partial）。前端对它们的处置可能不同——尤其最后一种最阴险：
 * 页面有数据但次要面板失败，用户会以为看到的是全貌。
 *
 * <h3>第一次写这个脚本时搞错了「部分失败」的定义</h3>
 * 给所有请求交替返回「空数组」和「500」——**那不是部分失败，那是数据真的空**。
 * 于是页面正确地显示空态，脚本却判定为「把失败伪装成空」。
 *
 * 正确的定义：**首个请求走 demo 层拿真实数据，后续请求才失败**。
 * 这才是「页面有数据但次要面板挂了」的真实形态。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>脚本必须覆盖四种形态（少一种就是漏测）；</li>
 *   <li>「部分失败」必须是「首个成功、后续失败」，不能是「交替返回空」；</li>
 *   <li>判定必须包含「不能把失败伪装成空」——这条最容易被忽略，也最伤用户；</li>
 *   <li>必须有样本量/页面数量的自证断言（防脚本静默失败）。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const SCRIPT = join(HERE, '..', 'scripts', 'verify-fault-matrix.mjs');

test('故障矩阵脚本存在', () => {
  assert.ok(existsSync(SCRIPT), '缺少 scripts/verify-fault-matrix.mjs');
});

test('必须覆盖四种故障形态', () => {
  const src = stripComments(readFileSync(SCRIPT, 'utf8'));
  for (const mode of ['all-500', 'all-504', 'all-timeout', 'partial']) {
    assert.ok(src.includes(`'${mode}'`), `故障矩阵没有覆盖 ${mode} 形态`);
  }
});

test('「部分失败」必须是「首个成功、后续失败」，不能是交替返回空', () => {
  const src = stripComments(readFileSync(SCRIPT, 'utf8'));
  // 必须体现「第一个请求通过、之后才失败」的逻辑
  assert.match(
    src,
    /apiCount\s*>\s*1/,
    '部分失败的判据不是「首个成功、后续失败」——那测的就不是部分失败',
  );
  // 反向：不得用「交替返回空数组」来模拟（那是数据真空，测的是空态）
  assert.doesNotMatch(
    src,
    /myIndex\s*%\s*2\s*===\s*1/,
    '用「奇数请求返回空数组」模拟部分失败是错的——那等于数据真的空，'
      + '页面会正确显示空态，却被误判为「把失败伪装成空」',
  );
});

test('判定必须包含「不能把失败伪装成空」', () => {
  const src = stripComments(readFileSync(SCRIPT, 'utf8'));
  assert.match(src, /looksEmpty/, '缺少「把失败伪装成空」的判定');
  assert.match(
    src,
    /没有匹配|暂无|0 个|0 条|还没有/,
    '「伪装成空」的检测词表缺失',
  );
  assert.match(src, /没有把失败伪装成空/, '缺少对应的断言输出');
});

test('必须有页面数量自证（防脚本静默失败）', () => {
  const src = stripComments(readFileSync(SCRIPT, 'utf8'));
  // 六页必须都被遍历
  for (const route of ['connections', 'resource-locator', 'platform-links', 'sources', 'config-center', 'mcp']) {
    assert.ok(src.includes(`'${route}'`), `故障矩阵没有覆盖页面 ${route}`);
  }
  // 必须断言「页面主体都渲染了」（否则只有演示横幅也算通过）
  assert.match(src, /页面主体都渲染了|bodyChars/, '缺少「页面主体是否渲染」的判定');
});
}

// ── 原 heroHealthGridContract.test.ts ────────────────────
{
// 第四十九轮（2026-09-07 可视化轴收官）：产品结构健康热力格——空态 Hero 里
// 行=产品（总量降序）、列=结构状态固定序、格=计数+语义色；点击格=联动筛选
// 该产品+该状态（setQuery 原子双 key，KeepAlive 纪律）；0 格显「·」不可点。
const gridSource = stripComments(readFileSync(
  new URL('../src/pages/HealthHeatGrid.tsx', import.meta.url),
  'utf8',
));
const pageSource = stripComments(resourceLocatorImplementationSource());
const cssSource = stripComments(readFileSync(
  new URL('../src/styles/resource-locator.css', import.meta.url),
  'utf8',
));
const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('hero aggregates cross counts per product, total desc', () => {
  const src = normalized(gridSource);
  assert.ok(src.includes('(counts || []).forEach((item) => {'));
  assert.ok(src.includes('row.total += item.logicalCount;'));
  assert.ok(src.includes('.sort((a, b) => b.total - a.total)'));
  // 状态列固定序 + 语义色四档
  assert.ok(src.includes("const STATUS_ORDER = ['CONSISTENT', 'STRUCTURE_DRIFT', 'UNFINGERPRINTED', 'NOT_APPLICABLE'];"));
  assert.ok(src.includes("STRUCTURE_DRIFT: 'is-drift',"));
  // 旧后端兼容：counts 缺省/空 → 经 ConsoleTable emptyDescription 呈现空态提示
  assert.ok(src.includes('<ConsoleTable<HealthHeatRow>'));
  assert.ok(src.includes('data={productRows}'));
  assert.ok(src.includes('emptyDescription="暂无结构状态数据"'));
});

test('grid cell: zero renders dot and is not clickable; hover gives share', () => {
  const src = normalized(gridSource);
  assert.ok(src.includes("{count === 0 ? '·' : count.toLocaleString()}"));
  assert.ok(src.includes('onClick={() => count > 0 && onPick(row.productType, status)}'));
  assert.ok(src.includes('· 占 ${row.productType} 的 ${pct}%`'));
});

test('page wires pick cell to atomic dual-key query update', () => {
  const src = normalized(pageSource);
  // setQuery 一次设两维（productTypes+structureStatuses）——KeepAlive 页内联动 setState 驱动
  assert.ok(src.includes('onPick={(productType: string, structureStatus: string) => {'));
  assert.ok(src.includes('productTypes: [productType] as InfrastructureProductType[],'));
  assert.ok(src.includes('structureStatuses: [structureStatus] as InfrastructureStructureStatus[],'));
  assert.ok(src.includes('pageNum: 1,'));
  // 入口=漂移 chip 的 Popover（常驻零纵向成本）
  assert.ok(src.includes('overlayClassName="infra-health-grid-popover"'));
  assert.ok(src.includes('counts={catalogStats?.productStructureCounts || []}'));
});

test('health grid css: four semantic tones and reduced-motion guard', () => {
  assert.ok(cssSource.includes('.infra-health-grid-cell.is-ok {'));
  assert.ok(cssSource.includes('.infra-health-grid-cell.is-drift {'));
  assert.ok(cssSource.includes('.infra-health-grid-cell.is-unknown {'));
  assert.ok(cssSource.includes('.infra-health-grid-cell.is-na {'));
  assert.ok(cssSource.includes('@media (prefers-reduced-motion: reduce)'));
  // 色值全走 token（无硬编码十六进制）
  const gridBlock = cssSource.slice(cssSource.indexOf('.infra-health-grid {'));
  assert.ok(!/[#:]\s*#[0-9a-fA-F]{3,6}/.test(gridBlock.slice(0, 600)));
});
}

// ── 原 infrastructureApiContract.test.ts ─────────────────
{
const source = stripComments(readFileSync(
  new URL('../src/api/infrastructure.ts', import.meta.url),
  'utf8',
));

test('preflight and export use backend templateKeys instead of the removed formats field', () => {
  assert.match(source, /interface InfrastructureExportPreflightRequest[\s\S]*templateKeys:/);
  assert.match(source, /interface InfrastructureExportPreflightRequest[\s\S]*deduplicationMode:/);
  assert.match(source, /interface InfrastructureExportPreflightRequest[\s\S]*preferredProvider/);
  assert.match(source, /interface InfrastructureExportRequest[\s\S]*confirmationToken/);
  assert.doesNotMatch(source, /interface InfrastructureConnectionPreflightRequest[\s\S]{0,240}formats:/);
});

test('preflight returns unique-infrastructure counts for a transparent deduplication preview', () => {
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*inputReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*candidateReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*uniqueConnectionCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*duplicateReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*providerExcludedReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*preferredProviderConnectionCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*fallbackProviderConnectionCount:/);
  assert.match(source, /interface InfrastructureExportPreflightVO[\s\S]*providerSelectionMode:/);
  assert.match(source, /interface InfrastructureExportPreflightItemVO[\s\S]*sourceReferenceCount:/);
  assert.match(source, /interface InfrastructureExportPreflightItemVO[\s\S]*compatibleTemplateCount:/);
  assert.match(source, /interface InfrastructureExportPreflightItemVO[\s\S]*skippedTemplateCount:/);
});

test('infrastructure export uses a blob response and returns the safe audit receipt header', () => {
  assert.match(source, /function downloadInfrastructureExport/);
  assert.match(source, /responseType:\s*'blob'/);
  assert.match(source, /x-infrastructure-audit-receipt/i);
  assert.match(source, /filename/);
});

test('verification history returns explicit audit availability instead of an ambiguous array', () => {
  assert.match(source, /interface InfrastructureVerificationHistoryResultVO/);
  assert.match(source, /status:\s*'AVAILABLE'\s*\|\s*'NOT_CONFIGURED'\s*\|\s*'STORAGE_UNAVAILABLE'\s*\|\s*'DISABLED'/);
  assert.match(source, /function getInfrastructureVerificationHistory/);
  assert.match(source, /verification-history/);
});

test('parse failures expose safe parser diagnostics without configuration values', () => {
  assert.match(source, /interface InfrastructureConnectionVO[\s\S]*parserType:\s*string\s*\|\s*null/);
  assert.match(source, /interface InfrastructureConnectionVO[\s\S]*observedFieldNames:\s*string\[\]/);
});

test('table metadata contract exposes ordered safe structure fields only', () => {
  assert.match(source, /interface InfrastructureResourceStructureVariantVO/);
  assert.match(source, /interface InfrastructureTableColumnVO/);
  assert.match(source, /interface InfrastructureTableIndexVO/);
  assert.match(source, /interface InfrastructureTableMetadataVO/);
  assert.match(source, /function getInfrastructureTableMetadata/);
  assert.match(source, /table-metadata/);
  assert.match(source, /encodeURIComponent\(resourceKey\)/);
  // 2026-11-27 跨环境定位：可选 environment 必须透传（两种分支都要在源码里，
  // 否则「前端设了环境却发不出去」）。用函数体切片断言，不钉整段排版。
  const tableMetaStart = source.indexOf('export function getInfrastructureTableMetadata');
  assert.ok(tableMetaStart >= 0);
  const tableMetaBody = source.slice(tableMetaStart, tableMetaStart + 700);
  assert.match(tableMetaBody, /environment\s*\n?\s*\?\s*\{[^}]*structureVariantId[^}]*environment/);
  assert.match(tableMetaBody, /\{[^}]*structureVariantId\s*\}/);
  assert.match(tableMetaBody, /suppressGlobalError:\s*true/);

  const start = source.indexOf('export interface InfrastructureTableColumnVO');
  const end = source.indexOf('export interface InfrastructureResourceVerifyRequest');
  assert.ok(start >= 0 && end > start);
  const metadataContract = source.slice(start, end).toLowerCase();
  for (const forbidden of [
    'default:', 'ddl:', 'expression:',
    'endpoint:', 'username:', 'password:',
  ]) {
    assert.equal(metadataContract.includes(forbidden), false, forbidden);
  }
  // Operator-authored comments are the one free-form field we do surface; the backend
  // drops credential-shaped text before it reaches this contract.
  assert.match(
    source,
    /interface InfrastructureTableColumnVO[\s\S]*?comment: string \| null;/,
  );
  assert.match(
    source,
    /interface InfrastructureTableMetadataVO[\s\S]*?tableComment: string \| null;/,
  );
});

test('resource queries send structure status to the server for global pagination', () => {
  assert.match(
    source,
    /interface InfrastructureResourceQuery[\s\S]*structureStatuses\?:\s*InfrastructureStructureStatus\[\]/,
  );
});

test('redis key probe posts a single key to the scoped probe endpoint', () => {
  // 后端真实契约（RedisKeyProbeResultVO）：单 key 精确探活（EXISTS/TYPE/TTL），
  // 请求体字段为 key，响应携带 outcome/type/ttlSeconds/message；KEYS/SCAN 枚举
  // 被后端安全守卫禁止，前端契约同样不得出现模式扫描语义。
  assert.match(source, /redis-key\/probe/);
  assert.match(source, /function probeRedisKey/);
  assert.match(source, /encodeURIComponent\(connectionId\)/);
  assert.match(source, /interface RedisKeyProbeResult[\s\S]*outcome:/);
  assert.match(source, /interface RedisKeyProbeResult[\s\S]*ttlSeconds:/);
  assert.doesNotMatch(source, /keyPattern/);
});

test('resource suggest and catalog stats wrap the locator endpoints', () => {
  // 与后端 InfrastructureResourceSuggestVO / InfrastructureCatalogStatsVO 对齐：
  // 建议项携带类型与成员数供搜索框下拉渲染；目录统计驱动 Hero 空态的实时数字。
  // 两个端点都是只读 GET 且可静默降级（调用方自行 catch），不走全局错误提示。
  assert.match(source, /interface ResourceSuggestItem[\s\S]*resourceName: string/);
  assert.match(source, /interface ResourceSuggestItem[\s\S]*resourceType: string/);
  assert.match(source, /interface ResourceSuggestItem[\s\S]*memberCount: number/);
  assert.match(source, /interface CatalogStats[\s\S]*logicalCount: number/);
  assert.match(source, /interface CatalogStats[\s\S]*physicalCount: number/);
  // 2026-11-21 波8 B3：typeCounts 补 physicalCount（grouping sets 补集，可缺省兼容旧后端）
  assert.match(source, /interface CatalogStats[\s\S]*typeCounts: Array<\{ resourceType: string; logicalCount: number; physicalCount\?: number \}>/);
  assert.match(source, /function suggestResources/);
  assert.match(source, /\/infrastructure\/resource-locator\/suggest/);
  // 2026-11-22 suggest 结构化收窄：params 改为条件构造（keyword/limit 恒在，
  // environments/productTypes 仅在非空时追加——空过滤与旧请求逐字一致，向后兼容）。
  assert.match(source, /const params: Record<string, unknown> = \{ keyword, limit \};/);
  assert.match(source, /if \(filters\?\.environments\?\.length\) params\.environments = filters\.environments;/);
  assert.match(source, /function getCatalogStats/);
  assert.match(source, /\/infrastructure\/resource-locator\/catalog-stats/);
});

test('fetchResourceSuggestions passes an abort signal for the shared SearchBox (Task 14)', () => {
  // SearchBox 的建议请求自带 AbortController（buildSuggestionFetcher 取消前序）：
  // api 层必须把 signal 透传给 axios，limit 钉 8（后端 MAX_SUGGEST_LIMIT=20 内的安全载荷）。
  // 2026-11-22 结构化收窄：第三参 filters 可选（资源页注入当前过滤态；其它消费方
  // 不传 = 行为与旧版零差异），signal 仍必须透传。
  assert.match(
    source,
    /export function fetchResourceSuggestions\(\s*keyword: string,\s*signal: AbortSignal,\s*filters\?: \{ environments\?: string\[\]; productTypes\?: string\[\] \},\s*\) \{[\s\S]*?suggestResources\(keyword, 8, signal, filters\)/,
  );
  assert.match(
    source,
    /export function suggestResources\(\s*keyword: string,\s*limit = 8,\s*signal\?: AbortSignal,\s*filters\?: \{ environments\?: string\[\]; productTypes\?: string\[\] \},\s*\)/,
  );
  assert.match(source, /signal,/);
});

test('a non-zip export response is rejected instead of being saved as a fake archive', () => {
  // GlobalExceptionHandler maps BizException to Result.fail(400, ...) but leaves the HTTP
  // status at 200. Measured against the running backend: an export with a stale
  // snapshotVersion answers 200 + application/json + {"code":400,"message":"SNAPSHOT_CHANGED"},
  // which axios resolves happily, so the JSON body used to be downloaded as a .zip.
  assert.match(source, /class InfrastructureExportError/);
  assert.match(source, /content-type/);
  assert.match(source, /includes\('zip'\)/);
  assert.match(source, /throw new InfrastructureExportError/);
});
}

// ── 原 issueTemplatesContract.test.ts ────────────────────
{
/**
 * **GitHub issue 模板有效性守卫**（2026-11-14）。
 *
 * <h3>为什么要测这个</h3>
 * issue 模板写坏了**不会有任何报错**：GitHub 会把 YAML 当成纯文本显示，
 * 或者干脆不显示「新建 issue」入口。维护者只会在某天发现「怎么没人按模板提」时才知道。
 * 这与本仓其它「静默失效」问题是同一类——所以用测试钉住。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>三份文件都在（bug / feature / config）；</li>
 *   <li>每个表单条目都有 `type` 与 `attributes.label`（缺了 GitHub 不渲染该条目）；</li>
 *   <li>`id` 唯一且只含小写字母数字下划线（GitHub 对 id 有格式要求）；</li>
 *   <li>禁止出现**真实凭据样式**的占位符（模板本身必须是安全示范）；</li>
 *   <li>`config.yml` 的 contact_links 指向的路径真实存在——否则用户点进去是 404。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));

function findRepoRoot(start) {
  let current = start;
  for (let depth = 0; depth < 8; depth += 1) {
    if (existsSync(join(current, 'CONTRIBUTING.md'))) return current;
    const parent = dirname(current);
    if (parent === current) break;
    current = parent;
  }
  throw new Error('找不到仓根');
}

const REPO_ROOT = findRepoRoot(HERE);
const TEMPLATE_DIR = join(REPO_ROOT, '.github', 'ISSUE_TEMPLATE');
const read = (name) => stripComments(readFileSync(join(TEMPLATE_DIR, name), 'utf8')).replace(/\r\n/g, '\n');

const FORMS = ['bug_report.yml', 'feature_request.yml'];

test('三份 issue 模板文件都在', () => {
  for (const name of [...FORMS, 'config.yml']) {
    assert.ok(existsSync(join(TEMPLATE_DIR, name)), `缺少 .github/ISSUE_TEMPLATE/${name}`);
  }
});

test('每个表单条目都有 type 与 label（缺了 GitHub 不渲染该条目）', () => {
  for (const name of FORMS) {
    const text = read(name);
    // 顶层结构：name / description / title / labels / body
    for (const key of ['name:', 'description:', 'body:']) {
      assert.ok(text.includes(`\n${key}`) || text.startsWith(key), `${name} 缺少 ${key}`);
    }
    // 每个 body 条目必须以 `- type:` 开头。
    // `markdown` 类型是特例：它只有 `value`，没有 `label`（GitHub 允许且常用作文首说明），
    // 守卫第一版把这个特例当成错误报了——**读取口径不区分类型，就会误报正确写法**。
    const entries = text.split('\n  - type:').slice(1);
    assert.ok(entries.length >= 3, `${name} 只有 ${entries.length} 个条目，疑似结构写坏`);
    for (const entry of entries) {
      const type = entry.split('\n')[0].trim();
      if (type === 'markdown') {
        assert.match(entry.slice(0, 400), /value:/, `${name} 的 markdown 条目缺少 value`);
        continue;
      }
      assert.match(
        entry.slice(0, 400),
        /label:/,
        `${name} 的 ${type} 条目缺少 label（GitHub 会不渲染或报错）`,
      );
    }
  }
});

test('条目 id 唯一且符合 GitHub 格式（小写字母/数字/下划线）', () => {
  for (const name of FORMS) {
    const text = read(name);
    const ids = [...text.matchAll(/^\s{4}id:\s*(\S+)$/gm)].map((m) => m[1]);
    assert.ok(ids.length > 0, `${name} 找不到任何 id`);
    const seen = new Set();
    for (const id of ids) {
      assert.match(id, /^[a-z0-9_]+$/, `${name} 的 id「${id}」不符合 GitHub 要求（只允许小写字母数字下划线）`);
      assert.ok(!seen.has(id), `${name} 的 id「${id}」重复`);
      seen.add(id);
    }
  }
});

test('模板里不得出现真实凭据样式的占位符', () => {
  // 模板是安全示范：不能诱导用户贴真实 key / password / token
  for (const name of FORMS) {
    const text = read(name);
    assert.doesNotMatch(
      text,
      /(password|secret|token)\s*[:=]\s*["']?[A-Za-z0-9+/_-]{16,}/i,
      `${name} 里出现了疑似真实凭据的示例值——模板必须示范打码`,
    );
  }
  // 至少要有「不含真实凭据」的确认项
  assert.match(
    read('bug_report.yml'),
    /不含真实凭据|不要贴真实凭据/,
    'bug 模板必须提醒不要贴真实凭据（本项目承诺凭据永不外泄，issue 里也一样）',
  );
});

test('config.yml 的 contact_links 指向真实存在的文件', () => {
  const text = read('config.yml');
  const urls = [...text.matchAll(/url:\s*(\S+)/g)].map((m) => m[1]);
  assert.ok(urls.length >= 2, 'contact_links 至少应指向接入指南与安全策略');
  const missing = [];
  for (const url of urls) {
    const match = /blob\/master\/(.+)$/.exec(url);
    if (!match) continue; // 非本仓链接不做文件校验
    const path = join(REPO_ROOT, match[1]);
    if (!existsSync(path)) missing.push(`${url} -> 本地不存在`);
  }
  assert.deepEqual(missing, [], `contact_links 指向了不存在的文件（用户点开是 404）：\n${missing.join('\n')}`);
});
}

// ── 原 readmeParityContract.test.ts ──────────────────────
{
/**
 * **中英 README 事实对等守卫**（2026-11-14）。
 *
 * <h3>为什么要这条</h3>
 * 本轮发现 `README_EN.md` 只有 80 行、`README.md` 有 133 行，而且英文版还写着
 * 「4 surfaces × 3 viewports = 24 shots」——实际早已扩到 **6 面 36 张**。
 * 两份文档各自演进，**没有一条断言把它们钉在一起**，于是英文版静默过期。
 *
 * 这与本仓其它「静默失效」是同一类：没人报错，读者看到的是一份过时的承诺。
 *
 * <h3>钉什么</h3>
 * 不比对文字（译文必然不同），只比对**可核验的事实**：
 * <ol>
 *   <li>测试总数的三个数字（后端 / console / 设计实拍张数）两边一致；</li>
 *   <li>starter 坐标与版本号一致；</li>
 *   <li>章节骨架对等（英文版不得少掉某个主要章节）；</li>
 *   <li>许可协议一致。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));

function findRepoRoot(start) {
  let current = start;
  for (let depth = 0; depth < 8; depth += 1) {
    if (existsSync(join(current, 'CONTRIBUTING.md'))) return current;
    const parent = dirname(current);
    if (parent === current) break;
    current = parent;
  }
  throw new Error('找不到仓根');
}

const REPO_ROOT = findRepoRoot(HERE);
const zh = stripComments(readFileSync(join(REPO_ROOT, 'README.md'), 'utf8')).replace(/\r\n/g, '\n');
const en = stripComments(readFileSync(join(REPO_ROOT, 'README_EN.md'), 'utf8')).replace(/\r\n/g, '\n');

/** 抽出文中所有「N 个测试 / N tests」形态的数字。 */
function testCounts(text) {
  // 中文写法是「后端 3456 / console 1040 个测试」——**两个数字挨在同一句里**。
  // 守卫第一版用 `/后端[^\n]{0,20}?(\d{3,5})/` 抓第一个数字，但非贪婪仍然先撞上
  // 「console 1040」里的 1040（因为 3456 与 1040 都在 20 字符窗口内，而它先匹配到后者）。
  // 现在改为各自锚定自己的关键字，不跨关键字取数。
  // 2026-11-18：两份 README 改用**下限写法**（`后端 3600+` / `1200+ console contract tests`），
  // 目的是「加测试不必改文档」。这里比较的仍是数字基数（3600 / 1200），
  // 所以 `\+?` 只是允许后缀，不放宽「中英必须一致」这条要求。
  const number = '(\\d{1,3}(?:,\\d{3})+|\\d{3,5})';
  const backend = new RegExp(`后端\\s*${number}\\+?`).exec(text)?.[1]
    ?? new RegExp(`${number}\\+?\\s*backend tests`, 'i').exec(text)?.[1];
  const consoleCount = new RegExp(`console\\s*${number}\\+?`).exec(text)?.[1]
    ?? new RegExp(`${number}\\+?\\s*console contract tests`, 'i').exec(text)?.[1];
  const shots = /(\d{1,2})\s*张实拍/.exec(text)?.[1]
    ?? /(\d{1,2})\s*(?:screenshots?|shots)/i.exec(text)?.[1];
  return {
    backend: backend?.replaceAll(',', ''),
    console: consoleCount?.replaceAll(',', ''),
    shots,
  };
}

test('中英 README 的可核验数字必须一致（后端 / console / 设计实拍）', () => {
  const a = testCounts(zh);
  const b = testCounts(en);
  for (const key of ['backend', 'console', 'shots']) {
    assert.ok(a[key], `中文 README 里找不到 ${key} 的计数`);
    assert.ok(b[key], `英文 README 里找不到 ${key} 的计数`);
    assert.equal(
      a[key],
      b[key],
      `${key} 计数不一致：中文 ${a[key]} / 英文 ${b[key]}——两份文档各自演进就会静默过期`,
    );
  }
});

test('两份 README 引用的 starter 版本一致且与 pom 相同', () => {
  const pom = stripComments(readFileSync(
    join(REPO_ROOT, 'infrastructure-spring-boot-starter', 'pom.xml'),
    'utf8',
  ));
  const pomVersion = /<artifactId>infrastructure-spring-boot-starter<\/artifactId>\s*<version>([^<]+)<\/version>/.exec(pom)[1];
  for (const [name, text] of [['README.md', zh], ['README_EN.md', en]]) {
    assert.ok(text.includes(pomVersion), `${name} 没有引用当前版本 ${pomVersion}`);
  }
});

test('章节骨架对等：英文版不得少掉任一主要章节', () => {
  // 中文侧每个二级标题都应在英文侧有一个对应章节。这里按「章节数量 + 关键锚点」比对，
  // 不比对标题文字（译文必然不同）。
  const zhSections = (zh.match(/^## /gm) || []).length;
  const enSections = (en.match(/^## /gm) || []).length;
  assert.equal(
    enSections,
    zhSections,
    `章节数不等：中文 ${zhSections} / 英文 ${enSections}——英文版缺了章节就是静默降级`,
  );

  // 关键链接两边都要有（它们是读者真正会点的入口）
  for (const target of [
    'docs/QUICKSTART.md',
    'docs/SPI-CONTRACT.md',
    'docs/MCP.md',
    'CONTRIBUTING.md',
    'CONTRIBUTORS.md',
    'LICENSE',
  ]) {
    assert.ok(zh.includes(target), `中文 README 缺少入口 ${target}`);
    assert.ok(en.includes(target), `英文 README 缺少入口 ${target}`);
  }
});

test('许可协议声明一致', () => {
  const zhLicense = /Apache-2\.0/.test(zh);
  const enLicense = /Apache-2\.0/.test(en);
  assert.equal(zhLicense, enLicense, '两份 README 的许可声明不一致');
  assert.ok(zhLicense, 'README 必须声明 Apache-2.0');
});

test('两边的设计实拍张数与真实路线数一致（7 面 × 3 视口 × 亮暗 = 42）', () => {
  // 抓取路由清单的长度作为「面数」的唯一事实来源
  const script = stripComments(readFileSync(
    join(REPO_ROOT, 'infrastructure-spring-boot-starter', 'console', 'scripts', 'capture-design-review.mjs'),
    'utf8',
  ));
  const routesBlock = /ALL_ROUTES\s*=\s*\[([\s\S]*?)\]/.exec(script);
  assert.ok(routesBlock, 'capture-design-review.mjs 里找不到 ALL_ROUTES');
  const routeCount = (routesBlock[1].match(/route:|'/g) || []).length;
  const surfaces = Math.max(1, Math.round(routeCount / 2)); // route: 'x' 与名称各出现一次
  const expected = surfaces * 3 * 2;
  for (const [name, text] of [['README.md', zh], ['README_EN.md', en]]) {
    assert.ok(
      text.includes(String(expected)),
      `${name} 的设计实拍张数应为 ${expected}（${surfaces} 面 × 3 视口 × 亮暗），实际没写对`,
    );
  }
});
}

// ── 原 searchDebounceContract.test.ts ────────────────────
{
/**
 * **搜索防抖的两条语义必须保住**（2026-11-15）。
 *
 * <h3>为什么需要这条守卫</h3>
 * 上一轮验证交互流程时，连续三版脚本失败，其中第三个坑是：
 * 我以为「在搜索框输入关键词，表格应该立刻过滤」，实际没有——于是判定「搜索坏了」。
 *
 * 查源码才发现这是**有意的设计**：`kw`（输入值）逐键回显，`appliedKw`（生效值）
 * 延迟 150ms 跟随。目的是**防逐键重扫**——表格有几百行时，每敲一个字母扫一遍会卡。
 *
 * 这个设计还有第二条语义：**关闭查找时不等防抖，立即清空**（否则用户关了搜索框，
 * 表格还停在上次的过滤结果上）。
 *
 * 两条都容易被后来者「优化掉」：
 * - 有人可能觉得 150ms 延迟「响应慢」，把它调成 0 → 逐键重扫回来了；
 * - 有人可能把 `reset()` 也走防抖 → 关闭后表格卡在旧过滤结果。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>防抖时长必须存在且 > 0（不能为了「更跟手」改成 0）；</li>
 *   <li>`reset()` 必须**立即**清空，不走防抖；</li>
 *   <li>`kw` 与 `appliedKw` 必须是两个值（不能合并成一个）。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const dbSrc = stripComments(readFileSync(
  join(CONSOLE, 'src', 'features', 'table-align', 'searchDebounce.ts'),
  'utf8',
));
const pageSrc = stripComments(connectionsImplementationSource());

test('搜索防抖时长必须 > 0（改成 0 会让逐键重扫回来）', () => {
  const m = /SEARCH_DEBOUNCE_MS\s*=\s*(\d+)/.exec(dbSrc);
  assert.ok(m, '找不到 SEARCH_DEBOUNCE_MS 定义');
  const ms = Number(m[1]);
  assert.ok(
    ms > 0,
    `SEARCH_DEBOUNCE_MS 被改成了 ${ms}——防抖为 0 意味着每敲一个字母重扫一次表格，`
      + '几百行的表会明显卡顿。这个值存在是有原因的。',
  );
  assert.ok(ms <= 500, `SEARCH_DEBOUNCE_MS=${ms} 过长，会让搜索感觉「迟钝」`);
});

test('reset() 必须立即清空，不走防抖', () => {
  // 找 reset 的实现体
  const resetBlock = /reset\(\)\s*\{([\s\S]*?)\n\s{4}\}/.exec(dbSrc);
  assert.ok(resetBlock, '找不到 reset() 的实现');
  const body = resetBlock[1];
  assert.ok(
    !/schedule\(/.test(body),
    'reset() 里用了 schedule()——关闭搜索框时若走防抖，用户关了之后表格会停在上次的过滤结果上。'
      + '关闭必须立即清（es ResultTable 关闭不等防抖的语义）。',
  );
  assert.match(
    body,
    /onApply\(/,
    'reset() 没有直接调用 onApply——生效词没有被立即清空',
  );
});

test('kw 与 appliedKw 必须是两个独立的值', () => {
  // 2026-12-07：表内查找防抖统一收编进 ConsoleTable + useTableSearch（query 逐键回显，
  // appliedQuery 经 150ms 防抖生效，清空/关闭立即归空；行过滤必须消费 appliedQuery）。
  const searchHook = stripComments(readFileSync(
    join(CONSOLE, 'src', 'components', 'table', 'useTableSearch.ts'),
    'utf8',
  ));
  assert.match(
    searchHook,
    /const \[query, setQueryState\] = useState\(''\);/,
    'useTableSearch 缺独立输入值 query',
  );
  assert.match(
    searchHook,
    /const \[appliedQuery, setAppliedQuery\] = useState\(''\);/,
    'useTableSearch 缺独立生效值 appliedQuery——合并会退化成逐键重扫',
  );
  assert.match(
    searchHook,
    /setTimeout\(\(\) => setAppliedQuery\(query\), 150\)/,
    'useTableSearch 缺 150ms 防抖',
  );
  assert.match(
    searchHook,
    /normalizeTableMatch\(textOf\(row\), appliedQuery\)/,
    '过滤用的是 query 而不是 appliedQuery——会让表格每敲一个字母就重扫一遍',
  );
  const connTable = stripComments(readFileSync(
    join(CONSOLE, 'src', 'features', 'connections', 'ConnectionsTable.tsx'),
    'utf8',
  ));
  assert.match(connTable, /<ConsoleTable<[\s\S]{0,300}?search="hotkey"/, '连接表未接入 ConsoleTable 内置防抖查找');
});

test('防抖核心必须是可注入调度器的纯对象（便于测试）', () => {
  assert.match(
    dbSrc,
    /export function createSearchDebounceCore/,
    '缺少 createSearchDebounceCore——把计时逻辑和 React state 混在一起后就没法用 mock timers 直测',
  );
  assert.match(
    dbSrc,
    /schedule:\s*ScheduleFn/,
    '调度器不可注入——测试只能靠真实 setTimeout，慢且不稳',
  );
});

test('卸载必须清计时器（防组件卸载后 setState 警告）', () => {
  assert.match(
    dbSrc,
    /dispose\(\)/,
    '缺少 dispose()——组件卸载后防抖计时器仍会触发 onApply',
  );
  assert.match(
    dbSrc,
    /dispose[\s\S]{0,120}clearPending|clearPending[\s\S]{0,120}dispose/,
    'dispose() 没有清挂起的计时器',
  );
});
}

// ── 原 sourcesPageContract.test.ts ───────────────────────
{
/**
 * 接入与规则页的机械守卫（2026-11-13 坐标台）。
 *
 * 这一页是「多源 SPI」在产品里的唯一可见面：来源目录、每个来源的匹配规则、
 * 可直接复制的契约骨架、以及新增来源的四步。所以它钉的不是样式，而是**事实源纪律**：
 * 数据只来自公开端点、写操作不存在、单源部署要降级而不是报错。
 */

const page = stripComments(readFileSync(new URL('../src/pages/SourcesPage.tsx', import.meta.url), 'utf8')).replace(/\r\n/g, '\n');
const app = stripComments(readFileSync(new URL('../src/ConsoleApp.tsx', import.meta.url), 'utf8')).replace(/\r\n/g, '\n');
const css = stripComments(readFileSync(new URL('../src/styles/sources.css', import.meta.url), 'utf8')).replace(/\r\n/g, '\n');
const api = stripComments(readFileSync(new URL('../src/api/infrastructure.ts', import.meta.url), 'utf8')).replace(/\r\n/g, '\n');

test('数据只来自公开的来源声明端点，页面不写任何来源配置', () => {
  const queries = stripComments(readFileSync(new URL('../src/features/sources/sourcesQueries.ts', import.meta.url), 'utf8'));
  assert.match(queries, /getLocatorSourcesWithPolicy\(signal\)/);
  assert.match(api, /'\/infrastructure\/resource-locator\/sources'/, '端点路径漂移了——它是公开契约');
  // 只读面：页面里不得出现任何写请求（POST/PUT/DELETE）
  assert.doesNotMatch(page, /request\.(post|put|delete|patch)/);
  assert.doesNotMatch(page, /createPlatformLink|refreshAll|saveSource/);
});

test('单源部署按约定降级：404/405 不当作加载失败', () => {
  assert.match(page, /sourceQueryStatus !== 404 && sourceQueryStatus !== 405/);
  // 降级态有明确说明与下一步，而不是红条
  assert.match(page, /当前部署未声明多源目录/);
  assert.match(page, /InfrastructureSourceProvider/);
});

test('来源目录渲染优先级/匹配字段/关键字模式/命中项/规则数五列', () => {
  for (const anchor of ['sources-row-priority', 'sources-row-fields', 'sources-row-mode', 'sources-row-ident']) {
    assert.ok(page.includes(anchor), `目录行缺少 ${anchor}`);
  }
  assert.match(page, /P\{item\.priority\}/, '优先级以 P{n} 呈现');
  assert.match(page, /KEYWORD_MODE_LABEL\[item\.keywordMode\]/, '关键字模式走标签映射');
  assert.match(page, /item\.itemCount\.toLocaleString\(\)/);
  assert.match(page, /item\.rules\.length\.toLocaleString\(\)/);
  // 排序契约：优先级小的先命中（与合并规则同一事实）
  assert.match(page, /a\.priority - b\.priority/);
});

test('契约骨架可复制，规则以 KV 展开（约定是可读原文，不是形容词）', () => {
  // 2026-12-02 复制反馈统一走 copyWithToast 单源（空值守卫 + 内容摘要 + unverified 自救），
  // 与连接/资源/MCP/平台链接同一条回执；不再自写「xx 已复制」。
  assert.match(page, /copyWithToast\(value, label\)/);
  assert.match(page, /void copy\(selected\.contract/);
  // 2026-11-19：pre 上加了折行开关的内联 style（默认不折，走 infra.sources.wrapLines.v1 记忆），
  // 断言从「整标签字面」放宽为「类名 + 内容仍成对出现」。
  // 2026-11-22 波14 W-A4：类名改模板串挂 is-expanded 展开档（infra.sources.contractExpanded.v1），
  // 断言随之放宽到「模板基名 + 内容仍成对出现」。
  // 2026-11-26：契约代码块改用共享 CodeBlock（容器/词法统一），类名仍带
  // sources-contract-code 作布局修饰（max-height/展开态）。
  assert.match(
    page,
    /<CodeBlock[\s\S]{0,240}?text=\{selected\.contract\}[\s\S]{0,160}?className=\{`sources-contract-code\$\{contractExpanded \? ' is-expanded' : ''\}`\}/,
  );
  assert.match(page, /wrap=\{contractWrapped\}/, '折行开关的切换语义丢了（应传给共享 CodeBlock 的 wrap）');
  assert.match(page, /sources-rule-field/);
  assert.match(page, /sources-rule-op/);
  assert.match(page, /sources-rule-value/);
  assert.match(page, /复制契约/);
});

test('读数带与接入步骤：四步是真实序列，SPI 三接口在界面里点名', () => {
  // 2026-12-07：读数带收编进共享 ReadoutBand 组件（内部渲染 .infra-readout-band）。
  const readoutBand = stripComments(readFileSync(new URL('../src/components/ReadoutBand.tsx', import.meta.url), 'utf8'));
  assert.match(page, /<ReadoutBand\b/);
  assert.match(readoutBand, /'infra-readout-band'/);
  assert.match(page, /已登记来源/);
  assert.match(page, /命中规则/);
  assert.match(page, /优先级跨度/);
  for (const step of ['实现 Provider', '实现 Scanner', '声明规则', '登记来源']) {
    assert.ok(page.includes(step), `接入步骤缺少「${step}」`);
  }
  for (const spi of ['InfrastructureSourceProvider', 'InfrastructureResourceScanner', 'ResourceDetailPanelProvider']) {
    assert.ok(page.includes(spi), `SPI 接口清单缺少 ${spi}`);
  }
});

test('来源行带扫描状态点：颜色只表达「要不要人管」，状态词在 title 里', () => {
  // 后端 /sources 默认实现会下发 scanStatus / lastSuccessAt（见 docs/SPI-CONTRACT.md）
  assert.match(api, /scanStatus\?: string \| null/, 'API 类型未声明 scanStatus');
  assert.match(api, /lastSuccessAt\?: string \| null/, 'API 类型未声明 lastSuccessAt');
  assert.match(page, /function scanTone\(status\?: string \| null\)/);
  assert.match(page, /status === 'SUCCESS'\) return 'ok'/);
  assert.match(page, /status === 'PARTIAL'\) return 'warn'/);
  assert.match(page, /status === 'FAILED'\) return 'error'/);
  // 2026-11-19 R65 批接：行内点并入通用件 .infra-dot（polish.css），类名拼法从页内私有
  // .sources-row-dot 族换成 scanDotTone——同源守护不变（内部复用 scanTone，
  // error→err / unknown→基础灰 的字面差异在映射函数里吸收；渲染走共享 StatusDot）。
  assert.match(page, /<StatusDot tone=\{scanDotTone\(item\.scanStatus\)\} \/>/);
  assert.match(page, /tone === 'error' \? 'err' : tone === 'unknown' \? '' : tone/);
});

test('权限四态各有落点：未登录 / 加载中 / 加载失败 / 明确无权限', () => {
  // 2026-11-13（失败态评审）：此前只有「无权限」一条路径——首屏瞬间与网络故障
  // 都会被说成授权问题；无 token 时还会永远转骨架。
  assert.match(page, /const token = useAuthStore\(\(state\) => state\.token\)/);
  // 2026-11-27：门禁块收进 ConsoleSessionGate（三页同一份，文案在组件内）
  assert.match(page, /if \(!token\) \{[\s\S]{0,200}?<ConsoleSessionGate \/>/);
  // 2026-12-02：加载占位统一走 PanelSkeleton（原 .infra-state-loading 包裹退役）。
  assert.match(page, /if \(!permissionsLoaded && !sessionExpired\) \{[\s\S]{0,200}?<PanelSkeleton/);
  assert.match(page, /permissionsFailed \|\| sessionExpired \?/);
  // 2026-12-03：会话/权限状态不可用区块收编到 PermissionStateResult（三页同一份）。
  assert.match(page, /<PermissionStateResult sessionExpired=\{sessionExpired\} \/>/);
  assert.match(page, /无来源目录查看权限/);
});

test('权限门禁复用资源目录 view 权限串', () => {
  assert.match(page, /'infra:resource-locator:view'/);
  assert.match(page, /无来源目录查看权限/);
});

test('壳层登记了接入与规则路由与左轨导航项，Tailwind 入口维持样式序', () => {
  assert.match(app, /'#\/sources'/);
  assert.match(app, /接入与规则/);
  assert.match(app, /SourcesPage/);
  // 导入序：sources.css 必须排在 polish.css 之前（共享层最后覆盖）
  const styles = stripComments(readFileSync(new URL('../src/styles/tailwind.css', import.meta.url), 'utf8'));
  const importOrder = styles.split('\n').filter((line) => /^@import "\.\//.test(line) && line.includes('layer(components)'));
  const sourcesAt = importOrder.findIndex((line) => line.includes('sources.css'));
  const polishAt = importOrder.findIndex((line) => line.includes('polish.css'));
  assert.ok(sourcesAt >= 0 && polishAt >= 0 && sourcesAt < polishAt, 'sources.css 未接进固定级联序');
});

test('样式：目录行/选中左缘/契约块/窄视口降级都在', () => {
  assert.match(css, /\.sources-row \{/);
  // 2026-11-17 扁平语言 v2：选中信号条从 `inset 2px 0 0` 阴影改成 ::before 2×16px 短竖条。
  // 原写法的问题：inset 阴影会把「一条 2px 竖线」表达成「四面等宽内描边」，行高一变就
  // 拉伸成通栏色带；且与别处三种选中语言并存，读作散乱。
  // 2026-12-03：信号条挂首格 td——tr 上的伪元素会生成匿名单元格，整行右移一列。
  assert.match(css, /\.sources-row\.is-active > td:first-child::before \{[\s\S]{0,160}?width: 2px;/, '选中态缺少 2px 信号条');
  assert.match(css, /\.sources-row\.is-active > td:first-child::before \{[\s\S]{0,240}?height: 16px/, '信号条高度不是 16px（短竖线被拉成通栏）');
  assert.match(css, /\.sources-row:focus-visible \{/, '行不可键盘聚焦');
  assert.match(css, /\.sources-contract-code \{/);
  // 2026-12-07：所有 .ant-table-* 覆写收敛到唯一表格样式层 console-table.css。
  const tableCss = stripComments(readFileSync(new URL('../src/styles/console-table.css', import.meta.url), 'utf8')).replace(/\r\n/g, '\n');
  assert.match(tableCss, /@media \(max-width: 760px\) \{[\s\S]{0,600}?\.ant-table-tbody > tr\.sources-row \{[\s\S]{0,200}?display: grid/, '窄视口未改两行制（表格行必须用 grid，不能 flex）');
  // 样式零硬编码色
  assert.doesNotMatch(css, /#[0-9a-fA-F]{6}/, 'sources.css 出现硬编码色，请走语义令牌');
});

// ══ 匹配规则编辑面（2026-11-13）════════════════════════════════════════════
// 规则是本页唯一需要人反复调的东西，所以它是唯一可编辑区块。下面几条守的是「可编辑」
// 之所以成立的前提：口径只有一处、错在本地就挡住、生成的 yml 与后端同形。

test('命中字段白名单只有一处定义：页面不得再抄一份', () => {
  // 上一版页面里复制了 SEARCHABLE_FIELDS，与 api 层同时过期——字段口径复制一次就多一个漂移源
  assert.match(api, /export const SEARCHABLE_KEYWORD_FIELDS = \[/);
  assert.match(api, /export const KNOWN_KEYWORD_FIELDS = \[/);
  assert.match(page, /const SEARCHABLE_FIELDS = SEARCHABLE_KEYWORD_FIELDS;/);
  assert.match(page, /const KNOWN_FIELDS = KNOWN_KEYWORD_FIELDS;/);
  // 页面里不得再出现一个裸的字面量数组当白名单
  assert.doesNotMatch(page, /const SEARCHABLE_FIELDS = \['resourceName'/,
    '页面又在本地抄了一份检索字段白名单');
});

test('后端白名单在契约层下发：注释型常量不参与装配，只用于报错清单', () => {
  // 认识的字段 ⊇ 可检索字段，且 width 方向不能反（否则报错会把可检索字段说成不认识）
  const known = api.slice(api.indexOf('export const KNOWN_KEYWORD_FIELDS'));
  assert.match(known, /\.\.\.SEARCHABLE_KEYWORD_FIELDS/, 'KNOWN 必须包含 SEARCHABLE');
});

test('规则编辑：字段/模式/参与检索三组控件，且都有 aria-pressed 与 focus 环', () => {
  assert.match(page, /role="group" aria-label="命中字段"/);
  assert.match(page, /role="group" aria-label="关键字模式"/);
  assert.match(page, /aria-pressed=\{picked\}/);
  assert.match(page, /aria-pressed=\{\(draft as RuleDraft\)\.mode === mode\}/);
  assert.match(css, /\.sources-rule-chip:focus-visible \{[\s\S]{0,80}?box-shadow/, '芯片无键盘焦点环');
  // 「认识但不可检索」的字段必须有视觉区分与被拒后果的说明。
  // 2026-11-17 扁平语言 v2：区分通道从「虚线描边」改成「更淡的底」（--qh-fill-quaternary，
  // 比可检索芯片的 muted-bg 再低一档）。虚线在扁平语言里只该表示「空位/占位」，
  // 拿它当「不可用」是第三个含义，且是装饰性描边。
  assert.match(page, /is-inert/);
  assert.match(css, /\.sources-rule-chip\.is-inert \{[\s\S]{0,120}?background: var\(--qh-fill-quaternary\)/);
});

test('规则校验在本地就挡住：未知字段与不可检索字段分别给不同修法', () => {
  assert.match(page, /function validateDraft/);
  assert.match(page, /不认识的字段 \$\{unknown\.join[\s\S]{0,60}?可能是名字拼错，也可能是 yml 里的旧配置/,
    '未知字段必须说清两种可能，否则会被当成页面的锅');
  assert.match(page, /不在检索投影口径内（BM25 只检索 search_text）/, '不可检索字段必须给引擎级理由');
  assert.match(page, /至少选一个命中字段/, '空选要被当成「关掉命中」而不是合法配置');
  // 有错就禁止复制：给出能跑的 yml 才算「可配」
  assert.match(page, /disabled=\{!!draftError\}/);
  assert.match(page, /role="alert"/);
});

test('生成的 yml 与后端同形：完整前缀 + fields/keyword-mode/enabled', () => {
  assert.match(page, /function draftToYaml/);
  for (const anchor of [
    "'infrastructure:'",
    "'  resource-catalog:'",
    "'    source-match-rules:'",
    'fields: [',
    'keyword-mode: ',
    'enabled: ',
  ]) {
    assert.ok(page.includes(anchor), `draftToYaml 缺少 ${anchor}——粘贴出去会是一份跑不了的 yml`);
  }
});

test('规则来源标注：未声明必须说「内置默认」，不得冒充已配置', () => {
  assert.match(page, /selected\.ruleDeclared \? '已声明' : '内置默认'/);
  assert.match(page, /selected\.matchEnabled === false/);
  // 切来源要丢草稿，否则两个来源的规则互相污染
  assert.match(page, /const selectSource = \(sourceId: string\) => \{[\s\S]{0,200}?ruleDraftStore\.setValue\(\{ draft: null, sourceId: null \}\)/);
});

test('≤1180 读序修正：目录与侧栏相邻，四步指引排在最后', () => {
  // 此前 .sources-main（目录+指引）与侧栏是 grid 两格，收成一列后侧栏被推到 ~1500px
  // 窗口从 200 放宽到 800：2026-11-18 该块里新增了 align-items 与栅格可收缩两条规则，
  // 位置变了但断言的本意（同一 @media 块内）没变——别让守卫因为「多插入几条规则」而红。
  assert.match(css, /@media \(max-width: 1180px\) \{[\s\S]{0,800}?\.sources-main \{[\s\S]{0,40}?display: contents/);
  assert.match(css, /\.sources-directory \{[\s\S]{0,40}?order: 1/);
  assert.match(css, /\.sources-contract \{[\s\S]{0,80}?order: 2/);
  assert.match(css, /\.sources-guide \{[\s\S]{0,40}?order: 3/);
});

test('接入四步：已有来源时折叠（背景知识不占屏），单源降级态展开', () => {
  // 四步是「接新来源才用得上」的背景知识；此前它常驻页面下半屏，把规则挤到首屏之外
  // 2026-12-02 折叠块单源：<details> 收进 components/FoldSection（原生 details 的
  // 键盘可达性不变）；页面只声明 className 与开合档。
  assert.match(page, /<FoldSection[\s\S]{0,160}?className="sources-guide-fold"/);
  // 2026-12-02：目录新增「快速筛选」后，全量集合改名为 allOrdered（ordered 是筛选后的目录）。
  // 折叠判据必须看**全量**：筛选无命中时不能把四步指引误展开成整页内容。
  assert.match(page, /allOrdered\.length \? \([\s\S]{0,200}?<FoldSection/, '有来源时必须走折叠分支');
  // 没有来源时（单源降级）它就是整页内容，不能折叠
  assert.match(page, /\) : \(\s*<>[\s\S]{0,120}?新增一个来源，四步/, '降级态四步必须展开');
  // 折叠仍走原生 details（FoldSection 组件内部渲染），focus 环由单源样式承担
  // 折叠头（含 focus 环）2026-12-02 收进单源样式 polish.css（sources.css 只留四步副句字阶）。
  const polish = stripComments(readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8'));
  assert.match(polish, /\.infra-fold > summary\.infra-fold-summary::before/);
  assert.ok(polish.includes('summary.infra-fold-summary') && polish.includes(':focus-visible'));
});

test('两列底部对齐：左列必须 stretch，指引不再贴列底造空洞', () => {
  // 实测：grid item 默认 align-self:start → 列高=内容高（踩过两次）。
  // 2026-12-01 用户截图实报「页面丑」：来源只有 4 行、右栏很长时，margin-top:auto
  // 把指引推到列底，中间留一大片空白。改为「自然跟随 + 限高内滚」：指引紧接目录，
  // 折叠内容超高时自己滚，不再在列中段留下无法解释的空场。
  const mainBlock = /\.sources-main \{([^}]*)\}/.exec(css);
  assert.ok(mainBlock, 'sources.css 缺少 .sources-main 规则');
  assert.match(mainBlock[1], /align-self: stretch/, '.sources-main 必须 align-self: stretch，否则列高=内容高');
  assert.match(mainBlock[1], /flex-direction: column/);
  const guidePush = /\.sources-main > \.sources-guide \{([^}]*)\}/.exec(css);
  assert.ok(guidePush, '缺少「指引跟随时距」规则');
  assert.match(guidePush[1], /margin-top: var\(--infra-space-\d+\)/, '指引间距应走间距令牌');
  assert.doesNotMatch(guidePush[1], /margin-top: auto/, '指引不得再贴列底（会造中段空洞）');
  assert.match(guidePush[1], /max-height:/, '折叠区须限高，超长自己滚');
  // 间距意图只留一处：**独立的** `.sources-guide { ... }` 块里不得再写 margin-top
  // （会覆盖上面的 auto）。注意不能用 /\.sources-guide \{([^}]*)\}/ 直接抓第一处——
  // 那会命中 `.sources-main > .sources-guide {`（它本来就该有 auto）。
  const standalone = /(^|\n)\.sources-guide \{([^}]*)\}/.exec(css);
  assert.ok(standalone, 'sources.css 缺少独立的 .sources-guide 规则块');
  assert.doesNotMatch(standalone[2], /margin-top/,
    '.sources-guide 又写了 margin-top，会覆盖 auto 的列底对齐');
});
}

// ── 原 spiContractAccuracy.test.ts ───────────────────────
{
/**
 * **SPI 契约文档里的类名必须真实存在、方法签名必须对得上**（2026-11-14）。
 *
 * <h3>为什么需要</h3>
 * `docs/SPI-CONTRACT.md` 是**接入方唯一会照抄的东西**：他们复制那段 `import` 和
 * `@Override`，贴进自己的项目。文档写错一个包名，对方就是编译失败，
 * 而且是「文档看着没问题、代码编不过」这种最费解的一类。
 *
 * 实测发现的三处错（都已修正）：
 * 1. 整份文档**通篇没有全限定类名** —— 只写 `InfrastructureSourceProvider`，
 *    别人不知道要 import 哪个包（鉴权类在 `spi`，扩展点在 `provider`/`scanner`/`detail`）。
 * 2. 我补全限定名时把 `InfrastructureSourceDiscovery` 写成 `provider` 包，
 *    实际在 `catalog` 包。
 * 3. 示例里写 `discoverSources(DiscoveryScope scope)`，真实签名是
 *    `discoverSources(InfrastructureScanScope scope)`。
 *
 * **这三处都是"看着对"的错**，只有拿真实源码比对才查得出来。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>文档里每个 `io.github.dengmeiluan.*` 全限定名，必须对应真实 .java 文件；</li>
 *   <li>文档里出现的接口方法名，必须在该接口真实存在（防拼错/防接口改名后文档没跟）；</li>
 *   <li>文档必须给出全限定名（否则等于没给）。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const JAVA_ROOT = join(REPO, 'infrastructure-spring-boot-starter', 'src', 'main', 'java');
const DOC = join(REPO, 'docs', 'SPI-CONTRACT.md');

const source = stripComments(readFileSync(DOC, 'utf8')).replace(/\r\n/g, '\n');

test('文档里每个全限定类名都必须有对应的 .java 文件', () => {
  const fqns = [...new Set([...source.matchAll(/io\.github\.dengmeiluan\.[\w.]+/g)].map((m) => m[0]))];
  assert.ok(fqns.length >= 6, `只提取到 ${fqns.length} 个全限定名，文档可能被改坏或解析失效`);
  const missing = fqns.filter((fqn) => !existsSync(join(JAVA_ROOT, `${fqn.replace(/\./g, '/')}.java`)));
  assert.deepEqual(
    missing,
    [],
    `SPI 文档写了这些类但源码里没有——接入方照抄会编译失败：\n${missing.join('\n')}`,
  );
});

test('文档必须给出全限定名（只写简单类名等于没给）', () => {
  // 「宿主必实现的三个」是最关键的一组，必须带包名
  for (const fqn of [
    'io.github.dengmeiluan.infra.spi.InfrastructureSecurityContext',
    'io.github.dengmeiluan.infra.provider.InfrastructureSourceProvider',
    'io.github.dengmeiluan.infra.scanner.InfrastructureResourceScanner',
  ]) {
    assert.ok(source.includes(fqn), `文档没有给出 ${fqn} 的全限定名`);
  }
});

test('文档提到的接口方法名必须在真实接口里存在', () => {
  const INTERFACES = [
    ['provider/InfrastructureSourceProvider.java', ['providerType', 'discoverSources']],
    ['scanner/InfrastructureResourceScanner.java', ['productTypes', 'scan', 'verify']],
    ['spi/InfrastructureSecurityContext.java', ['currentUser', 'authenticateToken']],
  ];
  for (const [rel, methods] of INTERFACES) {
    const file = join(JAVA_ROOT, 'io', 'github', 'dengmeiluan', 'infra', rel);
    assert.ok(existsSync(file), `接口文件不存在：${rel}`);
    const real = stripComments(readFileSync(file, 'utf8'));
    for (const method of methods) {
      assert.ok(
        real.includes(`${method}(`),
        `${rel} 里没有方法 ${method}( ——文档在写不存在的方法`,
      );
      assert.ok(
        source.includes(method),
        `SPI 文档没有提到 ${method}( ——接入方不知道要实现什么`,
      );
    }
  }
});

test('示例代码里的类名不得出现在错误的包路径下', () => {
  // 曾经的错：InfrastructureSourceDiscovery 写成 provider 包，实际在 catalog
  const wrongPackages = [
    ['io.github.dengmeiluan.infra.provider.InfrastructureSourceDiscovery', 'catalog'],
    ['io.github.dengmeiluan.infra.discovery.InfrastructureSourceDiscovery', 'catalog'],
  ];
  for (const [wrong, rightPackage] of wrongPackages) {
    assert.ok(
      !source.includes(wrong),
      `文档把 InfrastructureSourceDiscovery 写在了错误的包（正确在 ${rightPackage}）`,
    );
  }
});
}
}

// ── 原 demoCapabilityParity.test.ts ────────────────────────────
{
/**
 * **演示站必须能看见所有受权限保护的能力**（2026-11-15）。
 *
 * <h3>发现过程</h3>
 * 量「连接页操作列」时发现 12 行全是空的。一路追下去是**两级**缺失：
 *
 * 1. mock 数据的 `allowedActions` 里没有 `COPY_CONNECTION`
 *    → `preferredConnectionCopyFormat()` 恒返回 null；
 * 2. 补上之后仍不渲染——`SESSION_MOCK.permissions` 里没有 `infra:connection:config`，
 *    而 `<PermissionButton>` 在权限缺失时**直接 `return null`**（不是禁用，是整个不存在）。
 *
 * 第 2 条的杀伤面比想象大：`infra:connection:config` 被 4 个组件使用——
 * 复制客户端配置、凭据揭示、详情抽屉配置动作、批量操作栏。缺它，演示站上
 * **本平台最核心的「复制连接凭据」能力完全不可见**。
 *
 * <h3>为什么必须用守卫钉住</h3>
 * 这类缺陷**不会让任何测试变红**：页面正常渲染、没有报错、只是少了一排按钮。
 * 只有「拿真实权限集合去比对所有 PermissionButton 的声明」这种机械检查才抓得到。
 *
 * mock 数据里原本就有同类注释（「少一个，对应页面在预览里就只剩 403 —— 而 403 截图
 * 会被误读成『页面做坏了』」），说明这个坑**至少踩过第二次**——所以这次写进守卫。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const SRC = join(CONSOLE, 'src');
const MOCK = stripComments(readFileSync(join(CONSOLE, 'scripts', 'design-mock-data.mjs'), 'utf8'));

/** 递归收集所有 .tsx 源文件。 */
function walk(dir) {
  const out = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) out.push(...walk(full));
    else if (entry.name.endsWith('.tsx') || entry.name.endsWith('.ts')) out.push(full);
  }
  return out;
}

/** 源码里所有 `<PermissionButton permission="...">` 声明的权限串。 */
function requiredPermissions() {
  const perms = new Map();
  for (const file of walk(SRC)) {
    const text = stripComments(readFileSync(file, 'utf8'));
    for (const m of text.matchAll(/permission="([^"]+)"/g)) {
      const key = m[1];
      if (!perms.has(key)) perms.set(key, []);
      perms.get(key).push(file.slice(SRC.length + 1));
    }
  }
  return perms;
}

/** SESSION_MOCK.permissions 数组。 */
function sessionPermissions() {
  const block = /SESSION_MOCK\s*=\s*\{[\s\S]*?permissions:\s*\[([\s\S]*?)\]/.exec(MOCK);
  assert.ok(block, '找不到 SESSION_MOCK.permissions');
  return [...block[1].matchAll(/'([^']+)'/g)].map((m) => m[1]);
}

test('演示 session 的权限必须覆盖所有 PermissionButton 声明', () => {
  const required = requiredPermissions();
  assert.ok(required.size >= 1, '没找到任何 PermissionButton 声明，解析可能失效');
  const granted = new Set(sessionPermissions());

  const missing = [...required.entries()]
    .filter(([perm]) => !granted.has(perm))
    .map(([perm, files]) => `${perm}（被 ${[...new Set(files)].join(', ')} 使用）`);

  assert.deepEqual(
    missing,
    [],
    '演示会话缺少这些权限串——对应按钮在演示站上会**整个消失**（PermissionButton 缺权限即 return null，'
      + '不是禁用），而截图/演示会被误读成「页面做坏了」：\n' + missing.join('\n'),
  );
});

test('mock 连接的 allowedActions 必须含 COPY_CONNECTION（否则复制按钮永不渲染）', () => {
  assert.match(
    MOCK,
    /allowedActions:[\s\S]{0,200}COPY_CONNECTION/,
    'mock 数据的 allowedActions 里没有 COPY_CONNECTION——'
      + 'preferredConnectionCopyFormat() 会恒返回 null，操作列复制按钮永不出现',
  );
});

test('生产环境不得给 COPY_CONNECTION（生产写永不经一键复制暴露）', () => {
  // 找 allowedActions 的 isProd 三元表达式
  const block = /allowedActions:\s*isProd\s*\?\s*\[([\s\S]*?)\]\s*:\s*\[([\s\S]*?)\]/.exec(MOCK);
  assert.ok(block, 'allowedActions 的 isProd 三元结构变了，请同步更新本守卫');
  const prodActions = block[1];
  assert.doesNotMatch(
    prodActions,
    /COPY_CONNECTION/,
    '生产环境分支里出现了 COPY_CONNECTION——生产写凭据绝不可经一键复制暴露（用户硬性要求）',
  );
});

test('mock 行对象内不得有重复键（重复键会静默覆盖，本次踩过）', () => {
  // 提取 connectionRow 里 return 的对象字面量，检查顶层键是否重复
  const start = MOCK.indexOf('const connectionRow');
  assert.ok(start > 0, '找不到 connectionRow');
  const seg = MOCK.slice(start, start + 4000);
  const keys = [...seg.matchAll(/^\s{4}([a-zA-Z][a-zA-Z0-9]*):/gm)].map((m) => m[1]);
  const seen = new Map();
  const dupes = [];
  for (const k of keys) {
    if (seen.has(k)) dupes.push(k);
    seen.set(k, true);
  }
  assert.deepEqual(
    dupes,
    [],
    `connectionRow 里有重复键：${dupes.join(', ')}——`
      + 'JS 对象字面量重复键会静默取最后一个，导致原值被无声覆盖（本次修复踩过 allowedCopyFormats）',
  );
});

/**
 * **mock 数据不得硬编码绝对日期**（2026-11-15）。
 *
 * <h3>为什么</h3>
 * 修复「复制按钮不可见」时发现的第二层原因：`cacheExpiresAt` 写死成
 * `2026-11-12T22:15:00`。于是**只要日历走过那一刻**，
 * `snapshotExpired` 永远是 true → 复制/揭示按钮全部 disabled、
 * 页头常驻「快照已过期」。
 *
 * 这是示例数据最典型的慢性病：**到期前一切正常，到期后没有任何测试会红**——
 * 页面照样渲染，只是核心按钮变灰。而且它每天都会变得更糟，不会自己恢复。
 *
 * 正确做法：一切时间字段相对 `Date.now()` 生成（文件头的 `at(offsetMinutes)`）。
 */
test('mock 数据不得硬编码绝对日期（必须相对当前时刻生成）', () => {
  // 去掉注释行后，不该再出现形如 '2026-11-12T...' 的绝对时间字面量
  const code = MOCK.split('\n')
    .filter((line) => {
      const t = line.trimStart();
      return !t.startsWith('//') && !t.startsWith('*') && !t.startsWith('/*');
    })
    .join('\n');
  const hardcoded = [...code.matchAll(/['"`]\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/g)].map((m) => m[0]);
  assert.deepEqual(
    hardcoded,
    [],
    `mock 里还有硬编码绝对日期：${[...new Set(hardcoded)].slice(0, 5).join(', ')}——`
      + '写死的日期会让演示站随时间劣化（过了那一刻，快照永远「已过期」、'
      + '复制/揭示按钮永远禁用），而且不会有任何测试变红。'
      + '请改用 `at(offsetMinutes)` 相对当前时刻生成。',
  );
});

test('mock 必须提供 at() 助手（相对时间的唯一入口）', () => {
  assert.match(
    MOCK,
    /const at = \(offsetMinutes\) =>/,
    '缺少 at() 助手——时间字段一旦散落各地手写，就会重新长回硬编码日期',
  );
});

/**
 * **时间偏移的单位必须是分钟，不许直接对 `NOW_MS` 做毫秒算术**（2026-11-18 实际缺陷）。
 *
 * <p>`MIN / HOUR / DAY` 的单位是分钟（配合 `at(offsetMinutes)`）。MCP 那批 mock 曾写成
 * `NOW_MS - 12 * DAY`，把它当毫秒：于是「12 天前」变成 17 秒前，`dailyCounts` 的
 * 七个日键塌成同一天并互相覆盖——演示站「近 7 天用量」只剩一根柱、审计里四条调用
 * 时间完全相同。全程没有任何测试变红，只有人看截图才发现。
 *
 * <p>判据：源码里除 helpers 自身，不允许出现 `NOW_MS -` / `NOW_MS +` 的算术；
 * 时间戳一律走 `at()` 或 `minutesAgo()`。
 */
test('时间偏移必须是分钟口径（禁止对 NOW_MS 直接做毫秒算术）', () => {
  const code = MOCK.split('\n')
    .filter((line) => {
      const t = line.trimStart();
      return !t.startsWith('//') && !t.startsWith('*') && !t.startsWith('/*');
    })
    .join('\n');
  const offenders = code.split('\n')
    .filter((line) => /NOW_MS\s*[-+]/.test(line))
    // helpers 自己的定义与内部 Date 构造是唯一合法处
    .filter((line) => !/const (at|minutesAgo|utcDayKey) =/.test(line))
    .filter((line) => !/new Date\(NOW_MS/.test(line));
  assert.deepEqual(
    offenders.map((line) => line.trim()).slice(0, 5),
    [],
    '这里把分钟当毫秒用了：`NOW_MS ± N * DAY` 会把「N 天前」算成「N 倍分钟数毫秒前」。'
      + '请改用 at(offsetMinutes) / minutesAgo(offsetMinutes) / utcDayKey(offsetMinutes)。',
  );
  assert.match(MOCK, /const minutesAgo = \(offsetMinutes\) =>/, '缺少 minutesAgo() 助手');
  assert.match(MOCK, /const utcDayKey = \(offsetMinutes\) =>/, '缺少 utcDayKey() 助手');
});

test('MCP 演示数据的近 7 天日键必须真的分布在多天（否则用量柱只剩一根）', async () => {
  const mod = await import('../scripts/design-mock-data.mjs');
  const keys = mod.MCP_KEYS_MOCK?.keys ?? [];
  const days = new Set();
  for (const key of keys) {
    for (const day of Object.keys(key.dailyCounts ?? {})) {
      days.add(day);
    }
  }
  assert.ok(
    days.size >= 3,
    `近 7 天日键只有 ${days.size} 个不同日期（${[...days].join(', ')}）——`
      + '演示站的用量柱图会退化成一根柱，读起来像「只有今天有人在用」',
  );
  const today = new Date().toISOString().slice(0, 10);
  assert.ok(days.has(today), '今天的日键必须存在，否则「今日请求」与柱图对不上');
});

test('cacheExpiresAt 必须在未来（否则快照被判过期，复制按钮全禁用）', async () => {
  const mod = await import('../scripts/design-mock-data.mjs');
  const exp = mod.CONNECTION_MOCK?.cacheExpiresAt;
  assert.ok(exp, 'CONNECTION_MOCK.cacheExpiresAt 缺失');
  const expMs = new Date(exp).getTime();
  assert.ok(
    expMs > Date.now(),
    `cacheExpiresAt=${exp} 已经过去（现在 ${new Date().toISOString()}）——`
      + '演示站的 snapshotExpired 会恒为 true，复制/揭示按钮全部禁用',
  );
});
}

// ── 追加：权限串覆盖守卫（2026-11-16）────────────────────────────────────────
/**
 * **主代码用到的每个 infra:* 权限串，都必须同时写进 README 权限表与 ConsoleSecurityContext**。
 *
 * <h3>为什么补这条（真实事故）</h3>
 * 宿主实况截图：MCP 工具面只剩一行「无 MCP 配置查看权限，需要 infra:mcp:overview」。
 * 查下去是两个漂移同时存在：
 * <ol>
 *   <li>README 权限表只列了 5 个，主代码实际用 8 个 —— 宿主管理员照文档授权，
 *       永远不会给出 {@code infra:mcp:overview} / {@code infra:connection:refresh} /
 *       {@code infra:resource-locator:refresh}，对应页面就成死页；</li>
 *   <li>{@code ConsoleSecurityContext} 类注释写「授予全部 infra:* 权限」，实际只给了 5 个 ——
 *       独立/demo 模式下服务配置中心与 MCP 工具面同样打不开。</li>
 * </ol>
 * 这类漂移不会让任何测试变红，只会让人在页面上看到「无权限」。所以钉死：
 * 主代码里出现的权限串 = README 表格里的 = 内置用户拥有的。
 */
{
  const here = dirname(fileURLToPath(import.meta.url));
  const repo = join(here, '..', '..', '..');
  const mainJava = join(repo, 'infrastructure-spring-boot-starter', 'src', 'main', 'java');

  const walk = (dir, out = []) => {
    for (const e of readdirSync(dir, { withFileTypes: true })) {
      const p = join(dir, e.name);
      if (e.isDirectory()) walk(p, out);
      else if (e.name.endsWith('.java')) out.push(p);
    }
    return out;
  };

  /** 主代码里出现过的权限串（只认字面量，注释里的示例不算）。 */
  const permissionsInCode = new Set();
  for (const file of walk(mainJava)) {
    const text = stripComments(readFileSync(file, 'utf8'));
    for (const line of text.split(String.fromCharCode(10))) {
      if (/^\s*(\/\/|\*|\/\*)/.test(line)) continue;
      for (const m of line.matchAll(/"(infra:[a-z-]+:[a-z-]+)"/g)) permissionsInCode.add(m[1]);
    }
  }

  test('权限串扫描非空转（主代码里应当扫到多个 infra:*）', () => {
    assert.ok(
      permissionsInCode.size >= 6,
      '只扫到 ' + permissionsInCode.size + ' 个权限串，扫描逻辑可能失效了',
    );
  });

  test('README 权限表覆盖主代码里的每一个 infra:* 权限串', () => {
    const readme = stripComments(readFileSync(join(repo, 'infrastructure-spring-boot-starter', 'README.md'), 'utf8'));
    const missing = [...permissionsInCode].filter((p) => !readme.includes(p)).sort();
    assert.deepEqual(
      missing,
      [],
      '这些权限串主代码在用、README 权限表却没写——宿主照文档授权会让页面变死页：\n  '
        + missing.join('\n  '),
    );
  });

  test('ConsoleSecurityContext 的「全部权限」必须真的是全部', () => {
    const ctx = stripComments(readFileSync(
      join(mainJava, 'io', 'github', 'dengmeiluan', 'infra', 'spi', 'ConsoleSecurityContext.java'),
      'utf8',
    ));
    const granted = new Set([...ctx.matchAll(/"(infra:[a-z-]+:[a-z-]+)"/g)].map((m) => m[1]));
    const missing = [...permissionsInCode].filter((p) => !granted.has(p)).sort();
    assert.deepEqual(
      missing,
      [],
      'ConsoleSecurityContext 声称「授予全部 infra:*」，却没给这些——独立/demo 模式下对应页面会打不开：\n  '
        + missing.join('\n  '),
    );
  });
}

// ── 追加：概览区可收起（2026-11-16 宿主实况）──────────────────────────────────
/**
 * **连接页上半部分必须可收起**。
 *
 * <h3>为什么</h3>
 * 宿主 iframe 内高 606px 时，页头 54 + 横幅 30 + 读数带 98 + 分段/筛选 ~188 ≈ 370px，
 * 表格区只剩 211px（约 3 行）。用户实况反馈「上半部分篇幅过大，却无法收起」。
 * 现在页头右侧有「收起概览」按钮（aria-expanded 表达状态，localStorage 记忆），
 * 收起后读数带 + 来源健康条不渲染，实测表区 211 → 374px。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>页头组件渲染带 data-infra-chrome-toggle 的按钮，且有 aria-expanded；</li>
 *   <li>连接页有持久化 key，并把 collapsed 状态传给页头；</li>
 *   <li>收起时 leadingSlot 必须为 null（否则「收起」只是视觉假象，高度没让出来）。</li>
 * </ol>
 */
{
  const here = dirname(fileURLToPath(import.meta.url));
  const src = join(here, '..', 'src');
  const chrome = stripComments(readFileSync(join(src, 'features', 'connections', 'ConnectionPageChrome.tsx'), 'utf8'));
  const page = stripComments(connectionsImplementationSource());
  const hook = stripComments(readFileSync(join(src, 'hooks', 'useChromeCollapse.ts'), 'utf8'));

  test('页头有「收起概览」按钮且带 aria-expanded', () => {
    assert.match(chrome, /data-infra-chrome-toggle/, '缺少 data-infra-chrome-toggle 钩子');
    assert.match(chrome, /aria-expanded=\{!?chromeCollapsed/, '按钮必须用 aria-expanded 表达展开/收起（波15 W-B4：裸 antd text Button 形态下取反写法也认）');
    assert.match(chrome, /收起概览|展开概览/, '按钮文案缺失（读屏与视觉都要能认出它是什么）');
  });

  test('连接页把收起状态持久化并传给页头', () => {
    assert.match(hook, /infra\.conn\.overviewCollapsed\.v1/, '缺少持久化 key（状态与持久化在 hooks/useChromeCollapse）');
    assert.match(hook, /setChromeCollapsed\(KEY, next\)/, '切换后必须写入统一 ConsolePrefs store');
    assert.match(page, /chromeCollapsed=\{chromeCollapsed\}/, '必须把 collapsed 状态传给页头');
    assert.match(page, /onToggleChrome=\{/, '必须把切换回调传给页头');
  });

  test('收起时概览槽必须真的不渲染（不是只隐藏视觉）', () => {
    assert.match(
      page,
      /leadingSlot=\{chromeCollapsed \? null :/,
      '收起态必须把 leadingSlot 置空，否则读数带仍占高度，「收起」等于没做',
    );
  });
}

// ── 追加：服务配置页 403 必须与网络异常分开（2026-11-17 生产实况）────────────
/**
 * **「没权限」不能显示成「网络异常」**。
 *
 * <h3>事故</h3>
 * 生产账号缺 `infra:config:view` 时，`/api/infrastructure/config-center/namespaces` 返 403，
 * 而页面把所有失败都渲染成「请求失败（网络或服务异常），可重新加载」并给重试按钮 ——
 * 用户会反复点一个永远不会成功的请求，真正该做的是找管理员授权。
 * 用户截图里的「请求失败 + 0 命名空间」就是这个。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>页面必须有 403 判定（httpStatus === 403）；</li>
 *   <li>两个加载器（命名空间 / 配置文件）的 catch 都要把 403 落到独立状态；</li>
 *   <li>denied 分支的文案必须点出 `infra:config:view`，且**不给重试按钮**（重试没用）。</li>
 * </ol>
 */
{
  const here = dirname(fileURLToPath(import.meta.url));
  const page = stripComments(readFileSync(join(here, '..', 'src', 'pages', 'ConfigCenterPage.tsx'), 'utf8'));

  test('服务配置页有 403 → 权限态判定，且两个加载器都用它', () => {
    // 2026-12-02：403/404 判定收进 features/apiError（与接入治理同源），页面必须消费单源；
    // 判定语义（403 状态码 + 200 包装报文）由 sharedFeatureSingletons 契约另测。
    assert.match(page, /import \{ isFeatureDisabled, isPermissionDenied \} from '\.\.\/features\/apiError'/, '未消费共享 403/404 判定');
    const apiError = stripComments(readFileSync(join(here, '..', 'src', 'features', 'apiError.ts'), 'utf8'));
    assert.match(apiError, /httpStatus === 403/, '403 判定必须基于 httpStatus');
    assert.match(apiError, /access is denied/i, '必须兼容宿主把 AccessDenied 包成 HTTP 200 + code 500 的情形（quotehub 实测）');
    const uses = page.match(/(?:setNamespacesDenied\(isPermissionDenied\(error\)\)|namespacesDenied\s*=\s*namespacesFailed\s*&&\s*isPermissionDenied\(catalog\.namespacesQuery\.error\))/g) || [];
    const entryUses = page.match(/(?:setEntriesDenied\(isPermissionDenied\(error\)\)|entriesDenied\s*=\s*entriesFailed\s*&&\s*isPermissionDenied\(catalog\.entriesQuery\.error\))/g) || [];
    assert.equal(uses.length, 1, '命名空间加载器必须把 403 落到独立状态');
    assert.equal(entryUses.length, 1, '配置文件加载器必须把 403 落到独立状态');
  });

  test('权限态文案点明权限串，且不给「重新加载」（重试无用）', () => {
    assert.match(page, /无服务配置查看权限/, '缺少权限态标题');
    assert.match(page, /infra:config:view/, '权限态文案必须写出需要的权限串，用户才知道找管理员要什么');
    // denied 分支内不得出现重试按钮：截取从 denied 判定到下一个 ) : null} 的片段
    const deniedBlock = /namespacesDenied \? \(([\s\S]{0,600}?)\)\s*:\s*null\}/.exec(page);
    assert.ok(deniedBlock, '找不到命名空间权限态分支');
    assert.doesNotMatch(deniedBlock[1], /重新加载/, '权限态里不要给重试按钮——403 重试一百次也一样');
  });
}

// ── 追加：404 = 宿主未启用，必须与网络异常分开（2026-11-17 生产实测）───────────
/**
 * **404 与 403 与网络异常是三件不同的事**。
 *
 * 生产实测（2026-11-17，quotehub.innodealing.com，账号 deng_test_x1）：
 * `GET /quotehub/api/infrastructure/config-center/namespaces` 返回 **404**，
 * 而页面显示「请求失败（网络或服务异常），可重新加载」。真因是
 * `InfrastructureConfigCenterAutoConfiguration` 被
 * `infrastructure.config-center.enabled`（**缺省 false**）闸住 → 控制器根本没注册。
 * 授权与重试都无效，正确处置是在宿主打开该开关。
 */
{
  const here = dirname(fileURLToPath(import.meta.url));
  const page = stripComments(readFileSync(join(here, '..', 'src', 'pages', 'ConfigCenterPage.tsx'), 'utf8'));

  test('服务配置页把 404 识别为「宿主未启用」并给出开关名', () => {
    // 2026-12-02：404 判定同源收进 features/apiError（页面只 import + 给文案）。
    assert.match(page, /import \{ isFeatureDisabled, isPermissionDenied \} from '\.\.\/features\/apiError'/, '未消费共享 404 判定');
    const apiError = stripComments(readFileSync(join(here, '..', 'src', 'features', 'apiError.ts'), 'utf8'));
    assert.match(apiError, /httpStatus === 404/, '404 判定必须基于 httpStatus');
    assert.equal((page.match(/(?:setNamespacesDisabled\(isFeatureDisabled\(error\)\)|namespacesDisabled\s*=\s*namespacesFailed\s*&&\s*isFeatureDisabled\(catalog\.namespacesQuery\.error\))/g) || []).length, 1,
      '命名空间加载器必须把 404 落到独立状态');
    assert.equal((page.match(/(?:setEntriesDisabled\(isFeatureDisabled\(error\)\)|entriesDisabled\s*=\s*entriesFailed\s*&&\s*isFeatureDisabled\(catalog\.entriesQuery\.error\))/g) || []).length, 1,
      '配置文件加载器必须把 404 落到独立状态');
    assert.match(page, /服务配置中心未启用/, '缺少「未启用」文案');
    assert.match(page, /infrastructure\.config-center\.enabled=true/,
      '文案必须点出要打开的配置键，否则读者无从修');
  });

  test('网络异常分支必须排除 403 与 404（否则又混在一起）', () => {
    assert.match(page, /namespacesFailed && !namespacesDenied && !namespacesDisabled/,
      '命名空间网络异常分支必须排除 denied/disabled');
    assert.match(page, /entriesFailed && !entriesDenied && !entriesDisabled/,
      '配置文件网络异常分支必须排除 denied/disabled');
  });
}

// ── 权限加载失败横幅（2026-11-19）────────────────────────
test('权限加载失败的横幅不许承诺「不影响浏览」', () => {
  // 用 FLAT_PREVIEW_FAIL=1 实测：权限集与数据接口一起失败时，页面正中就是
  // 「会话或权限状态不可用」的闸门，根本没法浏览——而这正是用户最常看到这条横幅的场景。
  const shell = stripComments(readFileSync(new URL('../src/ConsoleApp.tsx', import.meta.url), 'utf8'));
  assert.ok(!shell.includes('不影响浏览'), '「不影响浏览」在数据也失败时是假的，横幅不该承诺');
  assert.match(shell, /title="操作权限加载失败，操作按钮已隐藏"/, '横幅应只陈述它确实做到的事（隐藏操作按钮）');
  assert.match(shell, /重试/, '横幅必须带重试出口');
});

// ── 追加：来源健康弹层截断必须有出口（2026-11-19，兵蚁 P2#3 契约锁补）──────────
/**
 * **ConnectionPageChrome 的来源清单截断不许回到「只截断、无出口」**。
 *
 * <h3>为什么</h3>
 * 「需关注的来源」弹层只渲染前 8 条——截断本身是设计（弹层不是报表），但
 * 截断**没有出口**时用户会把 8 条当全部：第 9 个不可用来源被静默吞掉，
 * 而被吞掉的恰好是最需要人管的那批。上一批补了「…还有 N 个来源未展示」出口，
 * 这里把它钉住（ConnectionPageChrome.tsx 归属其它工蚁，锁补在测试文件层）：
 * <ol>
 *   <li>出口存在，计数来自同一来源数组（length - 8），不是另抄一份数字；</li>
 *   <li>出口只报数、不展开渲染隐藏项——展开属页面属主的域，slice 不进出口行；</li>
 *   <li>截断 slice 与出口必须同处一个清单块：只截断不出口的写法直接红。</li>
 * </ol>
 */
{
  const here = dirname(fileURLToPath(import.meta.url));
  const chrome = stripComments(readFileSync(
    join(here, '..', 'src', 'features', 'connections', 'ConnectionPageChrome.tsx'),
    'utf8',
  ));

  test('来源清单截断有「还有 N 个来源未展示」出口，出口只报数不展开', () => {
    assert.match(chrome, /unavailableConfiguredSources\.length > 8/, '缺截断判定（length > 8）');
    assert.match(
      chrome,
      /还有 \{\(unavailableConfiguredSources\.length - 8\)\.toLocaleString\(\)\} 个来源未展示/,
      '缺「还有 N 个来源未展示」出口，或计数不是从同一数组推导（length - 8）',
    );
    // 截断 slice 与出口必须同在 source-health-list 清单块内——分离即「截断无出口」
    const listBlock = /<ul className="connection-source-health-list">([\s\S]*?)<\/ul>/.exec(chrome);
    assert.ok(listBlock, '找不到来源健康清单块');
    assert.match(listBlock[1], /slice\(0, 8\)/, '清单块里没有截断——契约对象变了请同步本守卫');
    assert.match(listBlock[1], /个来源未展示/, '出口不在截断所在的清单块内（截断又变回静默）');
    // 出口行只报数：不得用 slice 渲染被截断的来源
    const exitLine = /还有[\s\S]{0,120}?个来源未展示/.exec(listBlock[1]);
    assert.ok(exitLine, '找不到出口行');
    assert.doesNotMatch(exitLine[0], /slice\(/, '出口不得展开渲染被截断的来源——只报还有几个');
  });
}
