// 表格密度切换单源守卫（2026-12-02 收编）。
//
// <h3>为什么要守卫</h3> 同一职责「选行高三档（紧凑/标准/宽松）」曾有两套控件：
// 连接中心是图标钮 + Dropdown（工具栏挤），资源中心是 Segmented 三档（工具栏宽）——
// 选项映射、当前档 Tooltip、aria-label 各写一遍。DENSITIES 数据源虽是同一个，
// 但控件层两套意味着样式/无障碍/交互细节会各自漂移。现统一为
// features/tableDensitySwitch.tsx 的 DensitySwitch：一组件两形态（icon / segmented），
// 选项映射与无障碍名只有一份。
//
// <h3>判据</h3>
// ① 全源扫描：`DENSITIES.map(` 只许出现在 tableDensitySwitch.tsx（选项映射的所在地）；
//    `aria-label="表格密度"` 字面量只许出现在该组件（aria 名走 DENSITY_SWITCH_ARIA_LABEL）。
// ② 两宿主必须接线同一组件：连接中心 variant="icon"、资源中心默认 segmented。
// ③ 负控（历史留档）：手写 DENSITIES.map 的临时文件会被咬。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(here, '../src');
const read = (rel: string) => stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));

function listSources(): string[] {
  return fs.readdirSync(SRC, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx?$/.test(p) && !p.endsWith('.d.ts'));
}

test('密度选项映射单源：DENSITIES.map / "表格密度" aria 只许在 tableDensitySwitch.tsx', () => {
  const offenders: string[] = [];
  for (const rel of listSources()) {
    if (rel === 'features/tableDensitySwitch.tsx') {
      continue;
    }
    const src = read(rel);
    if (/DENSITIES\.map\(/.test(src)) {
      offenders.push(`${rel}（DENSITIES.map）`);
    }
    if (/aria-label="表格密度"/.test(src)) {
      offenders.push(`${rel}（报表密度 aria 字面量）`);
    }
  }
  assert.deepEqual(
    offenders, [],
    `密度切换出现第二套控件（改用 features/tableDensitySwitch 的 DensitySwitch）：${offenders.join('; ')}`,
  );
});

test('两宿主接线同一组件：连接中心 icon 形态、资源中心 segmented 形态', () => {
  const connections = read('features/connections/ConnectionListControls.tsx');
  assert.match(
    connections,
    /<DensitySwitch variant="icon" value=\{tablePrefs\.density\} onChange=\{applyTableDensity\} \/>/,
    '连接中心密度必须走 DensitySwitch icon 形态',
  );
  const resources = resourceLocatorImplementationSource();
  assert.match(
    resources,
    /<DensitySwitch value=\{tablePrefs\.density\} onChange=\{applyTableDensity\} \/>/,
    '资源中心密度必须走 DensitySwitch（segmented 默认形态）',
  );
});

test('组件契约：两形态共用 DENSITY_SWITCH_ARIA_LABEL 与同一选项源', () => {
  const src = read('features/tableDensitySwitch.tsx');
  assert.match(src, /export const DENSITY_SWITCH_ARIA_LABEL = '表格密度';/, 'aria 名单源导出缺失');
  assert.match(src, /const SEGMENT_OPTIONS = DENSITIES\.map\(/, 'segmented 选项未从 DENSITIES 派生');
  assert.match(src, /const MENU_ITEMS = DENSITIES\.map\(/, 'icon 菜单项未从 DENSITIES 派生');
  assert.equal(
    (src.match(/aria-label=\{DENSITY_SWITCH_ARIA_LABEL\}/g) ?? []).length, 2,
    '两个形态都必须挂同一个 aria 名',
  );
});
