import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import test from 'node:test';

const here = path.dirname(fileURLToPath(import.meta.url));
const hookSource = readFileSync(
  path.resolve(here, '../src/hooks/useResizableDrawer.ts'),
  'utf8',
);
const drawerSource = readFileSync(
  path.resolve(here, '../src/features/connections/DetailDrawer.tsx'),
  'utf8',
);
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.
import {
  DRAWER_FOLD_TITLES,
  drawerStateOf,
  exportStepsProgress,
  nowPossibleActions,
} from '../src/features/connections/connectionDrawerView.ts';

/** Plan2-D1：抽屉两态的纯逻辑守卫——畅通/受阻判定、三步进度、现在就能做的、四折叠区。 */

test('畅通/受阻判定：能拿首选客户端配置即畅通，受阻必带人话', () => {
  assert.deepEqual(drawerStateOf({ hasCopyableConfig: true, blockedReason: '' }), {
    state: 'unblocked',
    blockedReason: '',
  });
  assert.deepEqual(drawerStateOf({ hasCopyableConfig: false, blockedReason: '来源当前不可达' }), {
    state: 'blocked',
    blockedReason: '来源当前不可达',
  });
  // 受阻但无文案：可识别兜底而非空白（B2 同款纪律）
  assert.equal(drawerStateOf({ hasCopyableConfig: false, blockedReason: '' }).blockedReason, '暂不能复制客户端配置');
});

test('受阻态三步进度：选框架 → 预检 → 二次确认，首个未完成步为 current', () => {
  const allDone = exportStepsProgress({ frameChosen: true, preflightDone: true, productionConfirmed: true });
  assert.deepEqual(allDone.map((step) => [step.done, step.current]), [[true, false], [true, false], [true, false]]);
  const mid = exportStepsProgress({ frameChosen: true, preflightDone: false, productionConfirmed: false });
  assert.equal(mid[0].current, false);
  assert.equal(mid[1].current, true, '预检应是当前步');
  const start = exportStepsProgress({ frameChosen: false, preflightDone: false, productionConfirmed: false });
  assert.equal(start[0].current, true);
});

test('「现在就能做的」按可用性给出（端点/坐标/账号摘要），不含密钥动作', () => {
  const actions = nowPossibleActions({
    endpointSummary: 'mysql:3306',
    principalSummary: 'ro_user',
    allowedActions: ['COPY_NACOS_COORDINATES'],
  });
  assert.deepEqual(actions.map((action) => action.key), ['copy-endpoint', 'copy-coordinates', 'show-principal']);
  // 全无可用输入 → 空（宁可空也不能给假动作）
  assert.deepEqual(nowPossibleActions({
    endpointSummary: '', principalSummary: '', allowedActions: [],
  }), []);
  assert.ok(actions.every((action) => !action.label.includes('凭据')));
});

test('四个默认折叠区标题逐字对齐设计文档 7.3', () => {
  assert.deepEqual([...DRAWER_FOLD_TITLES], ['连接坐标', '客户端属性', '验证历史', '关联资源']);
});

test('第三十六轮：抽屉宽度拖拽+记忆——hook 契约（范围钳制/持久化/默认回退）', () => {
  assert.match(hookSource, /DRAWER_MIN_WIDTH = 420/);
  assert.match(hookSource, /DRAWER_WIDTH_RANGE = \[DRAWER_MIN_WIDTH, 1600\]/);
  assert.match(hookSource, /window\.innerWidth - move\.clientX/);
  assert.match(hookSource, /window\.localStorage\.setItem\(storageKey, String\(finalWidth\)\)/);
  assert.match(hookSource, /回退默认 size/);
  // 两页手柄渲染（aria 可达）
  assert.match(drawerSource, /className="infra-drawer-resize-handle"/);
  assert.match(drawerSource, /aria-label="拖拽调整抽屉宽度，双击恢复默认"/);
});

test('第三十八轮：抽屉宽度恢复默认——双击手柄入口（两页同款）', () => {
  // 与 34 轮「恢复默认列宽」同口径：恢复=回注册表/默认值，不清显隐密度（抽屉无此维度）
  assert.match(hookSource, /const resetDrawerWidth = useCallback\(\(\) => \{/);
  assert.match(hookSource, /window\.localStorage\.removeItem\(storageKey\)/);
  // 手柄 onDoubleClick 接线+可达文案（连接页源+资源页由各自 contract 锁）
  assert.match(drawerSource, /onDoubleClick=\{resetDrawerWidth\}/);
  assert.match(drawerSource, /aria-label="拖拽调整抽屉宽度，双击恢复默认"/);
});

test('第三十九轮：抽屉宽度窄视口溢出防护——hook 视口钳制+CSS max-width 兜底', () => {
  // 存量宽 > 当前视口（旋转屏/小窗）回默认，防 antd 数值像素溢出屏幕
  assert.match(hookSource, /value > window\.innerWidth/);
});
