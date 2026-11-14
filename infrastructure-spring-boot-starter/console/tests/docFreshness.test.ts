import assert from 'node:assert/strict';
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **本仓不保留历史文档与一次性产物**（2026-11-16 政策变更）。
 *
 * <h3>为什么改**
 * 2026-11-15 这里钉的是「过时文档必须自带历史标注」——因为当时 `docs/` 里堆着
 * `HANDOFF-infra-2.0-rewrite.md`（记 2.0.0–2.0.7 状态，而当时版本已是 2.0.99），
 * 读者会把它当现状照抄。标注时效能缓解，但没解决问题：**文件仍在，噪声还在**。
 *
 * 2026-11-16 用户明确要求「历史文件和历史一次性产物无需保留」，于是按「只留常青文档」
 * 重新组织：交接材料、实施流水账、审计原始取证、按日期编号的计划稿全部删除，
 * 结论并入 `docs/` 的常青文档（架构 / 设计系统 / SPI 契约 / 验收 / 快速开始 / 索引）。
 *
 * <h3>本守卫钉什么**
 * <ol>
 *   <li>`docs/` 与 starter 的 `docs/` 下**不得**出现按日期编号或带 handoff/state 字样的文档
 *       ——历史稿一旦回流，就会重新变成「没人负责更新」的噪声；</li>
 *   <li>文档索引（`docs/README.md`）里提到的每一份 md 都必须真的存在
 *       ——索引指向空文件比没有索引更糟；</li>
 *   <li>索引**不得**再收录历史目录（`superpowers/`、`ux-audit/`、`history/`）。</li>
 * </ol>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..', '..');
const DOCS = join(REPO, 'docs');
const STARTER_DOCS = join(REPO, 'infrastructure-spring-boot-starter', 'docs');
const INDEX = join(DOCS, 'README.md');

/** 历史稿的文件名特征。 */
const HISTORICAL_NAME = [
  /\d{4}-\d{2}-\d{2}/, // 日期编号：2026-08-09-xxx.md
  /handoff/i, // 交接材料
  /^STATE-/i, // 实施流水账
  /-ledger\.md$/i, // 轮次账本
  /-inventory\.md$/i, // 一次性盘点
  /-proposal\.md$/i, // 一次性提案
];

/** 允许存在的常青文档白名单（新增常青文档请同步这里）。 */
const EVERGREEN = new Set([
  'README.md',
  'ACCEPTANCE.md',
  'ARCHITECTURE.md',
  'DESIGN-SYSTEM.md',
  'QUICKSTART.md',
  'SPI-CONTRACT.md',
  'BACKLOG.md',
  'MCP.md',
  'PRODUCTIZATION.md',
]);

const mdFiles = (dir) => readdirSync(dir).filter((f) => f.endsWith('.md') && statSync(join(dir, f)).isFile());

test('docs/ 下不得出现历史稿（日期编号 / handoff / STATE / 盘点 / 提案）', () => {
  const offenders = [];
  for (const dir of [DOCS, STARTER_DOCS]) {
    if (!existsSync(dir)) continue;
    for (const f of mdFiles(dir)) {
      if (EVERGREEN.has(f)) continue;
      if (HISTORICAL_NAME.some((re) => re.test(f))) offenders.push(join(dir, f).replace(REPO, ''));
    }
  }
  assert.deepEqual(
    offenders,
    [],
    '这些文件是历史稿/一次性产物，本仓不保留（结论请并入常青文档后删除）：\n  ' + offenders.join('\n  '),
  );
});

test('docs/ 下不得有历史子目录（superpowers / ux-audit / history / plans / specs）', () => {
  const banned = ['superpowers', 'ux-audit', 'history', 'plans', 'specs'];
  const found = [];
  for (const dir of [DOCS, STARTER_DOCS]) {
    if (!existsSync(dir)) continue;
    for (const name of readdirSync(dir)) {
      const p = join(dir, name);
      if (statSync(p).isDirectory() && banned.includes(name)) found.push(p.replace(REPO, ''));
    }
  }
  assert.deepEqual(found, [], '历史子目录应删除，其结论并入常青文档：\n  ' + found.join('\n  '));
});

test('文档索引提到的每份 md 都必须存在', () => {
  const index = readFileSync(INDEX, 'utf8').replace(/\r\n/g, '\n');
  const links = [...index.matchAll(/\]\(([^)#]+\.md)(?:#[^)]*)?\)/g)].map((m) => m[1]);
  const missing = [];
  for (const link of links) {
    if (/^https?:/.test(link)) continue;
    const resolved = join(DOCS, link);
    if (!existsSync(resolved)) missing.push(link);
  }
  assert.deepEqual(missing, [], 'docs/README.md 指向了不存在的文档：\n  ' + missing.join('\n  '));
});

test('文档索引不得再收录历史目录', () => {
  const index = readFileSync(INDEX, 'utf8');
  assert.doesNotMatch(
    index,
    /superpowers\/|ux-audit\/|history\//,
    'docs/README.md 又在收录历史目录了——本仓已决定不保留历史稿',
  );
});

test('docs/ 顶层文档数量保持精简（≤10 份）', () => {
  const count = mdFiles(DOCS).length;
  assert.ok(
    count <= 10,
    `docs/ 顶层已有 ${count} 份文档，超过 10 份说明又在堆积——请并入常青文档而不是新增文件`,
  );
});
