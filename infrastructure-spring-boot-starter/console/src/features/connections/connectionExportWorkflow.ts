import type {
  InfrastructureConnectionSelectionRequest,
  InfrastructureExportDownload,
  InfrastructureExportFormatRiskVO,
  InfrastructureExportPreflightItemVO,
} from '../../api/infrastructure';
import type { ConnectionSelection } from './connectionSelection';

// CONN-13：高风险管理类格式和消费/管理型测试连接默认不勾选，
// 风险事实均来自后端注册表/分类器，前端不自行推断。
export const isDefaultUncheckedExportFormat = (
  risk: Pick<InfrastructureExportFormatRiskVO, 'riskLevel'>,
) => risk.riskLevel === 'HIGH_RISK_ADMIN';

export const defaultCheckedExportFormatKeys = (
  risks: InfrastructureExportFormatRiskVO[],
) => risks
  .filter((risk) => !isDefaultUncheckedExportFormat(risk))
  .map((risk) => risk.formatKey);

export const isDefaultUncheckedExportConnection = (
  record: { credentialHandoffProfile: string | null },
) => record.credentialHandoffProfile === 'TEST_READ_WRITE';

export const defaultCheckedExportConnectionIds = (
  records: { connectionId: string; credentialHandoffProfile: string | null }[],
) => records
  .filter((record) => !isDefaultUncheckedExportConnection(record))
  .map((record) => record.connectionId);

export function buildInfrastructureSelectionRequest(
  selection: ConnectionSelection,
  snapshotVersion: string,
): InfrastructureConnectionSelectionRequest {
  if (selection.mode === 'FILTER_ALL') {
    return {
      selectionMode: 'FILTER_ALL',
      filter: selection.filter,
      excludedIds: selection.excludedIds,
      snapshotVersion: selection.snapshotVersion,
    };
  }
  return {
    selectionMode: 'EXPLICIT_IDS',
    connectionIds: selection.connectionIds,
    snapshotVersion,
  };
}

export function infrastructurePreflightSummary(counts: Record<string, number>) {
  const count = (category: string) => Math.max(0, counts[category] || 0);
  const productionConfirmationCount = count(
    'PRODUCTION_READ_ONLY_CONFIRMATION_REQUIRED',
  );
  const downloadable = count('EXPORTABLE')
    + count('METADATA_ONLY')
    + productionConfirmationCount;
  // 后端 isBlocked 只拦这三类：它们仍然会进入压缩包的安全清单，但状态是
  // FAILED、不会产出任何配置文件。SNAPSHOT_CHANGED 不同，它会直接中止整次导出。
  const skippedByPolicy = count('FORMAT_UNSUPPORTED')
    + count('PARSE_FAILED')
    + count('PERMISSION_DENIED');
  const blocked = skippedByPolicy + count('SNAPSHOT_CHANGED');
  return {
    downloadable,
    blocked,
    skippedByPolicy,
    total: downloadable + blocked,
    productionConfirmationCount,
    snapshotChanged: count('SNAPSHOT_CHANGED') > 0,
  };
}

// 导出失败原因原本被 catch {} 整个吃掉，页面统一提示“导出失败或确认已过期，
// 请重新预检”。但真实原因里有一部分根本不是“重新预检”能解决的（超过单次导出上限、
// 服务端限额配置无效），照着这句提示重试只会一直失败。后端已经写好的中文原因
// 一律原样透出，只给机器码补上可执行动作。
const EXPORT_FAILURE_TEXTS: Record<string, string> = {
  'SNAPSHOT_CHANGED': '连接快照已变化，导出没有执行。请先刷新来源，再重新预检导出。',
  '批量导出记录数超过限制': '所选连接数超过单次导出上限，导出没有执行。请缩小选择范围后重试，重新预检不会解除这个限制。',
  '批量导出大小限制配置无效': '服务端导出体积限额配置无效，导出没有执行。这不是重试能解决的问题，请联系管理员修正配置。',
  '导出连接已中断': '导出在写入过程中断开，压缩包不完整，不要使用已下载的文件。可以重试一次；若继续失败请联系管理员查看服务端日志。',
};

