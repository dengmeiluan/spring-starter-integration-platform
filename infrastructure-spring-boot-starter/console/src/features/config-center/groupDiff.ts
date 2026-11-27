/**
 * 整组对比的纯函数层（2026-11-19，斥候B 缺口「无批量/整组对比」）。
 *
 * <h3>为什么抽纯函数</h3>
 * 运维动线是「发版前后比对某分组在 qa/prd 的整组差异」——一个组 10+ 文件，
 * 逐个点开单文件对比（ConfigDiffDrawer）太磨。汇总的**归并与分类规则**一旦写错，
 * 表现是「整组看起来都相同」或「仅左/仅右数不对」，比没有这个功能更危险。
 * 所以两侧清单 → 对比计划、diff 响应 → 结论、行集 → KPI 三步全部收进本模块，单测钉住。
 *
 * <h3>配对语义</h3>
 * 逐文件**沿用既有 diff API 的自动配对**（右侧不传 dataId，后端按「严格同名 →
 * 去环境前后缀」找右侧，配对方式回传 EXACT / ENVIRONMENT_NORMALIZED / MANUAL）——
 * 本模块不另造配对规则，只对回传结果归类。这正是单文件对比（diffView/ConfigDiffDrawer）
 * 已固化的语义，整组视角只是把它批量化。
 */

/** 截断阈值：组内文件（两侧并集去重）超过它就只对比前 30 个（按 dataId 序）。 */
export const GROUP_DIFF_MAX_FILES = 30;

/** 单行结论。'pending'/'running'/'error' 是过程态，其余四类是终态。 */
export type GroupDiffConclusion = 'same' | 'different' | 'left-only' | 'right-only';
export type GroupDiffRowState = GroupDiffConclusion | 'pending' | 'running' | 'error';

/**
 * 对比计划的一行。
 *
 * origin 的判据**只看名字清单**：dataId 在左侧清单 → 'left'（要对它调 diff API，
 * 右侧交给后端自动配对）；不在左侧、只在右侧清单 → 'right-candidate'
 * （不能直接当「仅右」——它可能被左侧某文件按环境归一化配上对，
 * 得等左侧结果回来后用 {@link resolveRightOnlyRows} 归并定论）。
 */
export interface GroupDiffPlanItem {
  dataId: string;
  origin: 'left' | 'right-candidate';
}

export interface GroupDiffPlan {
  /** 窗口内 [offset, offset+limit) 的项（按 dataId 字典序），左侧项与右侧候选项混排。 */
  items: GroupDiffPlanItem[];
  /** 并集是否超出了窗口右缘 offset+limit（截断黄条/「继续对比」按钮的开关）。 */
  truncated: boolean;
  /** 两侧并集去重后的总数——截断黄条里「该组 N 文件」的 N 用它，不用 items.length。 */
  totalFiles: number;
}

/**
 * 两侧文件清单 → 对比计划：并集去重、按 dataId 字典序、取 [offset, offset+limit) 窗口。
 *
 * 为什么按 dataId 序而不是按条数/按来源排：截断必须**可复现**（同一组每次打开
 * 截掉的是同一批尾巴），字典序是唯一不依赖服务端返回顺序的稳定序；服务端分页
 * 顺序在 Nacos 侧不保证跨命名空间一致，拿它截断会让两次对比截掉不同的文件。
 *
 * offset（2026-11-21 R150，默认 0 向后兼容）：整组对比首窗只取前 30，剩余文件
 * 由「继续对比剩余 N 份」以 offset=已对比数 取下一窗。同一字典序上滑动窗口，
 * 两窗必然不重叠——「追加不重复」由序+窗口语义保证，不靠调用方去重。MCP 侧
 * diff-group 仍固定首窗（offset=0），不受本参数影响。
 */
export function buildGroupDiffPlan(
  leftDataIds: readonly string[],
  rightDataIds: readonly string[],
  limit: number = GROUP_DIFF_MAX_FILES,
  offset: number = 0,
): GroupDiffPlan {
  const leftSet = new Set(leftDataIds);
  const union = Array.from(new Set([...leftDataIds, ...rightDataIds]))
    .sort((left, right) => left.localeCompare(right));
  const safeOffset = Math.max(0, Math.floor(offset));
  return {
    items: union.slice(safeOffset, safeOffset + limit).map((dataId) => ({
      dataId,
      origin: leftSet.has(dataId) ? 'left' : 'right-candidate',
    })),
    truncated: union.length > safeOffset + limit,
    totalFiles: union.length,
  };
}

/**
 * 右侧候选 → 最终「仅右」行：已被左侧文件配上对的（回传 rightDataId）不算仅右。
 *
 * 例：左侧 `qa-app.properties` 按环境归一化配上右侧 `app.properties`——
 * 右侧清单里的 `app.properties` 已经在那行的对比结果里出现了，再落一行「仅右」
 * 就是同一文件两处结论打架。
 */
export function resolveRightOnlyRows(
  candidates: readonly string[],
  matchedRightDataIds: ReadonlySet<string>,
): string[] {
  return candidates.filter((dataId) => !matchedRightDataIds.has(dataId));
}

/** 单文件 diff 响应里本模块关心的字段（避免整份 ConfigDiff 进纯函数，测试好造）。 */
export interface GroupDiffInputLike {
  paired: boolean;
  identical: boolean;
  pairingRule: 'EXACT' | 'ENVIRONMENT_NORMALIZED' | 'MANUAL' | 'NONE';
  addedLines: number;
  removedLines: number;
  changedLines: number;
  rightDataId: string | null;
}

