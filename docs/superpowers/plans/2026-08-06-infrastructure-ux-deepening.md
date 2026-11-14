# 基础设施板块深度产品化 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 按设计文档 `docs/superpowers/specs/2026-08-06-infrastructure-ux-deepening-design.md` 三波次重构连接中心与资源定位：W1 可读性、W2 工作流闭环、W3 能力扩展 + 表底座加固。

**Architecture:** 前端纯函数引擎（resourceNameView.ts）+ 两页 JSX 分区重构 + 后端新增 2 个只读端点（suggest / catalog-stats）+ 2 个快照保留调度器 + 1 个注释 DDL。所有契约变化仅限 W3 两个 GET；W1/W2 不动接口。

**Tech Stack:** React 19 + antd 6 + node:test（Node 24 原生跑 TS 测试）；Spring Boot 2.7 + MyBatis XML；MySQL；DDL 走 `scripts/sql/YYYYMMDD_*.sql`（本分支无 Flyway）。

**关键环境事实（执行前必读）：**
- 本 worktree 前端**没有 node_modules**：Task 0 先 `npm install`。
- 前端测试命令（在 `frontend/` 下）：`node --test tests/*.test.ts`（基线 368 通过）。
- 前端类型检查：`npx tsc -b`（package.json build 的第一步）。
- 后端编译/测试（在 `backend/` 下）：`mvn -o compile`、`mvn -o test -Dtest=xxx`（离线模式）。
- DB 只读核查：`python scripts/db_tool.py sql "..." --format json`（写操作默认回滚，提交需 `--execute`；本计划所有 DDL/DML 只生成脚本，不代执行）。
- 契约测试原理：`frontend/tests/connectionsPageContract.test.ts` 与 `resourceLocatorPageContract.test.ts` 读取页面源码做正则断言；改 JSX 结构必须同步改 token。
- PowerShell：不用 `&&`，用 `;` 分隔命令。

---

## Task 0: 基线验证

**Files:** 无改动

- [ ] **Step 1: 安装前端依赖**

```powershell
cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend
npm install
```

预期：无 ERR；`node_modules` 出现。

- [ ] **Step 2: 记录基线**

```powershell
cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend
node --test tests/*.test.ts 2>&1 | Select-String -Pattern "# pass|# fail"
npx tsc -b
cd ..\backend
mvn -o compile -q
```

预期：tests pass ≥ 368 / fail 0；tsc 无输出；mvn BUILD SUCCESS。若基线已红，先停下来报告，不要在红基线上开工。

---

# 波次 W1：可读性重构（纯前端，不动 API 契约）

## Task 1: 名称可读性引擎 `resourceNameView.ts`（TDD）

**Files:**
- Create: `frontend/src/pages/infrastructure/resourceNameView.ts`
- Test: `frontend/tests/resourceNameView.test.ts`

- [ ] **Step 1: 写失败测试**

创建 `frontend/tests/resourceNameView.test.ts`：

```ts
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  envBadges,
  middleTruncate,
  shardBadge,
  truncateAroundKeyword,
} from '../src/pages/infrastructure/resourceNameView.ts';

test('middleTruncate keeps short names intact', () => {
  assert.equal(middleTruncate('mysql_cdc_config', 28), 'mysql_cdc_config');
  assert.equal(middleTruncate('', 28), '');
});

test('middleTruncate preserves head and tail for long names', () => {
  const name = 'datasync_plus_client_binlog_position-mysql-soft-delete';
  const out = middleTruncate(name, 28);
  assert.equal(out.length, 28);
  assert.ok(out.startsWith('datasync_plus'));
  assert.ok(out.endsWith('soft-delete'));
  assert.ok(out.includes('…'));
});

test('truncateAroundKeyword keeps the keyword visible near the head', () => {
  const name = 'trade_query_order_detail_20260806_wide_table';
  const segs = truncateAroundKeyword(name, 'trade', 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.startsWith('trade'));
  assert.ok(text.endsWith('…'));
  assert.deepEqual(segs[0], { text: 'trade', matched: true });
});

test('truncateAroundKeyword centers a mid-name keyword with ellipses both sides', () => {
  const name = 'prefix_padding_before_binlog_position_and_long_tail_padding';
  const segs = truncateAroundKeyword(name, 'binlog', 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.startsWith('…'));
  assert.ok(text.endsWith('…'));
  assert.ok(text.includes('binlog'));
  assert.ok(segs.some((s) => s.matched && s.text === 'binlog'));
});

test('truncateAroundKeyword keeps the keyword visible near the tail', () => {
  const name = 'datasync_plus_client_binlog_position-mysql-soft-delete';
  const segs = truncateAroundKeyword(name, 'soft-delete', 28);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.startsWith('…'));
  assert.ok(text.endsWith('soft-delete'));
});

test('truncateAroundKeyword falls back to middle truncation without keyword', () => {
  const name = 'datasync_plus_client_binlog_position-mysql';
  const segs = truncateAroundKeyword(name, null, 24);
  const text = segs.map((s) => s.text).join('');
  assert.ok(text.includes('…'));
  assert.ok(segs.every((s) => !s.matched));
});

test('truncateAroundKeyword highlight is case-insensitive', () => {
  const segs = truncateAroundKeyword('MySQL_CDC_Config', 'mysql', 28);
  assert.deepEqual(segs[0], { text: 'MySQL', matched: true });
});

test('shardBadge maps sharding patterns to Chinese badges', () => {
  assert.deepEqual(shardBadge(['MONTH'], 12), { label: '按月 ×12', tone: 'warning' });
  assert.deepEqual(shardBadge(['DAY'], 30), { label: '按日 ×30', tone: 'warning' });
  assert.deepEqual(shardBadge(['NUMERIC_SLOT'], 16), { label: '哈希槽 ×16', tone: 'warning' });
  assert.deepEqual(shardBadge(['PHYSICAL_ONLY'], 4), { label: '×4 物理分片', tone: 'default' });
  assert.equal(shardBadge([], 1), null);
  assert.equal(shardBadge(null, null), null);
});

test('envBadges dedupes, lowercases and orders prod > uat > qa > dev', () => {
  assert.deepEqual(envBadges(['qa', 'QA', 'uat']), ['uat', 'qa']);
  assert.deepEqual(envBadges(['dev', 'prod']), ['prod', 'dev']);
  assert.deepEqual(envBadges([]), []);
});
```

- [ ] **Step 2: 验证失败**

```powershell
cd C:\Users\Administrator\.qoder\worktree\quotehub\pM4oNF\frontend
node --test tests/resourceNameView.test.ts
```

预期：FAIL，报 `Cannot find module '../src/pages/infrastructure/resourceNameView.ts'`。

- [ ] **Step 3: 实现引擎**

创建 `frontend/src/pages/infrastructure/resourceNameView.ts`：

