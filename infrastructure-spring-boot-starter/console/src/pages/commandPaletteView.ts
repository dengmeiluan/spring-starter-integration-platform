
import { useAuthStore } from '../store/auth.ts';
// 2026-11-21 波8 R166 B4：SOURCE/MCP 深链复用跨模块出口的路径常量与构造器
// （crossModuleNav 归属其它工蚁的文件锁，这里只消费不改动）。显式 .ts 扩展：
// 本文件被 node:test 直载（stripTypeScriptTypes ESM 解析不带扩展名会 ERR_MODULE_NOT_FOUND，
// 与上方 auth.ts 的既有写法同判；vite 侧两种写法都认）。
import { buildSourcesUrl, MCP_ACCESS_PATH } from './crossModuleNav.ts';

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
 * 现状（2026-11-21 R166 订正，取代 R161「RESOURCE 待后端放行」的过渡表述）：
 * 后端 searchableObjectTypes 已回 **CONNECTION / CONFIG / RESOURCE /
 * PLATFORM_LINK / SOURCE / MCP_TOOL / MCP_KEY 七组**——CONFIG 自波 7 起走「活桥」
 * （对持 infra:config:view 的调用者直查 Nacos 数据面并入配置坐标，见
 * InfrastructureUnifiedSearchQueryService 类注释）；RESOURCE 已于 R166 放行
 * （先决条件 = V19 给 doc 表 RESOURCE 行物化 source_keys 行级判据，检索侧与
 * 调用者授权 source_key 集求交、判据缺席单行丢弃 fail-closed，三不变量见该
 * Service javadoc）；SOURCE/MCP_TOOL/MCP_KEY 走 QueryService 活桥（权限门分别是
 * resource-locator:view / mcp:overview）。
 *
 * 本数组仍是**渲染白名单**：后端按调用者权限自动裁剪返回分组，前端不向
 * /infrastructure/search 下推 objectTypes（无此参数）——这里只决定「哪些分组
 * 允许渲染 + 跳转」。渲染位与后端七组对齐后，权限开通即亮，无前端改动。 */
