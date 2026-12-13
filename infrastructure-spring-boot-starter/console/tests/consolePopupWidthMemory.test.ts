// R117 尾批契约：五个固定宽弹层的宽度记忆接线 + Redis 探活结果 tone 化。
//
// 2026-11-21 P3 债清偿：档位解析抽 copyDiagSize.ts（纯 .ts，两侧 runner 都能静态
// import）后，本文件不再需要按 VITEST 环境变量分派 runner——裸 node:test 测试体
// vitest 也认（只有 suite 不认），与仓库其他测试文件同构。tsx 源码断言依旧走
// readFileSync + stripComments（仓库守卫范式，node 原生 runner 只剥类型不转 JSX）。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import test from 'node:test';
import { PREF_KEYS } from '../src/features/prefsKeys.ts';
import { redisKeyProbePresentation } from '../src/features/connections/connectionCapabilities.ts';
import { formatDuration } from '../src/utils/datetime.ts';
import { COPY_DIAG_WIDTHS, resolveCopyDiagSize } from '../src/components/copyDiagSize.ts';
import { stripComments } from './helpers/sourceText.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const srcOf = (relative: string) => stripComments(readFileSync(path.resolve(here, relative), 'utf8'));

/** 四个走 ConsoleDrawer 拖拽记忆的弹层：文件 → 偏好键 + 默认宽。 */
const RESIZABLE_POPUPS = [
  {
    file: '../src/features/connections/FieldCopyDrawer.tsx',
    key: 'infra.connections.fieldCopyDrawer.width.v1',
    defaultWidth: 'defaultWidth="min(520px, 100vw)"',
  },
  {
    file: '../src/features/connections/RedisProbeDrawer.tsx',
    key: 'infra.connections.redisProbeDrawer.width.v1',
    defaultWidth: 'defaultWidth="min(520px, 100vw)"',
  },
  {
    file: '../src/components/ManualCopyDrawer.tsx',
    key: 'infra.app.manualCopyDrawer.width.v1',
    defaultWidth: 'defaultWidth="min(520px, 100vw)"',
  },
  {
    file: '../src/components/HotkeyPanel.tsx',
    key: 'infra.app.hotkeyPanel.width.v1',
    defaultWidth: 'defaultWidth="min(380px, 100vw)"',
  },
] as const;

test('四个弹层：ConsoleDrawer 拖拽记忆三件套接线（键字面量/默认宽/共享左缘手柄与双击复位）', () => {
  const consoleDrawer = srcOf('../src/components/ConsoleDrawer.tsx');
  assert.ok(consoleDrawer.includes('useResizableDrawer('), 'ConsoleDrawer 未接 useResizableDrawer');
  assert.ok(
    consoleDrawer.includes('<DrawerResizeHandle onMouseDown={startDrawerResize} onDoubleClick={resetDrawerWidth} />'),
    'ConsoleDrawer 缺统一左缘拖拽手柄与双击复位',
  );
  for (const popup of RESIZABLE_POPUPS) {
    const source = srcOf(popup.file);
    assert.ok(
      source.includes('<ConsoleDrawer'),
      `${popup.file} 未走唯一抽屉外壳 ConsoleDrawer`,
    );
    assert.ok(
      source.includes(`storageKey="${popup.key}"`),
      `${popup.file} 未传 storageKey="${popup.key}"`,
    );
    assert.ok(
      source.includes(popup.defaultWidth),
      `${popup.file} 缺默认宽 ${popup.defaultWidth}`,
    );
  }
});

test('宽度记忆持久化：五个新键全部登记 prefsKeys，setItem 由 hook/组件单一炮位承担', () => {
  const registered = new Set(PREF_KEYS.map((entry) => entry.key));
  for (const popup of RESIZABLE_POPUPS) {
    assert.ok(registered.has(popup.key), `${popup.key} 未登记进 prefsKeys`);
  }
  assert.ok(registered.has('infra.app.copyDiagModal.size.v1'), '复制诊断档位键未登记 prefsKeys');
  // 持久化写入在 hook 内单点完成（松手 setItem(storageKey)）——消费方不自建第二套
  const hook = srcOf('../src/hooks/useResizableDrawer.ts');
  assert.ok(hook.includes('localStorage.setItem(storageKey'), 'hook 应承担宽度写入持久化');
});

test('copyDiagSize：三档宽度解析纯函数（默认 S/M、L 记忆/坏存量回 S）', () => {
  // 2026-11-21 P3 债清偿：纯函数抽出 tsx 后静态 import 直测，vitest 逃生门/t.skip 删除
  assert.equal(resolveCopyDiagSize('S'), 'S');
  assert.equal(resolveCopyDiagSize('M'), 'M');
  assert.equal(resolveCopyDiagSize('L'), 'L');
  assert.equal(resolveCopyDiagSize(null), 'S', '空存量回默认档');
  assert.equal(resolveCopyDiagSize('garbage'), 'S', '坏存量回默认档');
  assert.equal(COPY_DIAG_WIDTHS.S, 560, 'S 档保持原固定宽 560');
  assert.ok(COPY_DIAG_WIDTHS.M > COPY_DIAG_WIDTHS.S, 'M 档应宽于 S 档');
  assert.ok(COPY_DIAG_WIDTHS.L > COPY_DIAG_WIDTHS.M, 'L 档应宽于 M 档');
});

