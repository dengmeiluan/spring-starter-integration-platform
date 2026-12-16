import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { typeTone, typeTagProps, type TypeTone } from '../src/features/shared/typeTone.ts';

/**
 * R160 视觉分层（工蚁A2）的机械守卫——用户原话：「扁平化不代表所有信息没有
 * 高亮区分，例如属性定义，元数据区分，键值配置」。
 *
 * 三层单源消费链，每层都有守卫：
 *   ① 档位映射：typeTone() 纯函数（本文件 §1——每类型档断言稳定映射）；
 *   ② CSS 单源：polish.css 的 .infra-type-tag[data-tone=...]（§2）；
 *   ③ 色值单源：tokens.ts 的 --infra-type-* 四对（designTokenContracts
 *      的类型色 token 守卫钉存在性 + 同源性，tokens.css 逐字节同步由既有守卫钉）。
 * 另收编 P0 两处 tone 丢弃/全灰修复的消费面契约（§3）。
 */
const polish = readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8').replace(/\r\n/g, '\n');

// ── §1 typeTone 纯函数：每类型档断言稳定映射 ─────────────────────────────

test('typeTone：字符串族恒映射 string 档（大小写不敏感、精度括号剥落）', () => {
  for (const value of ['STRING', 'string', 'String', 'VARCHAR', 'varchar(64)', 'CHAR', 'TEXT', 'KEYWORD']) {
    assert.equal(typeTone(value), 'string', `「${value}」应映射 string 档——字符串族跨页恒同色`);
  }
});

test('typeTone：数值族恒映射 number 档（int/integer/numeric/decimal/float…）', () => {
  for (const value of ['INT', 'INTEGER', 'BIGINT', 'SMALLINT', 'LONG', 'NUMBER', 'NUMERIC', 'DECIMAL', 'decimal(10,2)', 'FLOAT', 'DOUBLE']) {
    assert.equal(typeTone(value), 'number', `「${value}」应映射 number 档`);
  }
});

test('typeTone：时间族恒映射 datetime 档', () => {
  for (const value of ['DATE', 'TIME', 'DATETIME', 'TIMESTAMP', 'timestamp']) {
    assert.equal(typeTone(value), 'datetime', `「${value}」应映射 datetime 档`);
  }
});

test('typeTone：布尔族恒映射 boolean 档', () => {
  for (const value of ['BOOL', 'BOOLEAN', 'boolean']) {
    assert.equal(typeTone(value), 'boolean', `「${value}」应映射 boolean 档`);
  }
});

test('typeTone：未知/空类型回 neutral 中性档——不占彩色档，防随手给新类型塞颜色', () => {
  for (const value of ['OBJECT', 'JSON', 'GEO_POINT', 'array<int>', '  ', '', null, undefined]) {
    assert.equal(typeTone(value as string | null | undefined), 'neutral', `「${value}」应回 neutral 档`);
  }
});

test('typeTone：同值多次调用映射稳定（类型=身份，跨页恒同色的函数侧保证）', () => {
  const first = typeTone('VARCHAR(255)');
  for (let i = 0; i < 3; i += 1) {
    assert.equal(typeTone('varchar(255)'), first, '同一类型名重复求值必须同档');
  }
});

test('typeTagProps：展开即得单源类名与档位属性（消费点不自建映射表）', () => {
  assert.deepEqual(typeTagProps('INT'), { className: 'infra-type-tag', 'data-tone': 'number' });
  assert.deepEqual(typeTagProps('未知型'), { className: 'infra-type-tag', 'data-tone': 'neutral' });
  const tones: TypeTone[] = ['string', 'number', 'datetime', 'boolean', 'neutral'];
  assert.equal(tones.length, 5, '档位固定五档——新增档位必须同步 polish.css 与本 spec');
});

// ── §2 CSS 单源类与全局基线 ─────────────────────────────────────────────

