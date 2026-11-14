import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// 第四十二轮（2026-09-07 可视化轴第二批）：面板堆积趋势 sparkline 契约。
// 采样=KV_TABLE 中 label 含「堆积」的条目（与 41 轮列条形同关键词，关键词集合
// 在此锁定）；渲染=值旁内联 SVG 折线（历史 >=2 点才画，纯展示层不碰复制/跳转）。
import {
  SPARKLINE_LAG_KEYWORD,
  SPARKLINE_MAX_RESOURCES,
  SPARKLINE_MAX_SAMPLES,
  formatCountText,
  parsePanelNumber,
  recordLagSamples,
  sampleLagEntries,
  sparklinePoints,
  sparklineTitle,
} from '../src/features/resource-locator/panelSparkline.ts';

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

const kvSection = (entries: { label: string; value: string }[]) => ({
  key: 'overview', title: '概览', type: 'KV_TABLE' as const, entries,
});

test('sampling extracts lag entries from KV tables only', () => {
  assert.equal(SPARKLINE_LAG_KEYWORD, '堆积');
  const sections = [
    kvSection([
      { label: '总堆积', value: '1,234' },
      { label: '最大分区堆积', value: '567' },
      { label: '成员数', value: '16' },
      { label: '提交分区数', value: '12（已截断）' },
    ]),
    {
      key: 'partitions', title: '分区堆积明细', type: 'CHILD_TABLE' as const,
      columns: ['Topic', '堆积'], rows: [['t1', '9,999']],
    },
    {
      key: 'metrics', title: '指标', type: 'METRICS' as const,
      metrics: [{ label: '总堆积', value: '1', unit: null, hint: null, state: 'NEUTRAL' as const }],
    },
  ];
  const samples = sampleLagEntries(sections);
  // 只采 KV_TABLE 的堆积条目（子表行是即时明细不进趋势；千分位解析、非数值丢弃）
  assert.deepEqual(samples, [
    { label: '总堆积', value: 1234 },
    { label: '最大分区堆积', value: 567 },
  ]);
});

test('parse/format round-trip on thousand-separated counts', () => {
  assert.equal(parsePanelNumber('1,234'), 1234);
  assert.equal(parsePanelNumber('0'), 0);
  assert.equal(parsePanelNumber('12（已截断）'), null);
  assert.equal(parsePanelNumber('—'), null);
  assert.equal(parsePanelNumber(undefined), null);
  assert.equal(formatCountText(1234567), '1,234,567');
  assert.equal(formatCountText(0), '0');
});

test('history recording caps buckets and series (no unbounded growth)', () => {
  const history = new Map();
  const panels = { sections: [kvSection([{ label: '总堆积', value: '10' }])] };
  recordLagSamples(history, 'r1', panels);
  recordLagSamples(history, 'r1', { sections: [kvSection([{ label: '总堆积', value: '20' }])] });
  assert.deepEqual(history.get('r1')?.get('总堆积'), [10, 20]);
  // 无堆积条目的面板不产生空桶
  recordLagSamples(history, 'r2', { sections: [kvSection([{ label: '成员数', value: '3' }])] });
  assert.ok(!history.has('r2'));
  // 桶 FIFO 上限
  for (let i = 0; i < SPARKLINE_MAX_RESOURCES + 5; i += 1) {
    recordLagSamples(history, `k${i}`, panels);
  }
  assert.equal(history.size, SPARKLINE_MAX_RESOURCES);
  // 序列样本上限截断（保留最近的）
  for (let i = 0; i < SPARKLINE_MAX_SAMPLES + 5; i += 1) {
    recordLagSamples(history, 'k0', { sections: [kvSection([{ label: '总堆积', value: String(i) }])] });
  }
  const series = history.get('k0')?.get('总堆积');
  assert.equal(series?.length, SPARKLINE_MAX_SAMPLES);
  assert.equal(series?.[series.length - 1], SPARKLINE_MAX_SAMPLES + 4);
});

test('sparkline points normalize and keep flat line for equal values', () => {
  assert.deepEqual(sparklinePoints([5], 72, 18), []);
  assert.deepEqual(sparklinePoints([], 72, 18), []);
  const rising = sparklinePoints([0, 10], 72, 18, 2);
  assert.equal(rising.length, 2);
  assert.deepEqual(rising[0], [2, 16]);
  assert.deepEqual(rising[1], [72 - 2, 2]);
  // 全等值 → 水平中线（「无变化」的正确编码，产线稳态堆积=0 的主形态）
  const flat = sparklinePoints([0, 0, 0], 72, 18, 2);
  assert.ok(flat.every(([, y]) => y === 9));
});

test('sparkline title reports count, current and range', () => {
  assert.equal(
    sparklineTitle([1000, 2000, 1500]),
    '最近 3 次采样 · 当前 1,500 · 区间 1,000 ~ 2,000',
  );
});

test('renderer wires sampling on load success and renders inline trend', () => {
  const src = normalized(rendererSource);
  // 采样点在 load 成功回调内（TTL 与手动刷新统一走此路径，先采样后 setPanels 驱动重渲）
  assert.ok(src.includes('recordLagSamples(historyRef.current, key, result);'));
  assert.ok(src.includes('setPanels(result);'));
  const order = src.indexOf('recordLagSamples(historyRef.current, key, result);')
    < src.indexOf('setPanels(result);');
  assert.ok(order);
  // 渲染条件：历史 >=2 点才画；不足时无占位
  assert.ok(src.includes('series.length >= 2 ? <TrendSparkline values={series} label={entry.label} /> : null'));
  // 纯展示层：sparkline 不挂复制（copyable 仍在值 span 上）
  assert.ok(src.includes('{...copyableSpanProps(entry.value, entry.label, onCopy)}'));
  // 折线+面积+末端点三件套与 hover 态
  assert.ok(src.includes('className="infra-panel-sparkline-line"'));
  assert.ok(src.includes('className="infra-panel-sparkline-area"'));
  assert.ok(src.includes('className="infra-panel-sparkline-dot"'));
});

test('sparkline css layers use brand color without stealing click', () => {
  assert.ok(cssSource.includes('.infra-panel-sparkline-line {'));
  assert.ok(cssSource.includes('stroke: var(--qh-primary);'));
  assert.ok(cssSource.includes('.infra-panel-sparkline-area {'));
  assert.ok(cssSource.includes('.infra-panel-sparkline:hover .infra-panel-sparkline-area'));
  // KV 值行内联布局（趋势与值同行，空间不挤占 Descriptions 两列）
  assert.ok(cssSource.includes('.infra-panel-kv-value-row {'));
});
