import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **演示站必须能看见所有受权限保护的能力**（2026-11-15）。
 *
 * <h3>发现过程</h3>
 * 量「连接页操作列」时发现 12 行全是空的。一路追下去是**两级**缺失：
 *
 * 1. mock 数据的 `allowedActions` 里没有 `COPY_CONNECTION`
 *    → `preferredConnectionCopyFormat()` 恒返回 null；
 * 2. 补上之后仍不渲染——`SESSION_MOCK.permissions` 里没有 `infra:connection:config`，
 *    而 `<PermissionButton>` 在权限缺失时**直接 `return null`**（不是禁用，是整个不存在）。
 *
 * 第 2 条的杀伤面比想象大：`infra:connection:config` 被 4 个组件使用——
 * 复制客户端配置、凭据揭示、详情抽屉配置动作、批量操作栏。缺它，演示站上
 * **本平台最核心的「复制连接凭据」能力完全不可见**。
 *
 * <h3>为什么必须用守卫钉住</h3>
 * 这类缺陷**不会让任何测试变红**：页面正常渲染、没有报错、只是少了一排按钮。
 * 只有「拿真实权限集合去比对所有 PermissionButton 的声明」这种机械检查才抓得到。
 *
 * mock 数据里原本就有同类注释（「少一个，对应页面在预览里就只剩 403 —— 而 403 截图
 * 会被误读成『页面做坏了』」），说明这个坑**至少踩过第二次**——所以这次写进守卫。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const SRC = join(CONSOLE, 'src');
const MOCK = readFileSync(join(CONSOLE, 'scripts', 'design-mock-data.mjs'), 'utf8');

/** 递归收集所有 .tsx 源文件。 */
function walk(dir) {
  const out = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) out.push(...walk(full));
    else if (entry.name.endsWith('.tsx') || entry.name.endsWith('.ts')) out.push(full);
  }
  return out;
}

/** 源码里所有 `<PermissionButton permission="...">` 声明的权限串。 */
function requiredPermissions() {
  const perms = new Map();
  for (const file of walk(SRC)) {
    const text = readFileSync(file, 'utf8');
    for (const m of text.matchAll(/permission="([^"]+)"/g)) {
      const key = m[1];
      if (!perms.has(key)) perms.set(key, []);
      perms.get(key).push(file.slice(SRC.length + 1));
    }
  }
  return perms;
}

