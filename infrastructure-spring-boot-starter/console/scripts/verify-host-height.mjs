#!/usr/bin/env node
/**
 * 宿主内高可达性核查（零依赖，CDP 驱动）。
 *
 * <h3>为什么单独一个脚本</h3>
 * console 主要以 iframe 嵌在 quotehub 里：AdminLayout 留了 136px 上下预算，
 * 实际内高约 **606px**。壳层 `.infra-console-body` 是 `overflow: hidden`，且设计纪律
 * 明确「页面级滚动不允许出现」——于是**只要某页内容比 606px 高、又没有内部滚动容器，
 * 它下面那部分就永远够不到**，而 1440×900 的常规取证完全看不出来。
 *
 * 2026-11-18 实测：MCP 接入页内容 838–1200px，`pageScrollable=false` 且
 * `stageScrollable=false`，`window.scrollY` 恒 0 —— 五个工作台的下半屏全部不可达。
 *
 * <h3>判据（每页都要满足）</h3>
 * <ol>
 *   <li>文档不可滚：`scrollHeight <= clientHeight + 1`（页面级滚动是禁止的）；</li>
 *   <li>`window.scrollY === 0`；</li>
 *   <li>内容可达：要么内容装得下，要么页面里**存在**一个真正可滚的容器
 *       （`overflow-y` 为 auto/scroll 且 `scrollHeight > clientHeight`）。</li>
 * </ol>
 * 三条同时成立才算通过：只满足前两条而内容被裁，正是本脚本要抓的形态。
 *
 * 用法：npm run verify:host-height
 *   前置：`npm run build` + `npm run preview`（默认 8899）+ 带 `--remote-debugging-port=9333` 的 Chrome。
 * 环境变量：CDP_PORT / CDP_HOST / APP_URL / HOST_HEIGHT。
 */
import { assertPreviewUp, previewBase, previewOrigin, previewPort } from './previewPort.mjs';
import process from 'node:process';

const CDP_HOST = process.env.CDP_HOST || '127.0.0.1';
const CDP_PORT = Number(process.env.CDP_PORT || 9333);
const APP_URL = process.env.APP_URL || previewBase();

/**
 * 四个必须过的视口档：
 * - `host` 1440×606：quotehub iframe 的真实内高（AdminLayout 留了 136px 上下预算）；
 * - `mobile` 390×844：手机浏览器。窄档下页面同样是「固定高度 + 禁止页面滚动」，
 *   任何一个**不可滚的**前置区块（例如把信号链改成纵向堆叠）都会把工作台整体挤出可视区。
 */
const PROFILES = [
  { name: 'host', width: 1440, height: Number(process.env.HOST_HEIGHT || 606) },
  /**
   * 平板竖屏（2026-11-18 补）。
   *
   * <p>此前只有 1440×606 与 390×844 两档，中间 400–1000 宽是空的；而样式断点正好在
   * 560 / 640 / 760 / 1024 —— 768 落在「760 之上、1024 之下」，是断点之间最窄的
   * 桌面布局：两栏会保留、单栏密度又不够，最容易出「内容超出容器且没人滚」。
   */
  /**
   * 笔记本 1280×720（2026-11-19 补）。
   *
   * <p>这是最常见的一档，此前却不在覆盖里：1440×606 比它宽、768 比它窄，
   * 而它的高度（720）比 host 档多 114px、宽度少 160px——**宽高比例完全不同**，
   * 「横向刚好放下、纵向刚好不留白」的组合最容易在 KPI 行与表格列宽上出新问题。
   */
  { name: 'laptop', width: 1280, height: 720 },
  { name: 'tablet', width: 768, height: 1024 },
  { name: 'mobile', width: 390, height: 844 },
];

const ROUTES = [
  ['connections', '#/connections'],
  ['resources', '#/resource-locator'],
  ['links', '#/platform-links'],
  ['sources', '#/sources'],
  ['config-center', '#/config-center'],
  // MCP 页有五个工作台，**只测默认那个等于只测了五分之一**：
  // 2026-11-18 第 66 轮「审计页 KPI 时间戳被裁」就是守卫全绿、靠截图才发现的。
  // 第三位是「先点第几个 rail 再测」，其余页面不填。
  // 第四位是「测量前先点这个按钮」——**默认态干净 ≠ 交互态干净**：
  // 2026-11-19 跑完「协议自检」后舞台横向溢出 73px（判定行里那条长命令撑的），
  // 而守卫只跑默认态，所以它一直是绿的，直到有人真的点了那个按钮。
  ['mcp/01-overview', '#/mcp'],
  ['mcp/01-自检后', '#/mcp', undefined, '协议自检'],
  // 表单也是一个「点了才露出来」的面：2026-11-19 在 390 上验过签发表单是单列且无溢出，
  // 但**只有验过那一次**。加进守卫后，四档都会重跑一遍。
  ['mcp/04-签发表单', '#/mcp', 3, '签发密钥'],
  ['mcp/02-tools', '#/mcp', 1],
  ['mcp/03-clients', '#/mcp', 2],
  ['mcp/04-keys', '#/mcp', 3],
  ['mcp/05-audit', '#/mcp', 4],
];

