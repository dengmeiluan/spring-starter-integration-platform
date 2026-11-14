# ES Console 统一可调工作区 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为 ES Console 建立统一的可调工作区能力，并先接入 DevTools 与 DslQuery 两个高频试点，让请求体、响应、条件树、DSL 和结果区支持拖拽、预设、聚焦、键盘调整和按视口持久化。

**Architecture:** 新增纯函数布局模型、复合键布局偏好存储和视口档位 composable；用 `WorkbenchLayout`、`ResizablePane`、`SplitHandle`、`FocusableSurface` 组成轻量布局层。试点页面只声明 pane，不再自行维护 pointer/mousemove 和布局 storage；现有查询执行、DSL 同步、DevTools tab/历史/收藏和后端接口保持不变。

**Tech Stack:** Vue 3 `<script setup>`、TypeScript、Pinia 现有 store、Vitest 4 + happy-dom、现有 CSS token；不引入第三方 split-pane 依赖。

---

## 0. 执行前隔离和基线

**Files:**

- 当前 checkout：按用户要求不创建或切换 worktree；先记录 `git status --short`，只修改本计划列出的 console 文件和本计划文档，保留其余用户改动。
- Read: `docs/superpowers/specs/2026-08-17-es-console-resizable-workbench-design.md`
- Read: `docs/superpowers/specs/2026-08-07-query-workbench-redesign-design.md`
- Read: `docs/superpowers/specs/2026-08-10-devtools-body-intelligence-design.md`
- Read: `es-rebuild-spring-boot-starter/console/src/views/DevToolsView.vue`
- Read: `es-rebuild-spring-boot-starter/console/src/views/DslQueryView.vue`

- [ ] **Step 1: 检查当前 checkout 边界**

运行 `git status --short` 和 `git diff --name-only`，把现有 `infrastructure-*`、`.e2e` 日志、`.playwright-cli` 等路径记为不可触碰范围；后续命令均在当前 checkout 执行，不创建新分支或 worktree。

- [ ] **Step 2: 记录前端基线**

```powershell
Set-Location D:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console
npm test
npm run typecheck
npm run build
```

预期是基线全部通过、typecheck 无输出、build 成功。记录测试文件数和用例数，不把访问 `localhost:3000` 的 `ECONNREFUSED` 噪声误判为测试失败。

- [ ] **Step 3: 记录基线结果**

将测试文件数、用例数、typecheck/build 结果写入本次交接记录或最终报告，不为基线创建空提交，不修改生产代码。

---

## 1. 纯布局模型和尺寸约束

**Files:**

- Create: `es-rebuild-spring-boot-starter/console/src/utils/layout.ts`
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/layout.spec.ts`

目标：把尺寸计算、pane 优先级、预设和视口档位做成无 DOM 纯函数，先用测试锁定行为，后续 Vue 组件只调用这些函数。

- [ ] **Step 1: 写失败测试**

在 `layout.spec.ts` 中加入以下实际断言：

```ts
import { describe, expect, it } from 'vitest';
import {
  clampPaneSize,
  distributePreset,
  getViewportProfile,
  migrateLegacySplit,
  type PaneConstraint,
} from '../utils/layout';

const pane: PaneConstraint = { id: 'request', min: 240, max: 720, defaultSize: 360 };

describe('layout pure functions', () => {
  it('clamps invalid, below-min and above-max sizes', () => {
    expect(clampPaneSize(Number.NaN, pane, 900)).toBe(360);
    expect(clampPaneSize(80, pane, 900)).toBe(240);
    expect(clampPaneSize(900, pane, 900)).toBe(720);
  });

  it('uses available space when max is not reachable', () => {
    expect(clampPaneSize(600, { min: 240, max: 'available', defaultSize: 360 }, 500)).toBe(500);
  });

  it('creates deterministic presets without violating minimums', () => {
    expect(distributePreset('equal', 1000, [
      { id: 'request', min: 240, defaultSize: 360 },
      { id: 'response', min: 240, defaultSize: 420 },
    ])).toEqual({ request: 500, response: 500 });
    expect(distributePreset('editor-first', 700, [
      { id: 'editor', min: 240, defaultSize: 360 },
      { id: 'result', min: 240, defaultSize: 420 },
    ])).toEqual({ editor: 460, result: 240 });
  });

  it('classifies embedded, compact, standard and wide containers', () => {
    expect(getViewportProfile(866, 700)).toBe('embedded');
    expect(getViewportProfile(1000, 700)).toBe('compact');
    expect(getViewportProfile(1280, 700)).toBe('standard');
    expect(getViewportProfile(1920, 900)).toBe('wide');
  });

  it('migrates the existing query-builder split once', () => {
    expect(migrateLegacySplit('560', 'query-builder.tree')).toEqual({ size: 560, source: 'legacy' });
    expect(migrateLegacySplit(null, 'query-builder.tree')).toBeNull();
  });
});
```

- [ ] **Step 2: 运行失败测试**

```powershell
Set-Location D:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console
npx vitest run src/__tests__/layout.spec.ts
```

预期：FAIL，提示 `../utils/layout` 不存在或导出函数不存在。

- [ ] **Step 3: 实现纯函数**

`layout.ts` 定义以下类型和函数，保持无浏览器依赖：

```ts
export type ViewportProfile = 'embedded' | 'compact' | 'standard' | 'wide';
export type LayoutPreset = 'equal' | 'editor-first' | 'result-first' | 'reset';
export type PaneSizeLimit = number | 'available';

export interface PaneConstraint {
  id: string;
  min: number;
  defaultSize: number;
  max?: PaneSizeLimit;
}

