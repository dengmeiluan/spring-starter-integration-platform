import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 2026-11-21 波9 W-F3：凭据双档语言 + 规则三元组色阶 + palette RESOURCE 死键的契约。
 *
 * <h3>双档语言（任务1/2 一次收口）</h3>
 * 凭据在 UI 上只有两种形态，各占一档、全站同语言：
 * <ul>
 *   <li><b>明文档=警示档</b>：warning 字/底对（`--qh-warning`/`--qh-warning-bg`）。
 *       裁决：凭据=琥珀，明文不是错误不用 error——与连接页「允许显示的凭据字段」
 *       SemanticTag tone="warning"、sources.css `.sources-rule-origin.is-off` 同族。
 *       此前明文/账号/掩码三者同底同色，唯一敏感时段（reveal 后的 TTL 窗）反而
 *       无识别档。</li>
 *   <li><b>掩码档=降权档</b>：opacity .55（对齐 config-center.css `.cc-val.is-masked`
 *       判例——全星占位不是真实值，只降透明度不加新徽标）。</li>
 * </ul>
 * 两处消费点（平台链接卡片 / 连接抽屉临时显示区）各持一对类名，档位定义留在
 * 各自 CSS 域（platform-links.css / detail-drawer.css）——断言两侧 token 对一致，
 * 防将来一处改档一处不改的双档漂移。
 *
 * <h3>规则三元组色阶（sources）</h3>
 * field（键）灰、value（核对重点）最亮、op 维持 primary——键灰值亮与全站
 * sources-code-key/val、cc-key/cc-val 同向。此前 value 继承 li 的 secondary 灰
 * 最暗、field 反而最亮，是倒挂。
 *
 * <h3>palette RESOURCE 死键（真 bug）</h3>
 * 面板 RESOURCE 分组的二级动作（open-resource-detail）非深链键也不走
 * onOpenResources，经 CommandPalette 的 else 分支落回宿主 openPaletteItem——
 * 此前该函数无 RESOURCE 分支，点开是 no-op。修复=复用 buildConnectionToResourceUrl
 * 按资源名（title→q）跳资源页；连接页没有资源详情抽屉，页面跳转是如实降级。
 */