```ts
/**
 * 名称可读性引擎：连接中心与资源定位共用的纯函数。
 * 数据依据（2026-08-06 实测）：52% 资源名超 24 字符、单前缀聚集 26%，
 * 尾部截断恰好隐藏差异部分，因此一律保头尾/保关键词。
 */

export interface NameSegment {
  text: string;
  matched: boolean;
}

export interface ShardBadgeInfo {
  label: string;
  tone: 'default' | 'warning';
}

const ELLIPSIS = '…';
const ENV_ORDER = ['prod', 'uat', 'qa', 'dev'];
const SHARD_LABELS: Record<string, string> = {
  DAY: '按日',
  MONTH: '按月',
  NUMERIC_SLOT: '哈希槽',
  PHYSICAL_ONLY: '物理分片',
};

/** 超长名称保头尾截中间；不超过 max 时原样返回。 */
export function middleTruncate(name: string, max = 28): string {
  if (!name) return '';
  if (name.length <= max) return name;
  const head = Math.ceil((max - 1) * 0.55);
  const tail = max - 1 - head;
  return `${name.slice(0, head)}${ELLIPSIS}${name.slice(name.length - tail)}`;
}

/** 按关键词（大小写不敏感）把文本切成 matched 分段，供高亮渲染。 */
export function splitKeywordSegments(name: string, keyword?: string | null): NameSegment[] {
  const needle = (keyword ?? '').trim().toLowerCase();
  if (!name) return [{ text: '', matched: false }];
  if (!needle) return [{ text: name, matched: false }];
  const lower = name.toLowerCase();
  const segments: NameSegment[] = [];
  let cursor = 0;
  for (;;) {
    const hit = lower.indexOf(needle, cursor);
    if (hit < 0) break;
    if (hit > cursor) segments.push({ text: name.slice(cursor, hit), matched: false });
    segments.push({ text: name.slice(hit, hit + needle.length), matched: true });
    cursor = hit + needle.length;
  }
  if (cursor < name.length) segments.push({ text: name.slice(cursor), matched: false });
  return segments.length ? segments : [{ text: name, matched: false }];
}

/**
 * 关键词感知截断：保证关键词始终可见——
 * 关键词靠近头部保头、靠近尾部保尾、居中则两侧省略号，随后再做高亮分段。
 */
export function truncateAroundKeyword(
  name: string,
  keyword?: string | null,
  max = 28,
): NameSegment[] {
  const kw = (keyword ?? '').trim();
  if (!name) return [{ text: '', matched: false }];
  if (name.length <= max) return splitKeywordSegments(name, kw);
  const idx = kw ? name.toLowerCase().indexOf(kw.toLowerCase()) : -1;
  if (idx < 0) return splitKeywordSegments(middleTruncate(name, max), kw);
  const room = max - 1;
  let start: number;
  if (idx <= room / 2) {
    start = 0;
  } else if (idx + kw.length >= name.length - room / 2) {
    start = name.length - room;
  } else {
    start = idx - Math.max(0, Math.floor((room - kw.length) / 2));
  }
  const end = Math.min(name.length, start + room);
  const display = (start > 0 ? ELLIPSIS : '') + name.slice(start, end) + (end < name.length ? ELLIPSIS : '');
  return splitKeywordSegments(display, kw);
}

/** 分片形态徽章：56% 的表有分片，形态是用户判断「几张物理表」的第一信号。 */
export function shardBadge(
  patterns: Array<string | null | undefined> | null | undefined,
  memberCount?: number | null,
): ShardBadgeInfo | null {
  const list = (patterns ?? []).filter((p): p is string => Boolean(p));
  const count = memberCount ?? 0;
  if (!list.length) return null;
  const pattern = list[0];
  if (pattern === 'PHYSICAL_ONLY') {
    return { label: `×${count} ${SHARD_LABELS.PHYSICAL_ONLY}`, tone: 'default' };
  }
  const base = SHARD_LABELS[pattern] ?? pattern;
  return { label: `${base} ×${count}`, tone: count > 1 ? 'warning' : 'default' };
}

/** 环境徽章：去重、小写化、按 prod > uat > qa > dev 排序，未知环境排最后。 */
export function envBadges(environments: Array<string | null | undefined>): string[] {
  const seen = new Set(
    (environments ?? []).filter((e): e is string => Boolean(e)).map((e) => e.toLowerCase()),
  );
  const known = ENV_ORDER.filter((e) => seen.has(e));
  const extra = [...seen].filter((e) => !ENV_ORDER.includes(e)).sort();
  return [...known, ...extra];
}
```

- [ ] **Step 4: 验证通过**

```powershell
node --test tests/resourceNameView.test.ts
```

预期：pass 9 / fail 0。

- [ ] **Step 5: 提交**

```powershell
git add frontend/src/pages/infrastructure/resourceNameView.ts frontend/tests/resourceNameView.test.ts
git commit -m "feat(infra): add shared resource name readability engine"
```

---

## Task 2: 资源定位空态引导页（LocatorHero 组件）

**Files:**
- Create: `frontend/src/pages/infrastructure/LocatorHero.tsx`
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`（追加样式）
- Test: `frontend/tests/resourceLocatorPageContract.test.ts`

设计依据：规格 §5.1——空态从"黄色警告 + 4 个 0 卡片"翻转为引导页。W1 用静态文案，W3 接实时数字。

- [ ] **Step 1: 写失败契约测试（追加到 resourceLocatorPageContract.test.ts）**

```ts
test('empty state is a guided hero with clickable examples instead of a warning', () => {
  assert.match(source, /LocatorHero/);
  assert.match(source, /infra-locator-hero/);
  assert.match(source, /搜索全部逻辑资源与物理成员/);
  assert.match(source, /EXAMPLE_KEYWORDS/);
  assert.match(source, /onExampleSelect/);
  // 空态不再先看到黄色警告横幅
  assert.doesNotMatch(source, /受限实时搜索还差一步/);
});
```

注意：现有测试 `offers live search as a guided banner...`（断言 `受限实时搜索还差一步` 与 `liveSearch.visible && records.length === 0`）与 `explains that the catalog only holds scanned sources...` 在本任务中删除——引导横幅职责被 Hero 取代；有筛选但无结果的场景由 Task 3 的空结果动作条接管。同任务内删除这两个旧测试。

- [ ] **Step 2: 验证失败**

```powershell
node --test tests/resourceLocatorPageContract.test.ts
```

预期：新测试 FAIL（`LocatorHero` 未匹配）。

- [ ] **Step 3: 实现 LocatorHero**

创建 `frontend/src/pages/infrastructure/LocatorHero.tsx`：

```tsx
import React from 'react';

export interface LocatorHeroProps {
  /** W3 接入 catalog-stats 后传入；W1 传 null 显示静态文案 */
  stats: { logicalCount: number; physicalCount: number } | null;
  typeCounts: Array<{ resourceType: string; label: string; count: number | null }>;
  onExampleSelect: (keyword: string) => void;
  onTypeBrowse: (resourceType: string) => void;
}

export const EXAMPLE_KEYWORDS = ['trade_qu', 'binlog_position', 'cdc_config'] as const;

const LocatorHero: React.FC<LocatorHeroProps> = ({ stats, typeCounts, onExampleSelect, onTypeBrowse }) => (
  <div className="infra-locator-hero">
    <h3 className="infra-locator-hero-title">
      {stats
        ? `搜索 ${stats.logicalCount.toLocaleString()} 个逻辑资源 · ${stats.physicalCount.toLocaleString()} 个物理成员`
        : '搜索全部逻辑资源与物理成员'}
    </h3>
    <p className="infra-locator-hero-subtitle">
      表 / Topic / 消费组 / 索引 / 集合 — 支持包含、精确、前缀三种匹配，输入即搜
    </p>
    <div className="infra-locator-hero-examples">
      <span className="infra-locator-hero-label">试试：</span>
      {EXAMPLE_KEYWORDS.map((kw) => (
        <button key={kw} type="button" className="infra-locator-hero-chip" onClick={() => onExampleSelect(kw)}>
          {kw}
        </button>
      ))}
    </div>
    <div className="infra-locator-hero-types">
      <span className="infra-locator-hero-label">按类型浏览：</span>
      {typeCounts.map((t) => (
        <button
          key={t.resourceType}
          type="button"
          className="infra-locator-hero-chip"
          onClick={() => onTypeBrowse(t.resourceType)}
        >
          {t.label}{t.count === null ? '' : ` ${t.count}`}
        </button>
      ))}
    </div>
  </div>
);

export default LocatorHero;
```

`infrastructure.css` 追加：

```css
.infra-locator-hero {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 48px 16px 32px;
  text-align: center;
}
.infra-locator-hero-title { margin: 0; color: var(--qh-text); font-size: 18px; font-weight: 600; }
.infra-locator-hero-subtitle { margin: 0; color: var(--qh-text-secondary, rgba(148, 163, 184, 0.8)); font-size: 13px; }
.infra-locator-hero-examples, .infra-locator-hero-types { display: flex; gap: 8px; flex-wrap: wrap; justify-content: center; align-items: center; }
.infra-locator-hero-label { color: var(--qh-text-secondary, rgba(148, 163, 184, 0.8)); font-size: 12px; }
.infra-locator-hero-chip {
  border: 1px solid var(--qh-border);
  background: var(--qh-muted-bg);
  color: var(--qh-text);
  border-radius: 6px;
  padding: 4px 12px;
  font-size: 12px;
  cursor: pointer;
}
.infra-locator-hero-chip:hover { border-color: var(--qh-primary); color: var(--qh-primary); }
```

- [ ] **Step 4: 接入 ResourceLocatorPage**

在 `ResourceLocatorPage.tsx` 中：

1. 顶部 import：`import LocatorHero, { EXAMPLE_KEYWORDS } from './LocatorHero';`（`EXAMPLE_KEYWORDS` 供契约测试断言页面 re-export 处使用时可省，页面直接用组件即可）。
2. 渲染条件：`records.length === 0 && !listError && !hasActiveFilters && !query.keyword`（无任何筛选/关键词的真空态）时，用 `<LocatorHero stats={null} typeCounts={heroTypeCounts} onExampleSelect={applyKeyword} onTypeBrowse={browseType} />` 替换现有「liveSearch 引导 Alert + 4 指标 overview band + 空表格」整块。`hasActiveFilters` 用现有 `activeResourceFilterChips(query).length > 0` 判断。
3. `browseType = (resourceType: string) => updateFilter('resourceTypes', [resourceType])`（沿用页面现有 `updateFilter`）。
4. `onExampleSelect = (kw: string) => { setKeywordInput(kw); applyKeyword(kw); }`（沿用现有状态函数名；若实际名不同以页面为准）。
5. `heroTypeCounts`：用 `resourceTypeOptions(options.resourceTypes)` 映射为 `{resourceType: value, label, count: null}`（W1 无计数）。
6. 删除空态下的 overview band 渲染（4 指标卡只在有结果时出现——由 Task 3 的摘要行取代，本任务先保证空态不显示）。

- [ ] **Step 5: 验证 + 提交**

```powershell
node --test tests/resourceLocatorPageContract.test.ts
npx tsc -b
git add frontend/src/pages/infrastructure/LocatorHero.tsx frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/src/pages/infrastructure/infrastructure.css frontend/tests/resourceLocatorPageContract.test.ts
git commit -m "feat(infra): replace locator empty state with guided hero"
```

预期：契约测试全绿；tsc 0 错误。

---

## Task 3: 资源定位结果区（摘要行 + 名称列引擎 + 移除分桶区）

**Files:**
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`
- Test: `frontend/tests/resourceLocatorPageContract.test.ts`

