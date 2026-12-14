/*
 * 组级批量视图的纯函数层（2026-11-21 波9 W-F2a）：整组导出 + 组×环境矩阵。
 *
 * <h3>为什么矩阵比对逻辑也住在本文件（裁决理由）</h3>
 * 本波文件锁内新建的 .ts 只有 groupExport.ts 一个，而 node --test（strip-types）
 * 的 import 链不能碰 .tsx——矩阵的 md5 比对/汇总规则若写在 GroupEnvMatrixDrawer.tsx
 * 里就无法被行为测试钉住。两块逻辑同属「组级批量视图」域（同一份组内清单驱动），
 * 收进同一纯函数模块（history.ts / groupDiff.ts 同款「展示规则独立 .ts 可直测」裁决）。
 *
 * <h3>并发纪律（对齐 GroupDiffDrawer 的 GROUP_DIFF_MAX_FILES 判例）</h3>
 * 组级批量动作 = 文件数 × 请求数，不设限就是请求风暴（数据面对突发敏感，仓里有
 * 模糊通配 504 前科）。三道闸：文件数截断复用 groupDiff.GROUP_DIFF_MAX_FILES（30）、
 * 并发 ≤3 的游标池（{@link runConcurrencyPool}，与 GroupDiffDrawer 内嵌 worker 同款
 * 取号-补位纪律），拉取结束后压缩为一份 ZIP 下载。
 */
import { normalizeConfigFormat } from './configFormat.ts';
import { formatUtcDateTime } from '../../utils/datetime.ts';


// .ts 扩展名不可省：本模块要被 node --test 直跑（strip-types 解析按字面路径找文件，
// useResizableDrawer→drawerWidthBalance.ts 同款判例）；组件链 (.tsx) 不受影响。
import { GROUP_DIFF_MAX_FILES } from './groupDiff.ts';
import { contentDownloadFilename } from './contentExport.ts';
import { strToU8, zipSync } from 'fflate';

/* ── 并发池与串行下载调度 ─────────────────────────────────────────── */

/** 组级批量拉取的并发上限（GroupDiffDrawer 内嵌 worker 同款纪律，抽出来共用）。 */
export const GROUP_EXPORT_POOL_CONCURRENCY = 3;

/**
 * 游标取号并发池：concurrency 路 worker 共享一个游标，完成即补位。
 *
 * 与 GroupDiffDrawer 内嵌 worker 的纪律一致（该组件先于本模块存在，池无法反向抽出
 * 共享——此处把同款调度抽成可测纯工具，组级新视图不再各写一份）：
 * <ul>
 *   <li><b>失败隔离</b>：task 内部自行 catch（落行态/记失败清单），池对 reject 吞掉
 *       不中断其它 worker——一个文件拉挂不连坐整组（GroupDiffDrawer runOne 同判例）；</li>
 *   <li><b>可取消</b>：shouldStop 每次取号前询问（epoch 计数器由调用方持有），
 *       停止后不再取新任务，已在途的由调用方在落地前用 epoch 检查丢弃。</li>
 * </ul>
 */
export async function runConcurrencyPool<T>(
  items: readonly T[],
  task: (item: T, index: number) => Promise<void>,
  opts?: { concurrency?: number; shouldStop?: () => boolean },
): Promise<void> {
  const concurrency = Math.max(1, Math.min(opts?.concurrency ?? GROUP_EXPORT_POOL_CONCURRENCY, Math.max(1, items.length)));
  let cursor = 0;
  const worker = async (): Promise<void> => {
    for (;;) {
      if (opts?.shouldStop?.()) {
        return;
      }
      const index = cursor;
      cursor += 1;
      const item = items[index];
      if (item === undefined) {
        return;
      }
      try {
        await task(item, index);
      } catch {
        /* 失败隔离：task 自负其责（见头注释），池不连坐不重抛 */
      }
    }
  };
  await Promise.all(Array.from({ length: concurrency }, () => worker()));
}

/* ── 整组 ZIP 导出 ────────────────────────────────────────────────── */

export const CONFIG_ARCHIVE_MANIFEST = 'config-manifest.json';

export interface GroupExportArchiveFile {
  namespaceId: string;
  group: string;
  dataId: string;
  format: string;
  content: string;
  masked: boolean;
}

