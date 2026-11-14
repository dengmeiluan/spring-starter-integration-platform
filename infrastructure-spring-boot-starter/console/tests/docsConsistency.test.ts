import assert from 'node:assert/strict';
import { existsSync, readFileSync, statSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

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
  'infrastructure-spring-boot-starter/docs/MCP.md',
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