test('CopyDiagnosticsModal：档位切换写 localStorage、Modal 宽度消费档位值（Modal 形态不接 Drawer 专用 hook）', () => {
  const source = srcOf('../src/components/CopyDiagnosticsModal.tsx');
  assert.ok(!source.includes('useResizableDrawer'), 'Modal 形态不应接 Drawer 右贴几何专用 hook');
  assert.ok(
    source.includes('localStorage.setItem(COPY_DIAG_SIZE_KEY'),
    '档位切换应写 localStorage 持久化',
  );
  assert.ok(
    source.includes('COPY_DIAG_WIDTHS[size]'),
    'Modal width 应消费当前档位值',
  );
  assert.ok(source.includes('100vw'), '窄视口钳制纪律应保持');
});

test('CopyDiagnosticsModal：报告区展开出口（260→780 会话态，钮在 pre 外，关窗收复，不新增持久键）', () => {
  // 2026-11-22 固定 maxHeight 补展开出口（palette/克隆清单判例同构）——诊断文本
  // 要完整审读的场景（截图取证前逐行核对），260px 内滚不够用。
  const source = srcOf('../src/components/CopyDiagnosticsModal.tsx');
  // 阈值常量：≤12 行 260px 装得下（12px 字号 ×1.6 行高），开关是噪点
  assert.ok(source.includes('const COPY_DIAG_EXPAND_THRESHOLD = 12;'), '缺展开阈值常量');
  // 展开类拼接（CSS 侧 .infra-copy-diag-report-expanded 定义上限）
  assert.ok(
    source.includes("'infra-copy-diag-report infra-copy-diag-report-expanded'"),
    '展开态应追加 modifier 类',
  );
  // 钮在 pre 外（pre 内塞按钮会污染原生全选的纯文本产物）+ 无障碍态
  const preStart = source.indexOf('<pre');
  const preEnd = source.indexOf('</pre>');
  const buttonAt = source.indexOf('data-testid="copy-diag-report-expand"');
  assert.ok(preStart >= 0 && preEnd > preStart && buttonAt > preEnd, '展开钮应在 pre 外部');
  assert.ok(source.includes('aria-expanded={expanded}'), '展开钮缺 aria-expanded');
  // 关窗收复（克隆清单判例：展开态随弹窗重开复位）
  assert.match(source, /if \(!open\) \{\s*setReportExpanded\(false\);/, '关窗应收复展开态');
  // 会话态纪律：localStorage 炮位仍只有宽度档位一个（展开态不落盘、无新键）
  const setItemCalls = source.match(/localStorage\.setItem\(/g) ?? [];
  assert.equal(setItemCalls.length, 1, '展开态是会话态——localStorage 写入只应有宽度档位一处');
  assert.ok(!PREF_KEYS.some((entry) => entry.key.startsWith('infra.app.copyDiagModal.expanded')), '展开态不应登记持久键');
  // CSS 侧：展开上限 780（260×3）落在 shell.css 单一规则组
  const shell = srcOf('../src/styles/shell.css');
  assert.ok(shell.includes('.infra-copy-diag-report-expanded {'), 'shell.css 缺展开类规则');
  assert.ok(shell.includes('max-height: 780px;'), '展开上限应为 260×3=780px');
});

test('RedisProbe tone：连通性结论按 outcome 裁定（成功绿/失败红）并透传 SemanticTag', () => {
  assert.equal(redisKeyProbePresentation({ outcome: 'FOUND' }).tone, 'success', '命中应为 success 绿');
  assert.equal(redisKeyProbePresentation({ outcome: 'UNREACHABLE' }).tone, 'error', '不可达应为 error 红');
  assert.equal(redisKeyProbePresentation({ outcome: 'AUTH_FAILED' }).tone, 'error', '认证失败应为 error 红');
  assert.equal(redisKeyProbePresentation({ outcome: 'NOT_FOUND' }).tone, 'warning', '可达未命中应为 warning');
  assert.equal(redisKeyProbePresentation({ outcome: 'FUTURE_OUTCOME' }).tone, 'info', '未知 outcome fail closed');
  const source = srcOf('../src/features/connections/RedisProbeDrawer.tsx');
  assert.ok(
    source.includes('<SemanticTag tone={probePresentation.tone}>'),
    '连通性行应把 presentation tone 透传 SemanticTag 分色',
  );
});

test('RedisProbe 耗时人话化：千位毫秒进位秒（formatDuration），裸 toLocaleString 毫秒不残留', () => {
  assert.equal(formatDuration(12340), '12.34 s');
  assert.equal(formatDuration(456), '456 ms');
  assert.equal(formatDuration(null), '-');
  const source = srcOf('../src/features/connections/RedisProbeDrawer.tsx');
  assert.ok(source.includes('formatDuration(probeElapsedMs)'), '耗时行应消费 formatDuration');
  assert.ok(
    !source.includes('probeElapsedMs.toLocaleString()'),
    '裸千分位毫秒（12,340 ms 读两遍）不应残留',
  );
});

test('RedisProbe 数值行对齐资源中心 panelCellTone 判据；Key 类型行保持 code 等宽', () => {
  const source = srcOf('../src/features/connections/RedisProbeDrawer.tsx');
  assert.ok(source.includes('panelCellTone('), '数值行判据应走资源中心纯函数');
  assert.ok(source.includes('panelCellStyle('), '数值行样式映射应走资源中心纯函数');
  assert.ok(
    source.includes('<code>{probeResult.type}</code>'),
    'Key 类型行应保持 code 等宽',
  );
});