const AUTH = JSON.stringify({ state: { token: 'design-review' }, version: 0 });

/**
 * **等内容稳定**再测量，而不是固定 sleep。
 *
 * <p>2026-11-18 实测的时序盲区：给审计页注入一个必然横滚的容器后，手动探测能看到
 * `stage 340 > 257`，但守卫仍全绿——因为留档列表是**异步加载**的，守卫点完 rail
 * 只等了 1500ms，那一刻汇总带还没渲染，测的是一个「还没长出来」的页面。
 *
 * <p>判据用「页面几何签名连续两次相同」：签名取 `.mcp-stage-body` 的
 * `scrollHeight + 后代元素数`。它同时反映「长高了」和「多/少了节点」，
 * 比单纯等时间靠谱，也比等某个选择器出现更通用（有些页面本来就没有该元素）。
 */
async function waitForStable(send, waitFn, timeoutMs = 8000) {
  const signal = `(() => {
    const root = document.querySelector('.mcp-stage-body') || document.body;
    if (!root) return null;
    return root.scrollHeight + ':' + root.querySelectorAll('*').length;
  })()`;
  let previous = null;
  let stableTicks = 0;
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const probe = await send('Runtime.evaluate', { expression: signal, returnByValue: true });
    const value = probe.result?.result?.value;
    if (value !== null && value === previous) {
      stableTicks += 1;
      if (stableTicks >= 2) return true;
    } else {
      stableTicks = 0;
      previous = value;
    }
    await waitFn(200);
  }
  return false;
}
const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function connect() {
  const list = await (await fetch(`http://${CDP_HOST}:${CDP_PORT}/json/list`)).json();
  const page = list.find((tab) => tab.type === 'page');
  if (!page) throw new Error('CDP 上没有可用页面：请带 --remote-debugging-port 启动 Chrome');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true });
    ws.addEventListener('error', reject, { once: true });
  });
  let nextId = 0;
  const pending = new Map();
  ws.addEventListener('message', (event) => {
    const message = JSON.parse(event.data);
    if (message.id && pending.has(message.id)) {
      pending.get(message.id)(message);
      pending.delete(message.id);
    }
  });
  const send = (method, params = {}) => new Promise((resolve) => {
    const id = ++nextId;
    pending.set(id, resolve);
    ws.send(JSON.stringify({ id, method, params }));
  });
  return { ws, send };
}

/**
 * 页面探针：逐元素判断「超出视口的内容有没有可滚祖先」。
 *
 * <p>为什么不能只看 `document.documentElement.scrollHeight`：壳层把页面压成
 * `height: 100vh; overflow: hidden`，于是文档高恒等于视口高——**即使 606px 以下
 * 全被裁掉，文档也"装得下"**。这正是 2026-11-18 MCP 页那个缺陷的形状：
 * pageScrollable=false、scrollY=0，看起来一切正常，实际下半屏永远够不到。
 *
 * <p>所以判据改成：对每个 bottom 超出视口的元素，向上找有没有「真的能滚」的祖先
 * （overflow-y 为 auto/scroll 且内容溢出）。找不到的，就是够不到的内容。
 */
