# ES Console 产品化与布局体验轮 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 建立布局审计方法论（检查单 + 全页巡检 harness），修复全局框架层布局问题，并按 core/search/index 三组轮转完成本轮产品化与布局体验改造（查询工作台 19-Task 按映射表落位执行）。

**Architecture:** 三轨编制——轨道 0（DESIGN_SPEC §9 检查单 + `.e2e/ux-audit.js` 53 路由自动巡检）→ 轨道 1（布局 token/断点收编/shell 审计 + 查询工作台 Task 13-16 前置）→ 轨道 2 分组轮转（① core 含 Task 17；② search 含 Task 1-12/18/19；③ index）。设计依据：`docs/superpowers/specs/2026-08-07-ux-round-productization-design.md`（D1-D9）。

**Tech Stack:** Vue 3.5 + TS + Pinia + naive-ui（console）；Node + playwright（e2e harness）；vitest + happy-dom；Maven（starter 发布）。

**执行纪律（全计划通用）：**
- 命令工作目录：npm/node 类在 `es-rebuild-spring-boot-starter/console`（e2e 在 `es-rebuild-spring-boot-starter`）；PowerShell 用 `;` 分隔，不用 `&&`。
- 标注「引用执行 QW Task N」的步骤：打开 `docs/superpowers/plans/2026-08-07-query-workbench-redesign.md` 对应 Task 按原文逐步执行（其内部含完整代码/测试/commit block），本计划不复制；完成后回本计划继续。
- 走查修复类任务（B2/C3/D3/E2）的输入是审计产出的问题清单——清单内容无法预知，但**修复动作必须且只许从「修复模式库」（Task C3 内）选取**；清单之外的问题不顺手修。

---

## 文件结构

**创建：**
- `es-rebuild-spring-boot-starter/.e2e/ux-audit.js` — 全页自动巡检 harness（Task A2）
- `docs/ux-audit/baseline.json` — 基线报告（Task A3 产物）
- `docs/ux-audit/core.md` / `search.md` / `index.md` — 各组问题清单（Task C2/D3/E1 产物）

**修改：**
- `es-rebuild-spring-boot-starter/console/DESIGN_SPEC.md` — 新增 §9 布局专项审计检查单（Task A1，92 行后「## 批次记录」前插入）
- `es-rebuild-spring-boot-starter/console/src/theme.css` — 间距阶梯 + 页面最大宽度 token（Task B1，「尺寸节奏」区 47 行附近）
- `es-rebuild-spring-boot-starter/console/src/App.vue` — `.page` padding token 化 + 超宽屏居中（Task B1，287 行）
- `es-rebuild-spring-boot-starter/console/src/components/SideNav.vue` / `TopBar.vue` — shell 审计修复（Task B2，内容依审计清单）
- `es-rebuild-spring-boot-starter/pom.xml` — 轮末版本 bump（Task F1）
- 各组视图文件 — 轮转修复（Task C3/D3/E2，内容依各组清单）

**引用执行（不改动其文件）：** 查询工作台 plan 的 Task 1-19 全部，映射：Task 13-16→B3，Task 17→C1，Task 1-12→D1，Task 18-19→D2。

---

## 轨道 0：方法论

### Task A1: DESIGN_SPEC §9 布局专项审计检查单

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/DESIGN_SPEC.md`（92 行 `### 8.4` 段结束后、94 行 `## 批次记录` 前插入）

- [ ] **Step 1: 插入 §9 全文**

锚点是 `## 批次记录` 行，在其**前面**插入以下内容（含结尾空行）：