- [ ] **Step 1: 改写契约测试**

删除现有两个测试：`mixed results are bucketed into architecture-family overview cards` 与 `family bucket cards follow the page visual language`。新增：

```ts
test('results render a compact summary line instead of metric cards and bucket cards', () => {
  assert.match(source, /infra-resource-summary-line/);
  assert.match(source, /逻辑资源/);
  assert.match(source, /物理成员/);
  assert.match(source, /结构漂移/);
  // 分桶区与 4 指标卡移除
  assert.doesNotMatch(source, /infra-family-bucket/);
  assert.doesNotMatch(source, /bucketResourcesByFamily/);
});

test('resource name column uses keyword-aware truncation with env and shard badges', () => {
  assert.match(source, /truncateAroundKeyword\(/);
  assert.match(source, /envBadges\(/);
  assert.match(source, /shardBadge\(/);
  assert.match(source, /infra-resource-name-segment--matched/);
});

test('empty result with active filters offers next-step actions', () => {
  assert.match(source, /切换为前缀匹配/);
  assert.match(source, /清除全部筛选/);
  assert.match(source, /目录只收录已扫描来源的结果/);
});
```

样式断言同步：删除 `infra-family-bucket` 相关 styles 断言，新增 `assert.match(styles, /\.infra-resource-summary-line\s*{/)` 与 `assert.match(styles, /\.infra-resource-name-segment--matched\s*{/)`。

- [ ] **Step 2: 验证失败** → `node --test tests/resourceLocatorPageContract.test.ts` 新测试 FAIL。

- [ ] **Step 3: 实现**

`ResourceLocatorPage.tsx`：

1. 删除分桶区整块（`familyBuckets` useMemo、`bucketResourcesByFamily` import、`<details>` 族卡片 JSX）。
2. 表格上方新增摘要行（有结果时渲染）：

```tsx
{records.length > 0 && !listError ? (
  <div className="infra-resource-summary-line">
    <span>{total} 逻辑资源</span>
    <span>{physicalTotal} 物理成员</span>
    {familyChips.map((chip) => (
      <button key={chip.family} type="button" className="infra-resource-summary-chip"
        onClick={() => updateFilter('productTypes', chip.productTypes)}>
        {chip.label}
      </button>
    ))}
    <button type="button" className="infra-resource-summary-chip infra-resource-summary-chip--warn"
      onClick={() => updateFilter('structureStatuses', ['DRIFT'])}>
      ⚠ 结构漂移 {driftMetric.value}
    </button>
  </div>
) : null}
```

`total`/`physicalTotal` 用分页响应里的总数与记录聚合；`familyChips` 由现有族分类 helper 对 `records` 聚合（族名 + 命中数 + 该族 productTypes 列表）；`driftMetric` 沿用现有 `structureDriftPresentation`。
3. 资源名称列 render 改为：

```tsx
render: (value: string, record) => {
  const keyword = query.keyword ?? '';
  const segments = truncateAroundKeyword(displayValue(value), keyword, 32);
  const envs = envBadges(record.environments ?? []);
  const shard = shardBadge(record.shardPatterns ?? [], record.memberCount ?? 0);
  return (
    <div className="infra-resource-name-cell">
      <Tooltip title={displayValue(value)}>
        <Typography.Text strong>
          {segments.map((seg, i) => (
            <span key={i} className={seg.matched ? 'infra-resource-name-segment--matched' : undefined}>
              {seg.text}
            </span>
          ))}
        </Typography.Text>
      </Tooltip>
      <span className="infra-resource-name-badges">
        {envs.map((env) => <Tag key={env} className="infra-resource-env-tag">{env}</Tag>)}
        {shard ? <Tag color={shard.tone === 'warning' ? 'gold' : 'default'}>{shard.label}</Tag> : null}
      </span>
    </div>
  );
}
```

字段名（`record.environments` / `record.shardPatterns` / `record.memberCount`）以对端 `InfrastructureResourceGroupVO` 实际字段为准；若 VO 只有 locations 列表，则 `envs = envBadges(record.locations.map(l => l.environment))`，`memberCount = record.locations.length`。
4. 空结果动作条（有筛选/关键词但 0 结果、无错误时）：

```tsx
<div className="infra-resource-empty-actions">
  <span>目录只收录已扫描来源的结果；</span>
  {query.matchMode !== 'PREFIX' ? (
    <Button size="small" onClick={() => applyMatchMode('PREFIX')}>切换为前缀匹配</Button>
  ) : null}
  <Button size="small" onClick={clearAllFilters}>清除全部筛选</Button>
</div>
```

`clearAllFilters`：沿用页面现有「清除」chip 的清空逻辑（提取为函数复用）。
5. CSS 追加：`.infra-resource-summary-line`（flex 行、gap 8、字号 12、颜色 var(--qh-text-secondary)）、`.infra-resource-summary-chip`（同 hero-chip 风格）、`.infra-resource-name-segment--matched { color: var(--qh-primary); font-weight: 700; }`、`.infra-resource-env-tag`、`.infra-resource-empty-actions`。

- [ ] **Step 4: 验证 + 提交**

```powershell
node --test tests/resourceLocatorPageContract.test.ts tests/resourceLocatorView.test.ts
npx tsc -b
git add frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/src/pages/infrastructure/infrastructure.css frontend/tests/resourceLocatorPageContract.test.ts
git commit -m "feat(infra): locator result summary line and keyword-aware name column"
```

---

## Task 4: 资源定位抽屉合并（3 Tab + 标题区 + 查找连接主按钮）

**Files:**
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Test: `frontend/tests/resourceLocatorPageContract.test.ts`、`frontend/tests/resourceLocatorDrawer.test.ts`

- [ ] **Step 1: 改写契约测试**

现有测试 `structure drift opens the detail drawer on the structure tab` 断言 `type ResourceDetailTabKey = 'overview' | 'structure' | 'locations' | 'sources'`。改为 3 Tab：

```ts
test('resource detail drawer merges overview into locations with decision-ordered tabs', () => {
  assert.match(source, /type ResourceDetailTabKey = 'locations' \| 'structure' \| 'sources'/);
  assert.match(source, /title: '发现位置'/);
  assert.match(source, /title: '表结构'/);
  assert.match(source, /title: '扫描状态'/);
  assert.doesNotMatch(source, /定位概览/);
  assert.match(source, /openDetail\(record, 'structure'\)/);
});

test('resource detail header offers find-connection as the primary next step', () => {
  assert.match(source, /infra-resource-drawer-nextstep/);
  assert.match(source, /buildResourceToConnectionUrl\(/);
  assert.match(source, />\s*查找连接\s*<\/Button>/);
  assert.match(source, /type="primary"/);
});
```

`resource detail distinguishes physical members from discovery locations and sources` 保留（发现位置 tab 内仍区分物理成员/发现位置/配置来源）。

- [ ] **Step 2: 验证失败** → 新测试 FAIL（`定位概览` 仍存在）。

- [ ] **Step 3: 实现**

`ResourceLocatorPage.tsx`：

1. `ResourceDetailTabKey` 改为 `'locations' | 'structure' | 'sources'`；删除「定位概览」Tab，其内容（实例/库/namespace 摘要）并入「发现位置」Tab 顶部。
2. Tab 顺序：发现位置 → 表结构 → 扫描状态；`openDetail(record, 'structure')` 行为保留（结构漂移徽章直达）。
3. 抽屉标题区重构：资源名单行（`truncateAroundKeyword(detail.resource.logicalResourceName, null, 48)` + Tooltip 全名），副行放类型/环境/分片徽章（复用 Task 1 引擎），不再把长名塞进 Drawer title。
4. 抽屉头部右侧主按钮区：

```tsx
<div className="infra-resource-drawer-nextstep">
  <Button
    type="primary"
    icon={<DatabaseOutlined />}
    title="带当前资源的产品与环境上下文跳转连接中心"
    onClick={() => navigate(buildResourceToConnectionUrl(detail.resource))}
  >
    查找连接
  </Button>
</div>
```

