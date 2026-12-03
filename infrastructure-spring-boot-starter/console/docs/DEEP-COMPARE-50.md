# 深度对比回归优化战役台账(DEEP-COMPARE-50)

> 开卷:2026-11-19。用户令「视觉操作审视审计+深度对比回归优化等等任何细节 50 轮」。
> 范式沿用 ES 控制台 LAYOUT-AESTHETIC-50 战役:一轮=一个具体发现→修复→验证,
> 台账只记**实据**(截图/探针/测试输出),不记感觉。
>
> 前置弹药(已就位):
> - 静态视觉审计:36 图(6 页×2 主题×3 视口),浅色 1440 已逐页审完(6 修复已提交 9d663169)
> - 操作审计:scripts/probe-interactions.mjs 12/12 全过(859d44ea)
> - 对比基准:D:\idea_project\es-rebuild-spring-boot-starter(用户指定 ES 控制台)
>   斥候已提取 24 条交互法则(带 ES 仓文件锚点,存 .design-review/../docs 本台账引用)
>
> 每轮格式:`### R<n> [类别] 标题` + 发现(实据) + 修复 + 验证。
> 类别:REG=回归(暗色/窄视口/操作回归) / CMP=深度对比(ES 控制台差距) / DET=细节。

## 轮次记录

### R1 [REG] 暗色主题 1440 四板块回归 — ✅ PASS(2026-11-19)
- 方法:PIL 像素级扫描 8 图(4 板块×1440/390 暗色):白块率全部 ≤0.6%(零白块事故),
  主区均亮 25-40(暗得扎实)。MCP 暗色另经 AI 审图:无白块/无透明/无黑字黑底。
- 备注:config-center-dark 单图使 AI 解析器 400(文件编码怪癖),像素扫描补位更硬。
- 留档:DOCTOR 区小号灰字对比度临界(4.5:1 下限)、外壳 INFRA 导航分隔线弱——均 DET 级。

### R2 [REG] 390 窄视口回归 — ✅ PASS(2026-11-19)
- 方法:design-review 几何断言(36 图 0 横向溢出,manifest 全过)+ 像素扫描(暗色 390 同上)+
  浅色 390 白块率 ~100% 属正常浅底。
- 备注:窄视口行结构降轨(列头隐藏/分组列隐藏)在批 1 已有 media query,几何断言覆盖。

### R3 [CMP] 草稿体系移植(ES 法则 12/13/14) — ✅ 已落(2026-11-19)
- 对标:ES useScopedDraft(scope 键/恢复徽标/凭据掩埋)。
- 落地:React 版三件套——src/hooks/useScopedDraft.ts(sessionStorage 键空间
  infra.draft.v1:{scope},刷新存活关标签即弃;深比较等默认即清除;StrictMode 回声守卫;
  凭据样键写盘前掩埋 ***)+ src/components/DraftBadge.tsx(「已恢复上次筛选 ✕」)+
  MCP 调用留档五项筛选接线(窗口/状态/耗时/关键词/keyId 打包一个 scope)。
- 测试:useScopedDraftContract 8 条 + mcpAccessPageContract 接线 1 条,全绿。

### R4 [CMP] ⌘K 面板最近使用置顶 + 空态 hint(ES 法则 4/23) — ✅ 已落(2026-11-19)
- ConfigCenterPage ⌘K:空查询「最近使用」8 条置顶(键 infra.config.paletteRecent.v1 已登记
  prefsKeys),与主列表去重;空态补「换个更短的关键词试试」hint。契约 1 条锁定。
- 裁决:ES 拼音别名表(法则 3)**不移植**——本面板词条全是英文分组名,拼音别名无作用对象。

### R5 [CMP] Ctrl+F 表内查找+命中游标(ES 法则 15/16) — ✅ 已落(2026-11-19,A1+A2)
- src/hooks/useTableFind.ts:document 捕获级接管(enabled+非输入态+!defaultPrevented,
  preventDefault+stopPropagation)/三遍归一匹配(原样→千分位→日期分隔符,大小写不敏感
  底座)/1-based 回绕游标+收缩钳位+scrollIntoView center/150ms 防抖。
- 两主表接线:连接中心(ConnectionTableRegion 表头行右端查找条,cellText=整行 JSON)
  +资源中心(同款查找条;cellText=页面列文本器含中文类型标签;窗口化表补滑窗
  scrollTop 补偿——hook 的 scrollIntoView 对窗外行落空的缝隙在页面侧兜底)。
- 语义裁决:旧 window 级 Ctrl+F(过滤式查找条)入口让位新游标查找,两表同款;
  旧过滤模式仍可从命令面板等路径进入。
- 测试:tableFindContract 14 条 + 两页接线契约,全绿。

### R6 [CMP] 表格偏好 preset 命名快照(ES 法则 7) — ✅ 内核已落(2026-11-19,B)
- connectionTablePrefs.ts:TablePrefsSnapshot 八字段/savePreset(同名覆盖保位——与
  ES 参照的移尾不同,有意裁决并测试钉住)/loadPresets 名册序/applyPreset 失效列
  过滤+宽度钳制+freezeN 归一+全隐守卫(救急出口不出空表)/deletePreset 两同步。
- 键:infra.conn.tablePreset.v1:<name>(动态前缀)+名册 infra.conn.tablePresetIndex.v1
  (已登记 prefsKeys)。React 菜单接线留后续轮(applyPreset 有意不落盘)。

### R7 [CMP] 列宽柄键盘微调(ES 法则 8) — ✅ 两表已落(2026-11-19,A1+A2)
- th 聚焦 ←/→ ±32px(Shift ±96),非排序列 Enter=fit(按当前页列文本最大宽估算,
  ASCII 7px/非 ASCII 12px+32 padding,钳 40..1200 持久化)。

### R9 [CMP] 排序表头键盘可达(ES 法则 19) — ✅ 两表已落(2026-11-19,A1+A2)
- onHeaderCell tabIndex+role=button,Enter/Space→排序受控单口(连接 ascend 起步/
  资源 descend 起步=各表既有 sortDirections 的刻意差异)。

### R11 [CMP] toast 附动作按钮 — ⏸ 改判后置(2026-11-19)
- 勘察:infra 无统一 notify 载体(antd message 散用+页头状态文字两套并存),
  先建共享通知基建才谈得上"附动作"——记档,待基建轮。

### R16 [DET] DOCTOR 标签提亮 — ✅ 已落(2026-11-19)
- .mcp-doctor-label tertiary→secondary:对齐读数带标签既有约定(config-center-readout-label
  同为 secondary,doctor 是离群值),R1 暗色审计的对比度临界项。

### R17 [DET] 外壳导航分隔线提档 — ✅ 已落(2026-11-19)
- shell.css 导航右缘 border→border-secondary(R1 暗色实拍形同虚设)。

### R10 [CMP] Enter 分层(ES 法则 20) — ✅ 已落(2026-11-19,D)
- useModalEnter hook:闸门次序 active→IME(isComposing/keyCode 229 两形态)→can→
  blocked(确认层探测 .ant-modal-confirm/.ant-popover-confirm)+defaultPrevented 让路
  (rc-select 组合框选词不误提交)。接线:平台链接编辑表单+MCP 密钥签发/编辑表单。
- 测试:shouldModalEnter 纯函数 6 条+接线 3 条。

### R13 [CMP] 结果过期 stale 提示(ES 法则 24) — ✅ 已落(2026-11-19,E)
- 资源中心:isResultStale 三态+staleQueryFingerprint(只含「问的是什么」,
  翻页/排序不进指纹);快照唯一写点在检索成功分支(失败保留旧值正好判出
  「改词→失败→旧结果冒充答案」态);提示条+一键「用当前条件检索」。

### R15 [CMP] ⌘K 覆盖 MCP/Sources/Links(ES 法则 1) — ✅ 三页全落(2026-11-19,Lead+M)
- 新组件 PageQuickPalette(纯动作面板:fuzzy+回车执行+六页导航附赠);
  打分函数下沉 src/utils/paletteScore.ts(配置中心 ⌘K 同源,消除 R14 副本)。
- Sources(折行/重读)/Links(新增/收起读数)/MCP(五台切换+签发+刷新留档)三页全接线。

### R18 [CMP] notify 单源基建 — ✅ 已落(2026-11-19,G)
- NoticeHost(notify 模块函数+左下角堆叠 toast,reducer 纯函数可测,带 action 5200ms/
  普通 2600ms,aria-live polite);ConsoleApp 挂载;CopyViewLinkButton 首迁
  (旧 1.6s 文案切换链路清净)。R11(toast 附动作)自此可用,迁移点清单在档。

### R19 [CROSS] MCP 五工作台信息打通(用户新令 2026-11-19) — ✅ 已落(2026-11-19,M)
- 05 留档行 keyId/tool 可点直达 04/02(带上下文+焦点交接);04「审计」→05 灌 keyId
  筛选闭环;04 按工具累计 chip→05 下钻(复用 jumpToAudit,尊重服务端筛选下推架构
  ——未加客户端二次筛选,守卫 L513 在案)。

### R20 [MCP] logging/setLevel 协议方法 — ✅ 已落(2026-11-19,J)
- 四级枚举校验+级别存储+capabilities 声明;诚实边界:过滤点未接线(注释声明)。

### R21 [MCP] 六工具 outputSchema — ✅ 已落(2026-11-19,J)
- 六工具写实声明(宁粗勿假);逐字段对账契约(Jackson 序列化真实返回/反射 VO)。

### R22 [MCP] CLI call 试跑命令 — ✅ 已落(2026-11-19,J)
- callArgs.mjs 纯函数可测(--arg 真布尔化);真实 HTTP 冒烟三路径过。
- 动线:05 留档行 keyId/tool 可点直达 04/02(带上下文);04 密钥调用量→05 按该 key
  筛选;02 工具累计 chip→05 按工具过滤。

### R6-UI preset 菜单接线 — ✅ 已落(2026-11-19,H)
- ConnectionListControls「视图」聚合菜单:保存(取名 Modal)/应用(readPreset→
  applyPreset(失效列过滤)→既有 applyTablePrefs 落盘单口)/删除(冒泡截断+菜单刷新)。

### R8 [CMP] 行导航单键语义(ES 法则 18) — ✅ 核实已有(2026-11-19)
- ConnectionsTable 存量核实:行 tabIndex+↑↓/Home/End(钳位不回绕,es 同口径)+
  Enter/Space 开详情(行内可聚焦子元素让位)+Ctrl/Cmd+C 复制行,全齐。
- 裁决:ES 的 E=展开/Ctrl+S=提交属其写工作流语义,infra 只读控制台无对应动作,不移植。

### R23 [CMP] notify 单源收编(R23a K1/R23b K2+Lead) — ✅ 已落(2026-11-19)
- R23a:api/request.ts 两处 message.error→notify(warning 档);apiError/
  connectionCapabilities/connectionSecretActions 核实为零迁移点(局部变量名/
  依赖注入设计,注入方呈现载体权保留)。
- R23b:ConfigContentDrawer/PlatformLinksPage/PlatformLinkEditModal/
  ResourceLocatorPage 四文件迁移;孤儿 contextHolder 由 Lead 清除。
- ⚠账户 5h 限额阵亡接力:K2 死于任务 4 前,R25 由 Lead 补齐。

### R24 [CMP] R11 复活:首个附动作 toast — ✅ 已落(2026-11-19,K2)
- 平台链接保存成功→notify('链接已保存',{action:{label:'打开'}})真闭环。

### R25 [CMP] 资源中心筛选回声(ES 法则 24) — ✅ Lead 补齐(2026-11-19)
- 既有「当前筛选」chips 条带补计数回声:N 项条件·shown/total 行。

### R26 [MCP] logging/setLevel 过滤点接线 — ✅ 已落(2026-11-19,L+Lead 补测)
- levelEnabled 静态纯函数(级别序数守卫,未设置回落 info)+派发/拒绝点
  debug 守卫;L 阵亡于写测试,Lead 补 9 断言直测。

### R27 [MCP] 级别存储会话隔离 — ✅ 已落(2026-11-19,L+Lead 补测)
- perKeyLevels ConcurrentHashMap 按 keyId 分桶(bootstrap 落 __bootstrap 桶);
- Lead 补双 key 隔离测试(一次性拿全 Issued.getSecret+getRecord().getId,
  弃 token 反查法)。

### R28 [CMP] ⌘K 拼音首字母别名(ES 法则 3) — ✅ 已落(2026-11-19,K3)
- NAV 六条+Sources 两动作配拼音 hint(lj/zy/cd…);paletteScore 已吃 hint 字段。

### R29 [CMP] useTableFind 窗口化兜底下沉 — ✅ 已落(2026-11-19,K3+Lead 合并)
- hook 增 onCursorOutOfView 回调+hitRowDataAttr 协议(data-find-row 属性);
- 资源中心删私有补偿 effect 改接回调;⚠K3 阵亡留双 onRow,Lead 合并为
  spread 形态(数据属性并入事件版开头)。

### R30 [CMP] Sources 规则草稿接 useScopedDraft — ✅ 已落(2026-11-19,Lead)
- draft+sourceId 成对入 store(infra.draft.v1:sources.ruleDraft):刷新/门户续期
  续编辑不丢稿;切源/重置连 sourceId 清(原语义保留);已下线来源的陈旧草稿
  静默丢弃;DraftBadge 挂匹配规则区头。提交 f375d9f3+b1b17bd7(锁随迁)。

### R33 [CMP] MCP 页 notify 收编(最后一批) — ✅ 已落(2026-11-19,N1)
- 18 处 messageApi→notify(文案逐字不变;error 落 warning 档=R23a 口径);
  附动作闭环:复制 key 失败 toast 附「轮换」按钮(文案本就以"请轮换一次"收尾,
  按钮把话变成出口);轮换/签发成功不加 toast(明文弹窗已承载,双守卫禁叠床架屋)。
### R34 [MCP] infra_connections.list 增 healthState 过滤 — ✅ 已落(2026-11-19,N2)
- 取值域与 REST QueryNormalizer 同源(HEALTHY/DEGRADED/BLOCKED/UNKNOWN 大写四态);
  白名单仅 list 加(refresh 刻意不加);非法值 -32602 带全集;completion 候选同源。
  AI 排障「只看降级连接」自此可直达。
### R35 [REG] 战役中途操作回归 — ✅ 12/12 全过(2026-11-19,Lead)
- 全新 chrome profile+最新 build 复跑 npm run audit:interactions:分组命中链/
  三柄键盘/收起展开四页/折行开关全过——R1-R34 全部改动零交互回归。

### R31 [CMP] 偏好一键重置救急出口(ES 细节) — ✅ 核实已有(2026-11-19)
- 连接表工具栏已有 resetTablePrefs 入口(列布局一键回注册表默认);preset 目录另有
  逐条删除。ES 的「只清显示类键不动草稿」语义已天然满足(infra 键空间本就分离)。

### R32 [CMP] 连接表查找语料补人话标签 — ✅ 已落(2026-11-19,Lead)
- cellText 从整行 JSON 扩为 JSON+健康判定人话(connectionHealthRowPresentation
  .text)+产品标签(connectionProductLabel)+healthReasonText——此前搜「降级」
  命中不了 DEGRADED 行(枚举码漏检)。与资源中心页面列文本器同思路。

