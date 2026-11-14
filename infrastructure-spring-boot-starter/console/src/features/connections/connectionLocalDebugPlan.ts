import type {
  InfrastructureExportPreflightItemVO,
  InfrastructureProviderSelectionMode,
} from '../../api/infrastructure';

export interface LocalDebugProviderBreakdown {
  providerType: string;
  uniqueConnections: number;
  sourceReferences: number;
}

type ProviderItem = Pick<
  InfrastructureExportPreflightItemVO,
  'providerType' | 'sourceReferenceCount'
>;

export function localDebugProviderBreakdown(
  items: readonly ProviderItem[],
): LocalDebugProviderBreakdown[] {
  const grouped = new Map<string, LocalDebugProviderBreakdown>();
  items.forEach((item) => {
    const providerType = item.providerType || 'UNRESOLVED_PROVIDER';
    const current = grouped.get(providerType) || {
      providerType,
      uniqueConnections: 0,
      sourceReferences: 0,
    };
    current.uniqueConnections += 1;
    current.sourceReferences += Math.max(1, item.sourceReferenceCount || 0);
    grouped.set(providerType, current);
  });
  return Array.from(grouped.values()).sort((left, right) => (
    right.uniqueConnections - left.uniqueConnections
    || right.sourceReferences - left.sourceReferences
    || left.providerType.localeCompare(right.providerType)
  ));
}

export function localDebugProviderExclusionGuidance(
  mode: InfrastructureProviderSelectionMode,
  preferredProvider: string | undefined,
  excludedCount: number,
) {
  if (excludedCount <= 0) {
    return null;
  }
  if (mode === 'ONLY_PREFERRED' && preferredProvider) {
    return `已排除 ${excludedCount} 条配置引用：当前仅保留 ${preferredProvider}，所选范围没有匹配的目标连接。可切换为“优先目标，缺失时回退”，或重新选择包含目标 Provider 的范围。`;
  }
  return `已按 Provider 策略排除 ${excludedCount} 条配置引用，请返回检查主 Provider、策略和数据范围。`;
}

export function localDebugProviderStrategyDescription(
  mode: InfrastructureProviderSelectionMode,
  preferredProvider?: string,
) {
  if (!preferredProvider) {
    return '未指定主 Provider，将按新鲜度、真实验证和凭据能力选择最佳可用来源。';
  }
  if (mode === 'ONLY_PREFERRED') {
    return `只保留 ${preferredProvider} 的真实连接；不会猜测不同端点之间的跨云等价关系，缺失项会明确排除。`;
  }
  return `优先使用 ${preferredProvider}；目标 Provider 缺失时保留其他 Provider 作为回退，并在预检中单独列出。`;
}