const PROBE = `(() => {
  const shortCls = (el) => (el.className && typeof el.className === 'string'
    ? '.' + el.className.trim().split(/\\s+/).slice(0, 2).join('.')
    : '');
  /**
   * 失败信息要能定位到人。
   *
   * 2026-11-19 实测：[mobile/resources] div.infra-search-box 7<28 只有类名，
   * 为了找出「谁把谁挤窄」，我在路由、祖先链、flex 值之间试探了二十分钟。
   * 断言的价值一半在「红」，另一半在「红得能直接行动」——所以带上三层祖先及各自宽度。
   */
  const describe = (el) => {
    const chain = [];
    let node = el;
    for (let i = 0; i < 3 && node && node !== document.body; i += 1) {
      const width = Math.round(node.getBoundingClientRect().width);
      chain.push(node.tagName.toLowerCase() + shortCls(node) + '(' + width + ')');
      node = node.parentElement;
    }
    return chain.join(' < ');
  };
  const scrollers = [];
  for (const el of document.querySelectorAll('*')) {
    const s = getComputedStyle(el);
    if ((s.overflowY === 'auto' || s.overflowY === 'scroll') && el.scrollHeight > el.clientHeight + 1) {
      scrollers.push(describe(el) + ' (' + el.clientHeight + '<' + el.scrollHeight + ')');
    }
  }
  const unreachable = [];
  for (const el of document.querySelectorAll('body *')) {
    const rect = el.getBoundingClientRect();
    if (rect.height <= 0 || rect.bottom <= window.innerHeight + 1) continue;
    let node = el.parentElement;
    let scrollable = false;
    while (node && node !== document.documentElement) {
      const s = getComputedStyle(node);
      if ((s.overflowY === 'auto' || s.overflowY === 'scroll') && node.scrollHeight > node.clientHeight + 1) {
        scrollable = true;
        break;
      }
      node = node.parentElement;
    }
    if (!scrollable) unreachable.push(describe(el) + ' bottom=' + Math.round(rect.bottom));
  }
  return {
    winH: window.innerHeight,
    scrollY: window.scrollY,
    docScrollH: document.documentElement.scrollHeight,
    bodyTextLen: (document.body.innerText || '').trim().length,
    scrollers: scrollers.slice(0, 6),
    unreachableCount: unreachable.length,
    unreachableSample: [...new Set(unreachable)].slice(0, 4),
    overflows: (() => {
      // 横向溢出：元素内容比自身宽，而它自己**不**管溢出（overflow-x 是 visible/隐藏）——
      // 那种内容会被静默裁掉或压到邻居上。2026-11-18 在 1024 宽下就踩过：
      // 九列审计表比 stage 宽 94px，溢出交给 stage，横向滚动把吸附表头一起推走。
      // 允许的形态：元素自己 overflow-x: auto/scroll，或祖先里有人在横向滚。
      //
      // 两类必须排除，否则报的全是噪音（首次跑出 18 条、绝大多数是假警报）：
      //   ① antd 组件内部（ant-* 前缀；开关滑块带 transform，scrollWidth 天然大于
      //      clientWidth）；
      //   ② 自己就在做文本截断的（text-overflow: ellipsis / white-space: nowrap）——
      //      「截断」是它的设计，不是溢出。
      const OURS = /^(mcp|infra|page|sources|platform|console|shell|demo|rs)-/;
      const bad = [];
      for (const el of document.querySelectorAll('body *')) {
        if (el.scrollWidth <= el.clientWidth + 1) continue;
        const cls = typeof el.className === 'string' ? el.className : '';
        // antd 内部实现不归本仓管
        if (/(^|\s)ant-/.test(cls)) continue;
        // 只看自有布局容器：其它元素的溢出多半来自内部组件
        if (!OURS.test(cls)) continue;
        const s = getComputedStyle(el);
        if (s.overflowX === 'auto' || s.overflowX === 'scroll') continue;
        if (s.textOverflow === 'ellipsis' || s.whiteSpace === 'nowrap') continue;
        // 祖先有人横向可滚 → 不是裁切，是正常的内层滚动
        let node = el.parentElement;
        let covered = false;
        while (node && node !== document.documentElement) {
          const ps = getComputedStyle(node);
          if ((ps.overflowX === 'auto' || ps.overflowX === 'scroll') && node.scrollWidth > node.clientWidth + 1) {
            covered = true;
            break;
          }
          node = node.parentElement;
        }
        if (!covered) bad.push(describe(el) + ' ' + el.clientWidth + '<' + el.scrollWidth);
      }

      // **需要内部横滚的容器本身就是症状**：第 66 轮「KPI 把舞台撑出横滚、时间戳被裁」
      // 的盲区正在这里——溢出断言把 overflow-x:auto 当作「已处理」直接放过，
      // 于是「舞台自己在横滚」从来没被质疑过。这里把它单独捞出来交给白名单裁决。
      const scrollers = [];
      for (const el of document.querySelectorAll('body *')) {
        if (el.scrollWidth <= el.clientWidth + 1) continue;
        const cls2 = typeof el.className === 'string' ? el.className : '';
        if (!OURS.test(cls2)) continue;
        const style2 = getComputedStyle(el);
        if (style2.overflowX !== 'auto' && style2.overflowX !== 'scroll') continue;
        scrollers.push(describe(el));
      }
      return { bad: [...new Set(bad)], scrollers: [...new Set(scrollers)] };
    })(),
  };
})()`;

