import test from 'node:test';
import assert from 'node:assert/strict';
import { register } from 'node:module';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 手动复制兜底契约（2026-08-31 产线事故驱动）：
 * console 以 HTTP 非安全上下文嵌入门户 iframe——navigator.clipboard 不存在，
 * execCommand('copy') 强依赖 document.hasFocus() 且随时可能返回 false。
 * 契约：任何失败都必须落到 useManualCopyStore.openManualCopy（抽屉全选待 Ctrl+C），
 * 返回 'manual'；成功返回 'copied' 且不动 store。
 */
// manualCopy.ts 运行时引 clipboard.ts（vite 风格无扩展名）——测试进程内补解析。
register('./helpers/ts-extension-resolver.mjs', import.meta.url);

function defineNavigator(value: unknown) {
  Object.defineProperty(globalThis, 'navigator', { value, configurable: true });
}

test('copyWithManualFallback：成功路径返回 copied 且不打开兜底', async () => {
  const { copyWithManualFallback, useManualCopyStore } = await import(
    '../src/utils/manualCopy.ts'
  );
  const writes: string[] = [];
  defineNavigator({
    clipboard: { writeText: async (value: string) => { writes.push(value); } },
  });
  const outcome = await copyWithManualFallback('hello', 'DDL');
  assert.equal(outcome, 'copied');
  assert.deepEqual(writes, ['hello']);
  assert.equal(useManualCopyStore.getState().open, false);
});

test('copyWithManualFallback：失败路径返回 manual 并打开兜底抽屉', async () => {
  const { copyWithManualFallback, useManualCopyStore } = await import(
    '../src/utils/manualCopy.ts'
  );
  // 非安全上下文形态：clipboard 不存在；document 未定义 → legacy fallback 直接 false
  defineNavigator({});
  Object.defineProperty(globalThis, 'document', { value: undefined, configurable: true });
  const outcome = await copyWithManualFallback('CREATE TABLE t(id INT)', 'DDL');
  assert.equal(outcome, 'manual');
  const s = useManualCopyStore.getState();
  assert.equal(s.open, true);
  assert.equal(s.value, 'CREATE TABLE t(id INT)');
  assert.equal(s.label, 'DDL');
});

test('closeManualCopy 清空 value/label——残留内容会误导下一次 Ctrl+V', async () => {
  const { useManualCopyStore } = await import('../src/utils/manualCopy.ts');
  useManualCopyStore.getState().openManualCopy('secret-value', '密码');
  assert.equal(useManualCopyStore.getState().open, true);
  useManualCopyStore.getState().closeManualCopy();
  const s = useManualCopyStore.getState();
  assert.equal(s.open, false);
  assert.equal(s.value, '');
  assert.equal(s.label, '');
});

test('ManualCopyDrawer 全选必须轮询夺焦而非单次 select（rc-drawer 焦点竞态）', async () => {
  const { readFileSync } = await import('node:fs');
  const source = stripComments(readFileSync(new URL('../src/components/ManualCopyDrawer.tsx', import.meta.url), 'utf8'));
  // 2026-08-31 嵌套抽屉实测：rAF 单次 select 会被 rc-drawer 打开末尾的容器聚焦顶掉
  // （selectedLen=0，用户 Ctrl+C 拿不到内容）——必须轮询直到 textarea 持焦。
  assert.match(source, /attempts >= 12/);
  assert.match(source, /document\.activeElement === node/);
  assert.doesNotMatch(source, /afterOpenChange/);
  // 用户点击 textarea 时也要全选（onFocus 兜底）
  assert.match(source, /onFocus=\{\(event\) => event\.currentTarget\.select\(\)\}/);
});

// 216 批三用例共用的非安全上下文 mock：body 提供 appendChild/removeChild 桩，
// createElement 返回带 focus/select 的 textarea 桩（222 起 select 需模拟选区落地），
// querySelector 返回 null（无抽屉场景回退 body）。
// landable=true：模拟健康浏览器（select 后选区即文档选区，legacy 返回 'landed'）；
// landable=false：模拟选区被夺宿主（getSelection 恒空，legacy 走 'forced' 路径）。
function mockInsecureDocument(execCommand: () => boolean, hasFocus = true, landable = true) {
  let lastTextarea: { value: string; selectionEnd: number } | null = null;
  Object.defineProperty(globalThis, 'document', {
    value: {
      body: { appendChild() {}, removeChild() {} },
      hasFocus: () => hasFocus,
      querySelector: () => null,
      createElement: () => {
        const ta = {
          style: {}, readOnly: false, value: '',
          selectionStart: 0, selectionEnd: 0,
          focus() {},
          select() {
            this.selectionStart = 0;
            this.selectionEnd = this.value.length;
          },
          setSelectionRange() {},
        };
        lastTextarea = ta;
        return ta;
      },
      execCommand,
    },
    configurable: true,
  });
  // 222/223：落地验证走 window.getSelection().toString()——landable 模拟健康浏览器，
  // !landable 模拟选区被夺宿主（恒不落，legacy 走 forced→unverified 路径）
  Object.defineProperty(globalThis, 'window', {
    value: {
      isSecureContext: false,
      focus() {},
      getSelection: () => ({
        toString: () => (landable && lastTextarea && lastTextarea.selectionEnd === lastTextarea.value.length
          ? lastTextarea.value
          : ''),
        removeAllRanges() {},
      }),
    },
    configurable: true,
  });
}