export function clampPaneSize(value: number, pane: PaneConstraint, available: number): number {
  const base = Number.isFinite(value) ? value : pane.defaultSize;
  const max = pane.max === 'available' || pane.max == null ? available : Math.min(pane.max, available);
  return Math.round(Math.max(pane.min, Math.min(base, Math.max(pane.min, max))));
}

export function getViewportProfile(width: number, height: number): ViewportProfile {
  if (width < 900 || (width < 1000 && height < 620)) return 'embedded';
  if (width < 1100 || height < 560) return 'compact';
  if (width >= 1600) return 'wide';
  return 'standard';
}

export function migrateLegacySplit(raw: string | null, paneId: string): { size: number; source: 'legacy' } | null {
  if (paneId !== 'query-builder.tree' || raw == null) return null;
  const size = Number(raw);
  return Number.isFinite(size) && size > 0 ? { size, source: 'legacy' } : null;
}
```

`distributePreset` 必须按 pane 顺序计算、优先满足 min、最后把剩余空间给 flex pane；`reset` 返回每个 pane 的 defaultSize。不要在此文件读取 `window`、`localStorage` 或 Vue ref。

- [ ] **Step 4: 运行通过测试**

```powershell
npx vitest run src/__tests__/layout.spec.ts
```

预期：新增 5 个用例全部 PASS。

- [ ] **Step 5: 提交**

```powershell
git add es-rebuild-spring-boot-starter/console/src/utils/layout.ts es-rebuild-spring-boot-starter/console/src/__tests__/layout.spec.ts
git commit -m "feat(console): add pure resizable layout model"
```

---

## 2. 布局偏好和视口档位 composable

**Files:**

- Create: `es-rebuild-spring-boot-starter/console/src/composables/useLayoutPreferences.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/composables/useViewportProfile.ts`
- Test: `es-rebuild-spring-boot-starter/console/src/__tests__/layoutPreferences.spec.ts`

- [ ] **Step 1: 写失败测试**

测试必须覆盖以下行为：

```ts
it('uses a target/route/mode/profile scoped key', () => {
  const state = createLayoutPreferences({ target: 'qa', route: '/devtools', mode: 'search', profile: 'standard' });
  state.setPane('devtools.search.request', { size: 380, collapsed: false });
  expect(localStorage.getItem('es-console.layout.v1:qa:/devtools:search:standard')).toContain('380');
});

it('ignores malformed snapshots and clamps restored sizes', () => {
  localStorage.setItem('es-console.layout.v1:qa:/devtools:search:standard', '{bad');
  const state = createLayoutPreferences({ target: 'qa', route: '/devtools', mode: 'search', profile: 'standard' });
  expect(state.snapshot.value.panes).toEqual({});
});

it('does not leak one target or viewport into another', () => {
  const qa = createLayoutPreferences({ target: 'qa', route: '/devtools', mode: 'search', profile: 'standard' });
  qa.setPane('devtools.search.response', { size: 600 });
  const prod = createLayoutPreferences({ target: 'prod', route: '/devtools', mode: 'search', profile: 'embedded' });
  expect(prod.snapshot.value.panes).toEqual({});
});

it('updates profile after a resize event and cleans the listener', () => {
  const ctl = useViewportProfile();
  expect(ctl.profile.value).toBeTruthy();
  ctl.dispose();
});
```

- [ ] **Step 2: 运行失败测试**

```powershell
npx vitest run src/__tests__/layoutPreferences.spec.ts
```

预期：FAIL，提示 composable 和 `createLayoutPreferences` 未定义。

- [ ] **Step 3: 实现 `useLayoutPreferences`**

使用以下稳定接口，不复用 `usePref` 的单键格式：

```ts
export interface LayoutScope {
  target: string;
  route: string;
  mode: string;
  profile: ViewportProfile;
}

export interface PaneState {
  size: number;
  collapsed?: boolean;
}

export interface LayoutSnapshot {
  version: 1;
  updatedAt: number;
  panes: Record<string, PaneState>;
}

export function layoutStorageKey(scope: LayoutScope): string {
  return `es-console.layout.v1:${scope.target || 'host'}:${scope.route}:${scope.mode}:${scope.profile}`;
}

