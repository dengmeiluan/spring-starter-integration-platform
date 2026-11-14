# 基础设施控制台：性能重构与验证阶段经验总结（68-73 轮，2026-09-08）

> 本文沉淀 68-73 轮「卡顿根治 + 验证阶段」的全部踩坑与决策，供后续会话避免重复踩坑。
> 配套：交割文档 §7.0-52/53/54（逐轮详情）、`infra-w3-audit/perf/README.md`（工具清单）。

## 一、性能：主题切换 3.2s → 10ms 的架构教训

### 1.1 CSS 级「优化」可能是整体负资产
60-66 轮曾叠加多项 CSS 优化（行 hover 过渡清理 / content-visibility:auto /
theme-transitioning 门控 / View Transition），用户实测「仍然卡顿」。68 轮用
无头 Chrome + 6×CPU 节流逐一对照后结论：

- **content-visibility: auto**：滚动期每帧对进入视口的行做主线程渲染——对
  频繁滚动的大表是纯性能税（滚动 p95 410ms；移除后 10ms）。
- **theme-transitioning 门控过渡**：数千元素并发跑颜色过渡动画，6×CPU 冻结
  13.4s。任何「渐变美化」在主线程成本面前都承受不起。
- **教训：性能问题的修复必须先测量基线（无头 CDP + CPU 节流），再对每个
  变量做对照实验；叠加式 CSS 优化没有基线对照时无法归因，甚至掩盖真因。**

### 1.2 主题切换的正确架构：纯 CSS 级联，React 零参与
- ConfigProvider 主题**恒定**（模块级常量）——context 值稳定 → antd 组件
  切换时零重渲。
- 暗色 = 一张静态变量覆盖表（`antd-dark-vars.css`，379 项，由
  `perf/gen-dark-vars.mjs` 对真实亮→暗切换 diff 生成）。切换 = 翻
  `data-theme` 属性，级联翻转 `--qh-*`（应用令牌）与 `--ant-*`（antd 令牌）。
- Switch 非受控（defaultChecked + onChange 只做属性写）。受控组件会引入
  一次 React 渲染往返（6×CPU 实测多 ~600ms）。
- 属性写入必须在 onChange **同步完成**（留给 useEffect 会晚一帧）。
- wave 点击波纹禁用（`wave={{disabled:true}}`）——其 rAF+getComputedStyle
  循环在切换路径上多 ~600ms。
- **翻转帧原子化**：`.infra-theme-flipping` 类（transition:none 全站）两帧
  后移除——消除各组件变色节奏不一的「色差闪烁」。
- 效果：3.2s → **10-13ms**（用户要求 ≤500ms，余量 40 倍）。

### 1.3 填充类需求的两个坑
- **填充基准必须是容器宽（含滚动条槽）**：用 body clientWidth（少滚动条
  宽）会导致 scroll.y 双表结构的 header 表按比例压缩 → 渐进列错位（每列
  -2px 累计）。
- **fill 必须入 React 依赖重跑**：body 盒子尺寸固定时 ResizeObserver 不
  触发，数据加载后 colgroup 落地不会自填。

## 二、滚动：窗口化渲染替代虚拟库

### 2.1 rc-virtual-list（antd virtual）的坑
- **每个滚轮事件全量重渲 Body**（5 次滚轮 = 58 次行渲染，6×CPU p95
  380ms）——它在滚动路径上引入了比全量渲染更多的 JS 工作。
- antd v6 virtual 模式下 `.ant-table-content/.ant-table-body` 均不渲染，
  滚动通道是 `.ant-table-tbody-virtual-holder`；BackToTop 等组件的容器
  选择器必须跟着改。

### 2.2 正确方案：原生滚动 + 窗口切片 + 占位行
- 滚动走原生滚动容器（合成器直驱，React 零参与）；只维护「当前渲染窗口」
  （features/windowedTable.ts 纯函数），dataSource 只喂切片，窗口外行以
  占位 tr 撑滚动条高度。
- **占位行必须 `overflow-anchor:none`**：否则会被选为滚动锚定锚节点，其
  高度随滑移变化时朝错误方向猛调（用户实测「拖滚动条自动滚到顶/底」）。
- 滑移位置稳定交给浏览器原生锚定——手动 scrollTop 补偿的名义行高与真实
  行高偏差会在拖拽下放大成跳变，不要手写补偿。
- fill 需入 React 依赖重跑（数据加载后 colgroup 才落地）。
- 实测：1000 行/页 DOM 恒定 ~19 行，滚动 p95 20-30ms，页长上限与性能解耦。

### 2.3 填充类需求的两个坑
- **填充基准必须是容器宽（含滚动条槽）**：用 body clientWidth（少滚动条
  宽）会导致 scroll.y 双表结构的 header 表按比例压缩 → 渐进列错位（每列
  -2px 累计）。