test('216/223 批：非安全上下文乐观 execCommand——选区落地后返回 copied（干净 toast）', async () => {
  const { copyWithManualFallback, useManualCopyStore } = await import(
    '../src/utils/manualCopy.ts'
  );
  // 2026-09-09 用户指令「点击复制就该进剪贴板，不要弹窗」推翻 57 轮短路；
  // 223 批：选区验证落地（222 双验）的复制一律 verified——toast 不再拖
  // 「再次点击」长尾巴，只有落地不可考（forced）才保留 unverified 自救提示。
  defineNavigator({});
  mockInsecureDocument(() => true, true, true);
  const outcome = await copyWithManualFallback('hello-216', '探针');
  assert.equal(outcome, 'copied');
  assert.equal(useManualCopyStore.getState().open, false);
});

test('216/223 批：选区被夺（forced）时 unverified，同值重复点击→确定性开抽屉', async () => {
  const { copyWithManualFallback, useManualCopyStore } = await import(
    '../src/utils/manualCopy.ts'
  );
  defineNavigator({});
  // landable=false：选区永不落地的宿主（222 产线插桩实锤的假成功形态）
  mockInsecureDocument(() => true, true, false);
  // 第一次：forced→copied-unverified（toast 提示「粘贴为空请再次点击」）
  const first = await copyWithManualFallback('escape-value', '逃生探针');
  assert.equal(first, 'copied-unverified');
  // 用户发现粘贴为空再次点击同值——不再乐观尝试，直接开抽屉（确定性 100%）
  const second = await copyWithManualFallback('escape-value', '逃生探针');
  assert.equal(second, 'manual');
  const s = useManualCopyStore.getState();
  assert.equal(s.open, true);
  assert.equal(s.value, 'escape-value');
});

test('216 批：非安全上下文 execCommand 真失败（false）仍落抽屉', async () => {
  const { copyWithManualFallback, useManualCopyStore } = await import(
    '../src/utils/manualCopy.ts'
  );
  defineNavigator({});
  Object.defineProperty(globalThis, 'window', {
    value: { isSecureContext: false, focus() {} },
    configurable: true,
  });
  mockInsecureDocument(() => false, false);
  const outcome = await copyWithManualFallback('denied-value', '拒写探针');
  assert.equal(outcome, 'manual');
  assert.equal(useManualCopyStore.getState().open, true);
  useManualCopyStore.getState().closeManualCopy();
});

test('216 批：copiedToastText——unverified 追加自救指引，verified 不追加', async () => {
  const { copiedToastText, UNVERIFIED_COPY_HINT } = await import(
    '../src/utils/manualCopy.ts'
  );
  const verified = copiedToastText('DDL', 'CREATE TABLE t(id INT)', 'copied');
  assert.match(verified, /DDL已复制：CREATE TABLE/);
  assert.ok(!verified.includes(UNVERIFIED_COPY_HINT));
  const unverified = copiedToastText('DDL', 'CREATE TABLE t(id INT)', 'copied-unverified');
  assert.ok(unverified.includes(UNVERIFIED_COPY_HINT));
  assert.match(unverified, /再次点击复制/);
});

test('216 批源码锚点：57 轮短路已移除，isSecureContext 仅用于 unverified 标记', async () => {
  const { readFileSync } = await import('node:fs');
  const src = stripComments(readFileSync(
    new URL('../src/utils/clipboard.ts', import.meta.url), 'utf8',
  )).replace(/\s+/g, ' ');
  // 老短路形态（isSecureContext===false 直接 return false）不得复活——
  // 它让产线每次复制都弹窗，正是 216 批要消灭的体验
  assert.ok(!src.includes("isSecureContext === false) { return false; }"));
  // unverified 标记必须存在（219b 起为 insecure 三元形态）且只在 fallback 成功路径
  assert.ok(src.includes("insecure ? 'unverified' : 'verified'"));
  const unverifiedAt = src.indexOf("insecure ? 'unverified' : 'verified'");
  const execAt = src.indexOf("document.execCommand('copy')");
  assert.ok(execAt > 0, 'legacy execCommand 路径必须保留（乐观尝试的主体）');
  assert.ok(unverifiedAt > execAt, 'unverified 标记在 execCommand 定义之后（writeClipboardText 内）');
});

