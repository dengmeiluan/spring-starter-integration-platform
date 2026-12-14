#!/usr/bin/env node
/**
 * 全元素视觉审计（2026-11-25，用户令「所有元素都是范围内」）。
 *
 * <p>与 verify:theme-contrast 的分工：那边只测**启用状态的文字**；本脚本把此前
 * 明确排除的类别全部纳入，亮/暗两套都扫：
 *
 * <ol>
 *   <li>文本完整性：disabled 文字 ≥3:1（禁用也要读得出「是什么」）、placeholder 与
 *       输入框 value ≥4.5:1；</li>
 *   <li>控件边界与状态：input/textarea/select/checkbox/radio/switch/pagination/
 *       segmented 的边框或填充与其外侧背景 ≥3:1（WCAG 1.4.11；带文字的按钮
 *       不靠边框识别，不在此列）；</li>
 *   <li>图标与图表：仅图标按钮的图标、排序箭头、状态点、sparkline 描边/填充 ≥3:1；</li>
 *   <li>焦点指示：代表性控件 focus 后的 outline/box-shadow ≥3:1 且 ≥2px；</li>
 *   <li>发丝线普查：所有 1px 边框逐条量对比度并存档（信息性控件已在 ② 要求 3:1；
 *       装饰性发丝线记录数值供评审，不按 3:1 判失败——WCAG 1.4.11 只覆盖承载信息的
 *       非文本元素，强行加粗装饰线会把扁平设计改成线框稿）；</li>
 *   <li>状态点文字冗余：状态点（.infra-dot）必须与文字标签同处，不能只靠颜色；</li>
 *   <li>色盲可辨性：对语义色做 deutan/protan 模拟并计算 ΔE（信息性报告 + 文字冗余断言）。</li>
 * </ol>
 *
 * 前置：构建产物可访问（`npm run build` + `FLAT_PREVIEW_PORT=8898 npm run preview`）。
 */
import { spawn, spawnSync } from 'node:child_process';
import { rmSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';

import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
let DP = Number(process.env.ALL_ELEMENTS_DEBUG_PORT || 9661);
for (let i = 0; i < 20; i += 1) {
  try { await fetch(`http://127.0.0.1:${DP}/json/version`); DP += 1; } catch { break; }
}

try {
  const probe = await fetch(`http://127.0.0.1:${PORT}/index.html`);
  if (!probe.ok) throw new Error(String(probe.status));
} catch {
  console.error(`  ✗ 预览站未启动（http://127.0.0.1:${PORT}/index.html）`);
  process.exit(1);
}

setTimeout(() => { console.error('  ✗ WATCHDOG'); process.exit(3); }, 480000);

const profileDir = `${process.cwd()}/.tmp-chrome-allelements-${process.pid}`;
try { rmSync(profileDir, { recursive: true, force: true }); } catch { /* ignore */ }
const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--remote-debugging-port=' + DP, '--headless=new', '--no-first-run', '--no-sandbox',
  '--user-data-dir=' + profileDir, 'about:blank',
], { stdio: 'ignore' });
setTimeout(() => {
  try { spawnSync('taskkill', ['/PID', String(chrome.pid), '/T', '/F'], { stdio: 'ignore' }); } catch { /* ignore */ }
}, 475000);

let page = null;
for (let i = 0; i < 40 && !page; i += 1) {
  try { page = (await (await fetch(`http://127.0.0.1:${DP}/json/list`)).json()).find((t) => t.type === 'page'); } catch { /* wait */ }
  if (!page) await sleep(500);
}
if (!page) { console.error('  ✗ Chrome 未就绪'); process.exit(2); }

const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((resolve, reject) => { ws.addEventListener('open', resolve); ws.addEventListener('error', reject); });
let seq = 0; const pending = new Map();
const runtimeErrors = [];
const failedRequests = [];
const searchCalls = [];
ws.addEventListener('message', (event) => {
  const m = JSON.parse(event.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); }
  if (m.method === 'Runtime.exceptionThrown') {
    const d = m.params?.exceptionDetails;
    const text = d?.exception?.description || d?.text || 'unknown';
    runtimeErrors.push({ at: Date.now(), text: String(text).slice(0, 300) });
  }
  if (m.method === 'Network.requestWillBeSent' && String(m.params?.request?.url).includes('resource-locator/search')) {
    searchCalls.push({ at: Date.now(), method: m.params.request.method, post: String(m.params.request.postData ?? '').slice(0, 120) });
  }
  if (m.method === 'Network.responseReceived' && String(m.params?.response?.url).includes('resource-locator/search')) {
    searchCalls.push({ at: Date.now(), status: m.params.response.status });
  }
  if (m.method === 'Network.loadingFailed' && !m.params?.canceled) {
    failedRequests.push({ url: String(m.params?.requestId), err: m.params?.errorText });
  }
  if (m.method === 'Network.responseReceived' && (m.params?.response?.status ?? 0) >= 400) {
    failedRequests.push({ status: m.params.response.status, url: String(m.params.response.url).slice(-80) });
  }
  if (m.method === 'Runtime.consoleAPICalled' && m.params?.type === 'error') {
    const text = (m.params.args || []).map((a) => a.value ?? a.description ?? '').join(' ');
    if (text) runtimeErrors.push({ at: Date.now(), text: String(text).slice(0, 300) });
  }
});
const send = (method, params = {}) => new Promise((resolve) => {
  const id = ++seq; pending.set(id, resolve); ws.send(JSON.stringify({ id, method, params }));
});
const evalJs = async (expression) => (await send('Runtime.evaluate', {
  expression, returnByValue: true, awaitPromise: true,
})).result?.result?.value;

await send('Runtime.enable'); await send('Page.enable'); await send('Network.enable');
await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false });
await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }] });
await send('Page.addScriptToEvaluateOnNewDocument', {
  source: `localStorage.setItem('quote-hub-admin-auth', JSON.stringify({state:{token:'preview-token'},version:0}));
           localStorage.setItem('infra.console.prefs.v1', JSON.stringify({ state: { theme: 'dark' }, version: 1 }));`,
});

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

