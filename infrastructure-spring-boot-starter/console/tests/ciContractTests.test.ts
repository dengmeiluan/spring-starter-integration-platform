// ciContractTests：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { parseByteSizeText, storageSplitOf } from '../src/features/resource-locator/panelTableView.ts';
import { isProductionDomain, isTestDomain, isUnknownEnvironment } from '../src/features/connections/environmentDomains.ts';
import ts from 'typescript';

// ── 原 ciContractTests.test.ts ────────────────────────────
{
// **ciContractTests 合集**（2026-11-16 合并）
//
// 由 2 个「无文档/脚本引用」的独立测试文件合并：
//   - ciJobPrerequisites.test.ts
//   - ciPreflightParity.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。

// ── 原 ciJobPrerequisites.test.ts ────────────────────────
{
/**
 * **CI 作业前提守卫：跑 `mvn package/test` 前必须先 `npm ci`**（2026-11-14）。
 *
 * <h3>为什么需要这条</h3>
 * pom 的 `exec-maven-plugin` 在 `generate-resources` 阶段会执行 `npm run build`。
 * 如果 CI 作业只 `setup-node` 却没装依赖，`vite` 就不存在，进程以 **127（command not
 * found）** 退出，`mvn package` 直接失败。
 *
 * 2026-11-14 首次 GitHub CI 实测：`jar-contract` 作业正是这样红的。而 `backend` 作业
 * 因为恰好先跑了 `npm ci` 而通过——**同一个坑，两个作业一个躲过一个踩中**，
 * 靠读 yml 根本看不出来，因为差异不在「谁调用了 npm」，而在「谁先装了依赖」。
 *
 * <h3>钉什么</h3>
 * 凡是在 `infrastructure-spring-boot-starter` 目录下跑 maven 的作业，
 * 若其 maven 命令**没有** `-Dconsole.build.skip=true`，则必须在该步骤之前出现 `npm ci`。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const CI = join(REPO, '.github', 'workflows', 'ci.yml');

/** 把 yml 按 job 切开（顶层两格缩进的 key）。 */
function splitJobs(yaml) {
  const lines = yaml.replace(/\r\n/g, '\n').split('\n');
  const jobs = [];
  let current = null;
  let startIdx = -1;
  lines.forEach((line, index) => {
    const match = /^ {2}([a-z][a-z0-9-]*):\s*$/.exec(line);
    if (match) {
      if (current) jobs.push({ name: current, lines: lines.slice(startIdx, index) });
      current = match[1];
      startIdx = index;
    }
  });
  if (current) jobs.push({ name: current, lines: lines.slice(startIdx) });
  return jobs;
}

const jobs = splitJobs(readFileSync(CI, 'utf8'));

test('ci.yml 能解析出作业（少于 5 个说明正则失效）', () => {
  assert.ok(jobs.length >= 5, `只解析出 ${jobs.length} 个作业，切分逻辑可能失效`);
});

test('在 starter 目录跑 maven 的作业，若未跳过 console 构建则必须先 npm ci', () => {
  const offenders = [];
  for (const job of jobs) {
    const text = job.lines.join('\n');
    const runsMaven = /\bmvn\b/.test(text);
    if (!runsMaven) continue;

    // ⚠ 判据只看 **console.build.skip**，不能把 `-DskipTests` 当成"跳过 console 构建"。
    // 第一版写成 `/-Dconsole\.build\.skip=true|-DskipTests\b(?!...)/` 并用 && 串联，
    // 结果 `mvn -B clean package -DskipTests` 被误判为"已跳过 console 构建"而放过——
    // **这正是它真实踩中的那个作业**。读取口径错，守卫就是装饰。
    const skipsConsoleBuild = /-Dconsole\.build\.skip=true/.test(text);
    if (skipsConsoleBuild) continue;

    // 未跳过 console 构建 → maven 会触发 npm run build → 必须先 npm ci
    const npmCiIndex = text.search(/npm ci/);
    const mvnIndex = text.search(/\bmvn\b/);
    if (npmCiIndex < 0) {
      offenders.push(`${job.name}: 跑 mvn 但没有 npm ci（vite 不存在 → 退出码 127）`);
    } else if (npmCiIndex > mvnIndex) {
      offenders.push(`${job.name}: npm ci 出现在 mvn 之后（顺序反了）`);
    }
  }
  assert.deepEqual(offenders, [], `CI 作业前提缺失：\n${offenders.join('\n')}`);
});

test('console 作业本身有 npm ci，且 build/test 在其后', () => {
  const consoleJob = jobs.find((j) => j.name === 'console');
  assert.ok(consoleJob, '找不到 console 作业');
  const text = consoleJob.lines.join('\n');
  const ci = text.search(/npm ci/);
  assert.ok(ci >= 0, 'console 作业缺少 npm ci');
  // 2026-11-16：测试入口改为 `npm test`（→ scripts/run-tests.mjs 两阶段），
  // 不再是直接的 `node --test ...`；两者都认，但必须出现在 npm ci 之后。
  const testIdx = Math.max(text.search(/npm test/), text.search(/node --test/));
  assert.ok(testIdx > ci, 'console 作业的测试跑在 npm ci 之前');
});

test('package-lock.json 已入库（npm ci 的硬前提）', () => {
  assert.ok(
    existsSync(join(REPO, 'infrastructure-spring-boot-starter', 'console', 'package-lock.json')),
    '缺少 package-lock.json——CI 的 npm ci 会失败',
  );
});
}

// ── 原 ciPreflightParity.test.ts ─────────────────────────
{
/**
 * **CI 本地预演脚本必须与 ci.yml 同步**（2026-11-14）。
 *
 * <h3>为什么需要这条</h3>
 * `preflight-ci.mjs` 的价值在于「推送前就知道 CI 会不会红」。但如果 ci.yml 之后加了新 job
 * 而预演脚本没跟上，它就变成一份**更危险的**工具：它说"全绿"，CI 却红。
 * 这正是本仓反复吃亏的「守卫口径漂移」——只不过这次漂移的是工具与被测对象之间。
 *
 * <h3>钉什么</h3>
 * <ol>
 *   <li>ci.yml 里的每个 job 名都在预演脚本里出现（否则漏跑）；</li>
 *   <li>预演脚本里每条命令都能在 ci.yml 里找到对应（否则它测的不是 CI 在测的）；</li>
 *   <li>package.json 暴露了 `preflight:ci` 入口（否则没人会想起来用）。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const REPO = join(CONSOLE, '..', '..');

const ci = readFileSync(join(REPO, '.github', 'workflows', 'ci.yml'), 'utf8').replace(/\r\n/g, '\n');
const preflight = readFileSync(join(CONSOLE, 'scripts', 'preflight-ci.mjs'), 'utf8').replace(/\r\n/g, '\n');
const pkg = JSON.parse(readFileSync(join(CONSOLE, 'package.json'), 'utf8'));

/** ci.yml 里的 job 名（顶层缩进两格的 key）。 */
const ciJobs = [...ci.matchAll(/^ {2}([a-z][a-z0-9-]*):$/gm)].map((m) => m[1]);

test('ci.yml 的每个 job 都在预演脚本里有对应检查', () => {
  assert.ok(ciJobs.length >= 5, `ci.yml 只解析出 ${ciJobs.length} 个 job，正则可能失效`);
  const missing = ciJobs.filter((job) => !preflight.includes(job));
  assert.deepEqual(
    missing,
    [],
    `这些 CI job 在 preflight-ci.mjs 里没有对应检查（预演会漏跑它们）：\n${missing.join('\n')}`,
  );
});

test('预演里的关键命令与 ci.yml 一致（不能测别的东西）', () => {
  // backend：ci.yml 是 `mvn -B clean test "-Dconsole.build.skip=true"`
  assert.match(ci, /mvn -B clean test "-Dconsole\.build\.skip=true"/);
  assert.match(preflight, /'clean', 'test', '-Dconsole\.build\.skip=true'/);

  // console：两边都必须走统一入口 `npm test`（→ scripts/run-tests.mjs，两阶段执行）。
  // 2026-11-16：原来是 `node --test --test-concurrency=1 tests/*.test.ts` 全量串行，
  // 改成两阶段（只读并行 + 改写型串行）后，CI 与预演都必须调同一入口，
  // 否则「预演通过但 CI 红」这类偏差又会回来。
  assert.match(ci, /run: npm test\b/);
  assert.match(preflight, /run\('console',\s*'npm test'/);
  // 且都不能再各自写死测试文件清单（那正是「两边各测一套」的来源）
  assert.doesNotMatch(preflight, /--test-concurrency=1/, '预演不应再自带并发参数——应交给 run-tests.mjs');
  // mcp-parity：两边都跑统一入口 `npm test`（涵盖 toolContract.test.mjs 与全部 MCP CLI/桥测试）
  assert.match(ci, /mcp-parity:[\s\S]*?run: npm test\b/);
  assert.match(preflight, /run\('mcp-parity',\s*'npm test'/);

  // jar-contract：同样的关键类清单
  for (const entry of [
    'META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports',
    'io/github/dengmeiluan/infra/spi/InfrastructureSecurityContext.class',
    'io/github/dengmeiluan/infra/mcp/McpProductionGuard.class',
    'static/infrastructure-console/index.html',
  ]) {
    assert.ok(ci.includes(entry), `ci.yml 缺少 jar 条目 ${entry}`);
    assert.ok(preflight.includes(entry), `preflight 缺少 jar 条目 ${entry}——两边清单必须一致`);
  }
});

test('package.json 暴露了 preflight 入口', () => {
  assert.ok(pkg.scripts['preflight:ci'], '缺少 npm run preflight:ci');
  assert.ok(pkg.scripts['preflight:ci:fast'], '缺少快速版 preflight:ci:fast（跳过 backend）');
  assert.ok(
    existsSync(join(CONSOLE, 'scripts', 'preflight-ci.mjs')),
    'preflight-ci.mjs 文件不存在',
  );
});

test('README 的构建段落提到 preflight（否则没人知道有这工具）', () => {
  for (const doc of ['README.md', 'README_EN.md']) {
    const text = readFileSync(join(REPO, doc), 'utf8');
    assert.match(
      text,
      /preflight/i,
      `${doc} 没有提到 CI 本地预演——推送前没人会想起来跑它`,
    );
  }
});
}

/**
 * **console 产物只构建一次**（2026-11-16）。
 *
 * <h3>为什么**
 * 此前 `console`、`jar-contract`、`demo-host`、`backend` 四个作业各自跑一遍
 * `npm ci`（≈15s）+ `vite build`（≈10s），同一份产物在 CI 里被构建四次。
 * 现在改成：`console` 作业构建并上传 `console-dist`，其余作业下载复用；
 * `backend` 作业只跑测试不打包，连产物都不需要（产物存在性由 `jar-contract`
 * 对**真 jar** 断言）。
 *
 * <h3>钉什么**
 * <ol>
 *   <li>`console` 作业必须上传 `console-dist`；</li>
 *   <li>`jar-contract` / `demo-host` 必须 `needs: console` 且下载 `console-dist`；</li>
 *   <li>这两个作业**不得**再各自出现 `npm ci`（重复构建的直接征兆）；</li>
 *   <li>`backend` 作业的 mvn 命令必须带 `-Dconsole.assets.require=false`。</li>
 * </ol>
 */
{
  const here = dirname(fileURLToPath(import.meta.url));
  const repo = join(here, '..', '..', '..');
  const ciText = readFileSync(join(repo, '.github', 'workflows', 'ci.yml'), 'utf8');

  /** 按 job 切分（顶层两格缩进 key）。 */
  const splitJobs = (yaml) => {
    const lines = yaml.replace(/\r\n/g, '\n').split('\n');
    const out = [];
    let current = null;
    let start = -1;
    lines.forEach((line, index) => {
      const m = /^ {2}([a-z][a-z0-9-]*):\s*$/.exec(line);
      if (m) {
        if (current) out.push({ name: current, text: lines.slice(start, index).join('\n') });
        current = m[1];
        start = index;
      }
    });
    if (current) out.push({ name: current, text: lines.slice(start).join('\n') });
    return out;
  };

  const allJobs = splitJobs(ciText);
  const textOf = (name) => (allJobs.find((j) => j.name === name) || { text: '' }).text;
  /** 去掉注释（整行注释 + 行尾注释）后的「实际命令」文本。 */
  const codeOf = (name) => textOf(name)
    .split(String.fromCharCode(10))
    .filter((line) => !/^\s*#/.test(line))
    .map((line) => line.replace(/\s+#.*$/, ''))
    .join(String.fromCharCode(10));

  test('console 作业共享 console-dist 产物', () => {
    const text = textOf('console');
    assert.match(text, /upload-artifact|actions\/cache\/save/, 'console 作业没有共享产物——下游只能各自重建');
    assert.match(text, /(?:name|key):\s*console-dist/, '共享键/产物名必须以 console-dist 开头（下游按此名复用）');
  });

  for (const name of ['jar-contract', 'demo-host']) {
    test(name + ' 复用 console 产物（needs + cache/artifact restore），不自建前端', () => {
      const text = textOf(name);
      assert.match(text, /needs:\s*console/, name + ' 未声明 needs: console');
      assert.match(text, /download-artifact|actions\/cache\/restore/, name + ' 没有复用 console 产物');
      assert.match(text, /(?:name|key):\s*console-dist/, name + ' 复用的产物/缓存键名不是 console-dist');
      assert.doesNotMatch(codeOf(name), /npm ci/, name + ' 又在跑 npm ci——重复构建前端（每次白花 15s）');
    });
  }

  test('backend 作业显式豁免产物校验（另有作业对真 jar 断言）', () => {
    const text = textOf('backend');
    assert.match(
      text,
      /-Dconsole\.assets\.require=false/,
      'backend 作业应豁免 console 产物校验，否则为满足它要先构建前端（白花 35-40s）',
    );
    assert.doesNotMatch(codeOf('backend'), /npm ci/, 'backend 作业不需要 npm ci（不打包、不构建前端）');
  });
}
}

// ── 原 backendLogCaptureIsolation.test.ts ────────────────────────────
{
/**
 * 测试日志捕获的**隔离守卫**（2026-11-14）。
 *
 * <h3>它守的是一次真实的、代价很高的红</h3>
 * 后端全量跑时 `DefaultNacosDataPlaneClientTest` 与 `ElasticsearchResourceScannerTest` 各红 1 条，
 * 而**单独跑这两个类全绿**。诊断探针打出的实际状态是：
 *
 * ```
 * PROBE level=null effective=WARN additive=false appenders=true captured=0
 * ```
 *
 * 根因不是 appender 污染，而是 **级别**：全量跑时某个 Spring 上下文测试把 root 抬到了 WARN，
 * 于是 `log.info(...)` 在**源头**就被过滤掉，appender 一个事件都收不到。
 * 这类红的特征是「全量红、单跑绿、与被测代码无关」，最容易被误读成偶发，
 * 然后教人「重跑一次就好」——那才是真正的损失。
 *
 * <h3>本守卫钉四条</h3>
 * 1. 测试类里**不得再复制** `TestLogCapture` 私有实现（必须用共享的一份）；
 * 2. 共享实现必须**自己把级别设到 TRACE**（只挂 appender 不够）；
 * 3. 必须关掉 additivity，且 `close()` 幂等并**原样还原**级别与 additivity；
 * 4. 不得手工 `addAppender` + 不设级别（这是同款隐患）。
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
const TEST_ROOT = join(REPO_ROOT, 'infrastructure-spring-boot-starter', 'src', 'test', 'java');
const SHARED = join(TEST_ROOT, 'io', 'github', 'dengmeiluan', 'testing', 'LogCapture.java');

/** 递归列出所有 .java 测试源。 */
function javaFiles(dir) {
  const out = [];
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry);
    if (statSync(full).isDirectory()) {
      out.push(...javaFiles(full));
    } else if (entry.endsWith('.java')) {
      out.push(full);
    }
  }
  return out;
}

test('不得在测试类里复制私有 TestLogCapture（共享 logger 上会互相污染）', () => {
  const offenders = [];
  for (const file of javaFiles(TEST_ROOT)) {
    // 共享实现自身不算拷贝。守卫第一版没跳过它，把共享实现报成了「拷贝」——误报。
    if (file === SHARED) continue;
    const source = readFileSync(file, 'utf8');
    if (/class TestLogCapture\b/.test(source)) {
      offenders.push(file.slice(TEST_ROOT.length + 1).replace(/\\/g, '/'));
    }
  }
  assert.deepEqual(
    offenders,
    [],
    `这些测试类各带一份 TestLogCapture 私有拷贝（共享 logger 上会互相污染，导致无关的随机红）：\n${offenders.join('\n')}`,
  );
});

test('共享实现必须自己管级别（只挂 appender 收不到任何东西）', () => {
  assert.ok(existsSync(SHARED), '缺少共享实现 testing/LogCapture.java');
  const source = readFileSync(SHARED, 'utf8');
  assert.match(source, /setLevel\(Level\.TRACE\)/, '分享捕获器必须自己把 level 设到 TRACE');
  assert.match(source, /previousLevel/, '关闭时必须还原原 level，不能把别的测试的配置改坏');
});

test('共享实现：关 additivity + close 幂等', () => {
  const source = readFileSync(SHARED, 'utf8');
  assert.match(source, /setAdditive\(false\)/, '必须关掉 additivity，否则事件会继续往父 logger 传');
  assert.match(source, /if \(closed\)/, 'close() 必须幂等（重复关闭不得影响别人的 appender）');
  assert.match(source, /logger\.setAdditive\(previousAdditive\)/, '关闭时必须还原 additivity');
});

test('手工 addAppender 必须同时管级别（否则 root 被抬到 WARN 时捕获为空）', () => {
  // 2026-11-14：这条初版是「一律禁止手工 addAppender」，实测发现仓里还有 8 处这样的用法，
  // 它们**当时能过**只是因为 root 恰好还是 INFO —— 一旦执行顺序变化就会突然红。
  //
  // 修法选择：**不改结构，只补级别**。每处的 appender 变量名、teardown、断言方式都不同，
  // 一轮里做 8 次结构改写风险远高于收益；补级别是最小充分修法——它直接消除隐患，
  // 且不改任何现有语义。8 处已全部补上 `setLevel` + teardown 还原，所以上限收到 0。
  // 判定方式：**逐挂载点**检查，而不是「文件里出现过 setLevel 就算」。
  // 第一版按文件判，结果删掉某一处的 setLevel 守卫仍然绿（同文件里的还原语句 setLevel(__prevLevel)
  // 让它误以为「管了级别」）——**守卫的判定粒度不对，就等于没守**。
  const offenders = [];
  for (const file of javaFiles(TEST_ROOT)) {
    if (file === SHARED) continue;
    const lines = readFileSync(file, 'utf8').split('\n');
    if (readFileSync(file, 'utf8').includes('LogCapture.of(')) continue; // 复用共享实现即合规

    lines.forEach((line, index) => {
      if (!/\.addAppender\(/.test(line)) return;
      // 检查**挂载点前后 12 行**内是否有一次「放宽级别」的调用。
      // 第一版只向前看：而实际写法是「addAppender 之后紧接着 setLevel」，
      // 于是 9 处全部误报成「挂载前未见放宽级别」——**方向错了，守卫就把正确代码报成错的**。
      const window = lines.slice(Math.max(0, index - 12), index + 13).join('\n');
      const manages = /\.setLevel\((?:[^)]*\.)?(?:TRACE|DEBUG|INFO|ALL)\)/.test(window);
      if (!manages) {
        offenders.push(`${file.slice(TEST_ROOT.length + 1).replace(/\\/g, '/')}:${index + 1}（挂载点附近未见放宽级别）`);
      }
    });
  }
  assert.deepEqual(
    offenders,
    [],
    `这些文件手工 addAppender 但没管级别或没还原——root 被抬到 WARN 时捕获为空，\n`
      + `或把 TRACE 留给后面的测试：\n${offenders.join('\n')}`,
  );
});
}

// ── 原 selfContainedBuild.test.ts ────────────────────────────
{
/**
 * **「clone 即可构建」这条承诺的自包含性守卫**（2026-11-14）。
 *
 * <h3>为什么需要</h3>
 * README 对外写着「依赖全部来自 Maven Central，clone 下来就能 `mvn clean test`」。
 * 这句话有两种失败方式：
 * <ol>
 *   <li>**依赖私有仓库** → 外人 clone 后解析失败；</li>
 *   <li>**构建依赖未入库的产物**（如 console 的 `node_modules` 或 `static/` 下的构建输出）
 *       → 外人 clone 后构建失败。本仓**故意**不把 console 产物入库，所以必须保证
 *       构建链自己会先生成它们。</li>
 * </ol>
 * 两者都不会在开发者本机暴露（缓存都在），所以只能靠结构性检查 + 干净 clone 实跑。
 *
 * <h3>本守卫钉什么（结构性，秒级）</h3>
 * 1. pom 里不得有 `<repositories>`（第 2 种失败方式的源头）；父 POM 必须是公共坐标；
 * 2. 构建链必须有「先生成 console 产物」的机制（exec-maven-plugin + antrun 校验成对存在）；
 * 3. console 的 `package-lock.json` 必须入库（`npm ci` 依赖它）；
 * 4. 验证脚本本身必须存在且可在 npm 里调用。
 *
 * <p>真正的端到端验证是 `npm run verify:clean-clone`（12 项，git clone 到临时目录 +
 * 独立 Maven 本地仓 + 完整测试）。本守卫是它的**秒级替身**，每次跑测试都会执行。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const STARTER = join(CONSOLE, '..');
const REPO = join(STARTER, '..');

const pom = readFileSync(join(STARTER, 'pom.xml'), 'utf8');
const pkg = JSON.parse(readFileSync(join(CONSOLE, 'package.json'), 'utf8'));

test('pom 不得声明私有 <repositories>（否则外人 clone 后解析失败）', () => {
  assert.doesNotMatch(
    pom,
    /<repositories>/,
    'pom 里出现了 <repositories>——依赖必须全部走 Maven Central，否则 clone 即可构建的承诺失效',
  );
});

test('父 POM 必须是公共坐标', () => {
  assert.match(pom, /<groupId>org\.springframework\.boot<\/groupId>/);
  assert.match(pom, /<artifactId>spring-boot-starter-parent<\/artifactId>/);
});

test('构建链必须有「先生成 console 产物」的机制（本仓故意不入库产物）', () => {
  // exec-maven-plugin 负责在 generate-resources 阶段跑 npm run build
  assert.match(pom, /exec-maven-plugin/, '缺少 exec-maven-plugin——console 产物将无人生成');
  assert.match(pom, /console\.build\.skip/, '缺少 console.build.skip 开关（CI 预构建时要能跳过）');
  // antrun 负责校验产物存在，防打出无 console 的空 jar
  assert.match(pom, /maven-antrun-plugin/, '缺少 antrun 校验——可能打出无 console 的空 jar');
  assert.match(
    pom,
    /index\.html/,
    'antrun 必须校验 index.html 存在，否则空 jar 能通过构建',
  );
});

test('console 的 package-lock.json 已入库（npm ci 的硬前提）', () => {
  assert.ok(
    existsSync(join(CONSOLE, 'package-lock.json')),
    '缺少 package-lock.json——干净 clone 后 npm ci 会失败',
  );
});

test('干净 clone 验证脚本存在且可通过 npm 调用', () => {
  assert.ok(
    existsSync(join(CONSOLE, 'scripts', 'verify-clean-clone.mjs')),
    '缺少 verify-clean-clone.mjs',
  );
  assert.ok(
    pkg.scripts['verify:clean-clone'],
    'package.json 没有暴露 verify:clean-clone——没人会想起来跑它',
  );
});

test('console 产物与 node_modules 不得入库（否则 clone 体积与脏 diff）', () => {
  const gitignore = readFileSync(join(REPO, '.gitignore'), 'utf8');
  assert.match(gitignore, /node_modules\//, '.gitignore 必须排除 node_modules');
  assert.match(
    gitignore,
    /static\/infrastructure-console\//,
    '.gitignore 必须排除 console 构建产物',
  );
});

/**
 * **打包必须清掉「上一代」console 产物**（2026-11-16 实测缺陷）。
 *
 * <h3>缺陷实录</h3>
 * Vite 产物带内容哈希（`index-DANsWrQF.js`）。`emptyOutDir: true` 只清**源目录**，
 * 而 `process-resources` 把源目录**叠加**拷进 `target/classes`——旧哈希文件不会被删。
 * 于是不带 `clean` 的 `mvn package/install` 会把历代产物一起打进 jar：
 * 实测已发布的 2.0.99 jar 里同一个页面有 **3 份 chunk**，白占 0.75MB，
 * 且 `jar-contract` 只断言「产物在包内」，查不出这种残留。
 *
 * <h3>修法</h3>
 * pom 在 `prepare-package` 阶段先删 `target/classes/static/infrastructure-console`，
 * 再从源目录整目录重拷——jar 内容永远等于「当前这一份源产物」，不依赖人记得 `clean`。
 *
 * <h3>钉什么</h3>
 * 该 execution 必须存在且包含 delete + copy 两个动作。删了这步，脏产物会悄悄回流。
 */
test('pom 在 prepare-package 清掉上一代 console 产物（防历代产物打进 jar）', () => {
  const pom = readFileSync(join(REPO, 'infrastructure-spring-boot-starter', 'pom.xml'), 'utf8');
  const block = /<id>purge-stale-console-assets<\/id>[\s\S]{0,1200}?<\/execution>/.exec(pom);
  assert.ok(block, 'pom 缺少 purge-stale-console-assets —— 不带 clean 打包会把历代 console 产物打进 jar');
  assert.match(block[0], /<phase>prepare-package<\/phase>/, '该清理必须发生在打包前（prepare-package）');
  assert.match(block[0], /<delete\s+dir=/, '缺少 delete：旧哈希产物不会被删掉');
  assert.match(block[0], /<copy\s+todir=/, '缺少 delete 之后的 copy：产物会被删空');
});
}

// ── 原 storageSplitContract.test.ts ────────────────────────────
{
// 第四十四轮（2026-09-07 可视化轴第三批）：存储分布占比条契约。
// TABLE 概览（数据大小/索引大小）与 DATABASE 汇总（数据体量/索引体量）成对
// 出现时，KV 下方补双色堆叠条；逆解析只对齐服务端 formatBytes 固定输出形态
// （二进制单位），图例仍用服务端原文——客户端只做占比编码不做重新格式化。

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('byte size parser round-trips server formatBytes output exactly', () => {
  // 二进制进位固定形态：<x> B（整数）/ %.1f <unit>（Locale.ROOT）
  assert.equal(parseByteSizeText('832 B'), 832);
  assert.equal(parseByteSizeText('0 B'), 0);
  assert.equal(parseByteSizeText('1.0 KiB'), 1024);
  assert.equal(parseByteSizeText('15.0 MiB'), 15 * 1024 ** 2);
  assert.equal(parseByteSizeText('1.7 GiB'), Math.round(1.7 * 1024 ** 3));
  assert.equal(parseByteSizeText('2.2 TiB'), Math.round(2.2 * 1024 ** 4));
  // 十进制单位/占位/截断形态不认识——诚实降级
  assert.equal(parseByteSizeText('1.7 GB'), null);
  assert.equal(parseByteSizeText('—'), null);
  assert.equal(parseByteSizeText('1,234'), null);
  assert.equal(parseByteSizeText('12（已截断）'), null);
  assert.equal(parseByteSizeText(undefined), null);
});

test('storage split pairs data/index from both label families', () => {
  const tableOverview = storageSplitOf([
    { label: '行数', value: '14,238,263' },
    { label: '数据大小', value: '1.7 GiB' },
    { label: '索引大小', value: '2.2 GiB' },
    { label: '总大小', value: '3.9 GiB' },
  ]);
  assert.ok(tableOverview);
  assert.equal(tableOverview.dataBytes, Math.round(1.7 * 1024 ** 3));
  assert.equal(tableOverview.indexBytes, Math.round(2.2 * 1024 ** 3));
  assert.equal(tableOverview.dataText, '1.7 GiB');

  const databaseSummary = storageSplitOf([
    { label: '表数量', value: '15' },
    { label: '数据体量', value: '16.2 GiB' },
    { label: '索引体量', value: '512.0 MiB' },
  ]);
  assert.ok(databaseSummary);

  // 缺边/不可逆解析/空——诚实降级不画
  assert.equal(storageSplitOf([{ label: '数据大小', value: '1.7 GiB' }]), null);
  assert.equal(storageSplitOf([
    { label: '数据大小', value: '1.7 GiB' },
    { label: '索引大小', value: '—' },
  ]), null);
  assert.equal(storageSplitOf([]), null);
  assert.equal(storageSplitOf(null), null);
});

test('renderer gates the bar on paired+nonzero split and keeps legend raw text', () => {
  const src = normalized(rendererSource);
  // KV 下方条件渲染：成对且总量>0（0 字节表无分布信息，诚实不画）
  assert.ok(src.includes('{split && split.dataBytes + split.indexBytes > 0 ? <StorageSplitBar split={split} /> : null}'));
  // 图例用服务端原文（客户端不重新格式化）
  assert.ok(src.includes('{split.dataLabel} {split.dataText}'));
  assert.ok(src.includes('{split.indexLabel} {split.indexText}'));
  // 悬停给索引占比
  assert.ok(src.includes('索引占比'));
  // 不干扰既有复制/sparkline（2026-12-08：KV 升级为 KPI 指标带 + ConsoleTable 属性表，白名单按需复制）
  assert.ok(src.includes('<KeyValueList'));
  assert.ok(src.includes('isCopyWorthyEntry(entry.label, entry.displayValue)'));
  assert.ok(src.includes('onCopy={() => onCopy(entry.displayValue, entry.label)}'));
  assert.ok(src.includes('series.length >= 2 ? <TrendSparkline'));
});

test('storage split css: dual-color stack with legend dots on tokens', () => {
  assert.ok(cssSource.includes('.infra-storage-split-bar {'));
  assert.ok(cssSource.includes('.infra-storage-split-data {'));
  assert.ok(cssSource.includes('background: var(--qh-primary);'));
  assert.ok(cssSource.includes('.infra-storage-split-index {'));
  assert.ok(cssSource.includes('background: var(--qh-warning);'));
  assert.ok(cssSource.includes('.infra-storage-split-legend {'));
});
}

// ── 原 productionDomainConsistency.test.ts ────────────────────────────
{
/**
 * **生产域判定的前后端一致性守卫**（2026-11-14）。
 *
 * <h3>为什么要这条</h3>
 * 后端在这一概念上有三份实现、三种判据（`InfrastructureExportPolicy` fail-closed 白名单 /
 * `McpProductionGuard` 白名单 / `InfrastructureConnectionHealth` 只比枚举），
 * 其中最后一处漏判 `staging` / `prod1`，导致「生产域 + 未验证 → 要求只读预检」的闸门被静默跳过。
 *
 * 前端同样有两份，都还是**旧枚举** `['prd','prod','production']`：
 * <ul>
 *   <li>`connectionsView.isProductionConnection` —— 控制「禁止写入 / 只读观测」徽标，
 *       以及 `hasUsablePermissionProof`（生产连接必须持有未过期的仅观察权证明）；</li>
 *   <li>`connectionCapabilities.isProductionEnvironment` —— 控制 KPI 生产计数、
 *       抽屉里的生产只读提示、Redis 探活的生产门控。</li>
 * </ul>
 *
 * 判错在前端**不是纯展示问题**：`hasUsablePermissionProof` 让生产连接必须持有未过期的
 * 仅观察权证明才能「直接使用」——把 `staging` 判为非生产，就等于让它**跳过这个前置条件**。
 *
 * <h3>本守卫钉什么</h3>
 * 1. 前端**只有一处**判定实现（两份会漂移）；
 * 2. 判据是 fail-closed 白名单（测试环境白名单之外一律生产），与后端 `EnvironmentDomains` 同向；
 * 3. 空白/缺失一律按生产（fail-closed 的核心一条）。
 */
const view = readFileSync(
  new URL('../src/features/connections/connectionsView.ts', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');
const capabilities = readFileSync(
  new URL('../src/features/connections/connectionCapabilities.ts', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n');

test('前端只允许一处生产域判定（两份必然漂移）', () => {
  const definitions = [];
  if (/const PRODUCTION_ENVIRONMENTS\s*=/.test(view)) definitions.push('connectionsView.ts');
  if (/const PRODUCTION_ENVIRONMENTS\s*=/.test(capabilities)) definitions.push('connectionCapabilities.ts');
  assert.deepEqual(
    definitions,
    [],
    `这些文件各自定义了生产环境枚举（应统一到一处 fail-closed 实现）：\n${definitions.join('\n')}`,
  );
});

test('生产域判定：白名单之外一律生产，空白由调用方单独处理', () => {
  const domains = readFileSync(
    new URL('../src/features/connections/environmentDomains.ts', import.meta.url),
    'utf8',
  ).replace(/\r\n/g, '\n');

  // 1) 白名单：只有这几个是测试
  assert.match(domains, /TEST_ENVIRONMENTS/, '缺少测试环境白名单');
  for (const name of ['dev', 'qa', 'uat']) {
    assert.ok(domains.includes(`'${name}'`), `测试白名单必须包含 ${name}`);
  }

  // 2) **白名单之外一律生产** —— 这是本条守卫的实质：
  //    历史上前端只认 ['prd','prod','production']，staging / prod1 被判非生产，
  //    于是跳过「生产连接必须持有未过期仅观察权证明」这个前置条件。
  assert.match(
    domains,
    /return !TEST_ENVIRONMENTS\.has\(value\);/,
    '生产判定的实质必须是「不在测试白名单里」，而不是枚举命中',
  );
  assert.doesNotMatch(
    domains,
    /PRODUCTION_ENVIRONMENTS\s*=/,
    '不得再出现生产枚举——枚举必然漏判未知名字',
  );

  // 3) 空白是**第三档**：既不冒充生产也不冒充测试，由调用方按需组合。
  //    这是与后端有意的差别（后端 null 算生产，因为那里的后果是「能不能写」；
  //    前端 null 若算生产，会让大量未标环境的记录显示「生产·禁止写入」并禁用探活）。
  assert.match(domains, /export const isUnknownEnvironment/, '缺少「环境未知」这一档的显式表达');
  assert.match(domains, /fail-closed/, '注释必须写清 fail-closed 方向及其边界');
});

test('三档分类互斥且完整：每个环境恰好落入 unknown / test / production 之一', () => {
  // 这一条比「判据对不对」更根本：三档只要不互斥，就一定有人在某个分支里
  // 同时命中两个分类，而那种 bug 表现为「徽标和探活按钮互相矛盾」。
  const samples = [
    'prod', 'prd', 'production', 'PROD', ' Prod ', 'staging', 'prod1', 'gray', 'mystery',
    'dev', 'qa', 'uat', 'DEV', 'Qa', '', '   ', null, undefined,
  ];
  for (const sample of samples) {
    const hits = [
      isUnknownEnvironment(sample),
      isTestDomain(sample),
      isProductionDomain(sample),
    ].filter(Boolean).length;
    assert.equal(hits, 1, `「${String(sample)}」落入了 ${hits} 个分类（必须恰好 1 个）`);
  }
});

test('历史漏判的名字现在都算生产（staging / prod1 / gray / 未知）', () => {
  for (const environment of ['staging', 'prod1', 'prd2', 'gray', 'live', 'mystery-env']) {
    assert.equal(
      isProductionDomain(environment),
      true,
      `「${environment}」必须算生产——旧枚举 C2 漏判它，会让它跳过「生产连接必须持有仅观察权证明」`,
    );
  }
});

test('测试白名单精确：只有 dev / qa / uat', () => {
  for (const environment of ['dev', 'qa', 'uat', 'DEV', 'Qa', ' UAT ']) {
    assert.equal(isTestDomain(environment), true, `「${environment}」应为测试域`);
    assert.equal(isProductionDomain(environment), false);
  }
  // 带分隔符的写法**不**在整串白名单内 → 属生产域（与后端 EnvironmentDomains 同语义）
  for (const environment of ['intl-qa', 'cn-uat', 'qa2', 'uat_2']) {
    assert.equal(
      isProductionDomain(environment),
      true,
      `「${environment}」不在整串白名单内 → 生产域（fail-closed 方向）`,
    );
  }
});
}

// ── 原 componentCallSites.test.ts ────────────────────────────
{
/**
 * 2026-11-13：工具栏调用点改成 `<ToolbarFilters {...toolbarProps} />` —— 属性名不再出现在 JSX 上，
 * 而是由 `useConnectionToolbarProps` 组装。所以守卫要比对的是「装配处传的字段」，
 * 不是「调用点写了几个 =」。这里同时抓两处并求并集：
 *   - 页面调用点上**显式**写的属性（插槽）；
 *   - 装配 hook 的 return 对象里的字段（`useConnectionToolbarProps`）。
 * 断言语义不变：契约里的每一项都必须在这两处之一出现。
 */
function assembledProps(file) {
  const text = readFileSync(file, 'utf8');
  const start = text.indexOf('return useMemo<ToolbarFiltersProps>(() => ({');
  if (start < 0) return [];
  const bodyStart = text.indexOf('({', start) + 2;
  let depth = 1;
  let end = bodyStart;
  for (let i = bodyStart; i < text.length; i += 1) {
    if (text[i] === '{') depth += 1;
    if (text[i] === '}') {
      depth -= 1;
      if (depth === 0) { end = i; break; }
    }
  }
  // 装配对象里既有 `xxx:` 也有 ES6 简写 `xxx,`——**两种都得算**。
  // 第一版只抓 `^\s{4}(name):`，把 23 个简写字段全漏了，于是报「漏传了 23 项」：
  // 页面是清白的，是守卫的读取口径太窄。（与上一轮「越界读取」是同一类错误的另一面：读取不全。）
  const shorthand = [...text.slice(bodyStart, end).matchAll(/^\s{4}([A-Za-z_][\w]*),\s*$/gm)]
    .map((m) => m[1]);
  const explicit = [...text.slice(bodyStart, end).matchAll(/^\s{4}([A-Za-z_][\w]*):/gm)]
    .map((m) => m[1]);
  return [...explicit, ...shorthand];
}


/**
 * 调用点 → 契约 守卫（2026-11-13）。
 *
 * <h3>它补的是上一轮留下的洞</h3>
 * 上一轮把 `ToolbarFilters` 的 41 个 `any` 冻结成了类型契约。但**类型只保证「传的东西对」**，
 * 保证不了「该传的都传了」：页面少传一个回调时 TypeScript 仍然通过（传 undefined 在 JSX 里合法），
 * 直到运行时才炸。本守卫把每个调用点**实际传的属性名**抓出来，与契约比对：
 * 少一个就红，多一个（契约里没有的名字）也红——后者意味着契约漏登记了。
 *
 * <h3>为什么用 TypeScript 编译器 API 而不是正则</h3>
 * JSX 属性值里有对象字面量、箭头函数、嵌套组件，正则一定会被某个 `/>` 或 `}` 骗到
 * （我第一版正则只抓到 1 个属性名，实际是 41 个）。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE_ROOT = resolve(HERE, '..');
const PAGE = join(CONSOLE_ROOT, 'src/features/connections/ConnectionsToolbar.tsx');
const BATCH_PAGE = join(CONSOLE_ROOT, 'src/features/connections/ConnectionsBatchActions.tsx');
/** 连带读取调用点所在的下沉模块：组件可能在页面里，也可能在页面挂载的区域壳里。 */
const REGION = join(CONSOLE_ROOT, 'src/features/connections/ConnectionTableRegion.tsx');

function parseFile(file) {
  const text = readFileSync(file, 'utf8');
  return { text, sf: ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX) };
}

/** 抓某个文件里某组件所有调用点实际传的属性名。 */
function callSitePropsIn(parsed, tagName) {
  const found = [];
  const visit = (node) => {
    if (ts.isJsxElement(node) || ts.isJsxSelfClosingElement(node)) {
      const opening = ts.isJsxElement(node) ? node.openingElement : node;
      if (opening.tagName.getText(parsed.sf) === tagName) {
        found.push(opening.attributes.properties
          .filter((property) => ts.isJsxAttribute(property))
          .map((property) => property.name.getText(parsed.sf)));
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(parsed.sf);
  return found;
}

/**
 * 读契约里声明的属性名——**只取主接口体内**，不跨出到相邻的类型声明。
 *
 * 第一版用 `/^\s{2}(name)\??:/gm` 全文文件扫，把 `ConnectionSelectOption` 的
 * `label` / `value` 也当成 ToolbarFilters 的必填项，于是守卫报「漏传了 label, value」——
 * 页面其实是干净的（那两项不是它的 props）。**守卫越界读取，就会造出自己的误报。**
 */
function contractProps(file, interfaceName) {
  const text = readFileSync(join(CONSOLE_ROOT, file), 'utf8');
  const start = text.indexOf(`export interface ${interfaceName} {`);
  assert.ok(start >= 0, `契约里找不到 interface ${interfaceName}`);
  // 从接口开始花括号起，数括号找到它的闭合位置（接口体内可能有嵌套对象类型）
  let depth = 0;
  let bodyStart = -1;
  let body = '';
  for (let i = start; i < text.length; i += 1) {
    const char = text[i];
    if (char === '{') {
      depth += 1;
      if (depth === 1 && bodyStart < 0) {
        bodyStart = i + 1;
      }
    } else if (char === '}') {
      depth -= 1;
      if (depth === 0) {
        body = text.slice(bodyStart, i);
        break;
      }
    }
  }
  // 只认**顶层**成员：缩进两空格 + 名字 + 可选 `?` + 冒号
  return [...body.matchAll(/^\s{2}([A-Za-z_][\w]*)\??:\s/gm)].map((match) => match[1]);
}

const CASES = [
  {
    component: 'ToolbarFilters',
    contractFile: 'src/features/connections/toolbarFiltersProps.ts',
    interfaceName: 'ToolbarFiltersProps',
    files: [PAGE],
  },
];

for (const { component, contractFile, interfaceName, files } of CASES) {
  test(`${component}：调用点必须把契约里的每一项都传（少传 = 运行时才炸）`, () => {
    const sites = files.flatMap((file) => callSitePropsIn(parseFile(file), component));
    assert.equal(sites.length, 1, `${component} 应有一处调用`);
    const declared = new Set(contractProps(contractFile, interfaceName));
    // 装配 hook 的字段 + 调用点显式属性 一起算（spread 之后属性名不再出现在 JSX 上）
    const passed = new Set([
      ...sites[0],
      ...assembledProps(join(CONSOLE_ROOT, 'src/hooks/useConnectionToolbarProps.ts')),
    ]);

    const missing = [...declared].filter((name) => !passed.has(name));
    const undeclared = [...passed].filter((name) => !declared.has(name));

    assert.deepEqual(missing, [], `${component} 调用点漏传了：${missing.join(', ')}`);
    assert.deepEqual(undeclared, [], `${component} 传了契约里没有的属性：${undeclared.join(', ')}——契约漏登记`);
  });
}

// 2026-11-13：表格与批量条随「表格区域壳」下沉到 ConnectionTableRegion —— 调用点搬到那里了，
// 守卫跟着搬，**上限不减**：迁移中掉参数必须照样红。
const SNELL_CASES = [
  { component: 'ConnectionsTable', file: REGION, minimum: 24 },
  { component: 'ConnectionBatchBar', file: BATCH_PAGE, minimum: 37 },
];

for (const { component, file, minimum } of SNELL_CASES) {
  test(`${component}：调用点传参数量下限（防止迁移中悄悄掉项）`, () => {
    const sites = callSitePropsIn(parseFile(file), component);
    assert.equal(sites.length, 1, `${component} 应有一处调用`);
    assert.ok(
      sites[0].length >= minimum,
      `${component} 传参从 ${minimum} 掉到 ${sites[0].length}——迁移中丢了参数`,
    );
  });
}
}
