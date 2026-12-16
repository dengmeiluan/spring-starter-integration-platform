import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { resourceLocatorImplementationRawSource } from './helpers/resourceLocatorSource.ts';
// 中文断言 + 读 src 源码 → 必须剥注释（sourceTextConvention 元守卫）：
// 组件/页面注释里就写着类名与「手写副本」字样，不剥会假绿/误伤。
import { stripComments } from './helpers/sourceText.ts';

/**
 * 空态三件套契约（斥候C #14，对标 ES EmptyState.vue:41-48）。
 *
 * 空态是「教用户下一步」的叙事位，不是「暂无数据」复读。二百四十四批立了
 * EmptyState 组件防 antd Empty 直引散花，但一直只是 PRESENTED_IMAGE_SIMPLE 裸封装；
 * 扁平 v2 又把 .ant-empty-image 藏掉了——图标位空缺。本契约钉死三件套升级：
 * ① 柔光圆底（52px radial-gradient，token 派生）② compact 档 ③ 资源定义空态收编
 * （手写副本删除）④ 双主题色 token（禁裸 hex）。
 */

const source = (rel: string) =>
  stripComments(readFileSync(new URL(`../src/${rel}`, import.meta.url), 'utf8').replace(/\r\n/g, '\n'));

const component = source('components/EmptyState.tsx');
const polish = source('styles/polish.css');
const resourcePage = resourceLocatorImplementationRawSource();

test('三件套结构：柔光圆底类 + 主文案位 + hint 位 + 行动钮位，既有消费点形态不破', () => {
  // 组件侧：四个结构位类名齐备，且不再依赖 antd Empty（image 位已被自绘圆底接替）
  for (const cls of [
    'infra-empty-state-icon',
    'infra-empty-state-description',
    'infra-empty-state-hint',
    'infra-empty-state-footer',
  ]) {
    assert.ok(component.includes(cls), `EmptyState 缺结构位 ${cls}`);
  }
  assert.ok(!component.includes('from \'antd\''), '三件套应自绘结构，不再包 antd Empty');
  // 样式侧：52px 柔光圆底（radial-gradient 打光，不是实心色块）
  assert.match(
    polish,
    /\.infra-empty-state-icon \{[^}]*width: 52px[^}]*radial-gradient\([^)]*var\(--qh-primary-bg\)/,
    '柔光圆底规则缺失或未走品牌 token',
  );
  // 既有消费点升级后形态不破：文案仍经 description 参数传入（不是 children 手写副本）
  const commandPalette = source('components/CommandPalette.tsx');
  const platformLinks = source('pages/PlatformLinksPage.tsx');
  const detailPanels = source('components/ResourceDetailPanels.tsx');
  assert.match(commandPalette, /<Command\.Empty className="command-palette-empty">/);
  assert.match(commandPalette, /没有匹配的对象/);
  assert.match(platformLinks, /<EmptyState description=\{/);
  assert.match(detailPanels, /<EmptyState description=\{null\}>/, '面板空态 children 行动/文案位被改');
});

test('compact 档：小面积空态参数保留（52→36px 圆底、呼吸减半）', () => {
  assert.ok(component.includes('compact?: boolean'), 'compact 参数缺失');
  assert.ok(component.includes('infra-empty-state-compact'), 'compact 档类名未挂载');
  assert.match(
    polish,
    /\.infra-empty-state\.infra-empty-state-compact \{[^}]*padding: 12px 8px/,
    'compact 容器规则缺失',
  );
  assert.match(
    polish,
    /\.infra-empty-state-compact \.infra-empty-state-icon \{[^}]*width: 36px/,
    'compact 圆底未缩档',
  );
});

test('资源定义空态收编：手写 Empty 副本已删，文案经 EmptyState 参数化（hint + 行动钮位）', () => {
  // 正向：该页接入 EmptyState，且定义空态的 hint（教下一步）走参数
  assert.ok(resourcePage.includes('components/EmptyState'), '资源页未接入 EmptyState');
  assert.match(
    resourcePage,
    /hint=\{definitionLoadedKey === detail\.resource\.resourceKey[\s\S]{0,120}'下一步：无需操作，再次切回本 Tab 即会自动加载'/,
    '定义空态 hint 未参数化收编',
  );
  assert.match(
    resourcePage,
    /description=\{definitionLoadedKey === detail\.resource\.resourceKey[\s\S]{0,140}'DDL 尚未加载：定义随 Tab 切换自动拉取，当前还没有可展示内容'/,
    '定义空态主文案未收编',
  );
  // 反向（源码无手写副本断言）：定义空态文案的就近上下文里不允许再出现裸
  // antd Empty 手写副本（description={null} + div 包两段 Typography 的旧结构）
  const at = resourcePage.indexOf('DDL 尚未加载');
  assert.ok(at >= 0, '定义空态文案丢失');
  const nearby = resourcePage.slice(Math.max(0, at - 420), at + 420);
  // 注意 <Empty[\s/>] 不能写成 includes('<Empty')——<EmptyState 也是该前缀
  assert.ok(
    !nearby.includes('PRESENTED_IMAGE_SIMPLE') && !/<Empty[\s/>]/.test(nearby),
    '定义空态仍残留手写 Empty 副本——应经 EmptyState 参数化，不双轨',
  );
});

test('双主题色纪律：柔光圆底亮/暗两档全部 token 派生，无裸 hex', () => {
  for (const m of polish.matchAll(/\.infra-empty-state-icon[^\n]*\{[^\n]*\}/g)) {
    assert.doesNotMatch(
      m[0],
      /#[0-9a-fA-F]{3,8}\b/,
      '圆底规则出现裸 hex——色档必须由 --qh-* token 派生（暗色才能跟随 tokens.css 级联）',
    );
  }
  // 暗色档存在且只调配比（同 token、不同 gradient 份额），不另立色表
  const dark = /html\[data-theme='dark'\] \.infra-empty-state-icon \{[^\n]*\}/.exec(polish);
  assert.ok(dark, '柔光圆底缺暗色档（暗 --qh-primary-bg 仅 13% α，亮色配比在近黑底上光晕衰减过快）');
  assert.match(dark[0], /var\(--qh-primary-bg\)/, '暗色档未复用品牌 token');
  assert.match(dark[0], /var\(--qh-primary\)/, '暗色档描边未复用品牌 token');
});