`buildResourceToConnectionUrl` 已存在于 `crossModuleNav.ts`；若其签名不是直接收 resource 对象，按现有调用方式适配（参考现有「查找连接」按钮实现，`CONNECTION_CENTER_PATH` 裸跳转升级为带上下文 URL）。

- [ ] **Step 4: 验证 + 提交**

```powershell
node --test tests/resourceLocatorPageContract.test.ts tests/resourceLocatorDrawer.test.ts
npx tsc -b
git add frontend/src/pages/infrastructure/ResourceLocatorPage.tsx frontend/tests/resourceLocatorPageContract.test.ts frontend/tests/resourceLocatorDrawer.test.ts
git commit -m "feat(infra): merge locator drawer tabs and promote find-connection"
```

---

## Task 5: 连接中心首屏重构（健康带 + 族分段过滤 + 单行筛选）

**Files:**
- Create: `frontend/src/pages/infrastructure/ConnectionHealthBand.tsx`
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`
- Test: `frontend/tests/connectionsPageContract.test.ts`

- [ ] **Step 1: 改写契约测试**

在 `connectionsPageContract.test.ts` 中：删除/改写与 KPI 区和验证横幅相关的测试（至少包括 `workbench KPI never presents a credential write scope as a platform capability`、`connection page exposes all required workbench KPI modes and filter dimensions`、`connection workbench turns verification state into direct scoped actions`，以及任何断言 `connection-overview-item` / `WORKBENCH_KPIS` / `workbenchGuidance` 的用例——执行时先跑测试，凡因删除区块而失败的用例按本节规则改写；安全措辞 pinning 迁移到健康带测试）。新增：

```ts
test('connection page compresses status into a single health band', () => {
  assert.match(source, /ConnectionHealthBand/);
  assert.match(source, /infra-connection-health-band/);
  assert.match(source, /来源/);
  assert.match(source, /待验证/);
  assert.doesNotMatch(source, /connection-overview-item/);
  assert.doesNotMatch(source, /WORKBENCH_KPIS/);
  assert.doesNotMatch(source, /验证当前筛选/);
});

test('architecture family segmented filter replaces the flat family multi-select', () => {
  assert.match(source, /infra-connection-family-segmented/);
  assert.match(source, /<Segmented/);
  assert.match(source, /updateFilter\('architectureFamilies'/);
});

test('filters collapse into one row with overflow popover', () => {
  assert.match(source, /infra-connection-filter-row/);
  assert.match(source, /更多筛选/);
  assert.match(source, /<Popover/);
});
```

- [ ] **Step 2: 验证失败** → 新测试 FAIL。

- [ ] **Step 3: 实现 ConnectionHealthBand**

创建 `frontend/src/pages/infrastructure/ConnectionHealthBand.tsx`：

```tsx
import { Progress, Tag, Tooltip } from 'antd';
import React from 'react';

export interface ConnectionHealthBandProps {
  sourceOk: number;
  sourceTotal: number;
  snapshotLabel: string;
  verifiedCount: number;
  totalCount: number;
  pendingCount: number;
  pendingExpanded: boolean;
  onTogglePending: () => void;
  onRefresh: () => void;
  refreshDisabled: boolean;
  refreshHint: string;
}

const ConnectionHealthBand: React.FC<ConnectionHealthBandProps> = (props) => {
  const percent = props.totalCount > 0
    ? Math.round((props.verifiedCount / props.totalCount) * 100)
    : 0;
  return (
    <div className="infra-connection-health-band">
      <Tag color={props.sourceOk === props.sourceTotal ? 'success' : 'warning'}>
        来源 {props.sourceOk}/{props.sourceTotal}
      </Tag>
      <span className="infra-connection-health-snapshot">{props.snapshotLabel}</span>
      <Tooltip title={`已验证 ${props.verifiedCount}/${props.totalCount}`}>
        <span className="infra-connection-health-meter">
          验证 <Progress percent={percent} size="small" showInfo={false} /> {props.verifiedCount}/{props.totalCount}
        </span>
      </Tooltip>
      <button
        type="button"
        className="infra-connection-health-pending"
        aria-expanded={props.pendingExpanded}
        onClick={props.onTogglePending}
      >
        {props.pendingCount} 待验证 {props.pendingExpanded ? '▴' : '▾'}
      </button>
      <span style={{ flex: 1 }} />
      <button
        type="button"
        className="infra-connection-health-refresh"
        disabled={props.refreshDisabled}
        title={props.refreshHint}
        onClick={props.onRefresh}
      >
        ⟳ 刷新来源
      </button>
    </div>
  );
});

export default ConnectionHealthBand;
```

- [ ] **Step 4: 接入 ConnectionsPage**

1. 删除：WORKBENCH_KPIS 渲染区（`.connection-overview-item` 按钮组）、workbenchGuidance 验证横幅（含「验证当前页/验证当前筛选」——W2 在展开面板回归）、重复的 sourceHealth Alert（保留 `listLoadFailed` 与 `snapshotBanner`，它们有独立测试）。
2. 标题行下方渲染 `<ConnectionHealthBand ... />`，props 从现有数据派生：`sourceOk/sourceTotal` ← `sourceStatuses`；`verifiedCount/pendingCount` ← 原 KPI 的验证计数源；`onRefresh` ← 现有刷新 handler。
3. 「待验证」展开区（W1 只读统计，W2 补动作）：

```tsx
{pendingExpanded ? (
  <div className="infra-connection-verify-panel">
    <Progress percent={verifyPercent} />
    <span>已验证 {verifiedCount} / {totalCount}</span>
    {/* W2：验证当前筛选 / 验证当前页 / 查看失败 */}
  </div>
) : null}
```

4. 架构族过滤：现有「架构」多选 Select 改为带计数 Segmented：

```tsx
<Segmented
  className="infra-connection-family-segmented"
  value={familySegmentValue}
  onChange={(v) => updateFilter('architectureFamilies', v === 'ALL' ? undefined : [v as string])}
  options={familySegmentOptions}
/>
```

`familySegmentOptions`：`全部 (N)` + 各族 `族名 (count)`，count 由当前 records 聚合。
5. 筛选行：搜索框 + 环境/产品/状态 3 个 Select 平铺；访问模式/解析状态/连接状态/导出格式移入 `<Popover trigger="click"><Button>更多筛选 (4)</Button></Popover>`；activeChips 行保留。
6. CSS 追加 `.infra-connection-health-band` / `.infra-connection-health-meter` / `.infra-connection-health-pending` / `.infra-connection-filter-row`。

- [ ] **Step 5: 验证 + 提交**

```powershell
node --test tests/connectionsPageContract.test.ts tests/connectionsView.test.ts tests/connectionWorkbenchGuidance.test.ts
npx tsc -b
git add frontend/src/pages/infrastructure/ConnectionHealthBand.tsx frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/src/pages/infrastructure/infrastructure.css frontend/tests/connectionsPageContract.test.ts
git commit -m "feat(infra): compress connections first screen into health band plus segmented filters"
```

预期：全绿。`connectionWorkbenchGuidance.test.ts` 若因横幅删除失败，删除仅服务横幅的用例，保留纯函数用例（W2 验证面板复用该 helper）。

---

## Task 6: 连接中心抽屉与行内快捷动作

**Files:**
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`
- Test: `frontend/tests/connectionsPageContract.test.ts`

- [ ] **Step 1: 契约测试（追加）**

```ts
test('connection drawer merges duplicate status alerts into one actionable row', () => {
  assert.match(source, /infra-connection-drawer-status/);
  assert.equal(source.match(/立即验证/g)?.length ?? 0, 1);
});

test('connection drawer exposes a fixed next-step action bar', () => {
  assert.match(source, /infra-connection-drawer-nextstep/);
  assert.match(source, /验证此连接/);
  assert.match(source, /查看资源/);
  assert.match(source, /导出此项/);
});

test('connection empty result offers cross-page next steps', () => {
  assert.match(source, /清除全部筛选/);
  assert.match(source, /去资源定位搜索/);
});
```

- [ ] **Step 2: 验证失败** → FAIL。

- [ ] **Step 3: 实现**

`ConnectionsPage.tsx`：

1. 抽屉宽度收敛为 `min(720px, 100vw)`。
2. 状态行合并：重复的「尚未验证」alert 合并为单条 `.infra-connection-drawer-status`：`{statusText} <Button size="small">立即验证</Button>`（动作沿用现有单连接验证 handler）。
3. 抽屉底部固定动作区：

```tsx
<div className="infra-connection-drawer-nextstep">
  <Button size="small" onClick={() => verifyOne(record)}>验证此连接</Button>
  <Button size="small" onClick={() => navigate(buildConnectionToResourceUrl({ connection: record }))}>查看资源</Button>
  <Button size="small" onClick={() => exportOne(record)}>导出此项</Button>
  {/* W2：Redis Key 探活 */}
</div>
```

