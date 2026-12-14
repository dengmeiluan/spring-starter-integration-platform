/**
 * 列表页滚动/粘性表头/分页可见/选择框皮肤 门禁（2026-11-27 用户实报补装）。
 *
 * 背景（用户原话与实拍）：
 *   - 「我的意思表头都往下滚遮挡了」——表头统一时加的 `th{position:relative}` (0,4,2)
 *     压过了所有 `position:sticky` 表头规则（连接页/抽屉/共享契约均 (0,3,2) 档），
 *     滚动时表头跟着内容滚走；本门禁量 **滚动 300px 后 th 是否仍钉在表区顶部**。
 *   - 「下面翻页都看不到了」——接入链路页没有自己的滚动区，超出视口的内容被
 *     .page-panel 的 overflow:hidden 静默裁掉；本门禁量 **每页在 606 短视口下
 *     分页器是否在视口内**，以及「固定高面板 + 表区内部滚动」契约是否成立。
 *   - 「选中的勾选变黑块」——antd6 的勾号画在 `.ant-checkbox::after`，WCAG 24px
 *     命中区伪元素把它整块替换掉了；本门禁量 **勾选后 ::after 勾号仍在、input 命中盒 ≥24**。
 *
 * 用法：node scripts/verify-table-scroll.mjs [--self-test]
 * 前置：npm run build；PREVIEW_PORT（默认 8898）上有 flat-preview（脚本会自拉）。
 */
import { spawn } from 'node:child_process';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const HOST = process.env.CDP_HOST || '127.0.0.1';
import { previewPort } from './previewPort.mjs';

const PORT = previewPort();
const BASE = `http://${HOST}:${PORT}/index.html`;

/* ── 判据（纯函数，--self-test 用坏样本证明它真的会红） ─────────────────── */
const alphaOf = (color) => {
  const m = String(color).match(/rgba?\(([^)]+)\)/);
  if (!m) return 0;
  const parts = m[1].split(',').map((v) => Number(v.trim()));
  return parts.length >= 4 ? parts[3] : 1;
};

/** 粘性表头：滚动后 th 钉在表区顶部、不透明、命中点落在该 TH 的子树内。 */
const judgeSticky = ({ pos, thTop, contentTop, bg, hitInTh }) => (
  pos === 'sticky'
  && Math.abs(thTop - contentTop) <= 3
  && alphaOf(bg) >= 0.99
  && hitInTh === true
);

/** 页面不静默裁切：内容装得下，或面板自身可滚，或面板内有内部滚动容器。 */
const judgePanel = ({ sh, ch, overflowY, hasInnerScroller }) => (
  sh <= ch + 1 || /auto|scroll/.test(overflowY) || hasInnerScroller
);

/** 分页器必须在视口内（606 短视口是 quotehub iframe 实高）。 */
const judgePager = ({ bottom, top, innerHeight }) => top >= 0 && bottom <= innerHeight + 1;

/** 粘底分页：sticky + 不透明（行不得透出）+ 命中点落在自身（行不盖分页）。 */
const judgePagerSticky = ({ pos, bg, hitInPager }) => pos === 'sticky' && alphaOf(bg) >= 0.99 && hitInPager === true;

/** 勾选视觉：::after 勾号还在（opacity 1）、勾号笔画为浅色、input 命中盒 ≥24。
    antd6 勾号是 ::after 的右边+下边两条 2px 描边（上/左为 0），取 borderRightColor。 */
const judgeCheckbox = ({ afterOpacity, afterBorderRightColor, hitW, hitH }) => {
  const m = String(afterBorderRightColor).match(/rgba?\(([^)]+)\)/);
  const rgb = m ? m[1].split(',').map((v) => Number(v.trim())) : [0, 0, 0];
  const light = rgb[0] >= 200 && rgb[1] >= 200 && rgb[2] >= 200;
  return Number(afterOpacity) >= 0.99 && light && hitW >= 23 && hitH >= 23;
};

