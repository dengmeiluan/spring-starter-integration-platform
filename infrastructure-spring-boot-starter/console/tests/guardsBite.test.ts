import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { closeSync, existsSync, openSync, readFileSync, unlinkSync, writeFileSync } from 'node:fs';
import { isAbsolute, dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **守卫有效性自检**：绿的守卫不算证据，**破坏它就红**才算。
 *
 * <h3>为什么需要这一条</h3>
 * 这个仓里已经有过一次教训（见 `CONTRIBUTING.md` §8 纪律三）：一个守卫按「文件里出现过
 * setLevel 就算管了级别」来判，被同文件的还原语句骗过，**一直绿**——直到我故意删掉一处
 * 才发视它根本没在守。**没在守的守卫比没有守卫更糟**：它给出虚假的安心。
 *
 * 所以本条测试对每个关键守卫施加一次**语义破坏**，期望它变红，然后按字节还原。
 * 破坏点找不到时**直接失败**（而不是跳过）——因为「找不到破坏点」意味着重构后这条
 * 自检已经不再覆盖那个文件，是自检本身失效。
 *
 * <h3>实现要点</h3>
 * <ul>
 *   <li>用 `readFileSync` 拿 Buffer 备份，`writeFileSync` 写回原始 Buffer——**字节级还原**，
 *       不经任何文本往返（本仓有过 `Get-Content | Set-Content` 弄坏编码的事故）；</li>
 *   <li>`finally` 里还原：断言失败也不能把破坏留在工作区；</li>
 *   <li>子进程跑守卫用 `execFileSync`（不经 shell，避免路径/引号问题）。</li>
 * </ul>
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, '..');

/**
 * 仓根：按标记文件向上找，不写死深度。
 *
 * 第一版用 `join(ROOT, '..', '..', 'CONTRIBUTING.md')` —— 算出来是
 * `<starter>/CONTRIBUTING.md`（不存在），于是「破坏文档」那条一写就抛，被算进「仍是绿的」里。
 * **路径算错会伪装成「守卫没生效」**，这是本文件最容易误判的地方。
 */
function findRepoRoot(start) {
  let current = start;
  for (let depth = 0; depth < 8; depth += 1) {
    try {
      readFileSync(join(current, 'CONTRIBUTING.md'));
      return current;
    } catch {
      const parent = dirname(current);
      if (parent === current) break;
      current = parent;
    }
  }
  throw new Error('找不到仓根（向上未找到 CONTRIBUTING.md）');
}

const REPO_ROOT = findRepoRoot(HERE);

/**
 * **破坏改写互斥锁**（2026-11-14）。
 *
 * <h3>为什么需要</h3>
 * 本条自检会临时改写源文件、跑守卫、再还原。而 `node --test` 默认**并行跑多个测试文件**，
 * 别的测试可能在这个窗口内读到**被破坏的中间态**。
 *
 * 实测证据（CI 上的偶发失败）：run#15 的 `methodDocContract` 报
 * 「§8 说预检静默关闭已补解释，但页面里找不到那句解释」——因为那一刻
 * `ConnectionsPage.tsx` 正被这里改写着。同一个 commit 重跑（run#16）就绿，
 * 且诊断输出证明文件内容完全一致（141826 字符、目标文本存在）。
 *
 * **这是测试隔离缺陷，不是被测代码的缺陷。** 修法是让改写窗口串行化。
 *
 * 实现：用 `openSync(..., 'wx')` 的原子创建做锁，带超时自旋。
 * 不引入第三方依赖；锁文件跑完即删，且被 `.gitignore` 的 `*.lock` 覆盖。
 */
const LOCK_TIMEOUT_MS = 120_000;
const LOCK_RETRY_MS = 50;

function acquireLock(lockPath) {
  const deadline = Date.now() + LOCK_TIMEOUT_MS;
  for (;;) {
    try {
      const fd = openSync(lockPath, 'wx');
      writeFileSync(fd, String(process.pid));
      closeSync(fd);
      return;
    } catch (error) {
      if (error.code !== 'EEXIST') throw error;
      // 陈旧锁：持锁进程已不在（被打断的 CI 任务），强行接管
      try {
        const holder = Number(readFileSync(lockPath, 'utf8'));
        let alive = true;
        try {
          process.kill(holder, 0);
        } catch {
          alive = false;
        }
        if (!alive) {
          unlinkSync(lockPath);
          continue;
        }
      } catch {
        // 读不到就当作刚被释放，重试
      }
      if (Date.now() > deadline) {
        throw new Error(`等锁超时（${LOCK_TIMEOUT_MS}ms）：${lockPath}——可能有别的测试卡在改写窗口里`);
      }
      // 同步自旋（本测试整体是同步的，不能用 await）
      const until = Date.now() + LOCK_RETRY_MS;
      while (Date.now() < until) { /* spin */ }
    }
  }
}