`buildConnectionToResourceUrl` 复用页面现有调用形态；`verifyOne`/`exportOne` 复用现有行级 handler。
4. 行内复制地址：连接列副行 host:port 旁加 hover 复制钮，复用 `copySafeIdentifier(...)`。
5. 空结果态（有筛选但 0 行且无错误）：

```tsx
<Empty description="没有匹配当前筛选的连接">
  <Button onClick={clearAllFilters}>清除全部筛选</Button>
  {query.keyword ? (
    <Button type="primary" onClick={() => navigate(`${RESOURCE_LOCATOR_PATH}?keyword=${encodeURIComponent(query.keyword)}`)}>
      去资源定位搜索“{query.keyword}”
    </Button>
  ) : null}
</Empty>
```

`RESOURCE_LOCATOR_PATH` 从 `crossModuleNav.ts` import。
6. CSS：`.infra-connection-drawer-status`、`.infra-connection-drawer-nextstep`。

- [ ] **Step 4: 验证 + 提交**

```powershell
node --test tests/connectionsPageContract.test.ts tests/crossModuleNav.test.ts
npx tsc -b
git add frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/src/pages/infrastructure/infrastructure.css frontend/tests/connectionsPageContract.test.ts
git commit -m "feat(infra): connection drawer next-step bar and empty-state next steps"
```

---

## Task 7: antd 废弃警告与 WS 断开提示（W1 收尾）

**Files:**
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`、`frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Modify: `frontend/src/layout/AdminLayout.tsx`、`frontend/src/utils/userEventSocket.ts`
- Modify: `frontend/src/styles/global.css`
- Test: 两个契约文件 + `frontend/tests/userEventSocket.test.ts`

- [ ] **Step 1: 契约测试（两个契约文件各追加）**

```ts
test('pages use current antd destroy API', () => {
  assert.doesNotMatch(source, /destroyOnClose/);
  assert.match(source, /destroyOnHidden/);
});
```

`userEventSocket.test.ts` 追加：`assert.match(socketSource, /onStatusChange/)`。

- [ ] **Step 2: 实现**

1. 两页 Drawer/Modal 的 `destroyOnClose` 全部替换为 `destroyOnHidden`。
2. `userEventSocket.ts`：导出 `onStatusChange(listener: (connected: boolean) => void): () => void` 订阅器，在连接建立/断开时通知。
3. `AdminLayout.tsx`：订阅并在顶栏下方渲染细条：

```tsx
{wsDown ? (
  <div className="ws-offline-banner" role="status">
    实时推送已断开，正在自动重连；操作不受影响。
  </div>
) : null}
```

4. `global.css`：`.ws-offline-banner`（28px 高、warning 色系、用 var(--qh-*) 变量）。

- [ ] **Step 3: 全量回归 + 提交**

```powershell
node --test tests/*.test.ts
npx tsc -b
npm run build
git add -A frontend
git commit -m "feat(infra): adopt antd destroyOnHidden and websocket offline banner"
```

预期：全测试绿、tsc 0、build 成功。**W1 完成。**

---

# 波次 W2：工作流闭环（复用已就绪端点，不动契约）

## Task 8: 验证面板动作（展开面板 + 完成后查看失败 + 行内诊断）

**Files:**
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/src/pages/infrastructure/infrastructure.css`
- Test: `frontend/tests/connectionsPageContract.test.ts`

- [ ] **Step 1: 契约测试（追加）**

```ts
test('verification panel offers scoped actions and post-run failure filter', () => {
  assert.match(source, /infra-connection-verify-panel/);
  assert.match(source, /验证当前筛选/);
  assert.match(source, /验证当前页/);
  assert.match(source, /查看失败/);
});

test('failed verification rows expose inline diagnostics without drawer navigation', () => {
  assert.match(source, /infra-connection-row-diagnosis/);
  assert.match(source, /expandable/);
});
```

- [ ] **Step 2: 实现**

1. Task 5 的只读展开区升级为完整面板：复用被删横幅里的两个验证动作 handler（`connectionWorkbenchGuidance.ts` 的 scope 计算逻辑保留，入口换到面板）：

```tsx
<div className="infra-connection-verify-panel">
  <Progress percent={verifyPercent} />
  <span>已验证 {verifiedCount} / {totalCount}</span>
  <Button size="small" onClick={verifyCurrentFilter}>验证当前筛选</Button>
  <Button size="small" onClick={verifyCurrentPage}>验证当前页</Button>
  {lastRunFailedCount > 0 ? (
    <Button size="small" danger onClick={() => updateFilter('connectivityStatuses', ['FAILED'])}>
      查看失败 ({lastRunFailedCount})
    </Button>
  ) : null}
</div>
```

`lastRunFailedCount` 由验证任务完成事件（现有 WS 进度通道）记录。
2. 表格 `expandable`：验证失败的行可展开，展开区渲染 `.infra-connection-row-diagnosis`（来源类型 + 最近错误摘要 + 「打开来源诊断」进抽屉对应 Tab）。
3. CSS：`.infra-connection-verify-panel`（面板、border、padding 12）、`.infra-connection-row-diagnosis`。

- [ ] **Step 3: 验证 + 提交**

```powershell
node --test tests/connectionsPageContract.test.ts tests/connectionWorkbenchGuidance.test.ts tests/connectionProgress.test.ts
npx tsc -b
git add frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/src/pages/infrastructure/infrastructure.css frontend/tests/connectionsPageContract.test.ts
git commit -m "feat(infra): verification panel with scoped actions and inline diagnosis"
```

---

## Task 9: Redis Key 探活抽屉入口

**Files:**
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/src/api/infrastructure.ts`
- Test: `frontend/tests/connectionsPageContract.test.ts`

后端端点已就绪：`POST /api/infrastructure/connections/{connectionId}/redis-key/probe`。

- [ ] **Step 1: 契约测试（追加）**

```ts
test('redis key probe entry is gated by product, environment and config permission', () => {
  assert.match(source, /redis-key\/probe/);
  assert.match(source, /Key 探活/);
  assert.match(source, /infra:connection:config/);
  // prod 连接永不显示探活入口（红线 #1/#7）
  assert.match(source, /environment\s*!==\s*'prod'/);
});
```

- [ ] **Step 2: 实现**

1. `frontend/src/api/infrastructure.ts` 追加：

```ts
export interface RedisKeyProbeResult {
  reachable: boolean;
  matchedKeys: number;
  elapsedMs: number;
  message?: string;
}

export async function probeRedisKey(connectionId: string, keyPattern: string): Promise<RedisKeyProbeResult> {
  const { data } = await request.post<Result<RedisKeyProbeResult>>(
    `/api/infrastructure/connections/${encodeURIComponent(connectionId)}/redis-key/probe`,
    { keyPattern },
  );
  return data.data;
}
```

（`request` / `Result` 以该文件现有 import 为准。）
2. 抽屉下一步区追加（仅当 `record.productType` 为 Redis 族 且 `record.environment !== 'prod'` 且当前用户持 `infra:connection:config`，用 `PermissionButton`）：

```tsx
{isRedisFamily(record.productType) && record.environment !== 'prod' ? (
  <PermissionButton perms="infra:connection:config" size="small" onClick={() => setProbeOpen(true)}>
    Key 探活
  </PermissionButton>
) : null}
```

3. 探活 Modal：输入 keyPattern（默认 `*` 改为必填具体前缀，placeholder 引导输入业务前缀）→ 调 `probeRedisKey` → 结果展示「连通性 / 命中 Key 数 / 耗时」，不展示任何 Key 内容。

- [ ] **Step 3: 验证 + 提交**

```powershell
node --test tests/connectionsPageContract.test.ts tests/infrastructureApiContract.test.ts
npx tsc -b
git add frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/src/api/infrastructure.ts frontend/tests/connectionsPageContract.test.ts
git commit -m "feat(infra): expose redis key probe in connection drawer"
```

---

## Task 10: 跨页跳转强化（来源条 + 可返回）

**Files:**
- Modify: `frontend/src/pages/infrastructure/ConnectionsPage.tsx`
- Modify: `frontend/src/pages/infrastructure/crossModuleNav.ts`
- Test: `frontend/tests/crossModuleNav.test.ts`、`frontend/tests/connectionsPageContract.test.ts`

- [ ] **Step 1: 失败测试（crossModuleNav.test.ts 追加）**

```ts
test('resource-to-connection url carries a return target', () => {
  const url = buildResourceToConnectionUrl({
    productType: 'MYSQL', environments: ['qa'], keyword: 'trade_qu',
    from: { path: '/infrastructure/resource-locator', label: 'trade_qu 资源详情' },
  } as any);
  assert.match(url, /from=/);
  const parsed = parseConnectionUrlQuery(new URL(url, 'http://x').search);
  assert.equal((parsed as any).from?.path, '/infrastructure/resource-locator');
});
```