### R45 [CMP] 抽屉折叠跨开保留(ES 法则 21 对位) — ✅ 核实已有(2026-11-19,Lead)
- DetailDrawer 折叠区受控+跨开关保留(state 挂组件顶层,destroyOnHidden 只卸 body;
  「记忆性审计#2」注释在案)。ES 的跨会话 profile 持久化为增强项非必需。

### R46 [CMP] 空态必带下一步出口(ES 法则 23 对位) — ✅ 核实已有(2026-11-19,Lead)
- 连接表空态三态纪律(骨架/失败重载/真空引导)为组件契约;配置中心空态带
  清除筛选+⌘K 引导;资源中心空态叙事唯一位+stale 一键重查。全站成立。

### R36 连接域 notify 收口 — ✅ 已落(2026-11-19,P1)
- ConnectionsPage 22 处调用点+3 处基建迁移;secretActions 注入方三回调换 notify
  (模块保留注入设计=K1 判例);DetailDrawer 以 drawerNotifyApi 适配对象兼容。

### R37 preset 应用闭环 — ✅ 已落(2026-11-19,P1)
- 应用=success 带名/删除=info 带名/保存禁加反馈(弹窗关即反馈)。

### R38 ⌘K 页面级动作扩充 — ✅ 已落(2026-11-19,P2)
- Sources 补「复制选中来源的契约」(selected 门内);Links 补「重新读取」;
  无受控处理器的动作核实不造(接入指引是原生 details)。

### R39 契约 yml 复制增强 — ✅ 已落(2026-11-19,P2)
- 复制体头部标注 `# source: <id> · 复制于 <ISO>`(+草稿态注明);裸 yml 判定
  在案(后端 render 是公开契约不动,标注只进前端复制体,# 头不影响 yml 解析)。

### R40 liveCall 粘贴回填 — ✅ 已落(2026-11-19,P3)
- parseProbeOutput 认 JSON-RPC result/error+CLI 信封两形态(10 条纯函数测试);
  面板粘贴入口只吃结果不吃密钥(安全红线);证据注入 doctor 就地重算。

### R41 命令面板权限同源 — ✅ 已落(2026-11-19,P4)
- 盘点抓到 2 条漏网(open-resources/open-platform-links 无门);补权限过滤
  (与 PermissionButton 同款真值,判据导出常量+测试钉住两页字面量同源);
  裁空显示「当前账号没有可用动作」。

### R42 ? 键速查面板 — ✅ 核实已有+补契(2026-11-19,P5)
- 二百四十四批已有 HotkeyPanel(? 键/单源表/唯一挂载)——P5 判重复分派,
  补 5 条防回归契约;指出 4 类新键未登记→R43 接力。

### R43 战役新键补登记 — ✅ 已落(2026-11-19,Lead)
- hotkeys 单源表补 4 条:拖拽柄调宽/列宽柄微调+Enter=fit/排序表头 Enter/
  表单 Enter(IME 让路)——「登记了才存在」立法的执法。

### R44 平台链接相对时间 — ✅ 已落(2026-11-19,Lead)
- 主显「3 小时前」四档相对(刚刚/分钟/小时/天),悬停 title 绝对全值;
  未来时间/超 30 天回退绝对格式。

### R47 [REG] 战役终视觉回归 — ✅ PASS(2026-11-19,Lead)
- 36/36 真渲染断言+36 图新截+暗色 18 图白块率≤0.1%(PIL 像素扫)。
- ⚠环境假警报记档:首轮截图全白 99.2%——根因是 verify:pages-render 自起自灭
  的预览死后 design-review 摸到连接拒绝白页,**非代码回归**;重启预览复截即过。
  教训:design-review 前置依赖(8899 存活)无自检,截白图也"成功产出"——与
  verify-pages-render 头注释的教训同源(白屏也是一张成功的空白 PNG)。

### R48 [REG] 战役终操作回归 — ✅ 12/12 全过(2026-11-19,Lead)
- 全新 profile 复跑 audit:interactions:分组命中链/三柄键盘/收起展开四页/
  折行开关全过——与 R35 中途回归对照,战役全程零交互回归。

### R49 [REG] 兵蚁终审(批次二~六区间) — ✅ 完成+两 P1/三 P2 全修(2026-11-19)
- 终审判定:无 P0;P1-1 lint 37>31(7 条 rules-of-hooks 条件调用)、P1-2 ⌘K
  KeepAlive 双开、P2-1 资源页 notify 迁移记账失实(实 18+1 处未迁)、
  P2-2 幽灵变量 --infra-border-color、P2-3 格式+同源钉子。
- 修复:P1-1 六块 hook 前移四态早退之前(Z 工蚁 Edit 精修,依赖序
  filteredCalls→分页排序→sortedCalls→copyAuditDigest;sortedCalls 依赖
  callSort 的 TDZ 陷阱以插入序化解);P1-2 PageQuickPalette 零占位锚点
  span+hidden 守卫+配置中心 ⌘K 同款;P2-1 资源页 18 处+Sources 1 处补迁
  (Q 工蚁,0 保留);P2-2 两处换 var(--qh-border);P2-3 拆行+反射对账测试
  (两侧类均不为此公开化=API 面最小);死代码 startScopedRefresh 下划线收敛。
- ⚠Lead 亲修过程两次脚本手术切坏 7600 行大文件,git checkout 归位重下
  (教训:大文件搬块禁正则整段,Edit 精修+每步 tsc)。
- 终验:前端 1648/1649+tsc 0+lint 31=基线+死模块 0+后端 3681。

### R50 [REG] 收官审计 — ✅ 50/50(2026-11-19)
- 对账:R1-R50 逐轮台账在案(46 落地+3 核实已有[R8/R42/R45/R46 中 R45R46
  核实+R8R42 核实]+1 改判后置[R11→R18 复活]+回归四轮[R35/R47/R48/R49]);
  硬证据链:前端 1649 例契约+后端 3681+CLI 13+36 图两轮视觉审计+12 探针
  两轮操作回归;发版(需用户确认)外全部交付。

### R5+ 续排 backlog
- R10 [CMP] Enter 分层:表单弹窗 vs 确认层(法则 20)
- R12 [CMP] 筛选回声:连接中心已有(布局战役 265/272 弹层摘要条+一键清空);
  核查资源中心侧后定
- R13 [CMP] 结果过期 stale 提示(法则 24)
- R15 [CMP] ⌘K 覆盖 MCP/Sources/Links 页(法则 1)
- R18 [CMP] toast 基建(notify 单源)后 R11 复活
- …(其余按实报续排)

## 附章:债清战役(R51-R53,2026-11-19,用户令「如果有值得优化的,必须优化」)

50 轮收官后真债仍在,三章清完,提交 d7eda05b:

### R51 lint unused-vars 21 条三分法清剿 — ✅(X1+X2)
真死删 9/解构未用移除 10/有意保留 _ 前缀 1(归类表在提交与工蚁报告);
useResizableDrawer.baseWidth+widthRef 连带误锁断言随迁。

### R52 exhaustive-deps 7 条真修 — ✅(X2+Lead 尾款)
顺带修真 bug:loadMoreCalls 旧闭包按过期筛选拉取/exportCalls 按旧条数截断/
signalNodes 读取中态永不刷新;openCreate/copy 包 useCallback 使 quickActions
memo 复活。

### R53 死代码全家删除 — ✅(Lead)
指定刷新 scopedRefresh 状态+回调(WS 取代后零调用)+孤儿 import×2;
测试升级更强不变量:同步刷新通道绝迹(WS 单通道)。

### R54 withPageSizeParam 空转坐实修复 — ✅(b504f9d1,Lead)
- 债清记档的疑似 bug 裁决:区域壳「换页长写 size 进 URL」是空转实现(注释承诺
  补齐从未补)——换页长后刷新/分享回落默认页长。对齐页面版语义补齐+契约锁定。

**终态:lint 0 条/基线 0(守卫从记录仪表变真护栏);前端 1649/1650+后端 3681。**
### R55 类型层残留债四组三清 — ✅(a6e0ea87,Lead)
- DetailDrawer 取色函数双链/ExportDrawer 扁平 props 与 preflight 重复/
  ConnectionListControls columns 三组死链(类型+传参+构建+导入)五层齐清;
  runPreflight 依赖数组重建(删 BatchBar 假依赖+按请求体补六项)。
- ToolbarFilters×3 裁决:toolbarPropsContract 钉死的契约面=有意保留,非债。
- 已知债清单清零。

## 附章二:三板块五十轮续战(R56-R105,2026-11-19,用户令「MCP 全栈能力做强/体验拉满/50 轮」)

> 用户实报焦点:①下拉与列表无法展开收起/拉伸、名字看不全 ②扁平化不等于无高亮区分
> (属性定义/元数据/键值配置)③能力弱化(配置中心 group 检索)④MCP 板块信息要打通
> ⑤前后端全栈对标 ES 控制台。范式:斥候四路(A 布局/B 配置中心/C 高亮对标 ES 15 条
> /D 后端 8 缺口)→工蚁文件独占并行→Lead 收口门禁。

### R56 [CMP] MCP 页下拉可检索+全名可见 — ✅ 已落(2026-11-19,W1)
- 05 按 key 筛选 Select(多 key 翻页找不动)+04 签发表单角色 Select 各加
  showSearch+optionFilterProp;key Select 外包 Tooltip=title 完整
  `name（prefix）`(未选中不弹)。反向守卫:全页 showSearch 恰 2 处
  (短枚举不加=克制决策被测试钉死)。

### R57 [CMP] 截断无 title 三处补齐 — ✅ 已落(2026-11-19,W1)
- 信号链 main/sub、01 体检读数 4 格 value、04 检查器 mini 调用列表工具名——
  三处 ellipsis 原来悬停看不全;title 与显示同源表达式(mini 列表先拼
  toolLabel 再同用于两处,不会两套口径)。

### R58 [CMP] 密钥白名单单长 chip 拆分 — ✅ 已落(2026-11-19,W1)
- `allowedTools.join(' · ')` 一个 nowrap chip 挤窄看不全→逐工具 chip
  (flex-wrap 换行+每 chip title);反向守卫:全页禁 `allowedTools.join` 回潮。

### R59 [CMP] 配置中心分组检索下拉形态 — ✅ 已落(2026-11-19,W3)
- 用户点名「没有按 group 检索」:四层既有(左栏过滤/xns 索引/⌘K/命中 chips)
  之外补**显眼下拉**——工具区 Select showSearch(`按分组筛选配置`),选项=命名空间
  全分组+条数后缀,选中走 setActiveGroup 同链路(cc-group 深链/持久化全继承),
  选中态从 activeGroup 派生无第二状态源。关键取舍:选项不吃 entries 聚合
  (选中后聚合塌缩没法换组),改为全量加载时快照 namespaceGroups。

### R60 [CMP] 配置中心主列表三列排序 — ✅ 已落(2026-11-19,W3)
- dataId/group/format 列头 button+aria-sort 循环 升→降→默认序;
  纯函数 listSort.ts(字段白名单+nextListSort 循环);排序态进 URL
  cc-sort/cc-order(非法组合整个不认);行渲染与抽屉上/下一条同步吃排序视图。

### R61 [DET] README scope 默认值勘误 — ✅ 已落(2026-11-19,W3)
- 代码实况 `InfrastructureConfigCenterProperties#scope` 默认 ALL(2026-11-13
  用户确认),README 写 REGISTERED——改齐。同批顺带:三 README+QUICKSTART
  版本引用同步 2.0.101(对方 lane bump 后未同步的 2 红由 Lead 收口)。

### R62 [MCP] infra_platform_links.list 七参数强化 — ✅ 已落(2026-11-19,W2)
- 工具矩阵最弱一环(全量倾倒)补 keyword(三路子串)/environment/platformGroup
  精确过滤+pageNum/pageSize(默认20≤200)+sortBy 白名单四键+sortOrder;
  返回 records/total/totalReliable 分页形;REST 同为全量故 invoker 层内存
  过滤(几十行量级,注释写明千行下沉 SQL);completion 分家防跨工具串台;
  KNOWN_ARGUMENTS/inputSchema/docs/MCP.md 三同步;+13 Java 测。

### R63 [CMP] panelCellTone 色彩档 — ✅ 已落(2026-11-19,W5)
- 对标 ES typeTiers:判据已立色彩未立——numeric→--qh-primary+tabular、
  strong→主色+600、muted→tertiary、plain 零样式;守卫:只许仓内 token
  (禁 antd 调色板回潮)。

### R64 [CMP] 面板元信息三档层次 — ✅ 已落(2026-11-19,W5)
- 对标 ES MetaStrip:值 600+tabular-nums/单位与标签 tertiary 弱化——
  三档全在字号字重灰阶里做,不加底色块(扁平 v2 立法内)。

### R65 [CMP] .infra-dot 状态圆点 — ✅ 已落(2026-11-19,W5)
- 7px 四色 token 圆点(ok/warn/err/grey),WARN/ERROR 面板值前冗余色标
  (色盲不只靠文本色);OK 不画(色只留给需要提醒的态,与 stateType 同口径)。

### R66 [CMP] 04 密钥检查器拖宽 — ✅ 已落(2026-11-19,W4)
- minmax(280,360) 写死→CSS 变量 --mcp-inspector-w(默认320 钳260~560)+
  separator 手柄全套(role/tabIndex/aria 值域/键盘±8·Shift±24/Home 复位/
  双击复位/localStorage infra.mcp.inspectorWidth.v1 注册 prefsKeys);
  ≤1024 折叠档手柄藏;「列模板经变量下发不压媒体查询」纪律照抄 rail。

### R67 [CMP] 05 审计表九列列宽拖拽 — ✅ 已落(2026-11-19,W4)
- 九列逐列 --mcp-audit-col-1..9 变量(minmax(var,原上限) 保弹性),表头
  每格右缘调宽柄(真 span 进无障碍树,非伪元素):指针钳60~420/键盘±16·
  Shift±48/双击按列复位;整组 JSON 存 infra.mcp.auditColWidths.v1;
  ≤900 紧凑形态柄藏。尺度三柄(rail/检查器/审计列)同一键盘语言。

### R68 [CMP] 三列表 max-height 视口自适应 — ✅ 已落(2026-11-19,W4)
- 工具 420/客户端 380/密钥 620 三处死高→clamp(基础值,52vh~66vh,上限
  720~860):小屏零回退(宿主 606px 内高恰取基础值),大屏多给。

### R69 [CMP] 连接抽屉键灰值亮 — ✅ 已落(2026-11-19,W9)
- 对标 ES SettingsGrid:「一片灰」最重灾区——dt(键)secondary 灰、dd(值)
  主色+500 轻强调;扁平 v2 不做右对齐大改,只调色与字重(对标注释在案)。

### R70 [CMP] 连接抽屉机器值等宽 — ✅ 已落(2026-11-19,W9)
- Nacos 坐标/实例/Namespace ID/Group/Data ID/安全端点/账号摘要 7 处机器值
  包原生 code(--qh-mono);人读文本(Namespace 名称/格式/产品等)不裹;
  复制不加(两处已有完整 copy 链路,叠床架屋禁)。

### R71 [CMP] MCP 提示词参数徽标化 — ✅ 已落(2026-11-19,W8)
- 「参数:a(必填) · b」裸文本串→逐参数 SemanticTag:参数名 mono 等宽+
  必填 warning 档/可选 neutral 档(弃 error——缺参不报错只留占位符,档位
  重了读成错误)+title 说明缺参后果;反向守卫禁 join 形态回潮。

### R72 [CROSS] 02→04 签发预填打通 — ✅ 已落(2026-11-19,W8)
- 用户定位动线「看到工具→给它开 key」:02 工具详情卡「为此工具签发密钥」
  按钮(canIssue 门降隐对齐 03 先例)→切 04+openIssueFormForTool 预填
  allowedTools 收窄到该工具(最小权限起步)+编辑中先退编辑+焦点交接复用
  pendingStageFocus 模式;revealIssueForm 抽共用(原两份 rAF 段防第三份)。

### R73 [MCP] infra_connections.list healthState 多值化 — ✅ 已落(2026-11-19,W6)
- 单值→string|array 双形态,归一口径与 REST QueryNormalizer 逐条同款
  (trim→大写→四态白名单→去重保序);非法值 -32602 带原值+全集;
  R34「不做小写归一」旧判例按本轮指令反转(封闭枚举归一仍封闭),全仓
  4 处引用同步改写。

### R74 [MCP] infra_resources.search 补排序 — ✅ 已落(2026-11-19,W6)
- REST 侧实有 resourceOrderByOf 白名单(instanceCount/lastSeenAt/
  displayName)——MCP 侧补 sortBy+sortOrder 同集同款(-32602 带全集);
  不传默认 BM25 序不变;completion 三分家。

### R75 [MCP] infra_unified_search.search 补 offset — ✅ 已落(2026-11-19,W6)
- limit≤20 翻不了页→offset(默认0,窗口 offset+limit≤200 硬上限越界
  -32602 对齐连接侧超界拒绝判例——收敛等于把模型翻到的页换成另一页);
  越命中数=空分组(翻完≠出错);nextOffset 刻意不加(边界误导+破坏性
  变更,取舍写实进注释);mapper LIMIT 窗口化 SQL 零改动。

### 批一收口 — ✅(2026-11-19,Lead)
- 门禁:前端 **1679/1678+1跳**(基线1650,+29)、lint 0、tsc 0、样式预算
  8028→8102 上调(mcp-tools +36/detail-drawer +19/polish +12 构成注释在案);
  后端 **3709/0**(基线3681,+28)。mvn 一次过。
- 混线事故两起均被守卫咬住:①外进程抹掉 mcp.ts limit 映射行(apiParamMapping
  Contracts 红)Lead 复原;②对方 lane release bump 2.0.101 未同步 README
  (docsContracts 红)Lead 机械同步三 README+QUICKSTART。
- W4 遗留 lint 一条(exhaustive-deps)Lead 修:审计列常量块提升模块层
  (组件内数组字面量每渲染重建是病根)。

### R76 [REG] 36 图视觉回归 — ✅ PASS(2026-11-19,Lead)
- build+preview+design-review 全链:6 页×2 主题×3 视口零横向溢出;
  AI 审图 MCP 01 面无重叠无截断;「台账/条/刷新」三处疑似错字回源核实
  全为小字号误读,零真缺陷。

### R77 [REG] 操作回归 12/12 — ✅ PASS(2026-11-19,Lead)
- 首跑 10/12 两红(rail 键盘调宽 176→176/契约栏 Home now=undefined)——
  归因:Lead 起 CDP Chrome 忘带 --window-size,默认视口 764px ≤1024,
  两手柄按设计被媒体查询 display:none,focus() 落空 CDP 键事件到 body。
  带窗宽 1600 重开全过。**教训入档:探针前先核视口,「手柄不动」先查它在不在。**

### R78 [REG] MCP 一致性/a11y/perf 三探针 — ✅ PASS(2026-11-19,Lead)
- consistency 6/6(rail/信号带/KPI 三处同口径)/a11y 8/8(五工作台全过)/
  perf 首屏 478ms·切台 26-63ms·过滤 322ms。

### R79 [CMP] 抽屉折叠区计数徽标 tabular — ✅ 已落(2026-11-19,W10)
- .connection-drawer-fold-hint 补 font-variant-numeric:tabular-nums,
  四折叠区共用一类钉一处即齐;对标 ES CollapsePanel 计数徽标。

### R80 [CMP] 未设置/脱敏值弱化档 — ✅ 已落(2026-11-19,W10)
- 连接抽屉:CSS :has 反选(无复制钮=非真实值)opacity .55 零侵入;
  配置抽屉:逐行值 /^\*+$/ 判脱敏挂 is-masked 弱化——无新徽标无底色,
  克制档(对标 ES .sg-def;反向断言钉死「不许加徽标」)。

### R81 [CMP] 长标识软断行 — ✅ 已落(2026-11-19,W10)
- softBreak.ts 后瞻切段([._-] 处断,分隔符留前段尾)+dataId 列 <wbr>
  接线;config-center-row-dataid 撤 anywhere(禁词中撕裂 onsho/re);
  CSS 兜底 break-word。纯函数可单测,后续批可复用。

### R82 [CMP] 03 客户端矩阵渐进展开 — ✅ 已落(2026-11-19,W11)
- 默认 8 家+「显示全部 N 家/收起」;搜索变化重置回收起(残留展开量会
  让「搜出 2 家」看不出命中);选中项被渐进藏住时自动展开(选中变化触发
  而非渲染强制派生——避免「点收起又弹回」死结)。

### R83 [CMP] 05 筛选行两簇分组 — ✅ 已落(2026-11-19,W11)
- 簇A筛选(草稿徽标/关键字/key/时间窗/状态/耗时/清空)+簇B操作(实时/
  导出/复制摘要/刷新),role=group+aria-label 两簇;簇间语义边界竖线
  (--qh-border 实线档,区别于拖拽刻度 secondary);≤760 撤线防行首毛刺。

### R84 [CMP] 工具名软断行 — ✅ 已落(2026-11-19,W11)
- .mcp-tool-name anywhere→break-word:snake 名连字符是天然断点,
  break-word 优先断在既有断点,anywhere 连 config-cen/ter 式撕裂也放行。

### R85 [MCP] JSON-RPC 批量请求 — ✅ 已落(2026-11-19,W7)
- 2025-03-26 特性:数组体逐条递归复用单条链路(认证/配额/审计/resultType
  零改动——「一条调用一条审计」逐条成立,批量 2 项=2 条审计钉死);
  空数组→单条 -32600(回 [] 会被当批量成功);纯通知批→202;非法项
  独立报错不连坐;批量响应恒 200,配额超限落各项 error.data。

### R86 [MCP] 配置中心入资源面 — ✅ 已落(2026-11-19,W7+Lead 装配补线)
- 模板 infra://configs/{namespaceId}/{dataId}{?group}(真 RFC6570 可选参);
  read 走 getConfig 同一条守卫链(可见命名空间/group 白名单/脱敏零旁路),
  服务拒绝译 -32002;mime 按 format 映射。W7 交班缺口=自动装配仍 4 参,
  Lead 补 configCenterProvider 软注入 5 参(宿主未开配置中心时 read 诚实
  报未装配,与三中心软注入判例同款)。

### R87 [MCP] 审计查询工具 infra_mcp_admin.calls — ✅ 已落(2026-11-19,W7)
- 面向 ADMIN key(新 adminOnly 位,列表/执行双层读同一位,OPERATOR 执行层
  也拒);参数与 REST McpCallFilter 同源(keyId/window/status/minMs/keyword/
  limit≤200/offset≥0);复用 McpKeyService#calls 不复制判定;total=本页
  条数口径(存储 SPI 不支持全量计数,不编账本总数,truncated 表可能还有)。

### 批二收口 — ✅(2026-11-19,Lead)
- 前端(dfac1e91):tsc 0/lint 0/**1688 测全绿**(+9)/12 探针复跑全过/
  样式预算 8132≤8142;后端:全量 mvn 终验(装配补线后)。
- W7 三刀 21 例;descriptorsVisibleTo 顺带消除 visibleTools/ServerCard
  两处重复过滤;docs/MCP.md 同步(工具表/模板数 2→3/批量语义段)。

### R88 [CMP] 配置中心列表导出 CSV — ✅ 已落(2026-11-19,W12)
- visibleEntries memo 收口(渲染与导出同一份行集,排序+分组筛选所见即所导);
  RFC4180 最小转义(listExport.ts 纯函数 8 测);sizeBytes null 导空串不编 0;
  xns 模式导分组索引形态(不凑主列表列集);空列表导表头+toast 计数;
  复用 tableExport downloadText(BOM 已处理)。

### R89 [CMP] mark 命中高亮统一 — ✅ 已落(2026-11-19,W13)
- 实况:配置抽屉 mark 一直吃 UA 默认黄底零 CSS 规则,资源中心另语言——
  两处各说各话。tokens.ts 新增 mark-bg/mark-text 对(琥珀饱和底+深墨字,
  亮 14.1:1/暗 8.55:1〔R97 终审勘误,原记 9.0 为误差〕),npm run tokens 只增 6 行;两处 mark 同语言。

### R90 [CMP] 检索命中行柔底 — ✅ 已落(2026-11-19,W13)
- 配置抽屉命中行 is-hit(复用 filter 同一布尔不重算)warning-bg 柔底——
  与 mark 成「行柔底划范围+饱和块标词位」双层体系(对标 ES mft-hit)。

### R91 [DET] 配置列表空白记档钉住 — ✅ 核实非缺陷(2026-11-19,W13)
- CDP 几何实测三态(1440/1024/rail 收起):行容器右缘间距 0,「~400px 空白」
  =短 dataId 在 1fr 轨道内的自然留白(目录列表语言)。契约钉住三显式轨
  minmax(0,1fr) 160px 176px 不许退 auto/space-between——防后人被「看着空」
  带偏去改坏「列头定轨对齐」判例。

### R92 [DET] public 徽标两形态核实 — ✅ 核实非缺陷(2026-11-19,W13)
- 源码核实:列表行与抽屉渲染逐字同款;「绿 vs 灰」是 publicGroup 布尔
  正反两态,非同语义两渲染——不硬合并;契约钉住两处逐字同款。

### R93 [CMP] 空态三件套升级 — ✅ 已落(2026-11-19,W14)
- EmptyState 自绘:52px 柔光圆底(radial-gradient 全 token 派生零 hex)+
  主文案+hint 下一步+行动钮位;compact 档;暗色档光晕配比调整(同 token);
  资源定义空态手写副本收编进组件(反断言禁回潮)。

### 批三收口 — ✅(2026-11-19,Lead)
- tsc 0/lint 0/**1705 测全绿**(+17)/样式预算 8102→8169 上调(构成注释在案:
  config-center +23/resource-locator +12/polish +9/存量 +23)。
- AI 视觉审两条误报被 CDP 几何实测推翻(R91/R92)——「先实测再动手」判例:
  AI 审图结论只能当线索,不能当实据。

### R94 [CMP] 状态圆点消费点扩展 — ✅ 已落(2026-11-19,W15)
- Sources 图例+行内私有 dot 迁入 .infra-dot 通用件(scanTone 同源映射,
  私有族定义净删 11 行);连接验证历史连通性 SemanticTag 前加冗余色标圆点
  (connectivityTone 同源+aria-hidden)。零新样式。

### R95 [REG] 新交互面探针六条+旧探针假红根治 — ✅ 已落(2026-11-19,W16)
- 检查器柄/审计列柄(aria+CSS 变量双断言)/矩阵渐进两态/分组下拉在场/排序
  aria-sort 三态,全部 UI 路径切台;18/18 全过两轮稳定。
- 顺带根治旧探针 #6 状态累积假红(rail 宽度持久化跨轮净 -8 不复位,累计
  到钳制下限后永久红)——加 Home 复位对齐既有模式。**「探针自身也要无状态
  或自复位」判例入档。**

### R96 [REG] 兵蚁终审 R56-R93 — ✅ 终判「修后可发版」(2026-11-19)
- 无 P0:三套手柄边界/审计列×紧凑形态/R85 批量递归记账/R86 守卫零旁路/
  R87 adminOnly 三路拒/W12 转义/mark 双消费——逐项实查通过;三个反向断言
  实跑全锁死。
- P1×2(记档数字级):R89 暗色对比 9.0:1 失实(精算 8.55)/预算构成注释与
  numstat 不拢(毛增当净增+归属错批)。P2×1:批量共享 requestId 取舍未注。

### R97 [REG] 终审三发现全修 — ✅ 已落(2026-11-19,Lead)
- R89 数字双处勘正(tokens.ts 注释+台账,精算 8.55:1 远超 4.5 结论不变);
  预算构成注释重写为 git numstat 毛/净对口径(批一净71/批三净62+批二净26,
  与守卫 +74/+67 的差=trimEnd 口径差注明);handleBatch 补共享 context
  取舍注释(「一次 HTTP 请求一个 id」语义+未来批内序号路)。
- 连带:注释加长把最后 /* 推出守卫 800 字符窗口(预算理由守卫红)——压缩
  批三注释收回窗口,**「注释块也有窗口边界」新坑入档**。

### R98 [REG] 终视觉回归 — ✅ PASS(2026-11-19,Lead)
- 终局 build 后 design-review 36 图零横向溢出,manifest 几何断言全过。

### R99 [REG] 终操作回归 — ✅ 18/18(2026-11-19,Lead)
- 含 R95 新六探针;MCP 一致性 6/6 复跑同步过。

### R100 [REG] 后端点名复验 — ✅(2026-11-19,Lead)
- 终审注释级改动后 McpEndpointTests+McpProtocolSurfaceTest 60/0 绿。

### R101 [REG] 持久化回放探针 — ✅ PASS(2026-11-19,Lead)
- CDP 实测:种子 inspectorWidth=480/auditColWidths=[220,...]→整页重载→
  UI 切台→aria-valuenow 480/220 与 CSS 变量 220px 三点同步回放。

### R102 [REG] 终局全量门禁 — ✅(2026-11-19,Lead)
- 前端 **1707/1706+1跳**(战役净增 57 测:1650→1707)/lint 0/tsc 0/
  样式预算 8169 守卫绿;后端 **3730/0**(战役净增 49 测:3681→3730)。

### R103 [DET] 收官对账 — ✅ 50/50(2026-11-19)
- 附章二 R56-R103:42 落地+4 核实已有/非缺陷(R91/R92/兵蚁无发现维度的
  正面确认)+7 回归/终审轮;硬证据链:四批提交(f3b81876/dfac1e91/
  4653429f/终批)+36 图两轮视觉+18 探针两轮操作+一致性/a11y/perf/持久化
  回放四专项+兵蚁终审。
- 战役覆盖用户五诉求:拉伸/展开收起(R56/58/66/67/68/82)/高亮区分
  (R63-65/69-71/79-81/89-90/93-94)/group 检索(R59-60)/板块打通
  (R72+既有 R19)/全栈能力(R62/73-75/85-87)。
- 发版(2.0.102 起)留用户确认。

## 附章三:续战二批(R104-R112,2026-11-19 深夜,用户实报热修+继续令)

### R104 [用户实报] 配置列表分组列对齐根治 — ✅ 已落(2026-11-19,W19+用户截图)
- 用户红框实报「连对齐都没做到」:uat 406 文件/227 组下,分组列
  `.config-center-row-group` **零断行处理**(dataId 有软断行/size 有 nowrap,
  唯独分组列裸奔),160px 轨内 30 字符长组名被浏览器任意点撕裂,行高参差。
- 修:SoftBreakText 组件复用 softBreakPoints,六处接线(主列表分组/xns 行组名/
  ⌘K 组名×2+命名空间×2)+CSS break-word(禁 anywhere,dataId 同判例)。
- CDP 注入长组名实证:断点落连字符后(ta-hermes-data-coordinator-/svc)、
  行高齐、左缘齐三过。轨宽 160→188 裁决不做(188 仍必折,加宽连动两处定轨
  与 R91 契约,收益边际)。两条 AI 读出的工具栏/读数带基线疑似核实为幻觉
  (皆已 align-items:center)未追。
- ⚠教训:mock 只有 3 组,长组名病**真实数据量才暴露**——mock 补齐记档待后续。

### R105 [CMP] 04 密钥台账卡片/表格双视图 — ✅ 已落(2026-11-19,W17+Lead 登记)
- 长台账纵向扫描成本(一把 key 七行元素)→表格视图一屏扫完(七列紧凑行:
  名称·前缀/状态/角色/可写/工具数/最近使用/行尾操作);自绘 grid 零 antd
  Table 纪律;行点击=选中进检查器同链路;撤销收行尾末位保 is-danger;
  segmented 切换对齐 02 先例;键 infra.mcp.keyView.v1(Lead 补登记,契约
  双向钉住页面常量与注册表)。

### R106 [CMP] 05 审计表五列排序 — ✅ 已落(2026-11-19,W17)
- 时间/耗时/KEY/方法·工具/状态五列三态循环(升→降→默认序),对齐 R60
  nextListSort 语言;排序态并入 mcp.calls.filters 草稿 scope(消毒:旧载荷
  与脏值回落 null);同值时间倒序兜底;排序按钮与调宽柄(role=separator)
  键盘两路不串;↕↑↓ 符号对齐。

### R107 [CMP] 分类色三族 token+映射 — ✅ 已落(2026-11-19,W20)
- 对标 ES pill 五色档裁到三族(cyan/violet/purple,克制造型):亮色不透明
  淡底 AA 6.16/6.64/6.61,暗色提亮+低透明叠加 AA 5.53-6.63;SemanticTag
  扩八档;productFamilyTone(族名 31 进位 hash 稳定映射,16 产品三族铺满)/
  resourceTypeTone(12 类型显式三族分组)纯函数;分类色=身份与状态语义正交,
  生产红线不参与立法在注释。

### R108 [CMP] 分类色渲染接线五处 — ✅ 已落(2026-11-19,W21)
- 连接产品列 Tag→SemanticTag(HitSegments 命中链逐字保留；2026-12-03 起收编为
  HighlightText 字面模式——全站唯一 <mark> 渲染点)/抽屉标题同源
  tone/诊断展开区胶囊/资源类型列/资源产品列(跨页同 hash=同产品同色);
  infra-resource-kind 外壳保留(deadStyleSelectors 零容忍+字号 nowrap 兜底);
  三视图同源契约钉死单一 productFamilyTone。

### R109 [CMP] 抽屉 kv 行 dashed 质感 — ✅ 已落(2026-11-19,W20)
- .infrastructure-detail-list 行间 1px dashed(「行线归零」立法豁免注释:
  抽屉 kv 长列表缺节奏,ES SettingsGrid 同款;资源页 2px 紧凑变体 :not 排除)
  +dt/dd padding 呼吸感。

### R110 [CMP] 配置中心整组 diff 汇总 — ✅ 已落(2026-11-19,W19)
- 分组右键「整组对比…」:左右 ns(相邻环境推断纯函数)+进度可取消(epoch
  防慢回包覆盖)+KPI(相同/差异/仅左/仅右/失败)+逐文件结论±行数+行内查看
  复用既有 ConfigDiffDrawer 同链;请求量=2 清单+左存在文件数(3 路并发小池,
  模糊通配 504 前科);并集>30 截断黄条给真总数;逐文件失败隔离不连坐;
  groupDiff.ts 纯函数族 8 测。

### R111 [MCP] 游标分页 nextCursor — ✅ 已落(2026-11-19,W18)
- connections.list/resources.search 补 cursor(与 pageNum 互斥 -32602);
  URL-safe Base64 JSON,绑定 tool 防跨工具混用;sortBy 显式=键分页(复合
  (排序值,稳定键)大于过滤+pageSize+1 探测+50 页扫描上限如实返回);
  默认序=页码+末行稳定键掐头防重(漂移窗口如实注明,推荐带 sortBy);
  稳定键用 connectionId 非 displayName(qa/uat/prod 同名连接存在)。

### R112 [MCP] infra_config_center.get-configs 批量取原文 — ✅ 已落(2026-11-19,W18)
- dataIds 1~10(超限 -32602 带上限),逐项隔离失败(404/白名单拒落该项
  error 短码绝不连坐)+errors 计数;守卫逐项 getConfig 同链零旁路;
  配额=一次调用一条(上限 10 收敛变相绕限额风险,取舍在注释)。

### 续战二批收口 — ✅(2026-11-19,Lead)
- 门禁:前端 **1728/1727+1跳**(净+21)/lint 0/tsc 0/样式预算 8205≤8209;
  后端 **3745/0**(净+15)。
- 回归:36 图视觉零溢出/18 探针操作/一致性 6/6/a11y 全过/热修 CDP 注入实证。
- 连带修两件:①keyView 键 Lead 登记+契约双向钉住(「待注册」交接锚随迁);
  ②verify-original-goal 窗口 600→1000(get-configs 描述段把动作列表推出
  窗口——放宽容的是定位不是断言,判例入档)。

## 附章四:全链路对齐专项(R113-R114,2026-11-20,用户令「保证全链路对齐布局以及操作体验肉眼视觉感」)

### R113 [用户令] 读数带第四格与数字带对位 — ✅ 已落(2026-11-20,Lead)
- 全链路对齐审计器量测实证:配置中心读数带第四格「全部/登记」(词语,刻意
  15px)无行高,悬在 40px 数字带顶部——值基线比三个数字高 25px、标签跟着漂。
  **用户截图当日 AI 读出过这条、当时被误判幻觉(读数格 column 堆叠论),几何
  量测翻案——「AI 结论当线索不当实据」判例的第三次演出(这次是反向:幻觉
  判定本身也是结论,也要实测)。**
- 修:line-height 借 hero 档(40px)把词立在数字带中线;修后四格值底/中心/
  标签底三点全等(162.8/142.8/178.6);契约钉住行高。

### R114 [用户令] 全链路对齐审计器+六不变量归零 — ✅ 已落(2026-11-20,Lead)
- scripts/audit-alignment.mjs(CDP 几何量测,六页×MCP 三台×六不变量:同行
  控件中心/读数值基线/同表行高簇/表头内容列左缘/chip 高度/同栏标题左缘,
  容差判定可直接进 CI);npm run audit:alignment 注册+scripts/README.md
  生成器收录。
- 首跑 13 项:甄别出审计器自身两处判据缺陷(表格行跨单元格控件误当工具栏
  行×10/跨栏标题互比×2——修判据:tr/cell 排除+x 聚簇),余 1 项真发现即 R113。
- 终态:**0 项超差**(六页×六不变量容差内全过)+36 图视觉零溢出复测。
- 样式基线 8169→8211 随拍(构成注释:分类色+整组diff+双视图等契约锁定新规则)。
- 教训入档:**几何量测>截图 AI>人眼印象**——三者冲突时以量测为准;审计器
  判据自身也要被甄别(首跑 13 项里 12 项是审计器假阳性,「先信数据」不等于
  「不审仪器」)。

### R115 [DET] mock 补长组名——病类常驻回归视野 — ✅ 已落(2026-11-20,Lead)
- R104 教训的闭环:「mock 只有 3 组,长组名病真实数据量才暴露」——qa 命名空间
  补两条 20-30 字符组名条目(ta-hermes-data-coordinator-svc /
  onshore-commodity-futures),DOM 实证 5/3 个 <wbr> 分段全落连字符后;
  从此 design-review/probe/audit:alignment 每轮带着长组名跑。
- 全过:1729/1728+1跳/lint 0/36 图/18 探针/对齐 0 超差。
- ⚠坑:页面恢复持久化分组筛选会让「新数据没生效」假象——验 mock 先清
  localStorage 视图态。

## 附章五:续战三批·布局/高亮/group聚拢/打通/全栈(R116-R125,2026-11-20)

> 用户令同前(下拉列表无法展开收起拉伸/名字看不全/扁平化要高亮区分/group 检索/板块打通/全栈做强)。
> 战法:四斥候(布局/高亮/group+打通/后端)→七工蚁(W1-W7 文件独占)→Lead 收口三跨蚁遗留→兵蚁终审。

### R116 [布局] 下拉三件套+title 补齐 — ✅(W3/W4/W5)
- 连接中心六个筛选多选+资源中心四个+批量栏主 Provider:showSearch+optionFilterProp+
  popupMatchSelectWidth=false+maxTagPlaceholder(折叠 +N 悬浮列全已选值);短枚举刻意不动。
- SearchBox 建议项(三中心主搜共用):option 外层 title+弹宽 360→480——「名字看不全」
  最直接命中点。Sources 三处 title(来源名 title 内容错位修正:原先悬停显示扫描状态
  而非名字)+规则值/命中字段全值 title+契约栏头 title。
- diff 双抽屉 ns 下拉补 showSearch(同抽屉 Data ID 已有=双标修正)。

### R117 [布局] 收起/拉伸能力补齐 — ✅(W3)
- 连接批量栏(132px 常驻)收起钮:收起态 34px 一行摘要「已选 N 项」,勾选保持
  (会话级,刻意不落库);CDP 实测 226→34px。
- 资源详情面板 section 折叠(details/summary 键盘可达,记忆 infra.locator.sectionsCollapsed.v1);
  ExportDrawer/RefreshSourceDrawer/PlatformLinkEditModal 三抽屉接 useResizableDrawer
  (prefs 键 Lead 预登记防并行写冲突);RefreshSourceDrawer 来源结果 max-height 内滚。

### R118 [高亮] MCP/Sources 视觉区分接线 — ✅(W1/W4/W5)
- MCP 四处 JSON 块(示例调用/客户端配置/明文弹窗两段)接 jsonLineTokens 着色
  (复用 config-center 纯函数+infra-ddl-token-*,零新样式);审计排障包标签/值分色
  (标签 tertiary);密钥元数据告警档(到期≤7天/失败非零 is-warn);权限串/白名单 chip
  mono 锚点;scope 页签名/计数/写计数拆节点;check-grid 补 clamp 钳制滚动。
- Sources 契约/草稿 yml 接 classifyConfigLine 逐行着色(注释最弱/键 secondary/值
  primary,跨 feature import 该纯函数,其头注释预留的「待下沉」暂不动——surgical);
  规则字段 mono;规则 ≥5 条折叠为「N 条规则」摘要行。
- ⌘K 面板对象类型三族色(cyan/violet/purple)分组头+最近使用条目;资源详情抽屉
  resourceType 徽标接 resourceTypeTone(修同页双色);掩码占位 Text code。

### R119 [group] 主列表组聚拢呈现 — ✅(W2)
- 「按 group 检索」的最后一公里:检索六入口都在但主表纯平铺——默认序(=服务端
  分组聚集态)时按组渲染组头行(▾组名软断行+N 条+aria-expanded 折叠开关+「整组
  对比…」钮复用 GroupDiffDrawer 链);排序时自动退化平铺(排序语义优先,裁决在案);
  选组时不渲染组头(单组双标)。聚簇纯函数 clusterEntriesByGroup(保插入序/交错归并)。
- ⭐回炉判例:首版折叠只短路组首行(head 三元式)——折叠 DEFAULT_GROUP(5条)行数
  23→22 而非 18,**CDP 实测抓到、spec 源码存在性断言没抓住**;修=isGroupCollapsed
  按行自己的 group 查+非首行 `return null` 短路;spec 升级行为级归约(fake 12 组
  23 条,折叠断言 23-5=18)+防回潮 doesNotMatch。教训:**行为级断言>源码存在性断言**。
- mock 扩组:qa 9条5组→23条12组(大组/单条组/长名组),按组聚集重排;demo-backend
  补 /groups 路由(xns/⌘K 面板预览复活);flat-preview 同款路由 Lead 补。
- 探针实证:默认序 12 组头全渲染+「全部分组(12)」下拉+折叠链全过。

### R120 [打通] 四条跨板块动线+KeepAlive URL 重读架构修复 — ✅(W3/W4/W7/W1)
- 连接→配置文件:行右键菜单+详情抽屉 footer「查看配置文件」,VO 坐标(namespaceId/
  group/dataId)→ cc-ns/cc-group/cc-kw 深链,坐标缺不渲染(诚实降级)。
- Sources→连接:规则项「查连接」+来源行入口,goConnectionsFromSources 双轨
  (postMessage 白名单 CONNECTIONS+navigate 兜底)——旧「不做跳转」裁决被用户新令
  覆盖,注释改写+spec 钉住旧词零残留。
- 资源→MCP 工具:详情抽屉 footer「用 MCP 查询」→ /mcp?mcp-tool=infra_resources。
- ⭐架构级修复 KeepAlive URL 重读(W7):壳 KeepAlive(已访问页 display:none 常驻)
  下跨页跳转参数**二次进入全丢**(挂载懒初始化只读一次——连接↔资源存量链同病)。
  修=usePageUrlParamSync hook:hashchange 时若本页认领键集快照≠上次消费值且
  location.hash===本页路由键则重放(routeHash 守卫防隐藏页抢跑——连接/资源共享
  env/product 键名)。三页接入(连接 c-*/资源 12 键/配置 cc-*),键集-白名单契约
  双向钉死防漂移。
- ⭐W1 回炉判例:深链解析首版读 hash 内 query——与本仓 shim 铁律(query 落真实
  search,reactRouterShim.ts:75)错位:合法跳转(W3 shim navigate)读不到、hash 带
  query 壳路由失配回退连接页。修=解析源改 location.search+消费后清 search。
  教训:**新链路的 URL 契约必须先对齐 shim 路由形态再写解析**。
- MCP 页深链接收(mcp-tab/mcp-tool/mcp-key)补齐:五台此前零 URL 参数。

### R121 [全栈] MCP 工具面三新 action+schema 契约补齐 — ✅(W6)
- infra_mcp_admin.call-stats(聚合透传:byKey/byTool/byHour 服务端现成只差暴露,
  limit/offset 刻意不收指路 calls);infra_connections.verification-history(校验
  轨迹);infra_resources.sources(接入源描述符——「资源为何命中」的第一问)。
- inputSchema 写参数补齐(confirm/resourceKey/id/linkName/url/account/password/
  remark/sortNo 首次进 schema——模型此前看不到写动作必需参数必撞 -32602);
  overview 透传 tools[].inputSchema(前端 02 台参数定义表消费,字段未到不渲染)。
- mvn 3760/0(基线 3745+15);docs/MCP.md 三行同步(Lead)。

### 续战三批收口 — ✅(2026-11-20,Lead)
- 门禁:前端 **1800/1799+1跳**/tsc 0/lint 0;后端 **3760/0**;样式预算 8311 随拍
  (构成注释写明三页并行增量归属)。
- 回归:18 探针/对齐 0 超差/36 图/暗色 18 图白块率全过;CDP 新面五连验(组聚拢 12
  组头/折叠 23→18/KeepAlive 重放/批量栏 226→34/MCP 着色)。
- 兵蚁终审:见下。

## 附章五续:波2·凭据口径/名册/视觉对标/终审(R122-R126,2026-11-20)

> 用户追加三令:①「获取连接时更细维度的权限口径(最多查到连接串/账号,不提供密码)」
> ②「微信扁平化级别的质感,很多布局和按钮视觉不够」③「罗列的客户端不够全」+
> 四张 es mcp 实拍标杆图。战法:四图 AI 解析提炼设计语言→W8/W9 并行→W12/W11 串行
> (McpAccessPage 域排队)→兵蚁终审→W13 回炉。

### R122 [布局] MCP 同页双标补齐 — ✅(W8)
- 密钥表格视图两可压轨列拖宽(复用审计列柄几何+AUDIT_COL 边界常量,零第二套);
  02 台列表↔详情分栏拖拽(mcp-split-tools 照 ledger 范式 1fr 6px var(--w),
  320-860 双击复位 560,窄档手柄隐藏);xns 面板组行「对比」直达(复用相邻环境
  推断+setGroupDiff 链,ns<2 不渲染)。prefs 两键 Lead 登记(教训:任务书说
  「已登记」但 Lead 实际没写入=prefsAllowlist 红,登记必须落 Edit 才算数)。

### R123 [全栈] credentialScope 四档凭据口径 — ✅(W9,用户点名最高优先)
- McpCredentialScope 枚举:full(默认,存量零变化)/endpoint-account(连接串+账号,
  detailFields 置空+reveal/copy 清空)/endpoint(仅连接串)/meta(纯元数据零凭据)。
- 流转链:KeyRecord→McpAccessService.storePrincipal→Principal→Invoker 裁剪
  (list/refresh 两点+信封 credentialScope 回显)+**McpResourceReader 同裁**
  (W9 主动堵 resources/read 绕过口径的后门)+统一搜索结构性无凭据(测试钉住
  「往投影加凭据字段必须同步补裁」)。REST 签发/更新收参(非法 400 带四档全集)
  +key VO 回显;JDBC credential_scope 列+幂等 ALTER。
- keys 四工具:keys-list/get/rotate/revoke(adminOnly;rotate 明文只随本次响应
  一次,旧明文立即失效口径保留);26→31 列 JDBC 对账;schema 白名单并集⊇+
  六 action 精确全等双断言(放松方向没放走真缺口——终审核实)。
- ⭐判例:裁剪面盘点必须含 resources/read——只裁工具面,资源面就是后门。

### R124 [全栈] 客户端名册 8→23 家+口径消费 — ✅(W12)
- 新七家全 WebSearch 核实(Gemini CLI/Cline/Roo Code/Zed/Goose/Copilot Agent/
  JetBrains),宁可少而准(Continue/通义灵码未收);'ui' 新 snippet 形态
  (Cherry Studio/JetBrains=设置面板步骤卡而非代码块);zed/goose/copilot 三家
  片段特判;页面+CLI 双侧 id 集 deepEqual 守卫;渐进 8 家+显示全部不动。
- 前端口径消费五处:签发表单四档单选+动态说明/密钥卡徽标(非 full 才显示)
  /表格状态列/inspector 概览行(=full 也如实写)/编辑预填+模板签发继承。

### R125 [视觉] MCP 对标 es mcp 四图重塑 — ✅(W11)
- 标杆语言(四图 AI 解析):单强调色纪律/白底浅灰分层/编号-名称-计数导航/
  小节眉/pill 三级按钮/code 胶囊/选中竖线/统计大数字/复合行卡。
- 落地:rail 计数 tabular-nums+在线语义绿;01 台 pipeline 判定**已存在不复制**
  (mcp-signal-chain 页面注释明令唯一图形化表达,只强化字重);按钮三级 pill
  全站统一(polish.css 次档白底描边/危险红描边,圆角唯一令牌);权限码/调用
  工具串浅底胶囊(4px);密钥卡+工具行选中 2px 品牌竖条(**跟 F6 守卫 2px 不跟
  标杆 3px**——全仓单一语言优先);顺手修 vscode clientConfig servers 键。
- 探针实证:rail「02工具目录5 组/03客户端23 家/04密钥3 把」/竖线 rgb(11,107,95)
  /胶囊浅底 4px/次级按钮白底描边/显示全部后新七家在场。

### R126 [终审] 兵蚁终审+回炉 — ✅(兵蚁+W13+Lead)
- **P0 无**(凭据口径安全面五点逐核全过:rotate 明文仅一次/redacted 无哈希明文/
  reveal-copy 无旁路);P1×2+P2×2 全修:
  - P1-1 CSS 预算余量被吃光(W11 把 headroom 当缓冲,8359=8319+40 余量 0
    守卫退化)→Lead 基线一次到位 8359+约定「不得再动 headroom 吸收增量」;
  - P1-2 KeepAlive consumed 不随页面回写更新(特定序列跳转参数被静默吞)
    →W13 refreshConsumed 机制+三页回写点接入+对照双测,顺手修三处 TDZ;
  - P2-1 JDBC 补列静默吞→「列已存在」debug 其余 warn(读写整表失败的线索);
  - P2-2 组折叠跨 ns 残留→切 ns 清折叠态。
- ⭐终审判例:①「测试通过≠守卫活着」——预算守卫绿着但余量 0 已是记录器;
  ②hook 类修复的 spec 要钉「现状语义不破」对照用例(新旧双态都有测试)。

### 续战三批终态(波1+波2,R116-R126)
- 门禁:前端 **1809/1808+1跳**(净+80)/tsc 0/lint 0;后端 **3781/0**(净+36);
  样式预算 8359+40 余量;README 测试数下限 1700+→1800+ 随拍。
- 回归:18 探针/对齐 0 超差/36 图重拍/暗图 18 张零白块/CDP 十面实测
  (组聚拢 12 组头/折叠 23→18/批量栏 226→34/KeepAlive 重放/深链 search 形态/
  JSON·yml 着色/rail 计数/胶囊/竖线/口径表单)。
- 覆盖用户六令:布局(下拉三件套/收起/拉伸双标清零)/高亮(JSON·yml 着色+胶囊
  +告警档)/group 检索(组聚拢最后一公里)/打通(四动线+KeepAlive 架构修复)/
  全栈(credentialScope 四档+keys 四工具+三新 action+schema 契约)/质感
  (对标四图:pill 三级/编号计数导航/胶囊/竖线/单色纪律)。
- 未做留档(下批候选):客户端 Continue/通义灵码(形态不稳);流程条复刻
  (signal-chain 已承载);平台链接密度切换(低价值);资源页筛选 label 裸枚举
  (运维行话,刻意)。

## 附章六:波3·审计args/配置中心体验/单查/打通补全(R127-R130,2026-11-20)

> 斥候F 五节缺口盘点(全部带锚点)→三工蚁并行(W15 Java/W16 配置中心/W17 MCP+杂项)
> →Lead 收口(版本漂移+窗口判例三演)。

### R127 [全栈] 审计 argsDigest 全链+三 get 单查 — ✅(W15/W17)
- McpCallAudit 加 argsDigest:调用参数 JSON ≤512 字符(恰对齐 JDBC VARCHAR(512)),
  **脱敏先于截断**(敏感键 password/secret/token/apikey/authorization 分隔符归一
  匹配,值整值打码***/递归 Map+List——截断无论断哪都劈不出半截明文,结构性保证);
  成功/派发失败/参数层拒绝(-32602)三出口同档落档;存量恒 null 不伪造;JDBC 幂等
  ALTER(同 credential_scope 判例)。透出 REST /keys/calls+infra_mcp_admin.calls;
  前端排障包「调用参数」节(着色渲染+复制,JSON parse 失败原样降级,null 不渲染)。
- infra_connections.get/infra_resources.get/infra_platform_links.get 三单查
  (定位参数白名单,404→-32602 带原值回显;**connections.get 过 credentialScope
  裁剪=本批最重要断言**:endpoint-account 档 detailFields 空/揭示位清空)。
- mvn 3826/0(+29)。

### R128 [布局] 配置中心主列表 reveal+右键双菜单+xns 退出 — ✅(W16)
- reveal 每批 50(纯函数 revealListRows 三裁决:额度只数数据行/折叠组零额度/
  额度耗尽整组不出防孤头——组合态单测钉死);导出 CSV 仍吃未截断集(诚实导出)。
- 配置行右键四项(复制 Data ID/坐标/链接/在连接中心查此——useNavigate 直跳,
  CDP 真右键实测四项全在);组头行右键复用左栏同一条 Dropdown(工厂函数零新逻辑);
  坐标复制常驻(去 needle 条件);xns 行点击退出(修「点了没反应」假死);
  GroupDiffDrawer 只看差异开关(对齐单文件 onlyDiff 范式)。

### R129 [打通] 平台链接→连接+三 title — ✅(W17)
- goConnectionsFromPlatformLinks(env)(双轨 postMessage 白名单 CONNECTIONS);
  卡片「看该环境的连接」次级动作(无环境不渲染)。
- 资源页来源规则摘要 title/库表链接 Tooltip 恒表名/批量栏收起态 tooltip。

### R130 [Java] 配置中心 diff-group+search-content — ✅(W14)
- diff-group:严格同名配对三组清单(both/leftOnly/rightOnly)+真值计数+字典序前
  30 截断;不自动逐份 diff(指路 get-configs+diff)。
- search-content:按内容找配置(改密码/域名场景);keyword 子串大小写不敏感;
  命中只回坐标+行号+前后 40 字符(中文不劈裂);**密钥行只回坐标不回片段**
  (误脱敏代价=多点一次 get-config,漏脱敏代价=明文进模型上下文不可逆——方向
  性裁决);扫描上限 500 份+页护栏 10 页+命中超 pageSize 截断,单份失败计 errors
  不连坐。mvn 3797/0(+16)。

### 波3收口 — ✅(Lead)
- 版本漂移修复:发版 bump 漏改 QUICKSTART/README_EN(三文档 2.0.101 残留)——
  readmeNumbers 守卫连环红,grep -rln 全量清。
- 窗口判例三演:verify-original-goal 的 Arrays.asList 定位窗口 1000→1600
  (W14 新动作描述再次推出窗口;断言不变,放宽容的是定位)。
- 门禁终态:前端 **1827/1826+1跳**/tsc 0/lint 0;后端 **3826/0**(较波2 +45);
  18 探针/对齐 0 超差/36 图重拍/暗图零白块/CDP 抽验(右键四项真右键/xns 退出)。

## 附章七:波4·配置历史/窗口化/跨页视觉原语(R131-R134,2026-11-20)

> 斥候G 双证审计(36图 vs es mcp 标杆四图,图片+代码锚点双证)→W18/W19/斥候G
> 三路并行→W20 视觉收尾→Lead 顺手补 flat-preview 历史端点。

### R131 [全栈] 配置变更历史(诚实降级设计) — ✅(W18/W19)
- 数据面:NacosDataPlaneClient.listConfigHistory/getConfigHistoryContent(v1
  /cs/history 端点+MSE 签名链复用);**一切非 200/畸形响应→HISTORY_NOT_AVAILABLE
  统一降级,绝不伪造空列表**;服务层脱敏与 getConfig 完全同链(生产密钥行打码)。
- REST /history+/history-content(409+errorCode 映射);MCP list-history/get-history
  (不可用→结构化 available:false 而非报错——agent 可读);10 action 全只读。
- 前端:抽屉常驻「历史」钮(能力探测透明——藏钮会被误读「功能丢了」);内嵌面板
  (前 10+显示更多);历史版原文查看(头部 warning tag+返回当前版);409→诚实降级
  文案;防串台(换配置/关抽屉重置)。mvn 3847/0(+21)。
- Lead 补 flat-preview 两端点(合成三条历史,预览站可完整演示)。

### R132 [布局] 超大配置窗口化 — ✅(W19)
- >4000 行从「回退纯文本(检索/分色全灭)」改窗口化渲染:视口±200 行+spacer 撑高
  +passive scroll+rAF 合帧;逐行结构化照常(分色/JSON 四态);检索命中行号索引+
  ‹›跳转滚动到目标行;软换行超限停用(行高不均会让跳转失真,说明行交代);
  ≤4000 路径零改动(签名级断言钉死)。virtualizedLines 纯函数窗口计算可单测
  (复制非 import——run-tests 无扩展名补全,configLineTokenize 同判例)。

### R133 [视觉] 跨页原语收口(斥候G TOP5) — ✅(W20)
- .infra-code-chip 跨页原语(配方=mcp-card code)+五处套用(连接/资源名称列 strong
  一处两页/links URL/sources 标识与字段);主操作 primary 补位(Sources 重新读取;
  connections 刷新来源落快照横幅独立位——错误横幅避免双实心并排,裁决在案);
  环境徽标色表统一(links 四档对齐 connections 现值,**分类色三族保留**——用户令);
  connections 读数带格距 16→32 对齐;links 行卡化(muted 底+圆角+斑马撤除+密码
  深底降浅);资源页「已扫」金棕清理恒品牌色(警示色只剩结构漂移一个户主);
  mcp 总览台读数带(kpi-row 复用,5 工具组/13 动作)。
- 顺手修并行损伤:connectionsPageContract.test.ts 多余}(132 条测试全灭)复原。