```markdown
## §9 布局专项审计检查单（2026-08-07 产品化与布局体验轮新增，永久规范）

逐页对照打分项（ux-audit 机检 + 截图目检）：

1. **栅格对齐**：卡片/表单/表格的左右边缘在同页内对齐；多栏间距一致。
2. **间距节奏**：页内纵向间距只取阶梯值（8/12/16/24），不出现孤岛随机值；新代码一律使用 `--sp-*` token。
3. **响应式断点**：双栏→单栏堆叠只许 `@media (max-width: 1100px)`；局部紧凑微调只许 `@media (max-width: 900px)`；禁止其他值（历史值随轮转逐组归一，新页/新代码只允许标准值）。
4. **密度层级**：主数据区密度高于辅助区；工具栏不挤占数据行高。
5. **溢出与截断**：无横向滚动条（表格内部滚动除外）；长名称有省略策略且 title 全名可达。
6. **四态位置**：加载/空/错/正常四态在页内位置一致（对齐 §1 既有规范）。
7. **头部结构**：符合 §7 统一结构（图标+标题+副标题+右侧操作区），无自造变体。

附 A. 断点豁免：无（如需新增豁免值，先改本节再写代码）。
附 B. `--page-maxw` 宽屏豁免页清单：表格密度页可申请豁免，豁免页登记于此（初始为空）。
```

- [ ] **Step 2: 验证插入位置**

Run: `powershell -c "Select-String -Path 'es-rebuild-spring-boot-starter/console/DESIGN_SPEC.md' -Pattern '§9|## 批次记录' | ForEach-Object { \"$($_.LineNumber): $($_.Line)\" }"`
Expected: §9 标题行号 < 批次记录行号，且 §9 在 §8.4 之后。

- [ ] **Step 3: Commit**（工作目录：仓根）

```bash
git add es-rebuild-spring-boot-starter/console/DESIGN_SPEC.md
git commit -m "docs(console): DESIGN_SPEC §9 layout audit checklist"
```

---

### Task A2: ux-audit.js 全页巡检 harness

**Files:**
- Create: `es-rebuild-spring-boot-starter/.e2e/ux-audit.js`

- [ ] **Step 1: 写 harness 完整脚本**

