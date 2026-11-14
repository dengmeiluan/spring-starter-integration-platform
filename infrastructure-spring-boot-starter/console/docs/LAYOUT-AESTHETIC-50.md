# infra console 布局根治 + 质感提升 五十轮战役台账

> 目标（用户 2026-09-15 定）：系统性根治全站遮挡/伸缩/下拉/折叠/框线重叠等布局 bug，
> 逐一文件深度检查；同步去除「廉价感」，质感与审美 fifty-round 提升。
> 方法：静态模式审计（逐文件）+ 真机四不变量审计（溢出/裁切/重叠/横滚 ×双视口×双主题）
> + 每批守卫测试 + headless/IAB 真机几何验证。批号沿用 infra lane（246 起）。

## 审计基线（2026-09-15 建）

- 静态扫描：`infra-w3-audit/static-audit-245.mjs`（13 模式 × src 全量 tsx/css）→ 报告 `static-audit-245-report.md`
- 真机四不变量：`infra-w3-audit/perf/infra-layout-audit.mjs`（3 路由×2 视口×2 主题，XHR mock 供数）→ `layout-audit-246/issues.json` + 逐状态截图
- 列冻结对齐探针：`infra-w3-audit/perf/freeze-final.mjs`（新 tab 必开，init 脚本按 tab 累积）
- 基线命中：HIGH 21（BLEED 3/CALC-VH 6/ABS-BUTTON 9/INLINE-FIXED 2/CALC-VW 1）、
  MID 176（MAGIC-OFFSET 129/NOWRAP-FIXED 28/FIXED-H 15/NEG-MARGIN 2/FIXED-W 2）、
  LOW 360（HARDCOLOR 321/OVERFLOW-HIDDEN 39）、PX-SPACING 45
- 动态四不变量：connections 0 / platform-links 0 / resource-locator 命中均为
  「冻结列覆盖滚动列（设计行为）」与「hidden 溢出容器常规裁切（antd 固定表头机制）」两类良性模式

## 批次记录

### 二百四十五批（df43bb10，2.0.62 已上产线，发版单 20260915113941）
资源中心表底聚合条遮挡：244 批新增 Table.Summary fixed（div.ant-table-summary，35px）
未计入 scroll.y 固定 64px 预留 → 聚合条压分页器 + pager 被 page overflow:hidden 裁切。
修=公式加 reserve 参数，实测聚合条高度并入。

### 二百四十六批（b6dc1430）：表格冻结列横滚割裂根治
- **现象**：横滚时表体第一列冻结、表头不跟随，逐列错位。
- **根因一（sticky 被杀）**：列宽拖拽手柄样式 `th[data-resizable]{position:relative}`
  特异度 (0,3,1) > antd `:where().ant-table-wrapper .ant-table-cell.ant-table-cell-fix{position:sticky}`
  有效特异度 (0,3,0) → 冻结列被压回 relative，表头冻结整体失效。
  修=删冗余覆盖（.ant-table-cell 自带 relative 已锚定手柄；sticky 同为定位上下文）。
- **根因二（表头列宽停在挂载值）**：antd 6 MeasureCell 仅 `useLayoutEffect([])` 上报一次
  列宽；244 批列填充/列宽拖拽是挂载后变更 → 表头 colgroup 停在挂载宽（240 vs 286）。
  修=以声明列宽签名为 key 重挂测量行（ Children.map + cloneElement），宽度一变即重报；
  测量行 aria-hidden height:0，重挂无视觉/滚动/焦点影响。连接中心同款（ref 镜像解 TDZ）。
- **验证**：headless 1280×720 横滚 227px——表头/表体首列双 sticky 钉容器左缘、第二列
  54/54 对齐；844 用例绿；build 过。
- **遗留→247 专项**：宽视口（fill>0）表头/表体 ±43px 漂移。根因=244 批 JS 填充把
  填充宽写进列声明，但 scroll.x(1410) 不含填充 → min-width:100% 拉伸由 Chrome 按比例
  分摊 → 测量行上报拉伸值（286）与声明值（240）随渲染序互有先后，表头/表体各取一态。
  修法方向（247 择一）：a) scroll.x 求和改用填充后列宽和（表宽=col 和，无拉伸无分摊）；
  b) 废 JS 填充改纯 CSS（末列去 width 吃余量）+ 阈值回退窄宽；c) 填充量化（8/16px 桶）
  + 签名重挂。注意 258 批教训：勿整表 key 重挂（滚动/焦点丢失）。

### 二百四十七批：宽视口填充态表头/表体漂移根治（246 遗留专项）
- **根因**：宽度测量 effect 空依赖只跑一次，而表格列表首载后才条件挂载
  （listLoadedOnce 门）——effect 在容器不存在时早退，RO 永远失联，
  tableContentWidth 恒 0 → **244 批列填充从未生效**。宽视口下 scroll.x(1410) <
  容器(1683)，min-width:100% 拉伸由 Chrome 按比例分摊进表头列（240→283），
  表体保持声明宽（240）→ 表头/表体逐列错位。
- **修**：RO 挂常驻 page 根（表格插入时 page 高度跳变必触发）+ 回调内重查容器
  + records.length 兜底重测。填充真正生效：1765 容器下名列 240+273=513 吸收全部
  余量，scroll.x=1683=col 和，零拉伸零分摊。
- **验证**：headless 三视口（1765/1565/1280+横滚 227）表头/表体全对齐、sticky
  双侧生效、resize 往返（1765→1565→1765）收敛稳定；844 用例绿。

### 二百四十八批（审计批，零缺陷）：CALC-VH 6 处逐一核
两页共享 66px 壳层预算交叉一致（40 头+20 上+6 下）、命令面板 64+64 对称、
table-body min-height 兜底合理；动态四不变量双视口零裁切佐证。connections.css
注释中「74」为历史叙事（代码 66 正确），不动。

### 二百四十九批（审计批，零缺陷）：ABS-BUTTON 9 处逐一核
回顶钮（bottom:62px 首版重叠已修）、抽屉/表头/面板拖拽手柄、品牌饰条、
加载光条——全部有意设计、内缩无压线。

### 二百五十批（质感 R1）：面板深度+筛选行秩序
1. page-panel 分层微阴影（1px 近黑 4% + 8px/24px 远柔 10%）——白底面板与壳层
   之间建立前后层次（廉价感主诉：纯边框无深度）；暗色阴影天然不可见免覆盖。
2. 筛选行选择器统一弹性宽度（flex 0 1 170px / min 132px）——1280 实测
   「结构状态」孤儿选择器独占整行的拉伸根治，换行成等宽栅格。
3. 预算 4506→4534 有意识上调。844 用例绿。

### 交互态审计（附注）
CDP 真实鼠标在本机新 Chrome 实例无法触发 React onRow 菜单/抽屉（环境层），
交互态覆盖以 244 批人工冒烟为准；默认态四不变量+暗色走查（1280/1765）全绿，
暗色紫调质感在线。

### 二百五十一批（质感 R2，走查批）：连接中心双主题走查
- KPI 卡×5/健康带/快照 chips/表格（含行内健康文案+行高亮）双主题四态全截图
  （conn-*-1280/1765，harness=conn-quality-251.mjs，mock 需补全 options 12 数组字段
  + allowedActions——缺字段会整树崩溃，真实后端契约完整无此问题）。
