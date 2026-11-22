import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { collectConfigSections } from '../src/features/config-center/sectionNav.ts';

/*
 * 注释分节导航（2026-11-22，properties/yaml 的注释行当导航锚，对标 ES SettingsGrid
 * 分节可跳）的契约锁。
 *
 * <h3>两层判据</h3>
 * 1. 纯函数直测（sectionNav.ts）：注释聚节、相邻合并、无注释空数组、行号口径、
 *    标题截断——每个边界一条生产实况形态。
 * 2. 源码接线锚点（ConfigContentDrawer）：节 <2 不渲染导航、头部 Select 形态、
 *    跳转复用 jumpToIssueLine（scrollToLine 同款机制）、注释行挂 data-cc-line 锚。
 *    读源码断言接线（node:test 无浏览器环境），一律先 stripComments 防假绿。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const drawer = read('../src/features/config-center/ConfigContentDrawer.tsx');
const sectionNav = read('../src/features/config-center/sectionNav.ts');

/* ── 纯函数 ─────────────────────────────────────────────────────────── */

test('注释聚节：# 行成节、行号 1-based、标题剥前缀', () => {
  const sections = collectConfigSections('# datasync\ndatasync.port=1\n# 全局\nlog.level=INFO');
  assert.deepEqual(sections, [
    { title: 'datasync', line: 1 },
    { title: '全局', line: 3 },
  ]);
});

test('相邻注释行合并为一节：标题取首行（块注释不拆成多节）', () => {
  const sections = collectConfigSections('# 数据同步\n# 第二行补充说明\ndatasync.port=1');
  assert.equal(sections.length, 1, '连续注释必须聚成一节');
  assert.equal(sections[0].title, '数据同步', '标题取首条注释文本');
  assert.equal(sections[0].line, 1);
});

test('! 开头注释也聚节（properties 变体，判据复用 classifyConfigLine）', () => {
  const sections = collectConfigSections('! bang section\na=1');
  assert.deepEqual(sections, [{ title: 'bang section', line: 1 }]);
});

test('行首缩进的注释行也是注释（yaml 缩进容忍），行号仍按原文', () => {
  const sections = collectConfigSections('server:\n  # 内嵌注释\n  port: 1');
  assert.deepEqual(sections, [{ title: '内嵌注释', line: 2 }]);
});

test('无注释/空内容返回空数组（导航随之不渲染）', () => {
  assert.deepEqual(collectConfigSections('a=1\nb=2'), []);
  assert.deepEqual(collectConfigSections(''), []);
});

test('空行打断节：跨空行的两段注释是两节', () => {
  const sections = collectConfigSections('# a\n\n# b');
  assert.deepEqual(sections.map((s) => s.title), ['a', 'b']);
  assert.deepEqual(sections.map((s) => s.line), [1, 3]);
});

test('标题截断 60 字符', () => {
  const sections = collectConfigSections(`#${'x'.repeat(100)}\na=1`);
  assert.equal(sections[0].title.length, 60);
  assert.equal(sections[0].title, 'x'.repeat(60));
});

test('纯 # 行剥后为空：标题回退整行原文（不产生空标题节）', () => {
  const sections = collectConfigSections('#\na=1');
  assert.equal(sections[0].title, '#');
});

/* ── 源码契约（ConfigContentDrawer 接线）───────────────────────────── */

test('契约：节 <2 不渲染导航（空态零噪声）', () => {
  assert.match(drawer, /sections\.length >= 2/, '导航渲染必须以节 >= 2 为条件——一个节没有「导航」可言');
});

test('契约：头部 Select 形态 + 跳转复用 jumpToIssueLine + 注释行行号锚', () => {
  assert.match(drawer, /data-testid="cc-section-nav"/, '分节导航缺锚');
  // 头部下拉而非内容区窄列：原文区宽度是长值可读性的本钱，不再切走
  assert.match(drawer, /sectionNavVisible \? \(/, '导航必须挂在头部条件渲染位');
  assert.match(drawer, /jumpToIssueLine\(Number\(line\)\)/, '跳转必须复用 jumpToIssueLine（检索跳行同款机制，行号已知直达）');
  assert.match(
    drawer,
    /token\.kind === 'comment'[\s\S]{0,600}?data-cc-line=\{lineNumber\}/,
    '注释行必须挂 data-cc-line 锚——jumpToIssueLine 靠 querySelector 直达目标行',
  );
});

test('契约：注释判据复用 classifyConfigLine（不另写行判断）', () => {
  assert.match(sectionNav, /classifyConfigLine\(/, '聚节判据必须复用分词器——另写一份会在 ! 变体/缩进容忍上漂移');
});
