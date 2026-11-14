import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import {
  isProductionDomain,
  isTestDomain,
  isUnknownEnvironment,
} from '../src/features/connections/environmentDomains.ts';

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