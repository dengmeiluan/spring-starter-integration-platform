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

/**
 * 右侧命名空间默认值：按 namespaces 列表顺序推断「相邻环境」。
 *
 * 推断规则：后端 `/namespaces` 按宿主登记顺序返回（qa→uat→prd 自上而下登记是
 * 现网惯例），于是「相邻环境」= 列表里当前命名空间的**下一个**（qa 默认对 uat、
 * uat 默认对 prd——发版是往上走的，正向相邻是高频方向）；当前已是最后一个
 * （prd）时取**上一个**（uat↔prd 互查也是常用对，总得给一个而不是不给）。
 * 当前不在列表里、或全部命名空间只有 1 个时返回 null（没有可信推断，
 * 让用户手选，不要拿「第一个其它命名空间」瞎猜——openDiff 早期版本就是这么错的）。
 */
export function suggestRightNamespace(
  namespaceIds: readonly string[],
  current: string | null,
): string | null {
  if (!current || namespaceIds.length < 2) {
    return null;
  }
  const index = namespaceIds.indexOf(current);
  if (index < 0) {
    return null;
  }
  return namespaceIds[index + 1] ?? namespaceIds[index - 1] ?? null;
}
