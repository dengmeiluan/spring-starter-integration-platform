// 68 轮主题架构：抓取亮→暗切换的全部 CSS 自定义属性 diff，生成静态暗色覆盖表
import { readFileSync } from 'node:fs';

const list = await (await fetch('http://127.0.0.1:9223/json/list')).json();
const tabs = list.filter((t) => t.type === 'page' && t.url.includes('127.0.0.1:8123'));
if (!tabs.length) throw new Error('no local tab');
const ws = new WebSocket(tabs[tabs.length - 1].webSocketDebuggerUrl);
await new Promise((resolve, reject) => {
  ws.addEventListener('open', resolve);
  ws.addEventListener('error', reject);
});
let nextId = 0;
const pending = new Map();
ws.addEventListener('message', (ev) => {
  const msg = JSON.parse(ev.data);
  if (!msg.id || !pending.has(msg.id)) return;
  const entry = pending.get(msg.id);
  pending.delete(msg.id);
  entry.resolve(msg.result);
});
const send = (method, params = {}) => new Promise((resolve, reject) => {
  const mid = ++nextId;
  pending.set(mid, { resolve, reject });
  ws.send(JSON.stringify({ id: mid, method, params }));
  setTimeout(() => {
    if (pending.has(mid)) { pending.delete(mid); reject(new Error(`timeout: ${method}`)); }
  }, 30000);
});
const evalp = async (expression) => {
  const r = await send('Runtime.evaluate', { expression, returnByValue: true });
  if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description || 'eval fail');
  return r.result?.value;
};
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// 抓取当前全部 antd 自定义属性声明（var 名 → 值 → 所在 selector 串）
const SNAPSHOT_FN = `(() => {
  const out = {};
  for (const tag of document.querySelectorAll('style')) {
    const text = tag.textContent || '';
    if (!text.includes('--ant-')) continue;
    // 逐规则解析（cssinjs 输出是紧凑单行；按选择器块切）
    const re = /([^{}]+)\\{([^{}]*)\\}/g;
    let m;
    while ((m = re.exec(text))) {
      const sel = m[1].trim();
      if (!sel.includes('css-var') && !sel.includes(':root')) continue;
      const body = m[2];
      const vre = /(--ant-[\\w-]+)\\s*:\\s*([^;]+)/g;
      let vm;
      while ((vm = vre.exec(body))) {
        out[vm[1]] = { value: vm[2].trim(), sel };
      }
    }
  }
  return out;
})()`;

// 起始态归位：必须从亮色开始（若当前是暗色先切回）
const startTheme = await evalp(`document.documentElement.dataset.theme`);
if (startTheme === 'dark') {
  await evalp(`document.querySelector('.infra-console-theme-toggle .ant-switch')?.click(); 'x'`);
  await sleep(3500);
}
const light = await evalp(SNAPSHOT_FN);
console.log('light vars:', Object.keys(light).length);

// 真实 React 路径切到 dark
await evalp(`document.querySelector('.infra-console-theme-toggle .ant-switch')?.click(); 'x'`);
await sleep(3500);
const dark = await evalp(SNAPSHOT_FN);
console.log('dark vars:', Object.keys(dark).length);
const themeNow = await evalp(`document.documentElement.dataset.theme`);
console.log('theme now:', themeNow);

// diff：值变化 或 dark 新增
const changed = [];
for (const [name, info] of Object.entries(dark)) {
  const l = light[name];
  if (!l || l.value !== info.value) {
    changed.push({ name, light: l?.value ?? null, dark: info.value, sel: info.sel });
  }
}
console.log('changed/new vars:', changed.length);
console.log('--- 变化样例（前 12） ---');
for (const c of changed.slice(0, 12)) console.log(' ', c.name, ':', c.light, '→', c.dark);
// selector 形态清单
const selKinds = [...new Set(changed.map((c) => c.sel.replace(/\\s+/g, ' ').slice(0, 60)))];
console.log('--- 涉及的 selector 形态（去重前 20） ---');
for (const s of selKinds.slice(0, 20)) console.log(' ', s);

// 品牌/表面变量重映射：快照来自旧紫色主题（primary #9179d8、淡紫边框/浮层），
// 不重映射会把暗色重新生成回紫色皮肤。映射表与 antd-dark-vars.css 同一份语义。
const BRAND_REMAP = JSON.parse(readFileSync(new URL('./dark-var-brand-remap.json', import.meta.url), 'utf8'));
let remapped = 0;
for (const c of changed) {
  if (BRAND_REMAP[c.name]) { c.dark = BRAND_REMAP[c.name]; remapped += 1; }
}
console.log('brand remapped vars:', remapped);

// 生成静态暗色覆盖表（一条规则；html[data-theme] 前缀 specificity (0,2,1) 压过组件表 (0,2,0)）
const lines = [`/* 第六十八轮：antd 暗色变量静态覆盖表——由 perf/gen-dark-vars.mjs 对真实亮→暗`,
  `   切换 diff 生成（${changed.length} 项）。ConfigProvider 主题恒定后，主题切换`,
  `   仅翻 data-theme 属性（纯 CSS 级联，React 零参与）。令牌变化时需重新生成。 */`,
  `html[data-theme='dark'] [class*='css-var-'] {`];
const sorted = [...changed].sort((a, b) => a.name.localeCompare(b.name));
for (const c of sorted) lines.push(`  ${c.name}: ${c.dark};`);
lines.push('}');
const { writeFileSync } = await import('node:fs');
writeFileSync('antd-dark-vars.generated.css', lines.join('\n') + '\n');
console.log('written antd-dark-vars.generated.css,', lines.length, 'lines');
ws.close();
process.exit(0);
