import {
AutoComplete,
Button,
Checkbox,
Input,
InputNumber,
Select,
Switch
} from 'antd';
import { CodeBlock } from '../../components/console/CodeBlock';
import { ShowMoreRow } from '../../components/console/ShowMoreRow';
import { FoldSection } from '../../components/FoldSection';
import { KeyValueList } from '../../components/KeyValueList';
import SemanticTag from '../../components/SemanticTag';
import {
SCOPE_FIELD_GROUPS,
SCOPE_OVERRIDE_MATCH_KEYS,
SCOPE_PRESETS,
matchScopePreset,
normalizeFieldSelection,
normalizeNamespaces,
scopeOverrideMatchSummary,
type ScopeOverrideMatchKey
} from '../../features/mcp/scopePolicyView';
import { CREDENTIAL_SCOPES,OVERRIDE_VALUE_PLACEHOLDERS,PRODUCTION_WRITE_LABEL,TEMP_SCOPE_DAYS } from './mcpAccessModel';
import type { McpWorkbenchModel } from './useMcpWorkbench';

export function McpKeyForm({ model }: { model: McpWorkbenchModel }) {
  const { formOpen, formRef, keyFormKeyDown, editingId, draft, templateFrom, setIssueDrawerOpen, setFormOpen, formNameRef, setDraft, caller, limits, activeCap, applyTempScope, tempScopeApplied, defaultCredentialScope, overrideToolOptions, overrideActionOptions, scopePreviewLoading, runScopePreview, scopePreviewError, scopePreviewModel, tools, allowedToolsExpanded, ALLOWED_TOOLS_REVEAL_STEP, setAllowedToolsExpanded, overview, submitting, draftMissing, submitDraft } = model;
  const keyForm = formOpen ? (
    <section
      className="mcp-card mcp-form"
      aria-label="签发或编辑密钥"
      ref={formRef}
      onKeyDown={keyFormKeyDown}
    >
      <div className="mcp-card-head">
        <span className="mcp-card-title">{editingId ? `编辑「${draft.name}」` : '签发新 key'}</span>
        {!editingId && templateFrom ? (
          // 打开就是填好的，得说清「按哪把填的」——否则用户会以为面板记错了
          <span className="mcp-card-note">模板 · {templateFrom}</span>
        ) : null}
        <button type="button" className="mcp-link-button" onClick={() => setIssueDrawerOpen(true)}>抽屉向导</button>
        <button type="button" className="mcp-link-button" onClick={() => setFormOpen(false)}>收起</button>
      </div>
      <div className="mcp-form-grid">
        <label className="mcp-field">
          <span className="mcp-field-label">名称（≤80）</span>
          {/* placeholder 原来写死成 `cursor-readonly`——那是一个真实 key 的样子，用户会以为
              已经填好了（紧接着「还差: 名称」又提示必填，两头打架）。改纯提示语；模板签发时给建议名。 */}
          <Input
            ref={formNameRef}
            size="small"
            maxLength={80}
            value={draft.name}
            placeholder={templateFrom ? `可填 ${templateFrom}-copy` : '请输入名称（必填）'}
            onChange={(event) => setDraft({ ...draft, name: event.target.value })}
          />
        </label>
        {!editingId && caller?.canManageAll ? (
          <label className="mcp-field">
            <span className="mcp-field-label">归属用户（代签）</span>
            <Input
              size="small"
              value={draft.owner}
              placeholder={caller?.username ?? '留空 = 自己'}
              onChange={(event) => setDraft({ ...draft, owner: event.target.value })}
            />
          </label>
        ) : null}
        <label className="mcp-field">
          <span className="mcp-field-label">写总闸（allowWrite）</span>
          <span className="mcp-actions-row">
            <Switch
              size="small"
              checked={draft.allowWrite}
              onChange={(checked) => setDraft({ ...draft, allowWrite: checked })}
              aria-label="允许非生产写操作总闸"
            />
            <span className="mcp-muted">{draft.allowWrite ? '允许非生产写' : '纯只读'}</span>
          </span>
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">角色</span>
          {/* 包在 <label> 里也不够：antd Select 的内层 input 是 `role=combobox`，
              读屏从包裹 label 拿不到名字（实测无障碍树里它是「组合框，空白」）。显式给 aria-label。 */}
          {/* R55（2026-11-19 用户实报「下拉名字看不全」）：宿主角色档位多时翻页找角色
              很费——加 showSearch 可检索（按 label，即角色名本身；antd 默认忽略大小写）。
              其余短枚举下拉（时间窗/状态/耗时这类四五项）不加检索，保持克制。 */}
          <Select
            size="small"
            aria-label="新密钥的角色"
            showSearch
            optionFilterProp="label"
            value={draft.role}
            disabled={Boolean(editingId)}
            onChange={(value) => setDraft({ ...draft, role: value })}
            options={[
              { value: '', label: '跟随签发人档位' },
              // 2026-11-20 用户实报「下拉看不全」收尾（R55 同族）：下拉默认与触发器同宽，
              // 角色名长于控件时 option 被 textEllipsis 截断且悬停无全文——弹层宽度放开
              // （popupMatchSelectWidth=false）+ option 挂 title 兜底（弹层更宽仍可能不够）。
              ...Object.keys(limits.roleCaps ?? {}).map((role) => ({ value: role, label: role, title: role })),
            ]}
            popupMatchSelectWidth={false}
          />
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">每分钟请求</span>
          <InputNumber
            size="small"
            min={1}
            max={activeCap?.requestsPerMinute}
            value={draft.requestsPerMinute}
            onChange={(value) => setDraft({ ...draft, requestsPerMinute: Number(value ?? 60) })}
          />
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">每日配额</span>
          <InputNumber
            size="small"
            min={1}
            max={activeCap?.dailyQuota}
            value={draft.dailyQuota}
            onChange={(value) => setDraft({ ...draft, dailyQuota: Number(value ?? 5000) })}
          />
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">每月配额</span>
          <InputNumber
            size="small"
            min={1}
            max={activeCap?.monthlyQuota}
            value={draft.monthlyQuota}
            onChange={(value) => setDraft({ ...draft, monthlyQuota: Number(value ?? 100000) })}
          />
        </label>
        <label className="mcp-field">
          <span className="mcp-field-label">有效期（天，0=不过期）</span>
          <InputNumber
            size="small"
            min={0}
            max={activeCap?.maxExpiresInDays ?? 3650}
            value={draft.expiresInDays}
            onChange={(value) => setDraft({ ...draft, expiresInDays: Number(value ?? 0) })}
          />
        </label>
        {/* 2026-11-21 波8 任务3：临时口径快捷入口——一次点击同时落「窄口径 + 短命」。
            有效期用现有 key 级 expiresInDays 机制表达（不动 schema），到期即整把 key
            失效；窄口径 = 预设选中的收窄集（未勾任何则套「仅连接串」），见 applyTempScope。
            放在有效期输入框旁：用户心智里「临时」是对有效期的修饰，不是独立开关。 */}
        <div className="mcp-actions-row">
          <button type="button" className="mcp-link-button" onClick={applyTempScope}>
            临时口径（{TEMP_SCOPE_DAYS} 天）
          </button>
          {tempScopeApplied ? (
            <span className="mcp-note mcp-note-tight" role="status">
              {draft.expiresInDays} 天后自动失效，到期请重新签发
            </span>
          ) : null}
        </div>
        <label className="mcp-field">
          <span className="mcp-field-label">凭据口径</span>
          {/* 2026-11-20 凭据口径四档（后端 McpCredentialScope）：决定这把 key 调工具时
              信封里的凭据字段露到哪层。短枚举下拉不加 showSearch（与角色下拉的取舍注释同口径）；
              每档一句说明放在下方的动态 note——塞进 option 里长说明会被下拉框截断。 */}
          <Select
            size="small"
            aria-label="新密钥的凭据口径"
            value={draft.credentialScope}
            onChange={(value) => setDraft({ ...draft, credentialScope: value })}
            options={CREDENTIAL_SCOPES.map((scope) => ({ value: scope.value, label: scope.label }))}
          />
        </label>
      </div>
      {/* 当前档的一句话说明：口径是「字段露到哪层」的承诺，选了却不解释等于让用户盲选 */}
      <p className="mcp-note mcp-note-tight">
        凭据口径 · {CREDENTIAL_SCOPES.find((scope) => scope.value === draft.credentialScope)?.label}：
        {CREDENTIAL_SCOPES.find((scope) => scope.value === draft.credentialScope)?.note}
        {/* 默认档非 full 时说清「默认是谁定的」：否则「完整（默认）」这类字样会被读成
            本页硬编码，而它实际由宿主 infrastructure.mcp.default-credential-scope 决定。 */}
        {defaultCredentialScope !== 'full'
          ? '（本表单的默认档由宿主 infrastructure.mcp.default-credential-scope 决定）'
          : ''}
      </p>
      {/*
        字段级收窄（2026-11-21 K7）：口径四档回答「露到哪一层」，用户原话要的是
        「最多能查到连接串/账号，暂时不提供密码——这类细粒度控制」——同一档里还想
        再挑字段。三个刻意决定：
        ① 默认收起（details/summary，零 JS 状态零新 CSS）：不收窄的签发（绝大多数）
           不该被 15 个勾选框顶下去；
        ② 勾了才收窄：**未勾任何 = 不限制**（与后端 null 语义一致），勾选只收不放——
           这句话必须写在面板里，否则「勾了 username 没勾 url」会被读成「只露 username」
           之外还能顺带看到别的；
        ③ 密码/secret 永不在可选列表：任何口径都不透密码，列成可勾选项本身就是误导。
      */}
      <FoldSection
        className="mcp-details"
        summaryClassName="mcp-details-summary"
        bodyClassName="mcp-details-body"
            summary={(<span className="infra-fold-text">字段级收窄（{draft.fieldAllowlist.length
            ? `已勾 ${draft.fieldAllowlist.length} 项 · 只放行所列字段`
            : '未启用 · 默认不限制'}）
          {draft.namespaces.length ? ` · ns ${draft.namespaces.length} 个` : ''}
          {draft.environments.length ? ` · 环境 ${draft.environments.join('/')}` : ''}</span>)}
          >
          <p className="mcp-note mcp-note-tight">
            勾选即只放行所列字段，只收不放；未勾任何 = 不限制（随口径四档走）。
            密码/secret 永不在可选列表——任何口径都不透。
          </p>
          {/*
            预设档位（2026-11-21 波8 任务2）：一排 mcp-link-button 快捷钮，点击同时落
            credentialScope 与 fieldAllowlist（等价于手动选档+逐组勾选的快捷方式）。
            激活态命中判定走 matchScopePreset（集合相等——用户手工勾到同集合也该亮，
            预设不是「只能从预设来」）；语义口径随 R189 迁移（后端 McpCredentialPolicy）：
            字段可见 = 档允许族 ∩ 有效 allowlist（非 full 档在族内收窄，不再无条件清空）
            ——预设仍只有「full+收窄清单」与「meta+无清单」两种形态（meta 档允许族为空，
            「meta+挑字段」不存在），非 full 档的族内收窄交给字段级收窄面板、不设预设。
          */}
          <div className="mcp-actions-row" role="group" aria-label="凭据口径预设">
            <span className="mcp-field-label">预设：</span>
            {SCOPE_PRESETS.map((preset) => {
              const active = matchScopePreset(draft.credentialScope, draft.fieldAllowlist) === preset.key;
              return (
                <button
                  key={preset.key}
                  type="button"
                  className={`mcp-link-button${active ? ' is-active' : ''}`}
                  aria-pressed={active}
                  title={preset.hint}
                  onClick={() => setDraft({
                    ...draft,
                    credentialScope: preset.credentialScope,
                    // null = 不限制 → 空勾选集（后端 null 语义）；数组 → 直接替换勾选集
                    fieldAllowlist: preset.fieldAllowlist ? [...preset.fieldAllowlist] : [],
                  })}
                >
                  {preset.label}
                </button>
              );
            })}
          </div>
          {SCOPE_FIELD_GROUPS.map((group) => {
            const picked = group.fields.filter((item) => draft.fieldAllowlist.includes(item.field)).length;
            return (
              <div className="mcp-field-group" key={group.key}>
                <span className="mcp-field-label">
                  {group.label}（{picked}/{group.fields.length}）——{group.hint}
                </span>
                <div className="mcp-check-grid">
                  {group.fields.map((item) => (
                    <Checkbox
                      key={item.field}
                      checked={draft.fieldAllowlist.includes(item.field)}
                      onChange={(event) => setDraft({
                        ...draft,
                        fieldAllowlist: normalizeFieldSelection(event.target.checked
                          ? [...draft.fieldAllowlist, item.field]
                          : draft.fieldAllowlist.filter((field) => field !== item.field)),
                      })}
                    >
                      {/* 与工具白名单同款：label 挂 title 悬停看 wire 名（勾的值就是它） */}
                      <span title={item.field}>{item.label}</span>
                    </Checkbox>
                  ))}
                </div>
                <div className="mcp-actions-row">
                  {/* 组内全选/清空：mcp-link-button 同「显示全部」形态，零新样式 */}
                  <button
                    type="button"
                    className="mcp-link-button"
                    onClick={() => setDraft({
                      ...draft,
                      fieldAllowlist: normalizeFieldSelection([
                        ...draft.fieldAllowlist,
                        ...group.fields.map((item) => item.field),
                      ]),
                    })}
                  >
                    全选本组
                  </button>
                  <button
                    type="button"
                    className="mcp-link-button"
                    onClick={() => setDraft({
                      ...draft,
                      fieldAllowlist: draft.fieldAllowlist.filter(
                        (field) => !group.fields.some((item) => item.field === field),
                      ),
                    })}
                  >
                    清空本组
                  </button>
                </div>
              </div>
            );
          })}
          <div className="mcp-field-group">
            <span className="mcp-field-label">环境标识（{draft.environments.length} 个）</span>
            {/* 一键环境标识（2026-11-24）：tags 开放词表（宿主自定义环境名），留空 = 不限制。
                生产环境即使列入也仍需超管权限——这里只收窄可见面，绝不放大权限。 */}
            <Select
              mode="tags"
              size="small"
              aria-label="新密钥的环境标识限定"
              value={draft.environments}
              onChange={(value) => setDraft({ ...draft, environments: normalizeNamespaces(value) })}
              placeholder="qa / uat"
              popupMatchSelectWidth={false}
            />
            <p className="mcp-note mcp-note-tight">
              留空 = 不限制；填 qa/uat 后该 key 的连接、配置与导出都只看得见这些环境。
              生产环境另需超级管理员权限（本项只收窄可见范围，放不开任何写能力）。
            </p>
          </div>
          <div className="mcp-field-group">
            <span className="mcp-field-label">命名空间（{draft.namespaces.length} 个）</span>
            {/* mode=tags：ns 是开放词表（宿主自定义），不能给死 options；aria-label
                同权限串下拉的裁决——读屏从包裹 label 拿不到组合框名字。 */}
            <Select
              mode="tags"
              size="small"
              aria-label="新密钥的命名空间限定"
              value={draft.namespaces}
              onChange={(value) => setDraft({ ...draft, namespaces: normalizeNamespaces(value) })}
              placeholder="prod"
              popupMatchSelectWidth={false}
            />
            <p className="mcp-note mcp-note-tight">
              留空 = 不限制；仅约束连接与配置查询（infra_connections / infra_configs），
              资源面按 URI 寻址、不适用命名空间维度——如实标注，别让人以为它护住了一切。
            </p>
          </div>
          {/*
            按连接覆盖（2026-11-21 波8 任务4；2026-11-22 match 键扩五选一）——用户
            「细维度」诉求的完整答案：基线（上面的勾选）之上，按命中维度（productType/
            environment/connectionId 三键看连接行坐标，tool/action 两键看调用面——调了
            哪个工具/哪个动作）再收窄。后端语义：命中行的有效口径 = 基线 ∩ 条目清单，
            **只收不放**（override 不能比基线宽）；expiresAt 到期条目自动失效回基线；
            密码类字段进不了条目清单（签发链 400，红线任何口径/覆盖不可见）。
            简版形态：每条 = match 五选一下拉 + match 值 + 可选 ISO 到期 + 复用 23 键勾选组；
            tool 值走工具目录 Select（单选等值匹配），action 值走 AutoComplete 自由输入
            （动作全集前端没有权威清单，候选只是各工具 actions 的已知并集）。
          */}
          <div className="mcp-field-group">
            <div className="mcp-actions-row">
              <span className="mcp-field-label">
                按连接覆盖（{draft.scopeOverrides.length} 条{draft.scopeOverrides.length ? ' · 命中行再收窄' : ''}）
              </span>
              <button
                type="button"
                className="mcp-link-button"
                onClick={() => setDraft({
                  ...draft,
                  scopeOverrides: [
                    ...draft.scopeOverrides,
                    { matchKey: 'productType', matchValue: '', fieldAllowlist: [], expiresAt: '' },
                  ],
                })}
              >
                添加覆盖
              </button>
            </div>
            <p className="mcp-note mcp-note-tight">
              对命中的连接行在基线之上再收窄（基线 ∩ 覆盖清单，只收不放——覆盖不能比基线宽）；
              expiresAt 到期自动回基线；密码任何口径/覆盖都不可见。留空 = 不启用。
            </p>
            {draft.scopeOverrides.map((item, index) => (
              <div className="mcp-field-group" key={`scope-override-${index}`}>
                <div className="mcp-actions-row">
                  <Select
                    size="small"
                    aria-label={`覆盖条件维度 ${index + 1}`}
                    value={item.matchKey}
                    onChange={(value) => setDraft({
                      ...draft,
                      scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                        i === index ? { ...entry, matchKey: value as ScopeOverrideMatchKey } : entry
                      )),
                    })}
                    options={SCOPE_OVERRIDE_MATCH_KEYS.map((meta) => ({
                      value: meta.key,
                      label: meta.label,
                      // 每键一句说明挂 option title（判例同权限串下拉：悬停看全量口径）
                      title: meta.hint,
                    }))}
                  />
                  {item.matchKey === 'tool' ? (
                    /* 工具名单选等值匹配（后端 wire 是单值）：选项=工具目录全集（与白名单
                       勾选同源），长工具名判例同权限串下拉——option title + 弹层宽度放开。 */
                    <Select
                      size="small"
                      aria-label={`覆盖条件值 ${index + 1}`}
                      value={item.matchValue || undefined}
                      allowClear
                      showSearch
                      optionFilterProp="label"
                      onChange={(value) => setDraft({
                        ...draft,
                        scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                          i === index ? { ...entry, matchValue: value ?? '' } : entry
                        )),
                      })}
                      options={overrideToolOptions}
                      placeholder={OVERRIDE_VALUE_PLACEHOLDERS.tool}
                      popupMatchSelectWidth={false}
                    />
                  ) : item.matchKey === 'action' ? (
                    /* 动作名自由输入（全集前端没有）：AutoComplete 只给已知动作并集做
                       提示性候选，形态判例同 ToolbarFilters 的「加条件」框。 */
                    <AutoComplete
                      size="small"
                      aria-label={`覆盖条件值 ${index + 1}`}
                      value={item.matchValue}
                      allowClear
                      onChange={(value) => setDraft({
                        ...draft,
                        scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                          i === index ? { ...entry, matchValue: value } : entry
                        )),
                      })}
                      options={overrideActionOptions}
                      placeholder={OVERRIDE_VALUE_PLACEHOLDERS.action}
                    />
                  ) : (
                    <Input
                      size="small"
                      aria-label={`覆盖条件值 ${index + 1}`}
                      value={item.matchValue}
                      placeholder={OVERRIDE_VALUE_PLACEHOLDERS[item.matchKey]}
                      onChange={(event) => setDraft({
                        ...draft,
                        scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                          i === index ? { ...entry, matchValue: event.target.value } : entry
                        )),
                      })}
                    />
                  )}
                  <Input
                    size="small"
                    aria-label={`覆盖到期时间 ${index + 1}（可选）`}
                    value={item.expiresAt}
                    placeholder="到期（可选，ISO-8601 如 2026-12-01T00:00:00Z）"
                    onChange={(event) => setDraft({
                      ...draft,
                      scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                        i === index ? { ...entry, expiresAt: event.target.value } : entry
                      )),
                    })}
                  />
                  <button
                    type="button"
                    className="mcp-link-button"
                    onClick={() => setDraft({
                      ...draft,
                      scopeOverrides: draft.scopeOverrides.filter((_, i) => i !== index),
                    })}
                  >
                    删除
                  </button>
                </div>
                {/* 每条一行的 match 摘要（列表态人读文本）：「工具=infra_connections」
                    「动作=get」这类短名形态，键说明跟随当前选择（判例同口径四档的动态 note）。 */}
                <p className="mcp-note mcp-note-tight">
                  命中:{scopeOverrideMatchSummary(item.matchKey, item.matchValue)}
                  ——{SCOPE_OVERRIDE_MATCH_KEYS.find((meta) => meta.key === item.matchKey)?.hint ?? ''}
                </p>
                {/* tool/action 空值行内提示：这两键空条目会被提交侧静默过滤（以为生效
                    实际没有），与保存闸（draftMissing）同判据,在这里先说清楚。 */}
                {(item.matchKey === 'tool' || item.matchKey === 'action') && !item.matchValue.trim() ? (
                  <p className="mcp-field-error">
                    按{SCOPE_OVERRIDE_MATCH_KEYS.find((meta) => meta.key === item.matchKey)?.shortLabel}的值未填,该条目不会生效——填写后才能保存
                  </p>
                ) : null}
                {SCOPE_FIELD_GROUPS.map((group) => {
                  const picked = group.fields.filter((fieldItem) => item.fieldAllowlist.includes(fieldItem.field)).length;
                  return (
                    <div className="mcp-field-group" key={`scope-override-${index}-${group.key}`}>
                      <span className="mcp-field-label">
                        覆盖放行 · {group.label}（{picked}/{group.fields.length}）
                      </span>
                      <div className="mcp-check-grid">
                        {group.fields.map((fieldItem) => (
                          <Checkbox
                            key={fieldItem.field}
                            checked={item.fieldAllowlist.includes(fieldItem.field)}
                            onChange={(event) => setDraft({
                              ...draft,
                              scopeOverrides: draft.scopeOverrides.map((entry, i) => (
                                i === index
                                  ? {
                                    ...entry,
                                    fieldAllowlist: normalizeFieldSelection(event.target.checked
                                      ? [...entry.fieldAllowlist, fieldItem.field]
                                      : entry.fieldAllowlist.filter((field) => field !== fieldItem.field)),
                                  }
                                  : entry
                              )),
                            })}
                          >
                            <span title={fieldItem.field}>{fieldItem.label}</span>
                          </Checkbox>
                        ))}
                      </div>
                    </div>
                  );
                })}
              </div>
            ))}
          </div>
          {/*
            口径试算（scope-preview）：合成样例的 before/after 对照——回答「勾成这样，
            工具面看到什么」。样例由后端合成（不读真实连接），试算本身不构成泄密面。
          */}
          <div className="mcp-field-group">
            <div className="mcp-actions-row">
              <span className="mcp-field-label">口径试算（合成样例，非真实数据）</span>
              <Button size="small" loading={scopePreviewLoading} onClick={() => void runScopePreview()}>
                试算当前组合
              </Button>
            </div>
            {scopePreviewError
              ? <p className="mcp-note mcp-note-tight">{scopePreviewError}</p>
              : null}
            {scopePreviewModel ? (
              <div className="mcp-inspector-body">
                {/* notes 渲染档：服务端边注（合成样例口径/ns 边界），逐条一档 */}
                {scopePreviewModel.notes.map((note) => (
                  <p className="mcp-note mcp-note-tight" key={note}>{note}</p>
                ))}
                <div className="mcp-actions-row">
                  <span className="mcp-field-label">连接行对照（字段 · 收窄前 → 收窄后）</span>
                </div>
                <KeyValueList
                  columns={1}
                  density="compact"
                  ariaLabel="连接行对照"
                  items={scopePreviewModel.connectionRows.map((row) => ({
                    key: row.field,
                    label: row.field,
                    value: row.changed ? `${row.before} → ${row.after}` : row.before,
                    mono: true,
                  }))}
                />
                <div className="mcp-actions-row">
                  <span className="mcp-field-label">配置片段打码对照</span>
                </div>
                <KeyValueList
                  columns={2}
                  density="compact"
                  bordered
                  ariaLabel="配置片段打码对照"
                  items={[
                    { key: 'before', label: '收窄前', value: <CodeBlock lang="properties" text={scopePreviewModel.configBefore || '—'} /> },
                    { key: 'after', label: '收窄后', value: <CodeBlock lang="properties" text={scopePreviewModel.configAfter || '—'} /> },
                  ]}
                />
                <div className="mcp-actions-row">
                  <span className="mcp-field-label">字段裁决（这个组合下露不露、为什么）</span>
                </div>
                <KeyValueList
                  columns={1}
                  density="compact"
                  ariaLabel="字段裁决"
                  items={scopePreviewModel.fieldVerdicts.map((verdict) => ({
                    key: verdict.field,
                    label: verdict.field,
                    value: (
                      <span className={verdict.visible ? undefined : 'mcp-muted'}>
                        {verdict.visible ? '可见' : '不透'}{verdict.reason ? `——${verdict.reason}` : ''}
                      </span>
                    ),
                  }))}
                />
              </div>
            ) : (!scopePreviewError && !scopePreviewLoading ? (
              <p className="mcp-note mcp-note-tight">
                先试算再提交：对照表显示「勾成这样，工具面看到什么」（连接行字段与配置片段）。
              </p>
            ) : null)}
          </div>
        
          </FoldSection>
      {activeCap ? (
        <p className="mcp-note mcp-note-tight">
          角色上限：{activeCap.requestsPerMinute}/min · 日 {activeCap.dailyQuota} · 月 {activeCap.monthlyQuota} ·
          有效期 {activeCap.maxExpiresInDays} 天。超过上限的提交会被 400 拒绝——这里先把上限显示出来，
          而不是让人提交后才知道。
        </p>
      ) : null}

      <div className="mcp-field-group">
        <span className="mcp-field-label">工具白名单（{draft.allowedTools.length}/{tools.length}）</span>
        <div className="mcp-check-grid">
          {(allowedToolsExpanded ? tools : tools.slice(0, ALLOWED_TOOLS_REVEAL_STEP)).map((tool) => (
            <Checkbox
              key={tool.name}
              checked={draft.allowedTools.includes(tool.name)}
              onChange={(event) => setDraft({
                ...draft,
                allowedTools: event.target.checked
                  ? [...draft.allowedTools, tool.name]
                  : draft.allowedTools.filter((name) => name !== tool.name),
              })}
            >
              {/* 2026-11-20 用户实报「看不全」：网格列 180px 起，长工具名换行前先被挤窄——
                  label 内容包一层 span 挂 title（与 R62 工具 chip 同款悬停全文），零新 CSS。 */}
              <span title={tool.name}>{tool.name}</span>
            </Checkbox>
          ))}
        </div>
        {/* clamp 封顶内滚的渐进出口（2026-11-22 W-A1，同资源/提示词列表刀）：出口在
            滚动区外常驻视野（放进 grid 会变成一枚 180px 的窄格，client-grid 同款裁决）；
            clamp 保留不动——展开后内滚条自然变短，不承诺全屏铺开。 */}
        {tools.length > ALLOWED_TOOLS_REVEAL_STEP ? (
          <ShowMoreRow
            inline
            ariaExpanded={allowedToolsExpanded}
            label={allowedToolsExpanded ? `收起（只列前 ${ALLOWED_TOOLS_REVEAL_STEP} 项）` : `显示全部 ${tools.length} 项`}
            onClick={() => setAllowedToolsExpanded((current) => !current)}
          />
        ) : null}
      </div>

      <div className="mcp-field-group">
        <span className="mcp-field-label">
          权限串（{draft.permissions.length}）—— 与工具白名单是两级授权，缺一个都会被 403
        </span>
        {/* 它的 label 是旁边的 span（不是包裹它的 <label>），所以读屏拿不到名字——
            实测无障碍树里这个 `mode=tags` 的下拉是「组合框，空白」。显式给 aria-label。 */}
        <Select
          mode="tags"
          size="small"
          aria-label="新密钥的权限串"
          value={draft.permissions}
          showSearch
          optionFilterProp="label"
          onChange={(value) => setDraft({ ...draft, permissions: value })}
          // 2026-11-20 用户实报「下拉看不全」收尾：权限串长（infra:connection:view 这类），
          // 下拉默认与触发器同宽必截断——option 挂 title 给全文，弹层宽度放开。
          // 2026-11-22 W-A1 补 showSearch + optionFilterProp="label"：权限串几十条且
          // 同前缀（infra: 前的噪声占大半），键入即滤比肉眼扫快——与覆盖条件工具下拉同刀。
          options={(overview?.summary.permissions ?? []).map((permission) => ({ value: permission, label: permission, title: permission }))}
          placeholder="infra:connection:view"
          popupMatchSelectWidth={false}
        />
      </div>

      <p className="mcp-note mcp-note-tight">
        <SemanticTag tone="error">{PRODUCTION_WRITE_LABEL}</SemanticTag>
        {' '}与这里的选择无关：勾了写工具也只放行<b>非生产</b>写，生产写在代码层硬禁。
      </p>

      <div className="mcp-actions-row">
        <Button
          size="small"
          type="primary"
          loading={submitting}
          disabled={draftMissing.length > 0}
          aria-describedby="mcp-key-form-hint"
          onClick={() => void submitDraft()}
        >
          {editingId ? '保存修改' : '创建 key'}
        </Button>
        <Button size="small" onClick={() => setFormOpen(false)}>取消</Button>
        {/* 动态说出**还差哪一条**：原来只有一句静态说明，按钮为什么是灰的得自己去猜。
            role=status 让读屏在条件变化时播报（不是每次渲染都打断）。 */}
        <span
          id="mcp-key-form-hint"
          role="status"
          className={draftMissing.length ? 'mcp-field-error' : 'mcp-muted'}
        >
          {draftMissing.length
            ? `还差：${draftMissing.join(' · ')}`
            : '三条都满足，可以提交（后端仍会复核）'}
        </span>
      </div>
    </section>
  ) : null;
  return keyForm;
}