### R134 [判例] 窗口四演+探针双坑 — ✅(Lead)
- verify-original-goal 窗口 1600→2400 四演(list-history/get-history 描述再推
  挤出;判据不变)。
- ⭐探针双坑:①antd Button 双字钮插入的是**零宽/特殊空格,\s 正则匹配不上**,
  锚选择器用 aria-expanded 特征比文本匹配稳;②heredoc 单引号里正则反斜杠
  **不需要双写**(双写变字面反斜杠匹配=静默失败)。
- 门禁终态:前端 **1857/1856+1跳**/tsc 0/lint 0;后端 **3847/0**(较波3 +21);
  18 探针/对齐 0 超差/36 图重拍/暗图零白块/CDP(code-chip 浅底 mono/links 行卡
  统一 6px/mcp 总览读数带/历史链 aria→面板→请求 200 全通)。

## 附章八:波5·口径做全/密码旁路封堵/协议严格合规/zcode 真机接入/交互尾巴(R135-R146,2026-11-20~21)

> 用户点名五件事:①下拉/列表展开收起+名字看不全 ②扁平化高亮区分 ③配置中心能力做强
> ④MCP 板块打通 ⑤凭据细粒度口径(连接串/账号可查、密码不透)+zcode 客户端接入。
> 五路斥候(19 条交互缺口/能力矩阵/G1-G8 口径缺口/zcode 实锤)→十一工蚁三波→
> Lead 真机 E2E 攻关。开工基线:前端 1873/1872+1跳·tsc 0·lint 0,后端 3847/0。

### R135 [侦察] 五路斥候+四道基线 — ✅(Lead)
- 斥候A 交互 19 条(P0×1/P1×6/P2×12):MCP 页漏网 chip/下拉(选项级截断无 title)、
  配置左栏 239 组全量平铺、资源页头多源弹层无检索无分批;正面清单确认 R55/R62/W3
  已覆盖多数面。斥候B 扁平高亮 9 处(RedisProbeDrawer 死类 .infra-mono P0/安全解析
  结果裸 dd/位置卡坐标无 mono 无复制/验证记录键值倒挂)。斥候C 配置中心能力矩阵
  (browse/diff 超开源控制台,弱在内容搜索只有 AI 渠道/历史无操作人/listeners 缺位)。
  斥候D 口径链 G1-G8(**G1 密码旁路实锤**:get-config 只对生产 ns 脱敏,受限档带
  infra:config:view 可读非生产 *_conn.properties 明文密码)。斥候E zcode 接入
  (**requestId 顶层污染实锤**:86 次 http 连接全灭;zcode 配置机制/桥/文档缺口)。

### R136 [口径] G2+G3+G4+G5 后端 — ✅(W-SCOPE,mvn 3871/0 +24)
- yml key 支持 credential-scope(McpProperties.Key+principalFromConfig,未知值 WARN
  回落 full);全局默认档 infrastructure.mcp.default-credential-scope(签发缺省跟走,
  PUT null=不改不被洗白);管理留档带口径(issue 记档/update 记改前→改后/rotate 记
  保留)+调用留档 credential_scope 快照列(建表+存量 ALTER 判例);overview 回
  defaultCredentialScope。mvn 3871/0。

### R137 [安全] G1 封堵+G6 回显+requestId 净化 — ✅(W-FACE,mvn 3885/0 +14)
- **G1:非 full 档一切命名空间配置内容过 ConfigSecretMasker**(get-config/get-configs/
  diff/get-history+资源面 configs 同一实现 maskedConfigContent);search-content 收紧为
  「key 名或整行含标记即 redacted」。G6:资源面 connections/session 补 credentialScope
  回显+工具描述「null 是无权看不是没有」。requestId 顶层剥除(zcode http 全灭根因,
  X-Request-Id 头保留)。SCOPE 交接行:audit() 补口径快照。

### R138 [配置中心-BE] search-content REST+listeners+历史操作人 — ✅(W-CFG-BE,mvn 3916/0 +31)
- search-content 下沉 ConfigContentSearcher(单一实现,MCP/REST 两面共享);REST
  GET /search-content(契约与前端逐字段对账);历史条目补 srcUser/srcIp/opType(解析
  层不再丢弃);listeners 全链(v1 /cs/listener GET 405→POST 重试/畸形→LISTENER_
  NOT_AVAILABLE 409 结构化降级/五字段命名漂移防御归一/条数护栏 1000)+MCP
  list-listeners;资源模板三句描述补口径语义。

### R139 [视觉] 连接/资源两域七刀 — ✅(W-CONN/W-RES,187/304 绿)
- 连接:RedisProbeDrawer 死类→code(P0);安全解析结果 renderSafeDetailValue 三件套
  (mono+复制+脱敏弱化);detail-grid tabular-nums+验证记录键灰值亮;验证记录>10 折叠
  (callsMini 范式)。资源:位置卡命名空间/Nacos 坐标 mono+复制钮(复制原始坐标值);
  资源名称 code 归一;页头多源弹层复用 sourcePickerView(检索+分批+与读数带同 state);
  位置行「查看配置」cc-* 深链(shim navigate 判例,零白名单扩列)。

### R140 [MCP页] 八项可读性+打通 — ✅(W-MCPPAGE,146 绿)
- P0 key 筛选 Select 选项 title+popup false;权限 chip title×2;角色 Select/check-grid/
  secret Modal min()/placeholder 精简;ESQ_MCP_* 残留三处清零;CLIENTS 加 zcode(契约
  测试双面对账);签发默认档读 overview(三道回落 full);审计 argsDigest 的
  connections connectionId/keyword 可点跳连接中心(双轨出口)。

### R141 [配置中心-FE] 内容搜索/监听者/导出/左栏 — ✅(W-CFG-FE×2,199 绿)
- 按坐标/按内容模式切换+ContentSearchPanel(命中高亮/密钥行仅坐标徽标/truncated/
  errors 诚实标注/点击坐标开抽屉);历史操作人列(全空不渲染);原文下载(历史态=旧版
  快照,dataId 双后缀防重复);左栏分组分批(30+显示更多);diff 候选>200 条余页并行;
  监听者面板(四态机/409 降级/空态诚实/与历史面板互斥+防串台)。

### R142 [桥+文档] 桥健壮+zcode 矩阵 — ✅(W-BRIDGE,13 绿)
- 桥 !response.ok 合成 -32603(带 HTTP 状态+body 片段)+AbortSignal.timeout(60s)
  (行为级实测:401→合成错误/挂起→超时);CLI CLIENTS 加 zcode(command 形态,
  process.execPath 真值);docs/MCP.md §6.1 zcode 小节(mcp.servers 嵌套形状/http 直连
  requestId 判例/Windows 绝对路径)+端口矛盾纠偏+「15 家」数字动态化。