- [ ] **Step 2: 实现**

1. `crossModuleNav.ts`：`InfrastructureConnectionQuery` 增加可选 `from?: { path: string; label: string }`；`buildConnectionUrlQuery` / `parseConnectionUrlQuery` 序列化/解析它（`from=encodeURIComponent(JSON.stringify(...))`）；`buildResourceToConnectionUrl` 接受并透传。
2. `ConnectionsPage.tsx`：解析到 `from` 时在健康带下方渲染来源条：

```tsx
{fromTarget ? (
  <Alert type="info" showIcon className="infra-connection-from-banner"
    message={`来自资源：${fromTarget.label}`}
    action={<Button size="small" onClick={() => navigate(fromTarget.path)}>返回资源</Button>}
  />
) : null}
```

3. 契约测试追加：`assert.match(source, /来自资源/)`、`assert.match(source, /返回资源/)`。

- [ ] **Step 3: 验证 + 提交**

```powershell
node --test tests/crossModuleNav.test.ts tests/connectionsPageContract.test.ts
npx tsc -b
git add frontend/src/pages/infrastructure/crossModuleNav.ts frontend/src/pages/infrastructure/ConnectionsPage.tsx frontend/tests/crossModuleNav.test.ts frontend/tests/connectionsPageContract.test.ts
git commit -m "feat(infra): cross-page navigation carries return context"
```

**W2 完成。** 浏览器过一遍：验证面板跑一轮 → 查看失败 → 行内诊断；资源详情 → 查找连接 → 来源条 → 返回资源。

---

# 波次 W3：能力扩展 + 表底座加固

## Task 11: suggest 端点（后端 TDD）

**Files:**
- Create: `backend/src/main/java/com/quotehub/admin/vo/InfrastructureResourceSuggestVO.java`
- Modify: `backend/src/main/resources/mapper/InfrastructureResourceCatalogMapper.xml`
- Modify: 对应 Mapper 接口 `InfrastructureResourceCatalogMapper.java`
- Modify: `InfrastructureResourceLocatorService.java` + 实现类
- Modify: `backend/src/main/java/com/quotehub/admin/controller/InfrastructureResourceLocatorController.java`
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/`（新增 `InfrastructureResourceSuggestServiceTest.java`）

- [ ] **Step 1: VO**

```java
package com.quotehub.admin.vo;

public class InfrastructureResourceSuggestVO {
    private String resourceName;
    private String resourceType;
    private long memberCount;

