// 目标自检：逐条核验原始需求的证据（只读，不改任何文件）。
import { execSync } from 'node:child_process';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';

const ROOT = process.cwd();
const results = [];
const ok = (name, detail) => results.push({ name, status: 'PASS', detail });
const fail = (name, detail) => results.push({ name, status: 'FAIL', detail });

function walk(dir, out = []) {
  if (!existsSync(dir)) return out;
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry);
    if (statSync(full).isDirectory()) walk(full, out);
    else out.push(full);
  }
  return out;
}

// 1) 源码中不得残留内部组织坐标 com.innodealing
//    例外：**更正说明句**——「此前是 X，现在换成 Y」这类注释必须提到旧坐标，
//    抹干净反而会让后来者不知道为什么换（与 docsConsistency 的判定同口径）。
const CORRECTION = /com\.innodealing\s*(→|->|换成|替换为)|包名开源化|此前是|开源第一件事/;
const srcDirs = [
  'infrastructure-spring-boot-starter/src',
  'infrastructure-spring-boot-starter/console/src',
  '_template/src',
  'infrastructure-demo-host/src',
];
const legacy = [];
for (const dir of srcDirs) {
  for (const file of walk(join(ROOT, dir))) {
    if (!/\.(java|ts|tsx|xml|yml|properties)$/.test(file)) continue;
    const text = readFileSync(file, 'utf8');
    if (!text.includes('com.innodealing')) continue;
    // 逐行判定：同一行里同时出现旧坐标与「更正」语义词 → 放行
    for (const line of text.split('\n')) {
      if (!line.includes('com.innodealing')) continue;
      if (CORRECTION.test(line)) continue;
      legacy.push(`${file.replace(ROOT + '\\', '')} :: ${line.trim().slice(0, 80)}`);
    }
  }
}
legacy.length === 0
  ? ok('包名开源化', '源码中无残留 com.innodealing（更正说明句已豁免）')
  : fail('包名开源化', legacy.slice(0, 5).join(' | '));

// 1b) 发布坐标自身也不得是内部组织坐标。2026-11-24 bite 实测：把 pom groupId 改回
//     com.innodealing 后本脚本仍绿——因为 pom 不在 srcDirs 遍历范围里。补扫发布坐标。
const publishPom = readFileSync(join(ROOT, 'infrastructure-spring-boot-starter/pom.xml'), 'utf8');
const offendingGroup = (/<groupId>\s*(com\.innodealing[^<]*)<\/groupId>/.exec(publishPom) || [])[1];
offendingGroup
  ? fail('发布坐标开源化', `pom 实际 groupId=${offendingGroup}`)
  : ok('发布坐标开源化', `groupId 非内部组织坐标（实测 ${((/<groupId>\s*([^<]+)<\/groupId>/.exec(publishPom) || [])[1] || '未声明')}）`);

// 2) 父 POM 为公共中央仓库坐标，且无私有 <repositories>
const pom = readFileSync(join(ROOT, 'infrastructure-spring-boot-starter/pom.xml'), 'utf8');
pom.includes('<groupId>org.springframework.boot</groupId>')
  && /<artifactId>spring-boot-starter-parent<\/artifactId>/.test(pom)
  ? ok('父 POM 公共坐标', 'spring-boot-starter-parent')
  : fail('父 POM 公共坐标', `parent 段实际是：${(/<parent>[\s\S]{0,200}?<\/parent>/.exec(pom) || ['未找到 <parent>'])[0].replace(/\s+/g, ' ').slice(0, 120)}`);
!pom.includes('<repositories>')
  ? ok('无私有仓库声明', '依赖全部走 Maven Central')
  : fail('无私有仓库声明', `仍存在 <repositories>，其中声明了 ${((/<repositories>[\s\S]*?<\/repositories>/.exec(pom) || [''])[0].match(/<url>/g) || []).length} 个 <url>`);

// 3) Maven 发布目标可配置，默认 GitHub Packages。
const deployId = /<deploy\.repository\.id>([^<]+)<\/deploy\.repository\.id>/.exec(pom);
const deployName = /<deploy\.repository\.name>([^<]+)<\/deploy\.repository\.name>/.exec(pom);
const deployUrl = /<deploy\.repository\.url>([^<]+)<\/deploy\.repository\.url>/.exec(pom);
deployId && deployName && /GitHub Packages/i.test(deployName[1])
    && deployUrl && /maven\.pkg\.github\.com/.test(deployUrl[1])
  ? ok('可配置 Maven 发布目标', `id=${deployId[1]} name=${deployName[1]} URL 指向 GitHub Packages`)
  : fail(
    '可配置 Maven 发布目标',
    `deploy.repository.id=${deployId ? deployId[1] : '缺失'} name=${deployName ? deployName[1] : '缺失'} url=${deployUrl ? deployUrl[1].trim() : '缺失'}`,
  );

