import { useMemo } from 'react';
import type { ToolbarFiltersProps } from '../features/connections/toolbarFiltersProps';
import type { ConnectionSavedViews } from './useConnectionSavedViews';
import type {
  ConnectionFacets,
  InfrastructureConnectionOptionsVO,
  InfrastructureConnectionQuery,
} from '../api/infrastructure';
import type { FilterChipItem, SuggestMenuItem } from '../features/connections/filterChipsView';
import type { ConnectionSelection, ConnectionSelectionAction } from '../features/connections/connectionSelection';
import type { ConnectionFamilySegmentOption } from '../pages/familySegmentOptions';
import type { Dispatch, ReactNode, SetStateAction } from 'react';

/**
 * 把工具栏的 **41 个 props** 收成一次装配（2026-11-13）。
 *
 * <h3>为什么值得单独一个 hook</h3>
 * 上一轮把工具栏的 props 冻结成类型契约（41 个 `any` → `ToolbarFiltersProps`），这一轮把**装配**
 * 也收起来。收益不是行数（98 行 → 十几个字段），而是**「工具栏需要什么」在页面里只出现一次**：
 * 在此之前，想知道「筛选一改会影响哪些地方」要在 4k 行页面里数 41 个 `xxx={xxx}`，
 * 现在读这一个返回对象就够了。
 *
 * <h3>三条保持原样的装配细节</h3>
 * <ol>
 *   <li>**`leadingSlot` / `listControlsSlot` 是插槽**：KPI 行与健康带、列表控制都挂在工具栏的
 *       固定位置（chips 行首 / 行尾），而不是各自独立成行——那样会把筛选行挤成两行。</li>
 *   <li>**`optionsLoading` 的语义是「在途」，不是「没数据」**：选项与列表同响应到达，
 *       首响前不能渲染成「暂无数据」假空态；首载失败也不能永久转圈（失败另有错误横幅 + 重试）。</li>
 *   <li>**`filterAllMode` 从选择状态派生**，不是独立开关——它与「全选当前筛选」是同一件事的两种表示。</li>
 * </ol>
 *
 * <p>本 hook 只**组装**，不计算任何新事实：所有值都来自调用方传入的既有状态。
 */
export interface ToolbarAssemblyInputs {
  // 插槽（由页面渲染，本 hook 只透传）
  leadingSlot: ReactNode;
  listControlsSlot: ReactNode;

  // 选择
  selection: ConnectionSelection;
  selectionCount: number;
  dispatchSelection: Dispatch<ConnectionSelectionAction>;

  // 筛选
  query: InfrastructureConnectionQuery;
  filterChips: FilterChipItem[];
  overflowFilterCount: number;
  replaceQuery: (next: InfrastructureConnectionQuery) => void;
  updateArrayFilter: ToolbarFiltersProps['updateArrayFilter'];
  removeChip: (chip: FilterChipItem) => void;
  applyKeyword: (value: string) => void;
  familySegmentOptions: ConnectionFamilySegmentOption[];
  familySegmentValue: string;

  // 建议 / 命令面板
  suggestKeyword: string;
  setSuggestKeyword: Dispatch<SetStateAction<string>>;
  suggestOptions: SuggestMenuItem[];
  toggleSuggest: (item: SuggestMenuItem) => void;
  setPaletteOpen: Dispatch<SetStateAction<boolean>>;

  // 选项与维度
  options: InfrastructureConnectionOptionsVO;
  /** 选项是否仍在途（不是「没数据」）。 */
  optionsLoading: boolean;
  facets: ConnectionFacets | null;
  facetSelectOptions: ToolbarFiltersProps['facetSelectOptions'];
  selectOptions: ToolbarFiltersProps['selectOptions'];
  credentialStatusFilterOptions: ToolbarFiltersProps['CREDENTIAL_STATUS_FILTER_OPTIONS'];
  credentialStatusLabels: ToolbarFiltersProps['CREDENTIAL_STATUS_LABELS'];

