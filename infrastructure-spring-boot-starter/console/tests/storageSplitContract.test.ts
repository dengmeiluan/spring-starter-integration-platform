import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

// 第四十四轮（2026-09-07 可视化轴第三批）：存储分布占比条契约。
// TABLE 概览（数据大小/索引大小）与 DATABASE 汇总（数据体量/索引体量）成对
// 出现时，KV 下方补双色堆叠条；逆解析只对齐服务端 formatBytes 固定输出形态
// （二进制单位），图例仍用服务端原文——客户端只做占比编码不做重新格式化。
import {
  parseByteSizeText,
  storageSplitOf,
} from '../src/features/resource-locator/panelTableView.ts';

const rendererSource = readFileSync(
  new URL('../src/components/ResourceDetailPanels.tsx', import.meta.url),
  'utf8',
);
const cssSource = readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
);
const normalized = (source: string) => source.replace(/\s+/g, ' ');

test('byte size parser round-trips server formatBytes output exactly', () => {
  // 二进制进位固定形态：<x> B（整数）/ %.1f <unit>（Locale.ROOT）
  assert.equal(parseByteSizeText('832 B'), 832);
  assert.equal(parseByteSizeText('0 B'), 0);
  assert.equal(parseByteSizeText('1.0 KiB'), 1024);
  assert.equal(parseByteSizeText('15.0 MiB'), 15 * 1024 ** 2);
  assert.equal(parseByteSizeText('1.7 GiB'), Math.round(1.7 * 1024 ** 3));
  assert.equal(parseByteSizeText('2.2 TiB'), Math.round(2.2 * 1024 ** 4));
  // 十进制单位/占位/截断形态不认识——诚实降级
  assert.equal(parseByteSizeText('1.7 GB'), null);
  assert.equal(parseByteSizeText('—'), null);
  assert.equal(parseByteSizeText('1,234'), null);
  assert.equal(parseByteSizeText('12（已截断）'), null);
  assert.equal(parseByteSizeText(undefined), null);
});

test('storage split pairs data/index from both label families', () => {
  const tableOverview = storageSplitOf([
    { label: '行数', value: '14,238,263' },
    { label: '数据大小', value: '1.7 GiB' },
    { label: '索引大小', value: '2.2 GiB' },
    { label: '总大小', value: '3.9 GiB' },
  ]);
  assert.ok(tableOverview);
  assert.equal(tableOverview.dataBytes, Math.round(1.7 * 1024 ** 3));
  assert.equal(tableOverview.indexBytes, Math.round(2.2 * 1024 ** 3));
  assert.equal(tableOverview.dataText, '1.7 GiB');

  const databaseSummary = storageSplitOf([
    { label: '表数量', value: '15' },
    { label: '数据体量', value: '16.2 GiB' },
    { label: '索引体量', value: '512.0 MiB' },
  ]);
  assert.ok(databaseSummary);

  // 缺边/不可逆解析/空——诚实降级不画
  assert.equal(storageSplitOf([{ label: '数据大小', value: '1.7 GiB' }]), null);
  assert.equal(storageSplitOf([
    { label: '数据大小', value: '1.7 GiB' },
    { label: '索引大小', value: '—' },
  ]), null);
  assert.equal(storageSplitOf([]), null);
  assert.equal(storageSplitOf(null), null);
});

test('renderer gates the bar on paired+nonzero split and keeps legend raw text', () => {
  const src = normalized(rendererSource);
  // KV 下方条件渲染：成对且总量>0（0 字节表无分布信息，诚实不画）
  assert.ok(src.includes('{split && split.dataBytes + split.indexBytes > 0 ? <StorageSplitBar split={split} /> : null}'));
  // 图例用服务端原文（客户端不重新格式化）
  assert.ok(src.includes('{split.dataLabel} {split.dataText}'));
  assert.ok(src.includes('{split.indexLabel} {split.indexText}'));
  // 悬停给索引占比
  assert.ok(src.includes('索引占比'));
  // 不干扰既有复制/sparkline
  assert.ok(src.includes('{...copyableSpanProps(entry.value, entry.label, onCopy)}'));
  assert.ok(src.includes('series.length >= 2 ? <TrendSparkline'));
});

test('storage split css: dual-color stack with legend dots on tokens', () => {
  assert.ok(cssSource.includes('.infra-storage-split-bar {'));
  assert.ok(cssSource.includes('.infra-storage-split-data {'));
  assert.ok(cssSource.includes('background: var(--qh-primary);'));
  assert.ok(cssSource.includes('.infra-storage-split-index {'));
  assert.ok(cssSource.includes('background: var(--qh-warning);'));
  assert.ok(cssSource.includes('.infra-storage-split-legend {'));
});
