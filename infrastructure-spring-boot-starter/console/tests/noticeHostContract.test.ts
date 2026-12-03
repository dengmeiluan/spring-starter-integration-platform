/**
 * **NoticeHost 单源通知契约守卫**（2026-11-19，CMP R18）。
 *
 * <h3>为什么需要</h3>
 * 控制台此前没有统一的 toast 载体：antd 静态 message 无 App 上下文时**静默不显示**
 * （既知坑），各页只好自造反馈（页头状态文字、按钮文案切换）。R11（toast 附动作）
 * 因无载体后置——NoticeHost 就是那个载体。它一旦坏了，所有迁入的消费方一起失声，
 * 所以四类队列行为 + 迁移接线全部钉死。
 *
 * <h3>行为测试怎么跑</h3>
 * node --test 无法 import .tsx（JSX 无转换），但 noticeReducer 是纯函数——
 * 从去注释源码里抽出函数体，用 new Function 直接执行。抽取失败即红：
 * 契约对象搬家必须同步本守卫（与仓内「解析逻辑可能失效」自证断言同一纪律）。
 */
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

const HERE = dirname(fileURLToPath(import.meta.url));
const read = (...segments: string[]) =>
  stripComments(readFileSync(join(HERE, '..', ...segments), 'utf8')).replace(/\r\n/g, '\n');
const host = read('src', 'components', 'NoticeHost.tsx');
const app = read('src', 'ConsoleApp.tsx');
const copyBtn = read('src', 'components', 'CopyViewLinkButton.tsx');

type NoticeState = Array<{ id: number; text: string; tone: string }>;
type NoticeEventLike = { type: string; item?: NoticeState[number]; id?: number };

/** 从源码抽出 noticeReducer 函数体并求值为可执行函数（纯函数，无模块依赖）。 */
function loadReducer(): (state: NoticeState, event: NoticeEventLike) => NoticeState {
  const cap = /const NOTICE_CAP = (\d+);/.exec(host);
  assert.ok(cap, 'NoticeHost.tsx 里找不到 NOTICE_CAP 常量——队列上限契约变了？');
  assert.equal(cap[1], '3', 'NOTICE_CAP 不是 3——任务约定最多 3 条，改动需回看 R18 契约');
  const fn = /export function noticeReducer\([^)]*\)[^{]*\{([\s\S]*?)\n\}/.exec(host);
  assert.ok(fn, '抽不出 noticeReducer 函数体——函数搬家或改形，请同步本守卫的提取口径');
  return new Function('state', 'event', `const NOTICE_CAP = ${cap[1]};${fn[1]}`) as (
    state: NoticeState,
    event: NoticeEventLike,
  ) => NoticeState;
}

const item = (id: number, tone = 'info') => ({ id, text: `t${id}`, tone });

test('入队上限 3：连续 push 只留最新 3 条，最旧被挤掉', () => {
  const reduce = loadReducer();
  let state: NoticeState = [];
  for (let id = 1; id <= 4; id += 1) {
    state = reduce(state, { type: 'push', item: item(id) });
  }
  assert.deepEqual(
    state.map((n) => n.id),
    [2, 3, 4],
    '第 4 条入队后应挤掉最旧的第 1 条，保留 2/3/4',
  );
  assert.equal(state.length, 3, '队列长度必须封顶在 3');
});

test('动作点击移除：dismiss 按 id 移除指定条，其余不动', () => {
  const reduce = loadReducer();
  let state: NoticeState = [];
  for (let id = 1; id <= 3; id += 1) {
    state = reduce(state, { type: 'push', item: item(id) });
  }
  state = reduce(state, { type: 'dismiss', id: 2 });
  assert.deepEqual(
    state.map((n) => n.id),
    [1, 3],
    '点动作按钮应只关掉那一条',
  );
  // 点击后重复 dismiss（或超时回扫已消失的条目）：no-op，不得误删
  state = reduce(state, { type: 'dismiss', id: 2 });
  assert.deepEqual(state.map((n) => n.id), [1, 3], '对已消失 id 的 dismiss 必须 no-op');
});