export function createLayoutPreferences(scope: LayoutScope) {
  // 读取时校验 version、pane state 和 finite size；坏值回退空 snapshot。
  // setPane 只在调用时写 localStorage，拖拽 move 阶段不得调用它。
  // reset 清除当前 scope 的 key，并返回空 pane snapshot。
}
```

实现要求：

- `target` 空值归一为 `host`；
- route 使用 `route.path`，不能使用带 query 的完整 URL；
- mode 由页面显式传入，默认 `default`；
- 所有写入包一层 `try/catch`，存储满或隐私模式只回退内存态；
- `setPane` 接受可选 `collapsed`，未知字段不写入；
- `restorePane(id, constraint, available)` 统一调用 `clampPaneSize`；
- 旧 `es_console_qb_split` 只允许 `query-builder.tree` 在首次读取时迁移一次，迁移结果写入新 key，不删除旧 key。

- [ ] **Step 4: 实现 `useViewportProfile`**

`useViewportProfile.ts` 使用 `ResizeObserver` 观察传入容器；没有观察目标时回退 `window.innerWidth/innerHeight`。暴露：

```ts
export function useViewportProfile(target?: Ref<HTMLElement | undefined>): {
  width: Ref<number>;
  height: Ref<number>;
  profile: ComputedRef<ViewportProfile>;
  dispose: () => void;
}
```

要求：

- `ResizeObserver` 回调使用 `contentRect`；
- `window.resize` 只做兜底且通过 120ms debounce 更新；
- `dispose` 必须移除 observer 和 window listener；
- 初始值沿用当前 `app.viewportW` 语义，但不直接修改 Pinia store；
- iframe 的判断来自实际容器宽度，不从 `window.parent` 推测尺寸。

- [ ] **Step 5: 运行通过测试**

```powershell
npx vitest run src/__tests__/layoutPreferences.spec.ts
```

预期：所有 storage scope、坏值、迁移和 dispose 用例 PASS。

- [ ] **Step 6: 提交**

```powershell
git add es-rebuild-spring-boot-starter/console/src/composables/useLayoutPreferences.ts es-rebuild-spring-boot-starter/console/src/composables/useViewportProfile.ts es-rebuild-spring-boot-starter/console/src/__tests__/layoutPreferences.spec.ts
git commit -m "feat(console): persist scoped layout preferences"
```

---

## 3. ResizablePane 和 SplitHandle

**Files:**

- Create: `es-rebuild-spring-boot-starter/console/src/components/ResizablePane.vue`
- Create: `es-rebuild-spring-boot-starter/console/src/components/SplitHandle.vue`
- Test: `es-rebuild-spring-boot-starter/console/src/components/__tests__/resizablePane.spec.ts`

- [ ] **Step 1: 写失败组件测试**

使用项目现有 `createApp` 手工挂载方式，不引入 `@vue/test-utils`。测试以下 DOM 和行为：

```ts
it('renders a separator with keyboard semantics', () => {
  const host = mountResizable({ axis: 'vertical', size: 360, min: 240, max: 720 });
  const handle = host.querySelector('[role="separator"]') as HTMLElement;
  expect(handle.getAttribute('aria-orientation')).toBe('vertical');
  expect(handle.getAttribute('aria-valuemin')).toBe('240');
  expect(handle.getAttribute('aria-valuemax')).toBe('720');
});

it('moves by keyboard step and emits one final size', async () => {
  const host = mountResizable({ axis: 'vertical', size: 360, min: 240, max: 720 });
  const handle = host.querySelector('[role="separator"]') as HTMLElement;
  handle.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true }));
  await nextTick();
  expect(host.querySelector('[data-pane-size]')?.getAttribute('data-pane-size')).toBe('368');
});

it('clamps pointer movement and releases capture on cancel', () => {
  const host = mountResizable({ axis: 'vertical', size: 360, min: 240, max: 720 });
  const handle = host.querySelector('[role="separator"]') as HTMLElement;
  handle.dispatchEvent(new PointerEvent('pointerdown', { clientX: 400, bubbles: true }));
  window.dispatchEvent(new PointerEvent('pointermove', { clientX: 50, buttons: 1 }));
  window.dispatchEvent(new PointerEvent('pointercancel'));
  expect(host.querySelector('[data-pane-size]')?.getAttribute('data-pane-size')).toBe('240');
});

it('double click emits reset and unmount removes listeners', () => {
  const mounted = mountResizable({ axis: 'vertical', size: 360, min: 240, max: 720 });
  const handle = mounted.host.querySelector('[role="separator"]') as HTMLElement;
  handle.dispatchEvent(new MouseEvent('dblclick', { bubbles: true }));
  expect(mounted.events).toContainEqual({ type: 'reset' });
  mounted.app.unmount();
});
```

- [ ] **Step 2: 运行失败测试**

```powershell
npx vitest run src/components/__tests__/resizablePane.spec.ts
```

预期：FAIL，组件文件和 separator DOM 尚不存在。

- [ ] **Step 3: 实现 `SplitHandle.vue`**

实现 props 和事件：

```ts
defineProps<{
  axis: 'horizontal' | 'vertical';
  size: number;
  min: number;
  max: number;
  label: string;
}>();

const emit = defineEmits<{
  (e: 'resize', size: number): void;
  (e: 'resize-end', size: number): void;
  (e: 'reset'): void;
}>();
```

行为：

- `role="separator"`、`tabindex="0"`、`aria-orientation`、`aria-valuenow/min/max`；
- Arrow 按 8px，Shift+Arrow 按 32px；Home/End/R/Enter 行为按设计文档；
- pointerdown 记录起始坐标和尺寸，优先 `setPointerCapture`；
- pointermove 通过 emit 传出 clamp 后 size，使用 requestAnimationFrame 合并 DOM 更新；
- pointerup/pointercancel/dblclick 都清理状态；
- `@pointerdown.prevent` 只阻止文本选择，不阻止内容 pane 的键盘焦点；
- CSS 只使用 `--line`、`--line-hover`、`--ac` 等既有 token，不引入颜色常量。

- [ ] **Step 4: 实现 `ResizablePane.vue`**

`ResizablePane` 接收 `id`、`axis`、`size`、`min`、`max`、`collapsed`、`collapsible`、`focusable` 和 `title`，内部渲染：

```vue
<section class="rp" :class="{ collapsed }" :style="paneStyle" :data-pane-id="id">
  <header v-if="title" class="rp-title">
    <span>{{ title }}</span>
    <button v-if="collapsible" type="button" :aria-expanded="!collapsed" @click="toggleCollapse">
      {{ collapsed ? '展开' : '收起' }}
    </button>
  </header>
  <div v-show="!collapsed" class="rp-content"><slot /></div>
  <SplitHandle
    v-if="!collapsed && !last"
    :axis="axis"
    :size="size"
    :min="min"
    :max="typeof max === 'number' ? max : available"
    :label="title || id"
    @resize="emit('resize', $event)"
  />