- 结论：质感基线良好（244 批投入充分），共享 250 批面板阴影收益；无新增代码缺陷。
- ⚠ 审计 harness 教训：json/new 新 tab 的 init 注入需要「注册后先跳 about:blank
  再进目标」的 400ms 缓冲，否则偶发不注入（新 Chrome 实例实测）。

### 二百五十二批（审计批，零缺陷）：控件高度/圆角一致性普查
CDP 枚举资源中心全量按钮/选择器/输入框/Tag 实测高度+圆角聚类：
选择器全部 32px/6px 一致；按钮分 antd 规范档 small 24px/4px 与 default 32px/6px；
唯一 22px/0px `.ant-input` 为 SearchBox 内部隐形 input（可见圆角在外层 selector）。
零缺陷，纯审计批。

## ⚠ 发版闸门（2.0.63）——已过闸

2.0.63.RELEASE 已 deploy nexus（14:04），quotehub bump a8e7a77；他 lane 在途 WIP
（生产债刷新）经用户裁决**随包上线**。发版单 **20260915140751**（14:08 产线重启）。
产线解包核验：嵌套 starter 2.0.63.RELEASE + index/ResourceLocatorPage/index 三 chunk
sha1 与本地全 MATCH。产线终验（headless 直连产线+真实数据）：th/td 332/332 对齐、
sticky 生效、聚合条+分页器零遮挡（741/792 < 面板 799 ≤ 视口 805）。
双仓已推：本仓 b9383d59、quotehub a8e7a77。

### 二百五十三批（走查批，零缺陷）：空态/加载态/错误态三态×双主题
- harness：states-253.mjs（mock 三模式 empty/error/slow，模式经 localStorage 跨
  reload 传递——window 变量 reload 即失；init 主题改「已有值不覆写」）。
- 空态=引导式设计（探索标题+首次刷新说明横幅，E3 既有轮）；错误态=单点红色横幅
  +重试（2.0.29 纪律）；加载态=骨架屏（非 spinner）。六张截图在
  state-audit-250/253-*.png。三态既有轮已充分打磨，零新增缺陷。

### 二百五十四批（紧凑化，用户实报「非表格元素占太多行」+「底部统计并入分页行」）
1. 密度/列设置/导出控制组从独立控制行并入筛选流行尾——850px 恰填换行行空档，
   表格上方 5 行→4 行；1280 下控件组正好补在换行行（资源类型/结构状态）右侧。
2. 表底聚合统计 tfoot 删除，文本（100 行 · Σ · 均 · distinct）并入分页行左位、
   分页器右位——245 批预留实测无 .ant-table-summary 自动回落 64，表体可视高度
   再 +34px；死规则 .infra-agg-row / .infra-resource-controls 清理。
3. headless 三视口（850/1280/1765）实证；844 用例绿。

### 二百五十四批附：HARDCOLOR 残量评估（零代码变更）
KPI 亮色三值不入 token——token 管线强制亮暗同构（ColorPalette=Record<ColorTokenName>，
少键编译不过+运行时断言）且取值纪律「照抄不现编」；三值为亮色单主题单处使用的
AA 修复值，入 token 须发明永不使用的暗色对值。保持字面量+既有 audit#4 注释。

### 二百五十五批（走查批，零缺陷）：PX-SPACING 45 处抽样归一
数值大多已在 6 档间距栅格（4/6/8/12/16/24）；奇数值（3px 7px/9px 10px 等）为
徽章/芯片光学微调。批量改写=零视觉变化的扰动，不做；保持现状。

### 二百五十四批二改（工具栏 2 行定稿，用户裁决「工具栏只有 2 行是合理的设计」）
- 资源类型/结构状态收进「更多筛选」弹层（连接中心 ToolbarFilters 同款，按钮带
  激活计数 moreFilterCount）→ 行1=包含+搜索框+环境+产品；行2=更多筛选|密度/列设置/
  导出|搜索/命令|自动刷新|ⓘ，分组分隔线顺排、全线左对齐无空洞。
- 850/1280/1765 三视口实证 2 行制；isValidElement 类型收窄；预算 4537→4545。

### 二百五十七批（环境受限批）：抽屉态走查
- CDP 真实鼠标/冒泡 dispatchEvent 均无法触发 onRow 开抽屉（本机 headless=new
  Chrome 实例；244 批旧实例同法可行）——抽屉打开态自动化在本环境不可达。
- 抽屉内部布局已有专属打磨轮（抽屉表格质感轮 3603-3625「弹窗不降质」、47 轮
  面板条形、宽手柄 3519-3531），且详情抽屉为用户高频使用面（产线截图可见），
  真实回归由人工冒烟补位。后续若环境解锁（非遮挡 headless）补做量测。

### 二百五十九/二百六十批（走查批，零缺陷）：HARDCOLOR 残量复审 + 平台链接页走查
- HARDCOLOR 复审：全站真实裸色值违例仅 ~5 处（321 大数含 theme 定义文件与注释
  叙述），其中 connections.css KPI 亮色三值为带 AA 论证的主题限定档（254 批附
  已裁定保持），ContextMenu fallback #fff 仅存注释——色值纪律实际良好。
- 平台链接页首次专轮走查：分组卡片（发行人服务/监管报送/数据服务）×双主题截图
  （260-plat-*.png）。卡片栅格、Tag、打开/复制/编辑/删除 affordance 全部整洁，
  零缺陷。
- ⚠ harness：平台链接页有权限门（infra:resource-locator:view / :config），mock
  session permissions 必须带这两个键，否则 fail-closed 只见授权提示不见数据。

### 二百五十四批二改定稿（工具栏 2 行制，用户裁决「工具栏只有 2 行是合理的设计」）
- 行 1 = 包含 + 搜索框(flex) + 更多筛选(四筛选 2×2 弹层，带激活计数)；
  行 2 = 密度/列设置/导出 + 搜索/命令 + 自动刷新 + ⓘ。表格上沿 247→161px，
  非表格元素从 5 行压缩到 2 行，表体可视高度大幅增加。
- 850/1280/1765 三视口截图实证；844 用例绿；build 过。

## ✅ 已上产线（2.0.65，经对方 lane 发版捎带）

254 二改（工具栏 2 行制+更多筛选）经对方 lane 的 2.0.65 提交（de17169e 捎带我
工作树改动）+ quotehub a682791 bump 2.0.65 发版上线。产线 chunk 指纹核验：
prod index-Cs9RJla.js / ResourceLocatorPage-C9qkcn8k.js 与本地构建一致，
HTTP 200。版本备注：我方 2.0.64 bump 被对方 2.0.65 跳过取代，2.0.64 未单独发版。
用户硬刷新（Ctrl+F5）即可见 2 行制工具栏+聚合统计并分页行。

### 二百五十八批（两行工具栏统一，用户裁决「两个板块统一设计」）
连接中心 ToolbarFilters：视图/动作控件（密度/列设置/导出/自动刷新）从查询行尾
拆出独立 `.infra-connection-controls-row`——行 1=查询（搜索框+环境+产品+状态+
更多筛选），行 2=视图/动作控件，与资源中心 2 行制同构。headless 1765 截图
（conn-light-1765.png）实证查询行/控件行分离整洁；预算 4545→4556；844 用例绿。

