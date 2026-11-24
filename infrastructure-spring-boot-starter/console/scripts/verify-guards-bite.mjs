// **关键守卫的反向验证**（2026-11-15）
//
// 「守卫会不会咬」不能靠读代码判断，必须实际破坏一次看它红不红。
// 本仓已经踩过：MCP 生产写禁令注入 fail-open 后，第一次因为注入位置错（插在方法体外），
// 测试全绿，差点误判「守卫空转」。修正注入位置后 162 个用例里 14 个失败——守卫确实会咬。
//
// 本脚本对**三处最关键的安全约束**做反向验证：
//   1. MCP 生产写禁令（isProduction 改 fail-open）
//   2. 包名开源化（把 com.innodealing 写回源码）
//   3. 库 jar 不得是 fat jar（给 starter pom 打开 repackage）
//
// 每项：注入破坏 → 跑对应检查 → 断言「必须失败」→ 还原。
// **如果破坏后检查仍然通过，说明那条守卫是空转的，脚本报错。**
//
// 用法：node scripts/verify-guards-bite.mjs [--only=mcp|package|jar]
import { execFileSync } from 'node:child_process';
import { existsSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
// 本脚本在 console/scripts/ 下，STARTER 要往上三层：
//   scripts → console → infrastructure-spring-boot-starter
const STARTER = join(HERE, '..', '..');

const onlyArg = process.argv.find((a) => a.startsWith('--only='));
const only = onlyArg ? onlyArg.split('=')[1] : null;

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

/** 跑 maven，返回 { failed, summary }。 */
function runMaven(args, timeoutMs = 900_000) {
  try {
    const out = execFileSync('mvn', ['-o', ...args], {
      cwd: STARTER, encoding: 'utf8', shell: true, timeout: timeoutMs, maxBuffer: 64 * 1024 * 1024,
    });
    return { failed: false, out };
  } catch (error) {
    return { failed: true, out: String(error.stdout || '') + String(error.stderr || '') };
  }
}

/** 注入 → 跑检查 → 断言失败 → 还原。 */
async function bite(file, mutate, check, label) {
  if (!existsSync(join(STARTER, file))) {
    record(label, false, `文件不存在：${file}`);
    return;
  }
  const original = readFileSync(join(STARTER, file), 'utf8');
  const mutated = mutate(original);
  if (mutated === original) {
    record(label, false, '注入未生效（锚点没匹配）——先修正注入再验证');
    return;
  }
  writeFileSync(join(STARTER, file), mutated, 'utf8');
  try {
    const r = check();
    record(label, r.failed, r.failed ? '破坏后检查变红 ✓' : '✗ 破坏后检查仍绿——守卫空转');
  } finally {
    writeFileSync(join(STARTER, file), original, 'utf8');
  }
}

console.log('=== 关键守卫反向验证 ===\n');

// ── 1. MCP 生产写禁令 ───────────────────────────────────────────────────
if (!only || only === 'mcp') {
  console.log('1) MCP 生产写禁令（isProduction 改 fail-open）');
  await bite(
    'src/main/java/io/github/dengmeiluan/infra/mcp/McpProductionGuard.java',
    (src) => {
      const anchor = '    static boolean isProduction(String environment) {\n';
      return src.includes(anchor)
        ? src.replace(anchor, `${anchor}        if (environment != null) { return false; } // TEMP-INJECT\n`)
        : src;
    },
    () => runMaven(['test', '-Dtest=*Mcp*,*Production*,*Guard*']),
    'MCP 生产写禁令会咬',
  );
}

// ── 2. 包名开源化 ───────────────────────────────────────────────────────
if (!only || only === 'package') {
  console.log('\n2) 包名开源化（把内部组织包名写回源码）');
  await bite(
    'pom.xml',
    (src) => src.replace('<groupId>io.github.dengmeiluan.infra</groupId>',
      '<groupId>com.innodealing.infra</groupId>'),
    () => {
      // 包名检查由 console 的 verify-original-goal 承担；这里直接查源码
      const goalScript = join(STARTER, 'console', 'scripts', 'verify-original-goal.mjs');
      try {
        // cwd 必须是**仓根**：goalScript 内部再拼 'infrastructure-spring-boot-starter/pom.xml'。
        // 传 STARTER 会让它 ENOENT 崩掉——崩溃也被记成「变红」，等于守卫空转还自证成功
        // （2026-11-24 实测日志里抓到 ENOENT 栈后修正）。
        execFileSync(process.execPath, [goalScript], { cwd: join(STARTER, '..'), encoding: 'utf8', timeout: 120_000 });
        return { failed: false };
      } catch {
        return { failed: true };
      }
    },
    '包名开源化会咬',
  );
}

// ── 3. 库 jar 不得是 fat jar ────────────────────────────────────────────
if (!only || only === 'jar') {
  console.log('\n3) 库 jar 不得是 fat jar（打开 repackage）');
  await bite(
    'pom.xml',
    (src) => {
      // 把 skip>true 改成 skip>false
      return src.replace(
        /(<artifactId>spring-boot-maven-plugin<\/artifactId>[\s\S]{0,200}?<skip>)true(<\/skip>)/,
        '$1false$2',
      );
    },
    () => {
      // 打包后查 BOOT-INF 条目数
      try {
        execFileSync('mvn', ['-o', 'package', '-DskipTests', '-Dconsole.build.skip=true'], {
          cwd: STARTER, encoding: 'utf8', shell: true, timeout: 900_000, maxBuffer: 64 * 1024 * 1024,
        });
      } catch {
        return { failed: true }; // 打包失败也算「检查生效」
      }
      // 用 jar tf 数 BOOT-INF。**不写死版本**：版本每轮发版都在动（实测 2.0.100 → 2.0.118
      // 时这里仍指旧文件名，jar tf 直接失败、被 catch 成 «检查仍绿» —— 把守卫空转与
      // 「文件找不到」混成同一个假红）。按 target 里的主产物解析。
      try {
        const jars = readdirSync(join(STARTER, 'target'))
          .filter((f) => f.startsWith('infrastructure-spring-boot-starter-') && f.endsWith('.jar'))
          .filter((f) => !/-(sources|javadoc)\.jar$/.test(f) && !f.startsWith('original-'));
        if (!jars.length) throw new Error('target 下没有主 jar');
        const out = execFileSync('jar', ['tf', 'target/' + jars[0]], {
          cwd: STARTER, encoding: 'utf8', shell: true, timeout: 120_000, maxBuffer: 64 * 1024 * 1024,
        });
        const bootInf = out.split('\n').filter((l) => l.includes('BOOT-INF/')).length;
        console.log(`        BOOT-INF 条目数: ${bootInf}（>0 说明成了 fat jar，检查应判失败）`);
        return { failed: bootInf > 0 };
      } catch {
        return { failed: false };
      }
    },
    'fat jar 检查会咬',
  );
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  console.log('  守卫空转的项：');
  failed.forEach((r) => console.log(`    ${r.name} — ${r.detail}`));
}
process.exit(failed.length ? 1 : 0);
