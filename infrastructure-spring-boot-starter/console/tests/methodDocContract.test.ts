import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { connectionsImplementationSource } from './helpers/connectionsSource.ts';

/**
 * **方法文档不得变成空话**（2026-11-14）。
 *
 * `CONTRIBUTING.md` §8 写下了「三类结构债、五条纪律」。这类方法论章节最大的风险不是写错，
 * 而是**慢慢失效**：守卫被删了、守卫改名了、案例里的函数不存在了，而文档照旧宣称有守卫。
 * 后来者按文档去找，找不到，就会以为「这里本来就没人管」——比没有文档更糟。
 *
 * 所以本守卫逐个核对 §8 里点名的**三份守卫文件**与**三个实现名字**是否真的存在。
 */
const HERE = dirname(fileURLToPath(import.meta.url));

function findRepoRoot(start) {
  let current = start;
  for (let depth = 0; depth < 8; depth += 1) {
    if (existsSync(join(current, 'CONTRIBUTING.md'))) return current;
    const parent = dirname(current);
    if (parent === current) break;
    current = parent;
  }
  throw new Error('找不到仓根');
}

const REPO_ROOT = findRepoRoot(HERE);
const CONSOLE = join(REPO_ROOT, 'infrastructure-spring-boot-starter', 'console');
const read = (path) => readFileSync(path, 'utf8').replace(/\r\n/g, '\n');

const contributing = read(join(REPO_ROOT, 'CONTRIBUTING.md'));

test('§8 存在且三类修法各自有一节', () => {
  assert.match(contributing, /## 8\. 前端结构债：三类问题、九条纪律/);
  for (const heading of ['执行体一字不差', '时机不同、动作相同', '同义操作一处解释、一处不说']) {
    assert.ok(contributing.includes(heading), `§8 缺少「${heading}」这一类的说明`);
  }
});

test('§8 点名的每一份守卫文件都真实存在（从文档里提取文件名，不硬编码）', () => {
  // 第一版把三个文件名硬编码在本测试里 —— 那只能证明「这三个文件存在」，
  // **证明不了文档说的是真的**：把文档里的文件名改掉，守卫照样绿（实测如此）。
  // 改为从 CONTRIBUTING.md §8 正文里提取 `xxx.test.ts` 形态的名字逐个核对。
  const section = contributing.slice(contributing.indexOf('## 8. 前端结构债'));
  const named = new Set([...section.matchAll(/`([\w.-]+\.test\.ts)`/g)].map((m) => m[1]));
  assert.ok(named.size >= 3, `§8 只点名了 ${named.size} 份守卫，应该至少三份（每类问题一份）`);
  const missing = [...named].filter((guard) => !existsSync(join(CONSOLE, 'tests', guard)));
  assert.deepEqual(
    missing,
    [],
    `§8 声称有这些守卫但文件不存在——文档已失效：${missing.join(', ')}`,
  );
});

test('§8 举例的实现名真实存在（改名却不同步文档 = 文档在撒谎）', () => {
  const snapshotHook = read(join(CONSOLE, 'src/hooks/useConnectionSnapshotExpiry.ts'));
  assert.ok(snapshotHook.includes('onExpired'), '§8 说合并成 onExpired，但钩子里没有这个名字');

  const page = connectionsImplementationSource();
  assert.ok(page.includes('disposeExportSecrets'), '§8 说导出用幂等清理器 disposeExportSecrets，但页面里没有');
  // ⚠ 失败时报出足以定位的信息（2026-11-14）：CI 上这条曾经红过而本机绿，
  // 「找不到那句话」本身没法排查——到底是路径错了、文件被截断、还是内容不同？
  // 所以失败信息里带上：读到的路径、字符数、以及「轮换」附近的实际文本。
  const target = '快照已轮换，原先冻结的连接已被清空';
  if (!page.includes(target)) {
    const anchorIndex = page.indexOf('快照已轮换');
    const around = anchorIndex >= 0
      ? JSON.stringify(page.slice(anchorIndex, anchorIndex + 48))
      : '(全文没有「快照已轮换」)';
    // 失败信息要能直接定位：读到的路径、字符数、是否 CRLF、目标文本附近内容。
    // 上一次只报「找不到那句话」，无法区分是路径错、文件被截断，还是内容不同。
    assert.fail(
      `§8 说预检静默关闭已补解释，但页面里找不到那句解释。\n`
      + `  读取路径: 连接中心实现源码（${join(CONSOLE, 'src/pages/ConnectionsPage.tsx')} + src/features/connections/*）\n`
      + `  字符数: ${page.length}\n`
      + `  含 CRLF: ${/\r\n/.test(page)}\n`
      + `  「快照已轮换」附近: ${around}\n`
      + `  提示：若这里读到的字符数比磁盘上的少，说明有别的测试正在改写该文件——`
      + `测试应串行执行（见 package.json 的 --test-concurrency=1）。`,
    );
  }
});

test('§8 的三条通用纪律都在（防止后来者只抄表格不抄纪律）', () => {
  for (const rule of ['先钉行为，再改结构', '调用点要说「为什么」', '守卫自己也会说谎']) {
    assert.ok(contributing.includes(rule), `§8 缺少纪律「${rule}」`);
  }
});

test('§8 提到的作废粒度表守卫真实存在', () => {
  assert.ok(
    existsSync(join(CONSOLE, 'tests', 'connectionSecretInvalidationContract.test.ts')),
    '§8 举例的作废粒度表守卫不存在',
  );
});
