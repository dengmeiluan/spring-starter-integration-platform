// 组级批量视图纯函数层的行为锁（2026-11-21 波9 W-F2a）：整组导出（降级方案）
// + 组×环境矩阵的 md5 比对/汇总规则。规则一旦写错，表现是「整组看起来都一致」
// 或「导出的文件打不开/带错真相」——比没有这功能更危险，全部行为断言钉死。
// 接线层契约（复用池/宽度键/md5 纪律）在同波 configCenterGroupEnvMatrix /
// configCenterPublishStream 契约测试里锁。
import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildGroupExportPlan,
  canPrefixHeaderComment,
  countMatrixRowVerdicts,
  groupExportFileBody,
  groupExportMime,
  initMatrixRowCells,
  matrixRowVerdict,
  runConcurrencyPool,
  serializeDownloads,
} from '../src/features/config-center/groupExport.ts';

const sleep = (ms: number) => new Promise<void>((resolve) => { setTimeout(resolve, ms); });

/* ── runConcurrencyPool ───────────────────────────────────────────── */

test('并发池：游标取号并发峰值 ≤3 且全部完成（GROUP_DIFF_MAX_FILES 同款纪律）', async () => {
  let inflight = 0;
  let peak = 0;
  let processed = 0;
  await runConcurrencyPool(Array.from({ length: 10 }, (_, index) => index), async () => {
    inflight += 1;
    peak = Math.max(peak, inflight);
    await sleep(5);
    processed += 1;
    inflight -= 1;
  });
  assert.ok(peak <= 3, `并发峰值 ${peak} 超过 3——组级批量请求会打爆数据面`);
  assert.equal(processed, 10);
});

test('并发池：task reject 不连坐（失败隔离），其余任务照常完成', async () => {
  const done: number[] = [];
  await runConcurrencyPool([0, 1, 2, 3, 4], async (index) => {
    if (index === 1) {
      throw new Error('boom');
    }
    await sleep(2);
    done.push(index);
  });
  assert.deepEqual([...done].sort((left, right) => left - right), [0, 2, 3, 4]);
});

test('并发池：shouldStop 停止取新任务（epoch 取消的池侧半边）', async () => {
  let processed = 0;
  let stop = false;
  await runConcurrencyPool(Array.from({ length: 60 }, (_, index) => index), async () => {
    processed += 1;
    await sleep(1);
    if (processed >= 6) {
      stop = true;
    }
  }, { concurrency: 2, shouldStop: () => stop });
  assert.ok(processed < 60, `取消后仍处理了 ${processed} 个任务`);
});

test('并发池：空清单零开销完成', async () => {
  let called = 0;
  await runConcurrencyPool([], async () => { called += 1; });
  assert.equal(called, 0);
});

/* ── serializeDownloads ───────────────────────────────────────────── */

test('串行下载：按清单顺序逐个触发、返回触发数；空清单零触发不等待', async () => {
  const order: string[] = [];
  const count = await serializeDownloads(['a', 'b', 'c'], (item) => { order.push(item); }, 5);
  assert.equal(count, 3);
  assert.deepEqual(order, ['a', 'b', 'c']);
  assert.equal(await serializeDownloads([], () => { /* 空清单 */ }, 5), 0);
});

test('串行下载：间隔 >0 时相邻触发之间确有等待（浏览器合并下载的防线）', async () => {
  const stamps: number[] = [];
  await serializeDownloads(['x', 'y'], () => { stamps.push(Date.now()); }, 25);
  assert.ok(stamps.length === 2 && stamps[1] - stamps[0] >= 20, '两次触发间没有间隔');
});

/* ── buildGroupExportPlan ─────────────────────────────────────────── */

