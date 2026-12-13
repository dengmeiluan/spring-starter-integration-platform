// connectionDrawerTests：域合并测试文件。成员为原测试文件整块收录（裸块作用域隔离，
// 顶层 const/function 互不可见——与单文件时代语义一致）。合并由脚本生成，
// 改动请改到成员块内并保持「原 X」标记可追溯。
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import test from 'node:test';
import { DRAWER_FOLD_TITLES, drawerStateOf, exportStepsProgress, nowPossibleActions } from '../src/features/connections/connectionDrawerView.ts';
import { balanceWidthToViewport, VIEWPORT_MAIN_PANE_MIN } from '../src/hooks/drawerWidthBalance.ts';
import { stripComments } from './helpers/sourceText.ts';

// ── 原 connectionDrawerView.test.ts ────────────────────────────
{
const here = path.dirname(fileURLToPath(import.meta.url));
const hookSource = stripComments(readFileSync(
  path.resolve(here, '../src/hooks/useResizableDrawer.ts'),
  'utf8',
));
const drawerSource = stripComments(readFileSync(
  path.resolve(here, '../src/features/connections/DetailDrawer.tsx'),
  'utf8',
));
const consoleDrawerSource = stripComments(readFileSync(
  path.resolve(here, '../src/components/ConsoleDrawer.tsx'),
  'utf8',
));
// @ts-expect-error Node's native TypeScript test runner requires the explicit extension.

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
  // 原判据 /回退默认 size/ 只命中 hook 顶部的文档注释（第 8 行），
  // 真实回退逻辑是「非法载荷返回 undefined + 渲染时回落 DRAWER_DEFAULT_WIDTH」。
  // 剥注释后暴露成假绿，改为断言真实代码。
  assert.match(hookSource, /if \(!Number\.isFinite\(value\) \|\| value < DRAWER_WIDTH_RANGE\[0\]/);
  // 2026-12-07：DetailDrawer 走 ConsoleDrawer 唯一外壳（传 storageKey），手柄由 ConsoleDrawer 统一渲染
  assert.match(drawerSource, /<ConsoleDrawer[\s\S]{0,200}storageKey="infra\.connections\.drawerWidth\.v1"/);
  assert.match(consoleDrawerSource, /<DrawerResizeHandle onMouseDown=\{startDrawerResize\} onDoubleClick=\{resetDrawerWidth\} \/>/);
});

