import type { ReactNode } from 'react';
import { CommandPalette } from '../../components/CommandPalette';
import type { InfrastructureConnectionQuery, InfrastructureConnectionVO } from '../../api/infrastructure';
// FilterField 不在 api 层（此前从这里导入 → 运行时是 undefined，类型上也不存在）
import type { FilterField } from '../../search/filterState';
import { EMPTY_STATE_COMMANDS } from '../../pages/commandPaletteView';
import type { PaletteCommand, PaletteResultItem, PaletteResultGroup } from '../../pages/commandPaletteView';
import type { InfrastructureSuggestVO } from '../../api/infrastructure';
import { buildConnectionToResourceUrl } from '../../pages/crossModuleNav';

/**
 * 命令面板的**接线块**（2026-11-13 自 4k 行页面下沉，含空态命令面）。
 *
 * <h3>为什么值得单独拿出来</h3>
 * 它不是一个「组件挂载点」，而是**空态时用户能做什么**的清单：六条表格域命令
 * （导出四种格式、只看命中行、自动刷新）与空态通用命令拼在一起——这是「表格空着时
 * 也不给人一句冷冰冰的没有数据」的兜底。
 *
 * <h3>两条随实现搬走的语义</h3>
 * <ol>
 *   <li>**命令文案反映「点下去会发生什么」**，不是当前状态：`只看命中行` ⇄ `显示全部行`、
 *       `自动刷新：每 30 秒` ⇄ `关闭自动刷新`。反了就会让人点出一个自己没预期的结果。</li>
 *   <li>**跳转优先用搜索 VO 自带的环境/产品**：命中连接常**不在当前页 records** 里，
 *       靠 `records.find(...)` 会静默降级为「无条件跳转」——所以先用 `item.environment`，
 *       只有它缺失时才回查 records。</li>
 * </ol>
 */
export interface ConnectionCommandPaletteProps {
  open: boolean;
  onClose: () => void;
  /** 当前筛选（面板展示已在用的条件）。 */
  currentQuery: InfrastructureConnectionQuery;
  /** 面板内快捷筛选：切换一个 chip。 */
  onToggleFilter: (field: FilterField, value: string) => void;
  /** 执行一条命令（页面侧运行器）。 */
  onRunCommand: (command: PaletteCommand) => void;
  /** 打开一条搜索结果。 */
  onOpenItem: (item: PaletteResultItem) => void;
  /** 统一搜索 / 维度建议。 */
  searchFn: (keyword: string) => Promise<unknown>;
  suggestFn: (keyword: string) => Promise<unknown>;
  /** 只看命中行开关（决定那一条命令的文案）。 */
  searchOnlyMatches: boolean;
  /** 自动刷新秒数（0 / null 表示关闭）。 */
  autoRefreshSec: number | null;
  /** 当前页记录，仅用于回查环境值。 */
  records: InfrastructureConnectionVO[];
  /** 记一条最近访问（打开资源前）。 */
  onRecordRecentObject: (objectType: string, objectKey: string) => void;
  navigate: (path: string) => void;
}

export function ConnectionCommandPalette(props: ConnectionCommandPaletteProps): ReactNode {
  const {
    open,
    onClose,
    currentQuery,
    onToggleFilter,
    onRunCommand,
    onOpenItem,
    searchFn,
    suggestFn,
    searchOnlyMatches,
    autoRefreshSec,
    records,
    onRecordRecentObject,
    navigate,
  } = props;

  // 父级 provider 目前返回 Promise<unknown>（未标注，已记入 typecheck-baseline 的债）。
  // 命令面板自身要求精确类型：在**这一处边界**显式转型，而不是把面板参数放宽成 unknown
  // ——放宽会让面板内部彻底失去类型，转型只影响这次调用。
  const searchFnTyped = searchFn as (keyword: string) => Promise<PaletteResultGroup[]>;
  const suggestFnTyped = suggestFn as ((keyword: string) => Promise<InfrastructureSuggestVO[]>) | undefined;

  return (
    <CommandPalette
      open={open}
      onClose={onClose}
      currentQuery={currentQuery}
      onToggleFilter={onToggleFilter}
      onRunCommand={onRunCommand}
      emptyCommands={[
        ...EMPTY_STATE_COMMANDS,
        // 二百四十四批（质感 #2）：表格域命令（空态命令面=主发现位）
        { key: 'cp-export-csv', label: '导出表数据 CSV（所见即所导）', kind: 'cp-export-csv' },
        { key: 'cp-export-xlsx', label: '导出表数据 XLSX', kind: 'cp-export-xlsx' },
        { key: 'cp-export-json', label: '导出表数据 JSON', kind: 'cp-export-json' },
        { key: 'cp-export-md', label: '导出表数据 Markdown', kind: 'cp-export-md' },
        {
          key: 'cp-toggle-only-matches',
          label: searchOnlyMatches ? '显示全部行（关闭只看命中行）' : '只看命中行',
          kind: 'cp-toggle-only-matches',
        },
        {
          key: 'cp-auto-refresh-30',
          label: autoRefreshSec === 30 ? '关闭自动刷新（当前每 30 秒）' : '自动刷新：每 30 秒',
          kind: 'cp-auto-refresh-30',
        },
      ]}
      onOpenItem={onOpenItem}
      searchFn={searchFnTyped}
      suggestFn={suggestFnTyped}
      onOpenResources={(item) => {
        // 记最近访问失败不阻塞跳转（用户要的是「去到那」，不是审计成功）
        onRecordRecentObject(item.objectType, item.objectKey);
        // env/product 优先用统一搜索 VO 自带值（快照级全局搜索，命中连接
        // 常不在当前页 records——靠 records.find 会静默降级为无条件跳转）；
        // 环境值经 buildConnectionToResourceUrl 内部规范化到目录值域
        const environment = item.environment
          ?? records.find((record) => record.connectionId === item.objectKey)?.environment;
        navigate(buildConnectionToResourceUrl({
          environments: environment ? [environment] : null,
          productTypes: item.productType ? [item.productType] : null,
        }));
      }}
      recentObjectTypes={['CONNECTION', 'PLATFORM_LINK']}
    />
  );
}
