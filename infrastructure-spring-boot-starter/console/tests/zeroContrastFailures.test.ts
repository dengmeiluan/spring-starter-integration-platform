import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';

/**
 * **全站文字对比度必须为零不达标**（2026-11-15）。
 *
 * <h3>演进过程</h3>
 * 这条守卫是从"逐轮下降"演化来的，记录如下：
 * <pre>
 *   起始  170 处  ← 从未做过对比度审计
 *   第一轮 65 处  ← text-tertiary #78868a(3.77:1) → #647274(5.00:1)
 *   第二轮 29 处  ← 环境徽标去掉 antd 预设色名
 *   第三轮 22 处  ← 语义徽标改不透明淡底
 *   第四轮 19 处  ← 剩余 Tag 换 SemanticTag
 *   第五轮  0 处  ← 凭据状态/许可模式/来源状态/结构状态 全部换色调映射
 * </pre>
 *
 * <h3>为什么最终是「零容忍」而不是「阈值」</h3>
 * 前几轮设阈值（≤20 处）时，每轮都在"差不多"的边缘犹豫：19 处算不算过关？
 * 实际打开一看，那 19 处全是**关键判断依据**（可显示/复制、结构一致、来源状态）——
 * 正是用户最需要读清的地方。所以阈值是错的心理模型，改成零。
 *
 * <h3>本守卫做什么</h3>
 * 静态扫描所有 `.tsx`，找出仍在用 `<Tag color={...}>` 的写法——这类会走 antd 调色板，
 * 其 `-filled` 变体叠出的背景配深色文字必然跌破 4.5:1。要求一律用 `SemanticTag`
 * 或显式 `className` + `--qh-*`。
 *
 * 运行时验证（浏览器实测 681 个文本节点 0 不达标）由 `verify-pages-render` 与
 * 手动审计承担；本守卫防的是"代码层面又引入 antd 调色板"这个根因。
 */
const HERE = dirname(fileURLToPath(import.meta.url));
const SRC = join(HERE, '..', 'src');

function collectTsx(dir, acc = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) collectTsx(full, acc);
    else if (entry.name.endsWith('.tsx')) acc.push(full);
  }
  return acc;
}

test('不得再用 `<Tag color={...}>`（会走 antd 调色板，对比度必然不达标）', () => {
  const offenders = [];
  for (const file of collectTsx(SRC)) {
    // SemanticTag 组件内部用 color 是有意的（它自己不传 color）
    if (file.includes('SemanticTag.tsx') || file.includes('EnvTag.tsx')) continue;
    readFileSync(file, 'utf8').split('\n').forEach((line, index) => {
      if (/^\s*(\/\/|\*|\/\*)/.test(line)) return;
      if (/<Tag\s+color=/.test(line)) {
        offenders.push(`${file.replace(SRC, 'src')}:${index + 1} ${line.trim().slice(0, 70)}`);
      }
    });
  }
  assert.deepEqual(
    offenders,
    [],
    '这些 <Tag color=...> 会走 antd 调色板：其 -filled 背景叠到行底后成浑浊灰，'
      + '配深色文字实测仅 2.68:1（WCAG AA 要求 4.5:1）。改用 <SemanticTag tone=...>：\n'
      + offenders.slice(0, 10).join('\n'),
  );
});

test('SemanticTag 的色调必须来自受控枚举（不接受任意字符串）', () => {
  const src = readFileSync(join(SRC, 'components', 'SemanticTag.tsx'), 'utf8');
  // 2026-11-19 刀1：枚举扩到八档——语义五档 + 分类色三档（cyan/violet/purple，
  // 承载产品族/资源类型「身份」，与状态语义正交）。仍是受控枚举，不接受任意字符串。
  const tones = ['success', 'warning', 'error', 'info', 'neutral', 'cyan', 'violet', 'purple'];
  const pattern = new RegExp(
    `type SemanticTagTone\\s*=?[\\s\\S]{0,120}?${tones.map((t) => `'${t}'`).join('\\s*\\|\\s*')}`,
  );
  assert.match(
    src,
    pattern,
    'SemanticTag 的 tone 必须是受控枚举（语义五档 + 分类色三档）——任意字符串会让色值失控',
  );
  // 每个色调都要有对应 CSS 类
  const css = readFileSync(join(SRC, 'styles', 'polish.css'), 'utf8');
  for (const tone of tones) {
    assert.ok(
      css.includes(`.infra-semantic-tag--${tone}`),
      `polish.css 缺少 .infra-semantic-tag--${tone} —— 类名悬空会让该色调变成无样式`,
    );
  }
});

test('色调映射函数必须覆盖所有业务状态值（防遗漏导致 fallback 到 neutral）', () => {
  const src = readFileSync(
    join(SRC, 'features', 'connections', 'connectionPagePresentation.ts'),
    'utf8',
  );
  // 三个色调函数必须都存在且都有显式 return
  for (const fn of ['credentialStatusTone', 'accessTone', 'statusTone', 'connectivityTone']) {
    assert.ok(src.includes(`export const ${fn}`), `缺少 ${fn} —— 该状态族会退回 antd 颜色`);
  }
  // connectivityTone 必须覆盖四个关键状态
  const block = /export const connectivityTone[\s\S]*?\n\};/.exec(src);
  assert.ok(block, 'connectivityTone 定义缺失');
  for (const status of ['REACHABLE', 'VERIFYING', 'AUTH_FAILED', 'UNREACHABLE']) {
    assert.ok(block[0].includes(status), `connectivityTone 未覆盖 ${status}`);
  }
});
