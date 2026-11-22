// 2026-11-22 编辑器 overlay 语法高亮 spec：分词模型（editorOverlay.ts 纯函数直测）+
// 接线契约（读源码文本，configCenterDrawerContract 同款裁决——node:test 无浏览器/JSX
// 环境，渲染层「结构在不在」用源码断言锁住）。这层是「编辑器有语法高亮」的全部
// 前端镜像：分词判据与查看器单源、几何两侧同源、IME 无重影、超大配置降级。
//
// DOM 断言的形态说明：本仓无 DOM 测试设施（无 jsdom/happy-dom），「overlay 层存在/
// 与 textarea 同内容/分类类名命中」按仓内先例拆成两半——内容与类名由纯函数输出
// 断言（segments 拼接 === 原行、tone → cce-* 类名映射），存在与接线由源码契约断言。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import {
  EDITOR_LINE_HEIGHT,
  EDITOR_OVERLAY_MAX_LINES,
  editorSharedGeometry,
  tokenizeEditorDraft,
} from '../src/features/config-center/editorOverlay.ts';
import { stripComments } from './helpers/sourceText.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const readSrc = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
);
const editDrawer = readSrc('../src/features/config-center/ConfigEditDrawer.tsx');
const overlayComponent = readSrc('../src/features/config-center/EditorHighlightOverlay.tsx');
const overlayModel = readSrc('../src/features/config-center/editorOverlay.ts');
const css = fs.readFileSync(path.resolve(here, '../src/styles/config-center.css'), 'utf8');

/* ── 分词模型：判据与查看器同源，文本一字不改 ─────────────────────────── */

test('tokenizeEditorDraft：properties kv 行拆三段（key/eq/值三态），拼接还原原行', () => {
  const model = tokenizeEditorDraft('app.datasource.url=jdbc:mysql://h:3306/db\nretry.count=3\nssl.enabled=true', 'properties');
  assert.equal(model.degraded, false);
  const [urlLine, numLine, boolLine] = model.lines!;
  assert.deepEqual(urlLine.map((s) => s.tone), ['key', 'eq', 'val-string'], '字符串值行三段');
  assert.equal(urlLine.map((s) => s.text).join(''), 'app.datasource.url=jdbc:mysql://h:3306/db');
  assert.deepEqual(numLine.map((s) => s.tone), ['key', 'eq', 'val-number'], '数字值 → val-number');
  assert.deepEqual(boolLine.map((s) => s.tone), ['key', 'eq', 'val-boolean'], '布尔值 → val-boolean');
});

test('tokenizeEditorDraft：yaml 冒号分隔同样三段（separator=:），值空串不炸', () => {
  const model = tokenizeEditorDraft('server:\n  port: 8080', 'yaml');
  const [head, port] = model.lines!;
  assert.deepEqual(head.map((s) => s.tone), ['key', 'eq', 'val-string']);
  assert.equal(head.map((s) => s.text).join(''), 'server:');
  assert.deepEqual(port.map((s) => s.tone), ['key', 'eq', 'val-number']);
  assert.equal(port.map((s) => s.text).join(''), '  port: 8080', '前导空格保留在 key 段里');
});

test('tokenizeEditorDraft：注释行（# 与 ! 两种）整行单段 comment', () => {
  const model = tokenizeEditorDraft('# 分组注释\n! legacy bang comment', 'properties');
  assert.deepEqual(model.lines![0], [{ text: '# 分组注释', tone: 'comment' }]);
  assert.deepEqual(model.lines![1], [{ text: '! legacy bang comment', tone: 'comment' }]);
});

test('tokenizeEditorDraft：普通行（列表项/句子）单段 plain，不走 kv 拆段', () => {
  const model = tokenizeEditorDraft('- name: x\njust a sentence', 'yaml');
  assert.deepEqual(model.lines![0], [{ text: '- name: x', tone: 'plain' }]);
  assert.deepEqual(model.lines![1], [{ text: 'just a sentence', tone: 'plain' }]);
});

test('tokenizeEditorDraft：format=json 整文件走 JSON 四态分词', () => {
  const model = tokenizeEditorDraft('{"host": "db-1", "port": 3306, "ha": true}', 'json');
  const tones = model.lines![0].map((s) => s.tone);
  assert.ok(tones.includes('json-identifier'), '键名 → json-identifier');
  assert.ok(tones.includes('json-string'), '字符串值 → json-string');
  assert.ok(tones.includes('json-number'), '数字 → json-number');
  assert.ok(tones.includes('json-keyword'), 'true → json-keyword');
  assert.equal(model.lines![0].map((s) => s.text).join(''), '{"host": "db-1", "port": 3306, "ha": true}');
  // 同一内容在非 json format 下不得走 JSON 分词（分流真的依赖 format 参数）
  const asProps = tokenizeEditorDraft('{"host": "db-1"}', 'properties');
  assert.equal(asProps.lines![0].some((s) => s.tone.startsWith('json-')), false);
});

