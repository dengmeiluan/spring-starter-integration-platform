import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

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