```js
// ux-audit 全页布局巡检：从 router.ts 自动提取 NAV_ITEMS（53 路由零手维护），
// 双档视口截图 + 四路错误采集 + 布局度量，按组聚合输出 report.json。
// 用法: node .e2e/ux-audit.js [--group core] [--base http://localhost:7789/quotehub]
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');

const ROOT = __dirname; // .e2e/
const ROUTER = path.join(ROOT, '../console/src/router.ts');
const args = process.argv.slice(2);
function argOf(name, dflt) { const i = args.indexOf('--' + name); return i >= 0 ? args[i + 1] : dflt; }
const ONLY_GROUP = argOf('group', null);
const BASE = argOf('base', 'http://localhost:7789/quotehub');
const CONSOLE_URL = BASE + '/console/index.html?v=uxaudit';
const API = BASE + '/internal/es/index';
const OUT_DIR = path.join(ROOT, 'ux-audit', ONLY_GROUP || 'all');

/* 从 router.ts 行级字面量提取 { path, name, group } —— 每个导航项一行，行内正则即可 */
function routes() {
  const src = fs.readFileSync(ROUTER, 'utf8');
  const items = [];
  const re = /\{\s*path:\s*'([^']+)',\s*name:\s*'([^']+)'[^}]*?group:\s*'([^']+)'/g;
  let m;
  while ((m = re.exec(src))) items.push({ path: m[1], name: m[2], group: m[3] });
  if (!items.length) throw new Error('NAV_ITEMS 解析为空：router.ts 结构可能已变化');
  return ONLY_GROUP ? items.filter(i => i.group === ONLY_GROUP) : items;
}

/* 布局度量（注入页面）：横向溢出/溢出元素/文本截断计数/卡片与页头结构 */
function measure() {
  const de = document.scrollingElement || document.documentElement;
  const vw = de.clientWidth;
  const overflowX = de.scrollWidth > vw + 1;
  const clipped = [];
  let truncated = 0;
  document.querySelectorAll('body *').forEach(el => {
    const r = el.getBoundingClientRect();
    if (r.width <= 0 || r.height <= 0 || r.top >= innerHeight || r.bottom <= 0) return;
    if (overflowX && r.right > vw + 1 && clipped.length < 5) {
      const cls = typeof el.className === 'string' && el.className ? '.' + el.className.split(' ')[0] : '';
      clipped.push(el.tagName.toLowerCase() + cls);
    }
    if (el.children.length === 0 && (el.textContent || '').trim() && el.scrollWidth > el.clientWidth + 1) truncated++;
  });
  return {
    overflowX, clipped, truncated,
    cards: document.querySelectorAll('.card').length,
    heads: document.querySelectorAll('.ph, [class*="-head"], [class*="Head"]').length,
  };
}

(async () => {
  /* 基址预检：不可达立即报错退出，不静默产出空报告 */
  try {
    const r = await fetch(API + '/auth/me', { headers: { 'X-Es-Target': '@host' } });
    if (r.status >= 500) throw new Error('status ' + r.status);
  } catch (e) {
    console.error('FATAL 基址不可达：' + API + ' — ' + e.message + '（用 --base 指向可用实例）');
    process.exit(2);
  }
  const list = routes();
  console.log(`巡检 ${list.length} 页${ONLY_GROUP ? '（组 ' + ONLY_GROUP + '）' : ''}，基址 ${BASE}`);
  fs.mkdirSync(OUT_DIR, { recursive: true });

  const browser = await chromium.launch({ headless: true });
  const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
  const report = { generatedAt: new Date().toISOString(), base: BASE, pages: [] };

  /* 登录（r72 模式：注入 token + 跳过向导） */
  await page.goto(CONSOLE_URL + '#/overview', { waitUntil: 'domcontentloaded' });
  await page.evaluate(async ({ API }) => {
    const r = await fetch(API + '/auth/login', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: 'admin', password: 'es-console' }),
    });
    const j = await r.json().catch(() => ({}));
    if (j && j.token) localStorage.setItem('es-console.auth.token', j.token);
    localStorage.setItem('es-console.wizard.done', '1');
  }, { API });
  await page.reload({ waitUntil: 'domcontentloaded' });
  await page.waitForSelector('.snav', { timeout: 15000 });

  let cur = 'init';
  const errors = [];
  page.on('pageerror', e => errors.push({ page: cur, kind: 'pageerror', msg: String(e).slice(0, 300) }));
  page.on('console', m => { if (m.type() === 'error') errors.push({ page: cur, kind: 'console', msg: m.text().slice(0, 300) }); });
  page.on('requestfailed', r => { if (r.failure() && r.failure().errorText !== 'net::ERR_ABORTED') errors.push({ page: cur, kind: 'reqfail', msg: r.url().slice(0, 200) }); });
  page.on('response', r => { if (r.status() >= 500) errors.push({ page: cur, kind: 'http' + r.status(), msg: r.url().slice(0, 200) }); });

  const slug = p => p.replace(/^\//, '').replace(/\//g, '_') || 'home';
  for (const it of list) {
    cur = it.path;
    const rec = { ...it, shots: [], wide: null, narrow: null, errors: [] };
    await page.goto(CONSOLE_URL + '#' + it.path, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2000);
    const f1 = path.join(OUT_DIR, slug(it.path) + '-w1440.png');
    await page.screenshot({ path: f1 });
    rec.shots.push(path.basename(f1));
    rec.wide = await page.evaluate(measure);
    await page.setViewportSize({ width: 900, height: 800 });
    await page.waitForTimeout(900);
    const f2 = path.join(OUT_DIR, slug(it.path) + '-w900.png');
    await page.screenshot({ path: f2 });
    rec.shots.push(path.basename(f2));
    rec.narrow = await page.evaluate(measure);
    await page.setViewportSize({ width: 1440, height: 900 });
    rec.errors = errors.filter(e => e.page === it.path);
    report.pages.push(rec);
    const flag = (rec.errors.length ? ' E' + rec.errors.length : '') + (rec.wide.overflowX || rec.narrow.overflowX ? ' OVERFLOW' : '');
    console.log(`${flag ? '✗' : '✓'} ${it.group}/${it.path}${flag}`);
  }

  fs.writeFileSync(path.join(OUT_DIR, 'report.json'), JSON.stringify(report, null, 2));

  /* 按组聚合终端汇总（r72 风格扩展） */
  console.log('\n=== 按组汇总 ===');
  const byGroup = {};
  for (const p of report.pages) (byGroup[p.group] = byGroup[p.group] || []).push(p);
  for (const [g, ps] of Object.entries(byGroup)) {
    const errs = ps.reduce((n, p) => n + p.errors.length, 0);
    const ovf = ps.filter(p => p.wide.overflowX || p.narrow.overflowX).length;
    const trunc = ps.reduce((n, p) => n + p.wide.truncated + p.narrow.truncated, 0);
    console.log(`${g}: ${ps.length} 页, 错误 ${errs}, 横向溢出 ${ovf} 页, 截断元素 ${trunc}`);
  }
  console.log('报告: ' + path.join(OUT_DIR, 'report.json'));
  await browser.close();
})().catch(e => { console.error('FATAL', e); process.exit(2); });
```

