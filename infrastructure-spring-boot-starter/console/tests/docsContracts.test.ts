// docsContracts：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import { existsSync, readFileSync, statSync, readdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { execFileSync } from 'node:child_process';

// ── 原 docsConsistency.test.ts ────────────────────────────
{
/**
 * 发布就绪守卫：**文档说的事必须真的存在**。
 *
 * 2026-11-13 摊开检查时抓到三类「只有读者才会发现的错」：
 * 1. 交割文档列了一个**不在本仓的目录**（es-rebuild starter 在独立仓），接手人会去翻一个
 *    永远翻不到的路径；
 * 2. README 的依赖版本写着 `2.0.0.RELEASE`，而实际是 `2.0.99.RELEASE`——照抄就引不到；
 * 3. 一个文档链接指向**不存在的文件**（starter 侧 `docs/SPI-CONTRACT.md`，该文件在仓根）。
 *
 * 这三类都不会让构建失败，所以只能靠这条守卫。它随 `node --test tests/*.test.ts` 跑，
 * CI 的 console job 与 `jar-contract` job 都会覆盖到。
 */

const HERE = dirname(fileURLToPath(import.meta.url));

/**
 * 仓根：从**测试自身位置**逐级向上找 `CONTRIBUTING.md` 所在目录。
 *
 * 不写死 `'../../..'`：那样会把「相对深度」变成一个隐式契约，将来测试目录挪一层就全错，
 * 而报错会表现为「图片/文档都不存在」，看起来像文件丢了。按标记文件找根是自解释的。
 */
function findRepoRoot(start) {
  let current = start;
  for (let depth = 0; depth < 8; depth += 1) {
    if (existsSync(join(current, 'CONTRIBUTING.md'))) return current;
    const parent = dirname(current);
    if (parent === current) break;
    current = parent;
  }
  throw new Error(`找不到仓根（从 ${start} 向上未找到 CONTRIBUTING.md）`);
}

const REPO_ROOT = findRepoRoot(HERE);

const pom = readFileSync(join(REPO_ROOT, 'infrastructure-spring-boot-starter', 'pom.xml'), 'utf8');
const read = (relative) => readFileSync(join(REPO_ROOT, relative), 'utf8').replace(/\r\n/g, '\n');

/** pom 里声明的 artifact 版本（单一定义，文档必须与它一致）。 */
const pomVersion = /<artifactId>infrastructure-spring-boot-starter<\/artifactId>\s*<version>([^<]+)<\/version>/.exec(pom)[1];

const DOCS = [
  'README.md',
  'README_EN.md',
  'AGENTS.md',
  'CONTRIBUTING.md',
  // 2026-11-14：开源发布配套文档纳入同一守卫，否则新写的死链与旧版本号没人拦
  'CONTRIBUTORS.md',
  'docs/ARCHITECTURE.md',
  'docs/QUICKSTART.md',
  // 文档索引：首访入口，链接失效比正文档失效更致命（读者根本走不到正文档）
  'docs/README.md',
  'docs/SPI-CONTRACT.md',
  'infrastructure-spring-boot-starter/README.md',
  'infrastructure-spring-boot-starter/AGENTS.md',
  'docs/MCP.md',
  'infrastructure-demo-host/README.md',
  '_template/README.md',
];

test('文档里引用的 starter 版本与 pom 一致（写错版本 = 照抄引不到）', () => {
  const offenders = [];
  for (const doc of DOCS) {
    // 只查「坐标形态」：`group:artifact:version` 与 `<version>` 依赖片段
    for (const match of read(doc).matchAll(/infrastructure-spring-boot-starter:(\d+\.\d+\.\d+\.RELEASE)/g)) {
      if (match[1] !== pomVersion) offenders.push(`${doc}: 坐标里写 ${match[1]}`);
    }
    for (const match of read(doc).matchAll(
      /<artifactId>infrastructure-spring-boot-starter<\/artifactId>\s*<version>([^<]+)<\/version>/g,
    )) {
      if (match[1] !== pomVersion) offenders.push(`${doc}: 依赖片段里写 ${match[1]}`);
    }
  }
  assert.deepEqual(offenders, [], `pom 版本是 ${pomVersion}，但这些地方写了别的版本`);
  assert.match(pomVersion, /^\d+\.\d+\.\d+\.RELEASE$/, '版本形态必须是 x.y.z.RELEASE');
});

test('文档里每个相对链接都指向真实存在的文件', () => {
  const missing = [];
  for (const doc of DOCS) {
    const base = dirname(join(REPO_ROOT, doc));
    for (const match of read(doc).matchAll(/\]\(([^)\s]+)\)/g)) {
      const target = match[1];
      if (/^(https?:|mailto:|#)/.test(target)) continue;
      const path = target.split('#')[0];
      if (!path) continue;
      if (!existsSync(join(base, path))) missing.push(`${doc} -> ${target}`);
    }
  }
  assert.deepEqual(missing, [], '这些链接指向不存在的文件——读者点开就是死链');
});

test('文档提到的顶层目录必须真的存在（交割文档列不存在的目录 → 新人翻不到）', () => {
  // 只看反引号包裹的 `<name>-spring-boot-starter/` 形态——但两种**命名约定**不是声称：
  // 1. 占位示例（foo-…）；
  // 2. **更正行**：以 `>` 开头、且含「校正 / 不在本仓」的引用块——那里说明的是历史，
  //    不是当前目录表。按行判定而不是按前言区判定：前言区通常就是第一个二级标题之前，
  //    把更正块写进前言是正常排版。
  const PLACEHOLDERS = new Set(['foo-spring-boot-starter']);
  const CORRECTION = /^>\s.*(校正|不在本仓|独立仓)/;
  const declared = new Set();
  for (const doc of DOCS) {
    for (const line of read(doc).split('\n')) {
      if (CORRECTION.test(line)) continue;
      for (const match of line.matchAll(/`([a-z0-9-]+-spring-boot-starter)\//g)) {
        if (!PLACEHOLDERS.has(match[1])) declared.add(match[1]);
      }
    }
  }
  const missing = [...declared].filter(
    (name) => !statSync(join(REPO_ROOT, name), { throwIfNoEntry: false }),
  );
  assert.deepEqual(missing, [], `这些目录被文档声称为本仓所有，但不存在：${missing.join(', ')}`);
});

test('文档不得把包名写回内部组织坐标', () => {
  // 主机名（quotehub.innodealing.com 等）与业务标识（mysql_innodealing_conn）刻意保留，
  // 这里只禁「包名形态」的旧坐标——它是开源化的核心承诺。
  // 例外：**更正句**里提到旧坐标是必要的（「此前是 X，现在换成 Y」），把名字从文档里
  // 抹干净反而会让后来者不知道为什么换。识别方式：同段同时出现新坐标或「开源化」字样。
  const offenders = [];
  for (const doc of DOCS) {
    const paragraphs = read(doc).split(/\n\s*\n/);
    paragraphs.forEach((paragraph, index) => {
      if (!/com\.innodealing\./.test(paragraph)) return;
      const isCorrection = /io\.github\.dengmeiluan|开源化|此前是|已全量替换|开源第一件事/.test(paragraph);
      if (!isCorrection) offenders.push(`${doc}: 第 ${index + 1} 段`);
    });
  }
  assert.deepEqual(offenders, [], '包名又写回了内部坐标（com.innodealing.*），且不是更正说明');
});

test('签发件里必须只有一份仓库根标记（findRepoRoot 的前提）', () => {
  // 这条守的是本文件自己的假设：若将来在非仓根位置也放 CONTRIBUTING.md，
  // 上面的向上查找会停在错的层，而后果是「文档链接全部不存在」这种误导性报错。
  assert.ok(existsSync(join(REPO_ROOT, 'CONTRIBUTING.md')));
  assert.ok(existsSync(join(REPO_ROOT, 'infrastructure-spring-boot-starter', 'pom.xml')));
  assert.ok(existsSync(join(REPO_ROOT, '.github', 'workflows', 'ci.yml')));
});
}

// ── 原 docAnchorsContract.test.ts ────────────────────────────
{
/**
 * **文档锚点链接守卫**（2026-11-14）。
 *
 * <h3>为什么要这条</h3>
 * `docsConsistency` 已经检查「文件是否存在」，但**文件里的锚点不存在时它管不了**：
 * `CONTRIBUTING.md#8-前端结构债三类问题四种修法` 这种链接，文件在、点进去跳到页首，
 * 读者以为内容被删了。本轮就抓到一个：README 写「四种修法」，而 CONTRIBUTING 标题是
 * 「三种修法」——两边都"存在"，但链接是死的。
 *
 * <h3>规则</h3>
 * 把 GitHub 的标题转锚点规则实现一遍（小写、去标点、空格→连字符、中文保留），
 * 然后校验本仓文档里的每个 `文件#锚点` 链接都能在目标文件里找到对应标题。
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

/** GitHub 的标题转锚点规则（近似实现，覆盖本仓用到的字符集）。 */
function slugify(heading) {
  return heading
    .trim()
    .toLowerCase()
    // 去掉行内代码标记与加粗标记
    .replace(/[`*]/g, '')
    // 去掉除中文、字母、数字、空格、连字符以外的字符
    .replace(/[^\p{Script=Han}\w\s-]/gu, '')
    // 空格转连字符
    .replace(/\s+/g, '-');
}

/** 提取一个 md 文件里所有标题的锚点。 */
function anchorsOf(file) {
  const text = readFileSync(file, 'utf8').replace(/\r\n/g, '\n');
  return new Set(
    [...text.matchAll(/^#{1,6}\s+(.+)$/gm)].map((m) => slugify(m[1])),
  );
}

const DOCS = [
  'README.md',
  'README_EN.md',
  'CONTRIBUTING.md',
  'CONTRIBUTORS.md',
  'docs/QUICKSTART.md',
  // 2026-11-19：索引页漏在名单外，于是它写着「§8 三类问题、五条纪律」（当时已是九条）
  // 而下面那条一致性测试一直绿。**抓 stale 表述的守卫，必须扫到所有会提到它的文件**——
  // 索引页最该在内，因为它是别人第一眼看到的地方。
  'docs/README.md',
  'infrastructure-spring-boot-starter/README.md',
];

test('文档里的「文件#锚点」链接都指向真实存在的标题', () => {
  const offenders = [];
  for (const doc of DOCS) {
    const path = join(REPO_ROOT, doc);
    if (!existsSync(path)) continue;
    const text = readFileSync(path, 'utf8').replace(/\r\n/g, '\n');
    for (const match of text.matchAll(/\]\(([^)\s]*#[^)\s]+)\)/g)) {
      const target = match[1];
      const [filePart, anchor] = target.split('#');
      // 纯页内锚点 → 查自己
      const targetFile = filePart === '' ? path : join(dirname(path), filePart);
      if (!existsSync(targetFile)) continue; // 文件不存在由 docsConsistency 管
      const anchors = anchorsOf(targetFile);
      if (!anchors.has(anchor)) {
        offenders.push(`${doc} -> ${target}（目标文件里没有这个标题）`);
      }
    }
  }
  assert.deepEqual(offenders, [], `死锚点（点进去会跳到页首，读者以为内容被删了）：\n${offenders.join('\n')}`);
});

test('同一概念在不同文档里的叫法必须一致（本轮抓到的「三种 vs 四种」）', () => {
  // CONTRIBUTING 的章节标题是权威
  const contributing = readFileSync(join(REPO_ROOT, 'CONTRIBUTING.md'), 'utf8');
  const heading = /^## 8\.\s*(.+)$/m.exec(contributing);
  assert.ok(heading, 'CONTRIBUTING 缺少第 8 节标题');
  const canonical = heading[1].trim();

  // 其余文档提到这一节时，不该出现矛盾的计数
  const conflicting = [];
  // 权威标题里**同时**含有「三类问题」的「三」和「四条纪律」的「四」——
  // 用 `canonical.includes(数字)` 判断永远为真（"三" 也命中），**判据形同虚设**。
  // 必须精确取出标题里紧跟「种/条」的那个计数词，再比对。
  // 这是本仓第十二次「守卫读取口径」问题：读得不对，守卫看起来在工作。
  const canonicalCount = /[、,]\s*([一二三四五六七八九十\d]+)\s*[种条]/.exec(canonical);
  assert.ok(canonicalCount, `CONTRIBUTING 第 8 节标题里找不到形如「N 种/条」的计数：${canonical}`);
  const authoritative = canonicalCount[1];

  for (const doc of DOCS) {
    const path = join(REPO_ROOT, doc);
    if (!existsSync(path)) continue;
    const text = readFileSync(path, 'utf8');
    // 逐个「三类问题、N 种修法 / N 条纪律」形式的表述与权威计数比对
    for (const match of text.matchAll(/三类问题[、,]\s*([一二三四五六七八九十\d]+)\s*[种条]\s*[修纪]法?/g)) {
      if (match[1] !== authoritative) {
        conflicting.push(`${doc}: 「${match[0]}」但权威标题是「${canonical}」（N=${authoritative}）`);
      }
    }
  }
  assert.deepEqual(conflicting, [], `表述不一致：\n${conflicting.join('\n')}`);
});
}

// ── 原 docFreshness.test.ts ────────────────────────────
{
/**
 * **本仓不保留历史文档与一次性产物**（2026-11-16 政策变更）。
 *
 * <h3>为什么改**
 * 2026-11-15 这里钉的是「过时文档必须自带历史标注」——因为当时 `docs/` 里堆着
 * `HANDOFF-infra-2.0-rewrite.md`（记 2.0.0–2.0.7 状态，而当时版本已是 2.0.99），
 * 读者会把它当现状照抄。标注时效能缓解，但没解决问题：**文件仍在，噪声还在**。
 *
 * 2026-11-16 用户明确要求「历史文件和历史一次性产物无需保留」，于是按「只留常青文档」
 * 重新组织：交接材料、实施流水账、审计原始取证、按日期编号的计划稿全部删除，
 * 结论并入 `docs/` 的常青文档（架构 / 设计系统 / SPI 契约 / 验收 / 快速开始 / 索引）。
 *
 * <h3>本守卫钉什么**
 * <ol>
 *   <li>`docs/` 与 starter 的 `docs/` 下**不得**出现按日期编号或带 handoff/state 字样的文档
 *       ——历史稿一旦回流，就会重新变成「没人负责更新」的噪声；</li>
 *   <li>文档索引（`docs/README.md`）里提到的每一份 md 都必须真的存在
 *       ——索引指向空文件比没有索引更糟；</li>
 *   <li>索引**不得**再收录历史目录（`superpowers/`、`ux-audit/`、`history/`）。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const DOCS = join(REPO, 'docs');
const STARTER_DOCS = join(REPO, 'infrastructure-spring-boot-starter', 'docs');
const INDEX = join(DOCS, 'README.md');

/** 历史稿的文件名特征。 */
const HISTORICAL_NAME = [
  /\d{4}-\d{2}-\d{2}/, // 日期编号：2026-08-09-xxx.md
  /handoff/i, // 交接材料
  /^STATE-/i, // 实施流水账
  /-ledger\.md$/i, // 轮次账本
  /-inventory\.md$/i, // 一次性盘点
  /-proposal\.md$/i, // 一次性提案
];

/** 允许存在的常青文档白名单（新增常青文档请同步这里）。 */
const EVERGREEN = new Set([
  'README.md',
  'ARCHITECTURE.md',
  'DESIGN-SYSTEM.md',
  'QUICKSTART.md',
  'SPI-CONTRACT.md',
  'MCP.md',
  'FULL-STACK-AUDIT.md',
]);

const mdFiles = (dir) => readdirSync(dir).filter((f) => f.endsWith('.md') && statSync(join(dir, f)).isFile());

test('docs/ 下不得出现历史稿（日期编号 / handoff / STATE / 盘点 / 提案）', () => {
  const offenders = [];
  for (const dir of [DOCS, STARTER_DOCS]) {
    if (!existsSync(dir)) continue;
    for (const f of mdFiles(dir)) {
      if (EVERGREEN.has(f)) continue;
      if (HISTORICAL_NAME.some((re) => re.test(f))) offenders.push(join(dir, f).replace(REPO, ''));
    }
  }
  assert.deepEqual(
    offenders,
    [],
    '这些文件是历史稿/一次性产物，本仓不保留（结论请并入常青文档后删除）：\n  ' + offenders.join('\n  '),
  );
});

test('docs/ 下不得有历史子目录（superpowers / ux-audit / history / plans / specs）', () => {
  const banned = ['superpowers', 'ux-audit', 'history', 'plans', 'specs'];
  const found = [];
  for (const dir of [DOCS, STARTER_DOCS]) {
    if (!existsSync(dir)) continue;
    for (const name of readdirSync(dir)) {
      const p = join(dir, name);
      if (statSync(p).isDirectory() && banned.includes(name)) found.push(p.replace(REPO, ''));
    }
  }
  assert.deepEqual(found, [], '历史子目录应删除，其结论并入常青文档：\n  ' + found.join('\n  '));
});

test('文档索引提到的每份 md 都必须存在', () => {
  const index = readFileSync(INDEX, 'utf8').replace(/\r\n/g, '\n');
  const links = [...index.matchAll(/\]\(([^)#]+\.md)(?:#[^)]*)?\)/g)].map((m) => m[1]);
  const missing = [];
  for (const link of links) {
    if (/^https?:/.test(link)) continue;
    const resolved = join(DOCS, link);
    if (!existsSync(resolved)) missing.push(link);
  }
  assert.deepEqual(missing, [], 'docs/README.md 指向了不存在的文档：\n  ' + missing.join('\n  '));
});

test('文档索引不得再收录历史目录', () => {
  const index = readFileSync(INDEX, 'utf8');
  assert.doesNotMatch(
    index,
    /superpowers\/|ux-audit\/|history\//,
    'docs/README.md 又在收录历史目录了——本仓已决定不保留历史稿',
  );
});

test('docs/ 顶层文档数量保持精简（≤10 份）', () => {
  const count = mdFiles(DOCS).length;
  assert.ok(
    count <= 10,
    `docs/ 顶层已有 ${count} 份文档，超过 10 份说明又在堆积——请并入常青文档而不是新增文件`,
  );
});
}

// ── 原 documentedCommands.test.ts ────────────────────────────
{
/**
 * **README 里提到的命令必须真实存在**（2026-11-15）。
 *
 * <h3>为什么需要</h3>
 * README 里写着 `npm run xxx`、`node scripts/yyy.mjs`。这些是**读者会直接复制执行**的。
 * 命令不存在、脚本改名、参数变了——读者只会看到「command not found」，
 * 然后怀疑整个项目是不是坏的。
 *
 * 本仓已经踩过同类问题两次：
 * - `-Dconsole-build-skip=true` 参数名写错（真实是 `console.build.skip`），被静默忽略；
 * - `cd ../` 少一层，导致 `MissingProjectException`。
 *
 * 两者都是「照着 README 做，第一步就挂」。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>README 里每个 `npm run <script>` 必须在 package.json 的 scripts 里存在；</li>
 *   <li>README 里每个 `node scripts/<file>.mjs` 必须真实存在；</li>
 *   <li>`npm run` 的提取必须用**完整名字**（含 `:`），否则会把 `design-review:sheet`
 *       截断成 `design` 造成误报——这是本守卫第一版的 bug。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const REPO = join(CONSOLE, '..', '..');

const pkg = JSON.parse(readFileSync(join(CONSOLE, 'package.json'), 'utf8'));
const scripts = new Set(Object.keys(pkg.scripts || {}));

/** 从文本里提取 `npm run <name>`。name 允许字母数字、连字符、冒号。 */
function extractNpmRun(text) {
  return [...new Set([...text.matchAll(/npm run ([a-z][a-z0-9:-]*)/gi)].map((m) => m[1]))];
}

/** 从文本里提取 `node scripts/<file>.mjs`。 */
function extractNodeScripts(text) {
  return [...new Set([...text.matchAll(/node\s+(scripts\/[a-z0-9-]+\.mjs)/gi)].map((m) => m[1]))];
}

const docs = {
  'README.md': readFileSync(join(REPO, 'README.md'), 'utf8'),
  'README_EN.md': readFileSync(join(REPO, 'README_EN.md'), 'utf8'),
  'docs/DESIGN-SYSTEM.md': readFileSync(join(REPO, 'docs', 'DESIGN-SYSTEM.md'), 'utf8'),
};

test('README 里每个 `npm run <script>` 都必须真实存在', () => {
  const offenders = [];
  for (const [name, text] of Object.entries(docs)) {
    for (const script of extractNpmRun(text)) {
      if (!scripts.has(script)) offenders.push(`${name}: npm run ${script}`);
    }
  }
  assert.deepEqual(
    offenders,
    [],
    '这些命令在文档里写了但 package.json 里没有——读者复制执行会 command not found：\n'
      + offenders.join('\n'),
  );
});

test('文档里每个 `node scripts/*.mjs` 都必须真实存在', () => {
  const offenders = [];
  for (const [name, text] of Object.entries(docs)) {
    for (const rel of extractNodeScripts(text)) {
      if (!existsSync(join(CONSOLE, rel))) offenders.push(`${name}: node ${rel}`);
    }
  }
  assert.deepEqual(
    offenders,
    [],
    '这些脚本在文档里被引用但文件不存在：\n' + offenders.join('\n'),
  );
});

test('提取逻辑必须取完整脚本名（含冒号），不能截断', () => {
  // 防本守卫自己退化：`design-review:sheet` 必须完整提取成 `design-review:sheet`
  const sample = 'npm run design-review:sheet 和 npm run preflight:ci:fast';
  const got = extractNpmRun(sample);
  assert.ok(
    got.includes('design-review:sheet'),
    '提取 `design-review:sheet` 失败（得到 ' + JSON.stringify(got) + '）——'
      + '正则若不含冒号会把名字截断成 `design` 造成误报',
  );
  assert.ok(got.includes('preflight:ci:fast'), '多级冒号的脚本名必须完整提取');
});

test('package.json 里每个 verify/design-review 脚本都必须有对应文件或命令', () => {
  // 反向检查：脚本名指向的东西不该是空壳
  const verifyScripts = [...scripts].filter((s) => /^verify:|^design-review/.test(s));
  assert.ok(verifyScripts.length >= 5, `只有 ${verifyScripts.length} 个验证脚本，可能被误删`);
  for (const s of verifyScripts) {
    const cmd = pkg.scripts[s];
    assert.ok(
      typeof cmd === 'string' && cmd.trim().length > 0,
      `脚本 ${s} 是空的`,
    );
    // 若命令里引用了 node scripts/xxx.mjs，该文件必须存在
    for (const rel of extractNodeScripts(cmd)) {
      assert.ok(
        existsSync(join(CONSOLE, rel)),
        `脚本 ${s} 引用了不存在的 ${rel}`,
      );
    }
  }
});
}

// ── 原 originalGoalEvidence.test.ts ────────────────────────────
{
/**
 * **原始需求逐条自检**（2026-11-14）。
 *
 * 这个仓的长期目标不是「测试全绿」，而是一组**具体承诺**：
 * 开源坐标、多源接入、匹配规则自定义、服务配置中心与多命名空间、六面页面、
 * MCP 生产写禁令、nexus 发布通道。每一条都可能在某次重构里被悄悄弄丢——
 * 而单看三百多个测试文件的绿灯，看不出「某条承诺还在不在」。
 *
 * 所以这条测试直接跑 `scripts/verify-original-goal.mjs`，按承诺逐条核对**证据存在**：
 * 文件在不在、坐标对不对、护栏与端到端测试在不在。
 *
 * 它守的是「**目标没被做丢**」，而不是「代码写得对」。两者都需要。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, '..', '..', '..');

test('原始需求的 17 项承诺全部有证据', () => {
  let output;
  try {
    output = execFileSync(process.execPath, ['infrastructure-spring-boot-starter/console/scripts/verify-original-goal.mjs'], {
      cwd: ROOT,
      stdio: 'pipe',
      encoding: 'utf8',
    });
  } catch (error) {
    const text = String(error.stdout || '') + String(error.stderr || '');
    const failed = text
      .split('\n')
      .filter((line) => line.startsWith('[FAIL]'))
      .join('\n');
    assert.fail(`原始需求有承诺未被满足：\n${failed || text.slice(-500)}`);
  }
  assert.match(output, /失败 0 项/, '逐条自检必须零失败');
});
}