/** SESSION_MOCK.permissions 数组。 */
function sessionPermissions() {
  const block = /SESSION_MOCK\s*=\s*\{[\s\S]*?permissions:\s*\[([\s\S]*?)\]/.exec(MOCK);
  assert.ok(block, '找不到 SESSION_MOCK.permissions');
  return [...block[1].matchAll(/'([^']+)'/g)].map((m) => m[1]);
}

test('演示 session 的权限必须覆盖所有 PermissionButton 声明', () => {
  const required = requiredPermissions();
  assert.ok(required.size >= 1, '没找到任何 PermissionButton 声明，解析可能失效');
  const granted = new Set(sessionPermissions());

  const missing = [...required.entries()]
    .filter(([perm]) => !granted.has(perm))
    .map(([perm, files]) => `${perm}（被 ${[...new Set(files)].join(', ')} 使用）`);

  assert.deepEqual(
    missing,
    [],
    '演示会话缺少这些权限串——对应按钮在演示站上会**整个消失**（PermissionButton 缺权限即 return null，'
      + '不是禁用），而截图/演示会被误读成「页面做坏了」：\n' + missing.join('\n'),
  );
});

test('mock 连接的 allowedActions 必须含 COPY_CONNECTION（否则复制按钮永不渲染）', () => {
  assert.match(
    MOCK,
    /allowedActions:[\s\S]{0,200}COPY_CONNECTION/,
    'mock 数据的 allowedActions 里没有 COPY_CONNECTION——'
      + 'preferredConnectionCopyFormat() 会恒返回 null，操作列复制按钮永不出现',
  );
});

test('生产环境不得给 COPY_CONNECTION（生产写永不经一键复制暴露）', () => {
  // 找 allowedActions 的 isProd 三元表达式
  const block = /allowedActions:\s*isProd\s*\?\s*\[([\s\S]*?)\]\s*:\s*\[([\s\S]*?)\]/.exec(MOCK);
  assert.ok(block, 'allowedActions 的 isProd 三元结构变了，请同步更新本守卫');
  const prodActions = block[1];
  assert.doesNotMatch(
    prodActions,
    /COPY_CONNECTION/,
    '生产环境分支里出现了 COPY_CONNECTION——生产写凭据绝不可经一键复制暴露（用户硬性要求）',
  );
});

test('mock 行对象内不得有重复键（重复键会静默覆盖，本次踩过）', () => {
  // 提取 connectionRow 里 return 的对象字面量，检查顶层键是否重复
  const start = MOCK.indexOf('const connectionRow');
  assert.ok(start > 0, '找不到 connectionRow');
  const seg = MOCK.slice(start, start + 4000);
  const keys = [...seg.matchAll(/^\s{4}([a-zA-Z][a-zA-Z0-9]*):/gm)].map((m) => m[1]);
  const seen = new Map();
  const dupes = [];
  for (const k of keys) {
    if (seen.has(k)) dupes.push(k);
    seen.set(k, true);
  }
  assert.deepEqual(
    dupes,
    [],
    `connectionRow 里有重复键：${dupes.join(', ')}——`
      + 'JS 对象字面量重复键会静默取最后一个，导致原值被无声覆盖（本次修复踩过 allowedCopyFormats）',
  );
});

/**
 * **mock 数据不得硬编码绝对日期**（2026-11-15）。
 *
 * <h3>为什么</h3>
 * 修复「复制按钮不可见」时发现的第二层原因：`cacheExpiresAt` 写死成
 * `2026-11-12T22:15:00`。于是**只要日历走过那一刻**，
 * `snapshotExpired` 永远是 true → 复制/揭示按钮全部 disabled、
 * 页头常驻「快照已过期」。
 *
 * 这是示例数据最典型的慢性病：**到期前一切正常，到期后没有任何测试会红**——
 * 页面照样渲染，只是核心按钮变灰。而且它每天都会变得更糟，不会自己恢复。
 *
 * 正确做法：一切时间字段相对 `Date.now()` 生成（文件头的 `at(offsetMinutes)`）。
 */
test('mock 数据不得硬编码绝对日期（必须相对当前时刻生成）', () => {
  // 去掉注释行后，不该再出现形如 '2026-11-12T...' 的绝对时间字面量
  const code = MOCK.split('\n')
    .filter((line) => {
      const t = line.trimStart();
      return !t.startsWith('//') && !t.startsWith('*') && !t.startsWith('/*');
    })
    .join('\n');
  const hardcoded = [...code.matchAll(/['"`]\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/g)].map((m) => m[0]);
  assert.deepEqual(
    hardcoded,
    [],
    `mock 里还有硬编码绝对日期：${[...new Set(hardcoded)].slice(0, 5).join(', ')}——`
      + '写死的日期会让演示站随时间劣化（过了那一刻，快照永远「已过期」、'
      + '复制/揭示按钮永远禁用），而且不会有任何测试变红。'
      + '请改用 `at(offsetMinutes)` 相对当前时刻生成。',
  );
});

test('mock 必须提供 at() 助手（相对时间的唯一入口）', () => {
  assert.match(
    MOCK,
    /const at = \(offsetMinutes\) =>/,
    '缺少 at() 助手——时间字段一旦散落各地手写，就会重新长回硬编码日期',
  );
});

test('cacheExpiresAt 必须在未来（否则快照被判过期，复制按钮全禁用）', async () => {
  const mod = await import('../scripts/design-mock-data.mjs');
  const exp = mod.CONNECTION_MOCK?.cacheExpiresAt;
  assert.ok(exp, 'CONNECTION_MOCK.cacheExpiresAt 缺失');
  const expMs = new Date(exp).getTime();
  assert.ok(
    expMs > Date.now(),
    `cacheExpiresAt=${exp} 已经过去（现在 ${new Date().toISOString()}）——`
      + '演示站的 snapshotExpired 会恒为 true，复制/揭示按钮全部禁用',
  );
});
