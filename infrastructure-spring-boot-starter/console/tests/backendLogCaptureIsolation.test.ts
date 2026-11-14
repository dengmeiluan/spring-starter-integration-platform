import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * 测试日志捕获的**隔离守卫**（2026-11-14）。
 *
 * <h3>它守的是一次真实的、代价很高的红</h3>
 * 后端全量跑时 `DefaultNacosDataPlaneClientTest` 与 `ElasticsearchResourceScannerTest` 各红 1 条，
 * 而**单独跑这两个类全绿**。诊断探针打出的实际状态是：
 *
 * ```
 * PROBE level=null effective=WARN additive=false appenders=true captured=0
 * ```
 *
 * 根因不是 appender 污染，而是 **级别**：全量跑时某个 Spring 上下文测试把 root 抬到了 WARN，
 * 于是 `log.info(...)` 在**源头**就被过滤掉，appender 一个事件都收不到。
 * 这类红的特征是「全量红、单跑绿、与被测代码无关」，最容易被误读成偶发，
 * 然后教人「重跑一次就好」——那才是真正的损失。
 *
 * <h3>本守卫钉四条</h3>
 * 1. 测试类里**不得再复制** `TestLogCapture` 私有实现（必须用共享的一份）；
 * 2. 共享实现必须**自己把级别设到 TRACE**（只挂 appender 不够）；
 * 3. 必须关掉 additivity，且 `close()` 幂等并**原样还原**级别与 additivity；
 * 4. 不得手工 `addAppender` + 不设级别（这是同款隐患）。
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
const TEST_ROOT = join(REPO_ROOT, 'infrastructure-spring-boot-starter', 'src', 'test', 'java');
const SHARED = join(TEST_ROOT, 'io', 'github', 'dengmeiluan', 'testing', 'LogCapture.java');

/** 递归列出所有 .java 测试源。 */
function javaFiles(dir) {
  const out = [];
  for (const entry of readdirSync(dir)) {
    const full = join(dir, entry);
    if (statSync(full).isDirectory()) {
      out.push(...javaFiles(full));
    } else if (entry.endsWith('.java')) {
      out.push(full);
    }
  }
  return out;
}

test('不得在测试类里复制私有 TestLogCapture（共享 logger 上会互相污染）', () => {
  const offenders = [];
  for (const file of javaFiles(TEST_ROOT)) {
    // 共享实现自身不算拷贝。守卫第一版没跳过它，把共享实现报成了「拷贝」——误报。
    if (file === SHARED) continue;
    const source = readFileSync(file, 'utf8');
    if (/class TestLogCapture\b/.test(source)) {
      offenders.push(file.slice(TEST_ROOT.length + 1).replace(/\\/g, '/'));
    }
  }
  assert.deepEqual(
    offenders,
    [],
    `这些测试类各带一份 TestLogCapture 私有拷贝（共享 logger 上会互相污染，导致无关的随机红）：\n${offenders.join('\n')}`,
  );
});

test('共享实现必须自己管级别（只挂 appender 收不到任何东西）', () => {
  assert.ok(existsSync(SHARED), '缺少共享实现 testing/LogCapture.java');
  const source = readFileSync(SHARED, 'utf8');
  assert.match(source, /setLevel\(Level\.TRACE\)/, '分享捕获器必须自己把 level 设到 TRACE');
  assert.match(source, /previousLevel/, '关闭时必须还原原 level，不能把别的测试的配置改坏');
});

test('共享实现：关 additivity + close 幂等', () => {
  const source = readFileSync(SHARED, 'utf8');
  assert.match(source, /setAdditive\(false\)/, '必须关掉 additivity，否则事件会继续往父 logger 传');
  assert.match(source, /if \(closed\)/, 'close() 必须幂等（重复关闭不得影响别人的 appender）');
  assert.match(source, /logger\.setAdditive\(previousAdditive\)/, '关闭时必须还原 additivity');
});

test('手工 addAppender 必须同时管级别（否则 root 被抬到 WARN 时捕获为空）', () => {
  // 2026-11-14：这条初版是「一律禁止手工 addAppender」，实测发现仓里还有 8 处这样的用法，
  // 它们**当时能过**只是因为 root 恰好还是 INFO —— 一旦执行顺序变化就会突然红。
  //
  // 修法选择：**不改结构，只补级别**。每处的 appender 变量名、teardown、断言方式都不同，
  // 一轮里做 8 次结构改写风险远高于收益；补级别是最小充分修法——它直接消除隐患，
  // 且不改任何现有语义。8 处已全部补上 `setLevel` + teardown 还原，所以上限收到 0。
  // 判定方式：**逐挂载点**检查，而不是「文件里出现过 setLevel 就算」。
  // 第一版按文件判，结果删掉某一处的 setLevel 守卫仍然绿（同文件里的还原语句 setLevel(__prevLevel)
  // 让它误以为「管了级别」）——**守卫的判定粒度不对，就等于没守**。
  const offenders = [];
  for (const file of javaFiles(TEST_ROOT)) {
    if (file === SHARED) continue;
    const lines = readFileSync(file, 'utf8').split('\n');
    if (readFileSync(file, 'utf8').includes('LogCapture.of(')) continue; // 复用共享实现即合规

    lines.forEach((line, index) => {
      if (!/\.addAppender\(/.test(line)) return;
      // 检查**挂载点前后 12 行**内是否有一次「放宽级别」的调用。
      // 第一版只向前看：而实际写法是「addAppender 之后紧接着 setLevel」，
      // 于是 9 处全部误报成「挂载前未见放宽级别」——**方向错了，守卫就把正确代码报成错的**。
      const window = lines.slice(Math.max(0, index - 12), index + 13).join('\n');
      const manages = /\.setLevel\((?:[^)]*\.)?(?:TRACE|DEBUG|INFO|ALL)\)/.test(window);
      if (!manages) {
        offenders.push(`${file.slice(TEST_ROOT.length + 1).replace(/\\/g, '/')}:${index + 1}（挂载点附近未见放宽级别）`);
      }
    });
  }
  assert.deepEqual(
    offenders,
    [],
    `这些文件手工 addAppender 但没管级别或没还原——root 被抬到 WARN 时捕获为空，\n`
      + `或把 TRACE 留给后面的测试：\n${offenders.join('\n')}`,
  );
});