</section>
```

不要让 `ResizablePane` 自己读取 storage；它只受控接收 size，并在 emit 中报告变化。这样布局容器可以批量应用预设和 snapshot。

- [ ] **Step 5: 运行组件测试**

```powershell
npx vitest run src/components/__tests__/resizablePane.spec.ts
```

预期：separator aria、键盘步进、指针 clamp、双击 reset 和卸载清理用例 PASS。

- [ ] **Step 6: 提交**

```powershell
git add es-rebuild-spring-boot-starter/console/src/components/ResizablePane.vue es-rebuild-spring-boot-starter/console/src/components/SplitHandle.vue es-rebuild-spring-boot-starter/console/src/components/__tests__/resizablePane.spec.ts
git commit -m "feat(console): add accessible resizable panes"
```

---

## 4. WorkbenchLayout 和 FocusableSurface

**Files:**

- Create: `es-rebuild-spring-boot-starter/console/src/components/WorkbenchLayout.vue`
- Create: `es-rebuild-spring-boot-starter/console/src/components/FocusableSurface.vue`
- Test: `es-rebuild-spring-boot-starter/console/src/components/__tests__/workbenchLayout.spec.ts`

- [ ] **Step 1: 写失败组件测试**

测试使用固定的 pane specs 和 fake `getBoundingClientRect()`，断言：

```ts
type MountWorkbenchOptions = {
  profile: ViewportProfile;
  panes: WorkbenchPaneSpec[];
};

declare function mountWorkbench(options: MountWorkbenchOptions): {
  host: HTMLElement;
  app: App;
  trigger: HTMLElement;
  routeBefore: string;
};

const TWO_PANES: WorkbenchPaneSpec[] = [
  { id: 'request', role: 'request', axis: 'vertical', minSize: 240, defaultSize: 360 },
  { id: 'response', role: 'response', axis: 'vertical', minSize: 240, defaultSize: 420 },
];

it('renders pane sizes from specs and keeps every pane above min', () => {
  const host = mountWorkbench({
    profile: 'standard',
    panes: [
      { id: 'request', role: 'request', axis: 'vertical', minSize: 240, defaultSize: 360 },
      { id: 'response', role: 'response', axis: 'vertical', minSize: 240, defaultSize: 420 },
    ],
  });
  expect(Number(host.querySelector('[data-pane-id="request"]')?.getAttribute('data-pane-size'))).toBeGreaterThanOrEqual(240);
});

it('applies equal and editor-first presets without changing route state', () => {
  const { host, routeBefore } = mountWorkbench({ profile: 'standard', panes: TWO_PANES });
  host.querySelector('[data-layout-preset="equal"]')?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  expect(location.hash).toBe(routeBefore);
  expect(host.querySelector('[data-pane-id="request"]')?.getAttribute('data-pane-size')).toBe('500');
});

it('switches embedded profile to stacked layout', () => {
  const host = mountWorkbench({ profile: 'embedded', panes: TWO_PANES });
  expect(host.querySelector('.wl')?.classList.contains('stacked')).toBe(true);
});

it('focuses a pane, traps exit on Escape and restores the trigger focus', async () => {
  const { host, trigger } = mountWorkbench({ profile: 'standard', panes: TWO_PANES });
  trigger.focus();
  host.querySelector('[data-focus-pane="response"]')?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  await nextTick();
  expect(document.querySelector('[data-focused-pane="response"]')).toBeTruthy();
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  await nextTick();
  expect(document.activeElement).toBe(trigger);
});
```

- [ ] **Step 2: 运行失败测试**

```powershell
npx vitest run src/components/__tests__/workbenchLayout.spec.ts
```

预期：FAIL，组件文件和 layout preset/focus DOM 尚不存在。

- [ ] **Step 3: 实现 `WorkbenchLayout.vue`**

公开 props/事件：

```ts
interface WorkbenchPaneSpec {
  id: string;
  role: PaneRole;
  axis?: 'horizontal' | 'vertical';
  minSize: number;
  defaultSize: number | 'flex';
  maxSize?: number | 'available';
  collapsible?: boolean;
  focusable?: boolean;
  persist?: boolean;
}

const props = defineProps<{
  scope: LayoutScope;
  panes: WorkbenchPaneSpec[];
  axis?: 'horizontal' | 'vertical';
  profile?: ViewportProfile;
  mode?: string;
}>();

