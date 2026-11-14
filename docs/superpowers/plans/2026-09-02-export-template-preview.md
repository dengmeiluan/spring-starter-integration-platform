# 导出模板内容预览（复制/导出前「先看后拿」）实施计划

> 2026-09-02 规划。前序：全站产品化七项已发产线（回执 20260902172515）。
> 本计划是全站审计遗留的唯一 medium 项（#3），其余 #1/#2/#4-#9 已随 66bff5d 落地。

## Goal

用户在连接中心抽屉点「复制客户端配置」或打开导出预检抽屉前，能先看到将要生成的
Properties/YAML/JSON/ENV 产物内容（只读、脱敏），避免「粘贴到本地才知道对不对」。

## 安全约束（不可妥协）

1. 预览渲染**只用 safeFields**（`resolved.getSafeFields()`），绝不触碰
   `includeCredentials`/`allowedRevealFields` 路径——预览端点不得成为绕过
   secret reveal 门控的旁路。
2. 渲染入口复用 `InfrastructureBatchExportService` 同款管线：
   `templateRegistry.require(key).render(InfrastructureTemplateContext)`（见
   `InfrastructureBatchExportService.writeResolvedRecord` 280-318 行），
   不得另写第二套模板渲染。
3. 端点必须走与 preflight 相同的 audit 记录（`auditService.record(...)`，
   action=「导出模板预览」）与 snapshot 校验（snapshotVersion 不匹配返回
   SNAPSHOT_CHANGED 语义，不复读旧快照）。

## 已确认的接缝

- 前端请求类型已备好未用：`console/src/api/infrastructure.ts:277`
  `InfrastructureConnectionTemplatePreviewRequest {connectionId, snapshotVersion,
  format, stack?, stackVersion?}`。
- 单连接+单模板渲染原语：`InfrastructureBatchExportService.writeResolvedRecord`
  内 `InfrastructureTemplateContext.builder()...build()` + `renderer.render(context)`
  → `Map<String, byte[]>`（filename→内容）。
- 连接解析：secret reveal / redis-key probe 已有「connectionId+snapshotVersion →
  ResolvedInfrastructureConnection」通道（`InfrastructureConnectionResolver`），
  preview 直接复用，勿新增解析路径。
- format→templateKey 映射：导出前端的 templateFamilyOf/templateKeysOfFamily
  （console 侧）与后端 `templateRegistry` 的 key 一致；preview 按 format 选
  registry 第一个可用 key 即可（与导出同序）。

## Tasks

### Task 1: 后端预览服务方法
`InfrastructureBatchExportService`（或 coordinator）新增：
`InfrastructureExportTemplatePreviewVO previewTemplate(PreviewRequest, InfraUser)`：
1. selectionResolver 解析单连接（按 connectionId+snapshotVersion）。
2. `exportPolicy.classify` 单项判定——非 READY（PRODUCTION_CONFIRMATION 等）
   返回 `{renderable:false, blockReason}`，绝不渲染。
3. 渲染第一个匹配模板 → `content`（UTF-8 解码，封顶 64KB 截断标记）+ `filename`。
4. `auditService.record(receiptId, user, "导出模板预览", ..., true)`。
- 测试：READY 渲染 / blockReason / 快照变更 / 内容无 secret 字段值四断言
  （沿用 InfrastructureBatchExportServiceTest 既有夹具）。

### Task 2: 后端端点
`InfrastructureConnectionController` 加 `POST /{connectionId}/template-preview`
（@PreAuthorize 与 preflight 同款 view 权限；DTO
`InfrastructureExportTemplatePreviewVO {renderable, blockReason, filename,
content, truncated}` 放 vo 包）。

### Task 3: 前端
1. api/infrastructure.ts：补 VO 类型与 `previewConnectionTemplate(...)` 请求函数
   （请求类型 277 行已存在）。
2. ExportDrawer：预检 items 表每行加「预览」按钮（或受控复制区）——弹层内
   `<pre className="infra-ddl-text">` 按 format 分流：JSON 走
   `jsonHighlightTokens`，Properties/YAML/ENV 走 mono+键名着色（可先 plain mono，
   键名着色后续增量）。
3. 契约测试：ExportDrawer 源码断言 preview 按钮 + infra-ddl-text 复用。

### Task 4: 发布
全量回归（后端 2931+ / console 714+ / tsc）→ starter `mvn -o clean install` →
quotehub `pull --rebase --autostash` → release.py → 产线 curl 预览端点
（200/脱敏断言）。

## 明确不做
- 预览不渲染任何 secret/reveal 字段（对照 includeCredentials 分支）。
- 不做 YAML/Properties 语法着色（本轮 mono 降级足够，键名着色后续增量）。
