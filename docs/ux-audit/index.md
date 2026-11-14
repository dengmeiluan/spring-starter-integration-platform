# index 组布局与三态审计清单（2026-08-08）

> 方式：静态全量复扫（index 组 5 视图 + data 组 BulkEditorView 顺带，逐文件通读 + router 注册核对）。
> 检查单：DESIGN_SPEC §9 七条 + 三态契约（loading 骨架 → error 内联面板含重试 → EmptyState → 正常渲染）。
> 级别：A 功能性 bug / B 三态缺失或布局硬伤 / C 体验打磨 / D 无需改动。
> 修复：批 12b `c8aa462`（过 spec 合规 + 代码质量双审；vitest 55 文件 917 用例全绿、build 绿）。
> 断点：本组 1000→1100 归一已先行完成（`039fc70`，含 AliasesView/MappingView/MappingDesignerView；BulkEditorView 随 12b 完成）。
> F1 实证（2026-08-08，2.3.0 候选包 7789 真机）：53 页全量复扫错误 0 / 横向溢出 0；/indices 截断 15→21 为 IndexHub 索引名省略生效（§9.5 设计内省略，`:title` 全名可达）；报告固化为新基线 `baseline.json`。

## 概况

- 6 文件分级：**A 0 / B 1 / C 14 / D 1**（D：AliasesView——search 组复扫已评 D 级四态范本，本轮确认无新变化）。
- 旧轨 CSS 变量（--muted/--fg/--card-bg 等）双轨混用确认为 C 级风格项（theme.css L73-92 有别名兜底，非样式裸奔），跨文件收口批次统一处理（search.md 下轮登记在册），本轮未动。
- 路由勘误：BulkEditorView 实际注册在 data 组（router.ts L73，nav「Bulk 编辑」有入口），非此前认为的「无 nav 组隐藏路由」——search.md 登记措辞以本文件为准。

## B 级（已修，批 12b）

| # | 文件 | 现象 | 修复 | 状态 |
|---|------|------|------|------|
| B1 | BulkEditorView | 请求级失败仅 toast 且不清 result——旧「✓ 全部成功」徽标残留，比 R91b「失败伪装空态」更进一步的「失败伪装成上次成功」 | `submitErr` 内联面板（全文+重试）与结果卡互斥；提交前清 submitErr；catch 清 result | ☑ |

## C 级（14 条 + BulkEditor 顺带 3 条，全部已修）

**BulkEditorView**：执行按钮 spin +「执行中…」文案切换；页头 `.be-hd-*` 收敛全局 `.page-head/.hd-ic/.sub`（`.be-hd-r` 特有修饰保留）；断点 1000→1100（过时注释同步更正）；间距落梯 18 条（5→4/6→8/9·10→12/14→16，亚阶梯不动）。
**MappingView**：页头收敛（Braces 图标+「Mapping」+索引名入 .sub）；loading 圆环改 SkeletonBox×8（照 IndexSettingsView 范本）；`.mp-title` 长索引名 `.mono-trunc` + `:title`；间距落梯。
**MappingDesignerView**：**C5 深链不自动加载**——`useIdxState({follow:true})` + onMounted 判空 doLoad + `watch(index)` 同步重载（审查 Important 修复：只 follow 不 watch 会出现「树是 A、写入 B」错配），兑现 R50 深链承诺；loading 文案改骨架（`.md-loading` 独立命名避开 emptyStatePadding 看守）；页头收敛；落梯。
**IndexSettingsView**：间距落梯 30+ 处；`.is-empty padding:40px` 按 emptyStatePadding.spec.ts 豁免锁定不动（注释记明）。
**SystemView**：补 §7 页头（Settings2+「系统索引」+副标题），退役单按钮 seg/switchWhich/.sy-bar 一并移除；running 骨架分支（与 resp/空态互斥）；`inspectErr` 内联失败提示+重试（清旧 chip 防陈旧误导）；`run()` 入口清 loadErr（审查观察项修复）；`.sy-retired` margin-bottom 叠加删除；落梯。

**审查修复合计**：MappingDesignerView follow 缺 watch（Important）、BulkEditor 重试 disabled 与主按钮对齐（`opsCount === 0` 防空提交）、Mapping/System `.page-head` margin-bottom 与 flex-gap 父容器叠加 28px（照 OverviewView 范本置 0）。

## 下轮登记

- **F1 机检比对**：/mapping、/mapping-designer、/index-settings、/aliases、/system、/bulk 六页跑 ux-audit，重点核对 MappingDesigner 深链自动加载、SystemView running 骨架、BulkEditor submitErr 互斥的真机表现。
- **MappingDesignerView/BulkEditorView 旧轨变量**随跨文件双轨收口批次处理（search.md 登记在册）。
- **.is-empty padding:40px 豁免**长期挂账：emptyStatePadding.spec.ts 豁免清单若日后收紧，此项随动。