/**
 * 已知横向溢出（**基线，只减不增**）。
 *
 * <p>2026-11-18 首次开启「无横向裁切」断言时查出 8 处，全部是**既有**缺陷
 * （不是本批改动引入的）：两处 2px 级（页头 aside）、几处 20–30px（筛选条 / 表格容器）、
 * 一处 267px（连接页在 390 宽下整页内容比容器宽）。
 *
 * <p>不在这批一并修的理由：它们分布在四个页面，改法各不相同（有的是 min-width，
 * 有的是 chip 不换行），需要逐页看真实截图；混在「加断言」这次改动里会看不清是谁的锅。
 * 冻结在这里，新溢出照样红——后续每次修掉一个就从这里删一条。
 */
/**
 * **有意为之**的横向滚动容器白名单（每条都必须写理由）。
 *
 * <p>判据：横滚通常是症状——内容撑破了容器，于是加个 overflow:auto 让它「能滚」。
 * 那治的是症状。真正该做的是把内容压回容器宽度（见第 66 轮 KPI 时间戳）。
 * 只有「横向滚动本身就是这个控件语义」的地方才允许留在白名单里。
 */
const KNOWN_SCROLLERS = new Set([
  // 审计表：实测（四档 × 六页）只有 1280 档需要横滚，+45px（925/970，requestId 那一列）；
  // 768 及以下已改用紧凑形态（≤900 生效：留五列 + 其余进排障包），不再横滚。
  // 45px 属于「表格列多的常规交互」，保留。
  // 2026-12-02 收编：审计表/参数表/工具动作表都改为统一引擎，旧 .mcp-table-audit 等
  // 已不存在。引擎容器真实类名就是 `console-table`（data-console-table 是属性，不是类名，
  // 不能进本列表——白名单条目必须是源码里真能找到的类名，否则条目腐烂）。
  'console-table',
  // 信号链：实测只有 390 档需要横滚，+412px（272/684）。语义就是「一条链」，
  // 窄屏下改纵向会把整屏撑满（见 mcp-tools.css 同处注释）。保留。
  'mcp-signal-chain',
  // 资源目录表：390 实测确实在滚（257 宽，列多）。**这条是删掉后守卫立刻报红才确认的**——
  // 说明白名单条目必须靠「删掉试一次」来复核，光看注释和凭印象的量测都不够
  // （我第一次的探测脚本走错了路由，得到「从未触发」的错误结论）。
  'infra-resource-table-wrap',
  // 2026-11-23 微信级扁平 v3：指标/筛选/工具栏在手机与窄档改为**横向滚动带**
  // （微信小程序的横滑筛选语义：不把 7 个控件折成 5 行，也不缩成不可读的一列）。
  // 这些带子的一屏只露出一部分，但每一项都可滑到，是设计选择而非内容撑破。
  'infra-readout-band',
  'connection-kpi-row',
  'infra-connection-health-band',
  'infra-connection-filter-row',
  'infra-filter-chip-row',
  'infra-toolbar-row',
  'config-center-readout',
  'mcp-kpi-row',
  // 2026-11-23 v3.2：三处「本身就是一条轨」的控件——
  // ①组件工作台导航：手机从 3 行按钮墙改一条 44px tab 轨；
  // ②页头右簇动作：手机/平板从 wrap 两行改一条横滑动作带；
  // ③连接页分段+动作：与类型分段同轨，避免独占第二行。
  // 三处都保证「每一项都可滑到」且无横向裁切（本脚本另一条断言仍在守）。
  'mcp-workbench-bar',
  'page-masthead-aside',
  // 来源目录 7 轨与契约代码块：数据网格/等宽命令，窄档保留横滚比压成竖排可读
  'sources-directory',
  'sources-contract-code',
  // MCP 工具列/客户端网格：左轨 + 内容在 1280 档仍按最小宽度排，横滚是兜底
  'mcp-tool-list',
  'mcp-client-grid',
  // 代码/命令块：长命令行本来就该横滚——它是等宽文本，折行会破坏可复制性
  'code.mcp-command-code',
  'pre.mcp-code-block',
  'code.mcp-cell-mono',
  // 2026-12-02：统一 CodeBlock 的根类。mcp 客户端配置片段（390 实测 304/336）
  // 是等宽代码，横滚是语义本身；此前只登记了旧的 mcp 专属类名，收编后漏登。
  // 2026-12-08：KeyValueList 横向列头规格表（role="table"，收编原 antd Descriptions）；
  // 窄屏下 2~4 列保持列宽可读并横向自滚，与 console-table 同语义。
  'infra-kv-band',
  'console-code-block',
  // （2026-11-19 这一天删掉两条、恢复一条，三次复核结论合起来是这一节的由来：
  //   ① mcp-key-list —— 我凭印象写成「列多的台账」，实为纵向卡片列表（390 实测 210/292，
  //      溢出的是一枚 chip 与配额行）。删掉、改成折行。白名单写错会**替真缺陷挡枪**。
  //   ② infra-filter-chip-row —— 删掉后四档 × 六页全绿，确认从未需要，保持删除。
  //   ③ infra-resource-table-wrap —— 我的探测脚本走错路由，得出「从未触发」的错误结论；
  //      删掉后守卫当场报红（390 资源页 257 宽在滚），恢复并记下实测。
  //   结论：**白名单条目只能靠「删掉试一次」复核**，注释与一次性的量测都不够。
  //   注意：本块内的引号字符串都会被解析成白名单条目，注释里不要带引号。）
]);

