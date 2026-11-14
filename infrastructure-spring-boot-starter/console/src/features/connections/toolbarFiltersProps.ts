import type { Dispatch, ReactNode, SetStateAction } from 'react';
import type {
  ConnectionFacets,
  InfrastructureConnectionOptionsVO,
  InfrastructureConnectionQuery,
} from '../../api/infrastructure';
import type { FilterChipItem, SuggestMenuItem } from './filterChipsView';
import type { SavedViewItem } from './savedViewsView';
import type { ConnectionSelectionAction } from './connectionSelection';
import type { ConnectionFamilySegmentOption } from '../../pages/familySegmentOptions';

/**
 * `ToolbarFilters` 的 **props 契约**（2026-11-13 冻结）。
 *
 * <h3>为什么先冻结它，而不是先去拆页面</h3>
 * 这个组件的 props 此前是 **41 个 `any`**——没有一个类型约束告诉后来者
 * 「哪些是真数据、哪些是回调、哪些只是标签函数」。结果是：页面怎么传都能编过，
 * 想改任何一项都要先读完整 4k 行页面才能确认影响面，于是谁都不敢动。
 *
 * 类型化之后三条收益立刻成立：
 * <ol>
 *   <li>**传错编译不过**：少传一个回调、把标签函数的参数写反，都会在构建期被抓；</li>
 *   <li>**边界可读**：这份接口本身就是「工具栏需要什么」的清单，不必翻页面；</li>
 *   <li>**拆分可进行**：41 项按职责分成五组，每一组都能独立测试与独立替换。</li>
 * </ol>
 *
 * <p>分组顺序刻意与界面读序一致（从左到右、从上到下），而不是按类型字母序——
 * 这份接口是给人读的清单，不是机器生成的。
 *
 * <p><b>签名一律照抄调用点的真实形状</b>，不按「看起来更合理」去改：例如
 * `facetSelectOptions(facets?.environments, options.environments, connectionEnvironmentLabel)`
 * 是三个实参（counts / values / labeler），不是两个。类型一旦与调用点不符，
 * 「冻结契约」就变成「制造一片新的红色」。
 */
export type ConnectionArrayFilterField =
  | 'environments'
  | 'providerTypes'
  | 'architectureTypes'
  | 'productTypes'
  | 'parseStatuses'
  | 'connectivityStatuses'
  | 'credentialStatuses';

/** 下拉选项（label 文案 + 值）。 */
export interface ConnectionSelectOption {
  label: string;
  value: string;
}

/** 标签函数：机器值 → 中文展示。 */
export type ConnectionLabelOf = (value: string | null | undefined) => string;

export interface ToolbarFiltersProps {
  /** 列表控制（密度 / 列设置）插槽——并入筛选行行尾，免独立行。 */
  listControlsSlot?: ReactNode;
  /** KPI 与健康带的插槽——渲染于 chips 行首。 */
  leadingSlot?: ReactNode;

  // ── 筛选状态 ────────────────────────────────────────────────────────────
  /** 当前是否处于「全选当前筛选」模式。 */
  filterAllMode: boolean;
  query: InfrastructureConnectionQuery;
  filterChips: FilterChipItem[];
  overflowFilterCount: number;
  selectionCount: number;
  /** 唯一的筛选写入口（chips / 面板 / 快捷命令都汇到这一处）。 */
  replaceQuery: (next: InfrastructureConnectionQuery) => void;
  updateArrayFilter: (field: ConnectionArrayFilterField, values: string[]) => void;
  removeChip: (chip: FilterChipItem) => void;
  applyKeyword: (value: string) => void;
  dispatchSelection: Dispatch<ConnectionSelectionAction>;

  // ── 关键字建议 ──────────────────────────────────────────────────────────
  suggestKeyword: string;
  setSuggestKeyword: Dispatch<SetStateAction<string>>;
  suggestOptions: SuggestMenuItem[];
  toggleSuggest: (item: SuggestMenuItem) => void;

  // ── 命令面板 / 族分段 ───────────────────────────────────────────────────
  setPaletteOpen: Dispatch<SetStateAction<boolean>>;
  familySegmentOptions: ConnectionFamilySegmentOption[];
  familySegmentValue: string;

  // ── 选项与维度计数 ──────────────────────────────────────────────────────
  options: InfrastructureConnectionOptionsVO;
  /** 选项未就绪时 Select 显示加载，而不是「暂无数据」的假空态。 */
  optionsLoading?: boolean;
  facets: ConnectionFacets | null;
  /** counts 有值时渲染「label (N)」，无计数回落枚举（首载 / 请求失败）。 */
  facetSelectOptions: (
    counts: Record<string, number> | undefined,
    values: string[] | undefined,
    labeler: ConnectionLabelOf,
  ) => ConnectionSelectOption[];
  /** 无计数口径的下拉（连通性 / Provider）。 */
  selectOptions: (values: string[] | undefined, labeler: ConnectionLabelOf) => ConnectionSelectOption[];
  CREDENTIAL_STATUS_FILTER_OPTIONS: ConnectionSelectOption[];
  CREDENTIAL_STATUS_LABELS: Record<string, string>;

  // ── 常用视图（保存的筛选）──────────────────────────────────────────────
  savedViews: SavedViewItem[];
  savedViewName: string;
  setSavedViewName: Dispatch<SetStateAction<string>>;
  savingView: boolean;
  /** 下拉三态：加载中 / 失败 / 从未保存，三者不得同貌。 */
  savedViewsLoading?: boolean;
  savedViewsFailed?: boolean;
  reloadSavedViews: () => void;
  applySavedView: (view: SavedViewItem) => void;
  removeSavedView: (view: SavedViewItem) => void;
  confirmSaveView: () => void;

  // ── 标签函数（纯展示映射，注入而非在组件内 import）────────────────────
  connectionEnvironmentLabel: ConnectionLabelOf;
  connectionProductLabel: ConnectionLabelOf;
  connectionConnectivityLabel: ConnectionLabelOf;
  connectionProviderLabel: ConnectionLabelOf;
  connectionStatusLabel: ConnectionLabelOf;
}
