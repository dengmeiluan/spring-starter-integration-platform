// keyset 分页前端接入（2026-11-21 波8 B3 任务1）+ 扫描退避文案（任务3）的 spec。
//
// 覆盖：
// ① keysetCursorFor 三条件互斥判定：无锚定 / 页码不连续（跳页）/ 显式排序存在
//    → 一律 undefined（回 offset）；「上一成功页+1 + 无排序 + 有游标」→ 返回 cursor；
// ② advanceKeysetAnchor：末条显示名非空才立锚（空页/空白名不立）；
// ③ scanNextAttemptText：近端「退避中，预计 N 分钟后」/远端「下次预计 HH:mm」/
//    过期与非法与无值 → null（不造倒计时假象）。
import assert from 'node:assert/strict';
import test from 'node:test';
import { register } from 'node:module';
import {
  advanceKeysetAnchor,
  keysetCursorFor,
  scanNextAttemptText,
} from '../src/features/resource-locator/resourceLocatorView.ts';

register('./helpers/ts-extension-resolver.mjs', import.meta.url);

test('keyset：三条件齐备才带 cursor（连续向下+默认字典序+有锚）', () => {
  const anchor = { pageNum: 2, cursor: 'orders_2024' };
  assert.equal(keysetCursorFor(anchor, { pageNum: 3 }), 'orders_2024');
  // pageNum 缺省按 1 处理（与页面 query 语义一致）
  assert.equal(keysetCursorFor(anchor, {}), undefined);
});

test('keyset：跳页/页码不连续回 offset（undefined）', () => {
  const anchor = { pageNum: 2, cursor: 'orders_2024' };
  assert.equal(keysetCursorFor(anchor, { pageNum: 4 }), undefined, '跳两页');
  assert.equal(keysetCursorFor(anchor, { pageNum: 2 }), undefined, '原地重查（自动刷新 tick）');
  assert.equal(keysetCursorFor(anchor, { pageNum: 1 }), undefined, '向前翻页');
});

test('keyset：显式排序与 cursor 互斥（后端语义的前端前置对齐）', () => {
  const anchor = { pageNum: 2, cursor: 'orders_2024' };
  assert.equal(keysetCursorFor(anchor, { pageNum: 3, sortBy: 'instanceCount' }), undefined);
  assert.equal(keysetCursorFor(anchor, { pageNum: 3, sortBy: 'memberCount' }), undefined);
  // 空白 sortBy 视为无排序（normalizeQuery 同款口径）
  assert.equal(keysetCursorFor(anchor, { pageNum: 3, sortBy: '  ' }), 'orders_2024');
});

test('keyset：无锚定（首载/失败清空后）或锚游标为空不携带', () => {
  assert.equal(keysetCursorFor(null, { pageNum: 2 }), undefined);
  assert.equal(keysetCursorFor({ pageNum: 2, cursor: '  ' }, { pageNum: 3 }), undefined);
});

test('keyset：锚推进——末条显示名非空才立锚（trim 容错）', () => {
  assert.deepEqual(advanceKeysetAnchor(3, 'zzz_last'), { pageNum: 3, cursor: 'zzz_last' });
  assert.deepEqual(advanceKeysetAnchor(3, '  spaced  '), { pageNum: 3, cursor: 'spaced' });
  assert.equal(advanceKeysetAnchor(3, null), null, '空页末条无名');
  assert.equal(advanceKeysetAnchor(3, '   '), null, '空白名不立锚');
  assert.equal(advanceKeysetAnchor(3, undefined), null);
});

test('退避文案：近端（≤60 分钟）给「退避中，预计 N 分钟后」（向上取整分钟）', () => {
  const now = new Date('2026-11-21T10:00:00');
  assert.equal(
    scanNextAttemptText('2026-11-21T10:30:00', now),
    '退避中，预计 30 分钟后',
  );
  assert.equal(
    scanNextAttemptText('2026-11-21T10:00:30', now),
    '退避中，预计 1 分钟后',
    '30 秒向上取整为 1 分钟',
  );
  assert.equal(
    scanNextAttemptText('2026-11-21T11:00:00', now),
    '退避中，预计 60 分钟后',
    '恰好 60 分钟仍是近端档',
  );
});

test('退避文案：远端（>60 分钟）给「下次预计 HH:mm」', () => {
  const now = new Date('2026-11-21T10:00:00');
  assert.equal(scanNextAttemptText('2026-11-21T12:05:00', now), '下次预计 12:05');
  assert.equal(scanNextAttemptText('2026-11-22T09:07:00', now), '下次预计 09:07');
});

test('退避文案：无值/非法串/已到期一律 null（不造倒计时假象）', () => {
  const now = new Date('2026-11-21T10:00:00');
  assert.equal(scanNextAttemptText(null, now), null);
  assert.equal(scanNextAttemptText(undefined, now), null);
  assert.equal(scanNextAttemptText('', now), null);
  assert.equal(scanNextAttemptText('not-a-date', now), null);
  assert.equal(scanNextAttemptText('2026-11-21T09:59:59', now), null, '已到期：下轮调度随时捡起');
  assert.equal(scanNextAttemptText('2026-11-21T10:00:00', now), null, '恰好到期同样 null');
});