### R143-R144 [协议] outputSchema/structuredContent 严格合规 — ✅(W-PROTO×2,mvn 3927/0 +11)
- **zcode 三关判例(2026-11-21 真机逐关实测)**:①tools/list 的 outputSchema 顶层必须
  type:"object"(oneOf 补 type,五工具一处助手收口);②声明 outputSchema 的工具
  tools/call 必须回 structuredContent(contentResult 单出口注入,与 text 同一 JSON);
  ③不变式:invoker 全分支返回 Map——refresh-single 回执包 {message},sources/
  list-namespaces/list-groups 包 {items,count},unified_search 包 {groups,count}
  (oneOf 变体 object 形守卫测试防复发);resultType 全 wire 剥除(白名单测试逐方法
  锁死,零外部消费方)。

### R145 [交互尾巴] P2 六项 — ✅(W-P2,定向全绿)
- SearchBox 弹层 maxWidth 钳制(antd6 类型不容回调,等价形态);CommandPalette 高度
  钳制(内联 maxHeight 胜 css,useResizableDrawer 不适配 top 有实证);平台链接分组
  AutoComplete popup false;诊断 Modal min();克隆清单 CSV 导出(RFC4180/所见即所导/
  截断注释行);ManualCopyDrawer 判定不改(prefs 键登记是 Lead 层动作+收益边际,实证
  理由在案)。

### R146 [zcode真机] E2E 全链打通 — ✅(Lead)
- 链路:demo-host(5602,mode=console)→CLI probe ok→裸 curl initialize 验 requestId
  已净→签 endpoint-account key→**session 回显口径活体双证**(受限 key=endpoint-
  account/yml demo-token=full)→桥级三连(initialize/通知静默/tools-call)→
  zcode config.json 写 infrastructure-stdio→headless 实例→**mcp.server.connected
  toolCount=6+直调 infra_session 报 endpoint-account**。
- ⭐三坑判例:①**bash+node -e 双层转义吞噬反斜杠**——`\v24.6.0` 成竖制表符,命令
  路径静默变废,zcode spawn 即死报「Connection closed」,与桥/协议/信任全无关;修法=
  脚本文件写配置+正斜杠路径(Windows node 全兼容)。②demo-host H2 重启丢 store key
  (UNAUTHORIZED 排障方向)。③刚重启快照未发布会炸 INTERNAL_ERROR(暖机连接 REST)。
- 遗留:产线 quotehub 仍跑旧版(requestId 污染)——**发布后 zcode 现有 http 条目
  `infrastructure` 将自动复活**,届时产线复验;zcode-e2e* key 均为 H2 内存态随停即失。

### Lead 顺手与收口
- McpPromptRegistry resultType 死行删+McpResourceReader 过期 javadoc 随迁(W-PROTO
  域外残留)。verify-original-goal 窗口 2400→3200 五演(list-listeners 描述段)。
  docs/MCP.md 工具行补 list-listeners(十一 action);双语 README console 数 1800+→
  1900+(EN 下限过低 108>100 守卫红)。demo-host pom 2.0.107 临时对齐已回退 2.0.100。
  stash@{0} 为 2026-11-17 历史会话遗留(config-center 6 文件,基提交是 HEAD 祖先),
  按纪律不动仅记档。
- 门禁终态:前端 **1914/1913+1跳**/tsc 0/lint 0;后端 **3927/0**(较波4 +80);
  zcode 真机 E2E 全链绿。50 文件 +3198/-354+9 新文件。

### R147 [兵蚁审查+三修] 波5全量变更终审 — ✅(Lead)
- 兵蚁六项裁决:①**P1 search-content 片段出口漏网**(G1 唯一残口:marker 集与
  ConfigSecretMasker 词汇不对齐,passwd/pwd/access_key= 行两头不认,40 字符片段带明文)
  →修=marker 并轨(passwd/pwd/credential[s]/authorization/api[-_]key/access[-_]key/
  private[-_]key 全列,连字符形态逐字列出)+invoker 传 principal 非 full 档 snippet 过
  脱敏器双保险(mask 幂等);回归=McpFaceHardeningTest 三份配置各验一 marker 全坐标化。
  ②③docs/README(先于兵蚁已修:list-listeners 文档行/双语 1800+→1900+,EN 下限低 108
  超 100 阈)。④P3 ALTER 幂等判定 MySQL「Duplicate column」大写 D 匹配不上→audit
  store 两处小写化再判(JdbcMcpKeyStore 同病属既有未动,记档)。⑤P3 内容检索无
  in-flight 抑制(纯性能,正确性无恙)→后置 backlog。⑥P3 调用留档 placeholder 撤掉
  requestId 提示但后端仍匹配→「工具/方法/IP/请求ID」恢复可见。
- 无恙域八点核过:G1 其余出口/startsWith 边界/审计存量库兼容/默认档不被洗白/防抖
  竞态/三工蚁接缝/resultType 残留/新 REST 权限与 409。

### R148-R151 [补缺四刀] 连接→MCP对称入口/diff开关/整组续页/in-flight抑制 — ✅(W1/W2/W3)
- R148 打通补全:连接行右键菜单「用 MCP 查询」(ConnectionTableRegion 行菜单+页面
  navigate('/mcp?mcp-tool=infra_connections'),资源页同款形态;Scout D 三链路 3/3 齐)。