    public String getResourceName() { return resourceName; }
    public void setResourceName(String resourceName) { this.resourceName = resourceName; }
    public String getResourceType() { return resourceType; }
    public void setResourceType(String resourceType) { this.resourceType = resourceType; }
    public long getMemberCount() { return memberCount; }
    public void setMemberCount(long memberCount) { this.memberCount = memberCount; }
}
```

- [ ] **Step 2: Mapper XML 重构 + 新查询**

在 `InfrastructureResourceCatalogMapper.xml`：把 `SearchWhere` 中「catalog_origin + active + 环境/产品/类型范围」部分抽取为 `<sql id="ScopeWhere">`，`SearchWhere` 改为 `<include refid="ScopeWhere"/>` + 原有keyword部分（行为不变，现有测试必须保持全绿）。随后新增：

```xml
<select id="suggestByPrefix" resultType="com.quotehub.admin.vo.InfrastructureResourceSuggestVO">
    select logical_resource_name as resourceName,
           min(resource_type) as resourceType,
           count(1) as memberCount
    from infra_resource_catalog
    <include refid="ScopeWhere"/>
      and logical_resource_name like concat(#{keyword}, '%') escape '\\'
    group by logical_resource_name
    order by memberCount desc, resourceName asc
    limit #{limit}
</select>

<select id="suggestByContains" resultType="com.quotehub.admin.vo.InfrastructureResourceSuggestVO">
    select logical_resource_name as resourceName,
           min(resource_type) as resourceType,
           count(1) as memberCount
    from infra_resource_catalog
    <include refid="ScopeWhere"/>
      and logical_resource_name like concat('%', #{keyword}, '%') escape '\\'
      and logical_resource_name not like concat(#{keyword}, '%') escape '\\'
    group by logical_resource_name
    order by memberCount desc, resourceName asc
    limit #{limit}
</select>
```

Mapper 接口加：`List<InfrastructureResourceSuggestVO> suggestByPrefix(@Param("origin") String origin, @Param("keyword") String keyword, @Param("limit") int limit);`（contains 同理；若 ScopeWhere 需要额外界限参数，与现有 search 传参形态保持一致）。

- [ ] **Step 3: 失败的服务测试**

`InfrastructureResourceSuggestServiceTest`：mock mapper，断言——空前缀返回空列表；前缀结果满 limit 时不触发 contains 查询；前缀不足时 contains 补足且 LIKE 通配符（`%`、`_`、`\`）被转义；limit 被钳制到 1..20。

- [ ] **Step 4: Service + Controller**

Service 接口加 `List<InfrastructureResourceSuggestVO> suggest(String keyword, int limit, InfrastructureAccessScope scope);`，实现按 Step 3 断言的逻辑。Controller 加：

```java
@GetMapping("/suggest")
@PreAuthorize("hasAuthority('infra:resource-locator:view')")
@AuditLog(module = "基础设施", action = "资源搜索建议")
public ResponseEntity<Result<List<InfrastructureResourceSuggestVO>>> suggest(
        @RequestParam String keyword,
        @RequestParam(defaultValue = "8") int limit,
        HttpServletRequest request) {
    InfrastructureRequestFieldGuard.requireOnly(request, "keyword", "limit");
    return noStore(Result.ok(service.suggest(keyword, limit, accessScope())));
}
```

路径说明（对规格 §8.1 的刻意偏离）：规格写作 `/api/infrastructure/resources/suggest`，实现统一挂在现有 `/api/infrastructure/resource-locator` Controller 下（复用权限常量、FieldGuard、accessScope，不新增 Controller）。最终路径：`/api/infrastructure/resource-locator/suggest` 与 `/api/infrastructure/resource-locator/catalog-stats`。

- [ ] **Step 5: 验证 + 提交**

```powershell
cd backend
mvn -o test -Dtest=InfrastructureResourceSuggestServiceTest
mvn -o test -Dtest='*InfrastructureResource*'
git add backend
git commit -m "feat(infra): add resource name suggest endpoint"
```

---

## Task 12: catalog-stats 端点（后端 TDD）

**Files:** 同 Task 11 的链路，VO 新建：

```java
package com.quotehub.admin.vo;

import java.util.List;

public class InfrastructureCatalogStatsVO {
    public static class TypeCount {
        private String resourceType;
        private long logicalCount;
        public String getResourceType() { return resourceType; }
        public void setResourceType(String resourceType) { this.resourceType = resourceType; }
        public long getLogicalCount() { return logicalCount; }
        public void setLogicalCount(long logicalCount) { this.logicalCount = logicalCount; }
    }

    private long logicalCount;
    private long physicalCount;
    private List<TypeCount> typeCounts;

    public long getLogicalCount() { return logicalCount; }
    public void setLogicalCount(long logicalCount) { this.logicalCount = logicalCount; }
    public long getPhysicalCount() { return physicalCount; }
    public void setPhysicalCount(long physicalCount) { this.physicalCount = physicalCount; }
    public List<TypeCount> getTypeCounts() { return typeCounts; }
    public void setTypeCounts(List<TypeCount> typeCounts) { this.typeCounts = typeCounts; }
}
```

- [ ] **Step 1: Mapper XML（复用 ScopeWhere）**

```xml
<select id="catalogTotals" resultType="com.quotehub.admin.vo.InfrastructureCatalogStatsVO">
    select count(distinct logical_identity) as logicalCount,
           count(1) as physicalCount
    from infra_resource_catalog
    <include refid="ScopeWhere"/>
</select>

<select id="catalogTypeCounts" resultType="com.quotehub.admin.vo.InfrastructureCatalogStatsVO$TypeCount">
    select resource_type as resourceType,
           count(distinct logical_identity) as logicalCount
    from infra_resource_catalog
    <include refid="ScopeWhere"/>
    group by resource_type
    order by logicalCount desc
</select>
```

- [ ] **Step 2: 失败测试 → 实现**

Service：`InfrastructureCatalogStatsVO catalogStats(InfrastructureAccessScope scope)` 组合两个查询；Controller：

```java
@GetMapping("/catalog-stats")
@PreAuthorize("hasAuthority('infra:resource-locator:view')")
@AuditLog(module = "基础设施", action = "查询目录统计")
public ResponseEntity<Result<InfrastructureCatalogStatsVO>> catalogStats(HttpServletRequest request) {
    InfrastructureRequestFieldGuard.requireOnly(request);
    return noStore(Result.ok(service.catalogStats(accessScope())));
}
```

- [ ] **Step 3: 验证 + 提交**

```powershell
cd backend
mvn -o test -Dtest='*InfrastructureResource*'
git add backend
git commit -m "feat(infra): add catalog stats endpoint"
```

- [ ] **Step 4: 真实库 EXPLAIN 验证（只读）**

```powershell
python scripts/db_tool.py sql "EXPLAIN SELECT logical_resource_name, MIN(resource_type), COUNT(1) FROM infra_resource_catalog WHERE catalog_origin='scanned' AND active=1 AND logical_resource_name LIKE 'trade_qu%%' GROUP BY logical_resource_name ORDER BY 3 DESC LIMIT 8" --format json
```

预期：key 命中 `idx_infra_resource_logical_name`。若 catalog_origin 实际值不同，先 `SELECT DISTINCT catalog_origin FROM infra_resource_catalog` 确认再跑。把执行截图/输出贴入提交说明或任务记录。

---

## Task 13: 前端 AutoComplete + Hero 实时数字

**Files:**
- Modify: `frontend/src/api/infrastructure.ts`
- Modify: `frontend/src/pages/infrastructure/ResourceLocatorPage.tsx`
- Modify: `frontend/src/pages/infrastructure/LocatorHero.tsx`
- Test: `frontend/tests/infrastructureApiContract.test.ts`、`frontend/tests/resourceLocatorPageContract.test.ts`

- [ ] **Step 1: API 封装**

```ts
export interface ResourceSuggestItem { resourceName: string; resourceType: string; memberCount: number; }
export interface CatalogStats {
  logicalCount: number;
  physicalCount: number;
  typeCounts: Array<{ resourceType: string; logicalCount: number }>;
}

export async function suggestResources(keyword: string, limit = 8): Promise<ResourceSuggestItem[]> {
  const { data } = await request.get<Result<ResourceSuggestItem[]>>('/api/infrastructure/resource-locator/suggest',
    { params: { keyword, limit } });
  return data.data ?? [];
}

export async function getCatalogStats(): Promise<CatalogStats> {
  const { data } = await request.get<Result<CatalogStats>>('/api/infrastructure/resource-locator/catalog-stats');
  return data.data;
}
```

- [ ] **Step 2: 失败契约测试**

```ts
test('search box offers backend suggestions with graceful degradation', () => {
  assert.match(source, /suggestResources/);
  assert.match(source, /AutoComplete/);
  assert.match(source, /catch/); // 建议失败时回退普通输入框，不阻塞搜索
});

test('hero shows live catalog totals when stats load succeeds', () => {
  assert.match(source, /getCatalogStats/);
  assert.match(source, /catalogStats/);
});
```

- [ ] **Step 3: 实现**

1. 搜索框换 `AutoComplete`：输入 300ms 防抖调 `suggestResources`，options 渲染 `resourceName` + 类型 Tag + `×N`；失败 catch 后置空 options（普通输入框体验不变）。
2. 页面挂载时 `getCatalogStats().then(setCatalogStats).catch(() => setCatalogStats(null))`；Hero 的 `stats` / `typeCounts` 接上实时数据。

- [ ] **Step 4: 验证 + 提交**

```powershell
node --test tests/infrastructureApiContract.test.ts tests/resourceLocatorPageContract.test.ts
npx tsc -b
git add frontend
git commit -m "feat(infra): search suggestions and live catalog totals"
```

---

## Task 14: 快照保留策略（表底座加固）

**Files:**
- Modify: `backend/src/main/java/com/quotehub/admin/config/InfrastructureProperties.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSnapshotRetentionService.java`
- Create: `backend/src/main/java/com/quotehub/admin/service/infrastructure/InfrastructureSnapshotRetentionScheduler.java`
- Modify: 快照相关 Mapper 接口 + XML（`infra_connection_snapshot_record`、`infra_resource_structure_snapshot` 所属 mapper，执行时 grep 表名定位）
- Test: `backend/src/test/java/com/quotehub/admin/service/infrastructure/InfrastructureSnapshotRetentionServiceTest.java`

- [ ] **Step 1: 配置（InfrastructureProperties 追加内部类）**

```java
@Data
public static class Snapshots {
    private int keepLatestSnapshots = 50;
    private int keepStructureVersions = 2;
    private int cleanupBatchSize = 500;

    public void validate() {
        if (keepLatestSnapshots < 1 || keepLatestSnapshots > 1000) {
            throw new IllegalArgumentException(
                    "Infrastructure snapshot retention count must be between 1 and 1000");
        }
        if (keepStructureVersions < 1 || keepStructureVersions > 10) {
            throw new IllegalArgumentException(
                    "Infrastructure structure version retention must be between 1 and 10");
        }
        if (cleanupBatchSize < 1 || cleanupBatchSize > 5000) {
            throw new IllegalArgumentException(
                    "Infrastructure snapshot cleanup batch size must be between 1 and 5000");
        }
    }
}
```

挂到根类：`private Snapshots snapshots = new Snapshots();` 并在现有总装校验处调用 `snapshots.validate()`。

- [ ] **Step 2: 失败的 Service 测试**

断言：只删超出 keepLatest 的快照记录；每个 resource_key 只保留最新 keepStructureVersions 个 schema_version；分批大小受配置约束；mapper 抛错时 warn 且不中断后续批次。

- [ ] **Step 3: Mapper 删除查询**

连接快照记录 mapper：

```xml
<select id="selectExpiredSnapshotIds" resultType="long">
    select s.id from infra_connection_snapshot s
    order by s.published_at desc
    limit 100000 offset #{keepLatest}
</select>
<delete id="deleteRecordsBySnapshotIds">
    delete from infra_connection_snapshot_record
    where snapshot_id in
    <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
</delete>
```

结构快照 mapper：

```xml
<select id="selectObsoleteStructureIds" resultType="long">
    select id from (
        select id,
               row_number() over (partition by catalog_origin, resource_key order by schema_version desc) as rn
        from infra_resource_structure_snapshot
    ) ranked
    where rn > #{keepVersions}
    limit #{batchSize}
</select>
<delete id="deleteStructureByIds">
    delete from infra_resource_structure_snapshot where id in
    <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
</delete>
```

（MySQL 8 支持窗口函数；若目标库为 5.7，改用 NOT EXISTS 自关联写法，执行时先 `SELECT VERSION()` 确认。）

- [ ] **Step 4: Service + Scheduler**

Service 循环分批：查出 obsolete ids（每批 ≤ cleanupBatchSize）→ 删除 → 记录删除总数 → 直到清空；每步 try/catch warn 续跑。Scheduler 模式照抄 `InfrastructureVerificationAuditRetentionScheduler`：

```java
@Scheduled(cron = "0 40 3 * * ?", zone = "Asia/Shanghai")
public void cleanupSnapshots() {
    try {
        retentionService.cleanup(clock.instant());
    } catch (RuntimeException ignored) {
        log.warn("Infrastructure snapshot retention cleanup failed");
    }
}
```

- [ ] **Step 5: 验证 + 提交**

```powershell
cd backend
mvn -o test -Dtest=InfrastructureSnapshotRetentionServiceTest
mvn -o compile -q
git add backend
git commit -m "feat(infra): snapshot retention policies for record and structure tables"
```

**不在本任务真删生产数据**：首次清理由用户在窗口期手工触发或等待调度，预演用 `db_tool.py sql "SELECT COUNT(*) ..."`（不带 --execute）核对待删行数。

---

## Task 15: 字段注释 DDL（表底座文档化）

**Files:**
- Create: `scripts/gen_infra_column_comments.py`
- Create: `scripts/sql/20260807_infra_column_comments.sql`（生成物）

关键约束：MySQL `MODIFY COLUMN` 省略 DEFAULT/EXTRA 会**重置**它们，因此生成器必须从 information_schema 重建完整列定义（`COLUMN_TYPE` + 可空 + 默认值 + extra），只追加 COMMENT。

- [ ] **Step 1: 写生成器（完整代码）**

创建 `scripts/gen_infra_column_comments.py`：

```python
"""一次性生成器：为 7 张基础设施表生成列注释 DDL。

只读 information_schema，不执行任何写操作。连接复用 db_tool 的 .env 加载。
生成 scripts/sql/20260807_infra_column_comments.sql，人工审阅后择窗口执行。
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from db_tool import connect  # noqa: E402  复用 db_tool 的 .env 加载与连接

TABLES = [
    "infra_resource_catalog",
    "infra_connection_snapshot",
    "infra_connection_snapshot_record",
    "infra_resource_structure_snapshot",
    "infra_resource_scan_state",
    "infra_connection_source_state",
    "infra_connection_permission_proof",
]

GLOSSARY = {
    "id": "自增主键",
    "catalog_origin": "目录来源标识（如 scanned）",
    "resource_key": "资源唯一键（哈希，不暴露真实坐标）",
    "source_key": "来源唯一键（哈希）",
    "provider_type": "提供商类型",
    "environment": "环境（dev/qa/uat/prod）",
    "product_type": "产品类型（MYSQL/REDIS/KAFKA 等）",
    "resource_type": "资源类型（TABLE/TOPIC 等）",
    "resource_name": "物理资源名",
    "logical_resource_name": "逻辑资源名（分片归组后）",
    "logical_identity": "逻辑身份键（跨环境同逻辑资源归组）",
    "logical_family_key": "逻辑族键（同族分片归组）",
    "parent_path": "父级路径（库/命名空间）",
    "registration_alias": "注册别名",
    "instance_id": "实例 ID",
    "instance_name": "实例名",
    "namespace_id": "命名空间 ID",
    "namespace_name": "命名空间名",
    "config_group": "配置分组",
    "data_id": "Nacos Data ID",
    "safe_attributes": "可安全展示属性（JSON）",
    "active": "是否在目录中生效（软删标记）",
    "consecutive_missing_count": "连续扫描缺失次数（驱逐依据）",
    "first_seen_at": "首次发现时间",
    "last_seen_at": "最近发现时间",
    "last_verified_at": "最近验证时间",
    "create_time": "创建时间",
    "update_time": "更新时间",
    "snapshot_version": "快照版本号",
    "published_at": "快照发布时间",
    "status": "快照状态",
    "snapshot_id": "所属快照 ID",
    "connection_id": "连接 ID（本地哈希，不暴露 prod 坐标）",
    "connection_source_key": "连接来源键（哈希）",
    "parse_status": "解析状态",
    "connectivity_status": "连通状态",
    "structure_fingerprint": "结构指纹（哈希）",
    "schema_version": "结构版本号（递增）",
    "ddl": "建表 DDL 文本",
    "columns_json": "字段结构（JSON）",
    "indexes_json": "索引结构（JSON）",
    "table_comment": "下游表注释",
    "materialized_view_text": "物化视图定义文本",
    "captured_at": "结构采集时间",
    "credential_domain": "凭据域",
    "proof_status": "权限证明状态",
    "evidence_codes": "证明证据码列表",
    "expires_at": "过期时间",
    "duration_millis": "扫描耗时（毫秒）",
    "resource_count": "扫描产出资源数",
}

STRING_TYPES = ("char", "varchar", "text", "enum", "set")


def column_definition(row):
    parts = [row["COLUMN_TYPE"]]
    parts.append("NOT NULL" if row["IS_NULLABLE"] == "NO" else "NULL")
    default = row["COLUMN_DEFAULT"]
    if default is not None:
        if str(default).upper().startswith("CURRENT_TIMESTAMP"):
            parts.append("DEFAULT CURRENT_TIMESTAMP")
        elif row["DATA_TYPE"] in STRING_TYPES:
            parts.append("DEFAULT '%s'" % str(default).replace("'", "''"))
        else:
            parts.append("DEFAULT %s" % default)
    extra = (row["EXTRA"] or "").replace("DEFAULT_GENERATED", "").strip()
    if extra:
        parts.append(extra)
    return " ".join(parts)


def main():
    out = Path(__file__).resolve().parents[1] / "scripts" / "sql" / "20260807_infra_column_comments.sql"
    lines = [
        "-- 基础设施表列注释（由 scripts/gen_infra_column_comments.py 生成）",
        "-- 仅元数据变更，可在线执行；执行前请人工审阅。",
        "",
    ]
    missing = []
    with connect() as conn, conn.cursor() as cur:
        for table in TABLES:
            cur.execute(
                "SELECT column_name, column_type, data_type, is_nullable, column_default, extra "
                "FROM information_schema.columns "
                "WHERE table_schema = DATABASE() AND table_name = %s "
                "ORDER BY ordinal_position",
                (table,),
            )
            lines.append("-- %s" % table)
            for row in cur.fetchall():
                name = row["COLUMN_NAME"] if isinstance(row, dict) else row[0]
                comment = GLOSSARY.get(name)
                if comment is None:
                    comment = ""
                    missing.append("%s.%s" % (table, name))
                lines.append(
                    "ALTER TABLE `%s` MODIFY COLUMN `%s` %s COMMENT '%s';"
                    % (table, name, column_definition(row), comment)
                )
            lines.append("")
    out.write_text("\n".join(lines), encoding="utf-8")
    print("written:", out)
    if missing:
        print("词表未覆盖的列（请人工补注释后执行）:")
        for item in missing:
            print(" -", item)


if __name__ == "__main__":
    main()
```

注意：pymysql 默认 cursor 返回元组；`connect()` 若未设置 `cursorclass=DictCursor`，把 `column_definition`/`main` 中的字典取值改为下标（`row[1]`=COLUMN_TYPE、`row[2]`=DATA_TYPE、`row[3]`=IS_NULLABLE、`row[4]`=COLUMN_DEFAULT、`row[5]`=EXTRA），执行时以 `db_tool.connect` 实际形态为准微调一次即可。

- [ ] **Step 2: 运行生成 + 审阅 + 提交脚本**

```powershell
python scripts/gen_infra_column_comments.py
# 打开 scripts/sql/20260807_infra_column_comments.sql 人工审阅：重点核对 DEFAULT/ON UPDATE 保留完整、词表未覆盖列已补注释
git add scripts/gen_infra_column_comments.py scripts/sql/20260807_infra_column_comments.sql
git commit -m "chore(infra): column comments ddl generator and migration"
```

DDL 不代执行，提示用户择窗口执行（`ALTER ... MODIFY COLUMN` 仅改注释，MySQL 8 走 INSTANT/INPLACE，锁表风险低）。

---

## Task 16: COLLECTION 前端适配 + 护栏测试统一（W3 收尾）

**Files:**
- Modify: `frontend/src/pages/infrastructure/resourceLocatorView.ts`（resourceTypeLabel / 族分类）
- Test: `frontend/tests/resourceLocatorView.test.ts`
- Modify: 后端护栏测试（执行时定位：grep `RedisClient|RedisTemplate|KEYS|SCAN` 白名单断言的测试类）

- [ ] **Step 1: 失败测试**

`resourceLocatorView.test.ts` 追加：

```ts
test('COLLECTION resource type renders a localized label and family', () => {
  assert.notEqual(resourceTypeLabel('COLLECTION'), 'COLLECTION');
  assert.equal(familyOf('MILVUS'), '向量'); // 以实际族分类函数名为准
});
```

- [ ] **Step 2: 实现**

1. `resourceTypeLabel` 补 `COLLECTION → 集合`；族分类确认 `MILVUS` 归入「向量」族；COLLECTION 资源的详情下钻复用 INDEX 的呈现模式（无表结构 Tab 时隐藏）。
2. 护栏测试统一：把散落在多个测试类中的 scanner 安全护栏断言（禁含危险命令、禁持客户端字段、公共方法白名单）合并为单一 `InfrastructureScannerGuardrailTest` 套件，行为不变。

- [ ] **Step 3: 验证 + 提交**

```powershell
node --test tests/resourceLocatorView.test.ts
npx tsc -b
cd ../backend
mvn -o test -Dtest='*Guardrail*'
git add frontend backend
git commit -m "feat(infra): collection type adaptation and unified guardrail tests"
```

---

---

## Task 17: 终验（全波次验收）

- [ ] **Step 1: 自动化全绿**

```powershell
cd frontend
node --test tests/*.test.ts
npx tsc -b
npm run build
cd ../backend
mvn -o test -q
```

预期：前端全绿 + tsc 0 + build 成功；后端 2265+ 新增全绿。

- [ ] **Step 2: 浏览器验收清单（对照规格 §10.2）**

1. 两页 `window.scrollY === 0`，表格内部滚动，菜单/顶栏不动。
2. 连接中心首屏：健康带 + 族过滤 + 筛选 ≤ 3 行，表格可见 ≥ 8 行。
3. 资源定位空态：Hero 引导可见，示例词点击即搜；有结果时摘要行出现。
4. 搜 mysql：长名中间截断、关键词高亮、环境/分片徽章可辨。
5. 验证面板：展开 → 验证当前筛选 → 「查看失败」→ 行内诊断。
6. 抽屉：无重复文案；连接抽屉下一步区（Redis 连接且非 prod 有 Key 探活）；资源抽屉「查找连接」→ 来源条 → 返回资源。
7. 控制台无 `destroyOnClose` 警告；拔掉 WS 出现降级细条。

- [ ] **Step 3: 收尾提交 + 更新交接文档**

把波次结果、剩余 P0/P1（分支回迁、COLLECTION 适配）写回 `.workbuddy/memory/2026-08-06.md` 或新日志文件。