/** 单段可逆编码，空段和点目录也保留为普通文件名。 */
function archiveSegment(value: string): string {
  if (value === '') return '~';
  if (value === '.' || value === '..') return value.replace(/\./g, '%2E');
  return encodeURIComponent(value).replace(/[!'()*~]/g, (character) => `%${character.charCodeAt(0).toString(16).toUpperCase()}`);
}

export function configArchivePath(file: Pick<GroupExportArchiveFile, 'namespaceId' | 'group' | 'dataId'>): string {
  return [file.namespaceId, file.group, file.dataId].map(archiveSegment).join('/');
}

/** 原文按 namespace/group/dataId 存放，清单保留格式和脱敏标识以便逆向导入。 */
export function createGroupExportZip(files: readonly GroupExportArchiveFile[]): Uint8Array<ArrayBuffer> {
  const entries: Record<string, Uint8Array> = Object.create(null) as Record<string, Uint8Array>;
  const manifest = files.map((file) => {
    const path = configArchivePath(file);
    if (Object.hasOwn(entries, path)) {
      throw new Error(`重复配置坐标：${path}`);
    }
    entries[path] = strToU8(groupExportFileBody(file.content, file));
    return { path, namespaceId: file.namespaceId, group: file.group, dataId: file.dataId, format: file.format, masked: file.masked };
  });
  entries[CONFIG_ARCHIVE_MANIFEST] = strToU8(JSON.stringify({ version: 1, files: manifest }, null, 2));
  return zipSync(entries, { level: 6 });
}

/**
 * 导出计划的一行。filename 复用 contentExport.contentDownloadFilename
 * （非法字符清洗 + format 扩展名推断已有单测，不另造第二套归一）。
 */
export interface GroupExportPlanItem {
  dataId: string;
  format: string;
  /** 列表通道的大小（未知为 null——估计值如实排除，不编造 0）。 */
  sizeBytes: number | null;
  filename: string;
}

export interface GroupExportPlan {
  items: GroupExportPlanItem[];
  /** 组内文件真总数（截断黄条/预览里「共 N 份」用真数，不用截断后条数）。 */
  totalFiles: number;
  truncated: boolean;
  /** 已知大小的字节数和；全部未知为 null（预览里说「大小未知」而不是 0 KB）。 */
  estimatedBytes: number | null;
}

/**
 * 组内清单 → 导出计划：按 dataId 字典序截前 limit 份（复用 GROUP_DIFF_MAX_FILES，
 * 与整组对比同一截断纪律——序稳定保证每次导出截掉的是同一批尾巴）。
 */
export function buildGroupExportPlan(
  entries: ReadonlyArray<{ dataId: string; format: string; sizeBytes: number | null }>,
  limit: number = GROUP_DIFF_MAX_FILES,
): GroupExportPlan {
  const sorted = [...entries].sort((left, right) => left.dataId.localeCompare(right.dataId));
  const windowed = sorted.slice(0, Math.max(0, limit));
  const knownSizes = windowed.filter((entry) => typeof entry.sizeBytes === 'number');
  return {
    items: windowed.map((entry) => ({
      dataId: entry.dataId,
      format: entry.format,
      sizeBytes: entry.sizeBytes,
      filename: contentDownloadFilename(entry.dataId, entry.format),
    })),
    totalFiles: sorted.length,
    truncated: sorted.length > windowed.length,
    estimatedBytes: knownSizes.length
      ? knownSizes.reduce((sum, entry) => sum + (entry.sizeBytes ?? 0), 0)
      : null,
  };
}

/**
 * 该 format 的文件能否前置 `#` 头注释：properties/yaml（及中性 txt）可以；
 * json 不行——注释会破坏 parse，「导出的文件打不开」比「没写警示」更糟。
 */
export function canPrefixHeaderComment(format: string): boolean {
  const normalized = normalizeConfigFormat(format);
  return normalized !== 'json';
}

/**
 * 导出文件体：masked 内容前置头注释如实标注（任务纪律：脱敏态文件自己说话——
 * 文件被带走后脱离了 UI 的「已脱敏」Alert，头部注释是唯一随行的真相）。
 *
 * 非 masked 或不可加注释的格式原样返回；头注释与原文之间留空行，
 * 防 properties 首键被误读为注释的一部分。
 */
export function groupExportFileBody(
  content: string,
  meta: {
    masked: boolean;
    format: string;
    namespaceId: string;
    group: string;
    dataId: string;
    exportedAt?: Date;
  },
): string {
  if (!meta.masked || !canPrefixHeaderComment(meta.format)) {
    return content;
  }
  const stamp = meta.exportedAt ? formatUtcDateTime(meta.exportedAt) : '';
  const lines = [
    '# MASKED：本文件内容来自脱敏通道（敏感值已被服务端打码为 ******）。',
    '# 这不是可用的真实配置——仅供比对/参考，请勿直接投入使用。',
    `# 来源：namespace=${meta.namespaceId} group=${meta.group} dataId=${meta.dataId}`
      + (stamp ? ` 导出于 ${stamp}（UTC）` : ''),
  ];
  // 空行分隔：join 的尾空串只贡献一个换行，防 properties 首键被误读为注释延续
  return `${lines.join('\n')}\n\n${content}`;
}

/** 按 format 给下载 MIME：json 用 application/json（文件被工具直接识别），其余文本类。 */
export function groupExportMime(format: string): string {
  return normalizeConfigFormat(format) === 'json' ? 'application/json;charset=utf-8' : 'text/plain;charset=utf-8';
}

/* ── 组×环境矩阵的比对/汇总规则 ───────────────────────────────────── */

/** 矩阵一格的状态机（ConfigEnvOverviewDrawer 的 EnvRow 同款三终态+过程态）。 */
export type MatrixCellState = 'running' | 'present' | 'absent' | 'error';

export interface MatrixCell {
  state: MatrixCellState;
  /** state=present 时该环境的内容 md5（etag 通道）；null=数据面没给（「md5 未知」，绝不编造）。 */
  md5: string | null;
  /** state=error 时的短摘要（域码/HTTP 级，不直出原始 message）。 */
  errorText?: string;
}

/** 行尾汇总判定。 */
export type MatrixRowVerdict = 'consistent' | 'diverged' | 'base-only' | 'unknown' | 'empty';

/**
 * 一行（一份文件 × 各环境格子）→ 行尾结论。基准 md5 = 比对锚（打开时的
 * activeNamespaceId，或调用方显式传入的基准环境）。
 *
 * 规则（每一款都是「不冒充」裁决，测试钉死）：
 * <ul>
 *   <li>任一格仍在 running → 'unknown'（还没比完不下结论）；</li>
 *   <li>全部格 absent → 'empty'（该文件在所有环境都不存在）；</li>
 *   <li>基准格非 present、或基准 md5 缺失 → 'unknown'（无锚：etag 缺失时把
 *       「不知道」报成「一致」是本视图最危险的一种假话）；</li>
 *   <li>任一可比格（present 且 md5 已知）与基准不等 → 'diverged'——即使存在
 *       error 格也照报（有真凭据的偏离不因个别环境不可达而吞掉）；</li>
 *   <li>可比格 ≥2（含基准）且全等 → 'consistent'；</li>
 *   <li>可比格只有基准自己：其余格全 absent → 'base-only'（仅基准环境有——
 *       有信息量的真话）；否则（存在 md5 未知的 present 格或 error 格）→ 'unknown'。</li>
 * </ul>
 */
/**
 * md5 归一（2026-11-21 波9 兵蚁 P0-2 修复）：基准列指纹来自列表通道 entry.md5（裸
 * hex），探测列来自 GET /config 的 ETag 头（RFC 7232 形如 {@code "hex"} 原样透传）——
 * 跨通道比对必须归一（trim + 小写 + 剥成对首尾引号），否则矩阵全行误报「偏离」、
 * 格内短码首字符带引号。与 listenerMd5.ts 的比对归一同纪律（引号形态同根因）。
 */
export function normalizeMatrixMd5(value: string | null | undefined): string {
  const trimmed = (value ?? '').trim().toLowerCase();
  return trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')
    ? trimmed.slice(1, -1)
    : trimmed;
}

export function matrixRowVerdict(cells: readonly MatrixCell[], baseIndex: number): MatrixRowVerdict {
  if (cells.length === 0 || baseIndex < 0 || baseIndex >= cells.length) {
    return 'unknown';
  }
  if (cells.some((cell) => cell.state === 'running')) {
    return 'unknown';
  }
  if (cells.every((cell) => cell.state === 'absent')) {
    return 'empty';
  }
  const base = cells[baseIndex];
  const baseMd5 = base.state === 'present' ? normalizeMatrixMd5(base.md5) : '';
  if (base.state !== 'present' || !baseMd5) {
    return 'unknown';
  }
  const comparable = cells.filter((cell) => cell.state === 'present' && cell.md5);
  // 跨通道比对走归一（裸 hex vs ETag 带引号形态，见 normalizeMatrixMd5 javadoc）
  if (comparable.some((cell) => normalizeMatrixMd5(cell.md5) !== baseMd5)) {
    return 'diverged';
  }
  if (comparable.length >= 2) {
    return 'consistent';
  }
  // 只剩基准自己有指纹：其余全 absent 才敢说「仅基准环境有」
  return cells.every((cell, index) => index === baseIndex || cell.state === 'absent')
    ? 'base-only'
    : 'unknown';
}

/** 顶部 KPI 计数（verdict 数组直数，过程行由调用方先判 unknown）。 */
export interface MatrixVerdictCount {
  consistent: number;
  diverged: number;
  baseOnly: number;
  unknown: number;
  empty: number;
}

export function countMatrixRowVerdicts(verdicts: readonly MatrixRowVerdict[]): MatrixVerdictCount {
  const count: MatrixVerdictCount = { consistent: 0, diverged: 0, baseOnly: 0, unknown: 0, empty: 0 };
  for (const verdict of verdicts) {
    if (verdict === 'consistent') {
      count.consistent += 1;
    } else if (verdict === 'diverged') {
      count.diverged += 1;
    } else if (verdict === 'base-only') {
      count.baseOnly += 1;
    } else if (verdict === 'unknown') {
      count.unknown += 1;
    } else {
      count.empty += 1;
    }
  }
  return count;
}

/** 初始化一行格子（基准格直接落 present + 列表通道 md5，其余 running 等探测）。 */
export function initMatrixRowCells(
  namespaceIds: readonly string[],
  baseNamespaceId: string,
  baseMd5: string | null,
): Record<string, MatrixCell> {
  const cells: Record<string, MatrixCell> = {};
  for (const namespaceId of namespaceIds) {
    cells[namespaceId] = namespaceId === baseNamespaceId
      ? { state: 'present', md5: baseMd5 }
      : { state: 'running', md5: null };
  }
  return cells;
}