test('tokenizeEditorDraft：内容一致性——任意混合文本每行拼接 === 原行（textarea 同内容的前端判据）', () => {
  const draft = [
    '# 生产凭据（注释）',
    'spring.datasource.password=P@ss=word',
    'flag.on=TRUE',
    '',
    'timeout.ms=-30',
    'jdbc:mysql://host:3306/db',
  ].join('\n');
  const model = tokenizeEditorDraft(draft, 'properties');
  draft.split('\n').forEach((line, index) => {
    assert.equal(model.lines![index].map((s) => s.text).join(''), line, `第 ${index + 1} 行拼接必须与原行一致`);
  });
});

test('tokenizeEditorDraft：空草稿/空行的行数口径与 textarea 可视行一致', () => {
  assert.deepEqual(
    { n: tokenizeEditorDraft('', 'properties').lineCount, lines: tokenizeEditorDraft('', 'properties').lines!.length },
    { n: 1, lines: 1 },
    '空草稿仍是一行（textarea 光标可落在首行）',
  );
  assert.equal(tokenizeEditorDraft('a=1\n', 'properties').lineCount, 2, '尾随换行产生第二空行');
  assert.deepEqual(tokenizeEditorDraft('a=1\n', 'properties').lines![1], [{ text: '', tone: 'plain' }]);
});

test('tokenizeEditorDraft：超大配置降级——超阈值不分色（lines=null），阈值内不降', () => {
  const atLimit = Array.from({ length: EDITOR_OVERLAY_MAX_LINES }, (_, i) => `k${i}=v`).join('\n');
  const overLimit = Array.from({ length: EDITOR_OVERLAY_MAX_LINES + 1 }, (_, i) => `k${i}=v`).join('\n');
  const ok = tokenizeEditorDraft(atLimit, 'properties');
  assert.equal(ok.degraded, false, `恰好 ${EDITOR_OVERLAY_MAX_LINES} 行不降级`);
  const degraded = tokenizeEditorDraft(overLimit, 'properties');
  assert.equal(degraded.degraded, true, '超一行即降级');
  assert.equal(degraded.lines, null, '降级时不得输出分色段（只留纯文本 + 问题行背景）');
  assert.equal(degraded.lineCount, EDITOR_OVERLAY_MAX_LINES + 1);
});

/* ── 共享几何：textarea 与 overlay 同源生成的两态 ─────────────────────── */

test('editorSharedGeometry：软换行两态同步切换 white-space 与 overflow-wrap', () => {
  const wrapped = editorSharedGeometry(true);
  const nowrap = editorSharedGeometry(false);
  assert.equal(wrapped.whiteSpace, 'pre-wrap');
  assert.equal(wrapped.overflowWrap, 'break-word', 'Chrome textarea UA 默认 break-word，显式化对齐');
  assert.equal(nowrap.whiteSpace, 'pre');
  assert.equal(nowrap.overflowWrap, 'normal');
  // 两侧共同的钉死项：行高常量、等宽字体、tab、盒模型
  for (const geo of [wrapped, nowrap]) {
    assert.equal(geo.lineHeight, `${EDITOR_LINE_HEIGHT}px`);
    assert.equal(geo.fontFamily, 'var(--qh-mono)');
    assert.equal(geo.tabSize, 8);
    assert.equal(geo.boxSizing, 'border-box');
    assert.equal(geo.letterSpacing, 'normal');
  }
});

test('editorSharedGeometry：同参两次调用返回一致（两侧永不漂移的基线）', () => {
  assert.deepEqual(editorSharedGeometry(true), editorSharedGeometry(true));
  assert.deepEqual(editorSharedGeometry(false), editorSharedGeometry(false));
});

/* ── 性能：每键全量重分词的实测预算（编辑手感优先，<16ms 级） ──────────── */

