/**
 * 读数带的「—」到底在说什么（2026-11-18）。
 *
 * <h3>为什么需要</h3>
 * 读数带四格（逻辑资源 / 本页物理成员 / 来源 / 结构漂移）在拿不到数据时一律显示「—」。
 * 这在原则上是**对的**（假零比空白更危险，本仓既有结论），但「—」本身不解释原因：
 * 用户看到四个破折号，无法判断是"没权限""接口失败"还是"还没扫完"。
 * 实测就遇到过一个真实场景：测试账号解析出的目录授权范围为空，
 * 后端 `catalogStats` 直接返回零计数，于是四格全「—」，而界面上没有任何线索。
 *
 * <h3>为什么抽成纯函数</h3>
 * 原因判定有优先级（错误 > 未就绪 > 统计范围为空 > 正常），这种优先级最容易在
 * 组件里被写成一团 if，且不易验证。抽出来后每种情形都能被单测钉住。
 */
export type ReadoutKind = 'logical' | 'physical' | 'source' | 'drift';

export interface ReadoutContext {
  /** 列表请求的失败原因（已归类过的短句）；为 null 表示没失败。 */
  listErrorReason: string | null;
  /** 选项（命名空间/产品等）是否已加载；未加载时读数一律不可信。 */
  optionsLoaded: boolean;
  /** 后端 catalog-stats 的逻辑资源计数；null 表示后端没给（授权范围为空或接口未就绪）。 */
  statsLogicalCount: number | null;
  /** 本页物理成员计数。 */
  pagePhysicalCount: number;
  /** 后端是否提供了来源维度（当前后端不产出 sourceCounts）。 */
  hasSourceDimension: boolean;
}

const KIND_LABEL: Record<ReadoutKind, string> = {
  logical: '逻辑资源',
  physical: '本页物理成员',
  source: '来源',
  drift: '结构漂移',
};

/**
 * 返回该格「—」的解释文本；返回 null 表示这一格有数、不需要解释。
 */
export function readoutHint(kind: ReadoutKind, context: ReadoutContext): string | null {
  const label = KIND_LABEL[kind];
  if (context.listErrorReason) {
    return `${label}不可用：列表查询失败（${context.listErrorReason}）`;
  }
  if (!context.optionsLoaded) {
    return `${label}不可用：筛选选项尚未加载完成，请稍候或重试`;
  }
  if (context.statsLogicalCount === null) {
    // 后端在「授权范围内没有任何来源」时直接返回零计数——这是本环境最常见的成因
    return `${label}不可用：目录统计为空（当前账号的授权范围内没有可统计的来源）`;
  }
  if (kind === 'source' && !context.hasSourceDimension) {
    return '来源维度未覆盖：后端 catalog-stats 不返回 sourceCounts，不是 0，是没有这项统计';
  }
  if (kind === 'physical' && context.pagePhysicalCount === 0) {
    return null;
  }
  return null;
}
