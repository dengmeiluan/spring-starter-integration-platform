# 连接中心顶部单行工具头实施方案

> 2026-09-03 规划。前序：标题移除/KPI 单层横排/横幅空态归零已发产线（20260903124056）。
> 用户最终诉求：KPI 行 + chips 行压缩成一行。宽度预算已验证可行（1603 < 1870）。

## 目标形态（两行）

```
行 1 (40px, 单行工具带):
  [301 连接][156 可复用][267 待验][69 元数据][107 生产]  ← KPI 五卡单层紧凑(470px)
  [✔4/4][⚠0/100]                                        ← 健康徽章,快照ID/进度线收进 tooltip(120px)
  [↻ 刷新来源]                                           ← 96px
  [⌘K][常用视图]                                         ← 图标化(64px,Tooltip 留文字)
  [全部301|数据库109|消息队列95|缓存63|搜索17|管道6|向量5|外部3|对象3]  ← 架构分段(853px, margin-left:auto 右置)
  条件 chips(激活筛选时)内联于分段左侧

行 2 (32px): 搜索框(flex) + 环境/产品/状态下拉 + 更多筛选
表格区: ~930px (92%)
```

窄屏(<1500) flex-wrap 自然降级两行——可接受响应式。

## 实施步骤

### Task 1: ConnectionHealthBand 紧凑化
- 快照 ID `903-034267-1`、验证进度线（未验证 0/100）收进 Tooltip；
  行内只留 `✔{reachable}/{total}` `⚠{pending}` 两枚彩色徽章
- 文件: `console/src/pages/ConnectionHealthBand.tsx`（104 行）

### Task 2: 面板/视图图标化
- 命令面板按钮 → `<Button size="small" icon={<CommandOutlined />}>`（Tooltip 留「命令面板 Ctrl+K」）
- 常用视图 → Dropdown 图标化（AppstoreOutlined）
- 文件: `console/src/features/connections/ToolbarFilters.tsx`（chips 行头部）

### Task 3: 两行合并
- ConnectionsPage：`infrastructure-summary` 行内追加 chips+分段
  （自 ToolbarFilters 移出 Segmented 与面板/视图按钮，或以 slot 传入）；
  筛选行（搜索+下拉）保持第二行
- 顺序：KPI 五卡 → 健康 → 刷新 | 命令面板/常用视图 | 架构分段
- chips 行（命令面板/常用视图）随移

### Task 4: 发布验证
- 回归 714+tsc → install → release → IAB 实测行 1 高度 40px、表格 ≥900px

## 安全约束
- 刷新守卫（production/permission）语义不变，仅位置移动
- 命令面板快捷键 Ctrl+K 不变
- 契约测试 connectionsPageContract 相应断言演进