- [ ] **Step 2: 语法自检**

Run: `node --check .e2e/ux-audit.js`（工作目录 `es-rebuild-spring-boot-starter`）
Expected: 无输出（语法通过）。

- [ ] **Step 3: 路由提取自检（不起浏览器）**

Run: `node -e "const fs=require('fs');const src=fs.readFileSync('console/src/router.ts','utf8');const re=/\{\s*path:\s*'([^']+)',\s*name:\s*'([^']+)'[^}]*?group:\s*'([^']+)'/g;let m,n=0,g={};while((m=re.exec(src))){n++;g[m[3]]=(g[m[3]]||0)+1}console.log(n,JSON.stringify(g))"`（工作目录 `es-rebuild-spring-boot-starter`）
Expected: 输出 `53` 开头，且含 core/search/index/rank 等 12 个组。若数量不符，检查 router.ts NAV_ITEMS 格式是否仍为一行一项。

- [ ] **Step 4: Commit**（工作目录：`es-rebuild-spring-boot-starter`）

```bash
git add .e2e/ux-audit.js
git commit -m "test(console): ux-audit full-page layout inspection harness"
```

---

### Task A3: harness 真机首跑 + 基线报告

**Files:**
- Create（产物）: `docs/ux-audit/baseline.json`、`.e2e/ux-audit/all/`（截图 + report.json，截图不入 git）

- [ ] **Step 1: 确认真机可用**

Run: `node -e "fetch('http://localhost:7789/quotehub/internal/es/index/auth/me').then(r=>console.log('status',r.status)).catch(e=>{console.error('DOWN',e.message);process.exit(2)})"`
Expected: `status 200`（或 401——进程在跑即可）。若 DOWN：先按 HANDOVER 既定流程部署/启动宿主实例，或改用 `--base` 指向可用实例后再继续。

- [ ] **Step 2: 全量首跑**

Run: `node .e2e/ux-audit.js`（工作目录 `es-rebuild-spring-boot-starter`，约 53 页 × 双档，预计 5-8 分钟——**用后台执行或 timeout ≥ 600000**，勿用默认超时）
Expected: 每页打印 ✓/✗，末尾按组汇总表 + 报告路径；进程退出码 0。

- [ ] **Step 3: 产物核对**

Run: `powershell -c "(Get-ChildItem '.e2e/ux-audit/all' -Filter *.png).Count; Test-Path '.e2e/ux-audit/all/report.json'"`
Expected: PNG 106（53×2），report.json 存在。缺一页都要回看该页 ✗ 行原因（登录态/路由变更/页面崩溃）。

- [ ] **Step 4: 归档基线并 commit**（工作目录：`es-rebuild-spring-boot-starter`；`../docs` = 仓根 docs）

```bash
cp .e2e/ux-audit/all/report.json ../docs/ux-audit/baseline.json
git add ../docs/ux-audit/baseline.json
git commit -m "docs: ux-audit baseline report (pre-round)"
```

（确认 `.gitignore` 已忽略 `.e2e/ux-audit/` 截图目录——若未忽略，把 `ux-audit/` 追加进 `.e2e/.gitignore` 或仓根 `.gitignore` 后一并提交。）

---

## 轨道 1：全局框架

### Task B1: 布局 token + .page 内容区策略

**Files:**
- Modify: `es-rebuild-spring-boot-starter/console/src/theme.css:47-48`（「尺寸节奏」区）
- Modify: `es-rebuild-spring-boot-starter/console/src/App.vue:287`（`.page` 规则）

- [ ] **Step 1: theme.css 加 token**