test('性能：千行 properties/json 每键全量分词毫秒级（阈值放宽到 50ms 防 CI 慢机）', () => {
  const makeProps = () => Array.from({ length: 1000 }, (_, i) => {
    if (i % 10 === 0) return `# section ${i} 注释分组`;
    if (i % 10 === 9) return '';
    return `app.service.${i}.url=jdbc:mysql://host-${i}:3306/db_${i}?poolSize=${i}&timeout=${i * 3}`;
  }).join('\n');
  const makeJson = () => Array.from({ length: 1000 }, (_, i) =>
    `  "key_${i}": "value-${i}", "num": ${i}, "ok": ${i % 2 === 0}, "nested": {"a": [${i}, ${i + 1}]},`,
  ).join('\n');
  const bench = (draft: string, format: string) => {
    tokenizeEditorDraft(draft, format); // 预热（JIT/缓存）
    const runs: number[] = [];
    for (let r = 0; r < 20; r += 1) {
      const t0 = process.hrtime.bigint();
      tokenizeEditorDraft(draft, format);
      runs.push(Number(process.hrtime.bigint() - t0) / 1e6);
    }
    return { avg: runs.reduce((a, b) => a + b, 0) / runs.length, min: Math.min(...runs) };
  };
  const props = bench(makeProps(), 'properties');
  const json = bench(makeJson(), 'json');
  // eslint-disable-next-line no-console
  console.log(`[perf] tokenizeEditorDraft 1000 行 · properties avg=${props.avg.toFixed(2)}ms min=${props.min.toFixed(2)}ms · json avg=${json.avg.toFixed(2)}ms min=${json.min.toFixed(2)}ms（每键全量重算）`);
  assert.ok(props.avg < 50, `properties 千行分词 ${props.avg.toFixed(2)}ms 超预算`);
  assert.ok(json.avg < 50, `json 千行分词 ${json.avg.toFixed(2)}ms 超预算`);
});

/* ── 接线契约（读源码，防「顺手改掉」） ───────────────────────────────── */

test('契约：编辑抽屉挂 overlay 垫底层，六个 prop 传齐（draft/format/lineIssues/wrap/hidden/textareaRef）', () => {
  assert.match(
    editDrawer,
    /<EditorHighlightOverlay\s+draft=\{draft\}\s+format=\{format\}\s+lineIssues=\{lineTopIssue\}\s+wrap=\{wrapDraft\}\s+hidden=\{composing\}\s+textareaRef=\{textareaRef\}/,
    'overlay 挂载参数不全或被改名（lineIssues 必须与行号槽同一张 lineTopIssue 表）',
  );
});

test('契约：textarea 与 overlay 几何同源（editorSharedGeometry 生成 textarea 排版，wrap 两态同源切换）', () => {
  const textareaBlock = /<textarea[\s\S]*?\/>/.exec(editDrawer)?.[0] ?? '';
  assert.ok(textareaBlock, '编辑抽屉找不到 textarea');
  assert.match(textareaBlock, /\.\.\.editorSharedGeometry\(wrapDraft\)/, 'textarea 排版必须展开共享几何（不得手写字面量）');
  assert.match(textareaBlock, /wrap=\{wrapDraft \? 'soft' : 'off'\}/, 'textarea 软换行两态保留');
  assert.match(textareaBlock, /caretColor: 'var\(--qh-primary\)'/, '透明文字下光标色必须显式保留');
  assert.doesNotMatch(textareaBlock, /color:/, 'textarea 不得再手写 color（透明/IME 恢复由 cc-edit-area 类驱动）');
  assert.match(textareaBlock, /className=\{`cc-edit-area\$\{composing \? ' is-composing' : ''\}`\}/, 'IME 两态类切换接线');
  // overlay 组件侧同样展开共享几何（两侧同一函数 = 同源）
  assert.match(overlayComponent, /\.\.\.editorSharedGeometry\(wrap\)/, 'overlay pre 必须展开同一共享几何函数');
});

test('契约：IME 红线——compositionstart 收起 overlay / 恢复文字，compositionend 恢复', () => {
  assert.match(editDrawer, /onCompositionStart=\{\(\) => setComposing\(true\)\}/, 'compositionstart 未接线');
  assert.match(editDrawer, /onCompositionEnd=\{\(\) => setComposing\(false\)\}/, 'compositionend 未接线');
  assert.match(overlayComponent, /visibility: hidden \? 'hidden' : 'visible'/, 'overlay 必须以 visibility 收起（保持布局，不闪烁）');
});