if (process.argv.includes('--self-test')) {
  const checks = [
    ['坏样本：表头 relative 被滚走', judgeSticky({ pos: 'relative', thTop: -214, contentTop: 186, bg: 'rgb(255,255,255)', hitInTh: true }), false],
    ['坏样本：粘性但透明底（行透出）', judgeSticky({ pos: 'sticky', thTop: 186, contentTop: 186, bg: 'rgba(255,255,255,0)', hitInTh: true }), false],
    ['坏样本：行盖在表头上', judgeSticky({ pos: 'sticky', thTop: 186, contentTop: 186, bg: 'rgb(255,255,255)', hitInTh: false }), false],
    ['好样本：粘性不透明可命中', judgeSticky({ pos: 'sticky', thTop: 186, contentTop: 186, bg: 'rgb(255,255,255)', hitInTh: true }), true],
    ['坏样本：内容 1750 落进 900 的 hidden 面板', judgePanel({ sh: 1750, ch: 900, overflowY: 'hidden', hasInnerScroller: false }), false],
    ['好样本：内部滚动容器', judgePanel({ sh: 1750, ch: 900, overflowY: 'hidden', hasInnerScroller: true }), true],
    ['坏样本：分页器滚出视口', judgePager({ top: 640, bottom: 700, innerHeight: 606 }), false],
    ['坏样本：黑块勾选（::after 被换成空块）', judgeCheckbox({ afterOpacity: 0, afterBorderRightColor: 'rgba(0,0,0,0.88)', hitW: 20, hitH: 20 }), false],
    ['好样本：白勾 24px 命中', judgeCheckbox({ afterOpacity: 1, afterBorderRightColor: 'rgb(255,255,255)', hitW: 24, hitH: 24 }), true],
    ['坏样本：粘底分页透明（行透出叠字）', judgePagerSticky({ pos: 'sticky', bg: 'rgba(255,255,255,0)', hitInPager: true }), false],
    ['坏样本：行盖在粘底分页上', judgePagerSticky({ pos: 'sticky', bg: 'rgb(255,255,255)', hitInPager: false }), false],
    ['好样本：粘底不透明可命中', judgePagerSticky({ pos: 'sticky', bg: 'rgb(255,255,255)', hitInPager: true }), true],
  ];
  let ok = true;
  for (const [name, actual, expected] of checks) {
    const pass = actual === expected;
    ok = ok && pass;
    console.log(`${pass ? 'PASS' : 'FAIL'}  ${name} → ${actual}（期望 ${expected}）`);
  }
  console.log(ok ? 'SELF-TEST PASS' : 'SELF-TEST FAIL');
  process.exit(ok ? 0 : 1);
}

