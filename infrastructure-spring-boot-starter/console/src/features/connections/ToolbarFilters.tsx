import { AutoComplete, Button, Dropdown, Input, Modal, Popover, Segmented, Select, Spin, Tag, Tooltip, Typography } from 'antd';
import { SearchBox } from '../../components/SearchBox';
import { CopyViewLinkButton } from '../../components/CopyViewLinkButton';
// 2026-11-19：连通状态筛选改用**枚举全量**值域——后端返回的只有"出现过的值"，
// 生产实测只有 `尚未验证` 一个桶，导致下拉只有一项、筛不到其它状态。
import { CONNECTIVITY_FILTER_OPTIONS } from './connectionCapabilities';
import type { SuggestMenuItem } from './filterChipsView';
import { useEffect, useRef, useState } from 'react';

import type { ToolbarFiltersProps } from './toolbarFiltersProps';
/* 2026-11-13：41 个 any 的 props 已冻结成类型契约（toolbarFiltersProps.ts）。
   保留 `any` 逃逸口是有意的：本文件内部仍有几处历史 any（下拉回调透传），
   收它们属于另一件独立的事，不在「冻结契约」这一步里顺手改——那是搅局。 */
/* eslint-disable @typescript-eslint/no-explicit-any */

/**
 * Plan2-E1 薄壳身：FILTER_ALL 模式工具栏（chips 行 + 加条件 + 常用视图 + 架构分段 + 筛选 Select + 更多筛选）。
 * 自 ConnectionsPage 拆出。props 契约见 ./toolbarFiltersProps.ts。
 */
export type { ToolbarFiltersProps };

/* 2026-11-20 W3 筛选下拉三件套：多选 Select 统一补 showSearch + optionFilterProp="label"
   （按中文标签检索，而非裸枚举值）+ popupMatchSelectWidth={false}（长标签弹层不截断，
   ConfigCenterPage 分组下拉同款）+ maxTagPlaceholder（responsive 折叠出的 +N 悬停
   列**全**已选值——不只被折叠的那几个，可见+折叠一并给全量口径）。 */
function collapsedTagSummary<T>(
  values: readonly T[],
  labelOf: (value: T) => string,
) {
  return (omitted: { label?: unknown }[]) => (
    <Tooltip title={values.length ? values.map((value) => labelOf(value)).join('、') : undefined}>
      <span>+{omitted.length}</span>
    </Tooltip>
  );
}