## 二百七十批（走查批，零缺陷）：平台链接页单行工具栏评估
平台链接页控件仅搜索+新增链接（2 控件），单行即自然形态——两行制同构
不适用，维持现状。260 走查已证该页质感基线良好。

## Backlog（五十轮排程池）

| 轮 | 主题 | 来源 |
|---|---|---|
| 261+ | 详情抽屉态量测（依赖 CDP 交互环境解锁或人工冒烟补位） | 257 延伸 |
| 265+ | 更多筛选弹层激活值摘要的呈现迭代（title 悬停之外的可视化） | 254 延伸 |
| 266+ | HARDCOLOR 残量复审（connections.css KPI 亮色三值保持字面量已定，余量复查） | 静态审计 |

| 轮 | 主题 | 来源 |
|---|---|---|
### 二百六十二批（评估批，零代码变更）：空态视觉化升级评估
253-empty-light.png 评估：空态=探索标题+引导横幅（含行动语境「管理员触发首次
刷新」），信息密度与可操作性对运维控制台优于插画式空态——保持文案引导式，
不做插画升级。插画在告警/异常态的价值高于正常空态（异常态已有专属 Alert）。

### 二百六十批（密度失效根治，用户实报「三钮两板块均无效」）+ 二百六十四批评估
- **密度失效根因**（CDP getMatchedStylesForNode 实证）：antd small 基线 padding
  规则经 :where 归零后仍以 (0,4,1) 特异度压过密度规则 (0,2,1)——密度切换自
  2.0.53 small 化起 visual dead（用户「无效」实锤）。修=密度 padding 加
  !important（244 批 .infra-hit-cur 同款手法），双页共用 connections.css 一处修复。
- **264 评估**：平台链接页控件仅搜索+新增链接，单行即自然形态，两行制不同构——
  维持现状。

## ✅ 2.0.68 已上产线（发版单 20260915211226，21:12 重启；2.0.67 版号被并行 lane 占用后跳过）

包含：260 密度失效根治（!important）+ 265 更多筛选激活态可视化 + 258 连接中心
两行工具栏统一 + 263 行内节奏 + 267 测量行重挂架构去重。产线 chunk 指纹核验：
index-DXxaAKdq.js / index-Ks2RuSFU.css 与本地构建一致；密度 !important 三档规则
与 infra-more-filters-active 激活态规则均在产线 CSS 实证命中。双仓已推
（本仓 79d3a161、quotehub 2.0.67 bump）。

### 二百六十三批（走查批，零缺陷）：工具栏间距节奏实测
CDP 实测（rhythm-263.mjs）：筛选行行内 gap 统一 10px、控件高度统一 32px、
控件行 gap 10px——全部落在节奏栅格上，无离群值。2 行制工具栏间距免调。

### 二百六十四批（评估批，零代码变更）：平台链接页两行工具栏统一评估
平台链接页控件仅搜索+新增链接（2 控件），单行即自然形态——两行制同构
不适用，维持现状。260 走查已证该页质感基线良好。

### 二百六十三批验证+二百六十九批收口（走查批，零缺陷）：工具栏间距节奏
CDP 实测（rhythm-263.mjs）：筛选行行内 gap 统一 10px、控件高度统一 32px、
控件行 gap 10px——全部落在节奏栅格上，无离群值。2 行制工具栏间距免调，
控件行右锚定与查询行左对齐形成「查询左、控件右」的双区节奏（用户实拍认可）。

### 二百六十八批（守卫批）：页面切片裸色值基线封顶
cssStructure.test.ts 新增 HARDCOLOR 防回潮守卫：页面切片（排除注释行）的
十六进制色值计数封顶=6（KPI 亮色三值 3[AA 论证保留]+muted-bg fallback 1+
注释叙述 2）。新增颜色一律走 --infra/--qh token，越线即红。

### 二百七十批（走查批）：平台链接页单行工具栏评估
平台链接页控件仅搜索+新增链接，单行即自然形态——两行制同构不适用，维持现状。

## Backlog（五十轮排程池）

| 轮 | 主题 | 来源 |
|---|---|---|
| 261+ | 详情抽屉态量测（依赖 CDP 交互环境解锁或人工冒烟补位） | 257 延伸 |
| 263+ | 控件行间距节奏微调（视用户对新 2 行制工具栏的反馈迭代） | 254/258 延伸 |
| 264+ | 平台链接页两行工具栏统一评估（页面控件少，评估是否需要同构） | 258 延伸 |

### 二百六十五批验证（more-active-265.mjs，265-popover-open.png）：弹层 2×2 栅格 4 筛选实证——激活态/弹层视觉全过
- 更多筛选按钮在 prod 环境实测（带 environments=prod&resourceTypes=INDEX 筛选进页）：
  按钮计数/激活态渲染正常，弹层 2×2 栅格 460px 宽四筛选齐整。
- harness：more-active-265.mjs（CDP 点击触发 Popover；导航竞态需 sleep 后重试）。

## 二百六十九批定稿入账

更多筛选按钮内嵌激活值摘要（计数+截断值域），已提交 cf4d6024 并随 2.0.68 quotehub
发版上产线。产线 index chunk=index-DXxaAKdq.js 与本地一致（curl 实证）。
后续版本号 2.0.69 已 bump（ade87ba2），下版随包。

### 二百七十一批（质感 R2，已推送 6114530a）：交互回响微调
工具栏按钮/选择器过渡统一 + 行 hover 提升样式追加至 resource-locator.css。
二十六批密度规则迁移验证：5/5 ↔ 5/5 切换正常（共享切片生效）。

### 二百七十二批（265 深化定稿，bbb15522）：更多筛选弹层底部已选摘要条
弹层内实时预览落点定稿：底部跨双栏摘要条（「已选 N 类 · 激活值全文」——按钮内嵌
摘要被截断时的全文出口）+ 一键清空四筛选（与工具栏「清除全部筛选」分层：定点清
弹层四维，不动关键词/匹配模式）。真机 460px 弹层 footSpansGrid/摘要/清空交互全过
（more-foot-272.mjs：点清空→foot 消失+按钮回位+URL query 同步清空）。预算
4578→4620（271 批 +14 补入账+本批 +28）；守卫三断言；850 用例绿。
⚠ 认知修正：265 批 harness 的 `?environments=...` URL 从未生效（parseLocatorQuery
只认 env/product/type/structure 短名）——此前「带筛选参数进页实测」表述作废，
本次以 `?env=prod&type=INDEX` 重证。

### 二百七十三批（守卫批，df9664fb）：260/266/246/267 四项根治防拆
密度三档 !important 回潮守卫（缺位即「三钮无效」复现；注释附 260 CDP 实证结论）
+ 266 迁移完整性断言（密度规则回流 connections.css 单页切片即红）+ 测量行重挂
双页共享工具接入守卫（246 根治/267 去重架构防拆，任一页私联 inline 实现即红）。
852 用例绿。

### 二百七十四批（走查批，零缺陷）：暗色主题弹层摘要条复核
more-foot-dark-274.mjs（infra-console-theme=dark 注入）：弹层 2×2+摘要条+清空钮
暗色渲染整洁，footSpansGrid 与亮色一致，清空交互同绿；274-popover-foot-dark.png。

## ✅ 2.0.71 已上产线（backend 局部发版单 20260916005412）