const emit = defineEmits<{
  (e: 'pane-resize', id: string, size: number): void;
  (e: 'pane-reset', id: string): void;
  (e: 'layout-reset'): void;
}>();
```

实现顺序：

1. 用 `useLayoutPreferences` 读取当前 scope snapshot；
2. 对每个 pane 计算 default、restored 和 clamped size；
3. 用 `ResizeObserver` 获取 `.wl-body` 可用宽高；
4. `profile` 为 embedded/compact 时给根节点加 `stacked`，隐藏横向 split handle，pane 依次上下排列；
5. `setPane` 只在 resize-end、preset、collapse、reset 时调用；
6. 工具栏提供 `data-layout-preset` 按钮和 `data-layout-reset` 按钮；
7. pane slot 名统一为 `pane-${id.replaceAll('.', '-')}`，例如 `devtools.search.request` 映射为 `pane-devtools-search-request`；
8. 通过 slot props 暴露 `focusPane(id)`、`isFocused(id)`、`restoreDefault(id)`；
9. 不修改当前 route、query、hash 或业务 store。

预设算法统一调用 `layout.ts` 的 `distributePreset`；不要在组件中复制 equal/editor-first 计算。

- [ ] **Step 4: 实现 `FocusableSurface.vue`**

props 和事件：

```ts
const props = defineProps<{
  paneId: string;
  title: string;
  enabled?: boolean;
}>();
const emit = defineEmits<{ (e: 'update:enabled', value: boolean): void }>();
```

行为：

- 进入聚焦时记录 `document.activeElement`；
- Teleport 到 body，根节点设置 `role="dialog"`、`aria-modal="true"` 和标题关联；
- `document` 级 Escape listener 只在 enabled 时注册；
- 关闭时恢复触发元素焦点、body overflow 和 listener；
- 聚焦层只改变视觉容器，不复制 slot 内业务状态；
- 聚焦按钮带 `data-focus-pane` 和可读 aria-label；
- 组件卸载时强制清理，避免 body 永久锁滚动。

- [ ] **Step 5: 运行组件测试**

```powershell
npx vitest run src/components/__tests__/workbenchLayout.spec.ts
```

预期：尺寸、预设、embedded stacking、聚焦、Escape 和焦点恢复用例 PASS。

- [ ] **Step 6: 提交**

```powershell
git add es-rebuild-spring-boot-starter/console/src/components/WorkbenchLayout.vue es-rebuild-spring-boot-starter/console/src/components/FocusableSurface.vue es-rebuild-spring-boot-starter/console/src/components/__tests__/workbenchLayout.spec.ts
git commit -m "feat(console): compose workbench layout and focus mode"
```

---

## 5. DevTools 请求/响应试点接入

**Files:**

- Modify: `es-rebuild-spring-boot-starter/console/src/views/DevToolsView.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/devxThreeState.spec.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/__tests__/devtoolsLayout.spec.ts`

不改 DevTools 的 tab、历史、收藏、curl 导入、执行/取消和响应数据格式。只把 body 和 response 外层放进共享布局。

- [ ] **Step 1: 写失败接线测试**

`devtoolsLayout.spec.ts` 挂载真实 `DevToolsView`，沿用 `devxThreeState.spec.ts` 的 Monaco、API、store stub；断言：

```ts
it('renders request and response panes with stable IDs and minimum heights', async () => {
  const host = mountDevTools();
  await settle();
  expect(host.querySelector('[data-pane-id="devtools.search.request"]')).toBeTruthy();
  expect(host.querySelector('[data-pane-id="devtools.search.response"]')).toBeTruthy();
  expect(host.querySelector('[data-focus-pane="devtools.search.response"]')).toBeTruthy();
});

it('keeps existing execute and cancel behavior when layout controls are used', async () => {
  const host = mountDevTools();
  clickRun(host);
  expect(apiRunCalls).toHaveLength(1);
  host.querySelector('[data-layout-preset="result-first"]')?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  expect(apiRunCalls).toHaveLength(1);
});

it('restores a response pane size after remount', async () => {
  localStorage.setItem('es-console.layout.v1:qa:/devtools:search:standard', JSON.stringify({
    version: 1, updatedAt: Date.now(), panes: { 'devtools.search.response': { size: 600 } },
  }));
  const host = mountDevTools();
  await settle();
  expect(host.querySelector('[data-pane-id="devtools.search.response"]')?.getAttribute('data-pane-size')).toBe('600');
});
```

- [ ] **Step 2: 运行失败测试**

```powershell
npx vitest run src/__tests__/devtoolsLayout.spec.ts
```

预期：FAIL，当前页面没有 `data-pane-id`、focus button 或 layout preset。

- [ ] **Step 3: 改造 DevTools 模板**

保留现有 method/path toolbar 和 tab 区域，把 `dt-body` 内 body/response 两块替换为：

```vue
<WorkbenchLayout
  :scope="{ target: layoutTarget, route: '/devtools', mode: 'search', profile: profile }"
  :panes="DEVTOOLS_PANES"
  :profile="profile"
>
  <template #pane-devtools-search-request="{ focus }">
    <FocusableSurface pane-id="devtools.search.request" title="请求体" :enabled="focus.request">
      <MonacoEditor v-model="cur.body" height="320px" :dsl-assist="dslAssist" />
    </FocusableSurface>
  </template>
  <template #pane-devtools-search-response="{ focus }">
    <FocusableSurface pane-id="devtools.search.response" title="响应" :enabled="focus.response">
      <MonacoEditor v-if="cur.result" :model-value="cur.result" :language="respLang" :readonly="true" height="320px" />
      <EmptyState v-else :icon="TerminalSquare" text="输入 REST 请求执行" hint="快捷键 Ctrl+Enter" />
    </FocusableSurface>
  </template>
