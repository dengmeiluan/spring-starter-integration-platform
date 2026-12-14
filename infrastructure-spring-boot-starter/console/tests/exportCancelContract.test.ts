import { connectionsImplementationSource } from './helpers/connectionsSource.ts';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 导出可取消契约（2026-11-23 v3.4，用户明令「页面请求同样可取消 + 进行中可见」）。
 *
 * <p>此前导出 `setExporting(true)` 后只能干等（大批量可能几十秒），既看不到进度也没法停。
 * 钉住：① API 接受 signal 并透传给 axios；② 页面持 AbortController 并暴露取消回调；
 * ③ 抽屉在导出中把主位换成「取消导出」；④ 取消不能被报成「导出失败」。
 */
const api = stripComments(readFileSync(new URL('../src/api/infrastructure.ts', import.meta.url), 'utf8'));
const page = stripComments(connectionsImplementationSource());
const drawer = stripComments(readFileSync(new URL('../src/features/connections/ExportDrawer.tsx', import.meta.url), 'utf8'));

test('导出 API 接受 AbortSignal 并透传给 axios', () => {
  // 不用 /s 标志（strip-types 会把 s 当 TS 语法）；用 [\s\S] 显式跨行
  assert.match(api,
    /downloadInfrastructureExport\([\s\S]{0,120}?exportRequest: InfrastructureExportRequest,[\s\S]{0,120}?signal\?: AbortSignal/,
    '导出必须接受可选 signal');
  // 精确锚点：长任务预算之后紧跟 signal（[\s\S] 跨行，避免 s 标志与字面换行）。
  // 2026-11-24：调用方 signal 优先，否则回退当前导航信号——裸 axios 不走 request
  // 实例的拦截器，不回退就收不到「换页即断」。
  assert.match(api, /timeout: LONG_TASK_TIMEOUT_MS,[\s\S]{0,120}?signal: signal \?\? currentNavigationSignal\(\),/,
    'signal 必须真的传给 axios config（不传只是签名好看）');
  // 两处裸 axios（导出 POST / DBX 导出 GET）都要回退，漏一处就是一条不可取消的请求
  assert.equal((api.match(/signal: signal \?\? currentNavigationSignal\(\)/g) ?? []).length, 2,
    '两处裸 axios 都必须回退导航信号');
});

test('页面持 AbortController 并暴露取消回调', () => {
  assert.match(page, /const exportAbortRef = useRef<AbortController \| null>\(null\);/, '必须有取消句柄');
  assert.match(page, /const cancelExport = useCallback\(\(\) => \{/, '必须有取消回调');
  assert.match(page, /exportAbortRef\.current\?\.abort\(\)/, '取消必须真的 abort');
  assert.match(page, /downloadInfrastructureExport\(request, controller\.signal\)/, '必须把 signal 传下去');
});

test('取消不得被报成「导出失败」', () => {
  assert.match(page, /ERR_CANCELED/, '必须识别取消码');
  assert.match(page, /已取消导出/, '取消要有明确文案');
});

test('导出进行中抽屉主位换成「取消导出」（可见且可停）', () => {
  assert.match(drawer, /exporting \? \(/, '导出中必须切换主按钮');
  assert.match(drawer, /取消导出/, '必须有取消导出按钮');
  assert.match(drawer, /cancelExport/, '按钮必须接取消回调');
});