在 `/* 尺寸节奏（4px 网格） */` 行（含 `--r-s/--r-m/--r-l` 行）之后插入：

```css
  /* 间距阶梯（UX 轮 §9.2）：页内间距只许取这组值，散写 px 随轮转收编 */
  --sp-1: 4px; --sp-2: 8px; --sp-3: 12px; --sp-4: 16px; --sp-5: 24px; --sp-6: 32px;
  /* 内容最大宽度（§9 附 B）：≥1920 视口下 .page 用 padding 居中，表格密度页可豁免 */
  --page-maxw: 1600px;
```

- [ ] **Step 2: App.vue `.page` 规则替换**

把 `.page { flex: 1; overflow-y: auto; padding: 16px 20px 40px; }` 替换为：

```css
.page { flex: 1; overflow-y: auto; padding: var(--sp-4) var(--sp-5) var(--sp-6); }
/* UX 轮 §9：超宽屏内容居中（padding 实现，不动 DOM/滚动容器） */
@media (min-width: 1920px) {
  .page { padding-left: calc((100% - var(--page-maxw)) / 2); padding-right: calc((100% - var(--page-maxw)) / 2); }
}
```

（上下 padding 从 20/40 收到阶梯值 24/32，视觉差异亚像素级，属 §9.2 收编动作本身。）

- [ ] **Step 3: 构建 + 类型检查**

Run: `npm run build` 与 `npx vue-tsc --noEmit -p tsconfig.json`（工作目录 `console`）
Expected: 均绿（纯 CSS 改动不应有类型影响，跑是为守住门槛习惯）。

- [ ] **Step 4: Commit**（工作目录：`console`）

```bash
git add src/theme.css src/App.vue
git commit -m "feat(console): spacing scale tokens + ultra-wide page centering (ux round)"
```

---

### Task B2: shell 三件套审计修复

**Files:**
- Modify（按清单确定，仅限）: `console/src/components/SideNav.vue`、`TopBar.vue`、`App.vue`（banner 段）
- Create（产物）: `docs/ux-audit/shell.md`

- [ ] **Step 1: 审计工作表**

打开 `.e2e/ux-audit/all/` 的 `overview-w1440.png` / `overview-w900.png` / `indices-w1440.png` 三张基线截图，逐条对照 §9 检查单看 shell 层（侧栏/顶栏/banner，不看页面内容区），把发现写进 `docs/ux-audit/shell.md`，格式：

```markdown
# shell 层审计清单（2026-08-07）
| # | 级别 | 位置 | 现象 | 修复模式 | 状态 |
|---|------|------|------|---------|------|
| 1 | P2 | SideNav 组标题 | 与 §9.2 间距阶梯不符（13px） | S1 间距 token 化 | ☐ |
```

级别定义：P0 运行时错误 / P1 布局崩坏（溢出、截断、结构缺失）/ P2 体验粗糙。同时汇总基线 report.json 里所有页面 errors 中归属 shell 的条目（如 chunk 加载、顶栏接口 5xx）为 P0。

- [ ] **Step 2: 修复（只许用模式库动作）**

shell 层可用修复模式（完整库见 Task C3，此处取其子集）：
- **S1 间距 token 化**：散写 padding/margin/gap px 值 → 就近阶梯 `--sp-*`；
- **S3 溢出截断**：长文本容器加 `min-width:0; overflow:hidden; text-overflow:ellipsis; white-space:nowrap` + `title` 全名；
- **S4 对齐归一**：同一工具条内控件 `height` 统一为 28px（sm 档），`align-items:center`；
- 每条修复后在 shell.md 勾 ☑。修不动或超出三文件范围的，转记到对应组清单文件末尾「转入」区。

- [ ] **Step 3: 回归门槛**

Run: `npm test` 与 `npx vue-tsc --noEmit -p tsconfig.json`（工作目录 `console`）
Expected: 全绿（既有 96+ 条不破）。

- [ ] **Step 4: 截图对比 + Commit**

真机或 vite 预览打开 `/overview` 1440 与 900 双档截图，与基线同名单对比确认无回归（重点：窄屏侧栏、顶栏换行）。然后（工作目录：`console`，`../../docs` = 仓根 docs）：