export function ToolbarFilters(props: ToolbarFiltersProps) {
  const {
    CREDENTIAL_STATUS_FILTER_OPTIONS,
    CREDENTIAL_STATUS_LABELS,
    applyKeyword,
    applySavedView,
    confirmSaveView,
    dispatchSelection,
    facetSelectOptions,
    facets,
    familySegmentOptions,
    familySegmentValue,
    filterChips,
    overflowFilterCount,
    query,
    reloadSavedViews,
    removeChip,
    removeSavedView,
    savedViewName,
    savedViews,
    savedViewsLoading,
    savedViewsFailed,
    savingView,
    selectOptions,
    selectionCount,
    setPaletteOpen,
    setSavedViewName,
    setSuggestKeyword,
    suggestKeyword,
    suggestOptions,
    toggleSuggest,
    updateArrayFilter,
    options,
    optionsLoading,
    connectionEnvironmentLabel,
    connectionProductLabel,
    connectionProviderLabel,
    connectionStatusLabel,
  } = props;
  // 2.0.53：chips 受控摘除的离场动画登记表
  const [leavingKeys, setLeavingKeys] = useState<Set<string>>(new Set());
  // 离场动画的两个 setTimeout 句柄：卸载时清掉——180ms 内切页，落库定时器照跑会用
  // 旧筛选 replaceState 改写下一个页面的 URL
  const leavingTimersRef = useRef<number[]>([]);
  useEffect(() => () => {
    leavingTimersRef.current.forEach((id) => window.clearTimeout(id));
  }, []);
  // 三件套 +N 悬停摘要的标签口径：与各下拉 options 的 label 同源（枚举全量查表），
  // 不再复用后端 options——那会退化成「只认出现过的值」。
  const connectivityLabel = (value: unknown) => (
    CONNECTIVITY_FILTER_OPTIONS.find((option) => option.value === value)?.label ?? String(value)
  );
  const credentialLabel = (value: unknown) => CREDENTIAL_STATUS_LABELS[String(value)] ?? String(value);
  return (
    <>
      {props.filterAllMode ? (
          <section className="connection-selection-focus">
            <div className="connection-selection-focus-copy">
              <Typography.Text strong>批量范围已冻结</Typography.Text>
              <Typography.Text type="secondary" ellipsis={{ tooltip: true }}>
                已选 {selectionCount.toLocaleString()} 条；筛选已暂时收起，避免筛选变化后与当前批量范围不一致。
              </Typography.Text>
            </div>
            <Button
              size="small"
              onClick={() => dispatchSelection({ type: 'CLEAR' })}
            >
              调整筛选
            </Button>
          </section>
        ) : (
          <>
            {/* 2026-09-03 单行工具带重排：chips 行=概览 slot（KPI+健康）；
                架构分段/条件 chips/加条件/命令面板/常用视图 全部并入下方筛选行 */}
            <div className="infra-filter-chip-row" aria-label="已生效条件">
              {props.leadingSlot || null}
              {/* 2026-09-03：productTypes 与架构分段器同状态——分段器即其开关与展示，
                  chips 行剔除该维度防重复呈现（其余维度 chips 保留） */}
              {filterChips.filter((chip: any) => chip.field !== 'productTypes').map((chip: any) => (
                // 审计#6：长关键词 chip 在 nowrap 带里被 220px 截断后全值不可见——Tooltip 兜底
                <Tooltip key={chip.key} title={chip.title} trigger={['hover', 'focus']}>
                <Tag
                  closable
                  onClose={(event: any) => {
                    // 行点击会开抽屉的抑制不适用于工具栏；preventDefault 阻止 Tag 自卸载——
                    // 状态唯一由 replaceQuery 驱动。2.0.53：补受控 exit 动画（is-leaving
                    // 缩退后再落库；卸载竞态由 key 检查兜住）。
                    event.preventDefault();
                    setLeavingKeys((current) => new Set(current).add(chip.key));
                    // 缩退动画播完（180ms）再落库；期间 chip 若已被清筛选移除则跳过
                    leavingTimersRef.current.push(window.setTimeout(() => {
                      setLeavingKeys((current) => {
                        const next = new Set(current);
                        next.delete(chip.key);
                        return next;
                      });
                    }, 200));
                    leavingTimersRef.current.push(window.setTimeout(() => removeChip(chip), 180));
                  }}
                  className={leavingKeys.has(chip.key) ? 'is-leaving' : undefined}
                >
                  {chip.title}
                </Tag>
                </Tooltip>
              ))}
              {filterChips.length ? (
                <AutoComplete
                  className="infra-filter-chip-add"
                  /* 波15 W-B4：chip 行高度档归一——默认 middle(32px) 与同行 Tag/small
                     控件(24px)混档，size="small" 走 antd 官方 24 档 */
                  size="small"
                  aria-label="加条件"
                  value={suggestKeyword}
                  onChange={(value: any) => setSuggestKeyword(value)}
                  options={suggestOptions.map((item: any) => ({
                    value: item.key,
                    // 建议项是名称+计数两段 flex，名称超长被裁断后无处看全——
                    // 原生 title 悬停给全量口径（SearchBox 建议项同刀）
                    label: (
                      <span
                        className="infra-filter-chip-suggest"
                        title={`${item.label}（${item.count} 条 · ${item.sharePercent}%）`}
                      >
                        <span>{item.label}</span>
                        <span className="infra-filter-chip-count">
                          {item.count} 条 · {item.sharePercent}%
                        </span>
                      </span>
                    ),
                    item,
                  }))}
                  onSelect={(_: unknown, option: { item: SuggestMenuItem }) => toggleSuggest(option.item)}
                  placeholder="加条件"
                  allowClear
                  /* 2026-11-21 视觉小刀：下拉宽度不钳到触发框——「名称+计数」两段建议项
                     被窄触发框截断后计数不可见（option 自带的原生 title 只兜名称全量） */
                  popupMatchSelectWidth={false}
                />
              ) : null}
            <Segmented
              size="small"
              aria-label="架构"
              className="infra-connection-family-segmented"
              value={familySegmentValue}
              onChange={(value: any) => updateArrayFilter('architectureTypes', value === 'ALL' ? [] : [value as string])}
              options={familySegmentOptions}
            />
            {/*
              2026-11-19：把"这一屏"复制走。位置选在架构族分段器之后——
              这一行是**稳定渲染**的工具栏；上一轮我把同样的按钮插进了条件分支，
              tsc 通过但生产里根本不出现（`share=false`）。
            */}
            <CopyViewLinkButton />
            <Button
              size="small"
              className="infra-palette-trigger"
              aria-label="命令面板（Ctrl+K）"
              onClick={() => setPaletteOpen(true)}
            >
              命令面板
            </Button>
              <Dropdown
                trigger={['click']}
                onOpenChange={(open: any) => {
                  if (open) {
                    reloadSavedViews();
                  }
                }}
                menu={{
                  items: [
                    ...savedViews.map((view: any) => ({
                      key: `apply:${view.id}`,
                      label: view.name,
                    })),
                    // 空列表不再渲染"双 divider + 空组头"的孤儿骨架（此前连续两条 divider
                    // 渲染成异常粗的双线、零视图时只剩光秃组头）
                    ...(savedViews.length ? [{ type: 'divider' as const }] : []),
                    ...(savedViews.length ? [{
                      // 2.0.53 IA 重排：应用在前、保存在中、删除管理收尾——
                      // 高频动作（应用/保存）先于低频破坏性动作（删除）
                      key: 'delete-group-label',
                      type: 'group' as const,
                      label: '管理视图',
                      children: savedViews.map((view: any) => ({
                        key: `delete:${view.id}`,
                        label: `删除：${view.name}`,
                        // 记忆性审计#3：删除前确认（对齐平台链接 Popconfirm 先例）——
                        // 误删高价值筛选组合不可恢复，破坏性动作必须有一次显式确认
                        onClick: () => {
                          Modal.confirm({
                            title: '删除常用视图',
                            content: `确定删除「${view.name}」？删除后无法从界面恢复。`,
                            okText: '删除',
                            okButtonProps: { danger: true },
                            cancelText: '取消',
                            onOk: () => removeSavedView(view),
                          });
                        },
                      })),
                    }] : []),
                  ].filter(Boolean),
                  onClick: ({ key }: { key: string }) => {
                    const view = savedViews.find((item: any) => `apply:${item.id}` === key);
                    if (view) {
                      applySavedView(view);
                    }
                  },
                }}
                dropdownRender={(menu) => (
                  <div className="infra-saved-view-menu">
                    {savedViewsLoading ? (
                      <div className="infra-saved-view-menu-loading">
                        <Spin size="small" />
                        <Typography.Text type="secondary">视图列表加载中…</Typography.Text>
                      </div>
                    ) : savedViewsFailed ? (
                      <Typography.Text type="secondary" className="infra-saved-view-menu-hint">
                        视图列表加载失败（接口暂不可用）——不是没有保存过，可关闭后重开重试
                      </Typography.Text>
                    ) : !savedViews.length ? (
                      <Typography.Text type="secondary" className="infra-saved-view-menu-hint">
                        还没有保存过视图：设置筛选后在下方命名保存，下次一键恢复
                      </Typography.Text>
                    ) : null}
                    {menu}
                    <div className="infra-saved-view-menu-foot">
                      <Input
                        size="small"
                        aria-label="视图名称"
                        placeholder="视图名称"
                        value={savedViewName}
                        maxLength={128}
                        onChange={(event: any) => setSavedViewName(event.target.value)}
                      />
                      {/* 空名 disabled：此前静默 return，点击无任何回音 */}
                      <Button
                        size="small"
                        type="primary"
                        loading={savingView}
                        disabled={!String(savedViewName || '').trim()}
                        onClick={confirmSaveView}
                      >
                        存为视图
                      </Button>
                    </div>
                  </div>
                )}
              >
                <Button size="small" aria-label="常用视图">常用视图</Button>
              </Dropdown>
            </div>
            <div className="infra-connection-filter-row">
              {/* W3：搜索框组件化（Task 12）——防抖/斜杠聚焦内建。建议值域不在关键词框展开：
                  suggest-facets 是**筛选值域**建议（chips 行「加条件」与命令面板承接），
                  关键词框的语义是「按我打的词搜」（Enter 即搜、无下拉等待）。 */}
              <SearchBox
                value={query.keyword || ''}
                placeholder="搜索连接名 / Data ID / 实例 / Namespace（按 / 聚焦）"
                onDebouncedChange={applyKeyword}
                fetchSuggestions={async () => []}
              />
              <Select
                aria-label="环境"
                mode="multiple"
                allowClear
                maxTagCount="responsive"
                showSearch
                optionFilterProp="label"
                popupMatchSelectWidth={false}
                maxTagPlaceholder={collapsedTagSummary(query.environments || [], connectionEnvironmentLabel)}
                loading={optionsLoading}
                placeholder="环境"
                value={query.environments || []}
                options={facetSelectOptions(facets?.environments, options.environments, connectionEnvironmentLabel)}
                onChange={(values: any) => updateArrayFilter('environments', values)}
              />
              <Select
                aria-label="产品"
                mode="multiple"
                allowClear
                maxTagCount="responsive"
                showSearch
                optionFilterProp="label"
                popupMatchSelectWidth={false}
                maxTagPlaceholder={collapsedTagSummary(query.productTypes || [], connectionProductLabel)}
                loading={optionsLoading}
                placeholder="产品"
                value={query.productTypes || []}
                options={facetSelectOptions(facets?.products, options.productTypes, connectionProductLabel)}
                onChange={(values: any) => updateArrayFilter('productTypes', values)}
              />
              <Select
                aria-label="状态"
                mode="multiple"
                allowClear
                maxTagCount="responsive"
                showSearch
                optionFilterProp="label"
                popupMatchSelectWidth={false}
                maxTagPlaceholder={collapsedTagSummary(query.connectivityStatuses || [], connectivityLabel)}
                loading={optionsLoading}
                /*
                 * 2026-11-18：占位符此前只写「状态」，而同一维度在筛选 chips 里叫「连通状态」，
                 * 页面上另有「凭据状态」维度 —— 名字含糊到用户（和我）都分不清它指哪个。
                 * 统一成 chip 的口径「连通状态」，并用 title 说明取值为什么可能只有一种。
                 */
                placeholder="连通状态"
                title="按只读验证的连通结果筛选；若只有「尚未验证」一个取值，说明这批连接还没执行过验证"
                value={query.connectivityStatuses || []}
                options={CONNECTIVITY_FILTER_OPTIONS}
                onChange={(values: any) => updateArrayFilter('connectivityStatuses', values)}
              />
              <Popover
                trigger="click"
                placement="bottomRight"
                title={(
                  <div className="infra-connection-filter-overflow-title">
                    更多条件——在同一范围内继续收窄结果
                  </div>
                )}
                content={(
                  <div className="infra-connection-filter-overflow">
                    <Select
                      aria-label="Provider"
                      mode="multiple"
                      allowClear
                      showSearch
                      optionFilterProp="label"
                      popupMatchSelectWidth={false}
                      maxTagPlaceholder={collapsedTagSummary(query.providerTypes || [], connectionProviderLabel)}
                      loading={optionsLoading}
                      placeholder="Provider"
                      value={query.providerTypes || []}
                      options={selectOptions(options.providerTypes, connectionProviderLabel)}
                      onChange={(values: any) => updateArrayFilter('providerTypes', values)}
                    />
                    <Select
                      aria-label="解析状态"
                      mode="multiple"
                      allowClear
                      showSearch
                      optionFilterProp="label"
                      popupMatchSelectWidth={false}
                      maxTagPlaceholder={collapsedTagSummary(query.parseStatuses || [], connectionStatusLabel)}
                      loading={optionsLoading}
                      placeholder="解析状态"
                      value={query.parseStatuses || []}
                      options={facetSelectOptions(facets?.parseStatuses, options.parseStatuses, connectionStatusLabel)}
                      onChange={(values: any) => updateArrayFilter('parseStatuses', values)}
                    />
                    <Select
                      aria-label="凭据"
                      mode="multiple"
                      allowClear
                      showSearch
                      optionFilterProp="label"
                      popupMatchSelectWidth={false}
                      maxTagPlaceholder={collapsedTagSummary(query.credentialStatuses || [], credentialLabel)}
                      loading={optionsLoading}
                      placeholder="凭据"
                      value={query.credentialStatuses || []}
                      options={facetSelectOptions(
                        facets?.credentialStatuses,
                        CREDENTIAL_STATUS_FILTER_OPTIONS.map((option: any) => option.value),
                        (value: any) => CREDENTIAL_STATUS_LABELS[value] ?? value,
                      )}
                      onChange={(values: any) => updateArrayFilter('credentialStatuses', values)}
                    />
                  </div>
                )}
              >
                <Button>{overflowFilterCount ? `更多筛选 (${overflowFilterCount})` : '更多筛选'}</Button>
              </Popover>
              {/* 二百九十六批（用户实报「为什么不压缩成两行」）：控件组并入查询行尾
                  右锚——此前独占一行造成「查询行右空+控件行短悬」的三层观感；工具区
                  压回两层（摘要带+单行工具行），窄视口 flex wrap 自然换行兜底 */}
              <div className="infra-connection-controls-row">
                {props.listControlsSlot || null}
              </div>
            </div>
          </>
        )
      }
    </>
  );
}