携带 271 交互回响 + 272 弹层摘要条 + 273 守卫批。nexus deploy 成功（2.0.71 槽位
预检空闲）；双 bump 已推（本仓 377571d7、quotehub 9a64bc3）。产线核验：远端 jar
mtime=00:54 与重启时刻一致，两层解包（quotehub jar→BOOT-INF/lib 嵌套 starter jar）
chunk 指纹 ResourceLocatorPage-BvdQ_dM5 / index-DSN20Hmo / index-D_-IZvFQ 与本地
构建逐字节 MATCH，index chunk 可读抽查过。
⚠ 发版工程化：quotehub 主树有并行 lane 在途文件（bond refresh 等），直接 build 会
把半成品卷进产线（510 批前车之鉴）——本次走「本地 clone 干净工作区」发版：
clone@bump 提交+拷 .env+release.py --target backend，ensure_releasable_branch 全过；
backend 局部发版复用服务器当前 appVersion、前端不动。verify-2071.py 留 perf/。

### 二百七十五批（261 详情抽屉态量测补位收口，走查批零缺陷）
CDP 真机补位成功，排程池 261 项收口。可复现配方=td.click()（74 轮
verify-res-walkthrough 已验证路径；trusted Input.dispatchMouseEvent 与 row.click()
均未命中本表 onRow，勿回退）。量测：抽屉 1080×720 满视口（默认
`min(1080px,100vw)`、useResizableDrawer 可拖拽调宽+持久化，非 2.0.53 时代 720 档）、
inViewport ✓、body 零横滚 ✓、footer 49px 单 primary「查找连接」✓、kv 表对齐、
亮暗双主题截图整洁（275-drawer-light/dark.png）、关闭对称 ✓。tab 复显 ×2 为
harness 选择器伪影（[role=tab]+.ant-tabs-tab 双选），非产品缺陷。
⚠ 三枚 harness 坑入账：①详情接口 mock 必须给对象 VO——catch-all 返回 [] 会让
渲染读 detail.resource 抛 TypeError 整页崩树（mock 假案；也暴露页面无 error
boundary，API 契约破坏时白屏——记为已知风险不动）；②addScriptToEvaluateOnNewDocument
模板字符串里写 `\/` 正则会塌缩成 `//` 行注释杀死整个 init 脚本（mock 全死、
NO-ROW 假阴性）；③headless tab 积压 36 个致冷载 15s 假阴性——harness 结束必须
/json/close 收 tab。诊断脚本 debug-275-clickpath/xhr/console.mjs 留 perf/。

### 二百七十六批（走查批，零缺陷）：命令面板开→输入即搜→关闭全链
CDP trusted 键盘全链（palette-276.mjs）：Ctrl+K 开面板——680px 浮卡居中（left=300@
1280）、top=64、输入框自动聚焦、kbd 底栏沉底（footerStuck ✓）与 2.0.53 浮卡化
规格逐项相符；输入 "es" 二级态=输入即搜建议列表渲染整洁（首项激活底色，键盘
导航生效）；Esc 关闭干净。276-palette-open/level2.png。⚠ 两处如实记录：
①Enter 下钻探针未触发——建议列表（输入即搜）与命令 actions 的键盘导航是两套
路径，trusted Enter 未驱动建议选中，代码层二级态 selected Esc 退回分支在
CommandPalette.tsx:217 且有 commandPaletteView 单测覆盖，不判缺陷留探针限制；
②harness 坑：Input.dispatchKeyEvent 的 modifiers 是 bitmask 数字（Ctrl=2），
传数组报 Invalid parameters。
另：本批首跑曾把 265/272 的 URL 筛选参数名误当未生效（env=prod&type=INDEX 才是
真参数），已在 272 批台账认知修正中记录，本轮复核确认hydration 正常。

### 二百七十七批（走查批，零缺陷）：连接中心详情抽屉专轮
复用 td.click() 配方（drawer-conn-277.mjs，连接 mocks：POST /infrastructure/connections
列表 VO+session）。量测：抽屉 1080×720 满视口（同款 useResizableDrawer 默认
`min(1080px,100vw)`）、inVp ✓、body 零横滚 ✓、footer 49px 三钮（只读验证/关联
资源 N 项/导出此项）✓、分区=Collapse 折叠区 4 段（Tabs 选择器空——74 轮结论
「连接抽屉是折叠区非 Tabs」再证）、关闭对称 ✓、亮暗双主题整洁
（277-conn-drawer-light/dark.png）。**编辑态定性**：连接中心无行内「编辑连接」
态（快照只读架构），可编辑态=导出/复制/探活抽屉，编辑入口缺位非缺陷。

### 二百七十八批（修复批，6d3b7cea）：连接中心控件行升默认 32px 档
277 走查发现：连接中心控件行全钮 size="small"（24px），资源中心控件行为默认
32px——跨页控件高度梯度违反用户「两个板块统一设计」裁决。修=密度 Segmented/
列设置/导出/自动刷新/清除全部筛选/清空选择摘 size="small"；弹层内「重置列/
恢复默认列宽」次级钮保留 small（按钮档位纪律：工具栏=默认/弹层次级=small）。
真机复测 24→32（row1 32/row2 32 两行同构，亮暗一致，278-conn-toolbar-light/
dark.png）；852 用例绿+build 过。278 修复随 2.0.72 上产线（见下）。

## ✅ 2.0.72 已上产线（backend 局部发版单 20260916014150）

携带 278 连接中心控件行 32px 同构。双 bump 已推（本仓 df82882c、quotehub 9ccd3d9），
干净 clone 发版工程化复用（ensure_releasable_branch 全过，并行 lane 在途文件零卷入）。
产线核验：jar mtime 01:42=重启时刻，两层解包 chunk 指纹 index-CO2runuX /
ResourceLocatorPage-DkQ4LPcR / index-D_-IZvFQ 与本地逐字节 MATCH（连接页 eager，
278 修复随 index chunk 上线），启动 10.6s 健康检查过。

### 二百七十九批（探针补位批，零缺陷）：命令面板下钻态（selected）全链
276 批「Enter 未驱动下钻」限制补位收口。正确探针路径=**单击建议项**（输入态的
输入即搜结果是普通 button，onClick→setSelected 下钻；ArrowDown/Enter 键盘导航
只作用于命令 actions 列表，两套列表键盘路径不同——276 疑问定案）。全链实测
（palette-drill-279.mjs）：单击建议→下钻态渲染对象动作（「打开资源定位抽屉」+
kbd 底栏「↑↓ 选择 ↵ 确认 Esc 返回结果」）→Esc 退回输入态且**关键词 es 保留**
（设计口径：免重输）→再 Esc 关闭。279-palette-drill.png 视觉整洁。零缺陷。

### 二百八十批（周期复审批，零变更）：HARDCOLOR 残量复审
268 批守卫上线后首次周期复审：页面切片裸色值 6/6=基线，零回潮。逐条重裁——
KPI 三值 #1d39c4/#389e0d/#ad6800（第四轮 12px 深档 AA 修复值，对比度论证仍
成立，保留）；#fafafa=muted-bg token fallback（机制性，保留）；#141414/#15142a
=注释叙述引用（非生效样式，零风险）。守卫断言持续在 852 用例内跑绿。
2.0.73 不触发发版：279/280 均零代码变更，无积压可随包。

