import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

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
 * `mvn` 是否可用。GitHub CI 的 `console` job 只装 Node 不装 Maven，
 * 那里跑这两条会 ENOENT——**明确跳过而不是假绿或假红**。
 * 真正的 Maven 侧断言由 `backend` / `jar-contract` job 覆盖。
 */
const MAVEN_AVAILABLE = (() => {
  try {
    execFileSync('mvn', ['-v'], { stdio: 'pipe', timeout: 30_000, shell: process.platform === 'win32' });
    return true;
  } catch {
    return false;
  }
})();
const needsMaven = { skip: MAVEN_AVAILABLE ? false : '本机无 mvn（CI 的 console job 不装 Maven，由 backend job 覆盖）' };

/** 让 Maven 自己求出某个表达式（离线，失败则抛错）。 */
function mvnEvaluate(expression, extraArgs = []) {
  const output = execFileSync(
    'mvn',
    ['-o', '-q', 'help:evaluate', `-Dexpression=${expression}`, '-DforceStdout', ...extraArgs],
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
