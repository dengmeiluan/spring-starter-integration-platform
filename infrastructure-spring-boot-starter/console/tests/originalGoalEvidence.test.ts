import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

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