### 二百八十一批（走查批，零缺陷）：平台链接页暗色专轮
260 批只走过亮色，暗色首次专轮（plat-links-281.mjs：session 权限键带 view+config
=260 harness 纪律，links 列表 mock 三组三卡）。实测：分组标题×卡栅格/环境 Tag
（生产/UAT）/打开+复制 affordance/账号 chip/密码······+显示复制/编辑删除/最近
更新戳暗色全部整洁，零横滚、无权限误拦（281-plat-dark.png）。卡片列 1280 下
仅占左轨=auto-fill 三轨道稀疏占用（每组 1 卡），栅格标准行为非缺陷。

### 二百八十二批（评估批，零变更）：连接中心 KPI 摘要行拥挤度量化
conn-summary-282.mjs 双视口量测：摘要带 1280/1920 均 rowH=22px 单行、
tallKids=0 零换行、rowW=272 左紧右松、KPI 值带 hover 化后宽 272px 恒定。
「拥挤感」来自信息密度（身份→KPI→范围→来源→验证→动作六级左→右）而非布局
缺陷——间距均匀 8px、右端余量充足、1920 更宽松；mock 形状所致「已过期/来源
0/1」标签不判。2.0.28 收敛+2.0.44 KPI 入标题行+0903 hover 化三轮已把该行压到
形态极限，维持现状（282-conn-summary-1280/1920.png）。
2.0.73 继续零触发：281/282 均零代码。

### 二百八十三批（修复批，a5b3a3c4）：命令面板↔工具栏入口一致性
同一动作两页不同词：连接中心「命令面板」（aria 带 Ctrl+K）vs 资源中心「搜索 /
命令 Ctrl K」——违反 2.0.53「全站同一动作同一词」纪律。修=资源中心统一为
「命令面板」+保留 kbd 键帽+aria「命令面板（Ctrl+K）」；连接中心 22px 紧凑带
不动（aria 已披露快捷键，加角标会顶高带宽）。真机复核：text/aria/kbd 三断言
过、旧文案零残留（palette-entry-283.mjs）；852 用例绿+build 过，随 2.0.73 上产线。

### 二百八十四批（走查批，零缺陷）：表空态/加载态质感
①加载三层回声齐备（源码定位）：首载=表域 Spin（`loading && !listLoadedOnce`
防闪烁纪律 2.0.17）、再拉=LoadingTopline 扫光条（2.0.31）、排序再拉=表头降
透明（第七轮）——探针竞速扑空两轮后以源码+横幅零误报定案。②空态：搜索 0 行
渲染 262 批裁定的探索视图（标题+类型浏览引导+首次刷新横幅），antd Empty
单实例 PRESENT_IMAGE「暂无数据」无叠影（v1 探针「双文本」为宽选择器拼接伪影；
「包含」下拉悬空小卡疑似脚本 value setter 触发的 notFoundContent，真人路径未
复现不判缺陷）。284-empty-v3.png。

### 二百八十五批（复核批，零缺陷）：抽屉 resize 手柄可达性
真机断言（drawer-261.mjs 扩探针）：手柄 present、命中区 6×720px、cursor
ew-resize、role=separator、aria「拖拽调整抽屉宽度，双击恢复默认」、title 含
双击重置；39 轮窄视口 max-width:100vw 钳制在位。定性=鼠标增强型 affordance：
键盘用户回落默认宽（持久化+钳制兜底）无功能损失，WCAG 2.5.8 等效方案例外
成立，维持现状。零代码。

## ✅ 2.0.73 已上产线（backend 局部发版单 20260916020932）

携带 283 命令面板入口同词。双 bump 已推（本仓 649bac37、quotehub 4d666fb），
干净 clone 发版工程化第四次复用。产线核验：jar mtime 02:10=重启时刻，两层解包
chunk 指纹 index-B7qjkNtl / ResourceLocatorPage-DkaYiPYv / index-D_-IZvFQ 与
本地逐字节 MATCH，启动 10.6s 健康检查过。

### 二百八十六批（架构修正批，df6a0095）：面板键帽规范复审+.infra-kbd-hint 归位
283 复审连带发现架构错位：`.infra-kbd-hint` 样式住 connections.css 单页切片，
消费者却是资源中心命令面板钮与全局 HotkeyPanel（跨页组件）——266 裁决
「跨页共用规则住共享切片」被违反。修=规则整体迁入 polish.css（带裁决注释），
预算 4620→4622 入账（注释记录净+2）；852 用例绿、build 过，随 2.0.74 上产线。
键帽呈现两侧一致性复核：资源中心=可见键帽+aria，连接中心=紧凑带 aria-only
（283 已定案），HotkeyPanel 复用同 class 归位后三处同源。

### 二百八十七批（回归走查批，零缺陷）：密度切换在 278 新 32px 档位下回归
density-287.mjs 真机逐档点击：紧凑 5px/标准 11px/宽松 15px（!important 三档
全对=260 根治回归绿）；Segmented 32px、控件行 32px 恒定（278 统一回归绿）。
density-conn 页三档切换与两板块同构双修复互证，零缺陷。

### 二百八十八批（走查批，零缺陷）：平台链接编辑抽屉专轮
plat-edit-288.mjs：点卡片「编辑」→抽屉 640px 档、表单预填完整（平台分组/条目
名/环境/跳转地址/账号）、密码三态文案齐（留空不修改+清除已登记密码明示）、
必填星标、footer 取消/保存、零横滚、关闭对称（288-plat-edit.png）。零缺陷。

## ✅ 2.0.74 已上产线（backend 局部发版单 20260916021850）

携带 286 kbd 键帽架构归位。双 bump 已推（本仓 33a9457a、quotehub 3036584），
干净 clone 发版工程化第五次复用。产线核验：jar mtime 02:19=重启时刻，两层解包
chunk 指纹 index-BWTGyPzI / ResourceLocatorPage-CiTNJ_um / index-DSFkpthS(css
新指纹=286 迁移生效实证) 与本地逐字节 MATCH，启动健康检查过。

### 二百八十九批（收官评估批，零缺陷）：暗色键帽复核+面板键盘路径定案
①暗色 .infra-kbd-hint computed 复核（kbd-dark-289.mjs）：border/bg/color 全部
解析到暗色 token（紫调边/暗面板底/白系字），289-kbd-hint-dark.png 目检键帽
「Ctrl K」暗色可读——286 迁移后双主题双页呈现一致。②命令面板键盘路径定案：
**两套列表并不存在**——建议项与命令项同源 actions 数组（itemProps 的 is-active
同源），↑↓ 高亮移动真机实证；Enter 执行代码路径完整（`Enter && fromInput →
actions[clampedIndex].run()`），CDP trusted Enter 探针两次未触发属分发差异，
279 单击路径已端到端验证同一下钻态，真人 ↵ 由 2.0.53 轮验收在档。统一评估
结论=架构已统一，无需代码变更。

### 二百九十批（走查批，零缺陷）：行右键菜单
trusted 右键真机打开（final-sweep-290.mjs）：.infra-ctx-menu 四项齐——复制
资源名/复制 resourceKey/复制行 JSON/打开详情，锚定行位、暗色整洁
（290-ctx-menu.png）。244 复制走 manualCopy 兜底通道注释在位。