export function infrastructureExportFailureText(reason: string | null | undefined) {
  const raw = (reason || '').trim();
  const mapped = EXPORT_FAILURE_TEXTS[raw];
  if (mapped) {
    return mapped;
  }
  if (!raw) {
    return '导出失败，未收到服务端原因。请重新预检；若继续失败请联系管理员。';
  }
  // 全大写下划线的机器码对用户没有意义，不能倾倒到主提示（UX-10）。
  // 给出可执行的友好文案；需要精确对照审计时改用 infrastructureExportFailureDetail 取码。
  return /^[A-Z0-9_]+$/.test(raw)
    ? '导出失败，请重新预检；若继续失败请联系管理员按审计回执排查。'
    : `导出失败：${raw}`;
}

/** 仅在需要精确机器码（审计/诊断）时取用；普通界面应使用 infrastructureExportFailureText。 */
export function infrastructureExportFailureDetail(reason: string | null | undefined) {
  const raw = (reason || '').trim();
  return raw && /^[A-Z0-9_]+$/.test(raw) && !EXPORT_FAILURE_TEXTS[raw] ? raw : '';
}

export function infrastructureExportSuccessText(input: {
  auditReceiptId?: string | null;
  skippedByPolicy: number;
  downloadable?: number;
}) {
  const receipt = input.auditReceiptId ? `，审计回执 ${input.auditReceiptId}` : '';
  // 预检拦下的记录照样会进压缩包的清单，但状态是 FAILED、没有配置文件。
  // 只说一句“导出完成”会让人以为选中的每一条都在压缩包里。
  if (input.skippedByPolicy > 0) {
    return `导出完成：${input.skippedByPolicy} 条按预检结论跳过，未写入配置文件；${configCountText(input.downloadable)}详情见压缩包内安全清单${receipt}`;
  }
  const head = configCountText(input.downloadable);
  return input.auditReceiptId
    ? `导出完成${head}，审计回执 ${input.auditReceiptId}`
    : `导出完成${head}，请查看压缩包内的安全清单`;
}

function configCountText(downloadable: number | undefined): string {
  // 测试需要一眼确认本次包里到底导出了多少条配置，而不只是“完成”。可下载计数已排除
  // 被策略跳过的记录；其中按预检可能含安全元数据条目，故用“配置条目”这一准确表述。
  if (typeof downloadable !== 'number' || downloadable <= 0) {
    return '';
  }
  return `共 ${downloadable} 条配置条目进入压缩包，`;
}

export function summarizeInfrastructurePreflightReasons(
  items: InfrastructureExportPreflightItemVO[],
) {
  const summaries = new Map<string, {
    category: InfrastructureExportPreflightItemVO['category'];
    reasonCode: string;
    reasonText: string | null;
    count: number;
    environments: Set<string>;
    productTypes: Set<string>;
  }>();

  items.forEach((item) => {
    if (!item.reasonCode) {
      return;
    }
    const key = `${item.category}\u0000${item.reasonCode}`;
    const summary = summaries.get(key) || {
      category: item.category,
      reasonCode: item.reasonCode,
      // Plan2-B1：后端随 item 下发的 narrative 文本（健康域）原样聚合透传；
      // 同 key 的文本必然相同（同一码同一段话），取首见即可。
      reasonText: item.reasonText,
      count: 0,
      environments: new Set<string>(),
      productTypes: new Set<string>(),
    };
    summary.count += 1;
    if (item.environment) {
      summary.environments.add(item.environment);
    }
    if (item.productType) {
      summary.productTypes.add(item.productType);
    }
    summaries.set(key, summary);
  });

  return Array.from(summaries.values())
    .map((summary) => ({
      ...summary,
      environments: Array.from(summary.environments).sort(),
      productTypes: Array.from(summary.productTypes).sort(),
    }))
    .sort((left, right) => (
      right.count - left.count
      || left.category.localeCompare(right.category)
      || left.reasonCode.localeCompare(right.reasonCode)
    ));
}

interface InfrastructureExportSaveDependencies {
  createObjectURL: (blob: Blob) => string;
  clickDownload: (url: string, filename: string) => void;
  revokeObjectURL: (url: string) => void;
  clearSecrets: () => void;
}

export function saveInfrastructureExport(
  result: InfrastructureExportDownload,
  dependencies: InfrastructureExportSaveDependencies,
) {
  let objectUrl: string | null = null;
  try {
    objectUrl = dependencies.createObjectURL(result.blob);
    dependencies.clickDownload(objectUrl, result.filename);
  } finally {
    if (objectUrl) {
      dependencies.revokeObjectURL(objectUrl);
    }
    dependencies.clearSecrets();
  }
}
