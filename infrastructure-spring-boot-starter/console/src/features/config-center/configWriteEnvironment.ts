const PRODUCTION_TOKENS = ['prod', 'prd', 'production', 'pro'] as const;
const TEST_TOKENS = new Set(['dev', 'qa', 'uat', 'test', 'testing', 'local', 'sit', 'perf']);

/** Whether config write controls must stay disabled under the MCP fail-closed environment policy. */
export function isConfigWriteEnvironmentProtected(environment: string | null | undefined): boolean {
  const normalized = (environment ?? '').trim().toLowerCase()
    .replace(/[_.:/\\ ]/g, '-');
  if (!normalized) {
    return true;
  }
  const tokens = normalized.split('-').filter(Boolean);
  if (tokens.some((token) => PRODUCTION_TOKENS.some((marker) => (
    token === marker || (token.startsWith(marker) && /^\d+$/.test(token.slice(marker.length)))
  )))) {
    return true;
  }
  return !tokens.some((token) => TEST_TOKENS.has(token));
}
