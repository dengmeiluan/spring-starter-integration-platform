/* 二百四十四批（质感工作流 #5）：偏好键白名单注册表——本 console 写入
   localStorage 的全部键名在此登记（单一事实源）。tests/prefsAllowlist.test.ts
   扫源码 setItem 调用与本表双向对账：没登记就红（防键空间静默漂移——
   quotehub localStorage key 硬耦合教训的架构级防线）。
   键名约定：infra.<域>.<语义>.v<N>——载荷破坏性变更升版本，不原地改语义。 */

export interface PrefKeyEntry {
  key: string;
  usedBy: string;
  purpose: string;
}

export const PREF_KEYS: readonly PrefKeyEntry[] = [
  { key: 'infra.console.prefs.v1', usedBy: 'consolePrefs', purpose: 'Zustand 控制台全部偏好（主题/布局/表格）' },
  { key: 'infra.spine.collapsed.v1', usedBy: 'ConsoleApp', purpose: '左侧导航轨折叠状态（完整 208 / 图标 58）' },
  { key: 'infra.locator.tablePrefs.v1', usedBy: 'ResourceLocatorPage', purpose: '列显隐/密度/列宽/列序/冻结' },
  { key: 'infra.locator.pageSize.v1', usedBy: 'resourceLocatorView', purpose: '资源页页长记忆' },
  { key: 'infra.locator.overviewCollapsed.v1', usedBy: 'ResourceLocatorPage', purpose: '读数带（四格+更新时间）收起状态' },
  { key: 'infra.locator.drawerWidth.v1', usedBy: 'ResourceLocatorPage(useResizableDrawer)', purpose: '详情抽屉宽度记忆' },
  { key: 'infra.locator.defColWidths.v1', usedBy: 'ResourceLocatorPage(useColumnWidths)', purpose: '定义/索引/扫描状态/结构对比子表列宽记忆' },
  { key: 'infra.connections.drawerWidth.v1', usedBy: 'ConnectionsPage(useResizableDrawer)', purpose: '详情抽屉宽度记忆' },
  { key: 'infra.conn.tablePrefs.v2', usedBy: 'ConnectionsPage', purpose: '列显隐/密度/列宽/列序/冻结' },
  { key: 'infra.conn.pageSize.v1', usedBy: 'ConnectionsPage', purpose: '页长记忆' },
  { key: 'infra.connections.viewMode.v1', usedBy: 'ConnectionsPage(useConnectionViewSwitch)', purpose: '连接中心视图（连接条目 / 实例聚合）' },
  { key: 'infra.conn.overviewCollapsed.v1', usedBy: 'ConnectionsPage', purpose: '概览区（读数带+健康条）收起状态' },
  { key: 'infra.config.overviewCollapsed.v1', usedBy: 'ConfigCenterPage', purpose: '服务配置页读数带收起状态' },
  { key: 'infra.config.view.v1', usedBy: 'ConfigCenterPage', purpose: '浏览位置记忆（命名空间 + 分组）' },
  { key: 'infra.config.drawerWidth.v1', usedBy: 'ConfigContentDrawer(useResizableDrawer)', purpose: '配置原文抽屉宽度记忆' },
  { key: 'infra.config.diffDrawer.width.v1', usedBy: 'ConfigDiffDrawer(useResizableDrawer)', purpose: '跨环境对比抽屉宽度记忆（两栏并排最需要宽度）' },
  // 2026-11-21 K2F：写路径编辑抽屉宽度记忆（草稿编辑+对比并排同样吃宽度）。
  // 写路径刻意只此一个新键：草稿本身不落盘（配置原文可能含口令，见 ConfigEditDrawer 头注释）。
  { key: 'infra.config.editDrawer.width.v1', usedBy: 'ConfigEditDrawer(useResizableDrawer)', purpose: '配置编辑抽屉宽度记忆' },
  // 2026-11-21 波10 W-F3：编辑器软换行开关（默认不折；'1'/'0' 载荷——折行下行号槽收起，
  // 与查看器读路径折行行为不同，偏好各记各的键）
  { key: 'infra.config.editWrap.v1', usedBy: 'ConfigEditDrawer', purpose: '配置编辑器折行开关（默认不折）' },
  // 2026-11-21 写侧闭环：单条多环境总览抽屉（行右键「全环境查此 Data ID」）宽度记忆。
  { key: 'infra.config.envOverviewDrawer.width.v1', usedBy: 'ConfigEnvOverviewDrawer(useResizableDrawer)', purpose: '全环境总览抽屉宽度记忆' },
  // 2026-11-21 W-CFG：配置原文抽屉校验开关（行号槽标色 + 问题面板的体检态，默认关）
  { key: 'infra.config.contentValidate.v1', usedBy: 'ConfigContentDrawer(contentValidator)', purpose: '配置原文校验开关' },
  // 2026-11-22 布局交互残余清零批：diff 左右列宽拖拽（ConfigDiffDrawer/ConfigEditDrawer
  // 同构视图共用一键）+ 两处固定 maxHeight 的展开出口（抽屉是反复进出的工作台，偏好
  // 跨会话成立；palette/克隆清单两处弹窗内展开是会话态 useState，不落盘、无键）。
  { key: 'infra.config.diffSplit.v1', usedBy: 'ConfigDiffDrawer/ConfigEditDrawer(diffSplit)', purpose: 'diff 左右内容格分割比（20–80 百分比整数，双击复位 50）' },
  { key: 'infra.config.editDiffExpanded.v1', usedBy: 'ConfigEditDrawer', purpose: '编辑抽屉对比预览展开态（1/0，收起 320/展开 960）' },
  { key: 'infra.config.contentIssuesExpanded.v1', usedBy: 'ConfigContentDrawer', purpose: '原文抽屉校验问题面板展开态（1/0，收起 220/展开 70vh）' },
  { key: 'infra.config.railWidth.v1', usedBy: 'ConfigCenterPage', purpose: '分组栏宽度记忆（160–520）' },
  { key: 'infra.config.railCollapsed.v1', usedBy: 'ConfigCenterPage', purpose: '分组栏收起状态' },
  // 2026-11-21 波7 K12：主列表列宽定轨拖拽记忆，数组逐列 96–480。
  // 同日写侧闭环：三轨→四轨（+「最近变更」列，默认 160/176/150/84）。
  { key: 'infra.config.colWidths.v1', usedBy: 'ConfigCenterPage', purpose: '主列表列宽四轨记忆（数组，逐列 96–480，默认 160/176/150/84）' },
  { key: 'infra.pipeline.colWidths.v1', usedBy: 'PipelinePage', purpose: '接入链路列表列宽记忆（键值 map，可见手柄/右侧让位/键盘 8/24/Home）' },
  { key: 'infra.pipeline.overviewCollapsed.v1', usedBy: 'PipelinePage(useChromeCollapse)', purpose: '接入链路五段漏斗概览收起状态' },
  // 2026-11-19：接入与规则页契约侧栏三件套（拖宽/折行开关）
  { key: 'infra.sources.contractWidth.v1', usedBy: 'SourcesPage', purpose: '契约侧栏宽度记忆（260–560，双击复位 440）' },
  { key: 'infra.sources.wrapLines.v1', usedBy: 'SourcesPage', purpose: '契约代码块折行开关（默认不折）' },
  // 2026-11-21 W-FIX-B 补登（W-SCAN 漏登）：setItem 走注入型 storage 参数，
  // localStorage.setItem 字面量扫描抓不到，靠人工对账补上
  { key: 'infra.sources.scanSnapshot.v1', usedBy: 'ScanTimeline', purpose: '手动刷新进度本地快照(终态落盘,标注时间口径)' },
  // 2026-11-19：三板块布局标杆化批次——MCP 接入页 rail 三件套 + 平台链接读数带收起
  { key: 'infra.mcp.railWidth.v1', usedBy: 'McpAccessPage', purpose: '工作台栏宽度记忆（140–320，双击复位 176）' },
  { key: 'infra.mcp.railCollapsed.v1', usedBy: 'McpAccessPage', purpose: '工作台栏收起状态' },
  { key: 'infra.mcp.overviewCollapsed.v1', usedBy: 'McpAccessPage(useChromeCollapse)', purpose: '密钥 KPI 读数区收起状态' },
  { key: 'infra.platform-links.overviewCollapsed.v1', usedBy: 'PlatformLinksPage(useChromeCollapse)', purpose: '读数带收起状态' },
  // 2026-11-19 CMP R4（对标 ES 法则 4）：⌘K 面板最近使用置顶（8 条）
  { key: 'infra.config.paletteRecent.v1', usedBy: 'ConfigCenterPage', purpose: '跳转面板最近使用的分组（≤8 条）' },
  // 2026-11-19 CMP R6（对标 ES 法则 7）：列布局命名 preset 名册（固定键；条目键为
  // infra.conn.tablePreset.v1:<name> 前缀+动态段，与 infra.draft.v1:{scope} 同款豁免形态）
  { key: 'infra.conn.tablePresetIndex.v1', usedBy: 'connectionTablePrefs', purpose: '列布局 preset 名册（顺序）' },
  // 2026-11-19：布局调整三刀——rail 之后把同一语言扩到检查器与审计表列宽
  { key: 'infra.mcp.inspectorWidth.v1', usedBy: 'McpAccessPage', purpose: '密钥检查器宽度记忆（260–560，双击复位 320）' },
  { key: 'infra.mcp.auditColWidths.v1', usedBy: 'McpAccessPage', purpose: '审计表九列列宽记忆（数组，逐列 60–420）' },
  // 2026-11-19 R105：密钥台账卡片/表格双视图偏好（W17 落地，Lead 补登记）
  { key: 'infra.mcp.keyView.v1', usedBy: 'McpAccessPage', purpose: '密钥台账视图偏好（card/table，默认 card）' },
  // 2026-11-20 续战三批（R116+）：拉伸/收起能力补齐到剩余抽屉与资源面板分节
  { key: 'infra.connections.exportDrawer.width.v1', usedBy: 'ExportDrawer(useResizableDrawer)', purpose: '导出预检抽屉宽度记忆' },
  { key: 'infra.locator.refreshDrawer.width.v1', usedBy: 'RefreshSourceDrawer(useResizableDrawer)', purpose: '来源刷新抽屉宽度记忆' },
  { key: 'infra.locator.sectionsCollapsed.v1', usedBy: 'ResourceDetailPanels', purpose: '详情面板分节收起状态（key=资源类型+节名）' },
  { key: 'infra.platform-links.editDrawer.width.v1', usedBy: 'PlatformLinkEditModal(useResizableDrawer)', purpose: '链接编辑抽屉宽度记忆' },
  // 2026-11-20 续战三批波2（W8）：MCP 同页双标补齐——密钥表列宽 + 02 台分栏
  // 2026-11-21 R185 W-F1 刀6：两轨→四轨（+状态/角色，数组长度 2→4，旧载荷整组回默认）
  { key: 'infra.mcp.keyColWidths.v1', usedBy: 'McpAccessPage', purpose: '密钥表格视图四轨列宽记忆（名称/状态/角色/最近使用，数组，逐列 60–420）' },
  // 2026-11-21 波8 M1：02 工具详情两张三列表（动作策略/参数定义）列宽拖拽（兵蚁 P1-2 补登记）
  { key: 'infra.mcp.actionsColWidths.v1', usedBy: 'McpAccessPage(useTripleColWidths)', purpose: '工具详情动作策略三列表列宽记忆（数组，逐列钳制）' },
  { key: 'infra.mcp.paramsColWidths.v1', usedBy: 'McpAccessPage(useTripleColWidths)', purpose: '工具详情参数定义三列表列宽记忆（数组，逐列钳制）' },
  // 2026-11-21 R117 尾批：拉伸能力补齐到剩余固定宽弹层——连接域两抽屉 + 全局两件套
  // 走 useResizableDrawer；复制诊断 Modal 是居中 Modal 形态（左缘手柄/视口算宽都是
  // Drawer 右贴几何专用），改三档宽度 S/M/L 切换钮 + 档位记忆（S=560 即原固定宽）
  { key: 'infra.connections.fieldCopyDrawer.width.v1', usedBy: 'FieldCopyDrawer(useResizableDrawer)', purpose: '字段复制抽屉宽度记忆' },
  { key: 'infra.connections.redisProbeDrawer.width.v1', usedBy: 'RedisProbeDrawer(useResizableDrawer)', purpose: 'Redis Key 探活抽屉宽度记忆' },
  { key: 'infra.app.manualCopyDrawer.width.v1', usedBy: 'ManualCopyDrawer(useResizableDrawer)', purpose: '手动复制兜底抽屉宽度记忆' },
  { key: 'infra.app.hotkeyPanel.width.v1', usedBy: 'HotkeyPanel(useResizableDrawer)', purpose: '键盘速查抽屉宽度记忆' },
  { key: 'infra.app.copyDiagModal.size.v1', usedBy: 'CopyDiagnosticsModal', purpose: '复制诊断 Modal 宽度档位（S/M/L，默认 S=560）' },
  // 2026-11-21 波6（W-MCP-A）+ 2026-12-08 MCP 四大模块 UX 重构：保留 01 总览与 03 客户端左导航分栏记忆，新增 05 聚合分析抽屉宽度记忆。
  { key: 'infra.mcp.overviewSplitWidth.v1', usedBy: 'McpAccessPage', purpose: '01 总览 矩阵↔体检分栏宽度记忆（280–720，双击复位 400）' },
  { key: 'infra.mcp.clientsSplitWidth.v1', usedBy: 'McpAccessPage', purpose: '03 客户端紧凑左目录宽度记忆（220–380，双击复位 268）' },
  { key: 'infra.mcp.auditAnalyticsDrawer.width.v1', usedBy: 'McpAccessPage(ConsoleDrawer)', purpose: '05 MCP 调用聚合分析抽屉宽度记忆' },
  // 2026-11-21 波7 K5（聚合识别三件套）：实例×类型矩阵 / 跨源审计两抽屉拖宽记忆
  // + 接入与规则页读数带收起（六页读数带收起补齐的最后一块）
  { key: 'infra.locator.matrixDrawer.width.v1', usedBy: 'InstanceTypeMatrixDrawer(useResizableDrawer)', purpose: '实例×类型热力矩阵抽屉宽度记忆' },
  { key: 'infra.locator.auditDrawer.width.v1', usedBy: 'AdoptionAuditDrawer(useResizableDrawer)', purpose: '跨源与孤儿审计抽屉宽度记忆' },
  { key: 'infra.locator.reconcileDrawer.width.v1', usedBy: 'SourceReconcileDrawer(ConsoleDrawer)', purpose: '扫描计数对账明细抽屉宽度记忆' },
  { key: 'infra.sources.overviewCollapsed.v1', usedBy: 'SourcesPage(useChromeCollapse)', purpose: '接入与规则页读数带收起状态' },
  // 2026-11-21 R159 布局弹性（工蚁 A1）：导出预检明细表列宽拖拽 + 平台链接分组
  // 标签列拖宽——两处都是 cc 左树/def 表同款「拖拽记忆」范式的补齐。
  { key: 'infra.connections.exportPreflightColWidths.v1', usedBy: 'ExportDrawer(useColumnWidths)', purpose: '导出预检明细表 7 列列宽记忆（逐列 60–800，PANEL_COL_MIN/MAX_WIDTH 钳制）' },
  { key: 'infra.platform-links.groupColWidth.v1', usedBy: 'PlatformLinksPage', purpose: '分组标签列宽记忆（96–320，双击复位 148）' },
  // 2026-11-21 R185 波10 W-F1（布局弹性八刀）：来源目录死轨道变量化（列宽柄）
  // + 01 总览体检栏可收起——两把新键，形态分别对齐 W8 keyColWidths / railCollapsed。
  { key: 'infra.sources.dirColWidths.v1', usedBy: 'SourcesPage', purpose: '来源目录两长文本列（来源/匹配字段）列宽记忆（数组，逐列 96–420）' },
  { key: 'infra.mcp.overviewDoctorCollapsed.v1', usedBy: 'McpAccessPage', purpose: '01 总览连接体检栏收起状态' },
  // 2026-11-22 跨页域布局残余清零：资源分布抽屉三处固定高列表（矩阵 460/同源组
  // 380/孤儿 300）的「展开全部/收起」记忆（各自记键，诉求互不相关）
  // + 平台链接分组折叠态持久化（此前是会话态，刷新即回全展开）。
  { key: 'infra.locator.matrixExpanded.v1', usedBy: 'InstanceTypeMatrixDrawer(useListExpandedPreference)', purpose: '矩阵列表展开全部状态（默认收起内滚）' },
  { key: 'infra.locator.auditGroupsExpanded.v1', usedBy: 'AdoptionAuditDrawer(useListExpandedPreference)', purpose: '跨源同源组列表展开全部状态（默认收起内滚）' },
  { key: 'infra.locator.auditOrphansExpanded.v1', usedBy: 'AdoptionAuditDrawer(useListExpandedPreference)', purpose: '孤儿嫌疑列表展开全部状态（默认收起内滚）' },
  { key: 'infra.platform-links.foldedGroups.v1', usedBy: 'PlatformLinksPage', purpose: '分组折叠状态（JSON 数组，默认空集=全展开）' },
  // 2026-11-22 波14 W-A4：契约代码块高度出口（收起 300px 内滚 ↔ 展开视口相对档，
  // '1'/'0' 载荷与 wrapLines 同款语言，默认收起不破坏既有首屏视觉）
  { key: 'infra.sources.contractExpanded.v1', usedBy: 'SourcesPage', purpose: '契约代码块展开态（1/0，收起 300px/展开 min(70vh,100vh-128px)）' },
  // 2026-11-22 波14 W-A2 固定 maxHeight 展开 outlet 姊妹漏修批：编辑抽屉校验门问题
  // 列表（180→70vh）与批量导入弹窗清单预览（260→70vh）。导入弹窗本体即开即走
  // （会话态），但清单展开是发布前逐行核对的工作偏好（50 份上限时长清单常态展开），
  // 落盘跨会话成立——palette/克隆清单两处「一次性动作」弹窗的会话态展开不在此口径
  // （判例见 diffSplit 批注释）。
  { key: 'infra.config.editIssuesExpanded.v1', usedBy: 'ConfigEditDrawer', purpose: '编辑抽屉校验门问题列表展开态（1/0，收起 180/展开 70vh）' },
  { key: 'infra.config.importPreviewExpanded.v1', usedBy: 'ConfigImportModal', purpose: '批量导入清单预览展开态（1/0，收起 260/展开 70vh）' },
  // 2026-11-22 波14 W-A1：MCP 接入页信号链（页头下常驻五节点卡带）收起状态——
  // 同页 KPI 读数带的 useChromeCollapse 范式（用户点名布局族：606px 宿主内高下
  // 链带挤占高频工作台首屏；收起后原位留「展开信号链」文字钮，五节点零丢失）。
  { key: 'infra.mcp.signalCollapsed.v1', usedBy: 'McpAccessPage(useChromeCollapse)', purpose: '信号链（五节点卡带）收起状态' },
  // 2026-11-22 波14 W-A5（连接域两处固定高内滚列表的展开出口）：验证历史 280 /
  // DDL 预览 420 各自记键——两个抽屉（详情·诊断 tab vs 导出预检）诉求互不相关，
  // 同日资源分布抽屉三列表「各自记键」判例；hook 在 features/connections/
  // expandedPreference.ts（键注入型 setItem，字面量扫描抓不到，人工对账）。
  { key: 'infra.conn.verificationHistoryExpanded.v1', usedBy: 'ConnectionsPage(useExpandedPreference)', purpose: '验证历史列表展开态（默认收起内滚 280）' },
  { key: 'infra.conn.ddlExpanded.v1', usedBy: 'ExportDrawer(useExpandedPreference)', purpose: '模板内容预览（DDL 块）展开态（默认收起内滚 420）' },
  // 2026-11-22 波14 W-A7（资源中心域）：扫描态势失败优先排序 + 两处固定高列表展开出口
  //（结构预览 300 / 刷新结果 240——useListExpandedPreference 键注入型，字面量在调用点）
  { key: 'infra.scan.failedFirst.v1', usedBy: 'ScanTimeline', purpose: '扫描态势失败优先排序开关（默认目录序）' },
  { key: 'infra.locator.structureExpanded.v1', usedBy: 'ResourceLocatorPage(useListExpandedPreference)', purpose: '字段结构预览展开全部状态（默认收起内滚 300）' },
  { key: 'infra.locator.refreshOutcomesExpanded.v1', usedBy: 'RefreshSourceDrawer(useListExpandedPreference)', purpose: '刷新抽屉来源结果清单展开全部状态（默认收起内滚 240）' },
];