export const PALETTE_OBJECT_TYPES: readonly string[] = [
  'CONNECTION', 'CONFIG', 'RESOURCE', 'PLATFORM_LINK', 'SOURCE', 'MCP_TOOL', 'MCP_KEY',
];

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
  (Array.isArray(groups) ? groups : []).forEach((group) => {
    if (!group || !PALETTE_OBJECT_TYPES.includes(group.objectType)) {
      return;
    }
    const rawItems: readonly PaletteResultItem[] = Array.isArray(group.items) ? group.items : [];
    const items = rawItems.filter((item) => item && item.objectKey);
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
  (Array.isArray(rows) ? rows : []).forEach((row) => {
    if (!row || !PALETTE_OBJECT_TYPES.includes(row.objectType) || !row.objectKey) {
      return;
    }
    const key = `${row.objectType}:${row.objectKey}`;
    if (seen.has(key)) {
      return;
    }
    seen.add(key);
    // 最近使用行（infra_user_recent）不带 env/product——「去资源中心查找」时
    // 由宿主回退 records.find 或降级为无条件跳转。
    // 2026-11-21 R161 B6 批注（subtitle 环境上下文的**缺口**如实记录）：后端
    // InfrastructureUserRecentVO 只有 objectType/objectKey/lastUsedAt/useCount 四字段，
    // **没有 env**——subtitle 透出环境上下文（如「prd · 最近使用」）的数据面不存在，
    // 诚实不加（编一个假上下文比没有更糟）。补齐路径：后端 VO 加 environment 字段
    // （记录埋点时顺手落环境）后，这里改 `subtitle: row.environment ?? null` 一行点亮。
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

/**
 * 资源目录域的查看权限串（2026-11-19 R41）。与 PlatformLinksPage / SourcesPage 的
 * 模块私有 VIEW_PERMISSION、ResourceLocatorPage 的整页门是**同一个判据**——页面侧
 * 常量未导出，无法 import，这里导出作为命令面板域的唯一来源；
 * tests/connectionCommandPaletteContract.test.ts 钉住两处字面量同源，改一处不改
 * 另一处会被测试拦下。
 */
export const RESOURCE_LOCATOR_VIEW_PERMISSION = 'infra:resource-locator:view';

/**
 * MCP 配置面查看权（2026-11-21 波8 R166 B4）：与后端
 * InfrastructureUnifiedSearchService.PERMISSION_MCP_OVERVIEW、McpAdminController 的
 * OVERVIEW_PERMISSION 同串（面板侧常量未导出，这里导出作为命令面板域的唯一来源，
 * 判例同 RESOURCE_LOCATOR_VIEW_PERMISSION——connectionCommandPaletteContract 钉同源）。
 */
export const MCP_OVERVIEW_PERMISSION = 'infra:mcp:overview';

/** 二级态动作：permission 缺省=本地动作（同页筛选/页内抽屉），与页面同款按钮
 *  一样无门；带串动作经 useAuthStore.hasPermission 同源裁决。 */
export interface SecondaryPaletteAction {
  key: string;
  label: string;
  /** 所需 infra: 权限串；无=本地动作无门（与页面同款按钮判据一致）。 */
  permission?: string;
}

/**
 * 二级态的动作清单：每类对象都要有真实可执行的下一步（objectType=后端 V11 snake 契约）。
 * 返回空数组会让二级面板只剩标题、无处可去——主流程「搜到→点开」就断在这里。
 *
 * 2026-11-19 R41：跨模块跳转动作（去资源中心查找/打开平台链接页/打开资源定位抽屉）
 * 挂 infra:resource-locator:view 门并与页面**权限同源过滤**——无权用户在页面上看不到
 * 这些入口的可用形态（目标页整页是无权限 Result），面板却给出一条点了必落 403 页的
 * 命令，就是「面板比页面多说话」。判据走 useAuthStore.getState()（与 PermissionButton
 * 同一款真值）：本文件是视图模型、不在 React 渲染树里，用 hook 订阅没有落点；权限
 * 引导在 ConsoleApp 进页时已完成，面板每次选中对象重新调用本函数即取到当前权限集，
 * 权限未拉取时 hasPermission 恒 false（fail-closed，宁可不显示不可误放）。
 */
export function secondaryActionsFor(item: PaletteResultItem): SecondaryPaletteAction[] {
  const permitted = useAuthStore.getState().hasPermission;
  const actions: SecondaryPaletteAction[] = [];
  if (item.objectType === 'CONNECTION') {
    actions.push(
      // 打开连接=同页 keyword 筛选（openPaletteItem 本地动作），页面同款（表格行/检索框）无门
      { key: 'open-connections', label: '打开连接（按名称检索）' },
      // 去资源中心=跨模块跳转，目标页整页门即本常量——无权跳过去只见「缺少权限」页
      { key: 'open-resources', label: '去资源中心查找', permission: RESOURCE_LOCATOR_VIEW_PERMISSION },
    );
  }
  if (item.objectType === 'PLATFORM_LINK') {
    actions.push(
      // 平台链接页 VIEW_PERMISSION（PlatformLinksPage）与资源中心同串：平台链接属于资源目录域
      { key: 'open-platform-links', label: '打开平台链接页', permission: RESOURCE_LOCATOR_VIEW_PERMISSION },
    );
  }
  if (item.objectType === 'RESOURCE') {
    actions.push(
      // 资源抽屉取数走 resource-locator 端点（须带 view 权限）；资源页宿主本身已过页级门，
      // 此处挂门是对「未来出现无页级门的宿主」的 fail-closed 兜底
      { key: 'open-resource-detail', label: '打开资源定位抽屉', permission: RESOURCE_LOCATOR_VIEW_PERMISSION },
    );
  }
  if (item.objectType === 'CONFIG') {
    // 2026-11-21 板块信息打通·CONFIG 分区：唯一出口「在配置中心检索」——点击经面板
    // else 分支落到宿主 openPaletteItem 的 CONFIG 分支（拼 cc-kw 深链跳配置中心）。
    // 不挂权限门：服务配置页与壳导航本身无页级门（infra:config:view 缺失时接口 403
    // 由页面内嵌提示态承接，不是整页 Result），面板与页面/导航同权可见——挂门反而
    // 造成「导航能进、面板不给跳」的不一致，不构成 R41 说的「面板比页面多说话」。
    actions.push(
      { key: 'open-config-center', label: '在配置中心检索' },
    );
  }
  if (item.objectType === 'SOURCE') {
    // 2026-11-21 波8 R166 B4·SOURCE 分区：深链 /sources?source=<sourceKey>（A3 已造
    // buildSourcesUrl+接收端懒初始化）。挂 resource-locator:view 门——来源页与资源中心
    // 同属资源目录域（SourcesPage 整页门即本串），无权跳过去只见「缺少权限」页。
    actions.push(
      { key: 'open-sources', label: '打开来源页（接入与规则）', permission: RESOURCE_LOCATOR_VIEW_PERMISSION },
    );
  }
  if (item.objectType === 'MCP_TOOL' || item.objectType === 'MCP_KEY') {
    // 2026-11-21 波8 R166 B4·MCP 两分区：深链 /mcp?mcp-tool= /mcp?mcp-key=（接收端
    // consumeMcpDeepLink 已就位）。挂 infra:mcp:overview 门——MCP 接入页的台账/工具册
    // 读数接口就是这道门，后端统一搜索对这两组也是同串放行（三处同源，不另造权限）。
    actions.push(
      item.objectType === 'MCP_TOOL'
        ? { key: 'open-mcp-tool', label: '打开 MCP 工具台', permission: MCP_OVERVIEW_PERMISSION }
        : { key: 'open-mcp-key', label: '打开密钥台账', permission: MCP_OVERVIEW_PERMISSION },
    );
  }
  return actions.filter((action) => !action.permission || permitted(action.permission));
}

/**
 * 面板二级态的跨页深链（2026-11-21 波8 R166 B4）：SOURCE/MCP_TOOL/MCP_KEY 的跳转
 * 目标页（SourcesPage/McpAccessPage）不在面板宿主的 openPaletteItem 分发里（各页
 * 归属其它工蚁的文件锁），导航收编在 CommandPalette 组件内完成——本函数只出 URL
 * （纯函数可单测），双轨跳转（postMessage+shim navigate）由组件侧执行。
 * 未知类型返回 null（渲染端丢弃，不造死链接）。
 */
export function paletteDeepLinkUrl(item: PaletteResultItem): string | null {
  const key = (item.objectKey || '').trim();
  if (!key) {
    return null;
  }
  if (item.objectType === 'SOURCE') {
    // sourceKey 是 64 位 sha256 hex，buildSourcesUrl 的形状校验（[A-Za-z0-9._-]{1,64}）天然覆盖
    return buildSourcesUrl(key);
  }
  if (item.objectType === 'MCP_TOOL') {
    // 接收端按工具名定位（consumeMcpDeepLink 的 setSelectedTool 吃名字）
    return `${MCP_ACCESS_PATH}?mcp-tool=${encodeURIComponent(key)}`;
  }
  if (item.objectType === 'MCP_KEY') {
    // 接收端按 key id 定位（locateKeyFromLedger 的台账守卫吃 id）
    return `${MCP_ACCESS_PATH}?mcp-key=${encodeURIComponent(key)}`;
  }
  return null;
}

const PALETTE_OBJECT_TYPE_LABELS: Record<string, string> = {
  CONNECTION: '连接',
  PLATFORM_LINK: '平台链接',
  RESOURCE: '资源',
  CONFIG: '配置',
  // 2026-11-21 波8 R166 B4 扩列：与后端 OBJECT_TYPE_LABELS 同词面
  SOURCE: '来源',
  MCP_TOOL: 'MCP 工具',
  MCP_KEY: 'MCP 密钥',
};

/** 对象类型标签（枚举过 label 函数——不得直接渲染裸枚举值）。
 * 未登记类型原文直出，不冒充某个已知标签（与 resourceLocatorView.metadataLabel 回退惯例一致）。 */
export const paletteObjectTypeLabel = (objectType: string) => PALETTE_OBJECT_TYPE_LABELS[objectType] || objectType;

/** 对象类型 → 分类色档（2026-11-19 刀1 三族 + 2026-11-21 CONFIG 档）：身份恒定映射，
 * 与 resourceTypeTone / productFamilyTone 同口径——分类色承载「是哪类对象」而非状态。
 * 未登记类型回 neutral（灰），不冒领分类色。渲染端由 SemanticTag 消费
 * （polish.css 的 .infra-semantic-tag--* token）。
 * 写法与 resourceTypeTone 同构（索引 Record + 色名数组），色名不落在
 * 「key: '色名'」形态里——designTokenContracts 的 antd 预设色名守卫按该形态扫描。
 *
 * CONFIG 取 neutral（2026-11-21 板块信息打通）：分类三色 cyan/violet/purple 已被
 * 连接/平台链接/资源占满，语义四档（success/warning/error/info）按纪律不参与分类
 * ——现有 tone 体系里唯一未占用的中性档就是 neutral（灰），零新增 CSS 即可渲染；
 * 代价是 CONFIG 徽标与未登记类型的回退灰同色（可接受：灰=「不冒领身份」的语义
 * 对配置条目同样成立）。
 * 2026-11-21 波8 R166 B4：SOURCE/MCP_TOOL/MCP_KEY 沿用同一裁决取 neutral——
 * 复用已占的三色会破坏「身份恒定映射」（同色不同身份比多一档灰更伤扫读）。 */
const PALETTE_OBJECT_TYPE_TONE_INDEX: Record<string, number> = {
  CONNECTION: 0,
  PLATFORM_LINK: 1,
  RESOURCE: 2,
  CONFIG: 3,
  SOURCE: 3,
  MCP_TOOL: 3,
  MCP_KEY: 3,
};

const PALETTE_OBJECT_TYPE_TONES = ['cyan', 'violet', 'purple', 'neutral'] as const;

export const paletteObjectTypeTone = (
  objectType: string,
): (typeof PALETTE_OBJECT_TYPE_TONES)[number] | 'neutral' => {
  const index = PALETTE_OBJECT_TYPE_TONE_INDEX[objectType];
  return index === undefined ? 'neutral' : PALETTE_OBJECT_TYPE_TONES[index];
};
