import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const REPO = new URL('../../..', import.meta.url);
const read = (rel) => readFileSync(new URL(rel, REPO), 'utf8');

/**
 * 文档不得落后于实现：控制器里登记过的 MCP 端点，`docs/MCP.md` 必须写到。
 *
 * <p>为什么需要这条：2026-11-18 之前 MCP.md 只写了 6 个端点，而实现里已经有导出、
 * 筛选参数、三条汇总——文档看着很完整，实际是上一版的快照。
 * 这类落后的害处是**误导**：别人按文档接，会以为「没有导出」「筛选是前端做的」。
 */
test('MCP 端点全部写进 docs/MCP.md', () => {
  const doc = read('docs/MCP.md');
  const controllers = [
    read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpAdminController.java'),
    read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyAdminController.java'),
  ];

  const paths = new Set();
  for (const source of controllers) {
    const classBase = (source.match(/@RequestMapping\("([^"]*)"\)/) ?? [])[1] ?? '';
    for (const match of source.matchAll(/@(?:Get|Post|Put|Delete)Mapping\(\s*(?:value\s*=\s*)?"([^"]*)"/g)) {
      const own = match[1];
      const full = (classBase + own).replace(/\/+/g, '/');
      if (full.length > 1) paths.add(full);
    }
  }

  assert.ok(paths.size >= 6, `只解析到 ${paths.size} 个端点，解析逻辑可能失效`);

  const missing = [...paths].filter((path) => {
    // 文档里参数可能写成 {id} 或占位名不同：按「路径段逐段前缀」比对
    const segments = path.split('/').filter(Boolean);
    const pattern = new RegExp(segments.map((seg) => (seg.startsWith('{') ? '[^/]+' : seg)).join('/'));
    return !pattern.test(doc);
  });

  assert.deepEqual(missing, [], '这些 MCP 端点没有写进 docs/MCP.md：\n  ' + missing.join('\n  '));
});

test('设计系统 §11「不可兑现的承诺」在，且引用的守卫真实存在', () => {
  // 这一节是 15 轮迭代沉淀的判据。写下来不算数——它必须指向真实存在的守卫，
  // 否则半年后有人读到「已有机械守卫」却找不到任何一个，比没写更糟。
  const doc = read('docs/DESIGN-SYSTEM.md');
  assert.match(doc, /## 11\. 界面不给出它无法兑现的承诺/, '设计系统缺少第 11 节');

  for (const criterion of ['未授就不渲染', '403 / 404 不给重试', '可能还有更多', '三件事', '口径必须跟着数字走', '别声称验证过', '排序必须发生在分页之前', '导出的必须就是看到的', '文案提到的每一块', '落到具体对象']) {
    assert.ok(doc.includes(criterion), `§11 少了判据：${criterion}`);
  }

  // 引用的文档必须存在
  for (const target of ['docs/MCP.md', 'console/tests/']) {
    assert.ok(doc.includes(target), `§11 没有指向 ${target}`);
  }
  // §11 声称的守卫清单里，至少这几个文件得真的在
  const guards = [
    'infrastructure-spring-boot-starter/console/tests/mcpAccessPageContract.test.ts',
    'infrastructure-spring-boot-starter/console/tests/mcpDocsDrift.test.ts',
    'infrastructure-spring-boot-starter/console/tests/deadStyleSelectors.test.ts',
  ];
  for (const guard of guards) {
    assert.doesNotThrow(() => read(guard), `§11 引用的守卫不存在：${guard}`);
  }
});

test('体检契约写进 docs/MCP.md，且检查项 key 一个不漏', () => {
  // 脚本按 checks[].key 断言，所以文档必须列全所有 key——漏一个，接的人就以为
  // 「没有这项检查」。这一条直接从 mcpDoctor.ts 抽出真实 key 去对账，而不是抄一份清单。
  const doc = read('docs/MCP.md');
  const doctor = read('infrastructure-spring-boot-starter/console/src/pages/mcpDoctor.ts');

  assert.match(doc, /#### 体检契约/, 'docs/MCP.md 缺体检契约小节');

  const keys = new Set([...doctor.matchAll(/key: '([a-zA-Z]+)'/g)].map((m) => m[1]));
  assert.ok(keys.size >= 6, `只解析到 ${keys.size} 个检查项，解析逻辑可能失效`);
  const missing = [...keys].filter((key) => !doc.includes('`' + key + '`'));
  assert.deepEqual(missing, [], '这些检查项 key 没有写进文档：\n  ' + missing.join('\n  '));

  // JSON 字段与级别语义是对外契约
  for (const token of ['verdict', 'checkedAt', 'snapshot', 'checks[].key', 'usableKeys']) {
    assert.ok(doc.includes(token), `体检契约没写 ${token}`);
  }
  assert.match(doc, /恒为 warn/, '没有写清 liveCall 为什么恒为 warn');
});

test('[mcp-export] 留痕存在且写进文档', () => {
  // 「把账导出去」本身也是审计对象。这条守卫盯两件事：
  // ① 控制器真的发这条日志；② 文档写了它的字段——否则运维不知道要 grep 什么。
  // 留痕落在 service（日志 + 宿主审计 SPI 一处写），控制器只负责调用
  const controller = read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyAdminController.java');
  const service = read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyService.java');
  assert.match(controller, /service\.recordExport\(/, '控制器没有触发导出留痕');
  assert.match(service, /\[mcp-export\]/, '导出没有写日志');
  assert.match(service, /\.action\("export"\)/, '没有落宿主审计事件');
  assert.match(service, /\.action\("export"\)[\s\S]{0,400}?\.method\("INTERNAL"\)/, '导出审计的 method 应为 INTERNAL');
  for (const field of ['user=', 'keyId=', 'format=', 'filters=', 'rows=', 'scanned=', 'truncated=', 'schema=']) {
    assert.ok(service.includes(field), `[mcp-export] 缺字段 ${field}`);
  }
  // 日志不是数据的第二副本：不许把导出内容写进日志
  assert.doesNotMatch(controller, /\[mcp-export\][\s\S]{0,400}?rows\.toString\(\)/, '[mcp-export] 疑似记录了内容本身');

  const doc = read('docs/MCP.md');
  assert.match(doc, /\[mcp-export\]/, '文档没有写 [mcp-export] 这一族');
  assert.match(doc, /不记导出内容本身/, '文档没有说清「日志不是数据的第二副本」');
});

test('docs/MCP.md 写到筛选参数与三条汇总的口径', () => {
  const doc = read('docs/MCP.md');
  // 参数名与字段名都是对外契约：漏写会让接入方以为「没有这个能力」
  for (const token of ['minMs', 'scanned', 'filtered', 'format=summary', 'byKey', 'byTool', 'byHour']) {
    assert.ok(doc.includes(token), `docs/MCP.md 没有写到 ${token}`);
  }
  // 口径声明比字段名更重要：不写「窗口内」「不补空档」，读者会把它当全量账本
  assert.match(doc, /byKeyScope/, '没有写汇总的口径字段');
  assert.match(doc, /不补空档/, '没有写「按小时不补空档」这条口径');
});

test('面板交互契约与守卫清单不得落后于实现', () => {
  const doc = read('docs/MCP.md');
  // 第 85 轮真机事故：会话失效的按钮承诺了「重载就能恢复」——这类语义必须进契约表，
  // 否则下一个人照着旧契约又会写出同一个按钮。
  assert.match(doc, /会话失效的按钮只承诺它能做到的事/, "面板交互契约缺「会话失效的按钮」这条");
  // 守卫清单曾经停在「四项」很久（可达性早就是五项、且已有 150 条断言）：
  // 文档说小了，读者会以为覆盖就这么点，于是新增断言时没人去补文档。
  assert.match(doc, /× \*\*五项\*\*/, "守卫清单没有写明可达性是五项");
  assert.doesNotMatch(doc, /可达性（三档 × 六页 × 四项）/, "守卫清单仍是过期表述（四项）");
  for (const guardName of ["api 参数映射", "耦合数值", "元守卫"]) {
    assert.ok(doc.includes(guardName), `守卫清单缺「${guardName}」`);
  }
});

test('响应式一节点名的断点必须与 mcp-tools.css 里的真实断点一致', () => {
  const doc = read('docs/MCP.md');
  // 只取那一节，避免把文档别处的「≤760」之类误算进来
  const section = doc.split('#### 响应式')[1]?.split('####')[0] ?? '';
  assert.ok(section.length > 0, 'docs/MCP.md 缺少「响应式」一节');
  const cited = new Set([...section.matchAll(/≤(\d+)/g)].map((m) => Number(m[1])));
  const css = read('infrastructure-spring-boot-starter/console/src/styles/mcp-tools.css');
  const real = new Set([...css.matchAll(/@media\s*\(max-width:\s*(\d+)px\)/g)].map((m) => Number(m[1])));
  assert.ok(cited.size >= 3, `文档只点名了 ${cited.size} 个断点，解析可能失效`);
  assert.ok(real.size >= 3, `CSS 里只解析到 ${real.size} 个断点，解析可能失效`);
  const missingInCss = [...cited].filter((n) => !real.has(n));
  assert.deepEqual(missingInCss, [], `文档点名了 CSS 里不存在的断点：${missingInCss.join(', ')}`);
  const undocumented = [...real].filter((n) => !cited.has(n));
  assert.deepEqual(undocumented, [], `mcp-tools.css 里有断点 ${undocumented.join(', ')} 没写进文档——新断点必须说明它让什么改变`);
});

test('QUICKSTART 的 MCP 配置示例必须与 McpProperties 的真实字段一致', () => {
  const props = read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpProperties.java');
  // 从 Java 字段名推 kebab-case（Spring relaxed binding 的写法）
  const javaFields = [...props.matchAll(/private\s+[\w<>, .]+?\s+(\w+)\s*(?:=|;)/g)].map((m) => m[1]);
  assert.ok(javaFields.length >= 8, `只解析到 ${javaFields.length} 个属性字段，解析可能失效`);
  const kebab = (name) => name.replace(/[A-Z]/g, (c) => '-' + c.toLowerCase());
  const allowed = new Set(javaFields.flatMap((name) => [name, kebab(name)]));

  const quickstart = read('docs/QUICKSTART.md');
  const section = quickstart.split('### ③ 打开 MCP 工具面')[1]?.split('## 常见问题')[0] ?? '';
  assert.ok(section.length > 0, 'QUICKSTART 缺少「③ 打开 MCP 工具面」一节');
  // 只校验 yaml 代码块内的键
  const yaml = [...section.matchAll(/```yaml([\s\S]*?)```/g)].map((m) => m[1]).join('\n');
  assert.ok(yaml.length > 0, 'MCP 一节里没有 yaml 示例');
  const cited = [...yaml.matchAll(/^\s*([a-z][a-z0-9-]*):/gm)]
    .map((m) => m[1])
    // 配置前缀本身不是属性：`infrastructure:` / `mcp:` 只是路径
    .filter((key) => key !== 'infrastructure' && key !== 'mcp');
  assert.ok(cited.length >= 5, `只解析到 ${cited.length} 个 yaml 键`);
  const unknown = cited.filter((key) => !allowed.has(key));
  assert.deepEqual(unknown, [], `QUICKSTART 的 yaml 用了 McpProperties 里不存在的键：${unknown.join(', ')}`);

  // 三条「漏了会出事」的事实必须在文档里
  assert.ok(section.includes('key-encryption-key'), '没有写 key-encryption-key——留空会导致重启后明文取不回');
  assert.ok(section.includes('MCP_KEY_SECRET_UNREADABLE'), '没有写取回失败的 409 错误码，运维看到时会无从下手');
  for (const permission of ['infra:mcp:key:issue', 'infra:mcp:key:revoke', 'infra:mcp:key:manage-all']) {
    assert.ok(section.includes(permission), `没有说清签发/撤销需要 ${permission}（漏授只会让按钮不渲染）`);
  }
});

test('文档里引用的 MCP 错误码必须在 Java 里真实存在（别让运维去搜一个不存在的码）', () => {
  const exceptions = read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/key/McpKeyException.java');
  const real = new Set([...exceptions.matchAll(/"(MCP_[A-Z_]+)"/g)].map((m) => m[1]));
  assert.ok(real.size >= 2, `只解析到 ${real.size} 个错误码，解析可能失效`);

  const docs = {
    'infrastructure-spring-boot-starter/README.md': read('infrastructure-spring-boot-starter/README.md'),
    'docs/QUICKSTART.md': read('docs/QUICKSTART.md'),
    'docs/MCP.md': read('docs/MCP.md'),
  };
  const offenders = [];
  for (const [name, content] of Object.entries(docs)) {
    // 先剔除 `${MCP_TOKEN}` 这类环境变量占位符——它们是变量名，不是错误码
    const cleaned = content.replace(/\$\{[A-Z0-9_]+\}/g, '');
    for (const match of cleaned.matchAll(/\b(MCP_[A-Z_]{3,})\b/g)) {
      if (!real.has(match[1])) offenders.push(`${name}: ${match[1]}`);
    }
  }
  assert.deepEqual([...new Set(offenders)], [], '这些文档引用了 Java 里不存在的错误码：\n  ' + [...new Set(offenders)].join('\n  '));
});

test('docs/MCP.md 的生产判定口径必须与 McpProductionGuard 一致（白名单，不是黑名单）', () => {
  const guard = read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpProductionGuard.java');
  // 测试白名单：从 Java 常量里取，文档必须逐个点名
  const testTokens = (guard.match(/TEST_TOKENS[\s\S]{0,200}?Arrays\.asList\(([^)]*)\)/) ?? [])[1] ?? '';
  const tokens = [...testTokens.matchAll(/"([a-z]+)"/g)].map((m) => m[1]);
  assert.ok(tokens.length >= 5, `只解析到 ${tokens.length} 个测试白名单词元，解析可能失效`);

  const doc = read('docs/MCP.md');
  const missing = tokens.filter((token) => !doc.includes(token));
  assert.deepEqual(missing, [], `docs/MCP.md 没写到测试白名单词元：${missing.join(', ')}`);

  // 必须说明这是**白名单**语义（其余一律生产），而不是「命中 prod 才是生产」
  assert.match(doc, /生产判定是白名单，不是黑名单/, '文档没有点明这是白名单语义——按黑名单理解会漏判 staging / prod1');
  assert.match(doc, /其余一律算生产/, '文档没有写「其余一律算生产」这条 fail-closed 规则');
});

test('「非生产白名单」这一事实写在三处文档里，三处都得列全', () => {
  const guard = read('infrastructure-spring-boot-starter/src/main/java/io/github/dengmeiluan/infra/mcp/McpProductionGuard.java');
  const testTokens = (guard.match(/TEST_TOKENS[\s\S]{0,200}?Arrays\.asList\(([^)]*)\)/) ?? [])[1] ?? '';
  const tokens = [...testTokens.matchAll(/"([a-z]+)"/g)].map((m) => m[1]);
  assert.ok(tokens.length >= 5, `只解析到 ${tokens.length} 个白名单词元`);

  // 2026-11-19 实测：README 与 README_EN 都写着「只有 dev/qa/uat 算测试」——
  // 白名单少了 test / testing / sit。这类「同一事实的多处副本」最容易只修一处。
  const docs = {
    'docs/MCP.md': read('docs/MCP.md'),
    'README.md': read('README.md'),
    'README_EN.md': read('README_EN.md'),
  };
  const offenders = [];
  for (const [name, content] of Object.entries(docs)) {
    const missing = tokens.filter((token) => !content.includes(token));
    if (missing.length) offenders.push(`${name} 缺：${missing.join(
)}`);
  }
  assert.deepEqual(offenders, [], '这些文档没有把非生产白名单列全：\n  ' + offenders.join('\n  '));
});