</WorkbenchLayout>
```

实际接线必须匹配 `WorkbenchLayout` 的最终 slot 契约；如果最终采用 `v-for` pane slot，则保持 pane ID 与 `DEVTOOLS_PANES` 一一对应。`DEVTOOLS_PANES` 固定定义：

```ts
const DEVTOOLS_PANES = [
  { id: 'devtools.search.request', role: 'request', axis: 'vertical', minSize: 240, defaultSize: 360, maxSize: 'available', focusable: true, persist: true },
  { id: 'devtools.search.response', role: 'response', axis: 'vertical', minSize: 240, defaultSize: 420, maxSize: 'available', focusable: true, persist: true },
] as const;
```

请求 body Monaco 的默认值从 220px 提到 320px，但最终高度由 pane size 控制。响应 Monaco 保持只读、语言识别、折叠和 Ctrl+F，不在此任务解析 envelope。

- [ ] **Step 4: 接入 viewport profile 和快捷键**

在 `DevToolsView.vue` 中使用 `useViewportProfile` 绑定 layout body 容器；`layoutTarget` 从现有 store 的活动目标稳定标识计算，空值回退 `host`，不得把响应内容或 endpoint 写进布局 key。将 `Ctrl/Cmd+Shift+F` 交给 `FocusableSurface`，只在编辑器或响应 pane 有焦点时触发。

- [ ] **Step 5: 运行试点测试和原有 DevX 测试**

```powershell
npx vitest run src/__tests__/devtoolsLayout.spec.ts src/__tests__/devxThreeState.spec.ts src/__tests__/devtoolsSmartAssist.spec.ts
```

预期：新布局测试和原有 DevTools 三态、智能补全测试全部 PASS；执行调用数不能因 preset 或 focus 变化而增加。

- [ ] **Step 6: 提交**

```powershell
git add es-rebuild-spring-boot-starter/console/src/views/DevToolsView.vue es-rebuild-spring-boot-starter/console/src/__tests__/devtoolsLayout.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/devxThreeState.spec.ts
git commit -m "feat(console): make DevTools panes resizable and focusable"
```

---

## 6. DslQuery 条件树/编辑器/结果区接入

**Files:**

- Modify: `es-rebuild-spring-boot-starter/console/src/views/DslQueryView.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/dslTreeSync.spec.ts`
- Create: `es-rebuild-spring-boot-starter/console/src/__tests__/dslLayout.spec.ts`

- [ ] **Step 1: 写失败接线测试**

沿用现有 DslQuery 的 mapping、Monaco 和 API stub，新增断言：

```ts
declare function mountDslQuery(options: { target: string; view: 'builder' | 'raw' }): HTMLElement;

it('exposes tree, editor and result panes with stable IDs', async () => {
  const host = mountDslQuery({ target: 'qa', view: 'builder' });
  await settle();
  expect(host.querySelector('[data-pane-id="query-builder.tree"]')).toBeTruthy();
  expect(host.querySelector('[data-pane-id="query-builder.editor"]')).toBeTruthy();
  expect(host.querySelector('[data-pane-id="query-builder.result"]')).toBeTruthy();
});

it('migrates legacy tree width without changing DSL or query calls', async () => {
  localStorage.setItem('es_console_qb_split', '560');
  const host = mountDslQuery({ target: 'qa', view: 'builder' });
  await settle();
  expect(host.querySelector('[data-pane-id="query-builder.tree"]')?.getAttribute('data-pane-size')).toBe('560');
  expect(queryCalls).toHaveLength(0);
  expect(dslValue()).toContain('match_all');
});

it('keeps AST sync and query execution unchanged after a layout preset', async () => {
  const host = mountDslQuery({ target: 'qa', view: 'builder' });
  setDsl(host, '{"query":{"term":{"status":"OPEN"}}}');
  await settle();
  host.querySelector('[data-layout-preset="editor-first"]')?.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  expect(dslValue()).toContain('status');
  expect(queryCalls).toHaveLength(0);
});
```

- [ ] **Step 2: 运行失败测试**

```powershell
npx vitest run src/__tests__/dslLayout.spec.ts src/__tests__/dslTreeSync.spec.ts
```

预期：新布局选择器断言失败，已有 AST 同步测试保持通过。

- [ ] **Step 3: 声明 DslQuery panes**

在 `DslQueryView.vue` 中定义：

```ts
const DSL_PANES = [
  { id: 'query-builder.tree', role: 'tree', axis: 'horizontal', minSize: 320, defaultSize: 560, maxSize: 'available', collapsible: true, focusable: true, persist: true },
  { id: 'query-builder.editor', role: 'editor', axis: 'vertical', minSize: 240, defaultSize: 360, maxSize: 'available', focusable: true, persist: true },
  { id: 'query-builder.result', role: 'result', axis: 'vertical', minSize: 240, defaultSize: 420, maxSize: 'available', collapsible: true, focusable: true, persist: true },
] as const;
```

将现有 `.dq-main` 改为嵌套共享布局：外层 `WorkbenchLayout axis="horizontal"` 放置 `query-builder.tree` 和一个 `query-builder.workspace` 结构 pane，内层 `WorkbenchLayout axis="vertical"` 放置 `query-builder.editor` 与 `query-builder.result`。`query-builder.workspace` 仅作为结构容器（`persist=false`、`defaultSize='flex'`），不展示额外业务标题；结果区原本位于 `.dq-main` 之后的查询结果、聚合、错误和空态整体移动到内层 result slot。保留 `QueryTreePane`、`useTreeDslSync`、Monaco ref、profile 开关、历史、URL 分享和删除/新建文档逻辑。

- [ ] **Step 4: 迁移旧 split 宽度**

删除 DslQueryView 内部的 `treeW`、`onSplitDown`、`onWinMove`、`onWinUp` 和对应 window listener。首次创建 `query-builder.tree` pane 时调用 `migrateLegacySplit(localStorage.getItem('es_console_qb_split'), 'query-builder.tree')`，通过布局偏好写入新版本 snapshot；保留旧 key 只读，不继续更新。

在 ≤1100px 视口中由 `WorkbenchLayout` 负责上下布局，删除 DslQueryView 内部与新布局冲突的 `.dq-split` 事件和宽度 inline style，但保留页面特有的结果/错误样式。

- [ ] **Step 5: 提供 pane focus 入口**

编辑器 toolbar 的格式化、执行、分享按钮保持原位置；只在编辑器、树、结果面板标题增加 focus button。聚焦不会改变 `view`、`activeDoc`、`dsl` 或 `resp`。

- [ ] **Step 6: 运行 DslQuery 测试**

```powershell
npx vitest run src/__tests__/dslLayout.spec.ts src/__tests__/dslTreeSync.spec.ts src/__tests__/queryAst.spec.ts src/__tests__/queryAstW2.spec.ts src/components/__tests__/queryTreeSync.spec.ts
```

预期：布局测试 PASS；AST 往返、条件树同步、嵌套 bool 和已有拖拽行为全部 PASS；不产生额外查询调用。

- [ ] **Step 7: 提交**

```powershell
git add es-rebuild-spring-boot-starter/console/src/views/DslQueryView.vue es-rebuild-spring-boot-starter/console/src/__tests__/dslLayout.spec.ts es-rebuild-spring-boot-starter/console/src/__tests__/dslTreeSync.spec.ts
git commit -m "feat(console): move query workbench into shared layout"
```

---

## 7. 共享布局样式、窄屏和主题验收

**Files:**

- Modify: `es-rebuild-spring-boot-starter/console/src/components/WorkbenchLayout.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/components/ResizablePane.vue`
- Modify: `es-rebuild-spring-boot-starter/console/src/components/SplitHandle.vue`
- Create: `es-rebuild-spring-boot-starter/console/src/__tests__/layoutResponsive.spec.ts`

- [ ] **Step 1: 写响应式失败测试**

测试至少断言：

```ts
declare function mountWorkbenchWithSize(
  width: number,
  height: number,
  options: MountWorkbenchOptions,
): HTMLElement;