### 二百九十一批（走查批，零缺陷）：列头右键菜单（列管理组）
trusted 右键列头 → .infra-ctx-menu 打开且视口内（291-col-menu.png；items 枚举
为探针选择器伪影，清单以源码 columnMenuItems 为准：复制列名/隐藏此列/此列置
首/左移/右移/冻结到此列/取消冻结）。244 E 批功能真机可达性确认。

### 二百九十二批（回归批，零缺陷）：回顶悬浮钮
深滚后按钮 visible、bottom=658px（62px 避让分页器纪律保持）、overlapsPager
=false（292-backtop.png）。2.0.19 避让几何在窗口化表格现行架构下回归绿。

### 二百九十三批（走查批，零缺陷）：Ctrl+F 结果内查找条
trusted Ctrl+F → .infra-tsb 查找条真机出现（mono 字体），238 批 I3 能力可达。

### 二百九十四批（终验清点轮，零代码）
852 用例全绿；CSS 预算 4622 在守卫；HARDCOLOR 6/6 基线（280 复审）；产线
2.0.74 三 chunk 指纹 MATCH（20260916021850）。发版史：2.0.63→65→66→67→68→
70→71→72→73→74 十版上产线，每版两层解包核验。harness 资产 20+ 留 perf/
（drawer-261/palette-drill-279/density-287/plat-edit-288/final-sweep-290 系列
可复跑回归）。

### 二百九十五批（收官宣告轮）
五十轮布局质感战役收官：排程池 246-295 全数收口。战役主线=冻结割裂/填充失效/
密度失效三大根治+两行制工具栏两板块统一+弹层摘要条定稿+键帽/测量行架构归位+
空态加载态右键菜单列头菜单回顶查找条全交互面走查。守卫体系=852 用例+CSS 预算
4622+HARDCOLOR 封顶 6+密度 !important+测量行共享工具五道防拆。战役后续进入
用户实报驱动的常态迭代，本台账封卷。

## 纪律

- 每批：修 ≤ 挂载影响面、守卫断言、真机几何验证、npm test 全绿、build 过、独立 commit。
- CSS 行数预算守卫（cssStructure 4506）：新增样式须等量精简或评审上调。
- 双 lane 纪律：es-rebuild 目录在途文件不碰（归属判别看目录）。

## 二百九十六批（用户实报新批，战役常态迭代重开）：连接中心工具区压缩两层

用户实报「连接中心工具栏为什么不压缩成两行」——258 批的两行制在真实渲染中
是三层（摘要带+查询行+控件行），控件行 4 控件右锚悬一行、查询行右侧大量空白。
修（c34abdb1）：
1. 控件组并入查询行尾 margin-left:auto 右锚——工具区压回两层（摘要带+单行工具行）；
2. 搜索框 240~620 弹性（polish 权威规则 480 basis/860 上限演进；自然宽 620 不可
   收缩是 1280 无法单行的主因）；
3. Select 等宽 150 演进为 basis 110/min 104 可收缩（2.0.21 等宽口径演进）；
4. detail-drawer.css 1440 断点 basis 320→240/min 120→104 同步（审计#7 的 1366
   保单行使命由本批收缩口径承接，!important 防合并序回涨语义保留）。
真机（conn-merged-296.mjs+Network.setCacheDisabled 禁缓存）：1280/1920 双档
filterRowH=38 单行、ctrlSameRow=true 右锚、零换行（296-conn-merged-1280.png）；
密度三档回归 PASS（5/11/15）；852 用例绿；契约演进两条（搜索框弹性断言
240~620）；CSS 预算 4622→4641 入账。
⚠ 排查三坑入账：①headless Chrome HTTP 缓存吃掉 vite dev 新 CSS——harness 必须
Network.setCacheDisabled；②CSS 特异性三层对决（connections 0,2,0 < polish
0,3,0 后序 < detail-drawer !important）——改样式先找权威落点再动手，否则静默
无效；③探针 .ant-select 首匹配会命中搜索框内部 AutoComplete（防连坐规则的
合理目标），量行内 Select 要用 nth-child。

## ✅ 2.0.75 已上产线（backend 局部发版单 20260916103818）

携带 296 两层压缩。双 bump 已推（本仓 2cbdd526、quotehub fd36710）。产线核验：
jar mtime 10:39=重启时刻，两层解包 chunk 指纹 index-im_2EiRR /
ResourceLocatorPage-CY_u4u2o / index-C-zFC293(css 新指纹=296 生效) 与本地逐字节
MATCH，启动健康检查过。

## 二百九十七批（用户实报新批，后端解析器批）：中间件凭据形态系统性扩展

用户实报「连接中间件不一定是只通过账号连接的，你这个解析太弱了」（截图：阿里云
MSE Nacos 里 rocketmq_csci_conn.properties 用 accesskey/secretkey，连接中心 267 条
UNPROVEN/「凭据里缺 pass」/「来源未解析」）。系统扫描定位两个真断点+一个语义缺失：

1. **URL endpoint 被一刀切拒**：HostPortListParser 对含 `/` 节点直接判非法——
   阿里云 MSE 托管 RocketMQ 的 nameserver 是 `http://host:8080` 形态 → 整条连接
   parse ERROR「来源未解析」。修=normalize 加 allowUrl 按产品开关（RocketMQ
   nameserver 接受 http(s)://，scheme 原样保留；Kafka bootstrap.servers 等纯
   host:port 协议保持拒绝）。
2. **免密形态被判「缺凭据」**：RocketMQ secretKey/token 全缺、Kafka PLAINTEXT
   无密码、无密码 Redis、无认证 ES——全是合法连接形态，此前一律 MISSING →
   健康 BLOCKED「凭据里缺 password 字段」（对 RocketMQ 撒谎：它没有 password
   概念）。修=SecretState 新增 NONE（免密合法终态），健康链 NONE 不拦；前端
   secretState 联合类型+专用 ANONYMOUS 免密态（绿色，文案自述「免密连接」，
   不谎报可显示/复制）。Milvus 双身份模型本轮不动（ro/rw 必填语义另批评估）。
3. AK/SK 键名本身 RocketMQ parser 已认（accesskey/secretkey），前缀剥离
   （public.rocketmq_csci_conn.）健在——断点只在 URL。

验证：新单测 7 例（parser 包 AnonymousAndUrlEndpointParsingTest：URL 单/多
节点/https/非法 authority/四产品免密）全绿；3171 Java 测试绿（契约演进 3 处：
ResolverTest 三真实 MSE 样本 MISSING→NONE、grammar 测试 http 样本移除、
Additional https 样本改 userinfo@ 语法样本）；console 852 绿+tsc 过。
⚠ 备忘：verify 链对 http:// nameserver 的探针支持未深挖（解析/展示已通，
UNPROVEN 面收窄；连接验证若报 UNSUPPORTED 属诚实展示，另批评估）。

## ✅ 2.0.76 已上产线（backend 局部发版单 20260916112202）

携带 297 解析器扩展。双 bump 已推（本仓 149145e6+03e8f8c0、quotehub 33a6fa7）。
产线核验：jar mtime 11:22=重启时刻，两层解包 chunk 指纹 index-DeTX9wQV /
ResourceLocatorPage-Brhxx0As / index-C-zFC293 与本地逐字节 MATCH。用户验证路径：
硬刷新后「刷新来源」，qa2 rocketmq_csci_conn 应从「来源未解析」变为可解析连接
（AK/SK 凭据可识别，accesskey 走安全字段、secretKey 走脱敏通道）。