test('第三十八轮：抽屉宽度恢复默认——双击手柄入口（两页同款）', () => {
  // 与 34 轮「恢复默认列宽」同口径：恢复=回注册表/默认值，不清显隐密度（抽屉无此维度）
  assert.match(hookSource, /const resetDrawerWidth = useCallback\(\(\) => \{/);
  assert.match(hookSource, /window\.localStorage\.removeItem\(storageKey\)/);
  assert.match(drawerSource, /storageKey="infra\.connections\.drawerWidth\.v1"/);
  assert.match(consoleDrawerSource, /<DrawerResizeHandle onMouseDown=\{startDrawerResize\} onDoubleClick=\{resetDrawerWidth\} \/>/);
});

test('第三十九轮：抽屉宽度窄视口溢出防护——hook 视口钳制+CSS max-width 兜底', () => {
  // 存量宽 > 当前视口（旋转屏/小窗）回默认，防 antd 数值像素溢出屏幕
  assert.match(hookSource, /value > window\.innerWidth/);
});
}

// ── 原 connectionDrawerHostContract.test.ts ────────────────────────────
{
/**
 * 抽屉挂载点（`ConnectionDrawerHost`）的约束守卫（2026-11-13 自 4k 行页面下沉）。
 *
 * 两条都不是风格问题：
 *
 * 1. **同一份安全摘要只算一次**：`safeEndpointSummary` 被详情与探活两个抽屉共用，
 *    由页面传入而不是各自实现——两份实现迟早漂移成两种口径（一份脱敏、一份漏脱敏）。
 * 2. **四个抽屉必须始终挂载**：`open` 为假只是内部不渲染内容（`destroyOnHidden`），
 *    组件本身不在树上时，「打开」那一步会丢掉入场动效与焦点。
 * 3. **挂载点不持有状态**：它只做 props 转发，任何 `useState` 都意味着有状态悄悄搬到了这里。
 */
const source = stripComments(readFileSync(
  new URL('../src/features/connections/ConnectionDrawerHost.tsx', import.meta.url),
  'utf8',
)).replace(/\r\n/g, '\n');

test('四个抽屉都在挂载点上（不是按需条件渲染）', () => {
  for (const drawer of ['DetailDrawer', 'RedisProbeDrawer', 'FieldCopyDrawer', 'ExportDrawer']) {
    assert.match(source, new RegExp(`<${drawer}\\b`), `挂载点缺少 ${drawer}`);
  }
  // 不允许把抽屉包进条件表达式：打开那一步会丢入场动效与焦点
  assert.doesNotMatch(source, /\{\s*\w+(Open|Visible)\s*\?\s*\(\s*<DetailDrawer/);
});

test('安全摘要共用同一份实现（两份就会漂移成两种口径）', () => {
  // 详情与探活都从入参拿 same 个函数，而不是各自在本地定义
  assert.doesNotMatch(source, /function safeEndpointSummary/, '挂载点内又定义了一份安全摘要');
  assert.match(source, /safeEndpointSummary={detail\.safeEndpointSummary}/);
  assert.match(source, /safeEndpointSummary={redisProbe\.safeEndpointSummary}/);
});

test('挂载点只转发，不持有状态', () => {
  assert.doesNotMatch(source, /\buseState\(/);
  assert.doesNotMatch(source, /\buseEffect\(/);
  assert.doesNotMatch(source, /\bfetch\(/);
});

test('分组入参按抽屉划分：detail / redisProbe / fieldCopy / exportPanel', () => {
  where: {
    for (const group of ['detail', 'redisProbe', 'fieldCopy', 'exportPanel']) {
      assert.match(source, new RegExp(`\\b${group}: \\{`), `缺少分组 ${group}`);
    }
  }
});
}

// ── 原 drawerWidthBalance.test.ts ────────────────────────────
{
// 第六十轮（2026-09-07）：抽屉宽度视口平衡纯函数契约——保留拖宽意图与
// 主表最小可见宽的平衡；极窄视口交给渲染层 min(…,100vw) 兜底。

test('balance clamps over-wide memory to viewport minus main pane reserve', () => {
  assert.equal(VIEWPORT_MAIN_PANE_MIN, 360);
  // 1600 视口：1600 记忆钳到 1240（主表保留 360 可见）
  assert.equal(balanceWidthToViewport(1600, 1600), 1240);
  // 1440 视口：1600 记忆钳到 1080
  assert.equal(balanceWidthToViewport(1600, 1440), 1080);
  // 未超限的宽度原样返回
  assert.equal(balanceWidthToViewport(1080, 1600), 1080);
});

test('balance degrades honestly on tiny viewports (CSS bottom line takes over)', () => {
  // 极窄视口（780 以下）：钳制无意义，原样返回交由渲染层 min(…,100vw) 兜底
  assert.equal(balanceWidthToViewport(1600, 700), 1600);
  assert.equal(balanceWidthToViewport(500, 300), 500);
});

test('balance tolerates non-finite inputs without throwing', () => {
  assert.equal(balanceWidthToViewport(Number.NaN, 1600), Number.NaN);
  assert.equal(balanceWidthToViewport(100, 0), 100);
});
}

// ── 折叠头摘要可读性（2026-11-19 三刀，对标 ES #11/#7） ──────
{
const here2 = path.dirname(fileURLToPath(import.meta.url));
const detailDrawerCss = stripComments(readFileSync(
  path.resolve(here2, '../src/styles/detail-drawer.css'),
  'utf8',
));

test('折叠头摘要数字等宽（tabular-nums）——计数/时间四区一致可扫描', () => {
  // 对标 ES CollapsePanel #11：「关联资源 1,234 项」「最近验证 2026-11-19 10:00:00」
  // 里的数字逐位对齐才能横向扫描比大小；比例字体的 1 比 4 窄，扫一眼会误读位数。
  // 四个折叠区共用 .connection-drawer-fold-hint 一个类，钉这一个规则即钉全四区。
  const rule = /\.connection-drawer-fold-hint\s*\{[^}]*\}/.exec(detailDrawerCss)?.[0] ?? '';
  assert.match(
    rule,
    /font-variant-numeric:\s*tabular-nums/,
    '折叠头摘要缺 tabular-nums——计数/时间数字会比例字宽、无法对齐扫描',
  );
});

test('抽屉未设置值弱化档——无复制钮的 detail-copy 降权（对标 ES .sg-def #7）', () => {
  // 渲染分支在 ConnectionsPage（renderSafeDetailValue：空值落兜底「-」且 copyable=false
  // 不挂复制钮）——弱化判据因此选「结构信号」而非文本内容：CSS 无法按文本选择，
  // :not(:has(.ant-btn)) 恰好圈中「空/未设置/脱敏」三种非真实值（均有值才可复制）。
  assert.match(
    detailDrawerCss,
    /\.connection-detail-copy:not\(:has\(\.ant-btn\)\)\s*\{\s*opacity/,
    '缺「无复制钮即弱化」规则——空值「-」与真实值同权重，扫读时无法跳过未设置项',
  );
});
}

// ── 原产品身份色同源契约（2026-11-19 刀1 接线）──────────────────
{
// 合并域成员块裸作用域隔离：顶部块的 drawerSource 此处不可见，本块自读三源。
const here3 = path.dirname(fileURLToPath(import.meta.url));
const drawerSource3 = stripComments(readFileSync(
  path.resolve(here3, '../src/features/connections/DetailDrawer.tsx'),
  'utf8',
));
const tableSource = stripComments(readFileSync(
  path.resolve(here3, '../src/features/connections/ConnectionsTable.tsx'),
  'utf8',
));
const columnsSource = stripComments(readFileSync(
  path.resolve(here3, '../src/features/connections/connectionColumnRenderers.tsx'),
  'utf8',
));

test('产品身份色三视图同源：抽屉标题、产品列、诊断展开区都走 productFamilyTone', () => {
  // 「同产品跨视图恒同色」的口径不在 CSS，而在三处渲染点共用同一个纯函数。
  // 抽屉标题曾用固定 neutral——同产品在表格是 cyan、到抽屉变灰，身份色立法
  // （分类档=身份，2026-11-19 刀1）后三处必须同源：任何一处换成字面量 tone
  // 或另写一份映射，这条就红。
  assert.match(
    drawerSource3,
    /<SemanticTag tone=\{productFamilyTone\(selected\.productType\)\}>{connectionProductLabel\(selected\.productType\)}<\/SemanticTag>/,
    '抽屉标题产品标签必须走 productFamilyTone(selected.productType)（不再是固定 neutral）',
  );
  assert.match(
    columnsSource,
    /<SemanticTag tone=\{productFamilyTone\(value\)\} title=\{connectionProductLabel\(value\)\}>/,
    '产品列 tone 锚点失效——与抽屉不再是同一函数',
  );
  // 诊断展开区（验证失败行的行内诊断）同款口径：排查「哪个产品连不上」时，
  // 产品身份色正是要一眼认出的线索。
  assert.match(
    tableSource,
    /<SemanticTag tone=\{productFamilyTone\(record\.productType\)\}>{connectionProductLabel\(record\.productType\)}<\/SemanticTag>/,
    '诊断展开区产品文本未接同款 tone——第三处视图漂移',
  );
  // 三处的 tone 都必须从 connectionPagePresentation 单一实现导入（防复制映射函数）
  const sources: Array<[string, string]> = [
    ['DetailDrawer', drawerSource3],
    ['connectionColumnRenderers', columnsSource],
    ['ConnectionsTable', tableSource],
  ];
  for (const [name, src] of sources) {
    assert.match(
      src,
      /import \{[^}]*productFamilyTone[^}]*\} from '\.\/connectionPagePresentation';/,
      `${name} 的 productFamilyTone 必须从 connectionPagePresentation 导入（单源）`,
    );
  }
});
}