test('超时移除：到期按同一 id 派发 dismiss；默认 2600，带 action 5200', () => {
  // 超时移除与动作点击共用 dismiss 事件（行为已在上条覆盖），这里钉定时接线：
  // 必须对「入队时分配的同一个 id」设时，duration 计算 durationMs ?? (action ? 5200 : 2600)。
  assert.match(
    host,
    /window\.setTimeout\(\(\) => dispatch\(\{ type: 'dismiss', id \}\), duration\)/,
    '超时必须 dismiss 同一个 id——踢错 id 会出现「点掉的还挂着 / 该走的赖着不走」',
  );
  assert.match(host, /const DEFAULT_DURATION_MS = 2600;/, '默认停留时长应为 2600ms');
  assert.match(host, /const ACTION_DURATION_MS = 5200;/, '带动作的停留时长应为 5200ms（给人点到按钮的时间）');
  assert.match(
    host,
    /detail\.durationMs \?\? \(detail\.action \? ACTION_DURATION_MS : DEFAULT_DURATION_MS\)/,
    '时长选择逻辑变了——durationMs 显式传入应优先',
  );
});

test('tone 透传：push 的 tone 原样入队，缺省由监听器补 info', () => {
  const reduce = loadReducer();
  const state = reduce([], { type: 'push', item: item(1, 'warning') });
  assert.equal(state[0].tone, 'warning', 'tone 必须原样透传到队列条目（渲染按它选语气色）');
  // 三档语气色都走语义令牌，不得出现硬编码色
  for (const tone of ['info', 'success', 'warning']) {
    assert.match(host, new RegExp(`${tone}: 'var\\(--qh-(primary|success|warning)\\)'`), `${tone} 缺少令牌化语气色`);
  }
  // 监听器兜底：调用方不传 tone 时按 info 渲染，不得是 undefined
  assert.match(host, /tone: detail\.tone \?\? 'info'/, '缺省 tone 必须兜底为 info');
});

