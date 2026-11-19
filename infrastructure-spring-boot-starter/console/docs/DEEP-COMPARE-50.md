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

### R5+ 待办(CMP backlog,按 移植成本/收益 排序,斥候 24 条法则已核 infra 现状)
- R5 [CMP] Ctrl+F 表内查找+命中游标(法则 15/16):连接中心/资源中心两主表——大件,单独一轮
- R6 [CMP] 表格偏好 preset 命名快照(法则 7):infra 已有 tablePrefs v2(列显隐/密度/列宽/
  列序/冻结,六件套已齐),差「命名快照/应用/删除」
- R7 [CMP] 列宽柄键盘微调 ±32 + Enter=fitCol(法则 8):分栏键盘调宽已齐,列宽柄未接
- R8 [CMP] 行导航 Enter/E/Ctrl+C 语义表(法则 18):infra 行已有 roving,差单键操作语义
- R9 [CMP] th.sortable 全局键盘可达(法则 19)
- R10 [CMP] Enter 分层:表单弹窗 vs 确认层(法则 20)
- R11 [CMP] toast 附动作按钮(「已切换→打开工作区」闭环)
- R12 [CMP] 筛选回声「已筛选 N 列·shown/total」+一键清除(法则 24)
- R13 [CMP] 结果过期 stale 提示(法则 24)
- R14 [CMP] ⌘K fuzzy 子序列打分(法则 2,19 行纯函数)
- R15 [CMP] ⌘K 覆盖 MCP/Sources/Links 页(法则 1,现仅三中心有)
- R16 [DET] DOCTOR 区小灰字提亮(R1 留档)
- R17 [DET] 外壳导航分隔线提档(R1 留档)
- …(其余按实报续排)
