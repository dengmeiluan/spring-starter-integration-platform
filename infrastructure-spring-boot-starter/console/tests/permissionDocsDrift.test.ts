import assert from 'node:assert/strict';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

const REPO = new URL('../../..', import.meta.url);
const read = (rel) => readFileSync(new URL(rel, REPO), 'utf8');

/**
 * 权限串数量不许「说小了」。
 *
 * <p>2026-11-19 实测：starter README 的权限串表已经写 **11 个**，而
 * `infrastructure-spring-boot-starter/AGENTS.md`（两处）、`docs/QUICKSTART.md`、
 * 仓根 README 还停在 **8 个 / 4 个**。照它们接入会漏掉 3 枚 MCP 密钥权限——
 * 而漏授**不会报错**，只会让对应页面变成「无权限」死页：
 * 这正是 2026-11-16 漏 `infra:mcp:overview` 时 MCP 工具面只剩一行红字的同一类事故。
 *
 * <p>判据：从 Java 源码里数出**真实的**权限串集合，再要求各处文档的条数与它一致、
 * 且 starter README 的表逐条列出。数字不再靠人记。
 */

const JAVA_ROOT = new URL('infrastructure-spring-boot-starter/src/main/java/', REPO);

function javaFiles(dir, collected = []) {
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry);
    if (statSync(full).isDirectory()) javaFiles(full, collected);
    else if (entry.endsWith('.java')) collected.push(full);
  }
  return collected;
}

/** 真实权限串集合：形如 "infra:xxx:yyy" 的字符串字面量（排除 infra:// 资源 URI）。 */
function permissionStrings() {
  const all = javaFiles(fileURLToPath(JAVA_ROOT))
    .map((file) => readFileSync(file, 'utf8'))
    .join('\n');
  const found = new Set();
  for (const match of all.matchAll(/"infra:([a-z][a-z0-9:-]*)"/g)) {
    found.add('infra:' + match[1]);
  }
  return [...found].sort();
}

const PERMISSIONS = permissionStrings();

test('解析出真实权限串集合（判据不能空转）', () => {
  assert.ok(PERMISSIONS.length >= 8, `只解析到 ${PERMISSIONS.length} 枚权限串，解析可能失效`);
  // 这四枚是 MCP 密钥面的核心，必须都在集合里
  for (const required of ['infra:mcp:overview', 'infra:mcp:key:issue', 'infra:mcp:key:revoke', 'infra:mcp:key:manage-all']) {
    assert.ok(PERMISSIONS.includes(required), `权限串集合缺 ${required}`);
  }
});

test('starter README 的权限串表必须逐条列全', () => {
  const readme = read('infrastructure-spring-boot-starter/README.md');
  assert.ok(
    readme.includes(`**${PERMISSIONS.length} 个**权限串`),
    `starter README 没有写明「${PERMISSIONS.length} 个」权限串`,
  );
  const missing = PERMISSIONS.filter((permission) => !readme.includes('`' + permission + '`'));
  assert.deepEqual(missing, [], `starter README 的权限串表缺：${missing.join(', ')}`);
});

test('各处接入文档的条数必须与真实集合一致（不许说小）', () => {
  const docs = {
    'infrastructure-spring-boot-starter/AGENTS.md': read('infrastructure-spring-boot-starter/AGENTS.md'),
    'docs/QUICKSTART.md': read('docs/QUICKSTART.md'),
    'README.md': read('README.md'),
  };
  for (const [name, content] of Object.entries(docs)) {
    assert.ok(
      content.includes(`${PERMISSIONS.length} 个`),
      `${name} 没有提到「${PERMISSIONS.length} 个」权限串——说小了会让宿主漏授，漏授不报错只出死页`,
    );
    // 旧数字不许留着
    for (const stale of ['8 个 `infra:*`', '**8 个**权限串', '4 个 `infra:*` 权限串']) {
      assert.ok(!content.includes(stale), `${name} 仍残留旧表述「${stale}」`);
    }
  }

  const englishReadme = read('README_EN.md');
  const missingEnglishPermissions = PERMISSIONS.filter((permission) => !englishReadme.includes('`' + permission + '`'));
  assert.deepEqual(missingEnglishPermissions, [], `README_EN.md permission list is missing: ${missingEnglishPermissions.join(', ')}`);
});