- R149 diff 忽略空白/注释开关(全栈):引擎比较键归一(trim/#与//注释行 NUL 哨兵)消解
  在 mergeAdjacentReplacements 之前(防注释行与真实变更错配成 CHANGED),输出恒原文;
  REST /diff + MCP diff args 同名 ignoreWhitespace/ignoreComments(白名单+knownArguments
  登记,非法值 -32602);前端 ConfigDiffDrawer 双 toggle 独立常驻工具行(住 diff-head 会随
  「一致」视图消失的死锁判例)+effectiveDiff 重算+失败诚实回落。
- R150 整组对比 30 截断续页:buildGroupDiffPlan 加 offset 滑窗(向后兼容),GroupDiffDrawer
  「继续对比剩余 N 份」(comparedCount 为 offset 开新 epoch/在途防重/dataId 去重双保险/
  取消残留 pending 并入下轮兼恢复);KPI 恒全量真值,MCP diff-group 未动记档。
- R151 内容检索 in-flight 抑制:searchContent 加 signal 透传(axios 原生,与 60s timeout
  共存),effect cleanup abort——服务端压力层与渲染层 cancelled 双保险。
- 顺手:W1 新 spec 按 sourceTextConvention 补 stripComments(读 src+中文断言必须剥注释)。
- 门禁终态:前端 **1921/1920+1跳**/tsc 0/lint 0;后端 **3938/0**(+10)。
- 剩余用户门控:quotehub 发版后产线 zcode http 条目复活复验;发版 2.0.108 留用户令。

### 波6 [用户令「全栈能力做强/体验拉满/细粒度口径/资源中心极致」] 五斥候+十工蚁+兵蚁三修 — ✅(2026-11-21)

- **侦察纠偏三判**(五路斥候):①用户预设「无定时扫描」不成立——Scheduler+退避+stale
  三件套齐全,真缺口是**扫描零可视化**;②「细粒度口径」的 endpoint-account 档已落地且
  UX 完整,用户直觉的技术实质=**配置面旁路**(ConfigSecretMasker 固定正则 username/url/
  host 不打码,受限档 key 从配置原文读回连接串+账号);③客户端 24 家已全覆盖点名诸家,
  真缺口=install 不落盘+detect 只探 node。
- **W-SCOPE(P0 旁路封堵)**:ConfigSecretMasker 四档感知——full 零变化/endpoint-account
  留坐标+账号/endpoint 加打账号/meta 全遮坐标;补洞一=受限档 url 值内嵌凭据检测
  (?password= 与 scheme://user:pass@);补洞二=ro_ 只读豁免仅 full 档(受限档继续豁免即
  旁路);McpToolInvoker 四出口接线(maskConfigBodyIfRestricted/maskedConfigContent/
  maskedHistoryContent/search-content snippet),资源面 infra://configs 复用链自动同款;
  新 ConfigSecretMaskerScopeTests 10 例(三份配置×四档集合相等断言)。
- **W-MCP-A**:MCP 页三处硬分栏(01 总览/02 资源面↔提示词/03 客户端)补拖宽手柄全套
  (mcp-inspector-handle 范式:变量下发/双击复位/键盘±16/Shift±48/Home/记忆消毒/≤1024
  藏柄);资源模板 ≥3 折叠 details;**审计→带参重放链**(05 行「带参重试」→ mcp-args 深链
  →02 表单预填+打码值手补黄条+2000 截断百分号边界+hashchange 补吃 KeepAlive 同页深链+
  curl 命令出口)。
- **W-DRAWERS**:五弹层宽度记忆(4 抽屉接 useResizableDrawer+CopyDiagnosticsModal S/M/L
  三档);RedisProbe 探活结果 tone 分层+耗时 formatDuration 人话化。
- **W-CFG**:配置校验器(纯前端)——properties/yaml/json 三格式行级 lint(重复键/缺=/tab/
  parse 行号/尾逗号),行号槽三档标色+问题面板全量+点击跳转;校验关路径字节不动。
- **W-TITLE**:检索框 minWidth:180+flex 弹性封顶 420;建议项 title 全量口径。
- **W-LINK**:三 P0 断链——配置→资源(右键第五项,正反向对称)/Sources→资源(source=
  参数接收端已消费零降级)/裸路径收口走统一出口+from;postMessage 白名单补 /config-center、
  /sources、/mcp(判例注释写明用户令推翻 W3 不扩列);命令面板项侦察条件不成立诚实未做。
- **W-CLI**:install --write 真落盘——深度 upsert 合并(保留其他条目/顶层键)+时间戳备份
  (同秒撞名加序号)+损坏 JSON 拒写不猜测修复;detect 逐家探测 CLI 命令(JSON 带 cliFound,
  未安装 ✗ 不算错);HOME 重定向测试 9+旧 13 回归。
- **W-FACET**:资源中心四列漏斗(资源类型/产品/结构状态走 catalog-stats 全量口径,环境列
  诚实降级「基于当前页」聚合)——值分布+mini-bar 分类色 token+值内搜索+点选回写主筛选
  单口;勘误:目录状态列后端无筛选字段不可点筛,落结构状态列。
- **W-SCAN**:扫描态势可视化——四态徽标(与 SourcesPage.scanLabel 同词防双真相)+
  RelativeTime+覆盖读数带(失败源 errorCode Tooltip)+手动刷新快照回看(「本地快照·时间」
  口径,WS 事件面订阅零侵入);后端无退避下发字段不造倒计时。
- **W-JAVA-TOOLS**:infra_resources 五新只读 action(table-metadata/topic-config/
  consumer-group-detail/index-mapping/detail-panels)——service 直通零复制,-32602/
  -32003/-32603 错误码照搬 REST 对照表,R143 三关纪律,21 新例+钉数同步,后端全量绿。
- **兵蚁终审四 P2 全修+三 P3 顺手清**:①URL 空用户名形态(redis://:pass@)漏检→正则
  放宽补洞;②yaml 同级不同父重复键误报→已见键栈按父级指纹;③curl 重放单引号注入→
  POSIX 转义;④无 token --write 占位符落盘→诚实拒写非零退出;⑤scanSnapshot 键补登记
  (守卫盲区:注入式 storage 三正则全抓不到,记判例);⑥vscode 可安全合并却拒写→放开;
  ⑦-resizable 退役后两处注释陈尸→随迁。P3 记档两条:consolePopupWidthMemory 纯函数
  假覆盖(VITEST 逃生门全仓唯一,拆直测待后续)/ManualCopyDrawer·HotkeyPanel 100vw
  失守(不吃 .infrastructure-drawer 兜底,窄视口风险面窄记档)。
- Lead 收尾:prefsKeys 三键登记(overviewSplitWidth/surfaceSplitWidth/clientsSplitWidth)+
  FieldCopyDrawer 固定宽锁随迁(useResizableDrawer 判例)+mcpAccessPageContract:2318
  改约并回(-resizable 附加类退役,CSS 变量化直书原行)+docs/MCP.md 补 --write/detect 两段。
- 门禁终态:前端 **2002/2000+2跳 0 fail(+81)**/tsc 0/lint 0;后端 **3971/0(+33)**;CLI
  node --test 14/14。~42 文件。候发版随波5一并(2.0.108 已 bump,本批并入)。

### 发版执行手册(2.0.108 候令态,2026-11-21)

> 用户令「发布」即按序执行;令「跳过」则本手册作废、战役终态=本地全链路打通。

1. `cd infrastructure-spring-boot-starter && mvn clean deploy`(全量测试自带;thirdparty,
   deploy.repository.* 可 -D 覆盖)——发前自检四步已过(构建/BOOT-INF=0/类在 jar/readmeNumbers)。
2. nexus 核验:坐标 io/github/dengmeiluan/infrastructure/infrastructure-spring-boot-starter/
   2.0.108.RELEASE,字节 md5 与本地 target jar 比对;thirdparty 拒 redeploy(400=已发过)。
3. quotehub 仓:starter 依赖 2.0.107→2.0.108 → 按其发版流程(release.py/发版单)上产线。
4. 产线核验:两层解包嵌套 starter jar md5 ≡ nexus 字节链;入口 JS 版本串;
   `curl https://quotehub.innodealing.com/quotehub/infra-mcp`(GET 服务卡 200)。
5. **zcode 产线 http 条目复活复验**:重启 zcode 会话后看
   ~/.zcode/cli/log/zcode-*.jsonl 的 mcp.server.connected(条目 infrastructure,
   url=quotehub/infra-mcp?surface=compact,token=既有产线 key)——requestId 修复后
   应从「unrecognized key requestId」转 connected;失败则查 tools/list 的 outputSchema
   与 tools/call structuredContent 三关是否全过(本地已全绿,理论无余雷)。
6. 产线端到端:headless `node "C:\Program Files\ZCode\resources\glm\zcode.cjs" -p "调
   infrastructure 的 infra_session 报 name/credentialScope"`;有受限档产线 key 则加验
   密码不透(endpoint-account 档 detailFields 空/配置内容打码)。

### 波7 [用户令「全部做完全部升级/细粒度口径/资源中心极致/板块打通/支持更多客户端」] 五斥候+十二工蚁五子波+兵蚁两P3 — ✅(2026-11-21)

- **战法**:五路斥候并行(配置写路径/凭据升维/资源数据面/视觉残面/搜索打通,全部带 file:line 证据)
  →十二工蚁五子波(**Java 工蚁串行占 mvn 防共享 target 撞车**,前端/CLI 并行)→兵蚁终审(无P0/P1/P2,
  2×P3 Lead 顺手修)→Lead 收尾五刀+视觉审计甄别。
- **R152 [配置中心] 写路径四步走全栈(K1+K2F)**:NacosDataPlaneClient.publishConfig(casMd5 乐观锁,
  "false"→PUBLISH_CONFLICT/400→CAS 不支持 fail-closed 不裸发)+Service.publish(baseMd5 前置比对→
  生产命名空间默认拒[allow-publish-production 开关])+REST POST /publish(双权 infra:config:view+write
  /审计 digest 摘要 content 绝不进任何账)+GET /config **ETag 取码通道**(打码内容 md5≠原文 md5→发布
  恒冲突=fail-closed「没看到全文不许覆盖写」判例,三处注释钉住);前端 ConfigEditDrawer 四步(草稿仅
  组件内存不落盘[口令不进 sessionStorage 裁决]/校验门 error 阻断/diff 预览/受控确认+409 冲突态
  「重新拉取远端」草稿保留)+行菜单 5→7(编辑内容权限门+用 MCP 查询);request.ts opt-in rawResponse
  透传(ETag 头在信封解包后必丢的基建缺口)。
- **R153 [凭据口径] 字段级 allowlist+ns 作用域+试算面板全链(K3+K7+K8 出口)**:McpKeyFieldCatalog
  (23 键三族,parser safeFields 实测并集,密码类 400 拒绝——「以为控制了实际静默忽略」比报错更险)
  +McpCredentialPolicy(交集只收不放/两摘要按族归零/endpoint-account+[url] 即「只给连接串不给账号」
  =用户原话直达)+JdbcStore 两列(小写化 ALTER 判例)+scope-preview REST(全合成 fixture 复用同一
  applyTo/mask 代码,绝不读真实目录=签发人的 reveal 甲骨风险封死);invoker 四出口+连接三点+
  ResourceReader 全部换 policy(choke point 单点,兵蚁核过零散写)+ns 十处 action 前置判定+连接
  query.namespaces 求交下推(不后滤防 total 谎报);前端签发三件套(23 键勾选组/ns tags/试算面板)
  +回显三处(记录页签快照/calls 徽标/inspector 摘要)。
- **R154 [资源中心] 直方图+热力矩阵+收养审计+sourceIds 真接线(K4+K5)**:catalog-stats 扩
  environmentCounts(逻辑组表 string_to_array 聚合防投影表 unnest 超时红区,失败降级 null 诚实)+
  memberHistogram(六桶规模分布)+GET instance-type-matrix(实例×类型计数,authz 下推)+
  GET adoption-audit(跨源同源组 HAVING count(distinct source_key)>1 上限200 truncated+孤儿嫌疑
  三判据注释写死)+InfrastructureResourceQuery.sourceIds(**与授权 key 求交替换半连接**——
  内层 EXISTS 需 #{origin} 绑定走索引前缀,whereSql 拼不出的技术裁决,未授权 id 落空集 fail-closed
  不泄露全库 total);前端 MemberHistogramStrip(coverage-track 零新CSS)/InstanceTypeMatrixDrawer
  (HealthHeatGrid 克隆+行列合计+点格回写筛选)/AdoptionAuditDrawer(跨源组+孤儿+truncated 标注)
  /环境漏斗全量升级(契约⑧判据随迁「有全量则全量+标注」)/表结构 tab 接 panelCellTone(属性定义
  分层:主键 strong 对齐预览 infra-tag-key/类型 muted/长度 numeric)。
- **R155 [板块打通] 统一搜索 CONFIG 活桥+三对称动线(K9+K6+K8)**:**Lead 裁决 CONFIG 不进 doc 表
  不做迁移**——配置坐标在 Nacos 实时存在物化投影成本/一致性不划算,活桥=searchConfigObjects
  (listConfigs 坐标 only 零触内容,800ms 跨 ns 软预算,REST/MCP 同一份字节);GROUP_ORDER 插
  CONNECTION 后;三权门禁(invoker requireAnyViewPermission+REST @PreAuthorize 补 infra:config:view
  OR 分支);命令面板 CONFIG 分区(neutral 档,cc-kw 深链)/配置行「用 MCP 查询」/平台链接→MCP/
  审计→资源(ARG_LINK_RULES 泛化,infra_resources 的 resourceKey/keyword 可点跳资源页 q=)。
- **R156 [MCP 工具面] publish-config action+readOnly 如实(K8)**:六处接线(actions/描述/readOnly
  true→false/参数 content+baseMd5+confirm/outputSchema/KNOWN_ARGUMENTS)+四道门(requireWrite→
  infra:config:write→ns 检查→requireConfirm)+get-config/get-configs 回执加 **md5 字段**(MCP 面
  取码通道,与 REST ETag 同算法同值,测试等值断言钉住)+SENSITIVE_KEY_PARTS 加 content(publish
  全文绝不进 argsDigest)+McpAdminOverview isWriteAction 如实(漏标=「能改生产配置的入口」显示
  成只读)。
- **R157 [视觉交互] 全局小刀收敛(K6+K12+K5)**:option title 四 helper 族/ConfigDiffDrawer 两 Select
  popup+title/HotkeyPanel min(380px,100vw)/两 Modal 100vw 钳/copyDiag 拆直测(删 VITEST 逃生门
  假覆盖,P3 债清)/Sources 读数带收起(六页漏网补齐)/结构变体 Select popup+showSearch/**配置主列表
  列宽拖拽**(四轨变量化+三手柄键盘±8/Shift±24/Home/双击复位/96-480 钳制/≤1024 藏柄/持久化
  infra.config.colWidths.v1,1fr 列吸收余量,列左缘零漂移)。
- **R158 [CLI] codex TOML 段级 upsert(K11)**:write 拒写 8→7 家;整段替换保段外字节(注释/其他
  配置一字不动)/多行字符串在场一票拒(宁误拒不误写)/孤儿子表头拒/重复主头拒/无 token 拒/备份
  同秒加序号——fail-closed 边界六形态全配测试。
- **兵蚁两 P3 Lead 修**:①活桥翻页语义(取数改 offset+limit 条再切片,前几页 CONFIG 组连续,
  工具描述声明「活桥命中上限 20 条,翻尽该组为空≠全局翻尽」);②ConfigPublishAuditService 摘要
  口径注释(与 digestKeyword 是两种口径,「对不上」≠「被篡改」防后人误判)。
- **Lead 收尾判例**:①前端字段目录 13 键→**23 键对齐后端 FieldCatalog**(K7 先行版少 10 键=
  「后端可签面板勾不到」静默缺口;accessKey/accesskey 两 wire 键不能被大小写回退折叠→归一改
  **精确命中优先**+回退表首见优先);②CSS 基线 8414→8454 一次到位恢复余量 40(P1-1 判例复用,
  构成注释写明);③**AI 审图三页甄别——几何实测推翻「步骤带截断」幻觉**(四卡 sw==cw anyClip 全空,
  R91 判例三验;读数带基线/列头缺失等发现均与仪器/probe 矛盾=假阳性;mock 数据量少导致的右侧
  留白=真实数据自消类)。
- **门禁终态**:前端 **2059/2058+1跳 0 fail(+57)**/tsc 0/lint 0/CSS 8454≤上限;后端 **4071/0(+100)**;
  CLI node --test 18+13;probe 18/18;alignment 0 超差;pages-render 36/36;design-review 36 图+AI
  甄别。~91 文件 +5813/-348+25 新文件。**未 bump 未发版——2.0.108 候令态已含波5+6+7 三波**,
  发布按发版执行手册六步(含波7 新端点的产线核验项)。

### 波8 [用户令「全部做完全部升级/布局弹性/视觉分层/配置中心做强/MCP细粒度口径/板块打通/资源中心极致/支持更多客户端」+用户双红线「public 无条件禁写/生产默认禁写」] 六斥候+九工蚁 — 进行中(2026-11-21)

- **战法**:六路斥候并行(布局弹性/视觉分层/配置差距/凭据口径/资源极致/板块打通,全部 file:line
  证据)→并行组 A 四工蚁+Java 串行棒 B1→B4(共享 mvn target 防撞车)→兵蚁双路终审。
  ⚠️批间事故:首放五工蚁被用户插话取消,半成品落盘——第二批接手验证补完(A1 修 A2 报的 6 处红、
  B1 补 A3 报的客户端对账红);B2 二放撞使用限额被切断,SendMessage 恢复同 agent 接力。
- **R159 [布局弹性] 12 处全清**:两命名空间/环境下拉弹层放宽+option title(G1/G2,对比链路高频);
  折叠头坐标/阶段签/组名/SPI 接口名 title 族(C1/C4/R2/S1);资源主表类型/产品 Tag 补 title(R1,
  连接页判例对齐);批量栏 Provider 下拉放宽(C3);预检明细表 7 列接 useColumnWidths(C2,全站最后
  一张死宽表);分组标签列变量化+拖拽手柄+键盘调宽(P1);PLAT 页 usePageUrlParamSync 补齐(B4,
  第六页入线);SearchBox 弹层 480 定宽改 false(X1);动作列死宽改弹性(C5);ExportDrawer 裸 Tag
  收编+计数 tabular。**+28 测试**。
- **R160 [视觉分层] 类型色卡体系落地**:tokens.ts 四对类型色 token(string琥珀/number青/datetime
  紫/boolean紫红,亮暗成对,**复用既有语义不新造色相**)+polish.css `.infra-type-tag[data-tone]`
  五档单源+typeTone.ts 纯函数映射(类型=身份跨页恒同色,对标 ES mft-type 范式);P0 诊断 tone 丢弃
  修复(CopyDiagnosticsModal 键值两段+ok/bad/info 分色,纯文本导出不变);P0 扫描逐源状态色
  (infra-dot 族,失败 hint title);全局 tabular-nums 基线+裸 mark 兜底;ConnectionsPage 裸 Tag
  清零。**+14 测试,CSS 基线 8454→8554(一次到位,构成注释写明)**。
- **R161 [板块打通] Sources 入线+预填深链**:Sources 全站唯一零入线板块终结——`/sources?source=`
  深链(usePageUrlParamSync KeepAlive 重读+规则区初始展开);buildMcpQueryUrl 统一构造器(mcp-args
  编码闭环,连接页示范接线 connectionId 预填,配置/资源两消费点移交 B2/B3);from 往返环纯函数族
  (labelOfFrom 全覆盖钉死);健康带失败块「同环境资源检索」出线(B6,failedEnvironments 注入点
  留 B3);Sources 规则行「查资源」对称(B10);commandPaletteView 过时注释订正。**+25 测试**。
- **R162 [CLI] 名册 24→29**:Continue(~/.continue/config.yaml YAML 拒写)/Kilo Code(mcp 键可写)/
  Amazon Q CLI(~/.aws/amazonq/mcp.json stdio 桥)/Crush(crushrc Bash 语法拒写+官方 mcp add 命令
  片段)/Warp(url+headers 可写)——全部官方文档 URL 进代码注释(「没有官方出处不进清单」铁律);
  Aider 官方无 MCP 支持 fetch 实证不进。拒写 7→9。**CLI 33 绿(+2),前端名册 B1 对齐 29 家**。
- **R163 [MCP凭据] 旁路封堵+预设+临时口径+按连接覆盖(全栈)**:P0=restrictedConfigScope 谓词收紧
  `scope!=FULL||fieldAllowlist非空`(四处出口+片段出口同谓词,full+allowlist 排除 username 时配置
  原文该键打码);SCOPE_PRESETS 四档一键预设(仅连接串16键/连接串+账号21键/全量/meta,「非 full 档
  fieldVisible 恒 false」语义注释钉死)+激活态高亮;临时口径快捷签发(窄口径+7 天+到期提醒,不动
  schema);**scopeOverrides 按连接粒度覆盖全链**(JSON 列+match{productType|environment|
  connectionId}+fieldAllowlist+expiresAt,effective=基线∩命中 override **只收不放**,过期条目
  回基线,clock 注入;前端 override 编辑器+试算/inspector 透传;顺手修 api 层 asFields 对象形
  断点=试算面板连接行对照恒空);密码红线三道防线测试锁定(签发 400/目录不可勾/配置面打码)。
  顺手件:动作策略/参数定义表列宽拖拽+审计 keyName title+ARG_LINK_RULES 补 infra_config_center
  (审计 dataId 可点跳配置中心)。**后端 +18、前端 +11 测试**。
- **R164 [配置中心写侧闭环+用户双红线](全栈)**:用户双红线立法——**public 命名空间无条件禁写**
  (PUBLIC_WRITE_FORBIDDEN,判据三形态:namespaceId 空串/字面 public/显示名 public,**无任何开关
  可放行、优先级高于 allow-publish-production**;REST 403+MCP -32003 双面;前端 public ns 编辑/
  新建入口置灰+预判 Alert)+生产其他 ns 默认拒/开 true 放行语义保持复验。写侧闭环十件:①历史回滚
  (版本行「回滚到此版」write 权限门→seedDraft 复用 diff/校验/409/双红线四道闸,masked 走禁发
  兜底);②新建配置(baseMd5='CREATE' 哨兵跳 CAS 直发,casMd5=md5("") 防并发先建,远端已存在→409;
  public/生产默认禁建同红线);③发布审计可见(infra_config_publish_audit 内置表照 JdbcMcpCallAuditStore
  范式,SPI 账双写不动,operator 存 console 操作人,GET /publish-audit 只有 md5 摘要绝无原文,
  前端「发布记录」节);④Tab 插两空格不逃焦点;⑤InlineSearch 草稿检索;⑥格式化纯函数(properties
  排序/JSON 美化,yaml 如实不支持);⑦草稿保护确认弹层(changed 未发布);⑧生产/public 预判 Alert
  (writePrecheckNotice 纯函数,不再 403 撞了才知道);⑨单条多环境总览(逐环境 get 汇总有无/一致/
  md5 表,不可达如实标);⑩最近变更列(NacosConfigMetadata 扩 md5/mtime 防御性解析秒毫秒归一+
  第四轨列+lastModified 排序 null 恒最后)。红线测试矩阵 12+1 条(public×开关×REST/MCP 全拒/
  CREATE 同拒/生产复验/public 可读)。**后端 4089→4105(+16)、前端 +18**。批间事故:B2 二放撞
  使用限额切断,SendMessage 恢复同 agent 完成;误派 B2' 转向收移交件三件(xns token 化/mcp-args
  预填/chip title)。
- **R165 [资源中心定位/扫描/聚合极致](全栈)**:①keyset 分页前端接入(keysetCursorFor/advanceKeysetAnchor
  纯函数,连续下翻带末条 displayName cursor,跳页/排序/失败清锚回 offset,cursor 纯内存不进 URL,
  前后端互斥语义测试钉住);②排序白名单扩 memberCount+前端「成员数」列(**structureVariantCount 诚实
  裁决不做**——斥候情报「投影表已有列」不实,扩列需动迁移链路超锁,白名单注明);③nextAttemptAt 透传
  (侦察发现 scan_state 列+退避落库早已存在,只补 VO+前端「失败原因/下次尝试」同格,无值显示 - 不造
  倒计时);④**扫描计数一致性对账**(selectCountReconciliation 一条 GROUP BY+相关子查询,三元组入
  catalog-stats,前端「扫描对账」读数带+不一致来源行标红);⑤聚合准确度观测(unconfirmedShardCandidates
  上界口径注释明示+shardPatternCounts 分布,AdoptionAuditDrawer 不在锁内故页面侧渲染数据同源);
  ⑥catalog-stats 扩维三读数(typeCounts.physicalCount 零新查询补读/providerCounts/adoptedGroupTotal
  HAVING 计数);⑦**变体结构 diff**(structureDiff.ts 纯函数字段增删/类型变更/可空/备注差异+双选对比,
  A=当前变体零额外请求 B 独立拉取防竞态,类型值套色卡);⑧类型色卡三处接入(A2 移交);⑨MCP 预填
  buildMcpQueryUrl('infra_resources',{keyword})(A3 移交);⑩from 来源条(infra-resource-from-banner
  自有类,from 刻意不认领 URL 键集——对齐连接页先例:回写会抹掉 from,注释记录与构造端预期的收窄);
  ⑪健康带 failedEnvironments 注入点亮「同环境资源检索」出线(AUTH_FAILED/UNREACHABLE 与
  verificationTally 同口径)。**后端 4105→4110(+5)、前端 2142→2173(+31);CSS 8591 未调基线**。
- **R166 [资源元信息+统一搜索七类扩列](全栈,B4 主力+Lead 接力收尾)**:①RabbitMQ QUEUE/EXCHANGE
  元信息面板 provider(队列元信息 KV 表:类型/运行状态/消费者数/堆积三口径/持久化/自动删除/独占/
  参数;交换机绑定关系子表:目标/目标类型/Routing Key/绑定属性键;ALIYUN 无 API·SELF_HOSTED 无
  管理通道如实 SOURCE_DISABLED 不冒充);②ES ALIAS/DATA_STREAM 结构面(supports 扩三类型,
  ALIAS→别名指向索引行/DATA_STREAM→generation+backing_indices,`_cat` 白名单列取数);
  ③**统一搜索 RESOURCE 放行**——V19 迁移给 doc 表 RESOURCE 行物化 `source_keys` TEXT[](该逻辑组
  全部活跃位置所在 source_key 集,TEXT[] 而非单列=多源横跨是正常形态,单列必产生假阴性),检索侧
  `source_keys && 授权集` 数组求交=与资源主查询 TrustedLocationExists 等价行级过滤,**三不变量
  立法**(mapper XML `object_type not in` 兜底+authzSourceKeys null 行整段丢弃/判据链解析失败单组
  降级不连坐/单行丢弃而非组级裁决);④SOURCE/MCP_TOOL/MCP_KEY 三活桥扩列(searchableObjectTypes
  七组,权限门 resource-locator:view/mcp:overview 按类型下推,MCP_TOOL/MCP_KEY 是管理面元数据
  「看资源目录≠该看见有哪些接入凭据」);⑤命令面板七组登记+SOURCE 深链 `/sources?source=`+
  MCP 双深链 `?mcp-tool=`/`?mcp-key=`(paletteDeepLinkUrl 纯函数+组件双轨跳转);⑥类型色卡
  McpAccessPage 单点(工具详情参数定义表类型列 typeTagProps,与资源中心同源「类型=身份」)。
- **R167 [波8 接力收尾批](Lead,上一会话 R166 中途切断后接力)**:①修三处半成品编译红
  (InfrastructureAllowedLocation import 包名 provider→catalog/McpToolingTests 12+ 处 4 参 mock
  随 mapper 新签名补第 5 参 authzSourceKeys 三种形态/SearchFacetTests.RecordingMapper 手写实现
  补 5 参重写);②契约随迁两处(SavedViewTests 白名单 PLATFORM_LINK→RESOURCE+PLATFORM_LINK+
  SOURCE 三组·两权四组,InstancePanelTests 不支持靶子 ALIAS→TABLE——「ES 面板只认三类型」不变式
  不变);③**兵蚁双路终审 124 文件**:后端 47/前端 85,双 P0 零。P1×3 全修——REST 统一搜索门禁补
  第四权 `infra:mcp:overview`(K9 判例同款,MCP-only 用户被挡门外)/EnvOverviewDrawer 错误分流
  (CONFIG_NOT_FOUND→absent,其余→error+域码级短摘要 errorText 悬停,删双轨死 loading Skeleton,
  锚定 md5 未知不着色防全表误染 warning)/prefsKeys 补两键登记+守卫正则收编 TripleColWidths
  (scanSnapshot 同款漏网判例)。P2×6 修——restrictedConfigScope 补 override 启用谓词(保守打码,
  override 只收不放)/RabbitMQ 名字 URL 编码(appendVhost 同判例,`/` 队列名 404 根治)/
  SearchFacetTests 文案随迁(判据链缺席降级≠刻意不放行)/structureDiff JSDoc added·removed 对调
  (行为对注释反)/crossModuleNav 构造端 from 认领过时预期删/scopePolicyView 下标取组改
  find(key)。P2×1 误报关闭(命令面板七组 B4 已全备,兵蚁读 diff 减号侧误判现状)。P3×2 顺手清
  (ConnectionHealthBand 注释随迁/EnvOverview 派生注释)。
- **⭐R167 接力判例**:①**上下文耗尽切断的「进行中」批次,实盘完成度可能远超台账记录**——
  R166 台账标「进行中」六子项,实地盘点五项已完整落盘(含测试),真缺口只有两行前端+三处编译红;
  接力第一件事=逐子项核真落盘度,不做重复功;②**surefire fork 内测试间污染**——全量跑 GateTests
  三红(Mockito final class+UnfinishedStubbing 连锁),单类跑 15/15 绿,clean test 全量 4134/4134
  绿不复现;定性=flaky 污染非真红,以 clean 全量为准;③**兵蚁报告也要甄别**——P2-5「数组仍四组」
  是读 git diff 减号侧(HEAD 旧值)当现状的误报,与 R91「AI 审图幻觉几何实测推翻」同族:审查结论
  当线索,落 Edit 前先读工作树实态。
- **门禁终态(波8 全量)**:前端 **2174/2173+1跳 0 fail**/tsc 0/lint 0/CSS 8554≤上限;后端
  **4134/0(clean test)**;CLI node --test 33/33;pages-render 36/36;design-review 36 图
  (manifest 几何断言全过);alignment 六页×六不变量 0 超差;interactions 18/18。**未 bump 未
  发版——2.0.109 候令态含波5~波8 全量**。

### R168 [兵蚁双路终审·提交后复审] 问题清零批(2026-11-21)

- **Java 路终审**:双红线/凭据/fail-closed/Java8/回归/SQL 注入/审计面七维全过;**P1×1**——
  selectCountReconciliation SELECT 列表相关子查询引用非分组列 `c.catalog_origin=s.catalog_origin`
  (GROUP BY 无该列,PG 仅认主键 FD)→产线 PolarDB 必报 42803,扫描对账维上线即恒降级 null+每请求
  WARN,契约测试字符串断言与 mock mapper 均抓不到;**顺带翻出波7 同款遗留** selectOrphanSuspects
  (:175-199)——孤儿嫌疑读数自波7 起在 PG 上失败路径上(readRetry 外层无 catch 严重时 500)。
  修法一行=子查询条件改绑定常量 `#{origin}`(与外层 WHERE 等值不参与 GROUP BY 检查),两处语句注释
  补判例+契约测试渲染层(`c.catalog_origin = ?`)与源文层双锁防回潮。
- **前端路终审**:交互态/草稿保护链/双红线 UI/深链契约/视觉一致性/测试质量/CLI/文档漂移八维过
  (草稿保护=X/遮罩/ESC 全走 requestClose+changed 守卫;buildMcpQueryUrl 截断正则数学正确与实现
  同构;typeTone 单源两消费点;xns chips 6 处全 token 化暗色翻转成立);**P2×3**——①prefsKeys
  exportPreflightColWidths 文案「40–1200」与实际钳制 60–800(PANEL_COL_MIN/MAX)失真→文案改真值;
  ②生产 ns「新建」置灰但行右键「编辑内容」不置灰=同一红线两种入口强度→编辑项扩生产档 disabled
  +诚实 tooltip(开关状态前端不可见以实际为准,与 writePrecheckNotice 同律)两处注释互指;
  ③ExportDrawer 预检表手柄纯鼠标零键盘(同波三处新表两种标准)→useColumnWidths 加
  nudgeColumnWidth 纯函数+手柄 role=separator/tabIndex/aria 三件套+←→±8/Shift±24/Home 复位。
- **顺手两 P3**:requireScopeOverrides match 出现三键之外的键(如 tenant)静默忽略→改 400 报错
  写明合法三键(与 fieldAllowlist 未知字段同纪律);crush/goose/deepseek-runtime 前端 kind 统一
  「CLI 手动粘贴」诚实档(kilo/q-cli/warp 保持「CLI 可写入」,拒写族/可写族双向断言钉死)。
- **记档不做**:onOpenMcpQuery 死接线(下波 ConnectionsPage 解锁再删)/Sources 深链不清参(重放无害
  可预期)/审计快照计数形式(设计声明)/内置审计表 dataId 原文(与 SPI 摘要口径有意分叉已注释,非
  密码类不触红线)/V19 回填与 rebuild 聚合口径差(均不越权,delete-all+rebuild 既有模型固有)/
  copyOverrides 浅拷贝(既有判例)。
- **门禁终态**:后端 **4135/0(+1)**;前端 **2176/2175+1跳 0 fail(+2)**/tsc 0/lint 0。12 文件。
  ⭐判例:**PG 相关子查询 GROUP BY 红线**——子查询引用外层别名列必须进 GROUP BY 或改绑定常量;
  契约测试只断言 XML 字符串渲染,语义级 SQL 缺陷(42803)需真库或语义断言才抓得到,记入 backlog
  (H2 无 PG FD 语义差异=同 XML 双库行为分叉盲区)。

## 附章二十:波9·口径收口/布局弹性/配置中心做强/扁平双档语言/资源中心极致/名册 33 家(R169-R176,2026-11-21,用户令「继续还有很多值得优化的/全部做完全部升级/50轮/细粒度口径/板块打通/资源极致/更多客户端」)

**战法:五斥候(file:line 证据,S1 布局弹性 5 条/S2 扁平分层 14 条/S3 配置中心 12 条/S4 口径出口矩阵 31 路径+S5 资源+客户端 18 条)→三批工蚁(Java 串行 W-J1/J2/J3+前端并行 W-F1/F2a/F2b/F3/F4/F5/F6)→兵蚁终审→五重门禁。跳过项记档 backlog:DELETE 配置(宁缺毋滥)/Beta 灰度(与生产默认拒红线相抵)/源扫描历史趋势表+堆积趋势服务端采样(新表重,当口谨慎)/收藏系统(新表)/收养处置写动作+shardPattern 证据(涉 V20 迁移,V19 事故后当口谨慎待令)/SourcesPage 源行重扫(需 WS 跨页共享裁决)。**

- **R169 [发版前置] V19 定稿 DDL-only**:删存量回填段(对 185 万行 catalog 不分区段 UPDATE...GROUP BY 空闲库实测 >30s 必撞连接级 statement_timeout=5000 炸启动=2.0.109 首发事故根因)+文件头随迁判例(带数据回填的迁移上产线前必须真库 EXPLAIN ANALYZE;维护路径缺 SET LOCAL 超时豁免不得进启动链);存量 RESOURCE 行保持 NULL=fail-closed,判据由既有分区重算路径(索引友好相关子查询,XML 重算/upsert 两侧均已写 source_keys)自然补齐;契约反转锁——UnifiedSearchResourceGateTests 改断言「回填禁入启动迁移」+新增 recalcSqlCarriesTheSourceKeysBackfill 钉住重算侧承担回填。16/16 绿。⚠重发前置=删产线 history 手工 V19 行(checksum 63313319 按旧脚本算,已不匹配)。
- **R170 [MCP 口径收口] W-J1 六件**:①refresh 短路补 scopeOverrideCount==0(restrictedConfigScope 波8 判例对齐,full+override 的 key 三路径同口径);②argsDigest 敏感键词表并轨 ConfigSecretMasker.isSecretKey(基线单一事实源防两表漂移)+本地表兜住空格形态与 ro_ 豁免(审计串没有「经授权显示」动作);③Milvus 面板 WARN 日志去 baseUri 坐标;④RabbitMQ QUEUE arguments sanitize(凭据形态整码+超长截断);⑤detail/ 八 provider 类级「面板 VO 护栏」javadoc(加凭据字段必须同步评估口径);⑥CLI probe token 截 14→10 字符(仅留 infra_mcp_ 前缀)。13 测试类绿。
- **R171 [MCP 工具面扩列] W-J2 四新 action+sources 细节**:infra_resources 9→12(verify 存活探针双权/live-search 实时探测**非 prod 双层守卫** MCP 层 -32602+service 层兜底/console-link 人类可点链接仅 view);infra_connections 4→5(redis-key-probe 单 key EXISTS/TYPE/TTL,探针服务 setter 软注入未装配 -32003 明说);sources 信封扩 errorCode/nextAttemptAt/consecutiveFailures(VO 17 参全参构造+Lead 接线 sourceDescriptor 填充点,agent 能答「源为什么 FAILED/什么时候重试」);outputSchema 四变体+oneOf 标签随迁。+17 测试。
- **R172 [布局弹性] W-F1 五抽屉钳制+监听者三件**:五个 Config*Drawer 默认宽 min(Npx,100vw)(606px iframe 判例)+两确认 Modal 钳制;读数带 actions flex-wrap;ConfigListenersPanel reveal(10/步与 History 同值)+**md5 自动比对**(纯函数 listenerMd5,etag 面板自拉 epoch 防串台,不一致行警示档+未生效 N/M 汇总,基准缺席诚实降级不造对比)。
- **R173 [配置中心做强] W-F2a/b+Lead 接力九件**:①页面级**发布流水** ConfigPublishStreamDrawer(全库倒序/ns/组筛选/操作人本地过滤/加载更多,后端契约已钉零后端改动,md5 只短码);②**组×环境矩阵** GroupEnvMatrixDrawer(行=组内文件截 30/列=全 ns 基准◆最前/格=✓md5 短码或—/行尾五类结论/偏离格 onCompare(dataId,ns) 平移 openDiff 单文件对比,对不上退整组兜底;并发≤3 池+GROUP_DIFF_MAX_FILES=30 同纪律);③**整组导出**(无 zip 库裁决=逐文件串行下载 300ms+Popconfirm 清单预览+masked 内容文件头注释自报,json 不加头防破 parse);④**蓝本新建**(行右键「以此为蓝本→其它环境」,seed=现场重新 fetch 源环境原文**绝不用显示层 masked 内容**,fetch 回来仍 masked 走禁发兜底;create 分支补 setDraft(seedDraft)+表单初值读 target);⑤读数带 ns 切换器(rail 收起后免展开可切环境,与左栏同一函数单一事实源);⑥搜索框 300→弹性 220~420;⑦切 ns 保留同名组(快照可判);⑧单文件对比默认环境推断统一 suggestRightNamespace;⑨palette 最近使用扩 dataId 级(同键扩展零新 localStorage 键,打开抽屉即记账上限 8)。
- **R174 [扁平高亮分层·双档语言] W-F3/F4/F5 十六刀**:**凭据明文=警示档(--qh-warning 对)/掩码=降权档(opacity .55 对齐 .cc-val.is-masked)/账号=常显 bg-code** 三档语言全站一次收口(平台链接卡+连接抽屉临时显示区,与凭据 SemanticTag warning 同族「凭据=琥珀不用 error」);KV 值 tabular-nums+机器值键 mono(machineValueKeyOf 纯函数);位置卡 Region/实例/父级路径包 code(同卡坐标五种等宽归一);索引列名 code+唯一索引 SemanticTag info 三档;时间戳/md5 短码 mono 四面(历史/审计/总览/监听者);Sources 规则三元组键灰值亮倒挂修复(value=核对重点提亮);prefix 等宽 chip(卡片)+mono 档(表格,密度裁决);扫描空态收编 EmptyState;提示词参数 chip mono 兑现注释承诺(实态核实 CSS 容器级规则已在,斥候 JSX 字面误报判例再演)。**顺手真 bug**:ConnectionsPage palette RESOURCE 命中死键修复(二级动作落 no-op,补分支跳资源页 keyword 形态)。
- **R175 [资源中心极致] W-J3+W-F6 健康度过滤+面板矩阵**:**列表级位置健康过滤**全链——后端 locationHealth(大写四态 HEALTHY/DEGRADED/BLOCKED/UNKNOWN 与 V8 CHECK/连接 healthState 同源,未知值 400 不静默)LocationHealthExists EXISTS 半连接(与 TrustedLocationExists 同款绑定形态,只进 selectPage/keyset/count 三处无 GROUP BY 查询,刻意不进 suggest/stats/facet;组聚合=任一位置任一 published 记录命中即入选上近似,XML 注释声明)REST 白名单+MCP KNOWN_ARGUMENTS 双面;前端「更多筛选」弹层第五维多选(零新 CSS,复用 .infra-dot 四色档;URL 序列化 health 键双向收录+STALE_QUERY_KEYS 收录=换筛选即标旧结果;mock 同规则 uat=DEGRADED 列表详情同一真相)。**面板覆盖矩阵两硬缺口**:SCHEMA 面板(PG 系 pg_stat_user_tables 聚合+表体量子表,前端 SCHEMA 页签不再落 UNSUPPORTED;MySQL 系不点亮死页签=RDS/POLARDB 预留但不产出);INSTANCE 三家(Database=MySQL VERSION()+SHOW GLOBAL STATUS 精选/PG server_version+pg_stat_database 汇聚;Kafka=topic/分区/消费组三计数,**缺 broker 数不新造 describeCluster**;ES=索引/别名/数据流计数+详列行健康汇聚(**非 _cat/health 集群级判定,hint 声明**),缺 version/节点数=数据面白名单无此端点如实省略)。后端+17 测试+支持矩阵断言随迁 2。RabbitMQ/Milvus INSTANCE=backlog。
- **R176 [CLI 名册] 29→33 家**:GitHub Copilot CLI(~/.copilot/mcp-config.json,与 copilot-agent 两条路径不重复)/Amp(~/.config/amp/settings.json 字面键 amp.mcpServers——点号在键名内非嵌套,通用合并天然支持)/Droid(~/.factory/mcp.json)/Augment·Auggie(~/.augment/settings.json)——四家全可写,官方文档 URL 全进注释;CLI 35 绿,前端名册动态推导四处读数自动 33。
- **R177 [兵蚁双路终审+Lead 清零]**:Java 路无 P0——P1 V19 原地修订 checksum 风险=产线手工行(发版手册已列删除步骤,Migrator「只增不改」注释随迁言明 V19 首个判例);P2 LocationHealthExists 的 snapshot_record 侧无 data_id 索引(发版前真库 EXPLAIN 进手册,补索引须走 maintenance 路径不可进启动事务=V19 判例同款)/CLI keyPrefix 无前缀形态假设面(修=startsWith 检测,无 infra_mcp_ 前缀整个 ***,断言随迁);P3 Milvus 注释缩进归位。**前端路抓出波9 最大战果——P0×2 同根因:ETag 带引号(RFC 7232)与数据面 md5 裸值的跨通道比对未归一**:①编辑模式发布恒 409 真断裂(Controller ETag 下发带引号→前端 baseMd5 原样回传→service 比对不剥引号;「409 重新拉取」拿到的还是带引号=死循环;分层盲区=service 测试传裸值+前端契约只断言透传,闭环无人测)——修=service 层 stripPairedQuotes 归一一处全修(裸/带引号等价,单侧引号不剥 fail-closed)+带引号等价回归锁;②监听者 md5 自动比对全误报「未生效」+③组×环境矩阵全行误报「偏离」/短码首字符带引号——修=listenerMd5.normalizeMd5+groupExport.normalizeMatrixMd5 两比对层归一+跨通道用例三锁。P2 矩阵 cell 兜底(namespaces 动态变化防 TypeError 白屏)+P3 四件(过时注记/死防御/发布流水时间戳 mono/runExport shouldStop 取消对称)。⭐判例:**跨通道指纹比对必须归一形态**(HTTP 头语义 vs 数据面裸值;大小写+引号双归一),比对类纯函数的测试矩阵必须含「通道异形同值」用例——否则狼来了告警比没有告警更贵。
- **门禁终态(波9)**:后端 **4176/0(clean test,波8 4135→+41)**;前端 **2227/2228**(tsc 0/lint 0/CSS 8616 一次到位+40 余量);CLI **35/35**;pages-render **36/36**;alignment **0 超差**;interactions **18/18**;design-review 36 图。⚠2 红均归**并行 lane 在途**(connections.css calc 几何量双写+toolbarFiltersProps any——两文件均不在波9 工蚁锁内,connections.css mtime=收工前 4 分钟=对方活跃;共享树纪律不碰,提交显式路径剔除)。未 bump 未发版——2.0.109 候令态含波5~波9 全量。**发版前置三查**:①产线 history 手工 V19 行删除(checksum 63313319 已不匹配 DDL-only 脚本);②带 locationHealth 的 count/selectPage 真库 EXPLAIN ANALYZE(snapshot_record 侧无 data_id 索引,慢则 partial index 走 maintenance);③并行 lane 活动核 git log/jar mtime(deploy2 双执行者判例)。

### 波9 发版执行 2.0.110.RELEASE 上产线(2026-11-21 17:2x,用户令「全部提交全部发版」)——✅全链核验

**前置三查全过**:①产线 history 手工 V19 行已删(checksum 63313319 双条件 DELETE,history 顶=18,19 缺位待新应用);②LocationHealthExists 真库 EXPLAIN 实测 **20.3s(无索引,撞 5s timeout 兵蚁 P2-1 命中)→ CREATE INDEX CONCURRENTLY idx_infra_catalog_data_id(459s)+ANALYZE 后 264ms 降 77 倍**(计划反转:record 46 行小集合驱动新索引反查 catalog;运维前提已写进 XML 注释,大表建索引不进启动事务=V19 判例);③并行 lane 两倒退文件还原(connections.css calc 几何双写+toolbarFiltersProps any——10 分钟无活动+无注释无守卫随迁=倒退实验定性,还原后树净)。
**nexus**: mvn clean deploy 4176/4176 全绿→2.0.110.RELEASE 上架,三向 md5 a6f24e95 一致,BOOT-INF=0,jar 内 V19 去注释后零 UPDATE(「含 UPDATE」首验是注释文本假阳,去注释精查判例)。
**quotehub**: 隔离 clone@HEAD(ac7d389,对方 lane 已提交无在途)→clone 内 bump infra 2.0.100→2.0.110+commit→mvn -o package -DskipTests→QUOTEHUB_JAR_OVERRIDE+deploy2.py(守卫全过:console 入口 19 assets/两仓干净/契约绿/md5 双向 c2851749)→**V19 干净应用 41ms**(对比事故版 >30s 炸启动,DDL-only 修复彻底闭环)→Started 11.2s+health 200。
**产线核验**: 版本回读 20261121172247-095ae0c;外层 jar≡clone;**内嵌 infra 2.0.110≡nexus≡本地四向一致**;console/mcp-card 200。
**端到端**: MCP 服务卡匿名可见 infra_resources/infra_connections 注册;REST locationHealth 真查询两组实证(HEALTHY total=10200/BLOCKED+DEGRADED total=**10082 与 EXPLAIN rows 完全一致**;首查 500=索引统计刚生效瞬态复跑稳定);sources 三字段(errorCode/nextAttemptAt/consecutiveFailures)产线 308 源出参全在。⚠MCP key 实调未走:产线 admin status=0 被 isEnabled 拒(JWT 401,附章十一判例复现)且无在世 key——工具行为由 4176 单测(含 17 新 action 测试)+字节链保证。
**坑**: deploy2.py 在 python -I 下 UnicodeEncodeError(GBK 控制台+✓ 字符,-I 隔离吞 PYTHONIOENCODING)→`python -X utf8`;远端 bash 多行命令 repr 换行粘行→base64 通道。

## 附章二十一:波10·配置中心写路径补全/口径出口收口/资源数据面扩权/布局弹性+扁平高亮收官(R178-R188,2026-11-21,用户令「继续还有很多值得优化的/下拉列表展开收起拉伸/筛选名字看不全/扁平化高亮区分/配置中心能力弱/MCP细粒度口径/板块打通/资源极致/更多客户端」)

**战法:五斥候并行(S1 布局弹性 11 条/S2 扁平高亮 9 条/S3 配置中心能力 7 条/S4 口径出口 6 条/S5 资源+打通+客户端 21 条,共 54 条 file:line 证据)→三波工蚁(第一波 W-J1+W-F1/F2/F4 四并行→第二波 W-J2+W-F3→第三波 W-J3+Lead 反查接线)→兵蚁双路终审(Java 无 P0+P1×2/P2×10,前端无 P0+P1×4/P2×7+守卫缺口 6)→修复工蚁 W-F5/W-J4 全清 P1+P2 择优→Lead 清零跨工蚁遗留四件→五重门禁。**

- **R178 [配置中心] DELETE 配置全链六件套(W-J1+W-F3+Lead)**:数据面 NacosDataPlaneClient.deleteConfig(HTTP DELETE 共用 CONFIG_PATH+Spas 签名随行)→service 守卫链完整镜像 publish(public 两道红线拒删→requireVisibleNamespace→groupVisible→生产拒删**独立开关 allow-delete-production 刻意不复用发布开关——删除不可逆语义更重**)→REST POST /delete(双权+expectedMd5 引号归一比对+删后回读 404 校验兜底)→MCP delete-config(四道门禁镜像+expectedMd5 **MCP 面刻意必传**防误删,取码通道=get-config 回执 md5)→审计 op_type 列(ALTER try-catch 三方言消息命中判例逐字照 args_digest;旧行 NULL 读侧兜底 PUBLISH;6 参 recordPublish 保留兼容委托=starter 公开 API 不破坏宿主)→前端行菜单第九项+确认弹窗(坐标+md5 短码+「删错可从历史版恢复」+danger)。**TOCTOU 窗口 javadoc 诚实标注**(Nacos v1 DELETE 无 casMd5,「重读→比对→删→回读」闭合不了比对与删除间并发窗口;删后被并发重发如实报 DELETE_REJECTED 让人复核——fail-closed 不假成功)。锁外必要同步两件=ExceptionHandler 新码 HTTP 映射(409/403/502)+McpAdminOverview isWriteAction 补 delete-config(面板把删除入口标成只读比漏标更危险)。+38 测试。
- **R179 [口径] 出口收口五件(W-J2)**:①**platform_links account 四档裁剪**(list/get 双出口 scopedPlatformLink 同构副本:meta/endpoint 档 account=null——用户口径「最多查到连接串/账号」天花板封堵;endpoint-account 保留=口径语义;full 档零复制同实例;统一搜索 PLATFORM_LINK 分区投影结构性不含 url/account=无第二出口);②配置域异常文本收口(InfrastructureConfigCenterException 双参构造 message 恒=稳定码+initCause 保链;getSafeMessage 码即文案)——W-J1 delete 分支未动一行同步安全;③INTERNAL_ERROR 固定文案+requestId 对账(原通道无服务端日志→补 LOG.error 完整栈)+PARSE_ERROR 剥 Jackson originalMessage 只留行列位置(JsonLocation.toString 带 sourceRef=原始请求体,刻意不用);④argsDigest **值形态兜底打码**(键名未命中但值呈凭据形态——passwd=xxx 当关键词传入——整值 ***;键名+值形态双保险);⑤日志族脱敏 maskCredentialShaped(MySQL Access denied 'user'@'ip' 形态命中判例+Connection refused 不误伤判例)。+28 测试(四档矩阵断言 list/get 双出口)。
- **R180 [配置中心] 整组克隆+单文件导入+编辑器折行(W-F3)**:整组克隆=组菜单「克隆到…」→目标 ns Select(public/生产置灰同蓝本判据)+清单预览(截 30 同整组 diff 纪律)→**每份 seed=现场 fetch 源环境原文绝不用显示层 masked**(R173 判例)+目标 ETag 有则 CAS/404 则 CREATE 哨兵+并发≤3 池+失败不中断记 dataId+原因+汇总 notify(warning 档);单文件导入=file input 入草稿不直发(走既有校验器+diff+CAS 全链后端零改动);折行开关=infra.config.editWrap.v1 独立键(折行下行号槽收起——textarea 折行下行号无法与视觉行对齐,错位比缺席更误导)。发布流水 opType 列(DELETE 行琥珀警示档+title「删除动作(md5 是删除前内容摘要)」)。
- **R181 [资源] 数据面扩权三件(W-J3)**:RabbitMQ INSTANCE 面板(接口 default getOverview→GET /api/overview 白名单收窄 8 键嵌套拍平;NACOS-only/TDMQ fail-closed 判例复用);Milvus INSTANCE(**零新端点**=listCollectionsDetailed 聚合 collection 数/ΣrowCount/加载态分布,MAX_LOAD_STATE_SCAN=50 同 Kafka MAX_GROUP_ROWS 判例,超限 hint 如实);ES getClusterHealth(/_cluster/health 四键+GET / version 一键;**替换 buildInstance「连打 3 个 list 详列+最差索引冒充」**——集群级健康在手时 hint 升级为真集群判定,健康在手+详列空=空集群出 0 不出 WARN);Kafka describeClusterDetails(命名避让 Probe 侧同名;kafka-clients 3.1.2 controller() 实为 KafkaFuture&lt;Node&gt; javap 实证后修正;broker 数/控制器 ID/集群 ID 三条目值缺席整行不发)。支持矩阵终态:RabbitMQ/Milvus INSTANCE **点亮**,ES/Kafka 升级。+24 测试。
- **R182 [资源] 资源→连接反查 relatedConnections(W-J3+Lead)**:后端=InfrastructureConnectionSnapshotMapper.selectPublishedConnectionsBySourceKeys(join PUBLISHED 快照锁代际 V14 同判例+COALESCE(record_json->>'displayName',instance_name,data_id) V5 提升判例+走既有 idx_infra_connection_record_source 索引**零新表**)→ServiceImpl detail() 装配(mapper 未装配/查询降级 catch+WARN 返回 null 不拖垮 detail 主干,facetOrDegrade 同判例);**两态语义契约:null=反查不可得不渲染连接区/空数组=查过了确实没有显示「无关联连接」**(V14 resourceCount 同款);VO 仅 id/name/provider 无凭据字段(MCP 面序列化安全);MCP infra_resources.get outputSchema 顶层同步(反射对账测试抓出的强制同步点)。Lead 前端=详情抽屉位置区上方「关联连接」节(条目可点跳连接中心,name 作 keyword 与 MCP 审计 connectionId 跳转同形态;内联 flex 零新 CSS);spec 锚=resourceLocatorWave10Anchors 三态渲染+mock 三态演示数据。
- **R183 [布局弹性] 十刀(W-F1)**:资源详情「扫描状态」表 5 列+「结构对比」diff 表 4 列挂 defResizeProps(同抽屉 def/idx 表同款;defResizeProps 升级可选 currentWidth 参数=带键盘语义,旧调用零改动兼容);Sources 目录自绘表死轨道变量化+拖柄(--sources-dir-col-N 变量+JSON 持久化+钳 96-420+键盘;表头容器卸 aria-hidden——**focusable 柄藏 aria-hidden 是可达性禁区**,六个纯文本格各自 aria-hidden);资源「更多筛选」弹层 min(460px,calc(100vw-24px))+窄档 1×N;密钥排序 Select 补 value 受控;密钥表拖轨 2→4(状态/角色并入,旧 2 元载荷 length 校验整组回默认无迁移);回声 chips title+maxWidth 240;**检查器栏(第三硬分栏)可收起**(overviewDoctorCollapsed 键+展开按钮固定占矩阵卡下方 grid 位+状态零重置);排障包五组机器值 code 档(transport/origin/HTTP/UA/主机);源行重扫轻接线裁决=**不加与「查资源」行为全同的第二个按钮**(多按钮合一铁律),title 指路「落地后用工具栏刷新来源」。
- **R184 [扁平高亮] 七刀(W-F2)**:组×环境矩阵 dataId 复用 .cc-groupdiff-dataid mono+nsId 列头 mono(同字段两处已归档此处第三处断档收口);全环境总览环境列换 EnvTag(环境身份唯一口径,null=「待识别环境」测试档中性色信息量优于'—');Redis 探活端点 infra-code-chip(**裁决偏离任务字面**:裸 code 落 UA 默认等宽与全站 --qh-mono 漂移,套跨页原语才是「映射既有原语」);导出预检 dedup/counts strong 并入 polish.css:1416 tabular 基线组(两样口径病统一);LocatorHero 计数档(tabular+secondary 降权对齐 infra-source-filter-count 判例);内容检索头部读数+行号 tabular。
- **R185 [板块打通] 四刀+源行轻接线(W-F4+Lead)**:孤儿嫌疑行「去来源页」(buildSourcesUrl 存在两年唯一消费点=命令面板,一行接线即通);平台链接卡「看该环境的资源」第三口(resourceQueryFromConnection 复用+env 归一);矩阵热力格 onPickCell 双维下推(组件侧 onPickCell 在场优先/缺席降级 onPickType 旧挂载零改动;Lead 页面接线=**updateFilter('keyword',instanceName) 近似**——资源查询无实例维筛选键(instances 属连接查询),BM25 检索实例名近似「该实例上的这类资源」,notify 措辞诚实「实例名近似检索+类型筛选」);平台链接入线成环(buildPlatformLinksUrl(env)+?env= 懒初始化+可解除胶囊+大小写不敏感全等+ConnectionsPage 面板跳转带 env 成环)。
- **R186 [客户端] 四件(W-F4+Lead)**:**claude-desktop 死配置 P0 修复**(CLI jsonConfig 特判走 stdio 桥 process.execPath+BRIDGE_PATH 与 zcode 判例同构——GUI 应用拉子进程不查 PATH;console 面 clientConfig 同步特判+「JSON 不认注释粘贴前删注释行」差异点说明);**verify-local-mcp.mjs 端到端脚本**(probe→install zcode --write 隔离 HOME+cwd→读回校验→stdio 桥 initialize+tools/list 三帧验全链→清理;无 token 诚实 exit 2;GET 405/400 降级「端点在 GET 面不受支持」不 FAIL;最小假端点实跑 4/0 exit 0);拒写测试 7→9 家(jetbrains NO_CONFIG_FILE/local-node EXEC_SELF_CONFIG);桥路径口径三处注释(codex TOML/goose yaml/continue yaml:手动粘贴须改本机绝对路径,CLI --write 自动写)。
- **R187 [兵蚁终审+修复工蚁]**:Java 路无 P0——P1×2=①config-center 读四动作(list-configs/get-config/diff/search-content)域异常裸抛落固定文案丢稳定码(只给了 history/listeners)修=W-J4 四分支 configCenterFailureToRpc 收口+available:false 降级保持在前;②relatedConnections 直存引用修=条件 immutableCopy(null 语义保真)。P2 择优四件=deleteFailureToRpc 文案形态对齐 publish(code 恰现一次)/PARSE_ERROR 服务端留痕 LOG.warn(ListAppender 抓真日志断言)/反查降级 warn 脱敏对齐/生产打码恒冲突 javadoc(publish 同款段)。前端路无 P0——P1×4=①**克隆目标 fetch 失败裸覆盖**(catch 吞一切错误当 CREATE 哨兵跳过 CAS 无锁覆盖——目标环境 502/鉴权失败而配置其实存在时无锁覆盖)修=只 isConfigNotFound 当 CREATE,其余记「目标基准读取失败」,200 无 ETag 按「基准缺失」处理,publish 前判空守卫;②克隆 toast 风暴(getConfigContent 加 opt-in suppressGlobalError,克隆主用例全新目标环境每份弹全局警示最多 30 条);③Sources 柄嵌 aria-hidden(柄是 hidden 元素子节点=可聚焦零播报 axe 禁区)修=柄移出成兄弟节点+负向断言;④console claude-desktop 片段死配置(与 CLI 修复分裂)修=clientConfig 特判。P2×5=克隆 notify 移出 setState updater(StrictMode 双 toast)/矩阵 notify 措辞诚实化/mock group 通配(!group||→精确匹配 group??'')/def|·idx| 柄键盘死(不带 currentWidth 时 tabIndex+aria-valuenow 一起卸,不留死焦点;能算宽的 8 列补传)。
- **R188 [⭐⭐波10 最大判例:guardsBite Windows 句柄吃还原写=破坏残留三连]**:现象=前端全量跑完 2-7 红轮换(CONTRIBUTING.md GONE 态/toolbarFiltersProps any 态/ConnectionsPage changeFilter 态/api/mcp.ts limit 行删除态),单跑修复后再跑又留新一处。根因=guardsBite 的 finally `writeFileSync(file, original)` 字节级还原在 Windows 句柄竞争(杀软/索引/并行读者)下偶发 EUNKNOWN/EBUSY——**还原一旦失败=破坏永久留在工作区+下一轮「找不到破坏点」连锁红**。连带破案=①W-J1 README 权限串总数 12 误写成 8 被权限串元守卫咬住(守卫价值再实证——文档说小=宿主漏授=死页,K2F 刚 11→12);②19:58「倒退实验」误判——实为 guardsBite 破坏残留非并行 lane。修=**还原写重试兜底**(5 次×60ms 自旋,单次句柄失败不再永久留伤)+15 用例破坏态扫描器收尾验证 ALL_CLEAN。**判例:改写型测试的还原路径必须有句柄重试兜底(Windows);「无注释无守卫随迁的怪改动」先查改写型测试运行窗口再判并行 lane**。
- **门禁终态(波10)**:后端 **4274/0 clean**(4176→+98:R178+38/R179+28/R181+24/W-J4+8);前端 **2276/2275+1 既定 skip/0 红**(2246→+30,含两新 spec 组);tsc 0/lint 0;CLI **36/36**;pages-render **36/36**;alignment **0 超差**;interactions **18/18**;guardsBite 治本后 14/14;破坏残留扫描 ALL_CLEAN。未 bump 未发版——2.0.111 候令态含波10 全量。
- **跳过记档 backlog**:收养处置写动作+shardPattern 证据(涉 V20 迁移,V19 事故判例后待用户令);监听者 IP 反查(数据面支持度不确定);配置标签 appName/configTags;资源健康趋势(扫描快照落健康计数涉结构);客户端新候选(Sourcegraph Cody/Qwen CLI/通义灵码等——无官方出处核实不进册,宁少勿滥);Milvus INSTANCE rowCount 通道无上限(大库 O(N) 远程调用,复用轻量 l

## 附章八:产线连发与抖动卡顿攻坚(R135-R141,2026-11-20)

> 用户令链:发版产线→验证 MCP 全套→抖动三报→「事件触发无限抖动」→卡顿→搜索框宽度。
> 产线通道=quotehub 干净 clone@HEAD+QUOTEHUB_JAR_OVERRIDE+deploy2.py(守卫三道);
> 真账号通道=deng_test_x1;当日 2.0.103→107 五连发。

### R135 [发版] 2.0.103 上 nexus+产线 — ✅
三向 md5 一致(23f8fc9d..84d2)/BOOT-INF=0/懒 chunk 指纹实证;发版四文件清单
(pom/README/README_EN/QUICKSTART)+starter README=五处,漏一处即 readmeNumbers 红。

### R136 [P0] 抖动三报攻坚 — ✅(2.0.104/106 两轮)
- 三报:搜索框 focus/「全部分组」下拉/连接表列头;四环境 headless(本地/产线匿名/
  产线真账号/DPI1.25)全零几何复现。
- 2.0.104 防御双修:fit-content→inline-block(缩放态测量循环)+SearchBox 弹层
  maxHeight 340(翻转临界震荡)。
- ⭐2.0.106 终审:用户线索「这么大小窗口」破案——**三处 ResizeObserver 结构性
  反馈环**(量宽/高→setState→被量对象变→RO 再触发,窗口落滚动条临界带=无限互驱);
  scrollbar-gutter 稳视觉槽但 RO 对 1px 也派发,**滞回才是断点**(连接 measure 16px/
  资源 updateHeight 4px/update 16px)。

### R137 [perf] 卡顿实测+窗口化 — ✅(2.0.105)
CPU 6x 节流+交互流才现形(静息采样测不出——「高配机须节流」判例再验):连接表滚动
p95=54ms/max=3000ms、悬停 max=3963ms(Profile:antd 渲染 30%)。修=W22 窗口化
(renderWindow 下沉表组件,滑移只重渲表格子树;antd virtual 被仓内 2026-09-08 判例
否决;Ctrl+F 修为全页+窗外滑窗;80 行阈值)+W21(scrollbar-gutter 23 容器/transition
布局属性清 3 处禁回潮/chip 收窄 td/无限滚动 IO 哨兵)。修后 DOM 行 100+→21、
悬停 max -92%、滚动 max -62%。

### R138 [验证] MCP 全套产线打通 — ✅
VIEWER 谜团终审=**生产库配置漂移**(产线 JVM 连 quote_hub 库≠.env 的 dev 库;admin
生产库缺超管角色绑定;补一条 sys_user_role(1,1) 与 dev 对齐);**key.permissions
须签发时显式传**(allowedTools 只管工具面)。8 工具 21 action 真调全通(credentialScope
endpoint-account 生产裁剪实证 detailFields=0/diff-group 119-31-1/MSE history
available=true);测试 key 双 revoke 收尾。

### R139 [抢修] 资源检索 500 — ✅
用户实报「搜索框有问题/点了不变」=REST search 500 DATA_STORE_UNAVAILABLE。
根因=**ParadeDB BM25 索引 chunk 损坏**(invalid chunk style tag: 131;statement
timeout 打断 pdb 写入致半截 chunk)。诊断坑:count(*) 不解压=顺序扫描假绿;栈里
Mapper 名+USING bm25 才锁定。修=REINDEX 20.6s→9887 命中/REST+suggest 复活。

### R140 [UX] 搜索框宽度 — ✅(2.0.107)
用户真诉「很短输入文本看不全」:SearchBox 组件层保底 220px(此前 0 可被挤瞎)+
资源页 280(控件最密页);实测 1920:资源 280/连接 289/配置 300。

### R141 [判例] 本段六条 — ✅
①产线守卫链完备(deploy2 三道判据+守卫抓 WIP 是feature);②PixPin RGBA 图双视觉
模型稳定 400(转RGB/缩图偶过)——图读不出时按强线索直击;③探针嵌 key/嵌模板的
静默失败(旧 key/转义炸)都要从「输出空」反查;④Node fetch 解析 content[0].text
偶发 null——工具验证以 curl 手打为准;⑤refresh 端点 body 收空 query 非确认体;
⑥PG 抢修通道=服务器 .env 的 infrastructure.datasource.*+psycopg2 直连。

### 产线五连发终态
前端 1873/后端 3847;2.0.103(功能)/104(抖动防御)/105(卡顿窗口化)/106(RO 滞回
断环)/107(搜索框宽度)——全部 md5 字节链核验;MCP 全套/检索/宽度/抖动待用户终验。

### 波10 发版执行+大屏抖动热修+全维度回归(2026-11-21 22:2x~22:4x,用户令「必须发布后全维度全角落全细节回归」+插报「大屏抖动仍在,务必保证发布上去」)

**⭐发版前插报热修(用户 22:16 三实拍)**:大屏抖动未根治——配置中心工具栏三控件叠压重影(ns 下拉+搜索框+按钮边框穿插)+资源中心横滚条反馈环闪动(横滚出现→高度变→纵滚→宽度变循环,1986px 级大屏)。**2.0.106 只修了小窗临界带滞回,大屏环未断**;诊断=headless 五组合(2560@1x/1986@125%/2560@150% 有头+无头)全稳=默认态复现不了,用户态需特定条件(列宽临界/弹层开合/DPI)。**防御性三刀结构性断环**(不依赖复现):①资源表容器 scrollbar-gutter:stable(横滚条槽恒定,列宽测量↔容器高度互驱环断——2.0.106 滞回后第二道防线);②读数带外层 flex-wrap+row-gap(flex 无 wrap 溢出=子项压进负空间叠压的形态根治;actions 内层 W-F1 已 wrap 此为外层);③ns/分组 Select getPopupContainer 钉父级(弹层视口翻转临界横跳,2.0.104 maxHeight 同族)。新增 probe-jitter-w10.mjs 大屏抖动监测器(rAF 帧间几何 diff+CDP_PORT 可切有头真滚动条+DSF 参数);CSS 基线 8616→8688 一次到位。验证=有头 1986@1x+2560@150%+无头三组合全稳+探针 18/18+对齐 0 超差+前端 2276·0 红。提交 51fd0859。
**发版 2.0.112(2.0.111 被中断重跑占号废弃=跳号判例再演:首次 deploy 上传完成但输出管道被取消,重跑 400 拒收;nexus 2.0.111 全件在=事实成功;两次构建 jar 字节异(zip 时间戳)→拉 nexus 真源覆本地仓恢复三向)**:mvn clean deploy 4274/0 一次成功→nexus 三向 9fea43ab 一致+BOOT-INF=0+波10 类在 jar+抖动热修指纹(scrollbar-gutter/getPopupContainer 在 antd chunk);bump 89257064;quotehub 隔离 clone bump 2.0.112(2ccd736)构建→嵌套 starter md5≡nexus→deploy2 守卫全过→**产线 Started 12.2s+health 200+外层 b0f0e19a 双向一致**(22:37)。
**全维度回归矩阵(产线真调)**:
- ✅版本链:字节四向闭合(产线 jar 内嵌 infra 2.0.112≡nexus≡本地);⚠app.version 回读=dev(clone 构建未传 -Dquotehub.app.version 显示参数,功能无影响记档)
- ✅console 入口 200+**资产三方同 hash(index-DutaGuGp 本地=产线)**+抖动热修 CSS 产线生效铁证(.infra-resource-table .ant-table-content{scrollbar-gutter:stable}+.config-center-readout{flex-wrap:wrap} 逐字在)
- ✅MCP:握手 protocolVersion 2024-11-05;服务卡匿名 6 工具;**delete-config 在服务卡注册面**(描述含 delete-config/publish-config/list-listeners)
- ✅R184 反查:detail 出参 relatedConnections 真数据(bond_basic→es7_intl_conn+es_general_conn 两条 ALIYUN_MSE,join PUBLISHED 快照生产库真实命中);⚠首探脚本假报 ABSENT 判例再演(python get 默认值与 None 分支)
- ✅R181 面板:KAFKA_INSTANCE 产线真数据(**Broker 数 3/控制器 ID 159439/集群 ID tiUb…+波9 三计数保留**,describeCluster 只读元数据 hint);DB INSTANCE 4 sections 波9 面回归;RabbitMQ/Milvus INSTANCE 行 display None 存量数据行面板空回记档(连接存量 5+3 在,INSTANCE 行产出待扫描轮)
- ✅delete 权限门:无写权账号(deng_test_x1)POST /delete→403 拒之门外(最外层防线实证);public/生产红线分支由 4274 单测保证(零副作用原则不越权真试)
- ✅sources 三字段(errorCode/nextAttemptAt/consecutiveFailures)308 源在档;locationHealth BLOCKED total=10084(波9 10082 自然+2);connections 326/qa configs/统计 47742 基本面全通
- ✅panelSupported 能力位(detail capabilities 在)
- ⚠**unified-search REST 恒 500 DATA_STORE_UNAVAILABLE=共享 PolarDB IO 窒息存量环境病非发布回归**(铁证:22:30 时段 2.0.110 同症状 statement timeout 打在 search+扫描写入;同库同窗口 suggest/BM25/catalog-stats 轻查询全通;附章十七判例完整复现——库膨胀 8.8GB+业务负载,根治=VACUUM+负载治理挂账运维域)
- ⚠MCP key 实调未走(产线无在世 key,工具行为由 4274 单测+字节链保证——波9 同口径)

### 波10 热修二批·资源中心工具栏叠印根治+2.0.113 发版回归(2026-11-22 00:1x~00:4x,用户 00:18 发版后真机实拍插报)

**实报**:资源页工具栏「更多筛选」×「到链接」文字叠印重影+「跨源与孤儿」错位上浮(1920 级大屏,无弹层态)。
**根因链(几何实测复现闭环)**:locator-search 定宽 flex:0 0 380px(shrink=0)+上限 480px,与 2.0.107 SearchBox 保底提到 280px 失配——内容总宽≈530(matchMode 96+SearchBox 280+复制视图链接钮 138+gap×3)恒超容器,尾部 CopyViewLinkButton 溢出叠印右邻「更多筛选」(probe-toolbar-overlap 实测 copyOverlapsMore=true;修后 false)。
**修(1ba31fa4)**:内容自适应宽 flex:0 1 auto+上限 480→600(≥530 一行装下;2.0.107 提保底时没同步抬上限的失配补齐)+内部 wrap(窄档 640 既有语义上提基础态兜底,永不叠印)。实测终态:1904/2560/1280/1024 四视口 copyOverlapsMore 全 false+copyBtn right 与容器右缘严丝合缝+gap 10px。
**⭐诊断判例三则**:①Chrome 磁盘缓存吃旧 index.html(引用已消失旧 hash 资产→MIME text/html 假死白页)——全新 user-data-dir 零缓存 profile 一步到位;②?t= 误入 hash( #/route?t= )=未知路由回退连接页假绿(query 须放 hash 外);③flat-preview 旧进程/缓存态 serve 陈旧资产——量测脚本自起 flat-preview+跑完 SIGKILL 回收(照 verify-pages-render :76 模式)。
**新增 probe-toolbar-overlap.mjs**:叠压量测器(自起 preview+零缓存 profile+Network.setCacheDisabled+viewport 参数;scripts 索引已登记)。
**发版 2.0.113**:mvn deploy 4274/0 一次成功→nexus 三向 34ab1ee7+BOOT-INF=0+叠印修复指纹在 jar(index-B9FSe3jg.css 含 max-width:600px);bump 55376b1b;clone bump 113→嵌套 md5≡nexus→deploy2→**产线 Started 12.1s+health 200+外层 4defc4c4**(00:39)。
**产线回归**:console 资产同 hash 三方(index-B9FSe3jg=本地=nexus=产线)+**基础态修复规则产线逐字生效**(.locator-search{flex:0 1 auto;flex-wrap:wrap;max-width:600px;min-width:0}从产线 CSS 原样捞回)+窄档规则共存+MCP 握手 2024-11-05+console 200;树净+guardsBite 残留扫描 ALL_CLEAN+前端全量 0 红/探针 18/对齐 0 超差。待用户真机大屏终验。

### 波11 MCP 档内明细+统一搜索接线+配置回滚+布局残余清零(2026-11-22 08:0x~09:1x,用户令「MCP 细粒度权限(连接串/账号可见密码不可见)/板块信息打通/布局展开收起拉伸/全部拉满」;7 工蚁并行+Lead 修复轮)

- **R189 [MCP 口径] 档内明细语义(W1)**:detailFields 可见=**档允许族∩有效 allowlist**(full=全部/endpoint-account=坐标∪账号/endpoint=坐标/meta=空;allowlist 空=不额外收窄)——此前非 full 档 detailFields 无条件清空,「endpoint-account 档+勾 url/username 拿明细值」做不到;McpCredentialScope.allowedDetailFields 静态预计算+applyTo 按族裁剪(observedFieldNames 同口径)+McpCredentialPolicy 出口循环显式滤 isSecretField(密码运行期双保险=签发 400 外第四道)+fieldVisible 改「档族∩allowlist∩非密码」;四处出口(信封/get/refresh trimmed/ResourceReader)单参 applyTo 自动跟进零改动;scope-preview 试算 verdict 分「族外/清单内/清单外」同源跟进。
- **R190 [MCP 目录] endpoint 真实键补收(Lead)**:W1 落地后 McpToolingTests 旧断言(「EA 档 detailFields 置空」)红→按新语义改写后仍红(expected 2 but was 1)→根因=**fixture 键 endpoint 不在 McpKeyFieldCatalog 目录**(ENDPOINT_FIELDS 15 键只有 url/endpointHost…)→铁证 ServiceIntegrationConnectionParser:173 `properties.put("endpoint", endpoint.safeUrl)` 生产真实产出键→目录补收(15→16,全集 23→24)+前端 SCOPE_FIELD_GROUPS 同步(坐标组加 endpoint(端点))+前端 23 键对齐守卫立刻咬住再放行(守卫价值:前后端目录漂移当天抓)。**判例:测试 fixture 键名与生产 parser 键面冲突时以 parser 为准;给档族语义扩目录后,前端对齐断言/预设键数断言/后端键数断言三处同步改**。
- **R191 [MCP 打通] 统一搜索 RESOURCE/SOURCE 行级接线(W2)**:invoker:856-870 的 null 判据(「接线前放行=开后门」)终结——resolveResourceAuthz 判据链与 REST 面 QueryService **逐件同源**(类型门共用 searchableObjectTypes(principal.permissions)/AccessScope 复用 invoker 既有 resourceScope/解析链同 bean 同算法,两侧注释互相锚定);判据不可得→从下推白名单移除 RESOURCE/SOURCE 且继续传 null(fail-closed 不放大);SOURCE 走新 public 入口 searchSourceObjects 活桥(显式收授权集不吃宿主会话,与 CONFIG 活桥同纪律);工具 description+objectType schema 同步(「RESOURCE/SOURCE 按本 key 授权来源集行级过滤」)。
- **R192 [MCP 面板] scopeOverrides matchKey 五键(W3)**:productType/environment/connectionId+**tool/action**(wire 键与后端逐字一致);tool 值=Select 单选(选项与 allowedTools 白名单同源 overview.tools+判例三件套)/action 值=AutoComplete 自由输入(候选=各工具 actions 去重并集,提示性);空值进 draftMissing 保存闸+行内「该条目不会生效」;每条目「命中:工具=infra_connections」动态摘要;后端 matches() 五键等值比较+requireScopeOverrides 合法键 400 报文带全集(W1)+applyTo 重载传 tool/action 上下文(旧签名委托,现有调用点零变化——invoker 传上下文归下批)。
- **R193 [配置中心] 服务端一键回滚(W4)**:POST /config-center/rollback(双权+守卫链全复用 publish:public 两道红线/组白名单/生产同门 allow-publish-production 新 403 码 PRODUCTION_ROLLBACK_FORBIDDEN)→**直连 dataPlane.getConfigHistoryContent(刻意不走读链防脱敏 ****** 落库损坏原文,原文不经手前端往返)**→publishConfig CAS(casMd5=当前远端)→审计 op_type=ROLLBACK(安全扩枚举:读取面透传无硬编码 else-if,ROW_MAPPER 仅 NULL 兜底 PUBLISH)/reason_code=ROLLBACK_FROM_nid_<nid>;409 ROLLBACK_CONFLICT 新码;前端 rollbackConfig 契约函数+ConfigCenterPage 回滚直连(旧三跳 seedDraft 整段删,expectedMd5 取查看路径新留存 contentEtag,缺失如实降级不盲发)+失败四分类横幅;历史面板 md5 短码套 .infra-code-chip 跨页原语+时间戳 secondary。
- **R194 [布局] 配置中心域五件(W5)**:①克隆 ns Select 判例三件套补齐(popupMatchSelectWidth+option title+showSearch);②四处固定 maxHeight 补「展开」出口(⌘K palette 320→960 会话态选择后自动收复/克隆清单 160→480/校验面板 220→70vh 键 infra.config.contentIssuesExpanded.v1/编辑 diff-body 320→960 键 editDiffExpanded.v1);③**diff 左右列宽拖拽**(diffSplit.ts 共享模块:20-80 钳制/pointer 拖+键盘 ±4%/Shift±16%/Home 复位/双击 50:50/键 infra.config.diffSplit.v1 两抽屉共用;行号槽 44px 固定,--cc-diff-left/right 轨道变量化;**裁决偏差:GroupDiffDrawer 实为汇总表无四段 diff 行,同构视图=ConfigEditDrawer 对比预览**,手柄落 ConfigDiff+ConfigEdit 两处);④xns/palette 行信息分层(nsEnvTone 生产琥珀+600 与 EnvTag 同源判据 import,四应用点+tabular-nums);⑤回滚直连(见 R193)。prefsKeys 登记 3 新键。
- **R195 [布局] 跨页域四件(W6)**:①资源分布抽屉三列表(矩阵 460/同源组 380/孤儿 300)「展开全部/收起」+三键各自记忆(infra.locator.{matrix,auditGroups,auditOrphans}Expanded.v1,空清单不渲染钮);②横幅截断全文出口(ConsoleApp+ConnectionPageChrome 五横幅主文本挂原生 title,已有 Tooltip 的两条照补——它们给的是处置建议非行文全文;polish.css 未动);③平台链接分组折叠 localStorage 化(infra.platform-links.foldedGroups.v1 JSON 数组载荷容错回默认全展开,>4 组门槛/计数徽标系既有);④连接列机器值等宽档(connectionColumnRenderers 本地 machineValueKeyOf 判据注释回链 ResourceDetailPanels 原判例不跨 features import,instance/namespace/dataId 四格 .connection-cell-machine=mono+tabular-nums)。
- **R196 [资源页] 过滤器保存(W7)**:SavedView 域 connections→+resource-locator(V20 迁移 DROP+ADD chk_infra_saved_view_scope 真幂等不改 V13;codec 数组 6 维上限逐字取 DTO @Size+标量 5 维+**排序要编**(资源域排序是跨页服务端语义,与连接域「排序不编」取舍差异注释交代);service 域×类型一致性校验防「存了读不回」死行;controller 新 POST JSON 形态与资源搜索端点 infra:resource-locator:view 逐字同权,list/delete 两权之一粗门禁——**预言守卫「第二域出现时单权限串必须演进」本批兑现**);前端「常用视图」Dropdown 照连接域范式+urlFragment 交既有 parseLocatorQuery 反解(单一反解器)+与深链 query→replaceState 自动漫同步不打架;选型=资源页同构实现不抽取连接域 ToolbarFilters(提取必动它,hook 头注释链接判例),仅域无关纯逻辑出 savedViewNaming.ts 共享(connections re-export 保持旧 import 路径零测试改动)。
- **⭐Lead 修复轮三判例**:①**管道 tail 吃 mvn 退出码**——`mvn test 2>&1|tail` 后台任务 exit 0≠BUILD SUCCESS(全量门禁必须 grep "Tests run.*Failures" 汇总而非信 shell 退出码);②**mvn -o test 增量 stale 产物**——Edit 断言后复跑仍跑旧 class(报文还是旧文案),clean 强制重编才真;③**-Dtest=顶层套件类只跑容器自身 1 例**(嵌套类不展开,工蚁7 判例 Lead 亲验:`Tests run: 1` 假绿)——须全限定 `包名.外类$嵌套类`。
- **验证矩阵**:后端 clean 全量 **4317/4317 BUILD SUCCESS**(目录补键+断言五处修正后终态);前端全量 **2302/2301 过+1 skip 0 失败**+typecheck 0+eslint 0+build 10.08s(产物含 endpoint 键);W1 补跑关联引用方 219 绿/W2 86 绿/W4 后端 164+前端 289 绿/W7 后端 127 绿。改动面 63 文件(55 改+8 新)+Lead 修复 5 文件。发版与产线回归待用户令(2.0.114)。

### 波12 action 级白名单+npm 就绪+编辑器高亮+反查打通+资源标签(2026-11-22 09:3x~11:0x,用户令「继续」;5 工蚁并行+Lead 补刀)

- **R197 [MCP 白名单] action 级 allowedTools+上下文接线(R192 收口)**:条目两形态「infra_connections」=全 action/「infra_connections:get」=仅该 action——McpPrincipal.parseAllowedToolEntry 单点解析(取首冒号切分)+allowsAction 派发门(handler:拼错动作 -32602/合法不白名单 -32003 两码两事实,报文带全集+形态说明);工具门=条目工具段命中即过(action 条目=至少一动作可调,工具必须可见 tools/list);签发/PUT 校验 tool 名须在注册表+action 须在该工具 getActions 集合(非法 400);**invoker 上下文接线**:connections list/get/refresh(trimmed 复用通道穿透)传 (tool,action) 到 policy.applyTo——scopeOverrides 的 tool/action match 真正生效(端到端测试:get 只给 username+摘要归零/list 走基线);verification-history/redis-key-probe 无 applyTo 消费点如实不接线;前端 key 卡 chips 拆「工具·动作」两段+检查器按拆分后工具名 find(修复 action 条目永远 miss)。Mcp*Test 636 例绿+前端 158/158。
- **R198 [客户端] npm 发布就绪(候令 publish)**:mcp/package.json 去 private+files 白名单恰 5 件(18.9kB)+license Apache-2.0+repository/keywords;**tarball 安装冒烟测试**(npm pack→临时宿主 npm install tarball→.bin 链接 spawn 桥→假端点 initialize+tools/list+Bearer 透传;⭐坑=npm 11.5 对无 package.json 裸目录 install tarball「up to date」假成功 status 0 什么都不装——宿主目录先落最小 package.json);docs/MCP.md §6.0 npx 一键段(标未发布 404 候令)+两形态对照表+mcp/PUBLISH.md 发布手册(npm 包独立 semver 与 starter 2.0.x 解耦/unpublish 72h 窗);mcp 38/38 绿。
- **R199 [配置编辑器] overlay 语法高亮(零新依赖)**:textarea 透明文字+pre 分色垫底三层(EDITOR_LINE_HEIGHT 单源)——分词器单源复用查看侧 classifyConfigLine/configValueKind/jsonLineTokens 不复制第二套;渲染类名单独建 cce-*(⭐判例:查看器 .cc-key 锁作用域+infra-ddl-token-keyword 带 font-weight:600 **会变字宽**——overlay 类禁 font-weight/font-style/letter-spacing 一切变字宽属性,测试锁死);几何同源 editorSharedGeometry(wrap) 两态生成+滚动条宽度补偿(offsetWidth-clientWidth 动态右 padding,软换行折行点逐字符对齐)+ResizeObserver;**IME 红线**:compositionstart→overlay 隐藏+文字恢复不透明,compositionend 同 commit 落定无重影;校验问题行柔底(行号槽标色保留不双标);性能实测千行 properties 0.66ms/json 8.74ms 均<16ms,>2000 行降级不分色(问题行背景保留);零行为破坏(Tab/草稿/格式化/diff/校验门/CREATE 哨兵逐项自验)。样式基线 8688→8747(+25 实测一次到位)+README 测试数 2300+。
- **R200 [配置↔资源] 结构化反查**:GET /config-center/referencing-resources?namespaceId=&group=&dataId=&limit=(20 默认 50 收敛不 400)——授权 source_key IN 下推+**locationHealth 由 SQL 按行 dataId LEFT JOIN LATERAL PUBLISHED 快照取最坏态派生**(行上无此列);双权限裁决(viewAllowed=false→空+accessible:false 不 403);fail-closed:CatalogException→inaccessible/其它异常→errorCode 不 500;配置中心单独开门时 catalog 协作者 ObjectProvider 软注入诚实降级;前端 ConfigContentDrawer 第四互斥面板(引用资源:无权/空/失败三态诚实+行跳资源中心带 from)+右键第 11 项「查引用资源」(openConfig 后置位 panelRequest,行点击不激活)。后端 240 绿+前端 325 绿。
- **R201 [from 往返] 配置页返回条成环**:侦察证实资源→配置/连接→配置此前都不带 from——buildConfigCenterUrl 唯一构造器(cc-* 三键+from JSON)+parseConfigCenterFrom 消费端(坏 JSON/非法 path 丢弃,cc-* 深链互不受影响);ConfigCenterPage 页头「← 返回 来自XX」条(⭐**from 刻意不进 CONFIG_CENTER_URL_KEYS 认领集**——认领后首轮回写即抹掉,资源页同裁决);生产方接线:连接行菜单(from=连接中心)+Lead 补刀资源位置行「查看配置」(from=资源中心,RESOURCE_LOCATOR_PATH 常量非字面量)+监听者 appName 可点(c-q=应用名跳连接中心,IP 不点);跳转行为级断言往返闭合。
- **R202 [资源标签] V21 infra_resource_note**:纯 CREATE IF NOT EXISTS(V19 红线)——⭐判例:**infra-schema/ 是 MySQL 8 方言目录且已废弃**(V13 文件头+InfrastructureProperties 默认 locations=classpath:infra-schema-pg 写明)→V21 只建 PG 侧+新守卫「废弃目录不得再进新迁移」机械钉住;note 全链(getNote view 权/upsertNote view+config 双权与 verify/live-search 同族,operator 只从 SecurityContext 取签名无口子/trim 归一+超长 400);upsert ON CONFLICT **H2 不可执行**(SavedView 同墙)=测试拆「PK 撞重+UPDATE 半程」+XML 防漂移;detail 出参 ownerName/note(缺席 null)+MCP schema 同步义务兑现(infra_resources.get 补两属性——工蚁1 中途被 McpOutputSchemaTest 反射契约咬住,工蚁5 终态修复,**跨工蚁守卫咬合实证**);主表「负责人」列(默认显示 prefsOn 可关,存量用户 mergeTablePrefs 点亮钉住)+detail 面板「负责人/备注」分节(有 config 写权才显编辑钮,保存走 PUT+重拉 detail);GroupVO 批量 getByKeys 一次回填(查挂降级不拖垮列表)。
- **R203 [suggest] 结构化收窄**:/suggest 加可选 environments/productTypes(非法值 400 与主搜同语义+prod 门禁同款 403)——⭐判例:**null 归一空列表**(主搜 DTO 恒非 null 而 suggest 可选参数缺省是 null,不归一会把「不传过滤」误判 400,测试抓到后修复);旧三参接口 default 转发(20+ 调用点零改动);两参全缺 XML 省略过滤段**SQL 与收窄前逐字一致**(契约钉住);前端 SearchBox 零改动(fetcher 本就是 props 注入)——资源页调用点 fetcher 带过滤态,其它页不受影响。
- **Lead 补刀+判例**:资源→配置 from 接线(工蚁4 禁改域释放后 3 行补刀+契约测试;⭐**契约钉字面量锁与合法行为演进冲突=Lead 随迁改约**(resourceLocatorLayeringAndNav:71 旧调用形态断言随迁新 from 形态,判例同波6 ③);node:test 不得 import tsx 组件文件(带 JSX,node strip-types 不转换)——行为级断言换同判据纯函数(buildConfigCenterUrl↔parseConfigCenterFrom 往返),组件接线用源码契约断言。⭐surefire 包名通配 `-Dtest='io.github…mcp.*'` 报 No tests were executed(2.22.2 不支持包通配,波11 判例③补充:类名通配 Mcp*Test 或全限定嵌套类名)。
- **验证矩阵**:后端 clean 全量 **4376/4376 BUILD SUCCESS**(+59);前端全量 **2348/2347 过+1 skip 0 失败**(+46)+typecheck 0+build 8.30s;改动面 71 文件。发版 2.0.114+npm publish 候用户令。

### 波13 批量导入+灰度 beta+RocketMQ 面板+JSON 树+yml 细粒度+判死清单(2026-11-22 11:2x~13:0x,用户令「全部推进到不可优化再发布」;5 工蚁+兵蚁终审+修复工蚁)

- **R204 [配置中心] 批量导入闭环**:纯 input multiple(零上传库)+克隆 Modal 范式(目标 ns 三件套/group 覆写/清单预览探测 CREATE 哨兵 vs 覆盖 CAS+并发≤3+失败清单可复制+30 份上限);三道禁发门(校验 error 级/512K 截断/**脱敏导出件 # MASKED 头嗅探拦回灌**);守卫纯函数 configImport.ts 单源。17 测。
- **R205 [配置中心] 灰度 beta 发布全链**:⭐**Nacos v1 源码实核三事实**——①betaIps 走 **HTTP 请求头非表单参数**(写错=静默退化正式全量发布,最要害一条→数据面客户端接口 default 重载对非空白 betaIps 未覆写时 **fail-closed 抛 PUBLISH_REJECTED** 绝不静默丢);②普通发布不清 beta(生命周期=stopBeta DELETE 显式移除,挂账);③beta 存在时列表外 IP(含本 starter 服务端读)仍读正式旧内容→service 层 CAS 前置锁正式基线语义不变。守卫链(public 两道/组白名单/生产开关)REST+MCP 两路全复用;审计成功行 PUBLISH_BETA/失败行失败短码优先;前端编辑抽屉灰度区(IP tags IPv4 校验上限 20/发布钮两态/确认层文案区分)+发布流水「灰度」琥珀徽标;MCP schema+KNOWN_ARGUMENTS 白名单(拼错 betaIp -32602 防「以为在灰度」)。后端 20+前端 13 测。
- **R206 [资源中心] RocketMQ INSTANCE 面板**:零新数据面端点聚合(Registry productType→provider 一对一故收编扩类不另建)——实例/环境/来源/Topic 数/消费组数(mapper selectInstanceResourceCounts 目录活跃行 COUNT;0=WARN「深扫未覆盖或确无」不武断)/扫描健康(scan_state 最近态);section note「目录聚合面非集群实时」;聚合失败 fail-closed SOURCE_PARTIAL。前端零改动(通用渲染器+panelSupported 自动)。13 测。
- **R207 [资源中心] adoption-audit 翻页**:offset 参数+LIMIT 上限+1 OFFSET+双键稳定排序+nextOffset(truncated ? offset+200 : null,R111 nextCursor 判例 offset 同构);前端 accumulateAdoptionAudit 纯函数(logicalKey 去重防跨请求漂移重页)+「加载更多」钮(旧后端无 nextOffset 静态截断标注兜底)。修复工蚁补**会话序号 ref**(audit 清空 effect 递增,在途 .then 比对丢弃幽灵页,.finally 不比对放锁防新会话加载永久禁用)。169+31 测。
- **R208 [配置呈现] JSON 折叠树+注释分节导航(对标 ES SettingsGrid)**:jsonTreeView.ts 纯函数(节点树+**索引链 path** 键名可含引号/点零转义+命中祖先链);树态受控折叠(默认深度≥2 收起/全部展开收起/节点计数/‹ › 跳转展开祖先+rAF 定位/命中柔底);>5000 节点禁树态;非法 JSON 禁用+title 指路;修复工蚁包 **build 递归进 try/catch**(25 万层嵌套 RangeError 同 ok:false 降级——V8 parse 迭代近无限深而 JS 递归栈约万层,发生在节点阈值判定前会炸整抽屉);sectionNav.ts 注释聚节(相邻合并/空行打断/截 60 字符)+头部 Select 跳行(节<2 不渲染);值三态色用 JSON.parse 精确类型(**宁可少标不可错标**:`"true"` 字符串不染布尔色)。15+11 测。
- **R209 [MCP] yml bootstrap key 细粒度**:Key 加 fieldAllowlist/namespaces,装配换 McpCredentialPolicy 构造(与 store key 同链,出口零改动自动跟随);⭐**回落裁决:非法→WARN+整把回落 meta 最严档**(配错给 full=静默放大无人发现,给 meta=显式收窄立刻发现;对 G2「未知 scope 回落 full」判例的演进变更,测试随迁);兵蚁抓维度矛盾(**回落 meta 时 namespaces 置 null=目录面放开**)→修复=保留合法子集,仅原配置非空且子集空才置 null+WARN。12 测。
- **R210 [MCP] SSE 老客户端文档+P2 清尾**:docs/MCP.md §6.2「仅支持 SSE 老形态→走 stdio 桥」(npx/绝对路径对照+设计理由一段判例出处);maskCredentialShaped 宽词演进=**剥「(unexpected|unknown) token」语法错误固定搭配**(唯一实测误报形态;user 词无误报——JDBC user=root 是账号该吞);Handler 批量兜底嵌套数组分支补 2 测钉住;RelatedConnectionsPgIT(PgIT 基建在,真库凭据守卫,挂账未实跑)+SqlContractTest 常规构建必跑(JOIN 形态/PUBLISHED 锁代际/无凭据列)。
- **R211 [兵蚁终审+修复工蚁七条清零]**:兵蚁无 P0;P1×3 全修=①导入探测竞态(闭包捕获 scope+落地比对,不等丢弃重探+scope 切换全部行重置 pending 与 dataId 分支同口径)②审计追加页幽灵组(会话序号)③深 JSON build 递归炸渲染;P2×3=IPv4 判据后端改 ASCII(**Character.isDigit 认 Unicode 数字,「١٩٢.168.0.1」被当 192 放行**——三处判据互指注释)/树态切历史版重置(补 activeHistory?.nid 依赖)/isBetaAuditReason 精确匹配(=== 'PUBLISH_BETA' 防未来误亮)。README 申报 2400+ 随迁。
- **R212 [⭐判死清单=「不可优化」边界立法]**:以下项判「设计使然/挂账/宁少勿滥」,后续不得当「待优化」重提——①REDIS 库/键级资源=设计取舍(键空间不可枚举,单键探测 redis-key-probe 已覆盖);②结构指纹相似度聚类+库名环境前缀归并=设计使然(STRUCTURE_DRIFT 标记不归并;环境前缀剥离只存在于 diff 配对);③配置本地镜像缓存表=判死(数据面实时性是卖点,脱敏纪律评审成本>收益);④服务端内容闸(512K/脱敏嗅探/校验门仅 UI 面,REST/MCP 直发可绕)=既有缺口挂账(守卫链+CAS 拦坐标不拦内容;台账记录,后续若立项须含 MCP 面同闸);⑤stopBeta(beta 转正式)=Nacos 协议事实挂账(宿主数据面控制台操作,javadoc 在案);⑥alias_text 列检索路由未用=设计使然(别名已进 search_text);⑦扫描进度 REST=WS 已覆盖;⑧PgIT 三件=需接入方真库凭据显式触发;⑨客户端名册 34 家=宁少勿滥(官方文档亲核);⑩live-search prod 禁/refresh 权限收紧=宿主治理域红线;⑪Milvus rowCount 无上限/收养处置写动作=兵蚁记档维持。
- **验证矩阵**:后端 clean 全量 **4414/4414 BUILD SUCCESS**(+38)→修复后再 clean 全量(见发版章);前端全量 **2410 条 2409 过+1 skip 0 失败**(+62)+typecheck 0+build 7.94s+**交互探针 18/18**+样式预算 8783≤8787。改动面 51+8 文件。

### 波13 发版执行章——2.0.114 上产线(2026-11-22 11:5x~12:1x,用户令「全部推进到不可优化再发布」;三波全量 2.0.113→2.0.114)

**「不可优化」判定成立**:兵蚁终审无 P0+P1×3/P2×3 全修清零(R211)+判死清单 11 项立法(R212)——设计使然/挂账/宁少勿滥三类边界正式记档,后续不得当「待优化」重提。

**发版链**:
- bump 2.0.114 五处(仓根 README/README_EN/QUICKSTART+starter pom/README;台账历史记载不动)→aa22685c;readmeNumbers 5/5+申报 2400+ 随迁。
- **mvn clean deploy 在线全量 4415/0 一次成功**→nexus thirdparty 上架;三向 md5 **1acfce9f**(nexus 拉回=本地 target=本地仓)+BOOT-INF=0+波13 指纹全在 jar(betaIps 8 处全链/referencing-resources/adoptionAudit/V20 V21 note 类 7 件;MSYS strings 不存在判例→python zipfile 抽)。
- **quotehub 发版通道已演进**:quotehub-ops/deploy2.py 退役→scripts/release.py(-DskipTests 构建+单次版本号同注前后端+ensure_releasable_branch 只查 behind 不查 ahead=clone 内 bump 合规+--target backend 局部发版能力在)。**主树 pom 停在 2.0.100=历次均 clone 内 bump 不动主树的延续**。
- 隔离 clone(本地引用克隆零流量)@299fd16→bump infra 2.0.100→2.0.114(276f759)+拷 .env→`py -X utf8 release.py --project-root .. --mode deploy --target backend`→**发版完成 20261122120117**。
- **产线 Flyway 19→20→21 干净应用 1.3s**(V20 saved_view CHECK 放宽+V21 resource_note 纯 CREATE,V19 判例安全形态;PostgreSQL 16.14 比 Flyway 支持版新的 WARN 无害)+Spring Boot 启动成功+release.py 验证完成。

**产线回归矩阵(全过)**:
- ✅字节四向闭合:产线主 jar 内嵌 infrastructure-spring-boot-starter-2.0.114.RELEASE.md5=**1acfce9f**≡nexus≡本地(SSH python zipfile 抽;三层引号转义被吃→**base64 通道**判例再演;set_missing_host_key_policy 拼写坑)
- ✅console 200(带 index.html)+MCP 握手 2024-11-05(服务卡 6 工具协议面正常)
- ✅三新端点产线存在性:referencing-resources/note/adoption-audit 全 401(路由在+鉴权把门,匿名拒=部署且被权限守卫)
- ⚠版本回读=前端旧版 20261122.113334(backend-only 发版预期:对方 lane 今晨全量发的 1.0.83 前端;前后端版本不同=release.py 设计形态,前端升级提示按钮会亮)
- 遗留:npm publish 仍候用户单独令(PUBLISH.md 手册就绪);PgIT 三件待接入方真库凭据触发。

**波11+12+13 三波总账**:nexus 2.0.113→2.0.114(后端 4274→4415 净+141 测试,前端 2276→2410 净+134 测试);提交链 e73dabf1(波11 65 文件)→42641d2a(波12 73 文件)→2ae03cc3(波13 54 文件)+aa22685c(bump)。

### 波13 补章——MCP 三波新能力产线实调套(2026-11-22 12:3x,「发布 quotehub 之后全链路打通」验收环;9 把测试 key 全 revoke 收尾)

**通道**:真账号 deng_test_x1 登录拿会话 token→手签 admin JWT(claim 形态判例:**sub=用户名/tokenId=UUID 字符串**,数字形态 401;clone .env JWT_SECRET 与产线一致)→签发四形态测试 key 实调。
- ✅**①②档内明细(EA 档拿连接串/账号明细值)**:CANAL 连接 `infra-5060e…` EA 档+全坐标族 allowlist → GET detailFields={host:"192.168.19.203:22", port:"22", username:"root", endpointHost:"192.168.19.203"}——R189/R190 语义产线真实生效;密码类字段零出现(四重封死实证)。⚠首扫踩坑:allowlist 只勾 url/host 漏 endpointHost/endpoint 时「找不到 url 连接」=allowlist 键面没对齐真实键形(坐标族 17 键全勾即中)。
- ✅**③action 白名单**:allowedTools=["infra_connections:get"] 的 key → get PASS/list **-32003 FORBIDDEN「该 key 的工具白名单不包含动作 infra_connections:list(allowedTools=[infra_connections:get],条目形态 "工具名"=全部 action、"工具名:动作名"=仅该 action)」**——R197 产线真实生效且报文是新形态说明。⚠实调判定坑:`rpcErr 缺省 or 'PASS'` 会把 http!=200 的失败当 PASS 假绿——真调必须看原始响应体。
- ✅**④scopeOverrides tool:action 上下文**:同把 key(基线=EA 档+坐标族+username,override={tool:infra_connections,action:get}→fieldAllowlist:[host])→ **get.detailKeys=[host](收窄)vs list 同连接=[endpointHost,host,port,username](基线)**——R192/R197 上下文接线产线真实生效,「同 key 两动作两口径」实证。
- ⚠**⑤统一搜索 RESOURCE 分组:环境病阻塞非回归**——MCP 面 INTERNAL_ERROR(requestId 可对账)→同窗 REST 面 500 DATA_STORE_UNAVAILABLE 同款+MCP sources 轻查询 200=**PolarDB IO 窒息存量病**(波10 判例:search_doc BM25 statement timeout)在 MCP 面的投射;R191 接线正确性由 86 单测保证,环境根治(VACUUM+负载治理)挂账运维域。附记:MCP 面对 DataAccessException 收口为笼统 INTERNAL_ERROR 而非 DATA_STORE_UNAVAILABLE 语义——存量口径小改进点记档(→波14 R213 已修)。

### 波14 MCP 细粒度收口+板块打通闭环+展开收起清零+配置历史互 diff(R213-R224,2026-11-22,用户令「继续还有很多值得优化的/MCP 细粒度(连接串/账号可见密码不可见)/板块信息打通/布局展开收起拉伸/扁平高亮区分/配置中心做强/资源极致/更多客户端/视觉操作审视审计/50轮」;7 斥候→14 工蚁三阵→兵蚁终审→Lead 补刀)

**战法**:7 斥候并行(布局 18 条/视觉 5 条/配置中心缺口/口径矩阵/资源四维/打通动线矩阵/客户端全链路)→第一阵 8 工蚁(W-J1 Java 口径+W-A1~A7 前端六域文件零交叉)→第二阵 3(W-J2 反查/W-J3 diff-history+三 action/W-A9 文档)→第三阵 3(W-J4 资源 VO/W-J1b 资源面二批/W-F10 前端接线)→W-F11 消费批+兵蚁双路终审+Lead 清 P2×2。

- **R213 [MCP 口径] 资源协议面收口(用户点名「最多到连接串/账号不给密码」的最后旁路)**:resources/read platform-links account 裁剪(scopedPlatformLink choke point 单源复用,meta/endpoint 档 account=null)/infra_connections.get 补 ns 下推(圈 ns 的 key 按 connectionId 单查圈外旁路封死)/单连接 URI ns 镜像(圈外=-32002 not-found 防枚举,与「连接不存在」同形态)/configs 模板 per-key ns 判定(圈外分派前 -32003 不触数据面)/override tool 上下文进资源面(applyTo(record,"infra_connections",null),action 键不命中=fail-closed 注释钉住)/**allowedTools 辖 resources+templates list**(toolForUri 纯函数 URI→工具映射;此前「白名单只给 infra_connections 的 key」仍可经 infra://configs/* 读配置面=结构性盲区;list 收窄与 read 门两层同答案)/DataAccessException→-32603+DATA_STORE_UNAVAILABLE 固定码(auth 链同落此分支不吞成 401,两码两事实)。
- **R214 [MCP 口径] session 细粒度回显+补全纪律**:infra_session 出参补 fieldAllowlistCount/namespacesCount/scopeOverrideCount 三计数(agent 自检面;McpOutputSchemaTest 反射契约强制 Registry schema 同步三行);completionNamespaceIds 按 policy.namespaces 过滤(「补全永不建议 invoker 会拒的参数」判例落地)。
- **R215 [打通] 连接→资源/配置同源反查两端点(S6 P0-1/P0-2)**:InfrastructureConnectionRelationService+snapshot mapper 两查询(PUBLISHED 快照 connection_source_key join 目录活跃行,判据=relatedConnections:1841 的镜像,canonical key 同键空间 2.0.53 已统一);related-resources 加查 infra:resource-locator:view 无权 null(照 V14 计数判例——明细行比计数更敏感);诚实 javadoc「同源坐标反查(source_key=dataId join),非内容级引用分析」;连接不在快照=400 第三态。
- **R216 [配置中心] 任意两历史版本互 diff(S3 P0,回滚安全链最后一块)**:service diffHistory default 方法(getHistoryContent/getConfig 取数原语+ConfigDiffEngine 同一行级算法)+"current"哨兵(两侧均可);**脱敏定案:两侧同链脱敏后比对,两版口令都打码→identical=true 是打码口径真值,VO masked=true+honestNote 非空如实标注**「真实差异可能被掩盖」——宁可诚实降级不伪造零差异;REST /diff-history(infra:config:view,行文本绝不进审计)。
- **R217 [MCP 面] infra_config_center 13→16 action**:rollback-config(四道门全镜像 delete-config:allow-write+双权+per-key ns+confirm;守卫链由 service.rollback 承担;回执含 md5)/publish-audit(available:false 结构化降级与「没有流水」严格区分;分页 -32602 超限)/referencing-resources(出参即 REST VO 原样三态;AccessScope 按 key 是否持资源查看权装配);McpAdminOverview.isWriteAction 补 rollback-config(总览写标记);两码两事实逐一钉住。
- **R218 [资源] sources VO 三字段+firstSeenAt(斥候情报修正)**:实际补 lastAttemptAt(ISO)/durationMillis/resourceCount(**nextAttemptAt 波9 已在,斥候预判过时;断点在 VO 组装层非 mapper——scan_state BaseColumns 一直含三列**);GroupVO firstSeenAt(toGroup min 聚合与 lastSeenAt max 同循环反向比较,双位置交叉赋值测试防拿首行当聚合);W-F11 前端消费:Sources 目录第 7 列「扫描概况」(RelativeTime+formatDuration 人话+scanNextAttemptText 单源退避重试文本,缺席整段不渲染)/资源详情「首次发现」与「最近发现」成对(表格不加列,负向断言锁死)/ScanStatusBadge 悬停重试时刻。
- **R219 [布局] 展开收起清零批(S1 十八条,固定宽度族全站零漏)**:P0×2=三页共用 ⌘K PageQuickPalette 320→960 会话态(>9 行才渲染钮;ConfigCenterPage 判例同构,弹窗内会话态不落盘判例)+ConfigEditDrawer 校验门 180;P1×6=导入清单 260/契约代码区 300(规则 yml 同类名跟随)/验证历史 280/刷新结果清单 240/结构预览 300/变体 B 下拉 showSearch;P2×10=rail title/失败 reason per-span title/DDL 420/诊断报告(钮在 pre 外防污染取证纯文本)/MCP 三列表「显示全部」/窄屏树 200→min(60vh,480px)/覆盖条件与权限串 Select showSearch/⌘K palette navActions 可选 props(默认=现状零接线)。
- **R220 [视觉] 元数据类型档+死类清零(S2 五条,扁平高亮 92%→全档)**:metadataValueKind 纯函数(METADATA_LABELS 30+ 键单源→number/datetime/identifier 三档,未知键一律 text 零猜测;数字=--infra-type-number+tabular/时间=--infra-type-datetime/标识=mono)/RelativeTime 死类收编(.infra-relative-time 零定义→mono+tabular+secondary,4 消费点自动跟随)/预检计数 tabular-nums×2/MCP lifecycle+key-foot 时间戳 mono/detail 数字值档(纯数字才染,"true" 类字符串经 NaN 判天然不染——宁可少标不可错标)。
- **R221 [打通前端] S6 三条 P0 动线闭环**:DetailDrawer「同源资源/同源配置」两折叠节(Collapse 懒渲染=展开才拉;三态 null≠空集;行点击→资源 q 近式/配置 buildConfigCenterUrl+from)/历史面板双选 diff(勾选与点行分离:点行=看原文旧语义不破,「对比」钮 A/B+current 哨兵行;结果渲染历史列表下方常驻,cancelled 旗防竞态)/发布确认前置引用资源健康摘要(「引用 N 处 M 处异常…仅提示不阻断,红线仍由服务端守卫」三档,publishDisabled 不含 refHealth 测试钉住);外加审计跳转器→资源/→配置补 from/连接⌘K CONFIG 走 buildConfigCenterUrl+双轨/onOpenMcpQuery 死接线双侧删净(doesNotMatch 钉死)/连接空态 actions 指路(→Sources)/平台链接空态清筛选+环境指路/配置 palette 五动作(写路径同门置灰)/资源 palette 刷新来源(REFRESH_PERMISSION 门控)。
- **R222 [配置动作面] 流水六件**:dataId 两段式过滤+流水行可点(cc-*+from=发布流水)/ROLLBACK 琥珀 400 档(删除 600/回滚 400 烈度差一档)/searchContent 发 group(REST 已有前端漏发)/整组克隆「继续克隆」(cloneInventory 全量存+offset 窗口追加,GroupDiffDrawer R150 范式)/scanTimeline 失败优先切换(FAILED 提前+PARTIAL 次之,N 失败徽标)/⌘K 信号链收起。
- **R223 [客户端] verify-local-mcp 补数据面一步+文档对齐(S7)**:tools/call infra_session 无参最轻;**两分法:桥合成错(-32603/HTTP/BRIDGE_*)或超时=链路断 FAIL;服务端语义拒绝=口径正常 ok 但如实写「数据面未验证通过」不粉饰**;六场景实跑(无 token exit2/全通/语义拒/挂起超时/401/不可达 SKIP);CLI usage 撤下全局 --surface(与 probe/call 实态对齐);文档五处刷新(README 29→33 家动态对账/npx 待发布标注/§8.3 7 工具 43+ 动作下限形态/§8.7 补 call/§6.4 补 --keep)/§4 三 action 登记(mcpActionDocs 2/2 转绿)。
- **R224 [兵蚁终审+Lead 清零]**:双路终审(Java clean 4483+前端 2471 时点)**无 P0 无 P1**——凭据/权限/ns/竞态四维扫描零发现(新 VO 结构性无凭据字段;related-resources 门禁比端点字面更严;ns 五旁路全收口各有测试;轮询/双选/摘要竞态全有清理);P2×2 Lead 清(verify-local-mcp 帧缺失「未收到帧」替代 undefined 输出/diffHistory 全限定名风格统一);verify-original-goal 窗口 5200→6600 八演同型(W-J3 三 action 描述段推出)。
- **门禁终态**:后端 clean 全量 **4483/0 BUILD SUCCESS**(4415→+68)/前端全量 **2477 过+1skip 0 失败**(2409→+68)/tsc 0/lint 0/build 7.72s/交互探针 **18/18**/对齐 **0 超差**/mcp **44/44**。未 bump 未发版=**2.0.115 候令态**;npm publish 仍候令(用户令「发布 quotehub 之后…支持更多客户端」条件已满足,外部动作待显式确认)。
- **backlog 记档(本轮斥候发现,按价值排队,判死清单不变)**:资源实例维筛选(矩阵点格 instances 键,后端 query 无该维——L1)/环境×产品交叉分布视图(A1)/自由标签 V22 表(M2,DDL-only 纯 CREATE 合规 V21 先例)/key 续期通道(过期即死 409 与注释「要续期」矛盾,S4#9)/preview 沙盘 tool:action 上下文+有效口径 verdicts(S4#7)/MCP 审计按 credentialScope 聚合(S4#13)/Sources 单源重扫手动钮(R185 刀10 禁 URL 深链,手动+guard 需重裁决)/alias+displayName 进 search_text(L3)/key 级 IP 白名单(需 trusted-proxy 语义先行,S4#6)。

### 波14 发版执行章——2.0.115 上产线(2026-11-22 16:4x~17:0x,用户令「请直接发布」;波14 全量 2.0.114→2.0.115)

**发版链**:
- bump 五处(仓根 README/README_EN/QUICKSTART+starter pom/README)→**084583b3**。
- **mvn clean deploy 在线全量 4483/0 一次成功**(自带 console 构建)→nexus thirdparty 上架;三向 md5 **b2a0ea00**(nexus 拉回≡本地 target≡本地仓 D:/mvn_repository)+BOOT-INF=0+波14 指纹全在 jar(InfrastructureConnectionRelationService/ConfigHistoryDiffVO/ConnectionRelatedResourceVO)。
- **quotehub 隔离 clone 发版**:本地引用克隆 --no-hardlinks @a2153db(对方 lane 今晨 1.0.84 esquerystudio 线,无冲突)→clone 内 bump infra 2.0.100→2.0.115(**91d0417**,主树恒 2.0.100 判例延续)→拷 .env→`python -X utf8 scripts/release.py --project-root <clone> --mode deploy --target backend`→**发版完成 20261122165428**,Spring Boot 启动成功+验证完成。
- ⭐坑:`py -X utf8` 启动器失效——py 默认指 3.13 但 **C:\Python313 已不存在(注册表残留)**,报「Unable to create process」乱码;PATH python=3.11.1(带 paramiko)直接 `python -X utf8` 一次过。波13 命令形态记录随迁。
- **产线回归全过**:①字节四向链 PASS(产线主 jar 内嵌 infra 2.0.115 md5≡nexus≡本地,SSH paramiko+base64 远程通道,两层 zipfile 解包);②console 200(index.html);③MCP initialize 200(protocolVersion 2024-11-05);④**三新端点 related-resources/related-configs/diff-history 全 401**(路由在+鉴权把门=部署且被权限守卫);⑤版本回读 200(20261122.140550,backend-only 预期前端为对方 lane 全量版);⑥Flyway 无新迁移(V20 V21 已在 2.0.114 应用,本波零 DDL 干净启动)。
- **npm publish 卡登录**:本机 ~/.npmrc 只有 npmmirror 镜像无 npmjs 凭据(whoami ENEEDAUTH);发布前检查全过(pack 白名单恰 5 件/registry 版本 1.0.0 未占用/非 private/mcp 44 绿)。**待用户跑 `npm login --registry=https://registry.npmjs.org` 完成浏览器认证后**,执行 `cd mcp && npm publish --access public --registry=https://registry.npmjs.org`(PUBLISH.md 手册)。
- **提交链**:93aaf5d9(波14 功能 101 文件)→084583b3(bump)。

### 波15 视觉对称/平铺归零(R225-R231,2026-11-22,用户令「大量元素交互视觉不对齐对称/严重违反微信扁平化高级布局/很多列表或元素平铺后不对齐/解决所有隐藏 Bug」;提交 77b12d65,42文件+1168/-218)

**战法**:新审计器 audit-symmetry.mjs(六新不变量,自起 preview+Chrome 全内置)首跑 46 项→几何甄别(2 假阳=注释在案设计性不对称,豁免清单+回链注释;R114「审计器判据自身也要被甄别」判例重演)→双斥候(波14 新 UI 形态矩阵+内联 style 逃逸清单)→5 工蚁并行→复测双归零。
- **R225 审计器扩族**:⑦同类名兄弟 grid 模板逐字一致(表头/数据行分写两处模板失同步=列错位)⑧同类兄弟卡片等宽⑨主容器水平 padding 对称(豁免:row-wrap pr=10 列头对齐服务性补偿/health-band pl=24 发丝分隔缩进)⑩同容器控件高度同构(豁免:row-diff 行内轻钮 vs 主控件层级语言 18.2px 甄别合法)⑪垂直节奏段差⑫左右缘对齐。**脚本登记索引+可进 CI(退出码 1)**。
- **R226 P0 sources 中档媒体查询第 7 轨**:波14 W-F11 加「扫描概况」列只改了基础模板两处,@media(max-width:1180px) 共用模板仍是 6 轨——**761-1180px 视口第 7 格掉隐式行=表头/行错位**(斥候情报修正:是 1180 非 900 查询)。修=补 minmax(0,1.2fr)(不隐藏:信息保留+结构防溢出,固定轨 268+gap 已占 340,弹性仍有 288)。⭐判例:grid 加列必须三查(基础模板表头/基础模板行/**全部媒体查询**),sourcesPageContract 补中档轨道断言。
- **R227 P0 信号链平铺参差**:五节点卡带 flex+wrap(末行 grow 变宽=首末行参差,箭头独立项悬行尾)→grid repeat(auto-fit,minmax(150px,1fr)) 同页 mcp-check-grid 先例;**箭头收进节点卡右上角角标**(等宽轨道容不下独立项,破坏轨道数学);窄档 ≤760 grid-auto-flow:column+132px 定宽横滚保持;收起钮两分支对称化(text vs default 边框→双 text+镜像文案)。
- **R228 展开钮形态归一**(斥候矩阵:5 套文案/3 套色彩/2 套 aria):ConfigEditDrawer 一抽屉两形态合一(范式 A 内联下划线);palette/克隆出口移出滚动容器(「出口必须常驻视野」判例)+「继续克隆」同判随迁;aria-pressed→aria-expanded 全域纠正(展开钮=expanded,折行/树视图等真 toggle 保留 pressed);connections 域 mcp-link-button(MCP 主色类跨域借用)退役换范式 B;文案收敛两族(标题行右「展开全部/收起」+列表尾「显示全部 N 条/收起」,括注进 title)。
- **R229 节奏归标**:7px 6px 分节头族 **13 文件协同值 8px 8px**(六 Panel+DetailDrawer+config-center 域,族内自洽但离标尺——一次收口);哨兵行断裂修复(**实测 23px vs 条目行 37px→39/39**,补 padding+容器右内距,「对比」钮右缘 1872/1872 对齐,仓外镜像 11 变异全被新测试咬住);三种 chip 归一(gap4+1px8px+12px);组头等高 6.3px(row-diff align-self stretch 修复);资源页三带 gap 三档→'4px 8px' 同档;ScanTimeline 时戳复用 .infra-relative-time(mono)+左距 8 统一;SourceScanCell 字号 11→12 归档。
- **R230 读数带 64 实效修正**:polish.css .infra-readout-cell/.connection-kpi-card padding-right 32+margin-right 32=64 实效与注释「格间距 32」不符+末格分隔线悬空——去 margin 保 padding(真 32)+末格 border 去除(:last-of-type/:has 锚);chip 行/健康带控件 24px 档(Tag 22→24/无 size 钮 32→24/**padding 8 不用 antd 原生 7=标尺守卫禁离标尺值,1px 差肉眼不辨**);发布流水抽屉 860→1004(8 轨列模板 978px 容纳,契约⑤随迁)。⚠config-center(.config-center-readout gap32)/MCP(.mcp-kpi-row gap24)读数带两律待下批统一记档。
- **R231 视觉核对闭环**:design-review 24 图零横向溢出+连接 KPI 带放大图 AI 复核(五卡 4 线/末卡无悬空线/间距均匀)+CDP 运行时实证(末卡 border-right:0/:has 命中/三钮 24 整);**首轮 AI 整页报「悬空竖线」经放大图+运行时复核推翻=误报(正常间距)——R91 判例再演:AI 审图结论当线索不当实据**。
- **克制记档**:S2 斥候内联 style 逃逸清单(~90 处离标尺值)只收「同容器族内混用」5 组,散布族内自洽项不动(过度统一引回归);spacingScale 守卫只管 CSS 文件=内联生态按族收敛是长期债记档。
- **门禁终态**:前端全量 **2493/0**(+16)·tsc0·lint0·build 6.12s·**audit-symmetry 0 超差**·**audit-alignment 0 超差**·探针 18/18。未 bump=随下波发版。

### 波15 发版执行章——2.0.116 上产线(2026-11-22 20:5x~21:1x,用户令「直接发布 quotehub 验证全部细节」;bump c51358c1)

- bump 五处→**mvn clean deploy 在线全量 4483/0 一次成功**→nexus 三向 md5 **8aebd5b7**(≡本地 target≡本地仓)+BOOT-INF=0。
- quotehub 隔离 clone --no-hardlinks @5512ac4(对方 lane 1.0.85 esquerystudio 线,无冲突)bump 2.0.100→2.0.116+commit→拷 .env→`python -X utf8 scripts/release.py --mode deploy --target backend`→**发版完成 20261122210330**,Spring Boot 启动成功+验证完成。
- **产线全细节核验全过**(verify-rel116.py,SSH paramiko+base64):①四向字节链 PASS(产线主 jar 内嵌 infra 2.0.116 md5≡nexus≡本地,两层 zipfile 解包);②**波15 前端四指纹逐字命中**——信号链 grid `repeat(auto-fit,minmax(150px,1fr))`×1(chip24×8/:last-of-type×1 同在 CSS 面)+发布流水 `min(1004px, 100vw)`×1(JS 面,JSX 内联字符串)——⭐判例:**指纹验证必须先分面:CSS 指纹在 CSS 资产,JSX 内联字符串指纹在 JS 资产,搜错面=假阴性**(首验 1004 在 CSS 搜 0 命中险误判);③console 200(index.html)+MCP initialize 200+diff-history 401 把门+版本回读 200(20261122.170620);④零 DDL 干净启动(V22 未动)。
- 提交链:77b12d65(波15 功能)→c1b0481f(台账)→c51358c1(bump)。npm publish 仍候登录(未变)。
- **遗留候令**:npm publish(PUBLISH.md 就绪)/PgIT 真库触发。

### 波16 资源聚合面性能战役——窒息降级+并行化+超时预算(R232-R237,2026-11-22 22:3x~23:3x,用户实报「进入很多页面加载关联资源非常卡顿」+令「优化极致架构性能/发布验证」;84b0ecb0+5e63ad96→063c69f7+b9635189;两批发版 2.0.117/2.0.118)

**量化先行(产线 admin JWT+19 端点×3 轮)**:res_search 10.2s+500/res_adoption 11.2s+500/res_stats 8.4s/res_matrix 2.4s,其余 15 端点全 <0.3s——病全在资源聚合面。**库侧诊断坐实(PG 直连降级序:内存视图先行)**:业务物化视图 REFRESH(fin MV 35 分钟/case MV 20 分钟+三 news MV 排队)把共享 PolarDB IO 打满——**连 pg_database_size() 元数据查询都被窒息杀掉**;infra catalog 的 autovacuum 正自动补 VACUUM(膨胀治理补课中)。波7 判例同构;MV 终止裁决无应答=不动业务侧等自然跑完。
- **R232 aggregateWithCache 通用内核(W-C1)**:TTL 60s+ConcurrentHashMap+键=origin:stats:allowed.hashCode()(沿 optionFacets 权限档隔离判例)+per-key 单飞(锁内 double-check,8 线程并发 mapper 仅 1 次);catalog-stats/instance-type-matrix/adoption-audit 三端点命中 0 查询(audit 键含 offset 防串页)。
- **R233 窒息降级不 500(波7 挂账「stats 聚合超时降级」兑现)**:stats 主五维零值形态(前端无 null 档,与无权短路先例同构)/五扩维 null 档;matrix 空矩阵+既有空态;audit 三查独立降级(组清单失败→truncated=false+nextOffset=null 不误导翻完);internalError 形状违约在 catch 前 rethrow 维持 500 不缓存。
- **R234 search count 降级(W-C1 总裁决)**:join 对调 page→count;count 失败→total=offset+本页行数下界+totalReliable=false(既有契约,MCP 层已收口);**不给 0/null**——前端 total||0 无 null 档且 0 会误触「EXACT 空结果自动回退 CONTAINS」强回第 1 页。
- **R235 stats 六子查并行化(W-C2)**:主 GROUPING SETS+五扩维并行(projectionQueryExecutor 8 线程+Semaphore 保守并发 4+STATS_QUERY_BUDGET 6s 预算 join 封顶+池拒绝退回调用线程串行兜底)——窒息下首查从 25s(串行叠超时)→max≤6s。
- **R236 ⭐search 10.7s 真因=readRetry 把 PG 57014 当瞬时故障重发**:statement timeout(query_canceled)经 Spring 映射 DataAccessResourceFailureException 被 2.0.3 重试逻辑原路重发=count 5s+5s 双倍——沿 cause 链识别 SQLState 57014 不重发直接冒泡(真 I/O 故障无 57014 标记维持重试一次);count 独立 1.5s 预算 join(deadline 制;SET LOCAL 否决=autocommit 无事务边界+裸 SET 污染池化连接)。
- **R237 测试**:W-C1 +10(缓存命中 0 查询/权限隔离/TTL/失败不缓存/三降级/单飞)/W-C2 +5 时序断言(并行 max 语义/预算降级/57014 不重发 times(1)/池关闭兜底);clean 全量 4483→**4498/0**。
- **两批发版**:2.0.117(nexus 1d44687f,发版单 20261122230508——adoption/matrix 秒级+500 全消,残留 stats 首查 25s/search 10.7s 驱动二批)→2.0.118(nexus 5cca95b7,发版单 20261122232741)。**产线终验**:res_search **0.8s**(10.2s→)/res_stats **0.026s 命中+首查封顶 5.6s**/res_adoption **0.038s**/零 500;字节链 PASS×2;console/MCP 200。
- **判例**:①Python 三引号嵌套三引号在内层 ''' 处截断外层字符串——后半段变本地顶层代码执行(本地 psycopg2 traceback 之谜);远程脚本全 base64 传输;②服务器 .env infra 键=**小写点分** infrastructure.datasource.url/username/password(非大写下划线);③远程 python3 无 psycopg2→本地直连 PolarDB 公网(波10 通道);④PG 窒息时诊断降级序=内存视图(pg_stat_activity)先行,磁盘统计殿后。