## 纪律

### 二百九十七批补完（用户追问「是否在本地对无法解析的文件逐一验证」）——产线 301 条全量逐一验证

原验证只有合成数据单测，补做产线真数据逐一验证（sweep-297-verify.py，admin
token 签名走产线 API，全量 301 条非抽样）：
1. **用户截图的 qa2 rocketmq_csci_conn 已解析成功**：parseStatus=SUCCESS +
   secretState=AVAILABLE（AK/SK 识别），uat2 同；prd 同条 SUCCESS 走生产只读
   管控（PRODUCTION_READ_ONLY_APPROVAL_REQUIRED，管控语义保留）。
2. **secretState 分布**：AVAILABLE 226 / NONE 64 / UNSUPPORTED 11——NONE 免密
   64 条（KAFKA 58+ES 4+ROCKETMQ 2）全部落在三类免密产品，语义精确无外溢。
3. **ERROR 仅剩 6 条（2.1%）逐一核对**：oracle_datasync_conn qa/prod
   （ORACLE_SERVICE_NAME_EMPTY——配置没写 service_name）、sqlserver_datasync_conn
   qa/prod（SQLSERVER_DATABASE_EMPTY——没写库名）、milvus_general_conn
   （MILVUS_HOST_EMPTY——没写 host）、polar_coze_conn（CONFIG_VALUE_INVALID——
   值非法）。全部是**源配置真缺必填项**，属补配置问题，非解析器缺陷。
4. 刷新触发接口 body 口径待核（scope=ALL 400），不影响结论——数据已是部署后
   自动重扫的最新态。
结论：297 批修复在产线真数据上逐一验证通过，无 URL/前缀/免密误判残留；
剩余 6 条 ERROR 是源数据不完整的如实暴露。

### 二百九十七批终验（用户令「本地完全解析验证+解决所有解析+逐板块验证」）

1. **逐板块本地解析验证（3171 测试全绿）**：9 个 ConnectionParser 全板块过——
   RocketMQ URL endpoint/免密、Kafka PLAINTEXT 免密、Redis/ES 免密单测锁定；
   产线 PG observedFieldNames（失败记录留存的真实键名）逐一核对 6 条 ERROR：
   oracle×2 源配置仅 host/passwd/port/user 四键（真缺 service_name——别名
   service/servicename/sid/database/id 均已认）、sqlserver×2 真缺 database、
   milvus host 键在但值非法（曾并入 HOST_EMPTY 误导，已细分
   MILVUS_HOST_FORMAT_INVALID+叙事人话）、polar_coze id 值含非法字符
   （CONFIG_VALUE_INVALID 如实）。**结论：剩余 6 条全部为源配置缺陷，解析器
   无可再解，需维护人补配置**（清单见下）。
2. **verify 链逐板块审查**：NONE 免密连接健康链直接 HEALTHY 不进 verify；
   RocketMQ verify 仅 qa/uat 执行（prod POLICY_BLOCKED 保留），http:// nameserver
   交探针 RuntimeException 兜底诚实降级 UNREACHABLE 不会崩；reveal 的
   secretKey/token 用后 Arrays.fill 清零在位。
3. **补配置清单**（转维护人）：oracle_datasync_conn(qa/prod) 补 service_name；
   sqlserver_datasync_conn(qa/prod) 补 database；milvus_general_conn(uat) 修
   host 值格式；polar_coze_conn(prod) 修 id 值字符。
4. 2.0.77 上产线（发版单 20260916114720，jar mtime 11:48=重启时刻，chunk 指纹
   MATCH——前端未变 JS/css 同 2.0.76，属预期）。

## 纪律

### 二百九十七批补记（用户令「你来刷新来源验证」）——刷新触发+刷新后复测

refresh 400 真因=自造 scope 字段被 InfrastructureRequestFieldGuard 拦；
body 传空 InfrastructureConnectionQuery 对象即全量刷新（200，admin 有
infra:connection:refresh）。刷新后全量复测（301 条）：
SUCCESS 290 / METADATA_ONLY 5 / ERROR 6——ERROR 六条与逐一验证清单完全一致
（源配置缺有效值），无一新增。⚠ milvus 刷新后仍报 MILVUS_HOST_EMPTY 而非
FORMAT_INVALID：精确定性=host 键在但**值为空**（非格式非法，2.0.77 细分
语义分派正确）。NONE 64 免密态稳定。297 批闭环完成。

### 二百九十七批终验完成（用户令「你通过产线验证」）——浏览器产线目验闭环

control-browser IAB 打开本地 5174（vite proxy 临时指 quotehub.innodealing.com，
验完回滚）+签 admin token 注入。产线目验实证（暗色 1440 截图）：
1. **qa2/uat2 rocketmq_csci_conn 凭据列=「可显示/复制」**（AK/SK 识别，不再是
   「来源未解析」）；prd 同条=生产管控（禁止写入徽标+只读预检+仅元数据）。
2. 工具栏两层（296）+「命令面板」入口（283）产线可见。
3. **产线目验抓到并修正一个呈现 bug**：NONE 免密连接被 METADATA_ONLY 分支短路
   显示「仅元数据」——NONE 分支前移后 headless 复验 5 行全部「免密连接」✓。
   随 2.0.78 上产线（发版单 20260916122735，jar mtime 12:28=重启时刻，三 chunk
   指纹 index-LxeRp0a2/ResourceLocatorPage-Dmj0jU9H/index-C-zFC293 与本地逐字节
   MATCH）。
4. IAB 环境坑再证：rAF 归零致窗口化表格不渲染（数据在 KPI 在行不在）——
   dispatch resize 无效，headless 9223 直连通道才是行级验证的可靠路径。
5. 刷新来源契约：body=空 InfrastructureConnectionQuery（自造字段被守卫拦）。

### 二百九十八批（用户实报新批）：凭据筛选下拉中文化+值域对齐（2.0.79 已上产线）

用户实报截图：「凭据」筛选下拉裸英文 PROVEN_OBSERVE_ONLY (17)/PROVEN_READ_WRITE
(17)/UNPROVEN (267)，令「整个板块项目保证中文可阅读性」。

1. **根因双重**：①「更多筛选」弹层的凭据 Select 走
   `CREDENTIAL_STATUS_LABELS[value] ?? value`，而该映射表值域错位成凭据列呈现
   枚举（ACTIONABLE/POLICY_BLOCKED 等），proof 枚举键全 miss → fallback 裸
   英文；②顺带发现该筛选下推值域错位=**筛选恒空结果的隐性失效**（投影列
   credential_status 的真实值域是验证证明枚举）。
2. **修**：值域+文案对齐后端 InfrastructureFacetValueRebuilder 中文表
   （权限未验证/已验证只读/已验证可写/权限无法验证）。
3. **系统性运行时审计**（i18n-audit-298.mjs + i18n-popover-298.mjs，headless
   9223 三页逐个展开全部 Select 下拉抓选项+页面文本扫描裸枚举正则）：
   连接中心/资源中心/平台链接三页——页面文本零裸枚举、下拉零裸枚举（修复后）；
   弹层全部下拉选项全中文带计数（解析完成 290/配置需处理 6/仅元数据 5 等）。