test('219b：clipboard API 缺失时同步直走 fallback——primary 一次都不被调用', async () => {
  const { writeClipboardText } = await import('../src/utils/clipboard.ts');
  // 用户复验终局：先绕异步圈（primary 必拒→race→catch）会让 execCommand 落进
  // 微任务，老内核 WebView 手势令牌失效→假成功。缺失时必须同步直走。
  defineNavigator({}); // clipboard 不存在
  Object.defineProperty(globalThis, 'window', {
    value: { isSecureContext: false }, configurable: true,
  });
  let primaryCalls = 0;
  let fallbackCalls = 0;
  const confidence = await writeClipboardText('v', {
    primaryWrite: async () => { primaryCalls += 1; },
    fallbackWrite: () => { fallbackCalls += 1; return true; },
  });
  assert.equal(primaryCalls, 0, 'clipboard 缺失时 primary 不得被调用（异步绕圈=假成功温床）');
  assert.equal(fallbackCalls, 1);
  assert.equal(confidence, 'unverified');
});

test('219b 源码锚点：缺失直走分支必须先于 writeWithTimeout', async () => {
  const { readFileSync } = await import('node:fs');
  const src = stripComments(readFileSync(
    new URL('../src/utils/clipboard.ts', import.meta.url), 'utf8',
  )).split('\n').filter((line) => !line.trim().startsWith('//')).join(' ').replace(/\s+/g, ' ');
  const directAt = src.indexOf("!navigator.clipboard?.writeText");
  const raceAt = src.indexOf('writeWithTimeout(');
  assert.ok(directAt > 0 && raceAt > 0 && directAt < raceAt,
    'clipboard 缺失直走分支必须先于异步 race——顺序反了假成功回归');
});

test('222 批源码锚点：抽屉宿主优选+选区落地验证+重试，禁 window.focus 回潮', async () => {
  const { readFileSync } = await import('node:fs');
  // 剥注释再断言——注释里会以「禁用 xxx」形式提到这些字面量，不剥会误伤
  const src = stripComments(readFileSync(
    new URL('../src/utils/clipboard.ts', import.meta.url), 'utf8',
  )).split('\n').filter((line) => !line.trim().startsWith('//')).join(' ').replace(/\s+/g, ' ');
  // 产线插桩实锤（222 前置实验）：真实点击链路 execCommand 瞬间 getSelection()=空、
  // activeElement=BUTTON——宿主夺选区是假成功真根因。
  assert.ok(src.includes("querySelector('.ant-drawer-open .ant-drawer-body')"),
    'textarea 宿主必须优选开着的抽屉 body（焦点陷阱内选区不被夺）');
  assert.ok(src.includes('selectionEnd === value.length'), 'select 后必须就地验证选区落地');
  assert.ok(src.includes('ta.focus()'), '第二击允许 ta.focus() 升档（元素级焦点，非文档级）');
  assert.ok(!src.includes('window.focus()'), 'window.focus() 在跨层 iframe 无效且有害，禁回潮');
  assert.ok(!src.includes('setSelectionRange'), '冗余调用禁回潮');
  assert.ok(!src.includes('readOnly'), 'ES 实证形态无 readOnly，禁回潮');
  assert.ok(!src.includes('2147483647'), '1px 可见 zIndex 形态已退役');
  assert.ok(src.includes("document.execCommand('copy')"), 'execCommand 乐观路径必须保留');
});

test('antd 自带 Typography copyable 禁入 src——它绕过 manualCopy 兜底链', async () => {
  // 2026-12-03：导出抽屉的审计回执曾用 <Typography.Text code copyable>——antd 内部
  // 直接走 navigator.clipboard；产线 HTTP iframe（非安全上下文）下该 API 不存在，
  // 点击静默无操作。全站复制必须走 manualCopy 兜底链（CopyButton / copyWithToast）。
  const { readFileSync, readdirSync } = await import('node:fs');
  const { join } = await import('node:path');
  const { fileURLToPath } = await import('node:url');
  const SRC = fileURLToPath(new URL('../src', import.meta.url));
  const copyableIn = (source: string) => /<Typography\.[A-Za-z]+[^>]*?(?<![-\w])copyable(?![-\w])/.test(stripComments(source));
  // 负控：JSX 属性会被抓、注释里的说明不算
  assert.equal(copyableIn('const A = () => <Typography.Text code copyable>x</Typography.Text>;'), true);
  assert.equal(copyableIn('// 历史：<Typography.Text code copyable>\nconst A = 1;'), false);
  const offenders: string[] = [];
  const walk = (dir: string): void => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full);
      } else if (/\.(ts|tsx)$/.test(entry.name) && copyableIn(readFileSync(full, 'utf8'))) {
        offenders.push(full.slice(SRC.length + 1).replace(/\\/g, '/'));
      }
    }
  };
  walk(SRC);
  assert.deepEqual(offenders, [], '出现 antd 自带 copyable——复制通道绕过 manualCopy 兜底（产线 iframe 下静默失败）');
});