```bash
git add src/components/SideNav.vue src/components/TopBar.vue src/App.vue ../../docs/ux-audit/shell.md
git commit -m "fix(console): shell triad layout audit fixes (ux round)"
```

---

### Task B3: W3 前置——执行查询工作台 plan Task 13-16

- [ ] **Step 1:** 引用执行 QW Task 13（`src/utils/midEllipsis.ts` + 4 用例测试）
- [ ] **Step 2:** 引用执行 QW Task 14（`src/composables/useAliases.ts` + 5 用例测试）
- [ ] **Step 3:** 引用执行 QW Task 15（`src/components/IndexOptionRow.vue` + 6 用例测试）
- [ ] **Step 4:** 引用执行 QW Task 16（TopBar/IndexPicker 接入，12 步）
- [ ] **Step 5: 门槛**

Run: `npm test` 与 `npx vue-tsc --noEmit -p tsconfig.json`
Expected: 全绿（含新增 15 条：midEllipsis 4 + useAliases 5 + indexOptionRow 6）。各 Task 的 commit 按原计划内 block 逐个提交。

---

## 轨道 2 · 轮转 ① core 组

### Task C1: 执行查询工作台 plan Task 17（IndexHub 列表增强）

- [ ] **Step 1:** 引用执行 QW Task 17（8 步：别名徽章/复制钮/列宽拖拽，含 `es_console_ihub_w` 持久化）
- [ ] **Step 2: 门槛**

Run: `npm test` 与 `npx vue-tsc --noEmit -p tsconfig.json`
Expected: 全绿。

### Task C2: core 组复扫 + 问题清单

**Files:**
- Create（产物）: `docs/ux-audit/core.md`

- [ ] **Step 1: 聚焦复扫**

Run: `node .e2e/ux-audit.js --group core`（工作目录 `es-rebuild-spring-boot-starter`；真机跑的是**已部署**的旧前端——本步目的是用 harness 产出基线截图供目检，且 B1/B2/B3/C1 的改动要部署后才在真机可见。若当前真机未部署本轮改动，清单中「已被 B/C 任务修掉」的条目勾掉即可，不必复跑）
Expected: `.e2e/ux-audit/core/report.json` + 12 张 PNG。

- [ ] **Step 2: 产出清单**

逐页（/overview、/indices、/workspace、/live、/favorites、/security）双档截图对照 §9 七条 + report.json 机检（errors/overflowX/truncated），写 `docs/ux-audit/core.md`：

```markdown
# core 组布局审计清单（2026-08-07）
| # | 级别 | 页 | 视口 | 现象 | 修复模式 | 状态 |
|---|------|----|------|------|---------|------|
```

条目 >20 时停下，先与用户过优先级再继续。

- [ ] **Step 3: Commit 清单**（工作目录：`console`，`../../docs` = 仓根 docs）

```bash
git add ../../docs/ux-audit/core.md
git commit -m "docs: core group layout audit findings"
```

### Task C3: core 组修复（修复模式库约束）

**Files:**
- Modify（按清单）: core 组 6 个视图 `OverviewView/IndexHubView/WorkspaceView/LiveDashboardView/FavoritesView/SecurityView.vue`

- [ ] **Step 1: 修复模式库（全计划通用，B2/D3/E2 同用）**

| 模式 | 触发 | 标准动作 |
|------|------|---------|
| S1 间距 token 化 | 散写 padding/margin/gap px | 就近取 `--sp-1..6`（4/8/12/16/24/32），非阶梯值先归阶梯再 token |
| S2 断点归一 | `@media (max-width: N)`，N ∉ {1100, 900} | 双栏堆叠语义 → 1100；紧凑微调语义 → 900；替换后双档截图验证 |
| S3 溢出截断 | ux-audit overflowX/truncated 命中 | 容器链补 `min-width:0`；文本加省略三件套 + `title`；表格列 `max-width` + 省略 |
| S4 对齐归一 | 工具条/表单行高不一 | 控件统一 28px 高、`align-items:center`、gap 取 `--sp-2` |
| S5 页头合规 | 无 §7 结构（图标+标题+副标题+操作区） | 按 §7 补足结构，类名沿用该页既有 head 类 |
| S6 四态归位 | 空/错态裸露文本或位置漂移 | 换用既有 `EmptyState.vue`/告警语义色，位置对齐 §1 |

