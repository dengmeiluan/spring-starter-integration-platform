import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const REPO = new URL('../../..', import.meta.url);
const read = (rel) => readFileSync(new URL(rel, REPO), 'utf8');

/**
 * 设计系统里的「守卫清单」不许把守卫说小。
 *
 * <p>2026-11-19 的实际事故：`docs/MCP.md` 的清单长期写着「可达性（三档 × 六页 × 四项）」，
 * 而现实早就是五项、150 条，后来还多了产物校验、api 参数映射、耦合数值、元守卫。
 * **文档说小了，读者会以为覆盖就这么点，于是新增断言时没人去补文档。**
 *
 * <p>所以这里盯两件事：
 * <ol>
 *   <li>清单里提到的每条守卫文件都必须真的存在（不许写不存在的守卫）；</li>
 *   <li>可达性断言的条数必须与脚本现状一致——
 *       条数 = 路由数 × 档位数 × 每条路由的断言数（5 条），由脚本源码算出来，不靠人记。</li>
 * </ol>
 */

const GUARD = read('infrastructure-spring-boot-starter/console/scripts/verify-host-height.mjs');
const DOC = read('docs/DESIGN-SYSTEM.md');

/** 从守卫脚本里数出 ROUTES 与 PROFILES 的条目数。 */
function counts() {
  const routesBlock = GUARD.match(/const ROUTES = \[([\s\S]*?)\n\];/);
  const profilesBlock = GUARD.match(/const PROFILES = \[([\s\S]*?)\n\];/);
  assert.ok(routesBlock, '守卫里找不到 ROUTES');
  assert.ok(profilesBlock, '守卫里找不到 PROFILES');
  const routes = [...routesBlock[1].matchAll(/^\s*\['/gm)].length;
  const profiles = [...profilesBlock[1].matchAll(/name:/g)].length;
  return { routes, profiles };
}

/** 每条路由的断言数：页面级不滚 / scrollY 归零 / 视口外内容可达 / 无内部横滚 / 无横向裁切。 */
const ASSERTIONS_PER_ROUTE = 5;

test('设计系统里写的断言条数与守卫脚本一致', () => {
  const { routes, profiles } = counts();
  assert.ok(routes >= 6, `只数出 ${routes} 条路由，解析可能失效`);
  assert.ok(profiles === 4, `只数出 ${profiles} 个视口档（应为 4），解析可能失效或档位被删`);
  const expected = routes * profiles * ASSERTIONS_PER_ROUTE;
  assert.ok(
    DOC.includes(`共 ${expected} 条`),
    `docs/DESIGN-SYSTEM.md 没有写明「共 ${expected} 条」——清单可能已落后于守卫（当前 ${routes} 路由 × ${profiles} 档 × ${ASSERTIONS_PER_ROUTE}）`,
  );
});

test('清单里点名的守卫文件必须真实存在', () => {
  // 从设计系统里抽出所有 `tests/xxx.test.ts` 引用，逐个验证文件在
  const referenced = [...DOC.matchAll(/tests\/([A-Za-z0-9]+\.test\.ts)/g)].map((m) => m[1]);
  assert.ok(referenced.length >= 4, `只解析到 ${referenced.length} 个守卫文件引用`);
  const missing = referenced.filter((file) => {
    try {
      read(`infrastructure-spring-boot-starter/console/tests/${file}`);
      return false;
    } catch {
      return true;
    }
  });
  assert.deepEqual(missing, [], `设计系统点名了不存在的守卫文件：${missing.join(', ')}`);
});

test('四条「同类事故」守卫必须都在清单里（漏一条就等于没告知来者）', () => {
  for (const name of ['apiParamMappingContracts', 'coupledNumericContracts', 'guardMetaContracts', 'mcpDocsDrift']) {
    assert.ok(DOC.includes(name), `设计系统守卫清单缺 ${name}——它是真实存在的守卫，不写就等于没告知`);
  }
});

test('CONTRIBUTING 的守卫纪律必须在，且点名的是真实存在的守卫', () => {
  const contributing = read('CONTRIBUTING.md');
  // 这条纪律是 2026-11-19 一天内三次踩坑的沉淀：判据恒真 / 条目写错 / 清单说小。
  // 删掉它，下一个人会重新发明同样的错。
  assert.match(contributing, /第七条纪律：\*\*允许清单与文档里的数字/, 'CONTRIBUTING 缺第七条纪律');
  // 三条可机械执行的做法，缺一条这条纪律就退化成口号
  for (const practice of ['允许清单逐条删掉跑一次', '文档里的数字一律由脚本算出', '判据必须显式拒绝「空输入」']) {
    assert.ok(contributing.includes(practice), `第七条纪律缺做法「${practice}」`);
  }
  // 它点名的守卫必须真实存在（点错了等于没写）
  for (const guard of ['guardMetaContracts', 'docsGuardListContracts', 'permissionDocsDrift']) {
    assert.ok(contributing.includes(guard), `第七条纪律没有点名 ${guard}`);
    read(`infrastructure-spring-boot-starter/console/tests/${guard}.test.ts`);
  }
});

test('CONTRIBUTING §8 的纪律条数必须与正文一致，且引用的守卫文件都存在', () => {
  const contributing = read('CONTRIBUTING.md');
  // 2026-11-19 实测：标题写「五条纪律」，正文已有七条（前三条 + 第四~第七）。
  // 同一份文档里，我刚在 §7 修过「清单说小」，§8 的标题是同一个毛病。
  const heading = contributing.match(/## 8\. 前端结构债：三类问题、([一二三四五六七八九十])条纪律/);
  assert.ok(heading, 'CONTRIBUTING 找不到 §8 标题（或条数写法变了）');
  const CN = { '一': 1, '二': 2, '三': 3, '四': 4, '五': 5, '六': 6, '七': 7, '八': 8, '九': 9, '十': 10 };
  const declared = CN[heading[1]];
  // 「前三条」是一段编号列表（1./2./3.），从第四条起才是独立小节标题——
  // 只数 `### 第N条纪律` 会漏掉前三，得到「实际 4 条」的假红。两侧都要算上。
  const hasFirstThree = /^### 前三条纪律/m.test(contributing);
  const explicit = [...contributing.matchAll(/^### 第([一二三四五六七八九十])条纪律/gm)]
    .map((m) => CN[m[1]])
    .filter((n) => n > 3);
  const actual = (hasFirstThree ? 3 : 0) + explicit.length;
  assert.ok(actual > 0, '一条纪律都没数出来，解析可能失效');
  assert.equal(actual, declared, `§8 标题写「${heading[1]}条纪律」，正文实际 ${actual} 条——标题说小了`);
  // 正文点名的守卫文件必须真实存在（点错了等于没写）
  const referenced = [...new Set([...contributing.matchAll(/([A-Za-z]+\.test\.ts)/g)].map((m) => m[1]))];
  assert.ok(referenced.length >= 5, `只解析到 ${referenced.length} 个守卫文件引用`);
  for (const file of referenced) {
    read(`infrastructure-spring-boot-starter/console/tests/${file}`);
  }
});

test('两份 README 的数字必须与 ci.yml / 权限串集合一致（中英不许各说一套）', () => {
  const ci = read('infrastructure-spring-boot-starter/../.github/workflows/ci.yml');
  const jobs = [...ci.matchAll(/^  ([a-z-]+):$/gm)].map((m) => m[1]).filter((job) => job !== 'push');
  // 2026-11-19 实测：ci.yml 已有 7 个作业，而中英两份 README 分别还写着「5 个 job」/「all five」。
  // 数字不靠人记——这里从 ci.yml 现算。
  assert.ok(jobs.length >= 6, `只解析到 ${jobs.length} 个 CI 作业，解析可能失效`);
  const zh = read('README.md');
  const en = read('README_EN.md');
  assert.ok(zh.includes(`${jobs.length} 个 job`), `README.md 没有写「${jobs.length} 个 job」（实际 ${jobs.join(",")}）`);
  const enWords = { 5: 'five', 6: 'six', 7: 'seven', 8: 'eight', 9: 'nine', 10: 'ten' };
  assert.ok(en.includes(`all ${enWords[jobs.length]} \`ci.yml\` jobs`) || en.includes(`${jobs.length} \`ci.yml\` jobs`),
    `README_EN.md 的 ci.yml 作业数没有跟上（应为 ${jobs.length}）`);
  // 英文版同样不许把权限串说小（曾经是 four，中文版早已 11）
  assert.ok(en.includes('11 `infra:*`'), 'README_EN.md 的权限串数量没有跟上（应为 11）');
});

test('README 的视觉取证矩阵数必须与取证器一致（面数会涨，写死的数会变成假话）', () => {
  const capture = read('infrastructure-spring-boot-starter/console/scripts/capture-design-review.mjs');
  // 面数从路由清单现算；档位与主题来自取证器的常量。
  const pages = [...capture.matchAll(/\['[a-z-]+', '#\//g)].length;
  const hasThreeWidths = /\[\[1440, 900\], \[1024, 768\], \[390, 844\]\]/.test(capture);
  const hasTwoThemes = /\['light', 'dark'\]/.test(capture);
  assert.ok(pages >= 4, `只解析到 ${pages} 个取证页面，解析可能失效`);
  assert.ok(hasThreeWidths && hasTwoThemes, '取证器的档位/主题常量变了，本守卫需要同步');
  const total = pages * 3 * 2;
  // 2026-11-19 实测：面数从四面涨到六面，而 README 已经写 36、联系表脚本注释还写「24 张」。
  const zh = read('README.md');
  assert.ok(zh.includes(`${total} 张`) || zh.includes(`${total} 项`),
    `README.md 没有写取证矩阵的真实规模 ${total}（${pages} 面 × 3 档 × 亮暗）`);
  const sheet = read('infrastructure-spring-boot-starter/console/scripts/build-design-review-sheet.mjs');
  // 联系表脚本里不许再出现写死的旧总数（它自己的逻辑是从 manifest 推的）
  assert.ok(!/24 张图|四面 × 三档/.test(sheet), '联系表脚本的注释还停留在四面/24 张');
});

test('「没验过的」清单必须存在、被索引、且写清四类', () => {
  // 守卫越多的仓，越容易被读成「都验过」。这份清单是防这种误读的唯一东西，
  // 所以它本身也要有守卫：存在、能从文档索引找到、四类缺口都在。
  const gaps = readFileSync(new URL('../../../docs/VERIFICATION-GAPS.md', import.meta.url), 'utf8');
  const index = readFileSync(new URL('../../../docs/README.md', import.meta.url), 'utf8');
  assert.ok(index.includes('VERIFICATION-GAPS.md'), '文档索引里找不到验证缺口清单');
  assert.match(gaps, /至少|为什么没验/, '没写「为什么没验」这一列');
  assert.match(gaps, /间接证据/, '没写「间接证据」这一列——读者没法自己判断风险');
  for (const [label, hint] of [
    // 分类名会随清单演进（例如「会改动 mock 状态」在 mock 支持变更后被改写成
    // 「预览站模拟不了的东西」），所以这里钉的是**该类缺口的核心事实**，不是标题文字。
    ['真实凭据或真实环境', '凭据'],
    ['浏览器环境限制', 'headless'],
    ['预览站模拟不了', '内存态'],
  ]) {
    assert.ok(gaps.includes(label), `缺「${label}」这一类`);
    assert.ok(gaps.includes(hint), `「${label}」这一类里没提到「${hint}」`);
  }
});

test('预览站的 mock 必须能收到 POST 请求体（否则搜索整条失效）', () => {
  // 2026-11-19：`/connections` 与 `/resource-locator/search` 都是 **POST + body 传 keyword**，
  // 而 mock 只读 URL 参数 —— 预览站上这两条搜索从来没生效过，空态永远看不到。
  // 这类偏差不报错，只让"我验过了"变成假证据，所以必须钉住。
  const preview = readFileSync(new URL('../scripts/flat-preview.mjs', import.meta.url), 'utf8');
  assert.match(preview, /function api\(path, search, requestBody\)/, 'api() 没有接收请求体');
  assert.match(preview, /const body = api\((?:apiPath|path), search, requestBody\)/, '分发处没有把请求体传进去');
  // 两个检索端点都必须用 requestBody 里的 keyword。
  // 2026-11-24：锚点钉**精确分支符号**而不是路径前缀——新增 `/connections/dbx-config`
  // 分支后，`indexOf('/infrastructure/connections')` 会先命中它，切片里没有 requestBody，
  // 造成与事实无关的假红（旧写法把「谁先出现」当成了「哪条分支」）。
  for (const endpoint of ["path.endsWith('/infrastructure/connections')", "path.endsWith('/infrastructure/resource-locator/search')"]) {
    const index = preview.indexOf(endpoint);
    assert.ok(index > 0, `mock 里找不到 ${endpoint} 分支`);
    const branch = preview.slice(index, index + 700);
    assert.ok(branch.includes('requestBody'), `${endpoint} 的分支没读 requestBody —— 它会永远返回全量`);
  }
});
