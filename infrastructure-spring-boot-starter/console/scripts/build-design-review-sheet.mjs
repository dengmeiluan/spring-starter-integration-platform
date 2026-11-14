import { writeFileSync, mkdirSync, readFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import path from 'node:path';

/**
 * 设计评审图册（零依赖）：把 design-review 的 24 张图拼成一张联系表（contact sheet）
 * + 一个 Markdown 索引，供人工一眼过一遍、也便于贴进 PR 描述。
 *
 * 为什么需要它：24 张图逐张点开是评审里最贵的动作。联系表把「四面 × 三档 × 亮暗」
 * 压成一张可整屏浏览的图，缺图 / 截断 / 溢出会在一眼之内暴露。
 *
 * 用法：node scripts/build-design-review-sheet.mjs [.design-review]
 * 产物：<dir>/contact-sheet.png（不覆盖原始截图）+ <dir>/review-index.md
 */
const DIR = process.argv[2] || '.design-review';
const ROUTES = [
  ['connections', '连接中心'],
  ['resources', '资源中心'],
  ['links', '平台链接'],
  ['sources', '接入与规则'],
  // 2026-11-13：取证器加了这两面，联系表必须同步——否则联系表里永远缺两行，
  // 评审时看成「这两面没问题」，实际是根本没拼进来。
  ['config-center', '服务配置'],
  ['mcp', 'MCP 工具面'],
];
const WIDTHS = [1440, 1024, 390];
const THEMES = ['light', 'dark'];
const SCALE = 0.25;      // 1440 缩到 360 宽
const GAP = 12;
const HEADER = 26;
const PAD = 16;

const manifestPath = path.join(DIR, 'manifest.json');
let manifest = null;
try {
  manifest = JSON.parse(readFileSync(manifestPath, 'utf8'));
} catch {
  // 联系表不依赖 manifest：缺了照样能拼，只是索引里没有几何断言
}

const shots = [];
for (const [key, label] of ROUTES) {
  for (const width of WIDTHS) {
    for (const theme of THEMES) {
      shots.push({ key, label, width, theme, file: path.join(DIR, `${key}-${width}-${theme}.png`) });
    }
  }
}

const cellW = Math.round(1440 * SCALE);
const cellH = Math.round(900 * SCALE);
const cols = THEMES.length * WIDTHS.length;      // 6 列（三档 × 亮暗）
const rows = ROUTES.length;

const px = (value) => Math.max(0, Math.round(value));
const sheetW = PAD * 2 + cols * cellW + (cols - 1) * GAP;
const sheetH = PAD * 2 + rows * (HEADER + cellH) + (rows - 1) * GAP;

// 用最小 PNG 编码（无第三方依赖）：SVG 转 PNG 需要浏览器，这里直接让 Python/Pillow
// 做合成——node 只负责产出「指令清单」，避免在仓里引入图像库依赖。
const spec = {
  sheet: { width: sheetW, height: sheetH, background: '#0f1418' },
  header: { height: HEADER, color: '#e6efec', fontSize: 13, padding: PAD, gap: GAP },
  cells: shots.map((shot, index) => ({
    file: shot.file,
    label: `${shot.label} · ${shot.width} · ${shot.theme}`,
    x: PAD + (index % cols) * (cellW + GAP),
    y: PAD + Math.floor(index / cols) * (HEADER + cellH + GAP) + HEADER,
    width: cellW,
    height: cellH,
  })),
};

mkdirSync(DIR, { recursive: true });
const specPath = path.join(DIR, 'contact-sheet.spec.json');
writeFileSync(specPath, `${JSON.stringify(spec, null, 2)}\n`);

// Markdown 索引：每张图一行，带几何断言（有 manifest 时）
const geometryOf = (file) => {
  const entry = manifest?.shots?.find((item) => item.file === path.basename(file));
  if (!entry) return '—';
  return `band ${entry.bandHeight ?? '—'}px · row ${entry.rowHeight ?? '—'}px · 读数 ${entry.readoutRows ?? '—'} 行`
    + (entry.horizontalOverflow ? ' · ⚠ 横向溢出' : '');
};
const index = [
  '# 设计评审索引',
  '',
  `生成时间：${manifest?.generatedAt || new Date().toISOString()}`,
  '',
  '| 面 | 视口 | 主题 | 几何断言 | 文件 |',
  '|---|---|---|---|---|',
  ...shots.map((shot) => (
    `| ${shot.label} | ${shot.width} | ${shot.theme} | ${geometryOf(shot.file)} | \`${shot.file}\` |`
  )),
  '',
  `共 ${shots.length} 张；联系表：\`contact-sheet.png\`（由 ${'`'}npm run design-review:sheet${'`'} 合成）。`,
].join('\n');
writeFileSync(path.join(DIR, 'review-index.md'), `${index}\n`);

console.log(`spec: ${specPath} (${sheetW}x${sheetH})`);
console.log(`index: ${path.join(DIR, 'review-index.md')}`);

// 若环境提供了 Python + Pillow，顺手合成联系表（缺失则只产出 spec 与索引，不失败）
try {
  const python = process.env.DESIGN_REVIEW_PYTHON || 'python';
  execFileSync(python, [
    path.join(path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1')), 'build_contact_sheet.py'),
    specPath,
    DIR,
  ], { stdio: 'inherit' });
} catch (error) {
  console.log('（未找到 Pillow/python：仅产出 spec 与索引；联系表可在有 Pillow 的环境重跑）');
}
