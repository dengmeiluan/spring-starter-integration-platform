import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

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

  // console / mcp：同一组 node --test 目标
  assert.match(ci, /node --test tests\/\*\.test\.ts/);
  assert.match(preflight, /tests\/\*\.test\.ts|\.filter\(\(f\) => f\.endsWith\('\.test\.ts'\)\)/);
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