const KNOWN_OVERFLOWS = new Set([
]);

/** 本轮真正命中的已知条目：跑完与基线比对，能发现「修好了但没删」的失效条目。 */
const seenOverflowKeys = new Set();

const results = [];
const record = (name, ok, detail) => {
  results.push({ name, ok, detail });
  console.log(`  ${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' — ' + detail : ''}`);
};

const { ws, send } = await connect();
await send('Page.enable');
await send('Runtime.enable');

// 2026-11-19：预览站没起时，这条守卫会一路报「找不到按钮 / 页面级不滚」——
// 看起来像布局坏了，实际是**根本没有页面**。先在门口验一次，把失败原因说对。
{
  let reachable = false;
  try {
    const response = await fetch(APP_URL, { signal: AbortSignal.timeout(4000) });
    reachable = response.ok;
  } catch {
    reachable = false;
  }
  if (!reachable) {
    console.error(`[FAIL] ${APP_URL} 打不开——先 \`npm run preview\`（或 npm run build 后起预览站）。`);
    console.error('       预览站没起时，下面所有断言都会报成「布局问题」，那是假原因。');
    process.exit(1);
  }
}

for (const profile of PROFILES) {
  await send('Emulation.setDeviceMetricsOverride', {
    width: profile.width, height: profile.height, deviceScaleFactor: 1, mobile: false,
  });
  console.log(`\n--- ${profile.name} ${profile.width}×${profile.height} ---`);

  for (const [name, hash, railIndex, interaction] of ROUTES) {
    await send('Page.navigate', { url: `${APP_URL}?t=${Date.now()}${hash}` });
    await wait(1500);
    await send('Runtime.evaluate', { expression: `localStorage.setItem('quote-hub-admin-auth', ${JSON.stringify(AUTH)})` });
    await send('Page.navigate', { url: `${APP_URL}?t=${Date.now()}${hash}` });
    await wait(600);
    await waitForStable(send, wait);
    // 需要先进某个工作台再测：点 rail 后等它渲染完（否则测的还是默认那个）
    if (railIndex !== undefined) {
      await send('Runtime.evaluate', {
        expression: `document.querySelectorAll('.mcp-workbench-tab')[${railIndex}]?.click()`,
      });
      await wait(300);
      await waitForStable(send, wait);
    }

    // 先在页面上点一下（如果这一档需要），再测量——把"点了才露出来"的面也纳入守卫
    if (interaction) {
      const clicked = await send('Runtime.evaluate', {
        expression: `(() => { const b = [...document.querySelectorAll('button')].find((el) => el.textContent.includes(${JSON.stringify(interaction)})); if (!b) return false; b.click(); return true; })()`,
        returnByValue: true,
      });
      if (!clicked.result?.result?.value) {
        record(`[${profile.name}/${name}] 交互按钮存在`, false, `找不到「${interaction}」按钮`);
      }
      await wait(1200);
      await waitForStable(send, wait);
    }

    const probe = await send('Runtime.evaluate', { expression: PROBE, returnByValue: true });
    const value = probe.result?.result?.value;
    const tag = `[${profile.name}/${name}]`;
    if (!value) {
      record(`${tag} 探针`, false, '拿不到页面几何（导航失败或页面未挂载）');
      continue;
    }
    record(`${tag} 页面级不滚`, value.docScrollH <= value.winH + 1, `docScrollH=${value.docScrollH} win=${value.winH}`);
    record(`${tag} scrollY 归零`, value.scrollY === 0, `scrollY=${value.scrollY}`);
    record(
      `${tag} 视口外内容可达`,
      value.unreachableCount === 0,
      value.unreachableCount === 0
        ? (value.scrollers.length ? `内部滚动容器：${value.scrollers.join(' / ')}` : '没有超出视口的内容')
        : `${value.unreachableCount} 个元素超出视口且没有可滚祖先，例如 ${value.unreachableSample.join(' ; ')}`,
    );
    // 需要内部横滚的容器：只有白名单里那几个是**有意**的（各有理由），新的直接红。
  {
    const scrollers = value.overflows.scrollers ?? [];
    // 匹配语义：白名单条目只要**出现在** describe 串里就算命中——describe() 会带
    // 前两个类名（`div.mcp-table.mcp-table-audit`），写死完整串会脆到每次加类名都要改。
    // 但条目本身仍必须是具体类名，不接受通配。
    const unknown = scrollers.filter((raw) => {
      const head = raw.split(' ')[0];
      // 取「点之后的类名片段」；条目本身就是裸类名时直接用整条。
      // **不许出现空片段**：空串会让 includes('') 恒真，把白名单变成「全部放行」——
      // 2026-11-18 我把条目从 div.mcp-xxx 改成裸类名后正是这么把断言弄成假绿的。
      return ![...KNOWN_SCROLLERS].some((entry) => {
        const fragment = entry.includes('.') ? entry.split('.').slice(1).join('.') : entry;
        return fragment.length > 0 && head.includes(fragment);
      });
    });
    record(
      `${tag} 无「需要内部横滚」的容器`,
      unknown.length === 0,
      unknown.length === 0
        ? (scrollers.length ? `${scrollers.length} 个白名单内的有意横滚：${scrollers.join(' / ')}` : '没有容器在横滚')
        : `这些容器在横滚但不在白名单：${unknown.join(' ; ')}——横滚通常是症状（内容撑破了），先用布局解决`,
    );
  }
  // 横向裁切：已知的 8 处冻结在基线里，**新增**一律红
    const overflowKeys = value.overflows.bad.map((item) => {
      const el = item.split(' ')[0];
      return { el, key: `${profile.name}/${name}/${el}`, raw: item };
    });
    const newOverflows = overflowKeys.filter((o) => !KNOWN_OVERFLOWS.has(o.key));
    for (const o of overflowKeys) {
      if (KNOWN_OVERFLOWS.has(o.key)) {
        seenOverflowKeys.add(o.key);
      }
    }
    record(
      `${tag} 无横向裁切`,
      newOverflows.length === 0,
      newOverflows.length === 0
        ? (overflowKeys.length
          ? `${overflowKeys.length} 处已知基线（见 KNOWN_OVERFLOWS），无新增`
          : '没有「内容比自身宽且自己不管溢出」的元素')
        : `${newOverflows.length} 个元素横向溢出且没人负责滚，例如 ${newOverflows.slice(0, 4).map((o) => o.raw).join(' ; ')}`,
    );
  }
}

ws.close();
const failed = results.filter((item) => !item.ok);

// 基线不许有失效条目：修好了却没删，等价于把「已修」重新算成「已知债」。
// 与 deadStyleSelectors 的「基线只减不增」同一个纪律——基线自己能证明它该缩小。
const staleOverflows = [...KNOWN_OVERFLOWS].filter((key) => !seenOverflowKeys.has(key));
if (staleOverflows.length) {
  results.push({
    name: '横向溢出基线无失效条目',
    ok: false,
    detail: `这些已不再溢出，请从 KNOWN_OVERFLOWS 删除：${staleOverflows.join(' ; ')}`,
  });
}
failed.length = 0;
failed.push(...results.filter((item) => !item.ok));

console.log(`\n=== 可达性（${PROFILES.map((p) => `${p.name} ${p.width}×${p.height}`).join(' + ')}）：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  failed.forEach((item) => console.log(`  失败：${item.name} — ${item.detail}`));
  process.exitCode = 1;
}
