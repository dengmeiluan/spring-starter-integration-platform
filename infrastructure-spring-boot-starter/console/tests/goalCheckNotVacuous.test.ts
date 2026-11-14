import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **需求自检本身不得退化成拼写检查**（2026-11-14）。
 *
 * <h3>为什么要守这个</h3>
 * `verify-original-goal.mjs` 是「17 项承诺还在不在」的答卷人。但如果它的判据是
 * `/namespace/i.test(全部源码拼起来)`，那它答的其实是「文件里出现过这个词吗」——
 * **删掉整段隔离逻辑也照样 PASS**（本轮实测过）。
 *
 * 这与本仓记录过的教训是同一个：**没在守的守卫比没有守卫更糟**，它给出虚假的安心。
 *
 * <h3>本守卫钉什么</h3>
 * <ol>
 *   <li>每一项都必须给出**具体的失败详情**（`fail()` 的第二个参数要带实测值），
 *       否则失败时用户只知道「不满足」，不知道差在哪；</li>
 *   <li>不得出现「整目录拼接后做单词匹配」的判据形态——那是拼写检查，不是契约；</li>
 *   <li>关键判据必须落在**属性标签 / 方法签名 / 错误码**上，而不是自由文本。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE_ROOT = join(HERE, '..');
const SCRIPT = join(CONSOLE_ROOT, 'scripts', 'verify-original-goal.mjs');
const source = readFileSync(SCRIPT, 'utf8').replace(/\r\n/g, '\n');

test('不得用「整目录拼接 + 单词匹配」做承诺判据', () => {
  // 曾经的退化形态：把所有 ConfigCenter 文件拼成一个字符串，然后 /namespace/i.test(...)
  assert.doesNotMatch(
    source,
    /walk\([^)]*\)\s*\n?\s*\.filter\([^)]*ConfigCenter[^)]*\)\s*\n?\s*\.map\([^)]*readFileSync[^)]*\)\s*\n?\s*\.join\(/,
    '自检里出现了「整目录拼接后匹配」的判据——那是拼写检查，删掉实现也可能照样通过',
  );
  // 也不得出现无锚点的裸单词匹配作为唯一判据
  assert.doesNotMatch(
    source,
    /\/[a-z]{4,}\/i\.test\([A-Za-z]+\)\s*\n?\s*\?\s*ok\(/,
    '出现了「只匹配一个裸单词」的判据',
  );
});

test('每一项失败时都要给出实测值（否则红了你也不知道差在哪）', () => {
  // 统计 ok(/fail( 的调用；fail 的第二参数应包含模板插值或变量
  const fails = [...source.matchAll(/fail\(\s*'([^']+)',\s*([^;]+?)\);?/gs)];
  assert.ok(fails.length >= 10, `只找到 ${fails.length} 处 fail()，自检项数不对`);
  for (const [, name, detail] of fails) {
    // 「带实测值」的合规写法：
    //   ① 模板插值 `${...}`；② 三元/表达式；③ 数组方法把变量转文本；④ 整个实参就是变量本身；
    //   ⑤ **含路径/文件名的具体说明**（如「未找到 console/src/pages/ConfigCenterPage.tsx」）——
    //      它比裸变量更有用，读者能直接去那个路径看。前四版漏了 ④⑤，把正确写法反复误报
    //      ——**读取口径不认全，就会把对的报成错的**（本仓第十一次同类问题）。
    const trimmed = detail.trim().replace(/^['"]|['"]$/g, '');
    const hasValue = detail.includes('${')
      || /[A-Za-z_$][\w$]*\s*[?:]/.test(detail)
      || /\.(join|slice|map)\(/.test(detail)
      || (trimmed.length < 120 && /^[A-Za-z_$][\w$]*$/.test(trimmed))
      || /\.[a-z]{2,5}\b|src\/|console\/|\.github\/|pom\.xml/.test(trimmed);
    assert.ok(
      hasValue,
      `「${name}」的失败详情是纯静态文案（${detail.trim().slice(0, 40)}），`
        + '应带上实测值，否则读报的人不知道差在哪',
    );
  }
});

test('关键判据落在结构化锚点上（属性标签 / 方法签名 / 错误码）', () => {
  // nexus：必须落在 deploy.repository.id/url 标签，而不是文件里出现过 nexus
  assert.match(source, /<deploy\\\.repository\\\.id>/, 'nexus 判据应锚定 deploy.repository.id 标签');
  assert.match(source, /<deploy\\\.repository\\\.url>/, 'nexus 判据应锚定 deploy.repository.url 标签');
  // 多命名空间：必须锚定专用方法与错误码
  assert.match(source, /requireVisibleNamespace/, '多命名空间判据应锚定 requireVisibleNamespace 方法');
  assert.match(source, /NAMESPACE_NOT_VISIBLE/, '多命名空间判据应锚定错误码');
  // MCP 工具：必须锚定登记名与动作
  assert.match(source, /register\\\("infra_config_center"/, 'MCP 工具判据应锚定登记名');
});

test('自检当前必须是零失败（承诺仍然成立）', () => {
  let output;
  try {
    output = execFileSync(process.execPath, [SCRIPT], {
      cwd: join(CONSOLE_ROOT, '..', '..'),
      stdio: 'pipe',
      encoding: 'utf8',
      env: (() => {
        const env = { ...process.env };
        // 与 guardsBite 同款：剥掉测试子进程协议变量，否则拿不到真实退出码
        delete env.NODE_TEST_CONTEXT;
        return env;
      })(),
    });
  } catch (error) {
    const text = String(error.stdout || '');
    const failed = text.split('\n').filter((line) => line.startsWith('[FAIL]')).join('\n');
    assert.fail(`原始需求自检出现失败项：\n${failed || text.slice(-400)}`);
  }
  assert.match(output, /合计 17 项，失败 0 项/);
});
