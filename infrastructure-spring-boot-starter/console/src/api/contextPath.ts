/**
 * 纯函数部署上下文路径推导与防双拼（零浏览器/React 依赖，供 request.ts 与 MCP 端点生成共享）。
 *
 * 例：
 * - `/portal/infra/console/mcp` → `/portal/infra`
 * - `/portal/infra/infra/console/mcp` → `/portal/infra`（防双拼）
 * - `/portal/infrastructure-console/index.html` → `/portal`
 * - `/console/mcp` → `""`
 */
export function normalizeContextPath(pathname: string): string {
  const rawPath = (pathname || '').trim();
  const match = /\/(?:infrastructure-)?console(?=\/|$)/.exec(rawPath);
  const rawBase = match ? (match.index > 0 ? rawPath.slice(0, match.index) : '') : '';
  const trimmed = rawBase.replace(/\/+$/, '');
  if (!trimmed) {
    return '';
  }
  const segments = trimmed.split('/').filter(Boolean);
  const deduped: string[] = [];
  for (const seg of segments) {
    if (deduped.length > 0 && deduped[deduped.length - 1] === seg) {
      continue;
    }
    deduped.push(seg);
  }
  return `/${deduped.join('/')}`;
}