/** 左侧一行的终态归类结果。 */
export interface GroupDiffOutcome {
  conclusion: GroupDiffConclusion;
  pairingRule: GroupDiffInputLike['pairingRule'];
  added: number;
  removed: number;
  changed: number;
  /** 配上的右侧 dataId（收集起来供 resolveRightOnlyRows 排除）。 */
  rightDataId: string | null;
}

/**
 * diff 响应 → 结论。三态与单文件抽屉同口径，不许互相冒充：
 * - `paired && identical` → 'same'（这时候「相同」才是真话）；
 * - `paired && !identical` → 'different'（带 +N −N ~N）；
 * - `!paired` → 'left-only'：后端按「同名 → 去环境前后缀」都没配上——右侧确实没有
 *   这份文件的对端。注意「请求失败」不进本函数（那是 'error' 态，由调用方 catch 落行），
 *   失败≠仅左，混了就会把网络问题伪装成「右侧没配」。
 */
export function classifyGroupDiff(diff: GroupDiffInputLike): GroupDiffOutcome {
  return {
    conclusion: !diff.paired ? 'left-only' : diff.identical ? 'same' : 'different',
    pairingRule: diff.pairingRule,
    added: diff.addedLines,
    removed: diff.removedLines,
    changed: diff.changedLines,
    rightDataId: diff.rightDataId,
  };
}

/** 顶部 KPI 行的计数（过程态不计入任何桶——「还没比」不是结论）。 */
export interface GroupDiffSummary {
  same: number;
  different: number;
  leftOnly: number;
  rightOnly: number;
  error: number;
}

export function summarizeGroupDiff(rows: readonly { state: GroupDiffRowState }[]): GroupDiffSummary {
  const summary: GroupDiffSummary = { same: 0, different: 0, leftOnly: 0, rightOnly: 0, error: 0 };
  for (const row of rows) {
    if (row.state === 'same') {
      summary.same += 1;
    } else if (row.state === 'different') {
      summary.different += 1;
    } else if (row.state === 'left-only') {
      summary.leftOnly += 1;
    } else if (row.state === 'right-only') {
      summary.rightOnly += 1;
    } else if (row.state === 'error') {
      summary.error += 1;
    }
  }
  return summary;
}

/**
 * 「只看差异」行过滤（2026-11-20 W16，对齐单文件 ConfigDiffDrawer 的 onlyDiff 开关范式）。
 *
 * 整组对比的常见问题是「30 行里 25 行相同」——发版核对只关心 差异/仅一侧/失败 的行，
 * 「相同」行就是单文件视图里的 EQUAL 上下文。开关只藏 same；**过程态
 * （pending/running）必须保留**——还在跑的行凭空消失会被读成「被筛掉了」。
 * 返回未过滤时保持原引用（渲染层 memo 稳定性）。
 */
export function filterGroupDiffRows<T extends { state: GroupDiffRowState }>(
  rows: readonly T[],
  onlyDiff: boolean,
): readonly T[] {
  if (!onlyDiff) {
    return rows;
  }
  return rows.filter((row) => row.state !== 'same');
}

/** 环境（namespace 行的 environment 字段，归一后）。 */
export interface NamespaceEnvironmentRef {
  namespaceId: string;
  environment?: string | null;
}

/**
 * 对比方向：当前环境 → 按顺序取第一个存在的目标环境。
 *
 * 生产（prod）优先对 qa（生产 vs 测试是用户主诉场景），qa 向上对 uat，
 * uat 对 prod（发版方向）。不再靠列表顺序猜——线上 `intl-prd` 的列表下一个
 * 恰好是 `spider`（自定义命名空间），旧实现会把它当默认对端。
 */
const DIFF_TARGET_ENVIRONMENTS: Record<string, readonly string[]> = {
  dev: ['qa', 'uat'],
  qa: ['uat', 'prod'],
  uat: ['prod', 'qa'],
  prod: ['qa', 'uat'],
  staging: ['prod', 'qa'],
};

function normalizeEnvironment(value: string | null | undefined): string | null {
  if (!value) {
    return null;
  }
  const normalized = value.trim().toLowerCase();
  if (normalized === 'prd' || normalized === 'production') {
    return 'prod';
  }
  return normalized;
}

/**
 * 右侧命名空间默认值：**按环境语义**推断对端（2026-11-27 起）。
 *
 * 旧实现按 `/namespaces` 列表顺序取相邻——依赖「宿主按 qa→uat→prd 登记」这一惯例，
 * 一旦混入自定义命名空间（如 `spider`）就会把无关命名空间当默认对端（线上实测：
 * `intl-prd` 默认对上了 `spider`，显示「未配对」）。
 *
 * 现规则：读命名空间行的 `environment`（prd/production 归一为 prod），按
 * {@link DIFF_TARGET_ENVIRONMENTS} 的方向链找第一个存在的目标；当前环境未知/未标注
 * 时回退到列表相邻（保留原行为）。当前不在列表、或列表不足 2 个时返回 null
 * （没有可信推断就让用户手选，不瞎猜）。
 */
export function suggestRightNamespace(
  namespaces: readonly NamespaceEnvironmentRef[],
  current: string | null,
): string | null {
  if (!current || namespaces.length < 2) {
    return null;
  }
  const index = namespaces.findIndex((item) => item.namespaceId === current);
  if (index < 0) {
    return null;
  }
  const currentEnvironment = normalizeEnvironment(namespaces[index].environment);
  const preferred = currentEnvironment ? DIFF_TARGET_ENVIRONMENTS[currentEnvironment] : undefined;
  if (preferred) {
    for (const environment of preferred) {
      const target = namespaces.find((item) => item.namespaceId !== current
        && normalizeEnvironment(item.environment) === environment);
      if (target) {
        return target.namespaceId;
      }
    }
  }
  return namespaces[index + 1]?.namespaceId ?? namespaces[index - 1]?.namespaceId ?? null;
}