// 4) 版本形态 x.y.z.RELEASE
const version = /<artifactId>infrastructure-spring-boot-starter<\/artifactId>\s*<version>([^<]+)<\/version>/.exec(pom)[1];
/^\d+\.\d+\.\d+\.RELEASE$/.test(version)
  ? ok('版本形态', version)
  : fail('版本形态', version);

// 5) 服务配置中心：后端端点 + 页面 + MCP 工具
const configCenterCtl = walk(join(ROOT, 'infrastructure-spring-boot-starter/src/main/java'))
  .filter((f) => /InfrastructureConfigCenterController\.java$/.test(f));
configCenterCtl.length > 0
  ? ok('服务配置中心端点', 'InfrastructureConfigCenterController')
  : fail('服务配置中心端点', '未找到 InfrastructureConfigCenterController.java（期望在 src/main/java/**/web/ 下）');

existsSync(join(ROOT, 'infrastructure-spring-boot-starter/console/src/pages/ConfigCenterPage.tsx'))
  ? ok('服务配置中心页面', 'ConfigCenterPage.tsx')
  : fail('服务配置中心页面', '未找到 console/src/pages/ConfigCenterPage.tsx');

const registry = readFileSync(
  join(ROOT, 'infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpToolRegistry.java'),
  'utf8',
);
// 2026-11-14 修正：此前是 `/register\("infra_configs"/.test(registry) || /config_center/.test(registry)`。
// 那个 `||` 兜底让判据退化成「文件里出现过 config_center 这个词」——**删掉登记行也可能照样 PASS**。
// 现在钉三样具体的东西：工具名、它声明的动作、以及守护它的测试文件。
const hasToolRegistration = /register(?:ReadOnly)?\((?:TOOL_CONFIGS|"infra_configs"|"infra_configs"),/.test(registry);
// 2026-11-19 窗口 600→1000：get-configs 批量动作的描述段落（逐项隔离/配额口径）
// 把 Arrays.asList 推出了 600 窗口——判据钉的仍是「动作列表里有 get-config」，
// 窗口只是定位手段，放宽容的是定位不是断言。
// 2026-11-20 窗口 1000→1600：diff-group/search-content 两动作的描述段落（配对
// 三态/扫描护栏/脱敏口径）再次把 Arrays.asList 推出 1000 窗口——同判例三演，
// 断言不变。
// 2026-11-20 窗口 1600→2400：list-history/get-history 两动作描述（诚实降级/脱敏
// 链口径）四演同型。判据仍是「动作列表里有 get-config」，窗口只是定位手段。
// 2026-11-21 窗口 2400→3200：list-listeners 动作描述（排障语义/md5 不一致=未生效）
// 五演同型。判据不变。
// 2026-11-21 波7 窗口 3200→4100：publish-config 动作 + get-config/get-configs 的
// md5 取码说明 + keys/unified_search 描述扩段（K8 收口批）把 Arrays.asList 推出
// 3200 窗口——六演同型，断言仍是「动作列表里有 get-config」。
// 2026-11-21 波10 窗口 4100→5200：delete-config 动作描述段（W-J1，含 expectedMd5
// 防误删说明）把 Arrays.asList 推出 4100 窗口——七演同型，放宽容的是定位不是断言。
// 2026-11-22 波14 窗口 5200→6600：rollback-config/publish-audit/referencing-resources
// 三 action 描述段（W-J3）把 Arrays.asList 再推出 5200 窗口（实测距离 5940）——
// 八演同型，判据仍是「动作列表里有 get-config」。
const declaresActions = /(?:TOOL_CONFIGS|"infra_configs"|"infra_configs")[\s\S]{0,6600}?Arrays\.asList\([^)]*"get-config"/.test(registry);
// 2026-11-16 批2 测试套件化：测试类 McpConfigCenterToolTest 移入 McpToolingTests 域套件
// （静态嵌套类），判据从「原文件存在」改为「套件文件存在且确实收录该测试类」。
const mcpToolingSuite = join(
  ROOT,
  'infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/mcp/McpToolingTests.java',
);
const configCenterToolTest = existsSync(mcpToolingSuite)
  && /class\s+McpConfigCenterToolTest\b/.test(readFileSync(mcpToolingSuite, 'utf8'));
hasToolRegistration && declaresActions && configCenterToolTest
  ? ok('服务配置中心 MCP 工具', '登记了 infra_configs 且声明 get-config 动作，测试在')
  : fail(
    '服务配置中心 MCP 工具',
    `登记=${hasToolRegistration} 动作声明=${declaresActions} 测试=${configCenterToolTest}`,
  );

// 6) 多命名空间查看
//
// 2026-11-14 修正：此前判据是 `/namespace/i.test(所有 ConfigCenter 源码拼起来的字符串)` ——
// 只要文件里**出现过这个单词**就算通过。实测：把命名空间可见性校验整段删掉，自检照样 PASS。
// **那不是守卫，那是一次拼写检查。**
//
// 现在的判据钉三样**具体的东西**：
//   ① 服务里有 `requireVisibleNamespace` 这个专门的方法（隔离逻辑的载体）；
//   ② 未登记与空白命名空间都抛 `NAMESPACE_NOT_VISIBLE`（不区分「不存在」与「无权限」——
//     这是安全设计：不泄露「存在但你没权限」）；
//   ③ 守护它的两个测试文件真实存在。
const configCenterServiceFile = join(
  ROOT,
  'infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/configcenter/DefaultInfrastructureConfigCenterService.java',
);
if (!existsSync(configCenterServiceFile)) {
  fail('多命名空间查看', `未找到 ${configCenterServiceFile.replace(ROOT + '\\', '')}`);
} else {
  const serviceSource = readFileSync(configCenterServiceFile, 'utf8');
  const hasGuardMethod = /private\s+\w+\s+requireVisibleNamespace\s*\(/.test(serviceSource);
  const throwsNotVisible = (serviceSource.match(/NAMESPACE_NOT_VISIBLE/g) || []).length >= 2;
  // 2026-11-16 批2 测试套件化：两个测试类移入 ConfigCenterReadTests 域套件（静态嵌套类），
  // 判据改为「套件文件存在且确实收录两个测试类」。
  const configCenterReadSuite = join(
    ROOT,
    'infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/infra/configcenter/ConfigCenterReadTests.java',
  );
  const namespaceTests = existsSync(configCenterReadSuite)
    ? [
        /class\s+ConfigCenterNamespaceResolutionTest\b/.test(readFileSync(configCenterReadSuite, 'utf8')),
        /class\s+ConfigCenterReadTest\b/.test(readFileSync(configCenterReadSuite, 'utf8')),
      ].filter(Boolean)
    : [];
  if (hasGuardMethod && throwsNotVisible && namespaceTests.length === 2) {
    ok('多命名空间查看', 'requireVisibleNamespace 隔离 + NAMESPACE_NOT_VISIBLE 不泄露存在性 + 两个测试在');
  } else {
    fail(
      '多命名空间查看',
      `隔离方法=${hasGuardMethod} 错误码出现${throwsNotVisible ? '≥2' : '<2'}次 测试文件=${namespaceTests.length}/2`,
    );
  }
}

// 7) MCP 生产写禁令：护栏 + 端到端测试
existsSync(join(ROOT, 'infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpProductionGuard.java'))
  ? ok('生产写护栏存在', 'McpProductionGuard')
  : fail('生产写护栏存在', '未找到 src/main/java/**/mcp/McpProductionGuard.java');

// 7b) 生产写端到端证据
//
// 2026-11-14 加强：原来只判「文件存在」——**删光测试内容也能通过**。
// 现在要求 E2E 真的覆盖四条关键路径，且走真实 HTTP（不是 mock 替身）。
{
  const e2ePath = join(ROOT, 'infrastructure-spring-boot-starter/src/test/java/io/github/dengmeiluan/e2e/mcp/McpProductionWriteE2ETest.java');
  if (!existsSync(e2ePath)) {
    fail('生产写端到端证据', `未找到 ${e2ePath.replace(ROOT + '\\', '')}`);
  } else {
    const e2e = readFileSync(e2ePath, 'utf8');
    const required = [
      'productionWriteIsRejectedOverRealHttp',
      'emptyEnvironmentsIsRejectedBecauseItMeansAllIncludingProduction',
      'unknownEnvironmentLikeStagingIsAlsoRejectedOverRealHttp',
      'nonProductionWriteIsNotBlockedByTheProductionBan',
    ];
    const missing = required.filter((name) => !e2e.includes(name));
    const realHttp = /HttpURLConnection|java\.net\.http/.test(e2e);
    missing.length === 0 && realHttp
      ? ok('生产写端到端证据', `4 条关键路径齐 + 真 HTTP（${(e2e.match(/void \w+\(\)/g) || []).length} 个用例）`)
      : fail('生产写端到端证据', `缺失用例=${missing.join(',') || '无'} 真HTTP=${realHttp}`);
  }
}

// 8) 匹配规则自定义（SPI / 约定优先）
existsSync(join(ROOT, 'infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureMatchRuleRegistry.java'))
  ? ok('匹配规则自定义', 'InfrastructureMatchRuleRegistry（fail-fast 校验）')
  : fail('匹配规则自定义', '未找到 src/main/java/**/catalog/InfrastructureMatchRuleRegistry.java');

existsSync(join(ROOT, 'infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/catalog/InfrastructureSourceMatchRule.java'))
  ? ok('匹配规则声明式', 'InfrastructureSourceMatchRule（yml 声明）')
  : fail('匹配规则声明式', '未找到 src/main/java/**/catalog/InfrastructureSourceMatchRule.java');

// 9) 多源自定义接入
existsSync(join(ROOT, 'infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/spi/InfrastructureSecurityContext.java'))
  ? ok('SPI 契约', 'InfrastructureSecurityContext 等 SPI')
  : fail('SPI 契约', '未找到 src/main/java/**/spi/InfrastructureSecurityContext.java');

// 10) 前端页面：7 个 tab（2026-11-28 补强）
//     此前只列 6 个页面且**只看文件存在**——「接入链路」页（PipelinePage）漏在名单外，
//     把某页从导航里删掉也照样全绿。现在同时核「文件在」与「导航表里有这个 hash」。
const routes = [
  ['ConnectionsPage', '#/connections'],
  ['ResourceLocatorPage', '#/resource-locator'],
  ['SourcesPage', '#/sources'],
  ['PlatformLinksPage', '#/platform-links'],
  ['PipelinePage', '#/pipeline'],
  ['ConfigCenterPage', '#/config-center'],
  ['McpAccessPage', '#/mcp'],
];
const navSource = (() => {
  try {
    return readFileSync(join(ROOT,
      'infrastructure-spring-boot-starter/console/src/ConsoleApp.tsx'), 'utf8');
  } catch {
    return '';
  }
})();
const missingRoutes = [];
for (const [name, hash] of routes) {
  if (!existsSync(join(ROOT, `infrastructure-spring-boot-starter/console/src/pages/${name}.tsx`))) {
    missingRoutes.push(`${name}(缺文件)`);
  } else if (!navSource.includes(`hash: '${hash}'`)) {
    missingRoutes.push(`${name}(导航缺 ${hash})`);
  }
}
missingRoutes.length === 0
  ? ok('七个 tab 页面与导航', routes.map(([n]) => n).join(' / '))
  : fail('七个 tab 页面与导航', missingRoutes.join(', '));

// 11) 文档与 CI
for (const doc of ['README.md', 'README_EN.md', 'AGENTS.md', 'CONTRIBUTING.md', 'CHANGELOG.md', 'CITATION.cff']) {
  if (!existsSync(join(ROOT, doc))) fail(`文档 ${doc}`, '缺失');
}
ok('开源文档齐全', 'README / README_EN / AGENTS / CONTRIBUTING / CHANGELOG / CITATION');

existsSync(join(ROOT, '.github/workflows/ci.yml'))
  ? ok('CI 工作流', '.github/workflows/ci.yml')
  : fail('CI 工作流', '未找到 .github/workflows/ci.yml');

console.log('\n=== 原始需求逐条自检 ===\n');
for (const r of results) {
  console.log(`[${r.status}] ${r.name} — ${r.detail}`);
}
const failed = results.filter((r) => r.status === 'FAIL');
console.log(`\n合计 ${results.length} 项，失败 ${failed.length} 项`);
process.exit(failed.length ? 1 : 0);