  // 常用视图（整块来自 useConnectionSavedViews）
  savedViewsState: ConnectionSavedViews;

  // 标签函数
  labels: {
    environment: ToolbarFiltersProps['connectionEnvironmentLabel'];
    product: ToolbarFiltersProps['connectionProductLabel'];
    provider: ToolbarFiltersProps['connectionProviderLabel'];
    connectivity: ToolbarFiltersProps['connectionConnectivityLabel'];
    status: ToolbarFiltersProps['connectionStatusLabel'];
  };
}

const ALL_SELECTION_MODE = 'FILTER_ALL';

export function useConnectionToolbarProps(inputs: ToolbarAssemblyInputs): ToolbarFiltersProps {
  const {
    leadingSlot,
    listControlsSlot,
    selection,
    selectionCount,
    dispatchSelection,
    query,
    filterChips,
    overflowFilterCount,
    replaceQuery,
    updateArrayFilter,
    removeChip,
    applyKeyword,
    familySegmentOptions,
    familySegmentValue,
    suggestKeyword,
    setSuggestKeyword,
    suggestOptions,
    toggleSuggest,
    setPaletteOpen,
    options,
    optionsLoading,
    facets,
    facetSelectOptions,
    selectOptions,
    credentialStatusFilterOptions,
    credentialStatusLabels,
    savedViewsState,
    labels,
  } = inputs;

  return useMemo<ToolbarFiltersProps>(() => ({
    leadingSlot,
    listControlsSlot,
    // 「全选当前筛选」不是独立开关，而是选择状态的一种模式
    filterAllMode: selection.mode === ALL_SELECTION_MODE,
    CREDENTIAL_STATUS_FILTER_OPTIONS: credentialStatusFilterOptions,
    CREDENTIAL_STATUS_LABELS: credentialStatusLabels,
    applyKeyword,
    applySavedView: savedViewsState.applySavedView,
    confirmSaveView: savedViewsState.confirmSaveView,
    dispatchSelection,
    facetSelectOptions,
    facets,
    familySegmentOptions,
    familySegmentValue,
    filterChips,
    overflowFilterCount,
    query,
    reloadSavedViews: savedViewsState.reloadSavedViews,
    removeChip,
    removeSavedView: savedViewsState.removeSavedView,
    replaceQuery,
    savedViewName: savedViewsState.savedViewName,
    savedViews: savedViewsState.savedViews,
    savedViewsLoading: savedViewsState.savedViewsLoading,
    savedViewsFailed: savedViewsState.savedViewsFailed,
    savingView: savedViewsState.savingView,
    selectOptions,
    selectionCount,
    setPaletteOpen,
    setSavedViewName: savedViewsState.setSavedViewName,
    setSuggestKeyword,
    suggestKeyword,
    suggestOptions,
    toggleSuggest,
    updateArrayFilter,
    options,
    optionsLoading,
    connectionEnvironmentLabel: labels.environment,
    connectionProductLabel: labels.product,
    connectionProviderLabel: labels.provider,
    connectionConnectivityLabel: labels.connectivity,
    connectionStatusLabel: labels.status,
  }), [
    applyKeyword,
    credentialStatusFilterOptions,
    credentialStatusLabels,
    dispatchSelection,
    facetSelectOptions,
    facets,
    familySegmentOptions,
    familySegmentValue,
    filterChips,
    labels.connectivity,
    labels.environment,
    labels.product,
    labels.provider,
    labels.status,
    leadingSlot,
    listControlsSlot,
    options,
    optionsLoading,
    overflowFilterCount,
    query,
    removeChip,
    replaceQuery,
    savedViewsState,
    selectOptions,
    selection.mode,
    selectionCount,
    setPaletteOpen,
    setSuggestKeyword,
    suggestKeyword,
    suggestOptions,
    toggleSuggest,
    updateArrayFilter,
  ]);
}
