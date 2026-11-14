// **ciContractTests 合集**（2026-11-16 合并）
//
// 由 2 个「无文档/脚本引用」的独立测试文件合并：
//   - ciJobPrerequisites.test.ts
//   - ciPreflightParity.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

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
  // mcp-parity：两边都跑同一个 toolContract
  assert.match(ci, /node --test tests\/toolContract\.test\.mjs/);
  assert.match(preflight, /tests\/toolContract\.test\.mjs/);

  // jar-contract：同样的关键类清单
  for (const entry of [
    'META-INF/spring.factories',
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

  test('console 作业上传 console-dist 产物', () => {
    const text = textOf('console');
    assert.match(text, /upload-artifact/, 'console 作业没有上传产物——下游只能各自重建');
    assert.match(text, /name:\s*console-dist/, '产物名必须是 console-dist（下游按此名下载）');
  });

  for (const name of ['jar-contract', 'demo-host']) {
    test(name + ' 复用 console 产物（needs + download-artifact），不自建前端', () => {
      const text = textOf(name);
      assert.match(text, /needs:\s*console/, name + ' 未声明 needs: console');
      assert.match(text, /download-artifact/, name + ' 没有下载 console 产物');
      assert.match(text, /name:\s*console-dist/, name + ' 下载的产物名不是 console-dist');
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