test('.infra-type-tag 单源类：四彩色档 + neutral 兜底全部就位，色值只走 --infra-type-* token', () => {
  assert.match(polish, /\.infra-type-tag\s*\{/, '缺 .infra-type-tag 基类（mono 小签形态）');
  assert.match(polish, /\.infra-type-tag\s*\{[^}]*var\(--qh-muted-bg\)/, 'neutral 兜底应复用 muted-bg 柔底');
  for (const tone of ['string', 'number', 'datetime', 'boolean']) {
    const rule = new RegExp(`\\.infra-type-tag\\[data-tone='${tone}'\\]\\s*\\{[^}]*\\}`);
    assert.match(polish, rule, `缺 [data-tone='${tone}'] 档——typeTone 的输出必须有对应 CSS`);
    assert.match(
      polish,
      new RegExp(`\\.infra-type-tag\\[data-tone='${tone}'\\]\\s*\\{[^}]*var\\(--infra-type-${tone}\\)[^}]*var\\(--infra-type-${tone}-bg\\)`),
      `[data-tone='${tone}'] 档必须字色/底色都走 --infra-type-${tone}(-bg) token——不许在 CSS 里长出色值`,
    );
  }
});

test('tabular-nums 全局基线：高频数值容器收敛一条规则（不靠逐点补漏）', () => {
  const block = /\.infra-readout-value,\s*\n\.infra-readout-note,[\s\S]*?\{[^}]*font-variant-numeric:\s*tabular-nums;\s*\}/.exec(polish);
  assert.ok(block, '缺 tabular-nums 基线规则（对标 ES theme.css 的 .num/.pill/.chip 收敛）');
  for (const container of ['.infra-panel-cell', '.infra-tsb-count', '.infra-code-chip']) {
    assert.ok(block[0].includes(container), `基线规则漏了数值容器 ${container}——跳字回归只能靠肉眼发现`);
  }
});

test('裸 mark 全站兜底：background/color 走 --qh-mark-* token 对', () => {
  const rule = /(^|\n)mark\s*\{[^}]*\}/.exec(polish);
  assert.ok(rule, '缺裸 mark 兜底规则——未覆盖的新消费点会吃浏览器 UA 默认黄底');
  assert.match(rule[0], /color:\s*var\(--qh-mark-text\)/, 'mark 兜底字色必须走 --qh-mark-text');
  assert.match(rule[0], /background:\s*var\(--qh-mark-bg\)/, 'mark 兜底底色必须走 --qh-mark-bg');
});

// ── §3 P0 消费面契约（tone 丢弃 / 逐源全灰 / 裸 Tag 收编） ────────────────

test('CopyDiagnosticsModal：键值两段渲染 + tone 分色，纯文本导出（\\n 文本节点）不丢', () => {
  const source = readFileSync(new URL('../src/components/CopyDiagnosticsModal.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
  assert.match(source, /infra-copy-diag-key/, '诊断步骤键未走 secondary 档键段');
  assert.match(source, /infra-copy-diag-val/, '诊断步骤值未走 500 字重值段');
  assert.match(source, /data-tone=\{step\.tone \?\? 'info'\}/, 'ProbeStep.tone 被丢弃——ok/bad/info 分色链断了');
  assert.match(source, /\{'\\n'\}/, '行尾缺显式 \\n 文本节点——原生选中复制的纯文本导出会挤成一行');
  assert.match(polish, /\.infra-copy-diag-line\[data-tone='ok'\][^{]*\{[^}]*var\(--qh-success\)/, 'ok 档未走 success 语义色');
  assert.match(polish, /\.infra-copy-diag-line\[data-tone='bad'\][^{]*\{[^}]*var\(--qh-error\)/, 'bad 档未走 error 语义色');
});

test('ScanTimeline：手动刷新快照逐源结果走 StatusDot 圆点族，失败原因 hint 挂 title', () => {
  const source = readFileSync(new URL('../src/features/resource-locator/ScanTimeline.tsx', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
  // 2026-12-02 单源：逐源点只算档位（COMPLETED→ok / FAILED→err / 其余灰档），渲染走共享 StatusDot
  assert.match(source, /outcome\.status === 'COMPLETED'\s*\n?\s*\?\s*'ok'/, '逐源成功未落 ok 档（与 ScanStatusBadge 同语言）');
  assert.match(source, /outcome\.status === 'FAILED' \? 'err' : undefined/, '逐源失败未落 err 档');
  assert.match(source, /<StatusDot tone=\{dotTone\} \/>/, '逐源点未走共享 StatusDot');
  assert.match(source, /title=\{failure \? `\$\{failure\.label\}——\$\{failure\.hint\}` : undefined\}/, '失败原因的完整 hint 未挂 title');
  assert.match(source, /sourceOutcomeStatusText\(outcome\.status\)/, '状态词面渲染被改——scanTimelineTests 同款断言');
});

test('ConnectionsPage：已检测字段名收编 infra-code-chip，裸 antd Tag 退役', () => {
  const source = connectionsImplementationSource().replace(/\r\n/g, '\n');
  assert.match(
    source,
    /observedFieldNames\.map\(\(field\) => \(\s*<span key=\{field\} className="infra-code-chip">\{field\}<\/span>/,
    '配置键名未收编 .infra-code-chip（机器串读法单源）',
  );
  assert.doesNotMatch(source, /<Tag\b/, '仍有裸 antd Tag——本页清点后应为 0（状态语义走 SemanticTag）');
});
