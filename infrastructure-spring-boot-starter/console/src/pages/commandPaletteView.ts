

/**
 * Plan2-C3：命令面板四态的纯视图模型。
 *
 * 四态（设计文档 7.2）：
 * - empty   空态：常用命令 + 最近使用（infra_user_recent）
 * - input   输入态：命中对象分组（连接 / 平台链接来自统一搜索，资源来自
 *           resource-locator/search；未知类型 fail-closed 丢弃）
 * - filter  筛选流：facet 值域候选（suggest-facets），落定即列表筛选
 * - secondary 二级：选中一个对象后的动作清单
 */

export const PALETTE_SYNTAX_HINTS: readonly string[] = [
  '~ 容错',
  '* 通配',
  '空格 AND',
];

export type PaletteState = 'empty' | 'input' | 'filter' | 'secondary';

/** 面板可渲染的对象类型闭集。
 * 2.0.53 实测修复：值必须与后端 V11 chk 约束逐字一致（SCREAMING_SNAKE）——
 * 此前写 camelCase，统一搜索的**每一个**结果分组都被这里 fail-closed 丢弃，
 * 面板对象搜索自上线起静默空转（接口 200 有数据、UI 永远「没有匹配的对象」）。
 *
 * RESOURCE 在此仅为**渲染**放行：统一搜索后端 searchableObjectTypes 依旧只回
 * CONNECTION / PLATFORM_LINK（RESOURCE 分区无行级判据），资源结果只能来自带
 * infra:resource-locator:view 的 resource-locator 端点。不要据此向统一搜索下推 RESOURCE。 */
export const PALETTE_OBJECT_TYPES: readonly string[] = ['CONNECTION', 'PLATFORM_LINK', 'RESOURCE'];

export interface PaletteResultGroup {
  objectType: string;
  label: string;
  items: PaletteResultItem[];
}

export interface PaletteResultItem {
  objectType: string;
  objectKey: string;
  title: string;
  subtitle: string | null;
  /** 统一搜索直接回传的连接上下文（后端 V11 契约）。「去资源中心查找」用：
      面板是快照级全局搜索，命中连接常不在当前页 records——靠 records.find
      找 env/product 时跨页命中会静默降级为无条件跳转 */
  environment: string | null;
  productType: string | null;
}

/** 未知类型 fail-closed 丢弃；空分组收敛掉。 */
export function visibleResultGroups(
  groups: readonly { objectType: string; label: string; items: readonly PaletteResultItem[] }[] | null | undefined,
): PaletteResultGroup[] {
  const visible: PaletteResultGroup[] = [];
  (groups || []).forEach((group) => {
    if (!PALETTE_OBJECT_TYPES.includes(group.objectType)) {
      return;
    }
    const items = (group.items || []).filter((item) => item && item.objectKey);
    if (items.length) {
      visible.push({ objectType: group.objectType, label: group.label, items });
    }
  });
  return visible;
}

export interface PaletteCommand {
  key: string;
  label: string;
  /** 二百四十四批（质感 #2）：开放为 string——内置两态保留，表格域命令由宿主
      按 kind 自行分发（面板只透传，不认识的自定义 kind 由宿主裁决） */
  kind: 'filter-health' | 'clear-filters' | string;
}

/** 空态的常用命令（纯前端；只看异常 = 健康两态一次落定）。 */
export const EMPTY_STATE_COMMANDS: readonly PaletteCommand[] = [
  { key: 'only-attention', label: '只看异常', kind: 'filter-health' },
  { key: 'clear-filters', label: '清空全部筛选', kind: 'clear-filters' },
];

/** 最近使用行 → 面板列表项（objectKey 即标题的事实来源；未登记类型丢弃）。 */
export function recentPaletteItems(
  rows: readonly { objectType: string; objectKey: string; useCount?: number }[] | null | undefined,
): PaletteResultItem[] {
  const seen = new Set<string>();
  const items: PaletteResultItem[] = [];
  (rows || []).forEach((row) => {
    if (!PALETTE_OBJECT_TYPES.includes(row.objectType) || !row.objectKey) {
      return;
    }
    const key = `${row.objectType}:${row.objectKey}`;
    if (seen.has(key)) {
      return;
    }
    seen.add(key);
    // 最近使用行（infra_user_recent）不带 env/product——「去资源中心查找」时
    // 由宿主回退 records.find 或降级为无条件跳转
    items.push({
      objectType: row.objectType, objectKey: row.objectKey,
      title: row.objectKey, subtitle: null, environment: null, productType: null,
    });
  });
  return items;
}

/**
 * 四态判定：
 * - 选中对象在手 → secondary；
 * - 统一搜索命中对象 → input（对象是第一公民）；
 * - 无对象命中但 facet 值域候选在 → filter（「敲值不敲 key」）；
 * - 其余 → empty。
 */
export function paletteStateOf(input: {
  keyword: string;
  groups: readonly PaletteResultGroup[];
  /** 只看有没有候选（长度），与候选的具体形态解耦 */
  suggestItems: readonly unknown[] | null | undefined;
  selected: PaletteResultItem | null;
}): PaletteState {
  if (input.selected) {
    return 'secondary';
  }
  const keyword = (input.keyword || '').trim();
  if (!keyword) {
    return 'empty';
  }
  if (input.groups.length) {
    return 'input';
  }
  if ((input.suggestItems || []).length) {
    return 'filter';
  }
  return 'input';
}

/** 二级态的动作清单：每类对象都要有真实可执行的下一步（objectType=后端 V11 snake 契约）。
    返回空数组会让二级面板只剩标题、无处可去——主流程「搜到→点开」就断在这里。 */
export function secondaryActionsFor(item: PaletteResultItem): Array<{ key: string; label: string }> {
  if (item.objectType === 'CONNECTION') {
    return [
      { key: 'open-connections', label: '打开连接（按名称检索）' },
      { key: 'open-resources', label: '去资源中心查找' },
    ];
  }
  if (item.objectType === 'PLATFORM_LINK') {
    return [
      { key: 'open-platform-links', label: '打开平台链接页' },
    ];
  }
  if (item.objectType === 'RESOURCE') {
    return [
      { key: 'open-resource-detail', label: '打开资源定位抽屉' },
    ];
  }
  return [];
}

const PALETTE_OBJECT_TYPE_LABELS: Record<string, string> = {
  CONNECTION: '连接',
  PLATFORM_LINK: '平台链接',
  RESOURCE: '资源',
};

/** 对象类型标签（枚举过 label 函数——不得直接渲染裸枚举值）。
 * 未登记类型原文直出，不冒充某个已知标签（与 resourceLocatorView.metadataLabel 回退惯例一致）。 */
export const paletteObjectTypeLabel = (objectType: string) => PALETTE_OBJECT_TYPE_LABELS[objectType] || objectType;
