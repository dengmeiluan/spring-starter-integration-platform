import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import { copyFileSync, existsSync, readFileSync, unlinkSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **MCP 生产写禁令：端到端证据必须真的会咬**（2026-11-14）。
 *
 * <h3>为什么要这条</h3>
 * 「生产写绝对不可通过 MCP 暴露」是本项目**唯一的硬不变量**。它有两层守卫：
 *   1. `McpProductionGuard`（fail-closed 白名单：dev/qa/uat 之外一律按生产拦下）；
 *   2. `McpProductionWriteE2ETest`（真 Tomcat + 真 HTTP 请求，6 条断言）。
 *
 * 但「6 条全绿」本身不构成证据——**它可能根本没在守**。本守卫做反向验证：
 * 把 `isProduction` 改成恒返回 false（护栏彻底失效），断言 E2E **必须变红**，
 * 然后逐字节还原。
 *
 * <h3>为什么放在 node 测试里而不是 java 测试里</h3>
 * 让 java 测试自我篡改源码再重编译是循环依赖；node 侧改文件 + 调 mvn 更直接。
 * 这条测试**较慢**（要跑一次 mvn），因此默认跳过——用 `MCP_GUARD_BITE=1` 显式开启。
 * 快的替代品是 `guardsBite.test.ts` 里的文本级断言，两者互补。
 *
 * <h3>快速自检（默认跑这条，秒级）</h3>
 * 护栏的关键分支必须存在且形态正确，否则本测试立即失败——这条不需要跑 mvn。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const STARTER = join(CONSOLE, '..');
const GUARD = join(STARTER, 'src', 'main', 'java', 'io', 'github', 'dengmeiluan', 'infra', 'mcp', 'McpProductionGuard.java');
const E2E = join(STARTER, 'src', 'test', 'java', 'io', 'github', 'dengmeiluan', 'e2e', 'mcp', 'McpProductionWriteE2ETest.java');

const guardSource = readFileSync(GUARD, 'utf8').replace(/\r\n/g, '\n');

test('护栏是 fail-closed 白名单：null / 空白 / 未知环境都算生产', () => {
  // ① null 或空白 → production（fail-closed 的核心一条）
  assert.match(
    guardSource,
    /if \(environment == null \|\| environment\.trim\(\)\.isEmpty\(\)\) \{[\s\S]{0,120}?return true;/,
    'null/空白环境必须判为生产（fail-closed），否则「没配环境」会被当成测试环境放行',
  );
  // ② 测试词表命中 → 非生产
  assert.match(
    guardSource,
    /if \(TEST_TOKENS\.contains\(token\)\) \{\s*return false;/,
    '缺少测试词表判定',
  );
  // ③ 白名单之外 → 生产（注释写明含 prod1 / staging / 未知名字）
  assert.match(
    guardSource,
    /白名单之外一律生产|return true;\s*\n\s*\}/,
    '白名单之外的兜底必须是「生产」',
  );
});

test('测试词表只含 dev/qa/uat 一类，不得混入生产别名', () => {
  const block = /TEST_TOKENS = Collections\.unmodifiableSet\(([\s\S]*?)\);/.exec(guardSource);
  assert.ok(block, '找不到 TEST_TOKENS 定义');
  for (const forbidden of ['prod', 'prd', 'production', 'live', 'staging']) {
    assert.doesNotMatch(
      block[1],
      new RegExp(`"${forbidden}"`, 'i'),
      `测试词表里出现了生产别名「${forbidden}」——那会让该环境绕过生产写禁令`,
    );
  }
});

test('E2E 证据覆盖生产写、空环境、未知环境三条关键路径', () => {
  const e2e = readFileSync(E2E, 'utf8');
  for (const name of [
    'productionWriteIsRejectedOverRealHttp',
    'emptyEnvironmentsIsRejectedBecauseItMeansAllIncludingProduction',
    'unknownEnvironmentLikeStagingIsAlsoRejectedOverRealHttp',
    'nonProductionWriteIsNotBlockedByTheProductionBan',
  ]) {
    assert.ok(e2e.includes(name), `E2E 缺少关键用例 ${name}`);
  }
  // 必须是真 HTTP，不是 mock 调用
  assert.match(e2e, /HttpURLConnection|java\.net\.http/, 'E2E 必须走真实 HTTP，不能用 mock 替身');
});

// 反向验证：默认跳过（慢），MCP_GUARD_BITE=1 开启。
test('拆掉护栏 → E2E 必须变红（真跑 mvn）', { skip: !process.env.MCP_GUARD_BITE }, () => {
  const backup = `${GUARD}.bite-backup`;
  const original = readFileSync(GUARD, 'utf8');
  copyFileSync(GUARD, backup);
  try {
    const broken = original.replace(
      /(static boolean isProduction\(String environment\) \{)/,
      '$1\n        if (true) { return false; } // BITE',
    );
    assert.notEqual(broken, original, '注入失败：方法签名没匹配上（护栏被重构后本守卫需同步）');
    writeFileSync(GUARD, broken, 'utf8');

    const outcome = spawnSync(
      'mvn',
      ['-o', 'test', '-Dtest=McpProductionWriteE2ETest', '-DfailIfNoTests=false', '-Dconsole.build.skip=true'],
      { cwd: STARTER, encoding: 'utf8', shell: true, timeout: 600_000 },
    );
    const output = `${outcome.stdout || ''}${outcome.stderr || ''}`;
    assert.notEqual(
      outcome.status,
      0,
      '护栏被拆掉后 E2E 仍然全绿——说明这些端到端测试没在守，硬不变量失去证据',
    );
    assert.match(
      output,
      /productionWriteIsRejectedOverRealHttp|Failures: [1-9]/,
      '失败原因不像是由生产写放行引起，请人工确认',
    );
  } finally {
    writeFileSync(GUARD, original, 'utf8');
    if (existsSync(backup)) unlinkSync(backup);
  }
});
