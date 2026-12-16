import assert from 'node:assert/strict';
import test from 'node:test';
import { readoutHint, type ReadoutContext } from '../src/features/resource-locator/readoutHint.ts';

/**
 * 读数「—」的解释优先级（2026-11-18）。
 * 顺序是：查询失败 > 选项未就绪 > 统计范围为空 > 维度缺失。顺序错了会给出误导性的原因。
 */

const base: ReadoutContext = {
  listErrorReason: null,
  optionsLoaded: true,
  statsLogicalCount: 1234,
  pagePhysicalCount: 20,
  hasSourceDimension: true,
};

test('查询失败最优先：直接说明失败原因', () => {
  const hint = readoutHint('logical', { ...base, listErrorReason: '网关超时' });
  assert.equal(hint, '逻辑资源不可用：列表查询失败（网关超时）');
});

test('查询失败优先于"选项未加载"（两个都成立时给出更上游的原因）', () => {
  const hint = readoutHint('drift', { ...base, listErrorReason: '网络错误', optionsLoaded: false });
  assert.match(hint ?? '', /列表查询失败/);
  assert.doesNotMatch(hint ?? '', /筛选选项/);
});

test('选项未加载：提示稍候/重试，而不是说没有数据', () => {
  const hint = readoutHint('physical', { ...base, optionsLoaded: false });
  assert.equal(hint, '本页物理成员不可用：筛选选项尚未加载完成，请稍候或重试');
});

test('统计为空（授权范围没有来源）：说清是范围问题，不是"没有资源"', () => {
  const hint = readoutHint('logical', { ...base, statsLogicalCount: null });
  assert.match(hint ?? '', /目录统计为空/);
  assert.match(hint ?? '', /授权范围/);
});

test('统计为空时，来源格也说"统计为空"而不是"维度缺失"（前者更可能是真因）', () => {
  const hint = readoutHint('source', { ...base, statsLogicalCount: null, hasSourceDimension: false });
  assert.match(hint ?? '', /目录统计为空/);
});

test('有统计但后端不产出来源维度：说明是维度缺失，不是 0', () => {
  const hint = readoutHint('source', { ...base, hasSourceDimension: false });
  assert.match(hint ?? '', /维度未覆盖/);
  assert.match(hint ?? '', /不是 0/);
});

test('数据正常时不产出解释（不打扰）', () => {
  for (const kind of ['logical', 'physical', 'source', 'drift'] as const) {
    assert.equal(readoutHint(kind, base), null, `${kind} 不应有提示`);
  }
});
