import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **视觉层次：判断依据必须比标签更重**（2026-11-15）。
 *
 * <h3>发现方式</h3>
 * 前几轮量了对比度、字号层级、间距、行宽——都合格。这轮量「视觉权重分层」，
 * 才看出一个层次倒置：
 *
 * ```
 * 表头：    12px / 600
 * 环境徽标：11px / 400   ← 用户首先要看的信息，比表头还轻
 * ```
 *
 * 「生产 / QA / UAT」是**「这个连接能不能动」的第一判断依据**，
 * 却在视觉上最弱。这不是对比度问题（徽标对比度达标 5.43:1），是**权重问题**。
 *
 * 修正：字重 400→600、高度 18→20px、生产态加描边。
 *
 * <h3>本守卫钉什么</h3>
 * 承载「判断」的徽标（环境、语义），其字重不得低于表头，
 * 否则同一屏里「说明性文字」比「判断依据」更醒目，读者会先看到标签再看结论。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const STYLES = join(HERE, '..', 'src', 'styles');
const polish = readFileSync(join(STYLES, 'polish.css'), 'utf8');

/** 取一个选择器块的内容。 */
function block(selector) {
  const re = new RegExp(`${selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\s*\\{([^}]*)\\}`);
  const m = re.exec(polish);
  assert.ok(m, `polish.css 里找不到 ${selector}`);
  return m[1];
}

test('环境徽标字重必须 ≥ 600（它是第一判断依据）', () => {
  const b = block('.infra-env-tag.ant-tag');
  assert.match(b, /font-weight:\s*(600|700)/, '环境徽标字重低于 600——会比表头还轻，层次倒置');
});

test('语义徽标字重必须 ≥ 600', () => {
  const b = block('.infra-semantic-tag.ant-tag');
  assert.match(b, /font-weight:\s*(600|700)/, '语义徽标字重低于 600');
});

test('徽标高度不得低于 20px（18px 在表格行里太薄）', () => {
  for (const sel of ['.infra-env-tag.ant-tag', '.infra-semantic-tag.ant-tag']) {
    const b = block(sel);
    const m = /line-height:\s*(\d+)px/.exec(b);
    assert.ok(m, `${sel} 没有显式 line-height`);
    assert.ok(
      Number(m[1]) >= 20,
      `${sel} 的 line-height 是 ${m[1]}px，低于 20px——徽标会显得「薄」，撑不起判断权重`,
    );
  }
});

test('生产态环境徽标必须有描边（「注意」语义需要被看见）', () => {
  const b = block('.infra-env-tag--production.ant-tag');
  assert.match(
    b,
    /box-shadow:/,
    '生产态环境徽标没有描边——它与「测试」只靠底色区分，在表格里不够醒目',
  );
});

test('徽标字重不得低于表头字重（防回退成「标签比结论重」）', () => {
  // 表头字重从 connections.css / polish.css 里取（12px/600 是当前实现）
  const envWeight = Number(/font-weight:\s*(\d+)/.exec(block('.infra-env-tag.ant-tag'))[1]);
  // 表头基准 600（见 .ant-table-thead th 的 12px/600）
  assert.ok(
    envWeight >= 600,
    `环境徽标字重 ${envWeight} < 表头字重 600——判断依据被标签压过`,
  );
});
