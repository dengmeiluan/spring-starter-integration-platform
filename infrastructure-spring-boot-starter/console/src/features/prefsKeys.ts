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
  { key: 'infra-console-theme', usedBy: 'ConsoleApp', purpose: '主题（dark/light）' },
  { key: 'infra.locator.tablePrefs.v1', usedBy: 'ResourceLocatorPage', purpose: '列显隐/密度/列宽/列序/冻结' },
  { key: 'infra.locator.pageSize.v1', usedBy: 'resourceLocatorView', purpose: '资源页页长记忆' },
  { key: 'infra.locator.overviewCollapsed.v1', usedBy: 'ResourceLocatorPage', purpose: '读数带（四格+更新时间）收起状态' },
  { key: 'infra.locator.drawerWidth.v1', usedBy: 'ResourceLocatorPage(useResizableDrawer)', purpose: '详情抽屉宽度记忆' },
  { key: 'infra.locator.defColWidths.v1', usedBy: 'ResourceLocatorPage(useColumnWidths)', purpose: '定义/索引子表列宽记忆' },
  { key: 'infra.connections.drawerWidth.v1', usedBy: 'ConnectionsPage(useResizableDrawer)', purpose: '详情抽屉宽度记忆' },
  { key: 'infra.conn.tablePrefs.v2', usedBy: 'ConnectionsPage', purpose: '列显隐/密度/列宽/列序/冻结' },
  { key: 'infra.conn.pageSize.v1', usedBy: 'ConnectionsPage', purpose: '页长记忆' },
  { key: 'infra.conn.overviewCollapsed.v1', usedBy: 'ConnectionsPage', purpose: '概览区（读数带+健康条）收起状态' },
  { key: 'infra.config.overviewCollapsed.v1', usedBy: 'ConfigCenterPage', purpose: '服务配置页读数带收起状态' },
  { key: 'infra.config.view.v1', usedBy: 'ConfigCenterPage', purpose: '浏览位置记忆（命名空间 + 分组）' },
  { key: 'infra.config.drawerWidth.v1', usedBy: 'ConfigContentDrawer(useResizableDrawer)', purpose: '配置原文抽屉宽度记忆' },
  { key: 'infra.config.diffDrawer.width.v1', usedBy: 'ConfigDiffDrawer(useResizableDrawer)', purpose: '跨环境对比抽屉宽度记忆（两栏并排最需要宽度）' },
  // 2026-11-21 K2F：写路径编辑抽屉宽度记忆（草稿编辑+对比并排同样吃宽度）。
  // 写路径刻意只此一个新键：草稿本身不落盘（配置原文可能含口令，见 ConfigEditDrawer 头注释）。
  { key: 'infra.config.editDrawer.width.v1', usedBy: 'ConfigEditDrawer(useResizableDrawer)', purpose: '配置编辑抽屉宽度记忆' },
  // 2026-11-21 W-CFG：配置原文抽屉校验开关（行号槽标色 + 问题面板的体检态，默认关）
  { key: 'infra.config.contentValidate.v1', usedBy: 'ConfigContentDrawer(contentValidator)', purpose: '配置原文校验开关' },
  { key: 'infra.config.railWidth.v1', usedBy: 'ConfigCenterPage', purpose: '分组栏宽度记忆（160–520）' },
  { key: 'infra.config.railCollapsed.v1', usedBy: 'ConfigCenterPage', purpose: '分组栏收起状态' },
  // 2026-11-21 波7 K12：主列表列宽三轨（分组/格式/对比钮）拖拽记忆，数组逐列 96–480
  { key: 'infra.config.colWidths.v1', usedBy: 'ConfigCenterPage', purpose: '主列表列宽三轨记忆（数组，逐列 96–480，默认 160/176/84）' },
  // 2026-11-19：接入与规则页契约侧栏三件套（拖宽/折行开关）
  { key: 'infra.sources.contractWidth.v1', usedBy: 'SourcesPage', purpose: '契约侧栏宽度记忆（260–560，双击复位 380）' },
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
  { key: 'infra.mcp.keyColWidths.v1', usedBy: 'McpAccessPage', purpose: '密钥表格视图两可压轨列宽记忆（数组，逐列 60–420）' },
  { key: 'infra.mcp.toolsSplitWidth.v1', usedBy: 'McpAccessPage', purpose: '02 工具目录列表↔详情分栏宽度记忆（320–860，双击复位 560）' },
  // 2026-11-21 R117 尾批：拉伸能力补齐到剩余固定宽弹层——连接域两抽屉 + 全局两件套
  // 走 useResizableDrawer；复制诊断 Modal 是居中 Modal 形态（左缘手柄/视口算宽都是
  // Drawer 右贴几何专用），改三档宽度 S/M/L 切换钮 + 档位记忆（S=560 即原固定宽）
  { key: 'infra.connections.fieldCopyDrawer.width.v1', usedBy: 'FieldCopyDrawer(useResizableDrawer)', purpose: '字段复制抽屉宽度记忆' },
  { key: 'infra.connections.redisProbeDrawer.width.v1', usedBy: 'RedisProbeDrawer(useResizableDrawer)', purpose: 'Redis Key 探活抽屉宽度记忆' },
  { key: 'infra.app.manualCopyDrawer.width.v1', usedBy: 'ManualCopyDrawer(useResizableDrawer)', purpose: '手动复制兜底抽屉宽度记忆' },
  { key: 'infra.app.hotkeyPanel.width.v1', usedBy: 'HotkeyPanel(useResizableDrawer)', purpose: '键盘速查抽屉宽度记忆' },
  { key: 'infra.app.copyDiagModal.size.v1', usedBy: 'CopyDiagnosticsModal', purpose: '复制诊断 Modal 宽度档位（S/M/L，默认 S=560）' },
  // 2026-11-21 波6（W-MCP-A）：MCP 页三处硬分栏补拖宽手柄——01 总览/02 资源面/03 客户端
  // （同页 02 工具分栏与 05 台账分栏的 mcp-inspector-handle 范式收尾，用户实报「无法拉伸」）
  { key: 'infra.mcp.overviewSplitWidth.v1', usedBy: 'McpAccessPage', purpose: '01 总览 矩阵↔体检分栏宽度记忆（280–720，双击复位 400）' },
  { key: 'infra.mcp.surfaceSplitWidth.v1', usedBy: 'McpAccessPage', purpose: '02 资源面↔提示词面分栏宽度记忆（300–860，双击复位 540）' },
  { key: 'infra.mcp.clientsSplitWidth.v1', usedBy: 'McpAccessPage', purpose: '03 客户端矩阵↔详情分栏宽度记忆（400–960，双击复位 640）' },
  // 2026-11-21 波7 K5（聚合识别三件套）：实例×类型矩阵 / 跨源审计两抽屉拖宽记忆
  // + 接入与规则页读数带收起（六页读数带收起补齐的最后一块）
  { key: 'infra.locator.matrixDrawer.width.v1', usedBy: 'InstanceTypeMatrixDrawer(useResizableDrawer)', purpose: '实例×类型热力矩阵抽屉宽度记忆' },
  { key: 'infra.locator.auditDrawer.width.v1', usedBy: 'AdoptionAuditDrawer(useResizableDrawer)', purpose: '跨源与孤儿审计抽屉宽度记忆' },
  { key: 'infra.sources.overviewCollapsed.v1', usedBy: 'SourcesPage(useChromeCollapse)', purpose: '接入与规则页读数带收起状态' },
];
