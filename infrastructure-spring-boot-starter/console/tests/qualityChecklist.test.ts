import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import test from 'node:test';

/**
 * 质量清单不能悄悄过期（2026-11-19）。
 *
 * <h3>为什么需要</h3>
 * `docs/QUALITY-CHECKLIST.md` 把设计系统里 20 余条结论压成"一条命令一项"。
 * 这类索引最大的风险是**指向已删除的文件**：清单还在，命令早就跑不了，
 * 后来者按它执行会一头雾水。所以用测试钉住：清单里点到的每个路径必须真实存在，
 * 且条目数不得缩水。
 *
 * <h3>判据</h3>
 * - 清单里所有 `console/...` 与 `docs/...` 路径必须存在（相对仓根）；
 * - 表格行数（以 `| ` 开头且含路径或判据的行）不少于下限；
 * - 六个分组标题（A~F）必须在，防止有人把整段删掉后测试仍绿。
 */
const REPO_ROOT = new URL('../../../', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1');
const CHECKLIST = join(REPO_ROOT, 'docs', 'QUALITY-CHECKLIST.md');

/** 清单里出现的仓内路径（不含 ops 仓库的绝对路径）。 */
function referencedPaths(doc: string): string[] {
  const found = new Set<string>();
  for (const match of doc.matchAll(/`(console\/[A-Za-z0-9._/-]+|docs\/[A-Za-z0-9._/-]+)`/g)) {
    found.add(match[1]);
  }
  return [...found];
}

test('质量清单存在，且六组检查都在', () => {
  assert.ok(existsSync(CHECKLIST), 'docs/QUALITY-CHECKLIST.md 不见了');
  const doc = readFileSync(CHECKLIST, 'utf8');
  for (const heading of ['## A. ', '## B. ', '## C. ', '## D. ', '## E. ', '## F. ']) {
    assert.ok(doc.includes(heading), `质量清单缺少分组：${heading.trim()}`);
  }
});

test('清单里点到的每个仓内路径都真实存在', () => {
  const doc = readFileSync(CHECKLIST, 'utf8');
  const paths = referencedPaths(doc);
  assert.ok(paths.length >= 10, `只解析到 ${paths.length} 个路径，解析逻辑可能失效`);
  // 清单里用 `console/...` 这种对读者友好的写法，而文件实际在 starter 目录下，
  // 所以两处都试；两处都没有才算缺失。
  const STARTER = join(REPO_ROOT, 'infrastructure-spring-boot-starter');
  const missing = paths.filter((rel) => !existsSync(join(REPO_ROOT, rel)) && !existsSync(join(STARTER, rel)));
  assert.deepEqual(missing, [], '这些路径在清单里被引用但文件不存在：\n  ' + missing.join('\n  '));
});

test('清单条目数不得缩水（低于下限说明有人删了整段）', () => {
  const doc = readFileSync(CHECKLIST, 'utf8');
  const rows = doc.split(/\r?\n/).filter((line) => line.startsWith('| ') && line.includes('|'));
  assert.ok(rows.length >= 20, `清单表格行只有 ${rows.length} 行（下限 20）——是否误删了内容？`);
});

test('入口文档必须指向质量清单（否则新人不会发现它）', () => {
  // 2026-11-19：清单做得再全，没人知道也等于零。README 与 AGENTS 是唯二会被人/被 AI
  // 第一眼看的地方，两处都必须有指针——少了任何一处，这条就红。
  for (const entry of ['README.md', 'AGENTS.md']) {
    const path = join(REPO_ROOT, entry);
    assert.ok(existsSync(path), `${entry} 不见了`);
    const text = readFileSync(path, 'utf8');
    assert.ok(
      text.includes('QUALITY-CHECKLIST.md'),
      `${entry} 里没有指向 docs/QUALITY-CHECKLIST.md 的入口——标准做出来没人发现等于没做`,
    );
  }
});