function releaseLock(lockPath) {
  try {
    unlinkSync(lockPath);
  } catch {
    // 已被清理
  }
}

const CASES = [
  {
    name: '健康即沉默',
    file: 'src/features/connections/connectionColumnRenderers.tsx',
    find: '        if (row.silent) return null;',
    replace: '',
    guard: 'tests/connectionColumnRenderersContract.test.ts',
  },
  {
    name: '秘密闸门只清自己的键',
    file: 'src/hooks/useConnectionSecretGate.ts',
    find: '      setSecretActionKey((current) => (current === actionKey ? null : current));',
    replace: '      setSecretActionKey(null);',
    guard: 'tests/connectionSecretGateContract.test.ts',
  },
  {
    name: '快照过期两条路径共用回调',
    file: 'src/hooks/useConnectionSnapshotExpiry.ts',
    find: '    const timer = window.setTimeout(handleExpired, Math.max(0, expiresAtMs - Date.now()));',
    replace: '    const timer = window.setTimeout(() => { expiredRef.current = false; handleExpired(); }, expiresAtMs - Date.now());',
    guard: 'tests/connectionSnapshotExpiryContract.test.ts',
  },
  {
    name: '预检关闭必有解释',
    file: 'src/features/connections/useConnectionsPage.tsx',
    // 2026-11-19 R36：该行已迁 notify（tone 形态），破坏点同步——找不到时本自检直接红。
    find: "          notify('快照已轮换，原先冻结的连接已被清空；请重新选择后再预检', { tone: 'warning' });\n",
    replace: '',
    guard: 'tests/connectionPreflightCloseContract.test.ts',
  },
  {
    name: '开关命令文案反映后果',
    file: 'src/features/connections/ConnectionCommandPalette.tsx',
    find: "          label: autoRefreshSec === 30 ? '关闭自动刷新（当前每 30 秒）' : '自动刷新：每 30 秒',",
    replace: "          label: autoRefreshSec === 30 ? '自动刷新：每 30 秒' : '关闭自动刷新（当前每 30 秒）',",
    guard: 'tests/connectionCommandPaletteContract.test.ts',
  },
  {
    name: '表区不写 scroll.y',
    file: 'src/features/connections/ConnectionTableRegion.tsx',
    find: '          columns={table.columns}',
    replace: '          scroll={{ y: 600 }}\n          columns={table.columns}',
    guard: 'tests/connectionTableRegionContract.test.ts',
  },
  {
    name: '多行面板不进横幅插槽',
    file: 'src/features/connections/ConnectionPageChrome.tsx',
    find: '      </div>\n\n      {/* 2026-12-08：验证面板',
    replace: '      {/* 2026-12-08：验证面板',
    guard: 'tests/connectionPageChromeContract.test.ts',
  },
  {
    name: '工具栏契约零 any',
    file: 'src/features/connections/toolbarFiltersProps.ts',
    find: '  savingView: boolean;',
    replace: '  savingView: any;',
    guard: 'tests/toolbarPropsContract.test.ts',
  },
  {
    name: '作废动词不得回退成底层方法名',
    file: 'src/features/connections/useConnectionsPage.tsx',
    find: '    secretActions.invalidateForFilterChange();',
    replace: '    secretActions.changeFilter();',
    guard: 'tests/connectionSecretVerbsContract.test.ts',
  },
  {
    name: '方法文档点名真实存在的守卫',
    file: join(REPO_ROOT, 'CONTRIBUTING.md'),
    find: 'connectionPreflightCloseContract.test.ts',
    replace: 'connectionPreflightCloseContract-GONE.test.ts',
    guard: 'tests/methodDocContract.test.ts',
  },
  // ── 2026-11-19 新增的四条：它们都在这一周里救过人，必须先证明自己会咬 ──────────
  {
    // 同一 bug 出现过三次（byKey / minMs / limit）：类型里有可选字段，函数体里忘了读。
    name: 'api 参数映射漏字段会被抓到',
    file: 'src/api/mcp.ts',
    find: '...(params.limit && params.limit > 0 ? { limit: params.limit } : {}),',
    replace: '',
    guard: 'tests/apiParamMappingContracts.test.ts',
  },
  {
    // 第 73 轮的真身：同一个缩进量写三遍，改一处忘两处 → 窄档 2px 溢出。
    name: 'calc 扣减量与左右缩进必须同值',
    file: 'src/styles/connections.css',
    find: 'max-width: calc(100% - var(--health-band-inset));',
    replace: 'max-width: calc(100% - 30px);',
    guard: 'tests/coupledNumericContracts.test.ts',
  },
  {
    // 第 94 轮：文档把权限串说成 8 个，宿主照此接入 → 漏授 3 枚 → 死页。
    // 2026-11-21 K2F：权限串 11→12（新增 infra:config:write，配置中心写路径）；2026-11-24 12→13（生产导出），
    // 破坏点跟着挪——找不到破坏点时这条元守卫会直接失败（不许静默通过）。
    name: '权限串数量说小了会被抓到',
    file: join(REPO_ROOT, 'infrastructure-spring-boot-starter/README.md'),
    // 2026-11-24：13 = 新增 infra:connection:export-production（生产导出超管权限）。
    find: '**13 个**权限串',
    replace: '**8 个**权限串',
    guard: 'tests/permissionDocsDrift.test.ts',
  },
  {
    // 第 88 轮：文档里的断言条数不许靠人记，必须与守卫脚本自算的一致。
    // 2026-11-19：守卫从「十路由 × 五项 = 200」扩成「加一个自检后交互态 = 220」，
    // 破坏点跟着改——找不到破坏点时这条元守卫会**直接失败**（不许静默通过）。
    name: '文档断言条数落后于守卫会被抓到',
    file: join(REPO_ROOT, 'docs/DESIGN-SYSTEM.md'),
    find: '共 240 条',
    replace: '共 90 条',
    guard: 'tests/docsGuardListContracts.test.ts',
  },
];