it('uses stacked layout at embedded width', () => {
  const host = mountWorkbenchWithSize(866, 700, { profile: 'embedded', panes: TWO_PANES });
  expect(host.querySelector('.wl.stacked')).toBeTruthy();
  expect(host.querySelectorAll('[data-split-axis="horizontal"]').length).toBe(0);
});

it('does not shrink a primary pane below its readability minimum', () => {
  const host = mountWorkbenchWithSize(500, 400, {
    profile: 'embedded',
    panes: [
      { id: 'devtools.search.request', role: 'request', axis: 'vertical', minSize: 240, defaultSize: 360 },
      { id: 'devtools.search.response', role: 'response', axis: 'vertical', minSize: 240, defaultSize: 420 },
    ],
  });
  expect(Number(host.querySelector('[data-pane-id="devtools.search.request"]')?.getAttribute('data-pane-size'))).toBeGreaterThanOrEqual(240);
});

it('keeps dark/light tokens and does not introduce hard-coded theme colors', () => {
  expect(readComponentStyle('WorkbenchLayout.vue')).not.toMatch(/#[0-9a-f]{3,8}/i);
});
```

- [ ] **Step 2: 运行失败测试**

```powershell
npx vitest run src/__tests__/layoutResponsive.spec.ts
```

预期：当前组件没有 stacked profile 或布局最小尺寸断言。

- [ ] **Step 3: 完成样式和最小尺寸约束**

样式要求：

- `.wl` 使用 `display:flex`、`min-width:0`、`min-height:0`；
- `.wl.stacked` 使用 `flex-direction:column`；
- pane 内容使用 `overflow:hidden`，内部内容自行滚动；
- editor/response/result pane 通过 `min-height` 和 `min-width` 保护可读区；
- split handle hover/active 使用现有 `--line-hover`、`--ac-soft`；
- 不在共享组件中写深色/浅色硬编码颜色；
- 小屏不出现页面级横向滚动；
- 窄屏下仍保留每个 pane 的标题、状态、计数和恢复入口。

- [ ] **Step 4: 运行响应式测试**

```powershell
npx vitest run src/__tests__/layoutResponsive.spec.ts
```

预期：embedded、compact、standard、wide 和主题 token 测试 PASS。

- [ ] **Step 5: 提交**

```powershell
git add es-rebuild-spring-boot-starter/console/src/components/WorkbenchLayout.vue es-rebuild-spring-boot-starter/console/src/components/ResizablePane.vue es-rebuild-spring-boot-starter/console/src/components/SplitHandle.vue es-rebuild-spring-boot-starter/console/src/__tests__/layoutResponsive.spec.ts
git commit -m "fix(console): enforce readable responsive workbench sizes"
```

---

## 8. 浏览器验证和可访问性回归

**Files:**

- Modify: `es-rebuild-spring-boot-starter/.e2e/r115-resizable-workbench.js` (create only in the worktree)
- Create: `es-rebuild-spring-boot-starter/.e2e/r115-resizable-workbench-report.json`

- [ ] **Step 1: 启动本地 Console**

沿用现有 `.e2e/start-qh-console-smoke.ps1` 或仓库既有启动脚本，确认页面可访问。登录接口不可用时，不伪造成功结果；使用现有 mock/host token 注入方式，或只记录阻塞原因。

- [ ] **Step 2: 编写浏览器探针**

`r115-resizable-workbench.js` 只使用现有 Playwright CLI 约定，记录每个视口：

```js
const viewports = [
  { name: 'w1440', width: 1440, height: 900 },
  { name: 'w1366', width: 1366, height: 768 },
  { name: 'w1024', width: 1024, height: 768 },
  { name: 'embedded', width: 866, height: 700 },
];
```

每个视口验证：

- 页面级 `scrollWidth <= clientWidth`；
- `data-pane-id` 存在且尺寸不低于 pane min；
- pointer drag 改变尺寸并写入 storage；
- refresh 后尺寸恢复；
- focus button 进入聚焦；
- Escape 退出并恢复焦点；
- preset 不改变请求体/DSL；
- embedded 档位使用 stacked layout；
- 深色和浅色主题下 split handle 可见。

- [ ] **Step 3: 运行浏览器探针**

```powershell
node .e2e/r115-resizable-workbench.js
```

预期：报告 JSON 中每个视口的 `overflowX=false`、`focusEscape=true`、`restore=true`、`minReadable=true`；若环境登录/后端不可用，报告必须显式记录 `blockedReason`，不能写成 PASS。

- [ ] **Step 4: 检查模态和键盘扫描**

```powershell
node scripts/scan-modals.mjs
```

本任务不修改 LoginOverlay/SetupWizard，但若新增 focusable surface 被扫描为 modal，必须补 `role`、Escape 和焦点恢复测试，不能通过隐藏扫描结果解决问题。

- [ ] **Step 5: 提交浏览器证据**

```powershell
git add es-rebuild-spring-boot-starter/.e2e/r115-resizable-workbench.js es-rebuild-spring-boot-starter/.e2e/r115-resizable-workbench-report.json
git commit -m "test(console): verify resizable workbench across viewports"
```

---

## 9. 全量质量门和交接文档

**Files:**

- Modify: `es-rebuild-spring-boot-starter/console/DESIGN_SPEC.md`
- Modify: `es-rebuild-spring-boot-starter/console/README.md` (only if it documents DevTools/Query layout controls)
- Modify: `es-rebuild-spring-boot-starter/console/src/__tests__/pagesContract.spec.ts` (only if stable layout controls are part of page contract)

- [ ] **Step 1: 更新文档状态**

在 `DESIGN_SPEC.md` 中把统一可调工作区标记为 Wave 1 已实现范围，明确：

- DevTools 和 DslQuery 是第一批试点；
- JSON envelope viewer、表格列宽、审计详情和 ChangePlan 不属于本轮；
- 布局 storage key 是 `es-console.layout.v1:<target>:<route>:<mode>:<profile>`；
- embedded/compact 使用 stacked layout；
- 聚焦快捷键和 Escape 行为。

同时修正文档中与页面契约不一致的页数和“待开始”历史状态，但不要改动与本任务无关的发布记录。

- [ ] **Step 2: 运行前端全量检查**

```powershell
Set-Location D:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter\console
npm test
npm run typecheck
npm run build
node scripts/audit-three-state.mjs
```

预期：Vitest 全绿、vue-tsc 无错误、Vite build 成功、三态缺口为 0。测试输出中的连接拒绝噪声单独记录，不改变退出码解释。

- [ ] **Step 3: 运行 starter 包验证**

```powershell
Set-Location D:\idea_project\spring-starter-integration-platform\es-rebuild-spring-boot-starter
mvn -o clean package
```

若父 pom 不在本地仓，去掉 `-o` 重跑。然后核字节：

```powershell
Add-Type -AssemblyName System.IO.Compression.FileSystem
$jar = Get-Item target\es-rebuild-spring-boot-starter-*.jar
$zip = [System.IO.Compression.ZipFile]::OpenRead($jar.FullName)
($zip.Entries | Where-Object { $_.FullName -like 'BOOT-INF/*' }).Count
$zip.Dispose()
```

预期：`BUILD SUCCESS`、`BOOT-INF` 数量为 `0`。

- [ ] **Step 4: 变更审查**

```powershell
git diff HEAD~9..HEAD --stat
git diff HEAD~9..HEAD --check
git status --short
```

确认只包含布局组件、composable、DevTools/DslQuery 试点、测试、浏览器证据和必要文档；不得出现后端 API、审计存储、ChangePlan 或无关页面改动。

- [ ] **Step 5: 最终提交交接**

```powershell
git log --oneline -10
```

向用户汇报：改动文件、测试命令和结果、浏览器四档视口报告、已知环境阻塞，以及后续 Wave 2 的候选页面。不在本计划中执行 `mvn deploy` 或生产发布。

---

## 自审记录

### Spec coverage

- 纯布局模型、clamp、preset、viewport profile：Tasks 1–2。
- 复合 scope storage、坏值回退、旧 query split 迁移：Task 2 和 Task 6。
- pointer/keyboard/cancel/double-click：Task 3。
- Workbench 编排、stacked layout、最小可读尺寸：Tasks 4 和 7。
- 聚焦、Escape、焦点恢复、body scroll 清理：Task 4 和 Task 8。
- DevTools 请求/响应试点：Task 5。
- DslQuery 条件树/编辑器/结果区试点：Task 6。
- 错误降级、主题、性能和可访问性：Tasks 2–4、7–8。
- 四档视口浏览器验收和回滚证据：Tasks 8–9。

### Placeholder scan

计划不使用 `TBD`、`TODO`、`待定`、`实施时再决定` 或“写测试验证上述行为”这类未展开步骤。每个代码任务都声明了确切文件、测试命令、关键接口和预期结果。

### Type consistency

- `ViewportProfile`、`PaneConstraint`、`LayoutScope`、`PaneState` 和 `LayoutSnapshot` 在 Tasks 1–2 定义后保持同名。
- `query-builder.tree` 是旧 `es_console_qb_split` 迁移和新布局 snapshot 的唯一 pane ID。
- DevTools 使用 `devtools.search.request`、`devtools.search.response`；DslQuery 使用 `query-builder.tree`、`query-builder.editor`、`query-builder.result`，不会与历史 storage key 混用。
- `WorkbenchLayout` 负责偏好和 preset，`ResizablePane` 负责受控尺寸，`SplitHandle` 负责输入事件，`FocusableSurface` 负责聚焦生命周期，职责没有交叉。

### Scope guard

本计划不包含 JSON envelope 解析、表格列宽、审计二期、ChangePlan、场景首页或后端接口；这些内容保留为后续独立设计，避免 Wave 1 变成不可验证的大改造。
