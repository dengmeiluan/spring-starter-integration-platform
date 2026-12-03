// **configCenterTests 合集**（2026-11-16 合并）
//
// 由 2 个「无文档/脚本引用」的独立测试文件合并：
//   - configCenterApi.test.ts
//   - configCenterPage.test.ts
//
// 合并方式：import 按模块求并集后置顶 + 每个原文件正文包进块作用域。
// **断言与原实现一条未改**——只是搬到同一模块里执行。
import { readFileSync } from 'node:fs';
import test from 'node:test';
import assert from 'node:assert/strict';
import { stripComments } from './helpers/sourceText.ts';
import { softBreakPoints } from '../src/components/softBreak.ts';

// ── 原 configCenterApi.test.ts ───────────────────────────
{
const source = stripComments(readFileSync(
  new URL('../src/api/configCenter.ts', import.meta.url),
  'utf8',
));

test('config center endpoints use their own prefix, never the connections prefix', () => {
  // 配置中心与连接中心是两个入口：前缀混用会让权限点也一起混掉
  assert.match(source, /\/infrastructure\/config-center/);
  assert.match(source, /\/namespaces/);
  assert.match(source, /\/configs/);
  assert.match(source, /\/config`/);
  // 只检查代码里的请求路径，不检查注释（注释里说明「独立于连接中心」是应该的）
});

test('listConfigEntries sends paging params and omits empty filters', () => {
  assert.match(source, /pageNum/);
  assert.match(source, /pageSize/);
  assert.match(source, /keyword/);
  // 空 group/keyword 不发送：后端 requireOnly 白名单会拒未知参数，空串又会变成「分组为空」的假筛选
  assert.match(source, /params\.group \? \{ group: params\.group \} : \{\}/);
  assert.match(source, /params\.keyword \? \{ keyword: params\.keyword \} : \{\}/);
});

test('response interceptor already unwraps data — client must not read a second layer', () => {
  // 这里踩过：拦截器返回 result.data，再读 .data 得到 undefined，页面表现为「永远没有数据」
  assert.doesNotMatch(source, /response\\.data\\?\\.data/);
  assert.doesNotMatch(source, /response\\.data\\.data/);
});

test('unknown size stays nullable instead of being coerced to zero', () => {
  assert.match(source, /sizeBytes: number \| null/);
  assert.match(source, /configCount: number/);
});

test('content type admits truncation so the UI must say it', () => {
  assert.match(source, /truncated: boolean/);
});
}

// ── 原 configCenterPage.test.ts ──────────────────────────
{
const pageSource = stripComments(readFileSync(
  new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
  'utf8',
));
const drawerSource = stripComments(readFileSync(
  new URL('../src/features/config-center/ConfigContentDrawer.tsx', import.meta.url),
  'utf8',
));
const diffDrawerSource = stripComments(readFileSync(
  new URL('../src/features/config-center/ConfigDiffDrawer.tsx', import.meta.url),
  'utf8',
));
const consoleAppSource = stripComments(readFileSync(
  new URL('../src/ConsoleApp.tsx', import.meta.url),
  'utf8',
));
const styles = stripComments(readFileSync(
  new URL('../src/styles/config-center.css', import.meta.url),
  'utf8',
));

test('config center page keeps the coordinate-desk readout band', () => {
  // 坐标台纪律：页头身份 + 大数字读数带 + 目录行列表，不为这一页新造视觉层级。
  // 2026-11-15：字号从硬编码 32px 改为 `var(--infra-font-size-display)`——
  // 断言改为「必须走字阶令牌」，而不是钉死某个像素值（钉字面量会让每次字阶调整都假红）。
  assert.match(pageSource, /infra-readout-band/);
  // 2026-11-18：页头改为复用连接页的 `ConnectionPageMasthead`（同一条视觉纪律，
  // 且「收起概览」开关只保留一处实现）。断言因此接受两种写法：页内直接写
  // `page-masthead`，或引用那个组件——两者渲染出的都是同一个 `.page-masthead` 页头。
  // 不靠删断言放行：页头身份仍在被守护，只是落点从内联 HTML 换成组件引用。
  assert.match(pageSource, /page-masthead|ConnectionPageMasthead/);
  // 2026-12-02：读数格收编 components/ReadoutCell，字号契约落在共享原语
  // .infra-readout-value（polish.css）——config-center.css 已不再有自己的读数格规则。
  const readoutPrimitive = stripComments(readFileSync(
    new URL('../src/styles/polish.css', import.meta.url),
    'utf8',
  ));
  assert.match(
    readoutPrimitive,
    /\.infra-readout-value\s*\{[^}]*font-size:\s*var\(--infra-font-size-/,
    '读数带字号必须走字阶令牌（--infra-font-size-*），不得硬编码像素值',
  );
  // 本页 CSS 里不得再出现私有的读数格定义（防止第二套实现回流）
  assert.doesNotMatch(styles, /\.config-center-readout-(value|label|cell)\s*\{/,
    '配置中心又重新定义了私有读数格——应复用 components/ReadoutCell');
  // 页面必须复用共享原语，不得再手拼 value/label 两层 span
  assert.match(pageSource, /ReadoutCell/, '配置中心读数格必须复用 components/ReadoutCell');
});

test('readout band names the four facts a browser needs', () => {
  for (const label of ['命名空间', '配置文件', '分组', '当前范围']) {
    assert.ok(pageSource.includes(label), `读数带缺少「${label}」`);
  }
});

test('three load states never impersonate each other', () => {
  // 加载中：骨架；失败：可重试的「未加载」；真空：引导
  assert.match(pageSource, /Skeleton/);
  assert.match(pageSource, /重新加载/);
  assert.match(pageSource, /没有匹配的配置文件/);
  // 关键：失败态必须说清「这不代表没有配置」——数据面超时不是空列表
  assert.match(pageSource, /这不代表该命名空间没有配置/);
});

test('drawer retry is not a dead key when the load failed', () => {
  // 失败态下 content 是 null：重试必须靠记住的那一条重发，否则按钮点下去什么都不会发生
  assert.match(pageSource, /setPendingEntry\(entry\)/);
  assert.match(pageSource, /if \(pendingEntry\) \{/);
});

test('diff view keeps "unpaired" strictly apart from "no differences"', () => {
  // 这是整个对比功能最容易出的错：配不上对却被渲染成「两边一样」。
  assert.match(diffDrawerSource, /未配对/);
  assert.match(diffDrawerSource, /这不代表两边没有差异/);
  // 三条状态各自独立分支，不能互相冒充。
  // 2026-11-21 R149 随迁：分支判据从 diff 改为 effectiveDiff（忽略空白/注释开关
  // 的生效口径）——三态互斥的语义不变，只是「拿哪份结果来判」多了一层口径选择。
  assert.match(diffDrawerSource, /!effectiveDiff\.paired \? \(/);
  assert.match(diffDrawerSource, /effectiveDiff\.paired && effectiveDiff\.identical \? \(/);
  assert.match(diffDrawerSource, /effectiveDiff\.paired && !effectiveDiff\.identical \? \(/);
});

test('diff failures do not fall through to an identical verdict', () => {
  // 请求失败必须走失败态；落成空 diff 就等于宣称「没有差异」
  assert.match(pageSource, /setDiff\(null\);\s*[\r\n]+\s*setDiffFailed\(true\)/);
  assert.match(diffDrawerSource, /这不代表两份配置相同/);
});

test('diff supports repair by picking the right-hand data id manually', () => {
  assert.match(diffDrawerSource, /手动指定目标环境的 Data ID/);
  assert.match(pageSource, /onPickRightDataId/);
});

test('narrow screens fold the side-by-side diff instead of squashing it', () => {
  assert.match(styles, /@media \(max-width: 900px\)[\s\S]{0,600}\.config-center-diff-row/);
});

test('all-scope shows a standing banner so nobody mistakes a subset for everything', () => {
  assert.match(pageSource, /全部命名空间（含未登记）/);
  assert.match(pageSource, /scope/);
});

test('drawer shows truncation and public-group visibility explicitly', () => {
  assert.match(drawerSource, /已截断/);
  assert.match(drawerSource, /public/);
  // 原文不做语法高亮：只做等宽与软换行开关
  assert.match(drawerSource, /关闭软换行|开启软换行/);
  assert.match(styles, /\.config-center-content\s*\{[^}]*white-space:\s*pre/);
});

test('page is routed and reachable from the left spine', () => {
  assert.match(consoleAppSource, /'#\/config-center'/);
  assert.match(consoleAppSource, /服务配置/);
  assert.match(consoleAppSource, /config-center\.css/);
});

test('narrow viewports collapse the two-column body', () => {
  assert.match(styles, /@media \(max-width: 720px\)[\s\S]{0,400}\.config-center-body/);
});

test('截断提示不许写死阈值（宿主可配），必须给出真实原文长度', () => {
  // 后端 `infrastructure.config-center.max-content-chars` 可配（默认 512*1024）。
  // 原来文案写死「前 512K 字符」——宿主一改就对不上；而响应里其实带了 sizeBytes（原文总长）。
  // 2026-11-20 W19：content → displayed（历史版优先展示，长度取自所见内容）。
  assert.ok(!drawerSource.includes('前 512K 字符'), '截断提示写死了阈值');
  assert.match(drawerSource, /原文共 \$\{displayed\.sizeBytes\} 字符/, '没有给出真实原文长度');
  assert.match(drawerSource, /阈值由宿主配置（默认 512K）/, '没有说明阈值可配');
});

test('对比抽屉的文案不按「左右」指代（窄屏折叠后没有左右）', () => {
  // 2026-11-19：窄屏把两栏折成行内，「右侧 Data ID」就没有指代物了。
  // 改成按名字引用——同一抽屉里 select 的 label 就叫「目标环境」，用它。
  assert.ok(!diffDrawerSource.includes('右侧 Data ID'), '「右侧」在窄屏折叠后没有指代物');
  assert.match(diffDrawerSource, /目标环境的 Data ID 由后端按「同名 → 去环境前后缀」自动配对/);
  assert.ok((diffDrawerSource.match(/手动指定目标环境的 Data ID/g) ?? []).length >= 2, '两处手动指定都要改成按名字引用');
});
}

// ── 关键字防抖（2026-11-19） ──────────────────────────────
{
  const page = stripComments(readFileSync(
    new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
    'utf8',
  ));

  test('Data ID 过滤走 300ms 防抖，不许每击键拉一次', () => {
    // 实测：每 60ms 一击连敲 6 次 → 6 个 `GET /config-center/configs?keyword=…`，
    // 而这个页面一次还要并行翻多页，逐字打代价更大。修后同样操作只剩 1 个请求。
    assert.match(page, /const \[debouncedKeyword, setDebouncedKeyword\] = useState\(keyword\)/,
      '没有防抖状态');
    assert.match(page, /window\.setTimeout\(\(\) => setDebouncedKeyword\(keyword\), 300\)/,
      '防抖没有 300ms 定时');
    assert.match(page, /loadEntries\(activeNamespaceId, activeGroup, debouncedKeyword\)/,
      '请求仍然吃未防抖的 keyword');
    // 唯一允许「用未防抖 keyword 发请求」的地方是手动刷新（refreshAll）——
    // 点刷新就该用你现在框里的词，等 300ms 反而不对。所以这里只查 effect 那一处。
    assert.ok(
      !/useEffect\(\(\) => \{[\s\S]{0,200}?loadEntries\(activeNamespaceId, activeGroup, keyword\)/.test(page),
      'effect 里还有用未防抖 keyword 发请求的分支',
    );
  });
}

// ── 主搜框分组命中 / 列头 / 死列（2026-11-19 实拍修复） ────────────────
{
  const page = stripComments(readFileSync(
    new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
    'utf8',
  ));
  const css = readFileSync(
    new URL('../src/styles/config-center.css', import.meta.url),
    'utf8',
  );

  test('主搜框同时给分组命中 chips——不许只查 Data ID', () => {
    // 用户实报"配置中心没有按照 group 检索"：主框关键字是下推 dataId 检索，
    // 打分组名 0 命中又无出口。chips 点击必须选中该分组并清关键字
    // （不清则 dataId 检索与分组过滤求交几乎必然空集）。
    assert.match(page, /keywordGroupHits/, '没有分组命中计算');
    assert.match(page, /分组命中 /, '界面没有分组命中区块');
    assert.match(
      page,
      /onClick=\{\(\) => \{\s*setActiveGroup\(group\);\s*setKeyword\(''\);/,
      '命中 chip 的点击没有同时选中分组并清关键字',
    );
  });

  test('列表必须有列头（数据文件/分组/格式/最近变更/对比）', () => {
    // 实拍：五行信息裸排无表头，读者只能猜每列是什么。
    // 2026-12-01 收编统一引擎：列头由 columns[].title 生成（antd thead）。
    assert.match(page, /<ConsoleTableSurface<ConfigCenterListRow>/, '主列表没有走统一表格引擎');
    for (const label of ['数据文件', '格式', '最近变更', '对比']) {
      assert.ok(page.includes(`>${label}<`) || page.includes(`'${label}'`), `列头缺少「${label}」`);
    }
    assert.match(css, /\.config-center-group-head/, '组头样式丢失（组头行仍在引擎表里）');
  });

  test('环境对比钮常显——不许 opacity 悬停显形', () => {
    // 实拍半透明钮悬浮在行内容上像浮层遮挡；且 opacity:0 不脱流，
    // 未悬停时每行右侧永远有一段看不见的空。
    const rule = /config-center-row-diff[^{]*\{[^}]*\}/.exec(css)?.[0] ?? '';
    assert.ok(rule, '找不到 .config-center-row-diff 规则');
    assert.ok(!/opacity\s*:\s*0/.test(rule), '对比钮还在用 opacity:0 隐身');
  });

  test('size 列不许渲染死列「—」', () => {
    // 列表端点恒返 sizeBytes=null（只有读原文才有长度），
    // 实拍整列「—」白占宽度。真有值才渲染。
    assert.doesNotMatch(page, /sizeBytes === null \? '—'/, '死列占位又回来了');
    assert.match(page, /entry\.sizeBytes != null \?/, 'size 值渲染没有判空保护');
  });

  test('前缀族 chips 展开后必须有收起出口，且过滤切换时复位', () => {
    // 兵蚁审查：展开后按钮消失=只有去路没有回程；展开态跨场景残留
    // 会让"换过滤条件"看起来像没生效。
    assert.match(page, /收起前缀族，回到前 6 族/, '左栏前缀族缺收起出口');
    assert.match(page, /收起前缀族，回到前 8 族/, 'xns 前缀族缺收起出口');
    assert.match(
      page,
      /setXnsPrefixExpanded\(false\);\s*setRailPrefixExpanded\(false\);/,
      '过滤/模式切换时没有复位前缀族展开态',
    );
  });

  test('筛选/计数 chip 归一（2026-11-22 波15 W-B3）：三族统一 gap 4 + padding 1px 8px + fontSize 12', () => {
    // 左栏前缀族 / xns 命名空间 / xns 组内前缀族三处语境同为筛选计数 chip，
    // 此前 gap 4/6/6、chip padding '0 6px'/'2px 10px'/'1px 8px'、字号 11/继承/12 三套并存。
    // 统一 chip 标准档（gap 4 + '1px 8px' + 12）；同流「…另有/收起」轻钮只归水平 8（'0 8px'）。
    assert.match(page, /flexWrap: 'wrap', gap: 4, margin: '2px 0 4px'/, '左栏前缀族 chip 行 gap 必须 4');
    assert.match(page, /flexWrap: 'wrap', gap: 4, margin: '6px 0'/, 'xns 命名空间 chip 行 gap 必须 4');
    // 2026-12-02 收编引擎：xns 组内前缀族 chips 从组头内嵌改为独立整行（xns-prefix），
    // 容器同为 gap 4、flexWrap wrap（padding 走行内衬，不占 margin）。锚两处容器共用同一
    // gap/flexWrap 口径即可证明两族一致。
    const chipRowCount = (page.match(/flexWrap: 'wrap',[\s\S]{0,60}?gap: 4,/g) ?? []).length;
    assert.ok(chipRowCount >= 2, `xns chip 行未共用同一 gap 4 + wrap 口径（命中 ${chipRowCount} 处，应 ≥2）`);
    // chip 档位（fontSize 12 + 1px 8px + 圆角 999）收进单一 CSS 类 .config-center-kw-group-chip，
    // 页面三族 chip 一律复用它（不再各写内联档位——收编前正是三套并存）。
    assert.match(page, /className="config-center-kw-group-chip"/, '筛选 chip 未复用统一 chip 类');
    assert.doesNotMatch(page, /fontSize: 11, padding: '0 6px'/, '左栏 chip 11px + 0 6px 旧档不得回潮');
    assert.doesNotMatch(page, /'2px 10px'/, 'xns 命名空间 chip 2px 10px 旧档不得回潮');
  });

  test('分组栏手柄键盘可调宽（ARIA window-splitter 规范）', () => {
    // 兵蚁审查遗留：role=separator 无 tabIndex/键盘操作=键盘用户无法调宽。
    // ←/→ ±8、Shift ±24、Home 复位默认，钳制与鼠标拖拽同界（160~520）。
    // 2026-11-27 语义壳统一 SplitterHandle：tabIndex/值域在组件内单源；页面留绑定。
    assert.match(page, /<SplitterHandle[\s\S]{0,200}?min=\{160\}/, '手柄缺键盘可达性接线（min 绑定）');
    assert.match(page, /value=\{railWidth\}/, '手柄缺当前值绑定');
    // 2026-12-02：键盘机关收进 usePanelSplitWidth（单一实现，内部统一调 handleResizeKeydown）。
    const hookAt = page.indexOf('onHandleKeyDown: onRailHandleKeyDown');
    assert.ok(hookAt > 0, '缺分栏钩子接线（onRailHandleKeyDown）');
    const hookSlice = page.slice(hookAt, hookAt + 400);
    assert.match(hookSlice, /step: 8,\s*shiftStep: 24,/, '缺 Shift 加速档');
    assert.match(hookSlice, /defaultWidth: RAIL_DEFAULT_WIDTH,/, 'Home 缺复位默认');
    assert.match(hookSlice, /minWidth: 160,/, '键盘钳制与鼠标同界（下限 160）');
    assert.match(hookSlice, /maxWidth: 520,/, '键盘钳制与鼠标同界（上限 520）');
    assert.match(hookSlice, /storageKey: 'infra\.config\.railWidth\.v1'/, '缺宽度记忆键');
    assert.match(css, /\.cc-rail-handle:focus-visible/, '键盘焦点不可见');
  });

  test('⌘K 面板最近使用置顶 + 空态带下一步 hint（CMP R4，对标 ES 法则 4/23）', () => {
    assert.match(page, /infra\.config\.paletteRecent\.v1/, '没有最近使用持久化键');
    assert.match(page, /最近使用/, '空查询没有"最近使用"分组');
    assert.match(page, /没有匹配的分组——换个更短的关键词试试/, '空态缺下一步 hint');
    // 去重：置顶的最近项不许在主列表重复出现
    assert.match(page, /paletteRecent\.some\(\s*\(item\) => item\.namespaceId === row\.namespaceId/, '最近项与主列表未去重');
  });

  test('⌘K 结果区展开出口：超阈值给「展开全部 N 条/收起」，选择后自动收复（2026-11-22）', () => {
    // 固定 maxHeight 320 只能滚动——索引命中 20 条 + 最近 8 条时尾部要有出口；
    // 展开 ×3 防弹窗溢出；展开态是会话态（useState），选择（jumpToGroup/openConfig）
    // 与关闭都收回复原，防下次打开残留满屏列表。
    // 2026-12-03 收编：出口按钮与常量在共享 PaletteExpandButton（与 PageQuickPalette
    // 同一份），页面只接 testId/expanded/count。
    const paletteExpand = readFileSync(
      new URL('../src/components/console/PaletteExpandButton.tsx', import.meta.url),
      'utf8',
    );
    assert.match(page, /testId="cc-palette-expand"/, '缺 palette 展开开关锚');
    assert.match(page, /maxHeight: paletteExpanded \? PALETTE_LIST_MAX_EXPANDED : PALETTE_LIST_MAX_COLLAPSED/, '展开/收起必须切换 maxHeight（960/320）');
    assert.match(paletteExpand, /展开全部 \$\{count\} 条/, '展开钮必须给真实行数 N（含最近使用段）');
    assert.match(page, /count=\{paletteRowCount\}/, '展开钮未接真实行数');
    assert.match(paletteExpand, /count <= PALETTE_EXPAND_THRESHOLD/, '开关必须超阈值才渲染（≤9 行时是噪点）');
    assert.match(page, /setPaletteOpen\(false\);\s*setPaletteExpanded\(false\);\s*openConfig\(/, '选择配置项后展开态未收复');
    assert.match(page, /setPaletteOpen\(false\);\s*setPaletteExpanded\(false\);\s*setPaletteQuery\(''\);/, 'jumpToGroup 后展开态未收复');
  });

  test('xns/⌘K 行信息分层：ns 名环境语义色 + 条数 tabular-nums（2026-11-22）', () => {
    // xns 索引行与 ⌘K 结果行此前是「两段同一种灰」，与主列表行（等宽胶囊+徽标）分层
    // 不对齐。轻量提升：ns 段套环境语义色（生产=琥珀+600，EnvTag production 同源 var；
    // 刻意不加 EnvTag 徽标——20px Tag 会撑行高，这里只做字重/颜色微分层）。
    assert.match(page, /import \{ isProductionEnvironment \} from '\.\.\/features\/connections\/connectionCapabilities';/, '环境判据必须与 EnvTag 同源（isProductionEnvironment）');
    assert.match(page, /isProductionEnvironment\(environment\) \? \{ color: 'var\(--qh-warning\)', fontWeight: 600 \} : \{\}/, 'nsEnvTone 必须：生产=琥珀+600、非生产保持行内默认（不猜色）');
    assert.match(page, /const nsEnvTone = useCallback/, 'nsEnvTone 必须是单一实现（palette 三处行 + xns 组头共用，不内联复制四份）');
    // 应用点：xns 组头 ns 名 + palette 匹配行 ns 段
    // 2026-12-02 收编引擎：xns 组头由自绘 button 改到引擎列 render 的 xns-head 行，
    // ns 段仍走 nsEnvTone（行模型字段名从 nsGroup 变 row）。
    assert.match(page, /<span style=\{nsEnvTone\(row\.namespaceId\)\}>\{row\.namespaceId\}<\/span>/, 'xns 组头 ns 名没套环境语义色');
    assert.match(page, /<span style=\{nsEnvTone\(row\.namespaceId\)\}><SoftBreakText text=\{row\.namespaceId\} \/><\/span>/, 'palette 匹配行 ns 段没套环境语义色');
    // 条数走机器读数档（tabular-nums，与主列表 md5 chip 同语言）；行高密度不动（纯字重/字族/颜色）
    assert.match(page, /fontVariantNumeric: 'tabular-nums' \}\}>\{row\.configCount\} 条/, 'xns/palette 行条数没走 tabular-nums');
    assert.doesNotMatch(page, /nsEnvTone[^\n]*lineHeight/, '分层不得改行高（行高与密度不变是任务口径）');
  });
}

// ── 分组下拉 + 主列表排序（2026-11-19） ─────────────────────────────
// 用户实报「配置中心都没有按照 group 检索的」：四层 group 检索都有，但形态上
// 没有显眼的下拉选择。这里钉住：工具栏显式下拉（直达选中，与左栏同一条
// setActiveGroup 链路）与主列表三列排序（button+aria-sort，深链 cc-sort）。
{
  const page = stripComments(readFileSync(
    new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
    'utf8',
  ));

  test('工具栏有显眼的分组下拉，选项来自分组聚合并带条数后缀', () => {
    // aria-label 必须有（读屏从 placeholder 拿不到可靠名字，McpAccess 同款判例）
    assert.match(page, /aria-label="按分组筛选配置"/, '缺 aria-label');
    assert.match(page, /showSearch/, '下拉不可输入检索');
    // 选项源必须是全量快照（namespaceGroups），不能直接吃 groups——
    // 选中分组后请求带 group 精确下推，entries 聚合会塌缩成一项，下拉就没法换组了
    assert.match(page, /groupSelectSource = \(activeNamespaceId && namespaceGroups\[activeNamespaceId\]\) \|\| groups/, '选项源没有优先吃全量快照');
    assert.match(page, /if \(!group && !kw\) \{/, '快照没有限定「全量加载才更新」');
    // 条数后缀「onshore-user-service (12)」与大小写不敏感子串检索
    assert.match(page, /label: `\$\{group\} \(\$\{count\}\)`/, '选项没有条数后缀');
    assert.match(page, /toLowerCase\(\)\.includes\(input\.trim\(\)\.toLowerCase\(\)\)/, '检索不是大小写不敏感子串匹配');
  });

  test('分组下拉选中走 setActiveGroup 同链路，选中态从 activeGroup 派生', () => {
    // 不得另立状态源：两套 selectedGroup 打架是这类「加速入口」最常见的事故
    assert.match(page, /value=\{activeGroup \?\? GROUP_ALL_VALUE\}/, '选中态不是从 activeGroup 派生');
    assert.match(
      page,
      /onChange=\{\(value\) => setActiveGroup\(value === GROUP_ALL_VALUE \? null : value\)\}/,
      '选中没有走 setActiveGroup（左栏/⌘K/URL 深链同一条链路）',
    );
    // cc-group 深链由既有 URL 写回 effect 负责——这里钉住链路仍在
    assert.match(page, /group: activeGroup \?\? undefined/, 'URL 写回不再携带分组（cc-group 深链断了）');
  });

  test('「全部分组」清空：哨兵选项映射回 setActiveGroup(null)', () => {
    assert.match(page, /const GROUP_ALL_VALUE = '全部分组';/, '没有「全部分组」哨兵');
    assert.match(page, /value: GROUP_ALL_VALUE/, '选项里没有「全部分组」');
    // 上一条已断言 onChange 的三元——这里明确 null 分支语义：清空=回全部
    assert.match(page, /setActiveGroup\(value === GROUP_ALL_VALUE \? null : value\)/, '哨兵没有映射回 null');
  });

  test('主列表四列可排序：四列都走统一排序列工厂，行渲染吃排序视图', () => {
    // 2026-12-01 收编：表头不再手写 button + SortCaret（用户令「代码只用保留一套」）。
    // 四列统一经 sortProps → consoleSortColumnProps，caret/三态/tooltip/aria-sort
    // 全由引擎产出；页面只接线 listSort 状态。
    assert.match(page, /const sortProps = \(field: ConfigCenterSortField, label: string\) => \(\{[\s\S]{0,400}?consoleSortColumnProps\(/, '排序列头没有走统一工厂');
    for (const [field, name] of [['dataId', '数据文件'], ['group', '分组'], ['format', '格式'], ['lastModified', '最近变更']] as const) {
      assert.ok(
        page.includes(`...sortProps('${field}', '${name}')`),
        `${field} 列没有接统一排序列工厂`,
      );
    }
    // 不允许回潮成手写表头（SortCaret / 自绘 button / 自家 aria-sort 接线）
    assert.doesNotMatch(page, /<SortCaret direction=/, '又出现手写 SortCaret 表头');
    assert.doesNotMatch(page, /onClick=\{\(\) => toggleListSort\(/, '又出现手写排序按钮');
    assert.doesNotMatch(page, /ariaSortOf\(listSort,/, '又出现手写 aria-sort 接线（引擎按 sortOrder 出）');
    // 排序必须真的作用于行渲染（不是只亮表头），且与抽屉上/下一条同源
    assert.match(page, /const sortedEntries = useMemo\(\(\) => applyListSort\(entries, listSort\), \[entries, listSort\]\)/, '没有排序视图 memo');
    // 2026-11-19：行渲染改吃 visibleEntries（排序视图再过分组筛选；导出 CSV 与它同一份行集）。
    // 钉住派生关系：visibleEntries 必须从 sortedEntries 派生，排序才仍然作用于行渲染与导出
    assert.match(page, /const visibleEntries = useMemo\(\(\) => sortedEntries\.filter/, '所见行集没有从排序视图派生');
    // 2026-11-20 W16：渲染入口再叠 reveal 截断（revealPlan，屏幕分页）——派生链
    // sortedEntries → visibleEntries → revealPlan，排序语义经由 visibleEntries 仍作用于渲染。
    assert.match(page, /revealListRows\(visibleEntries, groupClusters, listReveal, collapsedGroups\)/, '行渲染没有从「排序+筛选」视图派生 reveal 行集');
    assert.match(page, /sort: listSort \?\? undefined/, '排序态没有写 URL 深链（cc-sort）');
  });
}

// ── Data ID 软断行（2026-11-19 三刀刀3，对标 ES DotKey #12） ──
{
const pageSoftBreak = stripComments(readFileSync(
  new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
  'utf8',
));
const cssSoftBreak = stripComments(readFileSync(
  new URL('../src/styles/config-center.css', import.meta.url),
  'utf8',
));
const sharedSoftBreakView = stripComments(readFileSync(
  new URL('../src/components/SoftBreakText.tsx', import.meta.url),
  'utf8',
));

test('softBreakPoints 分段判据：只在 . _ - 分隔符后切段，分隔符留前段尾', () => {
  // 「-」和「.」都在分隔符**之后**断（断行时符号停在行尾）；词内不产生任何断点
  assert.deepEqual(softBreakPoints('onshore-user-service'), ['onshore-', 'user-', 'service']);
  assert.deepEqual(softBreakPoints('a.b'), ['a.', 'b']);
  assert.deepEqual(softBreakPoints('app_env.prod'), ['app_', 'env.', 'prod']);
});

test('softBreakPoints 边界：空串与无分隔符原样，join 恒等于原串（wbr 不吞字符）', () => {
  assert.deepEqual(softBreakPoints(''), [''], '空串给单空段即可——渲染出一个无害 <wbr>，不必特判');
  assert.deepEqual(softBreakPoints('datasync'), ['datasync'], '无分隔符原样单元素——绝不词中造断点');
  for (const text of ['onshore-bond-quote-parse-service-refresh.properties', 'x.y-z_w', 'plain', '']) {
    assert.equal(softBreakPoints(text).join(''), text, `「${text}」join 后必须还原——复制/检索仍走原始串`);
  }
});

test('dataId 列接线：渲染走 softBreakPoints 插 <wbr>，CSS 不再用 anywhere/nowrap 撕词', () => {
  // 页面：dataId 单元格必须分段渲染并插 <wbr>（<wbr> 是 ES 验证过的路——
  // CSS line-break 各浏览器差异大，靠它兜不住）
  assert.match(pageSoftBreak, /config-center-row-dataid" title=\{row\.entry\.dataId\}/);
  assert.match(pageSoftBreak, /config-center-row-dataid" title=\{row\.entry\.dataId\}[\s\S]{0,120}<SoftBreakText text=\{row\.entry\.dataId\} \/>/, 'dataId 渲染没走 SoftBreakText 软断行');
  assert.match(sharedSoftBreakView, /softBreakPoints\(text\)/, 'SoftBreakText 没有复用 softBreakPoints 分词器');
  assert.match(sharedSoftBreakView, /<wbr \/>/, '分段后没插 <wbr>——断点没落地');
  // CSS：该列规则不许再出现 anywhere（词中撕裂来源）与 nowrap（软断行的前提是允许折行）
  const rule = /\.config-center-row-dataid\s*\{[^}]*\}/.exec(cssSoftBreak)?.[0] ?? '';
  assert.ok(rule, '找不到 .config-center-row-dataid 规则');
  assert.doesNotMatch(rule, /anywhere/, 'dataId 列还在用 anywhere——会把 onshore-user 撕成 onsho/re');
  assert.doesNotMatch(rule, /white-space:\s*nowrap/, 'dataId 列还锁着 nowrap——<wbr> 断点全部失效');
  assert.match(rule, /overflow-wrap:\s*break-word/, '缺 break-word 兜底——无分隔符超长段会横向溢出');
});
}
// ── 四刀批次（2026-11-19 斥候C #8/#9 + AI 视觉审记档） ─────────────────
{
  const page4 = stripComments(readFileSync(
    new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
    'utf8',
  ));
  const drawer4 = stripComments(readFileSync(
    new URL('../src/features/config-center/ConfigContentDrawer.tsx', import.meta.url),
    'utf8',
  ));
  const css4 = stripComments(readFileSync(
    new URL('../src/styles/config-center.css', import.meta.url),
    'utf8',
  ));

  test('刀2：抽屉检索命中行整行柔底——is-hit 由 visible 过滤后的同一布尔驱动，不重算', () => {
    // 关键字打在键上时值处无 mark 可看（对标 ES mft-hit），整行 warning-bg 柔底
    // 保证「这一行命中了」可扫读。命中判定必须复用 filter 后的 lowerNeedle，
    // 不许在渲染层再做一遍 includes。
    // 2026-11-20 W19：hitClass 从局部 const 迁入渲染上下文对象（ctx.hitClass，
    // ≤4000 全量路径与窗口化路径共用）——派生布尔仍是同一个 lowerNeedle，不重算。
    assert.match(drawer4, /hitClass: lowerNeedle \? ' is-hit' : '',/,
      '命中行类不是由 lowerNeedle 派生——可能重算了命中');
    assert.ok((drawer4.match(/\$\{ctx\.hitClass\}/g) ?? []).length >= 4,
      '四个行分支（json/comment/kv/普通）没有全部挂 is-hit');
    const rule = /\.config-center-content \.cc-line\.is-hit\s*\{[^}]*\}/.exec(css4)?.[0] ?? '';
    assert.ok(rule, 'config-center.css 缺 .cc-line.is-hit 规则');
    assert.match(rule, /background:\s*var\(--qh-warning-bg\)/, '命中行柔底必须走 warning-bg 令牌');
  });

  test('刀1：抽屉 mark 与资源中心 mark 同语言——token 对 --qh-mark-bg/--qh-mark-text', () => {
    // 此前抽屉 mark 吃 UA 默认黄底（本页 CSS 从未重置过 mark），资源中心 mark 是
    // 品牌色+透明底——两处各说各话。统一后两处必须同吃 mark 专用 token 对。
    const rule = /\.config-center-content mark\s*\{[^}]*\}/.exec(css4)?.[0] ?? '';
    assert.ok(rule, '缺 .config-center-content mark 重置规则——mark 会落回浏览器默认黄底');
    assert.match(rule, /background:\s*var\(--qh-mark-bg\)/, 'mark 底没走 --qh-mark-bg');
    assert.match(rule, /color:\s*var\(--qh-mark-text\)/, 'mark 字没走 --qh-mark-text');
    assert.doesNotMatch(rule, /background:\s*transparent/, '不许退回透明底——它会随行底/斑马漂移');
  });

  test('刀3：行轨道三显式轨不许退回 auto / space-between（列头定轨对齐判例）', () => {
    // CDP 实测（flat-preview mock）1440/1024/rail收起三态行容器右缘与列表右缘间距
    // 全为 0、对比钮贴右缘——「右侧 ~400px 空白」是短 dataId 在 1fr 轨道内的自然
    // 留白（目录语言），不是容器未撑满。把轨道改 auto/space-between 会让列头四轨
    // 与行错位（2026-11-19 定轨判例），此测试就是那条判例的机械化。
    // 2026-11-21 K12 随迁：定轨值经 --cc-col-w-2/3 变量化（列宽拖拽），字面量断言
    // 改锁「变量形态 + 回退默认值」——回退必须保留：⌘K 面板的行 portal 在 body 下
    // 吃不到主列表 inline 变量，缺回退整条 grid 声明失效（轨道塌成单列堆叠）。
    // 2026-12-01 收编引擎：行不再是自绘 grid，列对齐由引擎的 th/td 宽度负责——
    // 这条判例的对象换成「列宽来自引擎 + 五列都声明了宽度」。
    assert.match(page4, /defaultWidthOf=\{\(key\) => CC_COL_DEFAULT_WIDTHS_V2\[key\]/, '列宽没交给引擎偏好表');
    assert.match(page4, /width: CC_COL_DEFAULT_WIDTHS_V2\.group/, '分组列没声明宽度（列对齐落到自适应会漂移）');
  });

test('刀4：public 徽标两分支=publicGroup 布尔两态，列表与抽屉渲染必须逐字同款', () => {
  // AI 视觉审记把「非 public」的墨绿徽标与「public」的灰徽标记成两形态并存。
  // 核实结论：同一 publicGroup 布尔的正反两态（语义不同不许硬合并），且列表行与
  // 原文抽屉两处渲染完全一致——本测试钉住「两处同款」，谁单独改一处就红。
  const SAME = /publicGroup \? <SemanticTag tone="neutral">public<\/SemanticTag> : <SemanticTag tone="info">非 public<\/SemanticTag>/;
  assert.match(page4, SAME, '列表行的 public 徽标渲染被单独改动（与抽屉不再同语言）');
  assert.match(drawer4, SAME, '原文抽屉的 public 徽标渲染被单独改动（与抽屉不再同语言）');
});
}

// ── 分组列软断行（2026-11-19 用户热修，截图红框「连对齐都没做到」） ──
{
const pageGroupBreak = stripComments(readFileSync(
  new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
  'utf8',
));
const cssGroupBreak = stripComments(readFileSync(
  new URL('../src/styles/config-center.css', import.meta.url),
  'utf8',
));
const sharedSoftBreakView = stripComments(readFileSync(
  new URL('../src/components/SoftBreakText.tsx', import.meta.url),
  'utf8',
));

test('分组名/命名空间与 dataId 同一软断行语言——主列表/xns/⌘K 全接线，CSS 禁 anywhere', () => {
  // 用户实报：uat 406 文件/227 组，长组名（ta-hermes-data-coordinator-svc 等 20-30
  // 字符）在 160px 分组轨内被任意字符点撕裂折行、行高参差。dataId 列早有软断行
  // （softBreak <wbr> + break-word），唯独分组列裸奔——本条把同一语言钉到全部渲染点。
  // 2026-12-01 收编引擎：配置行的分组单元格读 row.entry.group（行模型），
  // 组头行读 row.group——两处都用 SoftBreakText，这里钉配置行那一处。
  assert.match(pageGroupBreak, /config-center-row-group" title=\{row\.entry\.group\}><SoftBreakText text=\{row\.entry\.group\}/, '主列表分组列没走软断行');
  assert.match(pageGroupBreak, /<SoftBreakText text=\{row\.group\} \/>/, 'xns/⌘K 的分组名没走软断行');
  assert.match(pageGroupBreak, /<SoftBreakText text=\{item\.namespaceId\} \/>/, '⌘K 最近使用的命名空间没走软断行');
  // helper 必须复用同一分词器（softBreakPoints），不得另写断点规则——helper 本体在共享模块
  assert.match(sharedSoftBreakView, /softBreakPoints\(text\)/, 'SoftBreakText 没有复用 softBreakPoints 分词器');
  const rule = /\.config-center-row-group\s*\{[^}]*\}/.exec(cssGroupBreak)?.[0] ?? '';
  assert.ok(rule, '找不到 .config-center-row-group 规则');
  assert.match(rule, /overflow-wrap:\s*break-word/, '分组列缺 break-word 兜底——无分隔符超长组名会横向溢出');
  assert.doesNotMatch(rule, /anywhere/, '分组列禁 anywhere——词中撕裂来源（与 dataId 列同判例）');
});

test('R113 读数带第四格与数字带对位（用户令「全链路对齐」,几何审计实证）', () => {
  // 「全部/登记」是词语不是数字，字号刻意小一档；但不给行高时它悬在数字带顶部，
  // 值基线比三个 40px 数字高 25px、标签跟着漂（audit:alignment 实测超差即此）。
  // 行高借用 hero 档（line-height:1 的 40px）后：四格值底/中心/标签底三点全等。
  // 2026-12-02：词语型读数（「全部/登记」）由共享原语的 is-textual 档承担，
  // 不再在配置中心私有一份 .config-center-readout-scope 例外规则。
  const polish = readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8');
  const rule = polish.match(/\.infra-readout-cell\.is-textual \.infra-readout-value \{[^}]*\}/)?.[0];
  assert.ok(rule, '找不到共享原语的词语型读数规则（is-textual）');
  assert.match(rule, /font-size:\s*var\(--infra-font-size-/, '词语型读数应降一档字阶（不得硬编码像素）');
});
}

test('W8：xns 面板组行「对比」直达——预填左 ns + 走整组对比既有链（2026-11-20）', () => {
  // xns 面板本来就是「同一 group 撒在几个命名空间」的视图，行尾补对比钮把
  // 「这组在隔壁环境长什么样」从「退出 xns → 切 ns → 右键」缩成一步。读源码
  // 剥注释（本仓守卫纪律：防「注释满足断言」的假绿）。
  const pageW8 = stripComments(readFileSync(
    new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
    'utf8',
  ).replace(/\r\n/g, '\n'));
  // 2026-12-02 收编引擎：xns 组行从自绘 row-wrap 迁到 ConsoleTableSurface 的
  // 「对比」列（xns-row 行渲染段）。锚点改为该列的 render 段——意图不变：
  // 预填左 ns、走 setGroupDiffGroup/setGroupDiffOpen 既有链、不改浏览位置。
  const xnsAt = pageW8.indexOf("key: 'diff',");
  assert.ok(xnsAt > 0, '找不到 xns 面板「对比」列渲染段');
  const xnsSlice = pageW8.slice(xnsAt - 400, xnsAt + 1600);
  assert.match(xnsSlice, /className="config-center-row-diff"/, 'xns 组行缺「对比」小钮');
  // namespaces<2 时给不可对比的占位（没有可对比的对端，渲染即死钮——对齐左栏右键菜单/组头裁决）
  assert.match(xnsSlice, /namespaces\.length < 2/, '对比列没有按 namespaces.length 门禁渲染');
  // 左栏预填 = 该行所在 ns（GroupDiffDrawer 的 leftNamespaceId 接 activeNamespaceId，
  // 右侧相邻环境由 drawer 内 suggestRightNamespace 推断——不在此重复推断逻辑）
  assert.match(
    xnsSlice,
    /setActiveNamespaceId\(row\.row\.namespaceId\);\s*setGroupDiffGroup\(row\.row\.group\);\s*setGroupDiffOpen\(true\);/,
    '对比钮没有预填左 ns + 走 setGroupDiffGroup/setGroupDiffOpen 既有链',
  );
  // 反向：对比是弹层动作，不许顺手改浏览位置（activeGroup/xnsMode 不动）
  const diffBtnAt = xnsSlice.indexOf('整组对比 ${row.row.group}');
  assert.ok(diffBtnAt > 0, '找不到对比钮 onClick 段');
  const diffSlice = xnsSlice.slice(diffBtnAt, diffBtnAt + 420);
  assert.doesNotMatch(diffSlice, /setActiveGroup\(/, '对比直达不该改 activeGroup（浏览位置被弹层动作改写）');
  assert.doesNotMatch(diffSlice, /setXnsMode\(/, '对比直达不该退出 xns 模式');
});

// ── W-CFG-FE 批次（2026-11-20：A1 筛选名看不全 / A2 左栏平铺 / A3 ⌘K 固定宽 /
//    C8 diff 候选单页缺位）——斥候 A 审计四处锚点的接线锁 ──────────────────
{
const pageCfgFe = stripComments(readFileSync(
  new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
  'utf8',
).replace(/\r\n/g, '\n'));

test('A1：分组下拉选中值被截断——外层 Tooltip 给完整名（R55 范式，未选中空串不弹）', () => {
  // 锚在分组 Select 段（aria-label 定位），别处 Tooltip 不算数
  const at = pageCfgFe.indexOf('aria-label="按分组筛选配置"');
  assert.ok(at > 0, '找不到分组筛选 Select');
  const slice = pageCfgFe.slice(at - 200, at + 1400);
  assert.match(slice, /<Tooltip title=\{selectedGroupFullLabel\}>/, '分组 Select 没有外层 Tooltip 包裹');
  // 完整名含条数后缀（与选中值同形：`group (count)`），未选中（全部分组）给空串
  assert.match(
    pageCfgFe,
    /const selectedGroupFullLabel = activeGroup\s*\?\s*`\$\{activeGroup\}\$\{selectedGroupCount !== undefined \? ` \(\$\{selectedGroupCount\}\)` : ''\}`\s*: '';/,
    'Tooltip 完整名没有从 activeGroup + 条数派生（或未选中没有空串分支——空 title 才不弹）',
  );
});

test('A2：左栏分组分批渲染——首批 30（复用 XNS_REVEAL_STEP）+ 显示更多 + 视图变化重置', () => {
  // 渲染集必须经 railReveal 截断（数据判定仍吃全量 railGroups）
  assert.match(pageCfgFe, /railGroups\.slice\(0, railReveal\)\.map/, '左栏分组仍在全量平铺（生产 239 组铺满左栏）');
  // 步长复用 XNS_REVEAL_STEP（同值同语义，两处各写 30 会漂移）
  assert.match(pageCfgFe, /setRailReveal\(\(current\) => current \+ XNS_REVEAL_STEP\)/, '「显示更多」没有复用 XNS_REVEAL_STEP 步长');
  assert.match(pageCfgFe, /显示更多分组（还有 \$\{railGroups\.length - railReveal\} 个）/, '缺「显示更多分组」出口（余量必须如实计数）');
  // 视图定义参数任一变化回初始量（换一屏数据还停在旧展开量=「筛了没反应」观感）
  assert.match(
    pageCfgFe,
    /setRailReveal\(XNS_REVEAL_STEP\);\s*\}, \[activeNamespaceId, groupFilter, railPrefix\]\);/,
    'railReveal 重置 effect 缺失（或依赖没覆盖 ns/筛选词/前缀族）',
  );
});

test('A3：⌘K Modal 宽度随视口收缩——不许固定 520px 溢出窄 iframe', () => {
  assert.match(pageCfgFe, /width="min\(520px, 100vw\)"/, '⌘K Modal 仍是固定宽度——<520px 视口横向被裁');
});

test('C8：diff 手动配对候选——首页拿 total、余页并行（超 200 条不再缺下半段）', () => {
  // 锚在 diff 候选 effect 段（fetchCandidatePage 是本段专属名）
  const at = pageCfgFe.indexOf('const fetchCandidatePage = (pageNum: number)');
  assert.ok(at > 0, '找不到 diff 候选取数段');
  const slice = pageCfgFe.slice(at - 300, at + 1500);
  assert.match(slice, /Math\.ceil\(first\.total \/ 200\)/, '没有按首页 total 算余页数（单页取数的病根）');
  assert.match(slice, /Promise\.all\(rest\)/, '余页没有并行发（串行递归全压在用户等待上——loadEntries 已裁决过）');
  assert.match(slice, /setDiffCandidates\(all\.map\(\(entry\) => entry\.dataId\)\)/, '候选装配被改动');
  // 防御：页数上限仍在（防后端 total 异常时失控）
  assert.match(slice, /MAX_DIFF_CANDIDATE_PAGES/, '页数上限守卫被删');
});
}

// ── K12 主列表列宽拖拽（2026-11-21，用户令「列表无法拉伸布局调整」主列表收尾） ──
// 范式照 McpAccessPage 审计表九列（mcp-audit-col-handle）：轨 2/3/4 右缘三柄，
// 拖拽 ±1px、键盘 ←/→ ±8 / Shift ±24、Home/双击复位默认、逐列钳制 96–480，
// 整组持久化 infra.config.colWidths.v1（损坏/缺列回落默认整组）。
{
  const pageK12 = stripComments(readFileSync(
    new URL('../src/pages/ConfigCenterPage.tsx', import.meta.url),
    'utf8',
  ).replace(/\r\n/g, '\n'));
  const cssK12 = stripComments(readFileSync(
    new URL('../src/styles/config-center.css', import.meta.url),
    'utf8',
  ).replace(/\r\n/g, '\n'));

  test('K12（收编后）：主列表列宽由统一引擎托管，页面不再持有第二套实现', () => {
    // 2026-12-01 用户令「代码只用保留一套」：自绘列宽（ccColWidths/ccBudget/
    // --cc-col-w-*/cc-col-handle）全部删除，改由 ConsoleTableSurface 提供
    //（手柄、右侧让位、键盘 ←/→ 8/24、Home 复位与连接/资源/接入链路同源）。
    assert.match(pageK12, /<ConsoleTableSurface<ConfigCenterListRow>/, '主列表没有走统一表格引擎');
    assert.match(pageK12, /storageKey="infra\.configCenter\.listColWidths\.v2"/, '列宽记忆键没有交给引擎');
    assert.match(pageK12, /defaultWidthOf=\{\(key\) => CC_COL_DEFAULT_WIDTHS_V2\[key\]/, '默认宽表没有接给引擎');
    for (const legacy of ['ccColWidths', 'ccColHandle', 'ccRenderedWidths', 'ccTracksBudget', 'clampCcColWidth']) {
      assert.ok(!pageK12.includes(legacy), `页面仍残留自绘列宽实现：${legacy}（必须只保留引擎一套）`);
    }
    // 默认宽表：五列都必须在引擎偏好表里有显式默认（缺一列就会退化成自适应、列头漂移）
    assert.match(pageK12, /const CC_COL_DEFAULT_WIDTHS_V2: Record<string, number> = \{/, '默认宽表被删');
    for (const col of ['dataId', 'group', 'format', 'lastModified', 'diff']) {
      assert.ok(pageK12.includes(col + ':'), `默认宽表缺 ${col} 列`);
    }
  });

  test('K12（收编后）：手柄 ARIA/键盘/复位在单源组件里（宿主零手写）', () => {
    const handle = stripComments(readFileSync(
      new URL('../src/components/ColumnResizeHandle.tsx', import.meta.url),
      'utf8',
    ));
    assert.match(handle, /role="separator"/, '手柄缺 separator 角色');
    assert.match(handle, /aria-valuemin=\{min\}/, '手柄缺值域下界');
    assert.match(handle, /aria-valuemax=\{max\}/, '手柄缺值域上界');
    assert.match(handle, /aria-valuenow=\{width\}/, '手柄缺当前值播报');
    const surface = stripComments(readFileSync(
      new URL('../src/components/table/ConsoleTable.tsx', import.meta.url),
      'utf8',
    ));
    assert.match(surface, /event\.shiftKey \? 24 : 8/, '引擎键盘调宽步长不是 8/24');
    assert.match(surface, /yieldedPanelWidths\(/, '引擎键盘调宽没接右侧让位');
    assert.match(surface, /beginHeaderDragResize\(/, '引擎整格拖拽没接统一机制');
    assert.match(surface, /onHeaderMouseDown/, '引擎表头拖拽入口缺失');
    assert.match(surface, /onReset/, '引擎双击复位缺失');
  });

  test('K12（收编后）：列宽记忆键是引擎偏好表（v1 自绘键已废弃）', () => {
    assert.match(pageK12, /storageKey="infra\.configCenter\.listColWidths\.v2"/, '缺引擎记忆键');
    assert.ok(!pageK12.includes("'infra.config.colWidths.v1'"), '自绘 v1 键仍在（两套记忆并存）');
    assert.match(pageK12, /widthKeyOf=\{\(key\) => `config\|list\|\$\{key\}`\}/, '列宽键前缀缺失');
  });


  test('K12：手柄反馈件与 rail 共享选择器组 + ≤1024 随列头整体隐藏', () => {
    // 反馈件（焦点环/中线/hover）与 .cc-rail-handle 分组共享——样式预算零摊销
    // （mcp-tools.css inspector/audit 两柄同款判例）；focus-visible 是键盘可达硬条件。
    assert.match(cssK12, /\.cc-rail-handle:focus-visible,\s*\.cc-col-handle:focus-visible/, '焦点环没有共享声明');
    assert.match(cssK12, /\.cc-rail-handle::before,\s*\.cc-col-handle::before/, '中线没有共享声明');
    assert.match(cssK12, /\.cc-col-handle\{position:\s*absolute;\s*top:\s*0;\s*right:\s*-7px;\s*bottom:\s*0;\s*width:\s*14px;\s*cursor:\s*col-resize;\s*z-index:\s*1\}/,
      '手柄几何行被改动（mcp-audit-col-handle 同款 14px 热区，绝对定位不占列宽）');
    // ≤1024 藏柄沿 mcp-inspector-handle 判例——本页列头在窄档因分组列隐藏、四轨不再
    // 对应行结构而整行 display:none，手柄在列头内随之消失，无需单写藏柄规则。
    // 2026-11-27：取媒体块不能用非贪婪正则（块内新增规则会让首个 `\n}` 提前截断），
    // 改为从 @media 起点按花括号配平取整块。
    const at = cssK12.indexOf('@media (max-width: 1024px)');
    assert.ok(at >= 0, '找不到 ≤1024 媒体块');
    let depth = 0;
    let end = -1;
    for (let i = cssK12.indexOf('{', at); i < cssK12.length; i += 1) {
      if (cssK12[i] === '{') depth += 1;
      else if (cssK12[i] === '}') {
        depth -= 1;
        if (depth === 0) { end = i; break; }
      }
    }
    assert.ok(end > at, '≤1024 媒体块花括号不配平');
    const narrow = cssK12.slice(at, end + 1);
    assert.match(narrow, /\[data-console-table="config\|list"\] \.ant-table-thead \{\s*display:\s*none/, '≤1024 引擎列头没有整行隐藏（手柄藏匿的前提）');
  });
}