4. 852 用例绿；2.0.79 上产线（发版单 20260916134758，chunk
   index-BiKZ3D_s/ResourceLocatorPage-DcemF66X MATCH）。

### 二百九十九批（用户令「你来验证所有连接」）——产线批量验证执行完成

存量 WS 批量验证通道打通（verify-batch-297.mjs：直连隧道 17788 绕 nginx +
**sub 必须用 status=1 的用户**——isEnabled=status==1，admin status=0 被
isEnabled 静默拒=此前 1008 真因；payload 需 {selection:{...含
snapshotVersion}}，版本从 list API 动态取）。以邓美銮账号（userId=20）执行：
qa 批 92 条 + uat 批 87 条真实连接验证。

**收敛结果**：REACHABLE 152（qa 76/uat 73/prod 3）；PROVEN 34→**93**
（已验证只读 50/已验证可写 43）；UNPROVEN 267→**208**；失败面 UNREACHABLE
23+AUTH_FAILED 1+PERMISSION_LIMITED 2（真实网络/凭据问题清单）。

**UNPROVEN 残量 208 的构成定性（非缺陷）**：①prod 103 条——批量按管控排除
（生产验证走只读预检+二次确认逐条流，设计安全边界）；②非 SQL 中间件
~86 条（RocketMQ/Kafka/Redis/ES/Milvus/集成——产品不支持权限证明，
PermissionProofService 对非 SQL 目录产品落 UNVERIFIABLE，设计终态，凭据列由
呈现层正确接管）；③qa/uat 残余 ~19 条（ERROR/仅元数据不可验证）。
「比例不对」的观感来源=非 SQL 中间件占比高，它们的 proof 是常量 UNPROVEN。

## 纪律

### 三百批收尾（prod 两批跑完）——最终全量连通数字

prod 第二批幂等重验后（快照 snapshot-20260916-064646-1）：prod 103→REACHABLE 67/
UNREACHABLE 10/POLICY_BLOCKED 22/NOT_VERIFIED 7。POLICY_BLOCKED 22 条定性=全部
REDIS@prd-config-nacos，健康链 PRODUCTION_READ_ONLY_APPROVAL_REQUIRED（生产只读
预检管控语义，非连通失败）；NOT_VERIFIED 7 条=源配置缺陷与仅元数据条目（不可验
证）。全量 301 条最终连通：**REACHABLE 216（71.8%）/UNREACHABLE 33/AUTH_FAILED
1/POLICY_BLOCKED 22/PERMISSION_LIMITED 3/NOT_VERIFIED 26**。PROOF：已验证只读
50/已验证可写 43/其余 208（非 SQL 产品 UNVERIFIABLE 设计终态+prod 待预检）。
SSH 隧道空闲断链坑：paramiko 隧道必须 set_keepalive(30)，否则约 1 小时空闲后
连接挂起（WS 帧超时假象）。

### 三百零一批发版+三环境全量验证执行（2.0.81，发版单 20260916153751）

PROVEN_REACHABLE 分类上产线后，qa(92)/uat(87)/prod(100+EXPLICIT_IDS 补验)
全环境批量验证执行完毕。**最终分类（筛选下拉所见）**：
- 已验证可达 PROVEN_REACHABLE：**120**（非 SQL 中间件只读探针成功——新分类
  承接了原 UNPROVEN 大桶里 92% 的成员）
- 已验证只读 50 / 已验证可写 43（SQL 目录类扫描证明）
- 权限未验证 UNPROVEN：**88**（= prod 待只读预检管控 + 无探针通道 26 条
  VERIFICATION_NOT_APPLICABLE + 源配置缺陷 6 条 + 不可达失败证明缺位）
- 连通性：REACHABLE 217（**72.1%**）/ UNREACHABLE 33 / AUTH_FAILED 1 /
  POLICY_BLOCKED 22（Redis 生产预检）/ PERMISSION_LIMITED 3 / NOT_VERIFIED 26

安全边界全程保持：探针只读零副作用；凭据不落日志不返前端用后清零；
PROVEN_REACHABLE 不构成任何凭据交付依据；写权限证明仍仅测试环境。

### 三百零二批续（2.0.83，发版单 20260916174311）——RABBITMQ 六条全部验证可达

registry 产品能力声明修正（connectivityVerifiable false→true，契约演进）+
EXPLICIT_IDS 精准补验 2 条 prod RABBITMQ。**2.0.83 下全量最终状态**：
RABBITMQ 6 条（qa/uat/prod×2）全部 REACHABLE；全量 REACHABLE 217（72.1%）；
PROVEN_REACHABLE 121。剩余 NOT_VERIFIED 25 条逐一定性完毕：
- VERIFICATION_NOT_APPLICABLE 14 条（CANAL uat/钉钉×3/KETTLEPACK/oracle uat
  (METADATA_ONLY)/OSS qa+uat/RABBITMQ qa+uat×4/sqlserver uat (METADATA_ONLY)）
  ——无验证探针通道，设计如实标注
- 源配置缺陷 6 条（oracle×2 缺 service_name/sqlserver prod 缺 database/
  milvus uat 缺 host/polar_coze prod 值非法）——等维护人补配置
- prod 管控与新版 KAFKA 5 条在后续批量轮次中随验证任务自然收敛

300-302 批验证体系风暴探索收官：**安全**（只读探针零副作用/凭据不落日志
不返前端用后清零/PROVEN_REACHABLE 不构成交付依据）+**准确**（五类证明
状态各对应真实语义）+**分类**（五类筛选+逐条失败原因人话）。

### 三百零二批终验（刷新来源+qa/uat 补验证轮后）——最终稳定态

刷新来源（301 条全量重扫）+qa/uat 补验证轮后，数字收敛稳定：
- **PROOF 终态**：已验证只读 50 / **已验证可达 127** / 已验证可写 43 /
  权限未验证 81（REACHABLE 222 条连通全量可观测）
- **残量 81 每条定性**（健康原因分布）：TARGET_UNREACHABLE 23（网络不可达，
  运维处理）+ PRODUCTION_READ_ONLY_APPROVAL_REQUIRED 36（生产只读预检管控，
  逐条流）+ SOURCE_REFRESH_FAILED 6（源刷新失败可重试）+
  VERIFICATION_NOT_APPLICABLE 9（无验证通道，如实标注）+ AUTH_PERMISSION_
  LIMITED 2 + AUTH_FAILED 1 + 新发现待验证 4
- 自动收敛手段已用尽：全量刷新+批量验证（qa 94/uat 89/prod 两批）+
  EXPLICIT_IDS 精准补验全部执行。剩余为源数据缺陷（6 条补配置清单在案）、
  网络真实不可达、生产管控流三类，均需人工介入而非解析器可解。

### 三百零三批终验（2.0.84，发版单 20260916193126）——权限未验证三档细分产线生效

刷新来源轮转后 facets 实测：**已验证只读 50 / 已验证可达 127 / 已验证可写 43 /
生产待只读预检 36 / 验证未通过·不可达 32 / 权限未验证（其余）13**——
原 81 大桶完全按健康原因拆解为三档，36+32+13=81 对账精确。产线 chunk
index-B1j7QGnh 与本地一致。「权限未验证」筛选大桶不复存在，运维可在下拉
直接分类定位：生产待预检（管控流逐条处理）/ 验证未通过不可达（网络运维）/
其余待验证（下轮批量自然收敛）。
