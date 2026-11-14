import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';

const pageSource = readFileSync(
  new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
  'utf8',
);
const drawerSource = readFileSync(
  new URL('../src/features/config-center/ConfigContentDrawer.tsx', import.meta.url),
  'utf8',
);
const diffDrawerSource = readFileSync(
  new URL('../src/features/config-center/ConfigDiffDrawer.tsx', import.meta.url),
  'utf8',
);
const consoleAppSource = readFileSync(
  new URL('../src/ConsoleApp.tsx', import.meta.url),
  'utf8',
);
const styles = readFileSync(
  new URL('../src/styles/config-center.css', import.meta.url),
  'utf8',
);

test('config center page keeps the coordinate-desk readout band', () => {
  // 坐标台纪律：页头身份 + 32px 大数字读数带 + 目录行列表，不为这一页新造视觉层级
  assert.match(pageSource, /infra-readout-band/);
  assert.match(pageSource, /page-masthead/);
  assert.match(styles, /\.config-center-readout-value\s*\{[^}]*font-size:\s*32px/);
});

test('readout band names the four facts a browser needs', () => {
  for (const label of ['命名空间', '配置文件', '分组', '当前范围']) {
    assert.ok(pageSource.includes(label), `读数带缺少「${label}」`);
  }
});

test('three load states never impersonate each other', () => {
  // 加载中：骨架；失败：可重试的「未加载」；真空：引导
  assert.match(pageSource, /Skeleton/);
  assert.match(pageSource, /重新加载/);
  assert.match(pageSource, /没有匹配的配置文件/);
  // 关键：失败态必须说清「这不代表没有配置」——数据面超时不是空列表
  assert.match(pageSource, /这不代表该命名空间没有配置/);
});

test('drawer retry is not a dead key when the load failed', () => {
  // 失败态下 content 是 null：重试必须靠记住的那一条重发，否则按钮点下去什么都不会发生
  assert.match(pageSource, /setPendingEntry\(entry\)/);
  assert.match(pageSource, /if \(pendingEntry\) \{/);
});

test('diff view keeps "unpaired" strictly apart from "no differences"', () => {
  // 这是整个对比功能最容易出的错：配不上对却被渲染成「两边一样」。
  assert.match(diffDrawerSource, /未配对/);
  assert.match(diffDrawerSource, /这不代表两边没有差异/);
  // 三条状态各自独立分支，不能互相冒充
  assert.match(diffDrawerSource, /!diff\.paired \? \(/);
  assert.match(diffDrawerSource, /diff\.paired && diff\.identical \? \(/);
  assert.match(diffDrawerSource, /diff\.paired && !diff\.identical \? \(/);
});

test('diff failures do not fall through to an identical verdict', () => {
  // 请求失败必须走失败态；落成空 diff 就等于宣称「没有差异」
  assert.match(pageSource, /setDiff\(null\);\s*[\r\n]+\s*setDiffFailed\(true\)/);
  assert.match(diffDrawerSource, /这不代表两份配置相同/);
});

test('diff supports repair by picking the right-hand data id manually', () => {
  assert.match(diffDrawerSource, /手动指定右侧 Data ID/);
  assert.match(pageSource, /onPickRightDataId/);
});

test('narrow screens fold the side-by-side diff instead of squashing it', () => {
  assert.match(styles, /@media \(max-width: 900px\)[\s\S]{0,600}\.config-center-diff-row/);
});

test('all-scope shows a standing banner so nobody mistakes a subset for everything', () => {
  assert.match(pageSource, /全部命名空间（含未登记）/);
  assert.match(pageSource, /scope/);
});

test('drawer shows truncation and public-group visibility explicitly', () => {
  assert.match(drawerSource, /已截断/);
  assert.match(drawerSource, /public/);
  // 原文不做语法高亮：只做等宽与软换行开关
  assert.match(drawerSource, /关闭软换行|开启软换行/);
  assert.match(styles, /\.config-center-content\s*\{[^}]*white-space:\s*pre/);
});

test('page is routed and reachable from the left spine', () => {
  assert.match(consoleAppSource, /'#\/config-center'/);
  assert.match(consoleAppSource, /服务配置/);
  assert.match(consoleAppSource, /config-center\.css/);
});

test('narrow viewports collapse the two-column body', () => {
  assert.match(styles, /@media \(max-width: 720px\)[\s\S]{0,400}\.config-center-body/);
});