test('导出计划：按 dataId 字典序、超 30 截断并给真总数（GROUP_DIFF_MAX_FILES 纪律）', () => {
  const entries = Array.from({ length: 35 }, (_, index) => ({
    dataId: `f${String(index).padStart(2, '0')}.properties`,
    format: 'properties',
    sizeBytes: 10,
  })).reverse(); // 乱序传入，验证内部排序
  const plan = buildGroupExportPlan(entries);
  assert.equal(plan.items.length, 30);
  assert.equal(plan.totalFiles, 35);
  assert.equal(plan.truncated, true);
  assert.equal(plan.items[0].dataId, 'f00.properties');
  assert.equal(plan.estimatedBytes, 300);
});

test('导出计划：大小全未知 estimatedBytes=null（不编造 0），文件名复用既有清洗', () => {
  const plan = buildGroupExportPlan([
    { dataId: 'a/b:c.properties', format: 'properties', sizeBytes: null },
    { dataId: 'conf.json', format: 'json', sizeBytes: null },
  ]);
  assert.equal(plan.estimatedBytes, null);
  // 非法字符清洗由 contentDownloadFilename 承担（Windows 禁 \ / : * ? " < > |）
  assert.equal(plan.items[0].filename, 'a_b_c.properties');
  assert.equal(plan.items[1].filename, 'conf.json');
  assert.equal(plan.truncated, false);
});

/* ── 文件体与 MIME ────────────────────────────────────────────────── */

test('头注释能力：json 不可前置（破坏 parse），properties/yaml/txt 可以', () => {
  assert.equal(canPrefixHeaderComment('json'), false);
  assert.equal(canPrefixHeaderComment('JSON'), false);
  assert.equal(canPrefixHeaderComment('properties'), true);
  assert.equal(canPrefixHeaderComment('yaml'), true);
  assert.equal(canPrefixHeaderComment(''), true);
});

test('导出文件体：masked + properties 前置 MASKED 头注释（坐标+UTC 时间+空行分隔）', () => {
  const body = groupExportFileBody('db.password=******\n', {
    masked: true,
    format: 'properties',
    namespaceId: 'prd-shared',
    group: 'DEFAULT_GROUP',
    dataId: 'app.properties',
    exportedAt: new Date('2026-11-21T08:00:00Z'),
  });
  assert.ok(body.startsWith('# MASKED'), '脱敏文件必须头行自报 MASKED——文件被带走后这是唯一随行真相');
  assert.ok(body.includes('namespace=prd-shared'));
  assert.ok(body.includes('group=DEFAULT_GROUP'));
  assert.ok(body.includes('dataId=app.properties'));
  assert.ok(body.includes('2026-11-21 08:00:00'));
  // 头注释与原文之间必须有空行：防 properties 首键被误读为注释延续
  assert.ok(body.includes('\n\ndb.password=******'));
});

test('导出文件体：masked + json 原样返回（仍可 JSON.parse）——注释会毁掉文件', () => {
  const raw = '{"a":1}';
  const body = groupExportFileBody(raw, {
    masked: true, format: 'json', namespaceId: 'x', group: 'g', dataId: 'c.json',
  });
  assert.equal(body, raw);
  assert.doesNotThrow(() => JSON.parse(body));
});

test('导出文件体：非 masked 原样返回（不画蛇添足）', () => {
  const raw = 'k=v';
  assert.equal(groupExportFileBody(raw, {
    masked: false, format: 'properties', namespaceId: 'x', group: 'g', dataId: 'a.properties',
  }), raw);
});

test('导出 MIME：json 用 application/json，其余文本类', () => {
  assert.equal(groupExportMime('json'), 'application/json;charset=utf-8');
  assert.equal(groupExportMime('properties'), 'text/plain;charset=utf-8');
});

/* ── matrixRowVerdict（行尾汇总规则，每款都是「不冒充」裁决）──────── */

const cell = (state: 'running' | 'present' | 'absent' | 'error', md5: string | null = null): { state: typeof state; md5: string | null } => ({ state, md5 });

test('行结论：任一格 running → unknown（没比完不下结论）', () => {
  assert.equal(matrixRowVerdict([cell('present', 'a'), cell('running')], 0), 'unknown');
});

test('行结论：全部格 absent → empty（所有环境都没有这份文件）', () => {
  assert.equal(matrixRowVerdict([cell('absent'), cell('absent'), cell('absent')], 0), 'empty');
});