/* ── 预览服务 ─────────────────────────────────────────────────────────── */
async function reachable() {
  try {
    const res = await fetch(BASE);
    return res.ok;
  } catch {
    return false;
  }
}
if (!(await reachable())) {
  spawn(process.execPath, ['scripts/flat-preview.mjs', String(PORT)], { stdio: 'ignore' });
  for (let i = 0; i < 40 && !(await reachable()); i += 1) {
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
}

const results = [];
const record = (scope, name, ok, detail = '') => {
  results.push({ scope, name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  [${scope}] ${name}${detail ? ` — ${detail}` : ''}`);
};

const browser = await chromium.launch({ headless: true });

const VIEWPORTS = [[1280, 606], [1680, 900]];
/** 每页契约：面板选择器 / 表区滚动容器 / 粘性表头测量点 / 分页器容器。 */
const PAGE_CONTRACT = {
  connections: {
    panel: '.infrastructure-connections-page',
    scroller: '.connection-table-region .ant-table-content',
    stickyTh: '.connection-table-region .ant-table-thead th',
    pager: '.console-pager',
  },
  'resource-locator': {
    panel: '.infrastructure-resource-locator',
    scroller: '.ant-table-body',
    stickyTh: null,
    pager: '.console-pager',
  },
  pipeline: {
    panel: '.pipeline-page',
    scroller: '.infra-list-region .ant-table-content',
    stickyTh: '.infra-list-region .ant-table-thead th',
    pager: '.pipeline-page .console-pager',
  },
  'config-center': {
    panel: '.infrastructure-config-center-page',
    // 2026-12-01 收编统一引擎后主列表是 antd 表（config|list），内滚容器为表体。
    scroller: '[data-console-table="config|list"] .ant-table-body',
    stickyTh: null,
    pager: null,
  },
  mcp: {
    panel: '.mcp-tools-page',
    scroller: '.mcp-stage',
    stickyTh: null,
    pager: null,
  },
  sources: {
    panel: '.sources-page',
    scroller: null,
    stickyTh: null,
    pager: null,
  },
  'platform-links': {
    panel: '.platform-links-page',
    scroller: null,
    stickyTh: null,
    pager: null,
  },
};

for (const [width, height] of VIEWPORTS) {
  const ctx = await browser.newContext({ viewport: { width, height } });
  await ctx.addInitScript(() => {
    localStorage.setItem('quote-hub-admin-auth', JSON.stringify({ state: { token: 'table-scroll-gate' }, version: 0 }));
    localStorage.removeItem('infra.console.prefs.v1');
  });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(String(e).slice(0, 160)));

  for (const [route, contract] of Object.entries(PAGE_CONTRACT)) {
    const scope = `${route}@${width}x${height}`;
    errors.length = 0;
    await page.goto(`${BASE}?t=${Date.now()}#/${route}`, { waitUntil: 'domcontentloaded' });
    await page.waitForSelector(contract.panel, { timeout: 20000 }).catch(() => {});
    await page.waitForTimeout(1800);

    const visible = await page.evaluate((sel) => {
      const panels = [...document.querySelectorAll(sel)].filter((el) => el.getBoundingClientRect().height > 0 && el.offsetParent !== null);
      return panels.length > 0;
    }, contract.panel);
    record(scope, '页面可见（不是白屏/回退）', visible);
    if (!visible) continue;

    /* 1) 不静默裁切 + 分页在视口内 */
    const layout = await page.evaluate(({ panelSel, scrollerSel, pagerSel }) => {
      const panels = [...document.querySelectorAll(panelSel)].filter((el) => el.getBoundingClientRect().height > 0 && el.offsetParent !== null);
      const panel = panels[0];
      const cs = getComputedStyle(panel);
      const inner = [...panel.querySelectorAll('*')].some((el) => {
        const s = getComputedStyle(el);
        return /auto|scroll/.test(s.overflowY) && el.scrollHeight > el.clientHeight + 4 && el.getBoundingClientRect().height > 0;
      });
      const pager = pagerSel ? panel.querySelector(pagerSel) : null;
      const pr = pager ? pager.getBoundingClientRect() : null;
      const scroller = scrollerSel ? panel.querySelector(scrollerSel) : null;
      return {
        sh: panel.scrollHeight,
        ch: panel.clientHeight,
        overflowY: cs.overflowY,
        hasInnerScroller: scroller ? scroller.scrollHeight > scroller.clientHeight + 4 : inner,
        scrollerFound: scroller != null,
        scrollerFits: scroller ? scroller.scrollHeight <= scroller.clientHeight + 4 : false,
        pager: pr ? { top: pr.top, bottom: pr.bottom } : null,
      };
    }, { panelSel: contract.panel, scrollerSel: contract.scroller, pagerSel: contract.pager });

    record(scope, '内容不被静默裁切（面板可滚或表区内部滚动）',
      judgePanel(layout), `sh=${layout.sh} ch=${layout.ch} overflowY=${layout.overflowY} inner=${layout.hasInnerScroller}`);
    if (contract.scroller) {
      record(scope, '表区滚动容器存在（内容溢出时可内部滚动）',
        layout.scrollerFound && (layout.hasInnerScroller || layout.scrollerFits),
        `${contract.scroller} found=${layout.scrollerFound} scrollH>clientH=${layout.hasInnerScroller}`);
    }
    if (contract.pager) {
      record(scope, '分页器在视口内', layout.pager != null && judgePager({ ...layout.pager, innerHeight: height }),
        layout.pager ? `top=${Math.round(layout.pager.top)} bottom=${Math.round(layout.pager.bottom)}` : '未找到');
    }

    /* 2) 粘性表头：滚动 300px 后钉顶、不透明、可命中（只对 sticky 契约表） */
    if (contract.scroller && contract.stickyTh) {
      const sticky = await page.evaluate(({ scrollerSel, thSel }) => {
        const panels = [...document.querySelectorAll('.page-panel')].filter((el) => el.getBoundingClientRect().height > 0 && el.offsetParent !== null);
        const panel = panels[0];
        const scroller = panel.querySelector(scrollerSel);
        if (!scroller) return { error: 'no scroller' };
        scroller.scrollTop = 300;
        const th = panel.querySelector(thSel);
        if (!th) return { error: 'no th' };
        const cs = getComputedStyle(th);
        const thRect = th.getBoundingClientRect();
        const scRect = scroller.getBoundingClientRect();
        const hit = document.elementFromPoint(thRect.left + Math.min(40, thRect.width / 2), thRect.top + thRect.height / 2);
        return {
          pos: cs.position,
          thTop: thRect.top,
          contentTop: scRect.top,
          bg: cs.backgroundColor,
          hitInTh: hit != null && hit.closest('th') === th,
          hitTag: hit ? hit.tagName : 'NONE',
          scrolled: scroller.scrollTop,
        };
      }, { scrollerSel: contract.scroller, thSel: contract.stickyTh });
      if (sticky.error) {
        record(scope, '粘性表头可测（滚动容器/表头存在）', false, sticky.error);
      } else {
        record(scope, '滚动后表头钉在表区顶部', Math.abs(sticky.thTop - sticky.contentTop) <= 3,
          `thTop=${Math.round(sticky.thTop)} contentTop=${Math.round(sticky.contentTop)} pos=${sticky.pos} scrolled=${sticky.scrolled}`);
        record(scope, '表头不透明（行不透出）', alphaOf(sticky.bg) >= 0.99, `bg=${sticky.bg}`);
        record(scope, '表头命中点落在该列（子元素也算，行不盖表头）', sticky.hitInTh, `hit=${sticky.hitTag}`);
        record(scope, '判据合成', judgeSticky(sticky), JSON.stringify({ pos: sticky.pos, thTop: Math.round(sticky.thTop), contentTop: Math.round(sticky.contentTop) }));
        await page.evaluate(({ scrollerSel }) => {
          const panels = [...document.querySelectorAll('.page-panel')].filter((el) => el.getBoundingClientRect().height > 0 && el.offsetParent !== null);
          const scroller = panels[0].querySelector(scrollerSel);
          if (scroller) scroller.scrollTop = 0;
        }, { scrollerSel: contract.scroller });
      }
    }

    record(scope, '无运行时异常', errors.length === 0, errors.slice(0, 2).join(' | '));
  }

  /* 3) 选择框皮肤（antd6：勾号在根 ::after 上，不得被命中区伪元素替换） */
  {
    const scope = `checkbox@${width}x${height}`;
    await page.goto(`${BASE}?t=${Date.now()}#/connections`, { waitUntil: 'domcontentloaded' });
    await page.waitForSelector('.ant-table-tbody .ant-checkbox-input', { timeout: 20000, state: 'attached' }).catch(() => {});
    await page.waitForTimeout(1200);
    const before = await page.evaluate(() => {
      const input = document.querySelector('.ant-table-tbody tr.ant-table-row .ant-checkbox-input');
      if (!input) return null;
      const r = input.getBoundingClientRect();
      return { hitW: r.width, hitH: r.height };
    });
    record(scope, '未勾选前：选择框命中盒 ≥24（WCAG 2.5.8）',
      before != null && before.hitW >= 23 && before.hitH >= 23,
      before ? `${Math.round(before.hitW)}×${Math.round(before.hitH)}` : '未找到输入');

    if (before) {
      await page.$eval('.ant-table-tbody tr.ant-table-row .ant-checkbox-input', (el) => el.click());
      await page.waitForTimeout(300);
      const checked = await page.evaluate(() => {
        const box = document.querySelector('.ant-table-tbody .ant-checkbox-checked');
        if (!box) return null;
        const after = getComputedStyle(box, '::after');
        const input = box.querySelector('.ant-checkbox-input');
        const r = input.getBoundingClientRect();
        return {
          afterOpacity: after.opacity,
          afterBorderRightColor: after.borderRightColor,
          afterContent: after.content,
          hitW: r.width,
          hitH: r.height,
          selected: document.querySelectorAll('.ant-table-tbody tr.ant-table-row-selected').length,
        };
      });
      record(scope, '勾选后行进入选中态', checked != null && checked.selected >= 1, checked ? `selected=${checked.selected}` : '无选中');
      record(scope, '勾号仍在且为浅色（不是黑块）', checked != null && checked.afterContent !== 'none' && judgeCheckbox(checked),
        checked ? `opacity=${checked.afterOpacity} borderRight=${checked.afterBorderRightColor}` : '无检查项');
      await page.$eval('.ant-table-tbody .ant-checkbox-checked .ant-checkbox-input', (el) => el.click()).catch(() => {});
      await page.waitForTimeout(200);
    }
  }

  /* 4) MCP 审计粘底分页：拦截 mock 造 120 条留档（超过一页），滚到底后
     分页条必须常驻、不透明、且命中点落在自身——2026-12-03 实拍「行与分页叠字」回归。 */
  {
    const scope = `mcp-audit-pager@${width}x${height}`;
    const manyCalls = Array.from({ length: 120 }, (_, i) => ({
      at: Date.now() - i * 60_000,
      tool: i % 2 ? 'tools/call' : 'tools/list',
      method: 'tools/call',
      ok: i % 5 !== 0,
      ms: 12 + i,
      requestId: `probe-${i}`,
      ip: '127.0.0.1',
      remoteIp: '127.0.0.1',
      ua: 'gate/1.0',
      transport: 'streamable',
    }));
    await page.route('**/keys/calls*', (route) => (
      route.request().url().includes('/export')
        ? route.continue()
        : route.fulfill({
          // 控制台请求层只认 {code:200,data} 信封；直接回裸对象会被判成失败。
          json: {
            code: 200,
            data: {
              calls: manyCalls, count: manyCalls.length, scanned: manyCalls.length,
              retentionDays: 30, source: 'persistent', limit: 500, truncated: false,
              byKey: [], byTool: [], byHour: [], filtered: false,
            },
          },
        })
    ));
    await page.goto(`${BASE}?t=${Date.now()}#/mcp?mcp-tab=audit`, { waitUntil: 'domcontentloaded' });
    await page.waitForSelector('[data-console-table="mcp|audit"] tbody tr', { timeout: 20000 }).catch(() => {});
    await page.waitForTimeout(1200);
    const pagerState = await page.evaluate(() => {
      const root = document.querySelector('[data-console-table="mcp|audit"]');
      const pager = root?.querySelector('.console-pager');
      if (!pager) return { error: '分页条未渲染' };
      let scroller = pager.parentElement;
      while (scroller && scroller !== document.body) {
        const s = getComputedStyle(scroller);
        if (/(auto|scroll)/.test(s.overflowY) && scroller.scrollHeight > scroller.clientHeight + 4) break;
        scroller = scroller.parentElement;
      }
      if (scroller) scroller.scrollTop = scroller.scrollHeight;
      const cs = getComputedStyle(pager);
      const r = pager.getBoundingClientRect();
      const point = document.elementFromPoint(r.left + 28, r.top + Math.min(14, r.height / 2));
      return {
        pos: cs.position,
        bg: cs.backgroundColor,
        top: Math.round(r.top),
        bottom: Math.round(r.bottom),
        hitInPager: point != null && pager.contains(point),
        hitTag: point ? point.tagName : 'NONE',
        scrolled: scroller ? Math.round(scroller.scrollTop) : null,
      };
    });
    if (pagerState.error) {
      record(scope, '粘底分页可测（120 条留档）', false, pagerState.error);
    } else {
      record(scope, '滚动到底后分页条仍在（sticky）', pagerState.pos === 'sticky', `pos=${pagerState.pos} top=${pagerState.top} bottom=${pagerState.bottom}`);
      record(scope, '分页条不透明（行不透出）', alphaOf(pagerState.bg) >= 0.99, `bg=${pagerState.bg}`);
      record(scope, '分页条命中点落在自身（行不盖分页）', pagerState.hitInPager, `hit=${pagerState.hitTag}`);
      record(scope, '判据合成', judgePagerSticky(pagerState), JSON.stringify({ pos: pagerState.pos, hit: pagerState.hitInPager }));
    }
    await page.unroute('**/keys/calls*');
  }

  await ctx.close();
}

await browser.close();

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  console.log('失败项：');
  failed.forEach((r) => console.log(`  [${r.scope}] ${r.name} — ${r.detail}`));
}
process.exit(failed.length ? 1 : 0);