const clickText = (patternSource, { scope = 'body' } = {}) => evalJs(`(() => {
  const re = new RegExp(${JSON.stringify(patternSource)});
  const roots = [...document.querySelectorAll(${JSON.stringify(scope)})].filter((n) => n.getClientRects().length);
  const root = roots[roots.length - 1] || document.body;
  const candidates = [...root.querySelectorAll('button, [role=button], [role=menuitem], [role=tab], a, li')]
    .filter((el) => el.getClientRects().length && re.test(((el.innerText || '').trim() || el.getAttribute('aria-label') || '').trim()));
  const inner = candidates.filter((el) => !candidates.some((other) => other !== el && el.contains(other)));
  const target = inner[0] || candidates[0];
  if (!target) return false;
  target.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  return true;
})()`);

const dismiss = async () => {
  for (let round = 0; round < 3; round += 1) {
    await evalJs(`(() => {
      const masks = [...document.querySelectorAll('.ant-drawer-mask, .ant-modal-mask')].filter((n) => n.getClientRects().length);
      const top = masks[masks.length - 1];
      if (top) top.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      for (const sel of ['.ant-drawer-close', '.ant-modal-close', '.ant-popconfirm-buttons button:not(.ant-btn-primary)']) {
        const el = [...document.querySelectorAll(sel)].find((n) => n.getClientRects().length);
        if (el) { el.click(); return; }
      }
      document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true, clientX: 2, clientY: 2 }));
      document.body.dispatchEvent(new MouseEvent('mouseup', { bubbles: true, clientX: 2, clientY: 2 }));
      document.body.dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: 2, clientY: 2 }));
    })()`);
    await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Escape', code: 'Escape', windowsVirtualKeyCode: 27 });
    await sleep(300);
  }
};

let booted = false;
const openRoute = async (route, readySelector) => {
  if (!booted) {
    await send('Page.navigate', { url: `http://127.0.0.1:${PORT}/index.html#/${route}` });
    booted = true;
  } else {
    await evalJs(`location.hash = '#/${route}'`);
  }
  for (let i = 0; i < 40; i += 1) {
    /* 2026-12-02：就绪必须「有真实可见元素」，不能只判 DOM 里存在——antd/路由切换期
       上一个页面的节点、抽屉残留都还在 DOM，`querySelector` 立刻为真会让调用方在
       新页尚未渲染时就开始操作（实测导致「资源-元信息面板 入口未找到」假红）。 */
    const ready = await evalJs(`(() => {
      if (!document.querySelector('.infra-console-shell')) return false;
      ${readySelector
        ? `const el = [...document.querySelectorAll(${JSON.stringify(readySelector)})]
            .find((n) => n.getClientRects().length > 0);
          return Boolean(el);`
        : 'return true;'}
    })()`);
    if (ready) break;
    await sleep(200);
  }
  await sleep(500);
};

const toggleTheme = async (want) => {
  for (let i = 0; i < 10; i += 1) {
    if ((await evalJs(`document.documentElement.dataset.theme || ''`)) === want) return true;
    await clickText('切换深色主题|切换浅色主题');
    await sleep(400);
  }
  return (await evalJs(`document.documentElement.dataset.theme || ''`)) === want;
};

/* 2026-12-02 稳健化：原实现派发点击后调用方只固定 sleep 1100ms 就找「元信息」tab。
   抽屉在 mock 下常晚于该等待挂载；且本门禁前面步骤会开关多个抽屉，`document.querySelector
   ('.ant-drawer')` 可能命中已关闭残留。改为：点首行后轮询等「最后一个可见抽屉」真正
   出现且含 tab（最多 5s），返回是否就绪——假红消失，也不掩盖真实开关失效。 */
const openFirstRow = async () => {
  const dispatched = await evalJs(`(() => {
    const row = [...document.querySelectorAll('tbody tr.ant-table-row')].find((n) => n.getClientRects().length);
    if (!row) return false;
    row.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`);
  if (!dispatched) return false;
  for (let i = 0; i < 25; i += 1) {
    const ready = await evalJs(`(() => {
      const drawers = [...document.querySelectorAll('.ant-drawer')]
        .filter((d) => getComputedStyle(d).display !== 'none' && getComputedStyle(d).visibility !== 'hidden');
      const top = drawers[drawers.length - 1];
      return Boolean(top && top.querySelector('[role=tab]'));
    })()`);
    if (ready) return true;
    await sleep(200);
  }
  return false;
};