test('notify 单源入口：走 window 自定义事件 infra-notify（不依赖 antd App 上下文）', () => {
  // 2026-12-02 纯逻辑拆到 components/notice.ts（无 JSX），.ts 工具可引同一入口；
  // NoticeHost.tsx 只渲染并 re-export。契约断言落在两个文件的并集上，事件名/签名不变。
  const noticeSrc = read('src', 'components', 'notice.ts');
  const combined = `${noticeSrc}\n${host}`;
  assert.match(noticeSrc, /export function notify\(text: string, opts\?: NotifyOptions\): void/, 'notify 模块级函数签名变了');
  assert.match(noticeSrc, /window\.dispatchEvent\(new CustomEvent</, 'notify 必须经 window 派发（非 React 模块也要能发）');
  assert.match(noticeSrc, /'infra-notify'/, '事件名 infra-notify 是公开契约，不得改动');
  assert.match(host, /export \{ notify, NOTICE_EVENT \} from '\.\/notice'/, 'NoticeHost 必须 re-export notify（既有 21 个 import 方不动）');
  assert.doesNotMatch(host, /from 'antd'/, 'NoticeHost 不应依赖 antd——单源载体保持零 provider 依赖');
  assert.doesNotMatch(combined, /from 'antd'[\s\S]*notify\(/, 'notify 链路不得引入 antd App 上下文依赖');
});

test('无障碍与 Esc 不抢：aria-live=polite / role=status，且无键盘拦截', () => {
  assert.match(host, /aria-live="polite"/, '通知区必须 aria-live=polite（读屏温和播报）');
  assert.match(host, /role="status"/, '通知区必须 role=status');
  assert.match(host, /type="button"/, '动作按钮必须是 type=button（不得触发表单提交）');
  // Esc 不抢：不监听 keydown、不 preventDefault——全局 Esc 属于抽屉/弹窗关闭链路
  assert.doesNotMatch(host, /keydown/, 'NoticeHost 不得监听键盘事件（Esc 不抢是 R18 契约）');
  assert.doesNotMatch(host, /preventDefault/, 'NoticeHost 不得 preventDefault');
});

test('CopyViewLinkButton 已迁 notify：成功走 success，降级如实 warning，旧状态链路清干净', () => {
  // 2026-12-02：复制回执再收敛一层——按钮层只调 copyWithToast（空值守卫 + 内容摘要 +
  // unverified 自救 + 失败落手动复制抽屉全部由单源负责），不再手写底层通道与 tone。
  assert.match(copyBtn, /from '\.\.\/utils\/manualCopy'/, '必须接入全站复制兜底链（manualCopy）');
  assert.match(copyBtn, /copyWithToast\(target, '视图链接'\)/, '复制动作必须走 copyWithToast 单源');
  assert.doesNotMatch(copyBtn, /notify\(/, '回执必须全部委托单源，按钮层不许手写 notify');
  assert.doesNotMatch(copyBtn, /copyWithManualFallback\(/, '按钮层不许直调底层通道（单源在 copyWithToast）');
  assert.doesNotMatch(copyBtn, /navigator\.clipboard/, '不得再直连 clipboard API（非安全上下文静默/假失败是既知坑）');
  // 旧链路清除：按钮文案 1.6s 切换的 useState/setTimeout 不得残留
  assert.doesNotMatch(copyBtn, /useState/, '旧的文案切换状态链路应已清除');
  assert.doesNotMatch(copyBtn, /window\.setTimeout/, '旧的 1.6s 复位定时器应已清除');
  assert.doesNotMatch(copyBtn, /from 'antd\/\S*message'|message\.(success|error|warning)/, '不得回落到 antd 静态 message（无 App 上下文静默是既知坑）');
});

test('ConsoleApp 挂载在场：单源载体必须真实挂一次', () => {
  assert.match(app, /import NoticeHost from '\.\/components\/NoticeHost';/, '缺少 NoticeHost 导入');
  assert.match(app, /<NoticeHost \/>/, '根布局末尾必须挂载 <NoticeHost />——不挂则所有 notify 全部静默');
  assert.equal((app.match(/<NoticeHost \/>/g) || []).length, 1, '全站只允许挂载一个实例');
});

// ── R23a（2026-11-19）：api/connections 层 antd message 收编 notify 单源 ──────────
// request.ts 是非 React 模块，正是 notify 模块级函数的设计场景；其余三文件本就
// 无 antd 依赖（同名 message 是局部变量），钉死不许回流。
const request = read('src', 'api', 'request.ts');
const apiError = read('src', 'api', 'apiError.ts');
const secretActions = read('src', 'features', 'connections', 'connectionSecretActions.ts');
const capabilities = read('src', 'features', 'connections', 'connectionCapabilities.ts');
const R23A_FILES: Array<[string, string]> = [
  ['request.ts', request],
  ['apiError.ts', apiError],
  ['connectionSecretActions.ts', secretActions],
  ['connectionCapabilities.ts', capabilities],
];

test('R23a: 四文件不再 import antd message（回流即无 App 上下文静默坑）', () => {
  for (const [name, source] of R23A_FILES) {
    assert.doesNotMatch(
      source,
      /from 'antd\/\S*message'|import \{[^}]*\bmessage\b[^}]*\} from 'antd'/,
      `${name} 不得引入 antd 静态 message——无 App 上下文时静默不显示（既知坑）`,
    );
    assert.doesNotMatch(
      source,
      /message\.(success|error|warning|info|loading|open)\(/,
      `${name} 不得调用 antd 静态 message API——反馈一律走 notify 单源`,
    );
  }
});

test('R23a: request.ts 全局兜底错误 notify 接线在场（两处，tone=warning，门控不动）', () => {
  // 文案保持原样透传 apiError.message；message.error 无 error 档，落最近警示档 warning
  assert.match(request, /import \{ notify \} from '\.\.\/components\/NoticeHost';/, '缺少 notify 单源导入');
  assert.equal(
    (request.match(/notify\(apiError\.message, \{ tone: 'warning' \}\)/g) || []).length,
    2,
    '信封失败与 HTTP 失败两条全局兜底都必须走 notify——少一处该路径错误即失声',
  );
  // shouldPresentRequestError 门控（optionalAuthProbe/suppressGlobalError 静默是设计）必须保留
  assert.equal(
    (request.match(/shouldPresentRequestError\(/g) || []).length,
    2,
    '静默门控不得被迁移顺手删掉——预取探测静默失败是设计',
  );
});

// ── R36（2026-11-19）：连接页 antd message 收编 notify 单源 ──────────
// 连接页是 message.useMessage 的最后一个大本营：messageApi 每次渲染都是新对象，
// 曾三度把依赖它的回调推进 React #185 无限 setState（整页白屏，2026-11-14 实测）。
// 收口到 notify（模块级、引用恒定）后这一整类防御性 ref 镜像不再需要——
// 钉死不许回流。
const connectionsPage = read('src', 'pages', 'ConnectionsPage.tsx');

test('R36: 连接页零 antd message（import/useMessage/调用三维全禁），notify 单源在场', () => {
  assert.doesNotMatch(
    connectionsPage,
    /from 'antd\/\S*message'|import \{[^}]*\bmessage\b[^}]*\} from 'antd'/,
    '连接页不得引入 antd message——回流即重新引入每帧换引用的 messageApi（白屏事故链起点）',
  );
  assert.doesNotMatch(connectionsPage, /useMessage\(/, 'message.useMessage 已随 R36 退役');
  assert.doesNotMatch(
    connectionsPage,
    /messageApi\.(success|error|warning|info|open)\(/,
    '反馈一律走 notify 单源（DetailDrawer 的注入对象按 notify 实现，见下条）',
  );
  assert.match(
    connectionsPage,
    /import \{ notify \} from '\.\.\/components\/NoticeHost';/,
    '缺少 notify 单源导入',
  );
});

test('R36: secretActions 注入方（页面）的三个呈现回调走 notify——文案不变，语义 tone', () => {
  // K1 裁定：connectionSecretActions 模块本身保留依赖注入设计（正确）；
  // 收口发生在注入方——本断言守的就是「注入方不再偷接第二载体」。
  assert.match(
    connectionsPage,
    /showError: \(value, context\) => \{\s*\n\s*notify\(value, \{ tone: 'warning' \}\)/,
    'showError 的呈现载体必须是 notify（error 落 warning 档——NoticeTone 无 error 档，R23a 先例）',
  );
  assert.match(
    connectionsPage,
    /showSuccess: \(value\) => \{\s*\n\s*notify\(value, \{ tone: 'success' \}\)/,
    'showSuccess 的呈现载体必须是 notify',
  );
  assert.match(
    connectionsPage,
    /showWarning: \(value\) => \{\s*\n\s*notify\(value, \{ tone: 'warning' \}\)/,
    'showWarning 的呈现载体必须是 notify',
  );
  // DetailDrawer（按 messageApi.info 形态消费的锁外组件）拿到的注入对象也必须按
  // notify 实现——否则它那条路径仍是第二载体。
  assert.match(
    connectionsPage,
    /messageApi: drawerNotifyApi/,
    '抽屉注入的 messageApi 必须是按 notify 实现的适配对象（drawerNotifyApi）',
  );
});

// ── R49 终审 P2-1 补迁（2026-11-19）：资源定位页/接入与规则页 antd message 收编 notify 单源 ──────────
// 台账 R23b 曾宣称四文件迁移完成，实际这两页的 messageApi 调用未迁——顶部 message
// 与 NoticeHost 左下角双链路并存。补迁收官：与 R36 同口径三维全禁（import /
// useMessage / 调用），外加 contextHolder 渲染残留也一并钉死（useMessage 退役后
// 它只会留下一个空节点占位）。文案逐字不变，error 档落最近警示档 warning（R23a 口径）。
const resourceLocatorPage = read('src', 'pages', 'ResourceLocatorPage.tsx');
const sourcesPage = read('src', 'pages', 'SourcesPage.tsx');

test('R49: 资源定位页零 antd message（import/useMessage/调用/contextHolder 四禁），notify 单源在场', () => {
  assert.doesNotMatch(
    resourceLocatorPage,
    /from 'antd\/\S*message'|import \{[^}]*\bmessage\b[^}]*\} from 'antd'/,
    '资源定位页不得引入 antd message——回流即顶部 message 与左下角 notice 双链路并存',
  );
  assert.doesNotMatch(resourceLocatorPage, /useMessage\(/, 'message.useMessage 已随 R49 补迁退役');
  assert.doesNotMatch(
    resourceLocatorPage,
    /messageApi\.|\bmessageApiRef\b/,
    'messageApi 调用与 messageApiRef 镜像防御一律退役——反馈走 notify 单源（模块级引用恒定）',
  );
  assert.doesNotMatch(resourceLocatorPage, /contextHolder/, 'useMessage 退役后 contextHolder 不得残留');
  assert.match(
    resourceLocatorPage,
    /import \{ notify \} from '\.\.\/components\/NoticeHost';/,
    '缺少 notify 单源导入',
  );
  assert.match(
    resourceLocatorPage,
    /notify\(outcome\.text, \{ tone: outcome\.tone === 'error' \? 'warning' : outcome\.tone \}\)/,
    '验证结论 tone 四档映射：error 落 warning，其余按语义透传（R23a 口径）',
  );
});

test('R49: 接入与规则页零 antd message（import/useMessage/调用/contextHolder 四禁），notify 单源在场', () => {
  assert.doesNotMatch(
    sourcesPage,
    /from 'antd\/\S*message'|import \{[^}]*\bmessage\b[^}]*\} from 'antd'/,
    '接入与规则页不得引入 antd message——回流即双链路并存',
  );
  assert.doesNotMatch(sourcesPage, /useMessage\(/, 'message.useMessage 已随 R49 补迁退役');
  assert.doesNotMatch(
    sourcesPage,
    /messageApi\./,
    'messageApi 调用一律退役——反馈走 notify 单源',
  );
  assert.doesNotMatch(
    sourcesPage,
    /contextHolder/,
    'useMessage 退役后 contextHolder 不得残留（含四个提前 return 分支的渲染位）',
  );
  assert.match(
    sourcesPage,
    /import \{ notify \} from '\.\.\/components\/NoticeHost';/,
    '缺少 notify 单源导入',
  );
  // 2026-12-02 同职责收敛：Sources 复制反馈不再自写「xx 已复制」（无内容摘要，
  // 与连接/资源/MCP 分叉）——统一走 copyWithToast 单源（空值守卫 + 摘要 + unverified 自救）。
  assert.match(
    sourcesPage,
    /import \{ copyWithToast \} from '\.\.\/utils\/manualCopy';/,
    '复制反馈必须走 copyWithToast 单源',
  );
  assert.doesNotMatch(
    sourcesPage,
    /notify\(`\$\{label\} 已复制`/,
    '复制回执又退回自写文案（与全站分叉）',
  );
});

// ── 2026-12-02 同职责收敛：复制回执不得再自写分叉 ─────────────────────────────
// 全站「复制成功」只有两条合法出口：copyWithToast（页面用）与 copiedToastText
// （需要自定义 tone / 走 API 后复制的场景，如密钥「已复制到剪贴板」）。任何页面
// 重新手写 `notify(`${label}已复制`…)` 或 `notify('…已复制')` 都是回退到无摘要分叉。
test('复制回执单源：页面不得自写「xx 已复制」notify（只走 copyWithToast / copiedToastText）', () => {
  const pages = readdirSync(join(HERE, '..', 'src', 'pages')).filter((f) => f.endsWith('.tsx'));
  const offenders: string[] = [];
  for (const file of pages) {
    const src = read('src', 'pages', file);
    // 任意页里出现「notify 紧邻字面 xxx已复制」即视为分叉（密钥专属「已复制到剪贴板」除外，
    // 它不可带摘要，已在内联注释说明并走 copyWithManualFallback）。
    if (/notify\(`[^`]*已复制`/.test(src) && !/已复制到剪贴板/.test(src)) {
      offenders.push(file);
    }
  }
  assert.deepEqual(offenders, [], `这些页面自写了复制回执，应改走 copyWithToast：${offenders.join(', ')}`);
});
