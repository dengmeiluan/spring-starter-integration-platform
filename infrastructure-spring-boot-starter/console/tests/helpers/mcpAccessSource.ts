import { readFileSync, readdirSync } from 'node:fs';
import { stripComments } from './sourceText.ts';

const read = (path: string) => readFileSync(new URL(path, import.meta.url), 'utf8');

export function mcpAccessImplementationRawSource(): string {
  const pages = readdirSync(new URL('../../src/pages/mcp/', import.meta.url))
    .filter((file) => /\.(?:tsx?|ts)$/.test(file))
    .sort()
    .map((file) => read(`../../src/pages/mcp/${file}`));
  return [
    read('../../src/pages/McpAccessPage.tsx'),
    ...pages,
    read('../../src/features/mcp/mcpQueries.ts'),
  ].join('\n');
}

export function mcpAccessImplementationSource(): string {
  return stripComments(mcpAccessImplementationRawSource());
}