- [ ] **Step 2: 逐条修复**

按 core.md 清单顺序修，每条：改代码 → 该条勾 ☑（备注 commit hash 或跳过原因）。P2 允许「不修」并注明理由（如收益过低）。**清单外问题不顺手修**，转记组清单末尾「下轮登记」。

- [ ] **Step 3: 行为改动配测试**

若修复涉及可测行为（如省略逻辑、条件渲染分支），按仓惯例补 vitest（`src/__tests__/*.spec.ts`，无 @vue/test-utils，手工 mount 范式）；纯样式修复免。

### Task C4: core 组回归 + commit

- [ ] **Step 1:** Run: `npm test` 与 `npx vue-tsc --noEmit -p tsconfig.json` → 全绿
- [ ] **Step 2:** Run: `npm run build` → 绿
- [ ] **Step 3: Commit**（工作目录：`console`）

```bash
git add src/views/ ../../docs/ux-audit/core.md
git commit -m "refactor(console): ux round core group fixes"
```

---

## 轨道 2 · 轮转 ② search 组

### Task D1: 执行查询工作台 plan Task 1-12（AST 翻译层/组件族/同步引擎/双栏）

- [ ] **Step 1-12:** 依序引用执行 QW Task 1 至 Task 12（每个 Task 的步骤/测试/commit block 按原计划原文；W1 Task 1-9 → W2 Task 10-12）
- [ ] **Step 13: 波次门槛**

Run: `npm test` 与 `npx vue-tsc --noEmit -p tsconfig.json`
Expected: 全绿（原计划定义的 15 个 spec 文件全数在列）。

### Task D2: 执行查询工作台 plan Task 18-19（退役 + r105 e2e + 文档）

- [ ] **Step 1:** 引用执行 QW Task 18（退役旧构建器三文件 + 历史 e2e 失效标注 + 残留 grep 验证 0 匹配）
- [ ] **Step 2:** 引用执行 QW Task 19（`.e2e/r105-query-workbench.js` 13 断言 + DESIGN_SPEC/HANDOVER 追加；r105 跑法：终端 A `cd console && npx vite --port 5174`，终端 B `node .e2e/r105-query-workbench.js`，期望 `13 PASS / 0 FAIL`）
- [ ] **Step 3: 门槛**

r105 13/13 + `npm test` + typecheck 全绿。

### Task D3: search 组余页审计修复（搜索模板中心/数据浏览器）

- [ ] **Step 1:** Run: `node .e2e/ux-audit.js --group search`（部署后跑；查询工作台页本身由 D1/D2 验收覆盖，本步关注 `/search-templates`、`/browser` 两页）
- [ ] **Step 2:** 产出 `docs/ux-audit/search.md`（同 C2 模板），>20 条先过优先级
- [ ] **Step 3:** 按模式库（C3 Step 1）修复 + 勾清单
- [ ] **Step 4:** 回归 `npm test` + typecheck + `npm run build` 全绿
- [ ] **Step 5: Commit**

```bash
git add src/views/SearchTemplatesView.vue src/views/BrowserView.vue ../../docs/ux-audit/search.md
git commit -m "refactor(console): ux round search group fixes"
```

（工作目录：`console`）

---

## 轨道 2 · 轮转 ③ index 组

### Task E1: index 组复扫 + 问题清单

- [ ] **Step 1:** Run: `node .e2e/ux-audit.js --group index`
- [ ] **Step 2:** 产出 `docs/ux-audit/index.md`（同 C2 模板；页：/mapping、/mapping-designer、/index-settings、/aliases、/system），>20 条先过优先级
- [ ] **Step 3: Commit 清单**（同 C2 Step 3，文件名替换）

### Task E2: index 组修复 + 断点归一

- [ ] **Step 1:** 按模式库（C3 Step 1）逐条修复；本组已知含 1000px 断点的视图（MappingView/MappingDesignerView 等，以复扫实测为准）随修复归一为 1100/900
- [ ] **Step 2:** 行为改动补 vitest（同 C3 Step 3 纪律）

