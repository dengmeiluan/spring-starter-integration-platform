/** 与后端 InfrastructureConnectionHealthState 逐字对齐（四态，非布尔）。 */
export interface LocationHealthSource {
  registrationAlias: string;
  healthState: 'HEALTHY' | 'DEGRADED' | 'BLOCKED' | 'UNKNOWN';
  healthReasonText: string | null;
  healthNextActionLabel: string | null;
}

export interface LocationHealthDecoration {
  alias: string;
  state: 'healthy' | 'unhealthy' | 'unknown' | 'unregistered';
  reasonText: string | null;
  nextActionLabel: string | null;
  quiet: boolean;
}

/** 查不到的 alias 显式标「未登记」：留空会被读成健康，是最危险的默读。 */
const UNREGISTERED_TEXT = '未登记';

/**
 * 位置条目 → 连接健康装饰。四条纪律：
 * ① 健康即沉默（reason/nextAction 一律 null，调用方据此不渲染任何状态元素）
 * ② 文案只用后端下发的 healthReasonText/healthNextActionLabel，前端不拼
 * ③ alias 查不到 → unregistered + 「未登记」，不留空
 * ④ 「不知道」两态（unknown / unregistered）带 quiet，渲染层据此选弱化徽标而非染色。
 *    先例见 connectionsView.ts:795 的 quiet 档：UNKNOWN 是量大时的主导状态（实测
 *    298 行里 265 行 UNKNOWN），主导状态若与真异常同级着色，色带就不再携带信息，
 *    整表退化成警告墙。注意力要让给 DEGRADED/BLOCKED。
 */
export const decorateLocationHealth = (
  alias: string | null | undefined,
  sources: readonly LocationHealthSource[] | null | undefined,
): LocationHealthDecoration => {
  const trimmed = (alias || '').trim();
  const matched = trimmed
    ? (sources || []).find((source) => source && source.registrationAlias === trimmed)
    : undefined;
  if (!matched) {
    return {
      alias: trimmed,
      state: 'unregistered',
      reasonText: UNREGISTERED_TEXT,
      nextActionLabel: null,
      quiet: true,
    };
  }
  // 健康即沉默：不带任何文案，调用方据此不渲染状态元素。
  if (matched.healthState === 'HEALTHY') {
    return {
      alias: trimmed,
      state: 'healthy',
      reasonText: null,
      nextActionLabel: null,
      quiet: false,
    };
  }
  // UNKNOWN 自成一态：它是「没验过」，不是「没问题」，且不计入失败数。
  if (matched.healthState === 'UNKNOWN') {
    return {
      alias: trimmed,
      state: 'unknown',
      reasonText: matched.healthReasonText,
      nextActionLabel: matched.healthNextActionLabel,
      quiet: true,
    };
  }
  // DEGRADED / BLOCKED 同归失败：两者都是「现在连不好」，用户要看到原因。
  return {
    alias: trimmed,
    state: 'unhealthy',
    reasonText: matched.healthReasonText,
    nextActionLabel: matched.healthNextActionLabel,
    quiet: false,
  };
};

/** 组级红点计数：只数确认不健康的（未登记不算失败，它是登记缺口，语义不同）。 */
export const unhealthyAliasCount = (
  aliases: readonly (string | null | undefined)[],
  sources: readonly LocationHealthSource[] | null | undefined,
): number => {
  const counted = new Set<string>();
  aliases.forEach((alias) => {
    const decoration = decorateLocationHealth(alias, sources);
    if (decoration.state === 'unhealthy') {
      counted.add(decoration.alias);
    }
  });
  return counted.size;
};