test('契约：滚动同步在 overlay 组件内自持（scroll 监听 + ResizeObserver + 滚动条宽补偿）', () => {
  assert.match(overlayComponent, /pre\.scrollTop = area\.scrollTop;/, '缺 scrollTop 同步');
  assert.match(overlayComponent, /pre\.scrollLeft = area\.scrollLeft;/, '缺 scrollLeft 同步');
  assert.match(overlayComponent, /addEventListener\('scroll', sync\)/, '缺 textarea scroll 监听');
  assert.match(overlayComponent, /removeEventListener\('scroll', sync\)/, '缺监听清理（关抽屉防泄漏）');
  assert.match(overlayComponent, /new ResizeObserver\(sync\)/, '缺 resize 观察（拖高/滚动条出现消失时折行校准）');
  assert.match(overlayComponent, /observer\.disconnect\(\)/, '缺 ResizeObserver 清理');
  assert.match(overlayComponent, /style\.paddingRight = `\$\{EDITOR_PADDING_X \+ area\.offsetWidth - area\.clientWidth\}px`;/,
    '缺滚动条宽度补偿（软换行折行点会错位）');
  assert.match(overlayComponent, /pointerEvents: 'none'/, 'overlay 不得吃鼠标事件');
  assert.match(overlayComponent, /aria-hidden="true"/, 'overlay 对读屏隐藏（真文本在 textarea）');
  assert.match(overlayComponent, /tokenizeEditorDraft\(draft, format\)/, 'overlay 必须走分词纯函数');
});

test('契约：分词器复用不复制——editorOverlay.ts import 查看侧三个纯函数', () => {
  assert.match(
    overlayModel,
    /import \{ classifyConfigLine, configValueKind, jsonLineTokens \} from '\.\/configLineTokenize\.ts';/,
    '必须复用 configLineTokenize 的同一批分词函数，不得另写第二套行判断',
  );
});

test('契约：超大配置降级提示接线（行数超限 → 容器 title 说明，不静默变哑）', () => {
  assert.match(editDrawer, /overlayDegraded = draftLines\.length > EDITOR_OVERLAY_MAX_LINES;/, '降级判定缺失');
  assert.match(editDrawer, /title=\{overlayDegraded/, '降级时没有 title 提示');
});

test('契约：既有滚动/行号联动保留——textarea onScroll 仍同步行号槽', () => {
  assert.match(editDrawer, /gutterRef\.current\.scrollTop = event\.currentTarget\.scrollTop;/, '行号槽滚动同步被改动');
});

/* ── CSS：透明文字/选区/分色类，色同源且字宽恒定 ──────────────────────── */

test('CSS：textarea 透明文字 + IME 恢复 + 选区可见（::selection 有底有字）', () => {
  assert.match(css, /\.cc-edit-area\{color:transparent\}/, '透明文字规则缺失');
  assert.match(css, /\.cc-edit-area\.is-composing\{color:var\(--qh-text\)\}/, 'IME 合成中恢复不透明文字的规则缺失');
  const selection = /\.cc-edit-area::selection\{[^}]*\}/.exec(css)?.[0] ?? '';
  assert.match(selection, /background:/, '选区无底色（透明文字下选区不可见）');
  assert.match(selection, /color:/, '选区无字色（选中内容不可读）');
});

test('CSS：cce-* 分色类色值与查看器同源（同一批令牌），且规则体不得改变字宽', () => {
  const expect: Record<string, string> = {
    '.cce-comment': 'var(--infra-text-tertiary)',
    '.cce-key': 'var(--qh-text)',
    '.cce-eq': 'var(--infra-text-tertiary)',
    '.cce-val-string': 'var(--qh-primary)',
    '.cce-val-boolean': 'var(--infra-code-type)',
    '.cce-val-number': 'var(--infra-code-string)',
    '.cce-json-identifier': 'var(--qh-info)',
    '.cce-json-string': 'var(--qh-code-string)',
    '.cce-json-number': 'var(--qh-warning)',
    '.cce-json-keyword': 'var(--qh-primary)',
  };
  for (const [cls, color] of Object.entries(expect)) {
    const rule = new RegExp(`${cls.replace('.', '\\.')}\\{[^}]*\\}`).exec(css)?.[0] ?? '';
    assert.ok(rule, `${cls} 规则缺失`);
    assert.ok(rule.includes(color), `${cls} 色值必须同源 ${color}`);
    // 字宽红线：font-weight/font-style/letter-spacing/font-size 任何一项都会让 overlay
    // 与 textarea 错位（查看器 .cc-line.is-comment 的 500 字重就是不能复制的原因）
    assert.doesNotMatch(rule, /font-weight|font-style|letter-spacing|font-size|font-family/, `${cls} 改变了字宽相关属性——overlay 错位灾难`);
  }
  // 问题行背景档：与问题面板三色同源（error/warn 柔底；行号槽标色照旧不双标）
  assert.match(css, /\.cce-line\.is-error\{background:var\(--qh-error-bg\)\}/);
  assert.match(css, /\.cce-line\.is-warn\{background:var\(--qh-warning-bg\)\}/);
  assert.match(css, /\.cce-line\{display:block\}/, '行块化缺失（问题行背景与空行高都依赖它）');
});