test('行结论：基准 md5 缺失 → unknown（无锚：etag 缺失报「一致」是最危险的假话）', () => {
  assert.equal(matrixRowVerdict([cell('present', null), cell('present', 'a'), cell('present', 'a')], 0), 'unknown');
  assert.equal(matrixRowVerdict([cell('absent'), cell('present', 'a')], 0), 'unknown');
});

test('行结论：任一可比格与基准不等 → diverged（有 error 格在场也照报真凭据）', () => {
  assert.equal(matrixRowVerdict([cell('present', 'a'), cell('present', 'b'), cell('error')], 0), 'diverged');
});

test('行结论：可比格 ≥2 且全等 → consistent', () => {
  assert.equal(matrixRowVerdict([cell('present', 'a'), cell('present', 'a'), cell('present', 'a')], 0), 'consistent');
});

test('行结论：跨通道引号形态归一——裸 entry.md5 基准 vs ETag 带引号探测列不误报 diverged（波9 兵蚁 P0-2）', () => {
  // 基准列指纹来自列表通道（裸 hex），探测列来自 GET /config 的 ETag 头（RFC 7232
  // 带引号原样透传）——不归一则矩阵全行误报「偏离」。
  assert.equal(matrixRowVerdict([cell('present', 'a'), cell('present', '"a"')], 0), 'consistent',
    '同值跨通道异形（裸 vs 带引号）必须判一致');
  assert.equal(matrixRowVerdict([cell('present', '"A"'), cell('present', 'a')], 0), 'consistent',
    '基准带引号+大小写异形同样归一');
  assert.equal(matrixRowVerdict([cell('present', 'a'), cell('present', '"b"')], 0), 'diverged',
    '真不一致（剥引号后仍不等）照报 diverged');
});

test('行结论：仅基准有指纹、其余全 absent → base-only（有信息量的真话）', () => {
  assert.equal(matrixRowVerdict([cell('present', 'a'), cell('absent'), cell('absent')], 0), 'base-only');
});

test('行结论：仅基准有指纹但存在 md5 未知的 present 格 → unknown（那些环境有文件、指纹未知）', () => {
  assert.equal(matrixRowVerdict([cell('present', 'a'), cell('present', null), cell('absent')], 0), 'unknown');
});

test('行结论：仅基准有指纹但对端有 error 格 → unknown（不可达 ≠ 没有）', () => {
  assert.equal(matrixRowVerdict([cell('present', 'a'), cell('error'), cell('absent')], 0), 'unknown');
});

test('行结论：基准下标越界/空行防御 → unknown', () => {
  assert.equal(matrixRowVerdict([], 0), 'unknown');
  assert.equal(matrixRowVerdict([cell('present', 'a')], 5), 'unknown');
  assert.equal(matrixRowVerdict([cell('present', 'a')], -1), 'unknown');
});

/* ── countMatrixRowVerdicts / initMatrixRowCells ──────────────────── */

test('KPI 计数：五类各归各桶', () => {
  const count = countMatrixRowVerdicts(['consistent', 'consistent', 'diverged', 'base-only', 'unknown', 'empty']);
  assert.deepEqual(count, { consistent: 2, diverged: 1, baseOnly: 1, unknown: 1, empty: 1 });
});

test('行格初始化：基准格直接 present+列表 md5，其余 running 等探测', () => {
  const cells = initMatrixRowCells(['qa', 'uat', 'prd'], 'qa', 'md5-qa');
  assert.deepEqual(cells['qa'], { state: 'present', md5: 'md5-qa' });
  assert.deepEqual(cells['uat'], { state: 'running', md5: null });
  assert.deepEqual(cells['prd'], { state: 'running', md5: null });
  // 基准 md5 未知（列表通道没给）→ present + null：格显「md5 未知」，不编造锚
  const noAnchor = initMatrixRowCells(['qa'], 'qa', null);
  assert.deepEqual(noAnchor['qa'], { state: 'present', md5: null });
});