/** 元素审计主体（在页面里跑，返回聚合违规）。 */
const elementScan = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const parse = (css) => {
    if (!css) return null;
    let m = /^rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)(?:,\\s*([\\d.]+))?\\)$/.exec(css.trim());
    if (m) return { r: +m[1] / 255, g: +m[2] / 255, b: +m[3] / 255, a: m[4] === undefined ? 1 : +m[4] };
    m = /^color\\(srgb\\s+([\\d.]+)\\s+([\\d.]+)\\s+([\\d.]+)(?:\\s*\\/\\s*([\\d.]+))?\\)$/.exec(css.trim());
    if (m) return { r: +m[1], g: +m[2], b: +m[3], a: m[4] === undefined ? 1 : +m[4] };
    m = /^#([0-9a-f]{6})$/i.exec(css.trim());
    if (m) { const v = parseInt(m[1], 16); return { r: ((v >> 16) & 255) / 255, g: ((v >> 8) & 255) / 255, b: (v & 255) / 255, a: 1 }; }
    return null;
  };
  const over = (top, bottom) => ({
    r: top.r * top.a + bottom.r * (1 - top.a),
    g: top.g * top.a + bottom.g * (1 - top.a),
    b: top.b * top.a + bottom.b * (1 - top.a),
    a: 1,
  });
  const linear = (c) => (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
  const lum = (c) => 0.2126 * linear(c.r) + 0.7152 * linear(c.g) + 0.0722 * linear(c.b);
  const ratio = (a, b) => {
    const la = lum(a);
    const lb = lum(b);
    return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
  };
  const pageBg = () => {
    const html = parse(getComputedStyle(document.documentElement).backgroundColor);
    const body = parse(getComputedStyle(document.body).backgroundColor);
    const base = (html && html.a > 0.5) ? html : (body || { r: 1, g: 1, b: 1, a: 1 });
    return { ...base, a: 1 };
  };
  const effectiveBg = (el, includeSelf = true) => {
    const stack = [];
    let n = includeSelf ? el : el.parentElement;
    while (n && n !== document.documentElement) {
      const c = parse(getComputedStyle(n).backgroundColor);
      if (c && c.a > 0.001) stack.push(c);
      n = n.parentElement;
    }
    let base = pageBg();
    for (let i = stack.length - 1; i >= 0; i -= 1) base = over(stack[i], base);
    return base;
  };
  const isDisabled = (el) => Boolean(el.closest('[disabled], [aria-disabled="true"], [class*="disabled"], [class*="Disabled"]'));
  const visible = (el) => {
    if (!el.getClientRects().length) return false;
    const cs = getComputedStyle(el);
    return cs.visibility !== 'hidden' && Number(cs.opacity) !== 0;
  };
  const label = (el) => el.tagName + '.' + String(el.className || '').split(' ').filter(Boolean).slice(0, 2).join('.');
  const push = (map, key, item) => { if (!map.has(key)) map.set(key, { ...item, count: 1 }); else map.get(key).count += 1; };

  const textIssues = new Map();
  const controlIssues = new Map();
  const iconIssues = new Map();
  const graphicIssues = new Map();
  // 图表描边/填充的「量到的数量」——0 说明选择器没命中也算通过，是假绿
  let graphicsMeasured = 0;
  let iconsMeasured = 0;
  const hairlines = { total: 0, decorative: 0, minDecorative: 9, minDecorativeSel: '', examples: [] };
  const dots = { total: 0, colorOnly: [] };

  for (const el of document.querySelectorAll('body *')) {
    if (!visible(el)) continue;
    const cs = getComputedStyle(el);
    const area = (() => { const r = el.getBoundingClientRect(); return r.width * r.height; })();
    if (area < 40) continue;
    const bg = effectiveBg(el);

    // ── 1) 文本完整性：disabled ≥3，placeholder / value ≥4.5 ─────────────
    const direct = [...el.childNodes].some((n) => n.nodeType === 3 && (n.textContent || '').trim());
    if (direct) {
      const fg = parse(cs.color);
      if (fg && fg.a >= 0.05) {
        const rendered = over(fg, bg);
        const size = parseFloat(cs.fontSize) || 14;
        const need = isDisabled(el) ? 3 : (size >= 24 ? 3 : 4.5);
        const got = ratio(rendered, bg);
        if (got + 0.01 < need) push(textIssues, label(el) + '|' + cs.color, { sel: label(el), color: cs.color, got: Math.round(got * 100) / 100, need, disabled: isDisabled(el), text: (el.innerText || '').slice(0, 24) });
      }
    }
    if (el.matches('input:not([type=checkbox]):not([type=radio]), textarea')) {
      const ph = el.getAttribute('placeholder');
      if (ph && ph.trim()) {
        const pcs = getComputedStyle(el, '::placeholder');
        const fg = parse(pcs.color);
        if (fg && fg.a >= 0.05) {
          const got = ratio(over(fg, bg), bg);
          if (got + 0.01 < 4.5) push(textIssues, label(el) + '::placeholder|' + pcs.color, { sel: label(el) + '::placeholder', color: pcs.color, got: Math.round(got * 100) / 100, need: 4.5, text: ph.slice(0, 24) });
        }
      }
      if (el.value && el.value.trim()) {
        const fg = parse(cs.color);
        if (fg && fg.a >= 0.05) {
          const got = ratio(over(fg, bg), bg);
          if (got + 0.01 < 4.5) push(textIssues, label(el) + '::value|' + cs.color, { sel: label(el) + '::value', color: cs.color, got: Math.round(got * 100) / 100, need: 4.5, text: el.value.slice(0, 24) });
        }
      }
    }

    // ── 2) 控件边界与状态：边框或填充 vs 外侧背景 ≥3 ─────────────────────
    // 带文字/图标的按钮不靠边框识别（1.4.11 只约束「识别组件所必需」的视觉信息）；
    // 空态无可读文字的输入/下拉/勾选/开关/分页/分段才要求边界 ≥3:1。
    const isControl = el.matches('input:not([type=hidden]), textarea, .ant-select-selector, .ant-input-affix-wrapper, .ant-input-number, .ant-picker, .ant-checkbox-inner, .ant-radio-inner, .ant-switch, .ant-pagination-item, .ant-segmented-item')
      && !(el.matches('input.ant-input, .ant-input') && el.closest('.ant-input-affix-wrapper'));
    if (isControl && !isDisabled(el)) {
      const outside = effectiveBg(el, false);
      const borderOk = cs.borderTopStyle !== 'none' && parseFloat(cs.borderTopWidth) >= 0.9;
      const borderColor = parse(cs.borderTopColor);
      const fill = parse(cs.backgroundColor);
      let got = null;
      let via = '';
      // 半透明边界色要先与外侧背景合成再量对比度（否则会低估：0.42 白对 #191919
      // 实际合成后 ≈ #6c6c6c，是达标的；直接拿 rgba 原值算会误报）
      const painted = (c) => (c.a >= 0.999 ? c : over(c, outside));
      const candidates = [];
      if (borderOk && borderColor && borderColor.a >= 0.2) candidates.push({ got: ratio(painted(borderColor), outside), via: 'border', color: cs.borderTopColor });
      if (fill && fill.a >= 0.5) candidates.push({ got: ratio(painted(fill), outside), via: 'fill', color: cs.backgroundColor });
      const shadow = cs.boxShadow || '';
      const sm = /rgba?([^)]+)/.exec(shadow);
      const sc = parse(sm ? sm[0] : '');
      if (sc && sc.a >= 0.2 && /inset/.test(shadow)) candidates.push({ got: ratio(painted(sc), outside), via: 'ring', color: sm[0] });
      const ow = parseFloat(cs.outlineWidth) || 0;
      const oc = parse(cs.outlineColor);
      if (cs.outlineStyle === 'solid' && ow >= 1 && oc && oc.a >= 0.2) candidates.push({ got: ratio(painted(oc), outside), via: 'outline', color: cs.outlineColor });
      const best = candidates.sort((x, y) => y.got - x.got)[0] || null;
      if (best) { got = best.got; via = best.via; }
      if (got !== null && got + 0.01 < 3) {
        push(controlIssues, label(el) + '|' + via, { sel: label(el), via, color: via === 'border' ? cs.borderTopColor : (via === 'outline' ? cs.outlineColor : cs.backgroundColor), got: Math.round(got * 100) / 100, need: 3, outline: cs.outlineStyle + ' ' + cs.outlineWidth + ' ' + cs.outlineColor, shadow: (cs.boxShadow || '').slice(0, 90), bg: cs.backgroundColor });
      }
    }

    // ── 3) 图标与图表 ───────────────────────────────────────────────────
    if (el.matches('button[aria-label], [role=button][aria-label]') && !(el.innerText || '').trim() && el.querySelector('.anticon, svg') && !isDisabled(el)) {
      const outside = effectiveBg(el, true);
      const fg = parse(cs.color);
      if (fg && fg.a >= 0.05) {
        iconsMeasured += 1;
        const got = ratio(over(fg, outside), outside);
        if (got + 0.01 < 3) push(iconIssues, label(el) + '|icon', { sel: label(el), color: cs.color, got: Math.round(got * 100) / 100, need: 3, aria: el.getAttribute('aria-label') });
      }
    }
    if (el.matches('.ant-table-column-sorter .anticon, .ant-table-column-sorters .anticon')) {
      const fg = parse(cs.color);
      if (fg && fg.a >= 0.05) {
        const got = ratio(over(fg, bg), bg);
        if (got + 0.01 < 3) push(iconIssues, label(el) + '|sorter', { sel: label(el), color: cs.color, got: Math.round(got * 100) / 100, need: 3 });
      }
    }
    // 只量**实际绘制**的图元：<svg> 容器自身的默认 fill:black 不画任何像素（2026-11-25 实测），
    // 把它算进去会报「黑线 1.19:1」的假红，掩盖真正的描边/填充。
    if (el.matches('svg polygon, svg polyline, svg path, svg circle, svg rect, svg line, svg ellipse')
      && el.closest('[class*="sparkline"], [class*="spark-line"], [class*="chart"], [class*="trend"]')) {
      graphicsMeasured += 1;
      const stroke = parse(cs.stroke);
      const fill = parse(cs.fill);
      const paint = (stroke && stroke.a >= 0.2) ? stroke : ((fill && fill.a >= 0.2) ? fill : null);
      if (paint) {
        const got = ratio(over(paint, bg), bg);
        if (got + 0.01 < 3) push(graphicIssues, label(el) + '|paint', { sel: label(el), paint: paint === stroke ? cs.stroke : cs.fill, got: Math.round(got * 100) / 100, need: 3 });
      }
    }

    // ── 5) 发丝线普查（1px 边框逐条记录；装饰性不判失败）───────────────
    const bw = parseFloat(cs.borderTopWidth);
    if (cs.borderTopStyle !== 'none' && bw > 0 && bw <= 1.5 && el.matches('.ant-table-cell, .ant-card, .ant-drawer-section, .infra-panel-bar, .mcp-card, .ss, .config-center-content, dl, section, header, footer, aside, div')) {
      const bc = parse(cs.borderTopColor);
      if (bc && bc.a >= 0.1) {
        hairlines.total += 1;
        const got = ratio(bc, bg);
        const informative = Boolean(el.closest('form, .ant-form, .ant-input, .ant-select, button, .ant-checkbox, .ant-radio, .ant-switch, .ant-pagination'));
        if (!informative) {
          hairlines.decorative += 1;
          if (got < hairlines.minDecorative) { hairlines.minDecorative = Math.round(got * 100) / 100; hairlines.minDecorativeSel = label(el); }
          if (hairlines.examples.length < 6) hairlines.examples.push({ sel: label(el), color: cs.borderTopColor, got: Math.round(got * 100) / 100 });
        }
      }
    }

    // ── 6) 状态点：不能只靠颜色 ────────────────────────────────────────
    if (el.matches('.infra-dot')) {
      dots.total += 1;
      // 向上找 4 层内出现 ≥2 字文本的容器：状态点的文字标签常是兄弟节点（工具名/状态词），
      // 最近容器可能只包着点本身
      let host = el.parentElement;
      let text = '';
      for (let up = 0; up < 4 && host; up += 1) {
        text = (host.innerText || '').replace(/\\s+/g, ' ').trim();
        if (text.length >= 2) break;
        host = host.parentElement;
      }
      if (text.length < 2) dots.colorOnly.push(label(el));
    }
  }

  return {
    theme: document.documentElement.dataset.theme || '',
    textIssues: [...textIssues.values()].slice(0, 14),
    controlIssues: [...controlIssues.values()].slice(0, 14),
    iconIssues: [...iconIssues.values()].slice(0, 10),
    graphicIssues: [...graphicIssues.values()].slice(0, 10),
    measured: { graphics: graphicsMeasured, icons: iconsMeasured },
    hairlines,
    dots,
  };
})())`) || '{}');

/**
 * 焦点环审计：必须走**真实键盘路径**。程序化 el.focus() 不满足 :focus-visible 启发式，
 * 会读到一个根本不存在的「无焦点环」——2026-11-25 实测踩过（全站规则在 theme.css 的
 * :where(a, button, [role=button], [tabindex]) 里，程序化 focus 下 outline 仍是 none）。
 * 做法：按 Tab 逐格推进，每落一格记录焦点元素的实际 outline/box-shadow 与对比度。
 */
const focusStart = async () => { await evalJs(`document.body.focus(); if (document.activeElement && document.activeElement.blur) document.activeElement.blur();`); };
const focusStep = async () => {
  await send('Input.dispatchKeyEvent', { type: 'rawKeyDown', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9, nativeVirtualKeyCode: 9 });
  await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Tab', code: 'Tab', windowsVirtualKeyCode: 9, nativeVirtualKeyCode: 9 });
  // 120ms：聚焦瞬间过渡时长已归零（CSS 见 wechat-flat 焦点环块），一步之内即最终态；
  // 留 120ms 是给 rc-motion/下一帧的余量。此前 90ms 读到 0.47px 半程值是过渡未归零所致。
  await sleep(120);
  return JSON.parse(await evalJs(`JSON.stringify((() => {
    const parse = (css) => {
      if (!css) return null;
      const m = /rgba?\\((\\d+),\\s*(\\d+),\\s*(\\d+)(?:,\\s*([\\d.]+))?\\)/.exec(css);
      if (!m) return null;
      return { r: +m[1] / 255, g: +m[2] / 255, b: +m[3] / 255, a: m[4] === undefined ? 1 : +m[4] };
    };
    const linear = (c) => (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
    const lum = (c) => 0.2126 * linear(c.r) + 0.7152 * linear(c.g) + 0.0722 * linear(c.b);
    const ratio = (a, b) => (Math.max(lum(a), lum(b)) + 0.05) / (Math.min(lum(a), lum(b)) + 0.05);
    const el = document.activeElement;
    if (!el || el === document.body || el === document.documentElement) return { skip: true };
    const bgOf = (node) => {
      let n = node;
      while (n && n !== document.documentElement) {
        const c = parse(getComputedStyle(n).backgroundColor);
        if (c && c.a >= 0.5) return c;
        n = n.parentElement;
      }
      return { r: 1, g: 1, b: 1, a: 1 };
    };
    // antd 把焦点环画在控件外壳上（.ant-input 聚焦时 .ant-input-affix-wrapper / .ant-select 才是环所在）
    const hosts = [el, el.closest('.ant-input-affix-wrapper'), el.closest('.ant-select'), el.closest('.ant-input-number'), el.closest('.ant-picker'), el.closest('.ant-switch'), el.closest('.ant-checkbox'), el.closest('.ant-radio'), el.closest('.ant-segmented-item'), el.closest('button')].filter(Boolean);
    let ring = null;
    for (const h of hosts) {
      const cs = getComputedStyle(h);
      const w = parseFloat(cs.outlineWidth) || 0;
      const c = parse(cs.outlineColor);
      if (cs.outlineStyle !== 'none' && w >= 1.5 && c && c.a >= 0.5) { ring = { color: c, width: w, via: 'outline', host: h.className }; break; }
      // 焦点环同一站两套语言：外扩用 outline，会被相邻元素裁切时用 box-shadow 内收
      // （见 sources.css 的 summary / chip 判例）。box-shadow 形如
      // inset 0 0 0 2px color —— 前面的 0 是 offset 与 blur，真正决定「环有多粗」
      // 的是 spread（第 4 个长度）。只取第一个 px 会恒定读到 0（2026-11-25 实测假红）。
      const shadow = cs.boxShadow || '';
      if (shadow && shadow !== 'none') {
        const sc = parse((/rgba?\\([^)]+\\)/.exec(shadow) || [])[0] || '');
        const lens = (shadow.match(/-?\\d+(?:\\.\\d+)?px/g) || []).map((v) => parseFloat(v));
        // [offsetX, offsetY, blur, spread] 或 [offsetX, offsetY, blur]
        const thickness = lens.length >= 4 ? Math.max(Math.abs(lens[3]), Math.abs(lens[2])) : Math.abs(lens[2] || 0);
        if (sc && sc.a >= 0.2 && thickness >= 1.5) {
          ring = { color: sc, width: thickness, via: /inset/.test(shadow) ? 'inner-ring' : 'box-shadow', host: h.className };
          break;
        }
        // 2026-11-26：控件焦点环改成「1px 边 + 1px 同色外环」合成一条 2px 边
        // （3px 实色淡晕会叠出第二个圆角框，已退役）。同色才算同一条边。
        // spread 取 0.9 下限：过渡收尾 / 亚像素会读到 0.99px，按设计值 1px 算。
        const bc = parse(cs.borderTopColor);
        const bw = parseFloat(cs.borderTopWidth) || 0;
        const same = sc && bc && Math.abs(sc.r - bc.r) < 0.02 && Math.abs(sc.g - bc.g) < 0.02 && Math.abs(sc.b - bc.b) < 0.02;
        if (sc && sc.a >= 0.2 && thickness >= 0.9 && bw >= 1 && same) {
          ring = { color: sc, width: bw + thickness, via: 'border+ring', host: h.className };
          break;
        }
      }
    }
    // 焦点环画在元素**外侧**：拿元素自身背景当参照会把「白环 vs 白按钮」算成 1:1 假红
    // （2026-11-25 逐页扫描实测）。改从父元素起找第一个不透明背景。
    const bg = bgOf(el.parentElement || el);
    const sel = el.tagName + '.' + String(el.className || '').split(' ').filter(Boolean).slice(0, 2).join('.');
    const isDisabled = Boolean(el.closest('[disabled], [aria-disabled="true"], [class*="disabled"], [class*="Disabled"]'));
    if (!ring) return { sel, issue: 'no-focus-ring', disabled: isDisabled };
    const got = ratio(ring.color, bg);
    return { sel, ring: ring.via, width: Math.round(ring.width * 10) / 10, got: Math.round(got * 100) / 100, disabled: isDisabled };
  })())`));
};


/** 几何对齐扫描（2026-11-25 用户「很多没有对齐的元素」）：四类可复现判据。 */
const alignmentScan = async () => JSON.parse(await evalJs(`JSON.stringify((() => {
  const vis = (el) => el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden';
  const rect = (el) => el.getBoundingClientRect();
  const issues = { controlCenters: [], chipHeights: [], trailingEdges: [], columnLefts: [] };
  const name = (el) => el.tagName + '.' + String(el.className || '').split(' ').filter(Boolean).slice(0, 2).join('.');

  // A. 同一父容器内的控件垂直中心差 ≤2（工具栏/筛选行/表头按钮）
  const groups = new Map();
  for (const el of document.querySelectorAll('button, .ant-btn, .ant-select, input, .ant-input-affix-wrapper, [role=tab], .ant-pagination')) {
    if (!vis(el)) continue;
    const parent = el.parentElement;
    if (!parent) continue;
    if (!groups.has(parent)) groups.set(parent, []);
    groups.get(parent).push(el);
  }
  for (const [parent, list] of groups) {
    if (list.length < 2) continue;
    // 只在「同一视觉行」里比：按垂直中心排序后按 8px 间隙分簇（纵向导航/卡片堆会被拆成单元素簇）
    const rowsByCenter = list
      .map((el) => { const r = rect(el); return { el, c: r.top + r.height / 2, l: r.left }; })
      .sort((a, b) => a.c - b.c);
    let cluster = [];
    const flush = () => {
      if (cluster.length >= 2) {
        const centers = cluster.map((x) => x.c);
        const spread = Math.max(...centers) - Math.min(...centers);
        if (spread > 2) issues.controlCenters.push({ parent: name(parent), spread: Math.round(spread * 10) / 10, count: cluster.length, y: Math.round(cluster[0].c) });
      }
      cluster = [];
    };
    for (const item of rowsByCenter) {
      if (cluster.length && item.c - cluster[cluster.length - 1].c > 8) flush();
      cluster.push(item);
    }
    flush();
  }

  // B. 同一容器里的 chip 高度差 ≤2
  const chipGroups = new Map();
  for (const el of document.querySelectorAll('.infra-semantic-tag, .ant-tag, .mcp-flag')) {
    if (!vis(el)) continue;
    const parent = el.parentElement;
    if (!parent) continue;
    if (!chipGroups.has(parent)) chipGroups.set(parent, []);
    chipGroups.get(parent).push(el);
  }
  for (const [parent, list] of chipGroups) {
    if (list.length < 2) continue;
    const hs = list.map((el) => rect(el).height);
    const spread = Math.max(...hs) - Math.min(...hs);
    if (spread > 2) issues.chipHeights.push({ parent: name(parent), spread: Math.round(spread * 10) / 10, count: list.length });
  }

  // C. 列表行尾簇右缘：同一列表内 ≥2 行，每行最后一个「簇元素」（有 ≥2 个可见子节点的 div/span）右缘差 ≤2
  const listParents = [...document.querySelectorAll('[aria-label$="列表"], tbody, .mcp-table, .ant-table-tbody')].filter(vis);
  for (const list of listParents) {
    const rows = [...list.children].filter((row) => {
      if (!vis(row) || row.children.length < 2 || String(row.className).includes('is-head')) return false;
      // 卡片化的表格行（≤760 来源目录 tr→grid）各行为独立网格，列右缘对齐不适用；
      // 卡片族由下方 clusterProbes 按「同构卡片」另判。
      if (row.tagName === 'TR' && getComputedStyle(row).display !== 'table-row') return false;
      return true;
    });
    if (rows.length < 2) continue;
    // 只比结构同构的行：展开行/空态行会改变子节点数，混进来就是假红
    const counts = rows.map((r) => [...r.children].filter(vis).length);
    const mode = counts.sort((a, b) => counts.filter((x) => x === b).length - counts.filter((x) => x === a).length)[0];
    const same = rows.filter((r) => [...r.children].filter(vis).length === mode);
    if (same.length < 2) continue;
    const edges = [];
    for (const row of same) {
      const kids = [...row.children].filter(vis);
      const cluster = kids[kids.length - 1];
      if (cluster && cluster.children.length >= 1) edges.push(rect(cluster).right);
    }
    if (edges.length >= 2) {
      const spread = Math.max(...edges) - Math.min(...edges);
      if (spread > 2) issues.trailingEdges.push({ list: name(list), spread: Math.round(spread * 10) / 10, rows: edges.length });
    }
  }

  // C2. 行簇右缘（2026-11-25 用户截图族）：连接表末列动作簇 / 平台卡 footer 动作簇 /
  //     MCP 密钥卡动作簇 / 来源行尾簇——同族行的右缘必须一致。只比「结构同构」的行。
  const clusterProbes = [
    // 页面作用域必须收窄到连接页：全局 tbody tr.ant-table-row 会把同屏其它表
    //（配置中心分组行/审计展开行）混进来比右缘，2026-12-03 实测造成 22px 假差。
    ['连接表末列动作簇', '.infrastructure-connections-page tbody tr.ant-table-row', 'td:last-child button, td:last-child .ant-btn'],
    ['平台链接行尾动作簇', '.platform-link-row', '.platform-link-actions button'],
    ['MCP 密钥卡动作簇', '.mcp-key-card', '.mcp-key-actions button'],
    ['来源行尾簇', '.sources-row', null],
  ];
  for (const [label, rowSel, actSel] of clusterProbes) {
    const rows = [...document.querySelectorAll(rowSel)].filter(vis);
    if (rows.length < 2) continue;
    const rights = [];
    for (const row of rows.slice(0, 10)) {
      const hit = actSel ? [...row.querySelectorAll(actSel)].filter(vis) : [...row.children].filter(vis);
      if (!hit.length) continue;
      rights.push(Math.round(Math.max(...hit.map((h) => rect(h).right))));
    }
    if (rights.length < 2) continue;
    const spread = Math.max(...rights) - Math.min(...rights);
    if (spread > 2) issues.trailingEdges.push({ list: label, spread: Math.round(spread * 10) / 10, rows: rights.length });
  }

  // D. 表格列左缘：同一表体每列首格左缘在行间差 ≤1
  for (const body of document.querySelectorAll('tbody')) {
    if (!vis(body)) continue;
    // antd 的 measure-row 是隐藏测量行（高 10px、不画内容、无 class 语义），
    // 把它当数据行会让列左缘出现 25px 假差（2026-11-25 390 实测）。
    const rows = [...body.querySelectorAll(':scope > tr')]
      .filter((tr) => vis(tr) && !tr.className.toString().includes('ant-table-measure-row'))
      .slice(0, 8);
    if (rows.length < 2) continue;
    // 只比「结构同构」的数据行：配置中心分组行是单格 colSpan 行（2026-12-03 实测
    // min-child=1 会让正常行的列左缘差出整列宽），与 C 段同口径取众数结构。
    const counts = rows.map((r) => r.children.length);
    const modeCount = counts.sort((a, b) => counts.filter((x) => x === b).length - counts.filter((x) => x === a).length)[0];
    const aligned = rows.filter((r) => r.children.length === modeCount);
    if (aligned.length < 2) continue;
    const cols = Math.min(...aligned.map((r) => r.children.length));
    for (let c = 0; c < cols; c += 1) {
      // 只比「所有行都可见」的列：390 档正常行会隐藏若干列（宽 0），而异常行在
      // 「状态」列里展开失败横幅变可见——拿隐藏列的 left=0 与可见列的 left=25
      // 相比是假差（2026-11-25 实测，真因是响应式列显隐，不是失对齐）。
      const cells = aligned.map((r) => r.children[c]);
      const measurable = cells.every((cell) => {
        const r = rect(cell);
        return r.width > 1 && r.height > 1;
      });
      if (!measurable) continue;
      const lefts = cells.map((cell) => rect(cell).left);
      const spread = Math.max(...lefts) - Math.min(...lefts);
      if (spread > 1) issues.columnLefts.push({ table: name(body), col: c, spread: Math.round(spread * 10) / 10 });
    }
  }
  return issues;
})())`) || '{}');

/** 在给定页面上按 Tab 扫 N 格，只对「有焦点环但 <3:1」与「无环且非 disabled」判失败。 */
const focusSweep = async (steps = 26) => {
  await focusStart();
  const bad = [];
  const seen = new Set();
  let probed = 0;
  for (let i = 0; i < steps; i += 1) {
    const r = await focusStep();
    if (!r || r.skip) continue;
    const key = r.sel + '|' + (r.issue || r.ring);
    if (seen.has(key)) continue;
    seen.add(key);
    probed += 1;
    if (r.issue === 'no-focus-ring') { if (!r.disabled) bad.push(r); continue; }
    if (r.got + 0.01 < 3) bad.push({ ...r, issue: 'low-contrast-ring' });
    // 名字里写了 ≥2px 就要真的判——此前只判对比度，细环照样过（2026-11-26 补）。
    else if (r.width + 0.01 < 2) bad.push({ ...r, issue: 'thin-ring' });
  }
  return { probed, bad };
};

const mergeIssues = (acc, scan) => {
  for (const key of ['textIssues', 'controlIssues', 'iconIssues', 'graphicIssues']) {
    for (const item of scan[key] || []) acc[key].push(item);
  }
  acc.hairlines.total += scan.hairlines?.total || 0;
  acc.hairlines.decorative += scan.hairlines?.decorative || 0;
  acc.hairlines.min = Math.min(acc.hairlines.min, scan.hairlines?.minDecorative ?? 9);
  acc.hairlines.examples.push(...(scan.hairlines?.examples || []));
  acc.measured.icons += scan.measured?.icons || 0;
  acc.measured.graphics += scan.measured?.graphics || 0;
  acc.dots.total += scan.dots?.total || 0;
  acc.dots.colorOnly.push(...(scan.dots?.colorOnly || []));
  acc.focusBad.push(...(scan.focus?.bad || []));
};

const summarize = (issues) => {
  const uniq = (arr) => {
    const seen = new Set();
    return arr.filter((i) => { const k = JSON.stringify(i); if (seen.has(k)) return false; seen.add(k); return true; });
  };
  return {
    textIssues: uniq(issues.textIssues).slice(0, 12),
    controlIssues: uniq(issues.controlIssues).slice(0, 12),
    iconIssues: uniq(issues.iconIssues).slice(0, 8),
    graphicIssues: uniq(issues.graphicIssues).slice(0, 8),
    focusBad: uniq(issues.focusBad).slice(0, 8),
    hairlines: { total: issues.hairlines.total, decorative: issues.hairlines.decorative, minDecorative: issues.hairlines.min, examples: issues.hairlines.examples.slice(0, 5) },
    dots: { total: issues.dots.total, colorOnly: uniq(issues.dots.colorOnly).slice(0, 6) },
  };
};

const scanSurface = async () => {
  const s = await elementScan();
  return s;
};

const runTheme = async (theme, viewport = 1440) => {
  await send('Emulation.setDeviceMetricsOverride', { width: viewport, height: viewport <= 480 ? 844 : 900, deviceScaleFactor: 1, mobile: false });
  const acc = { textIssues: [], controlIssues: [], iconIssues: [], graphicIssues: [], focusBad: [], hairlines: { total: 0, decorative: 0, min: 9, examples: [] }, dots: { total: 0, colorOnly: [] }, align: { controlCenters: [], chipHeights: [], trailingEdges: [], columnLefts: [] }, measured: { icons: 0, graphics: 0 } };
  const visit = async (surface) => {
    const s = await scanSurface();
    mergeIssues(acc, s);
    const al = await alignmentScan();
    acc.align.controlCenters.push(...(al.controlCenters || []));
    acc.align.chipHeights.push(...(al.chipHeights || []));
    acc.align.trailingEdges.push(...(al.trailingEdges || []));
    acc.align.columnLefts.push(...(al.columnLefts || []));
  };

  await openRoute('connections', 'tbody tr.ant-table-row');
  await toggleTheme(theme);
  for (const [route, ready] of [
    ['connections', 'tbody tr.ant-table-row'],
    ['resource-locator', 'tbody tr.ant-table-row'],
    ['platform-links', '.platform-link-row, .ant-table-row'],
    ['sources', 'tbody tr.ant-table-row'],
    ['config-center', 'tbody tr.ant-table-row'],
    ['mcp', '[role=tab]'],
  ]) {
    await openRoute(route, ready);
    await visit(route);
    // 焦点环必须逐页扫（只在一个页面上扫，其余五页的键盘焦点环等于没审）
    const f = await focusSweep();
    for (const bad of f.bad) acc.focusBad.push({ page: route, ...bad });
  }

  await openRoute('connections', 'tbody tr.ant-table-row');
  await openFirstRow();
  await sleep(1100);
  await evalJs(`[...document.querySelectorAll('.ant-drawer .ant-collapse-header')].filter((n) => n.getClientRects().length).forEach((n) => { const item = n.closest('.ant-collapse-item'); if (item && !item.className.includes('active')) n.dispatchEvent(new MouseEvent('click', { bubbles: true })); })`);
  await sleep(900);
  for (let i = 0; i < 12; i += 1) {
    const loaded = await evalJs(`Boolean(document.querySelector('[aria-label=\"同源资源列表\"] .infra-semantic-tag') || document.querySelector('[aria-label=\"同源配置列表\"] .infra-semantic-tag'))`);
    if (loaded) break;
    await sleep(250);
  }
  await visit('连接详情抽屉');
  const siblingAlign = JSON.parse(await evalJs(`JSON.stringify((() => {
    const check = (label) => {
      const list = document.querySelector('[aria-label="' + label + '"]');
      if (!list) return null;
      const rows = [...list.children].filter((n) => n.querySelector('.infra-semantic-tag'));
      const edges = rows.map((row) => [...row.querySelectorAll('.infra-semantic-tag')].map((c) => Math.round(c.getBoundingClientRect().right)));
      let worst = 0;
      const cols = Math.max(0, ...edges.map((e) => e.length));
      for (let c = 0; c < cols; c += 1) {
        const vals = edges.map((e) => e[c]).filter((v) => v != null);
        if (vals.length > 1) worst = Math.max(worst, Math.max(...vals) - Math.min(...vals));
      }
      return { rows: rows.length, columns: cols, worst };
    };
    return { resources: check('同源资源列表'), configs: check('同源配置列表') };
  })())`));
  const alignOk = [siblingAlign.resources, siblingAlign.configs].every((x) => !x || x.worst <= 2);
  record(`${theme === 'dark' ? '暗' : '亮'}-同源资源/配置 标签列逐行对齐（≤2px）`, alignOk, JSON.stringify(siblingAlign));
  await dismiss();
  await clickText('^更多筛选$'); await sleep(700); await visit('更多筛选'); await dismiss();
  await clickText('^列设置$'); await sleep(700); await visit('列设置'); await dismiss();

  await openRoute('resource-locator', 'tbody tr.ant-table-row');
  const rowOpened = await openFirstRow();
  await sleep(600);
  await visit('资源详情抽屉');
  // sparkline 只在「元信息」tab 且已积累 ≥2 次采样后才渲染（单次加载量不到，
  // 2026-11-25 实测）。这里走真实补测路径：切 tab → 刷新一次 → 再量图表。
  // 2026-12-02：限定到「最后一个可见抽屉」（前面步骤残留的已关抽屉仍在 DOM），
  // 且用 includes 而非 ^元信息$（antd tab 文本节点偶带零宽字符）。
  const panelsTabHit = rowOpened && await evalJs(`(() => {
    const drawers = [...document.querySelectorAll('.ant-drawer')]
      .filter((d) => getComputedStyle(d).display !== 'none' && getComputedStyle(d).visibility !== 'hidden');
    const top = drawers[drawers.length - 1];
    if (!top) return false;
    const tab = [...top.querySelectorAll('[role=tab]')]
      .filter((n) => n.getClientRects().length)
      .find((n) => (n.textContent || '').includes('元信息'));
    if (!tab) return false;
    tab.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    return true;
  })()`);
  if (panelsTabHit) {
    await sleep(1600);
    const refreshed = await evalJs(`(() => {
      const btn = [...document.querySelectorAll('.ant-drawer button')]
        .find((n) => n.getClientRects().length && (n.innerText || '').trim() === '刷新');
      if (btn) btn.dispatchEvent(new MouseEvent('click', { bubbles: true }));
      return Boolean(btn);
    })()`);
    await sleep(2200);
    await visit('资源-元信息面板（含 sparkline）');
    record('资源-元信息面板 sparkline 已渲染', refreshed === true && (await evalJs(`document.querySelectorAll('.infra-panel-sparkline svg *').length`)) > 0, '');
  } else {
    const diag = await evalJs(`JSON.stringify({
      hash: location.hash,
      shell: Boolean(document.querySelector('.infra-console-shell')),
      tables: [...document.querySelectorAll('[data-console-table]')].map((t)=>({id:t.getAttribute('data-console-table'),vis:t.offsetParent!==null,rows:t.querySelectorAll('tbody tr.ant-table-row').length})),
      empty: (document.querySelector('.infra-resource-empty-state')?.innerText||'').replace(/\s+/g,' ').slice(0,80),
      rows: document.querySelectorAll('tbody tr.ant-table-row').length,
    })`);
    record('资源-元信息面板 可打开', false, `入口未找到 rowOpened=${rowOpened} diag=${diag} runtimeErrors=${JSON.stringify(runtimeErrors.slice(-3))} netFails=${JSON.stringify(failedRequests.slice(-4))} search=${JSON.stringify(searchCalls.slice(-3))}`);
  }
  await dismiss();

  await openRoute('platform-links', '.platform-link-row, .ant-table-row');
  await clickText('^编\\s*辑$'); await sleep(1000); await visit('平台编辑抽屉'); await dismiss();

  await openRoute('config-center', 'tbody tr.ant-table-row');
  await clickText('^新建配置$'); await sleep(1000); await visit('配置新建抽屉'); await dismiss();
  await clickText('^批量导入$'); await sleep(900); await visit('配置导入弹层'); await dismiss();

  await openRoute('mcp', '[role=tab]');
  await clickText('^签发密钥$'); await sleep(900); await visit('MCP签发表单');
  await clickText('^收起表单$'); await sleep(500);
  await clickText('^04'); await sleep(1100); await clickText('^cursor-readonly'); await sleep(800); await visit('MCP检查器');
  await sleep(200);
  await clickText('^05'); await sleep(900);
  // 审计表已收编统一引擎（2026-12-02）：展开是行内 .mcp-audit-expander 按钮，行本身无点击语义。
await evalJs(`(() => { const btn = [...document.querySelectorAll('[data-console-table="mcp|audit"] .mcp-audit-expander')].find((n) => n.getClientRects().length); if (btn) btn.click(); return true; })()`);
  await sleep(800);
  await visit('MCP排障包');

  const sum = summarize(acc);
  const tag = (theme === 'dark' ? '暗' : '亮') + (viewport <= 480 ? '-390' : '');
  record(`${tag}-文本完整性（禁用≥3 / 占位与输入值≥4.5）`, sum.textIssues.length === 0, JSON.stringify(sum.textIssues));
  record(`${tag}-控件边界与状态 ≥3:1`, sum.controlIssues.length === 0, JSON.stringify(sum.controlIssues));
  record(`${tag}-图标与图表 ≥3:1`, sum.iconIssues.length === 0 && sum.graphicIssues.length === 0
    && acc.measured.icons > 0,
    JSON.stringify({ icons: sum.iconIssues, graphics: sum.graphicIssues, measured: acc.measured }));
  // sparkline 走「元信息 tab + 刷新一次」补测路径后必须真的量到（2026-11-25：
  // 之前 mock 没有「堆积」条目、门禁也没切 tab，图表判据恒 0 命中却是绿的）。
  record(`${tag}-sparkline 描边/填充 ≥3:1（元信息面板）`, acc.measured.graphics > 0,
    `measured.graphics=${acc.measured.graphics}`);
  const focus = { bad: acc.focusBad }; // 逐页已累计
  record(`${tag}-焦点指示 ≥3:1 且 ≥2px（真实 Tab 路径，逐页）`, focus.bad.length === 0, JSON.stringify({ bad: focus.bad }));
  record(`${tag}-状态点均有文字冗余`, sum.dots.total === 0 || sum.dots.colorOnly.length === 0,
    JSON.stringify(sum.dots));
  record(`${tag}-发丝线普查（装饰性仅存档）`, true, JSON.stringify(sum.hairlines));
  const uniqAlign = (arr) => { const seen = new Set(); return arr.filter((i) => { const k = JSON.stringify(i); if (seen.has(k)) return false; seen.add(k); return true; }).slice(0, 10); };
  const alignGroups = { controlCenters: uniqAlign(acc.align.controlCenters), chipHeights: uniqAlign(acc.align.chipHeights), trailingEdges: uniqAlign(acc.align.trailingEdges), columnLefts: uniqAlign(acc.align.columnLefts) };
  record(`${tag}-几何对齐（控件中心/chip 高/行尾簇/列左缘）`, Object.values(alignGroups).every((g) => g.length === 0), JSON.stringify(alignGroups));
  return acc;
};

const accDark = await runTheme('dark');
const accLight = await runTheme('light');
// 窄档（390）：列会被折叠/横滑轨化，渲染出与宽档不同的元素集合——单独扫一轮
await runTheme('dark', 390);
await runTheme('light', 390);

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 全元素审计：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) failed.forEach((r) => console.log(`  失败：${r.name} — ${r.detail || ''}`));
process.exit(failed.length ? 1 : 0);