for (const testCase of CASES) {
  test(`守卫真的会咬：${testCase.name}`, () => {
    // 守卫文件必须真实存在（2026-11-16 真空洞实证：connectionColumnRenderersContract
    // 曾长期缺失——子进程对不存在文件报错退出，被 catch 判成「守卫失败」，本测试
    // 空转通过。缺文件 = 该守卫已失守，必须显式红出来逼人补齐或下线用例。）
    assert.ok(
      existsSync(join(ROOT, testCase.guard)),
      `守卫文件不存在：${testCase.guard}——自检在空转（破坏它永远“成功”），请补齐守卫或移除该用例`,
    );
    const file = isAbsolute(testCase.file) ? testCase.file : join(ROOT, testCase.file);
    const original = readFileSync(file);
    const text = original.toString('utf8');
    assert.ok(
      text.includes(testCase.find),
      `找不到破坏点（${testCase.file}）——自检已不覆盖该文件，需更新破坏点，否则这条守卫失守`,
    );
    // ⚠ 互斥锁（2026-11-14 CI 偶发失败的真实原因）：
    // 本用例会**临时改写源文件**再还原，而 `node --test` 默认并行跑多个测试**文件**。
    // 实测：CI run#15 的 `methodDocContract` 恰好在改写窗口内读取 `ConnectionsPage.tsx`，
    // 读到被破坏的中间状态 → 该测试红；同一 commit 重跑一次就绿（run#16 通过）。
    // **这是测试隔离缺陷，不是被测代码的缺陷。**
    // 用一把文件锁把「改写窗口」串行化：任何会读这些源文件的测试都不会撞上中间态。
    const lockPath = join(ROOT, 'tests', '.mutation.lock');
    acquireLock(lockPath);
    try {
      try {
        writeFileSync(file, text.replace(testCase.find, testCase.replace), 'utf8');
        let guardFailed = false;
        try {
          // **必须剥掉 NODE_TEST_CONTEXT**：本测试本身跑在 `node --test` 里，
          // 该环境变量会被子进程继承，使子进程按「测试子进程」协议运行（把结果写进
          // IPC 而不是用退出码表达），于是 execFileSync 永远看不到失败——
          // 表现为「明明破坏了，守卫却仍然绿」。这是本条自检第一版的假绿来源。
          const env = { ...process.env };
          delete env.NODE_TEST_CONTEXT;
          execFileSync(process.execPath, ['--test', testCase.guard], {
            cwd: ROOT,
            stdio: 'pipe',
            env,
          });
        } catch {
          guardFailed = true;
        }
        assert.ok(
          guardFailed,
          `施加破坏后 ${testCase.guard} 仍然是绿的——这条守卫没有在守它声称守的事`,
        );
      } finally {
        // 字节级还原：断言失败也不能把破坏留在工作区。
        // Windows 句柄竞争（杀软/索引/并行读者）会让单次 writeFileSync 偶发
        // EUNKNOWN/EBUSY——还原一旦失败=破坏永久留在工作区+下轮连锁红
        // （2026-11-21 波10 三连实锤：CONTRIBUTING.md/toolbarFiltersProps/
        // ConnectionsPage.tsx 全在改写窗口后被留下破坏态）。重试兜底：
        for (let attempt = 0; ; attempt += 1) {
          try {
            writeFileSync(file, original);
            break;
          } catch (err) {
            if (attempt >= 4) throw err;
            const until = Date.now() + 60;
            while (Date.now() < until) { /* spin */ }
          }
        }
      }
    } finally {
      releaseLock(lockPath);
    }
  });
}
