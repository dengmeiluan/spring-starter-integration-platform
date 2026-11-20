// R117 尾批契约：五个固定宽弹层的宽度记忆接线 + Redis 探活结果 tone 化。
//
// 双 runner 兼容：仓库测试体系是 node --test（run-tests.mjs glob tests/*.test.ts），
// 而验收口径是 npx vitest run——vitest 能执行 node:test 测试体但不认 suite（整文件
// "No test suite found" 红），node:test 又解析不了未安装的 'vitest' 包。按 vitest
// 注入的 VITEST 环境变量分派 runner；断言统一走 node:assert（两家都认抛错）。
// 另：node 原生 runner 只剥类型不转 JSX，tsx 模块只能 vitest 分支动态 import
// （node 分支 skip），源码断言一律 readFileSync + stripComments（仓库守卫范式）。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { PREF_KEYS } from '../src/features/prefsKeys.ts';
import { redisKeyProbePresentation } from '../src/features/connections/connectionCapabilities.ts';
import { formatDuration } from '../src/utils/datetime.ts';
import { stripComments } from './helpers/sourceText.ts';

type RunnerTest = (name: string, fn: (t: { skip: () => void }) => void | Promise<void>) => void;
// 字面量动态 import 是双 runner 的关键：vitest 下字面量被其 self-alias 接管
// （变量形式会落回路径解析报 Cannot find module）；node --test 下该分支不执行，
// 动态 import 只在执行到时才解析——加载期不触碰未安装的 'vitest' 包。
const test: RunnerTest = process.env.VITEST
  ? (await import('vitest')).test
  : (await import('node:test')).test;

const here = path.dirname(fileURLToPath(import.meta.url));
const srcOf = (relative: string) => stripComments(readFileSync(path.resolve(here, relative), 'utf8'));

/** 四个走 useResizableDrawer 的弹层：文件 → 偏好键 + 默认宽回退串。 */
const RESIZABLE_POPUPS = [
  {
    file: '../src/features/connections/FieldCopyDrawer.tsx',
    key: 'infra.connections.fieldCopyDrawer.width.v1',
    fallback: "width={drawerWidth ?? 'min(520px, 100vw)'}",
  },
  {
    file: '../src/features/connections/RedisProbeDrawer.tsx',
    key: 'infra.connections.redisProbeDrawer.width.v1',
    fallback: "width={drawerWidth ?? 'min(520px, 100vw)'}",
  },
  {
    file: '../src/components/ManualCopyDrawer.tsx',
    key: 'infra.app.manualCopyDrawer.width.v1',
    fallback: "width={drawerWidth ?? 'min(520px, 100vw)'}",
  },
  {
    file: '../src/components/HotkeyPanel.tsx',
    key: 'infra.app.hotkeyPanel.width.v1',
    fallback: 'width={drawerWidth ?? 380}',
  },
] as const;

test('四个弹层：useResizableDrawer 三件套接线（键字面量/左缘手柄/双击复位/默认宽回退）', () => {
  for (const popup of RESIZABLE_POPUPS) {
    const source = srcOf(popup.file);
    assert.ok(
      source.includes(`useResizableDrawer('${popup.key}'`),
      `${popup.file} 未接 useResizableDrawer('${popup.key}')`,
    );
    assert.ok(
      source.includes(popup.fallback),
      `${popup.file} 缺默认宽回退 ${popup.fallback}`,
    );
    assert.ok(
      source.includes('className="infra-drawer-resize-handle"'),
      `${popup.file} 缺左缘拖拽手柄`,
    );
    assert.ok(
      source.includes('onMouseDown={startDrawerResize}'),
      `${popup.file} 手柄未绑拖拽`,
    );
    assert.ok(
      source.includes('onDoubleClick={resetDrawerWidth}'),
      `${popup.file} 手柄未绑双击复位`,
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

test('CopyDiagnosticsModal：三档宽度解析纯函数（默认 S/M、L 记忆/坏存量回 S）', async (t) => {
  if (!process.env.VITEST) {
    // node 原生 runner 不转 JSX，无法 import tsx 模块——档位行为断言只在 vitest 跑
    t.skip();
    return;
  }
  const { COPY_DIAG_WIDTHS, resolveCopyDiagSize } = await import('../src/components/CopyDiagnosticsModal.tsx');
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