### Task E3: index 组回归 + commit

- [ ] **Step 1:** `npm test` + typecheck + `npm run build` 全绿
- [ ] **Step 2: Commit**（工作目录：`console`）

```bash
git add src/views/ ../../docs/ux-audit/index.md
git commit -m "refactor(console): ux round index group fixes"
```

---

## 轮级收官

### Task F1: 全量复扫 + 构建部署 + 版本 bump + 文档收口

**Files:**
- Modify: `es-rebuild-spring-boot-starter/pom.xml`（version）、`console/DESIGN_SPEC.md`（批次记录）、`console/HANDOVER.md`（本轮交接）

- [ ] **Step 1: 部署本轮成果到真机**

Run: `npm run build`（console）→ `mvn -o clean install`（starter 目录）→ 按 HANDOVER 既定流程重启/刷新 7789 宿主实例。

- [ ] **Step 2: 全量复扫核对**

Run: `node .e2e/ux-audit.js`
Expected: ①②③ 组 P0/P1 清零（与 baseline.json 对比：core/search/index 三组的 errors 与 overflowX 条目消失）；其余组问题原样登记（不修）。把复扫 report 存为 `docs/ux-audit/post-round.json` 并 commit。

- [ ] **Step 3: 版本 bump**

`es-rebuild-spring-boot-starter/pom.xml` 的 `<version>1.28.13.RELEASE</version>` → `<version>1.29.0.RELEASE</version>`（功能轮 bump minor；先 `Select-String` 核实当前值，若已不等于 1.28.13 则在其上递增 patch/minor）。
Run: `mvn -o clean install` 确认构建绿。

- [ ] **Step 4: 文档收口**

DESIGN_SPEC.md「批次记录」表追加一行：

```markdown
| UX 轮 产品化与布局（轨道0/1 + core/search/index 组） | §9 检查单、ux-audit harness、框架 token/断点收编、查询工作台 W1-W4、三组轮转修复 | ✅ 已完成（2026-08-07 e2e 验收） |
```

HANDOVER.md 文末追加本轮交接节（内容：三轨总纲 spec/plan 路径、ux-audit 用法与产物位置、持久化键新增 `es_console_ihub_w` 等、④-⑫ 组轮续指引、版本 1.29.0.RELEASE）。

- [ ] **Step 5: 发布（执行前向用户确认）**

Run: `mvn clean deploy`（starter 目录）
Expected: BUILD SUCCESS，nexus 接收 1.29.0.RELEASE。

- [ ] **Step 6: Commit 收口**（工作目录：`es-rebuild-spring-boot-starter`；`../docs` = 仓根 docs）

```bash
git add pom.xml console/DESIGN_SPEC.md console/HANDOVER.md ../docs/ux-audit/post-round.json
git commit -m "chore: ux round release 1.29.0.RELEASE"
```

---

## Self-Review 记录（计划落盘时已核）

- **Spec 覆盖**：D1 三轨→A/B/C/D/E/F 任务系 ✓；D2 分组→A2 路由提取/C2/D3/E1 ✓；D3 断点→§9.3 + S2 ✓；D4 token→B1 ✓；D5 W3 前置→B3 ✓；D6 真机巡检→A2/A3 ✓；D7 范围纪律→④-⑫ 仅 F1 登记 ✓；D8 分级→C2 清单模板 ✓；D9 文档编排→A1 插入点/F1 收口 ✓。查询工作台 Task 1-19 全数有落位（映射表 + B3/C1/D1/D2）✓。
- **占位符扫描**：B2/C3/D3/E2 为「输入待定、动作确定」的流程任务，动作收敛于修复模式库 S1-S6——非占位符；其余任务均含完整代码/命令 ✓。
- **类型一致性**：ux-audit 输出文件名/目录（`.e2e/ux-audit/<group|all>/report.json`）在 A2/A3/C2/D3/E1/F1 一致；`--sp-1..6`/`--page-maxw` 命名在 §9/B1/S1 一致；断点标准值 1100/900 全计划一致 ✓。