- **fill 必须入 React 依赖重跑**：body 盒子尺寸固定时 ResizeObserver 不
  触发，数据加载后 colgroup 落地不会自填。

## 三、NACOS 400（枚举盲区三处 grep 纪律）
54 轮新增 NACOS 枚举值时 `supportedResourceTypes` 与 policy `supports`
两处映射漏了 NACOS——空过滤默认查询经 `EnumSet.allOf` 遍历撞 NACOS 即
invalidRequest，资源中心首屏一直 400（用户实测「看不到数据」）。
- 修复：两处补 NACOS→SERVICE + 枚举循环覆盖守卫测试（任何产品枚举值必须
  有非空资源类型映射）。
- **教训：枚举值新增必须 grep 全部 switch/映射；「当时只有 12 个产品所以
  没踩」的测试在枚举扩张后就是定时炸弹。**

## 四、验证方法学（无头 CDP 测量协议）

### 4.1 环境与通道
- **IAB（ZCode 内嵌浏览器）桌面遮挡时 rAF 归零**——帧率测量不可用；必须
  用无头 Chrome + CDP（独立渲染管线，rAF 稳定）。
- **CPU_THROTTLE=6** 模拟用户档位找卡顿拐点——高配机原生档测不出卡顿
  （p50 10ms 全绿），此前「验证通过」全是假阴性。
- **真实输入路径**：`Input.dispatchMouseEvent/Key`（trusted 事件）最贴近
  人类；dispatchEvent 合成事件会踩 React/焦点语义的坑。

### 4.2 测量纪律
- **空表数据一律作废**（rows=0 抛错护栏）——「没登录、没数据」的验证是
  用户点名的自欺欺人。
- **×5 取中位数**——共享机器背景负载大，单样本会误判（2853ms 假象 vs
  真实中位 86ms）。
- **/json/list 顺序不保证**——`.at(-1)` 选到旧构建标签导致一轮测量全废；
  测量前 close-all + 校验页面 script 哈希。
- **evalp 必须 awaitPromise: true**——否则返回未解包的 Promise 对象（{}）。
- **内联 -e 脚本三翻车**——一切测量/探针一律写 .mjs 文件。

### 4.3 归因纪律
- CSS 级优化的 FAIL 先怀疑「最近上线的优化本身」（git log 定位 66 轮两
  项回归即是）。
- 单变量对照：关掉嫌疑项看数字变化，而非叠加多个改动再归因。

## 五、git 仓库切割治理（本轮新增约定）

### 5.1 追踪审计方法
- `git ls-files <dir> | grep -iE "token|\.png|\.txt|secret|credential"` 找
  敏感/产物文件；
- `git ls-files | xargs grep -l "eyJhbGci"` 扫内嵌 JWT；
- `git check-ignore -v <file>` 确认忽略规则命中。

### 5.2 切割原则（本轮执行）
- **永不入库**：活跃 token 文件（local-token.txt）、截图产物（perf/*.png）。
- **入库**：可复用测量脚本、经验文档、生成物说明（antd-dark-vars.css 由
  gen-dark-vars.mjs 再生成，标注勿手改）。
- **一次性诊断脚本**（diag1-7.js、w 系列审计残留，内嵌过期 JWT）：
  git rm 取消追踪 + 本地删除；历史中的过期 token 风险低（30 分钟过期 +
  内部 GitLab），如需彻底清除走 filter-repo（参照 2026-09-04 大扫除）。

### 5.3 工具清单（infra-w3-audit/perf/，详读 README.md）
- 核心复用：measure-console.mjs（滚动/翻转/剖析三场景）、
  serve-local-dist.mjs（不发版验证通道）、gen-dark-vars.mjs（暗色表再
  生成）、layout-audit.mjs、narrow-audit.mjs、close-all-tabs.mjs、
  stop-probe-chrome.ps1、final-walkthrough.mjs、verify-*-walkthrough
  系列（回归矩阵）。
- 已删除：diag1-7.js（内嵌过期 token 的一次性诊断）、w10/w5 txt、
  drawer-dark.png、verify-conn-walkthrough.mjs（v1）等被取代脚本。

## 六、决策记录（不做什么及为什么）

- **布局不做投机性压缩**：两页纵向账本实测表格占 ~78%，顶部 chrome 已
  收敛到位（62 轮纪律：改进须基于新证据；本轮审计无新缺陷）。
- **不回退到 rc-virtual-list**：其每滚轮全量重渲在测量下劣于自研窗口化；
  antd virtual 的滚动通道差异（tbody-virtual-holder）还会连累配套组件。
- **首屏加载不改**：FCP 92ms/DCL 46ms 已达优秀（瓶颈是后端 API，非前端）。
