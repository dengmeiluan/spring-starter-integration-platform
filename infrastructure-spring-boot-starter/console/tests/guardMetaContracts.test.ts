import assert from 'node:assert/strict';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const CONSOLE_ROOT = new URL('..', import.meta.url);
const read = (rel) => readFileSync(new URL(rel, CONSOLE_ROOT), 'utf8');
const GUARD = read('scripts/verify-host-height.mjs');

/**
 * 守卫也需要守卫。
 *
 * <p>2026-11-18 的教训：我给「无内部横滚」断言加白名单时，把条目从 `div.mcp-xxx`
 * 改成裸类名 `mcp-xxx`，而匹配逻辑取「点之后的片段」——裸类名没有点，
 * 片段成了空串，`includes('')` 恒真，**白名单把所有容器都放行了**。
 * 断言跑了、全绿、但一条都没生效。这类「判据恒真」比没写断言更危险：
 * 它给出的是「已验证」的错觉。
 *
 * <p>这组元守卫盯三件事：片段非空、片段真能对上源码里的类名、匹配逻辑显式拒绝空片段。
 */

/** 从脚本里抠出 KNOWN_SCROLLERS 的字符串条目。 */
function whitelistEntries() {
  const block = GUARD.match(/const KNOWN_SCROLLERS = new Set\(\[([\s\S]*?)\]\);/);
  assert.ok(block, '守卫里找不到 KNOWN_SCROLLERS');
  return [...block[1].matchAll(/'([^']+)'/g)].map((m) => m[1]);
}

function walkFiles(dir, extensions, collected = []) {
  for (const entry of readdirSync(dir)) {
    if (entry === 'node_modules' || entry === 'dist') continue;
    const full = join(dir, entry);
    const stats = statSync(full);
    if (stats.isDirectory()) {
      walkFiles(full, extensions, collected);
    } else if (extensions.some((ext) => entry.endsWith(ext))) {
      collected.push(full);
    }
  }
  return collected;
}

test('白名单片段必须非空——空片段会让 includes("") 恒真，白名单变成全部放行', () => {
  const entries = whitelistEntries();
  assert.ok(entries.length >= 4, `只解析到 ${entries.length} 条白名单，解析逻辑可能失效`);
  for (const entry of entries) {
    const fragment = entry.includes('.') ? entry.split('.').slice(1).join('.') : entry;
    assert.ok(fragment.length > 0, `白名单条目「${entry}」解析出的片段为空——它会让所有容器被放行`);
  }
});

test('匹配逻辑必须显式拒绝空片段', () => {
  // 光有「条目非空」还不够：将来有人写 'div.' 这种，片段依然是空串。
  assert.match(GUARD, /fragment\.length > 0 && head\.includes\(fragment\)/, '匹配逻辑没有显式检查空片段');
  assert.match(GUARD, /entry\.includes\('\.'\) \? entry\.split\('\.'\)\.slice\(1\)\.join\('\.'\) : entry/, '没有「裸类名直接用整条」的分支');
});

test('白名单里的类名必须真能在源码里找到（防止条目腐烂）', () => {
  const sources = walkFiles(fileURLToPath(new URL('src', CONSOLE_ROOT)), ['.css', '.tsx', '.ts'])
    .map((file) => readFileSync(file, 'utf8'))
    .join('\n');
  const stale = whitelistEntries().filter((entry) => {
    const fragment = entry.includes('.') ? entry.split('.').slice(1).join('.') : entry;
    return !sources.includes(fragment);
  });
  assert.deepEqual(stale, [], '这些白名单条目在源码里找不到对应类名（类名改了或元素删了）：\n  ' + stale.join('\n  '));
});

test('白名单条目不许替真缺陷挡枪（密钥卡片列表不该横滚）', () => {
  // 2026-11-19：`div.mcp-key-list` 曾被写成「列多的台账，横滚是常规交互」——
  // 实际它是**纵向卡片列表**：390 实测 210/292，溢出的是一枚 chip 与配额行。
  // 白名单写错比没有白名单更危险：它把真缺陷变成「已知可接受」。
  assert.ok(!whitelistEntries().some((entry) => entry.includes('mcp-key-list')),
    'mcp-key-list 又进了滚白名单——它是纵向卡片列表，溢出必须靠折行解决，不该横滚');
  // 折行规则必须在（撤掉它守卫会立刻报红，自证过）
  const css = readFileSync(new URL('../src/styles/mcp-tools.css', import.meta.url), 'utf8');
  assert.match(css, /\.mcp-key-card \.mcp-flag \{ white-space: normal; overflow-wrap: anywhere; \}/,
    '密钥卡片里的 chip 没有折行规则，长权限串会把卡片撑出横滚');
});