const page = stripComments(connectionsImplementationSource()).replace(/\r\n/g, '\n');
const card = stripComments(readFileSync(
  new URL('../src/features/platform-links/PlatformLinkCard.tsx', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');
const platformLinksCss = stripComments(readFileSync(
  new URL('../src/styles/platform-links.css', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');
const detailDrawerCss = stripComments(readFileSync(
  new URL('../src/styles/detail-drawer.css', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');
const sourcesCss = stripComments(readFileSync(
  new URL('../src/styles/sources.css', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

test('平台链接卡片：明文挂警示档类名、掩码挂降权档类名（不再同底同色）', () => {
  assert.match(
    card,
    /code className="platform-link-secret-value">\{props\.secret\.value\}/,
    '明文密码必须挂 platform-link-secret-value（警示档锚点）',
  );
  assert.match(
    card,
    /code className="platform-link-secret-masked">\{MASKED_SECRET\}/,
    '掩码必须挂 platform-link-secret-masked（降权档锚点）',
  );
  assert.doesNotMatch(
    card,
    /<Typography\.Text code>\{MASKED_SECRET\}/,
    '掩码不得再走裸 code——裸 code 无档可降，掩码与明文回退到同底同色',
  );
});

test('platform-links.css：双档 token 对=warning 字/底 + opacity .55（与 detail-drawer 同语言）', () => {
  assert.match(
    platformLinksCss,
    /\.platform-link-field \.ant-typography\.platform-link-secret-value code\s*\{\s*color:\s*var\(--qh-warning\);\s*background:\s*var\(--qh-warning-bg\)/,
    '明文档必须压到 code 元素上（antd code 自带底色，span 档盖不住）且用 warning 对',
  );
  assert.match(
    platformLinksCss,
    /\.platform-link-field \.ant-typography\.platform-link-secret-masked\s*\{\s*opacity:\s*\.55\}/,
    '掩码档必须是 opacity .55（cc-val.is-masked 判例），不得另造新徽标',
  );
});

test('连接抽屉「临时显示」区：明文/掩码双档类名与平台链接卡片同款收口', () => {
  assert.match(
    page,
    /className=\{revealed\[field\] \? 'infrastructure-secret-plain' : 'infrastructure-secret-masked'\}/,
    '临时显示区的 code 必须按 revealed 分档——明文警示、掩码降权，全站同一对语言',
  );
});

test('detail-drawer.css：双档 token 对与 platform-links.css 逐字一致（防两处漂移）', () => {
  const plain = /\.infrastructure-secret-row \.ant-typography\.infrastructure-secret-plain code\s*\{\s*color:\s*var\(--qh-warning\);\s*background:\s*var\(--qh-warning-bg\)/;
  const masked = /\.infrastructure-secret-row \.ant-typography\.infrastructure-secret-masked\s*\{\s*opacity:\s*\.55\}/;
  assert.match(detailDrawerCss, plain, '抽屉明文档必须 warning 对——凭据=琥珀，不用 error');
  assert.match(detailDrawerCss, masked, '抽屉掩码档必须 opacity .55');
  // 双档语言一致性：两处 CSS 的档位 token 逐字相同（一侧改档另一侧必须跟着改）
  const toneOf = (css: RegExp) => css.exec(detailDrawerCss)?.[0];
  assert.ok(toneOf(plain) && toneOf(masked), '抽屉双档规则必须同时在册');
});

test('快照版本走 safeDetailKvItem 三件套（mono 等宽 + 复制钮），不再裸渲染', () => {
  // 2026-12-07：抽屉键值迁入统一 KeyValueList，safeDetailKvItem 承担等宽 + 复制钮三件套。
  assert.match(
    page,
    /safeDetailKvItem\('snapshotVersion', '快照版本', selected\.snapshotVersion \|\| snapshotVersion, \{ mono: true \}\)/,
    '快照版本是机器值（坐标串），必须 mono: true 走 safeDetailKvItem——与 nacos/client tab 判例同款',
  );
  assert.match(
    page,
    /const safeDetailKvItem = \([\s\S]{0,700}?mono,[\s\S]{0,250}?copyText: copyable \? rendered : null,/,
    'safeDetailKvItem 必须同时输出 mono 与 copyText 交 KeyValueList 渲染等宽+复制钮',
  );
});

test('sources 规则三元组色阶：键灰（secondary）、值亮（text）、op 维持 primary', () => {
  const fieldBlock = /\.sources-rule-field\s*\{[^}]*\}/.exec(sourcesCss)?.[0] || '';
  const valueBlock = /\.sources-rule-value\s*\{[^}]*\}/.exec(sourcesCss)?.[0] || '';
  const opBlock = /\.sources-rule-op\s*\{[^}]*\}/.exec(sourcesCss)?.[0] || '';
  assert.match(
    fieldBlock,
    /color:\s*var\(--qh-text-secondary\)/,
    'field（键）必须降到 secondary——键是定位词，不是核对重点',
  );
  assert.doesNotMatch(
    fieldBlock,
    /color:\s*var\(--qh-text\);/,
    'field 不得再占最亮档（--qh-text 单独值）——那正是倒挂的源头',
  );
  assert.match(
    valueBlock,
    /color:\s*var\(--qh-text\);/,
    'value（核对重点）必须显式提到 --qh-text——此前继承 li 的 secondary 灰最暗',
  );
  assert.match(opBlock, /color:\s*var\(--qh-primary\)/, 'op 维持 primary（结构词，品牌色承担「怎么匹配」）');
});

test('openPaletteItem：RESOURCE 分支复用 buildConnectionToResourceUrl 按资源名跳资源页（死键修复）', () => {
  assert.match(
    page,
    /if \(item\.objectType === 'RESOURCE'\) \{\s*\n\s*navigate\(buildConnectionToResourceUrl\(\{ keyword: item\.title\.trim\(\) \}\)\);/,
    'RESOURCE 命中必须真跳转：q=资源名（title），复用既有构造器（keyword→q），不得新造 URL 形态',
  );
});
