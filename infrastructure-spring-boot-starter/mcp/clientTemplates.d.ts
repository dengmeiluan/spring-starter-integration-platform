export type ClientSnippetFormat = 'json' | 'toml' | 'yaml' | 'sh';
export type McpAuthMode = 'bearer' | 'x-mcp-token';
export type McpTransportMode = 'auto' | 'http' | 'stdio';

export interface McpClientMeta {
  id: string;
  name: string;
  kind: 'remote' | 'ide' | 'cli' | 'desktop' | 'bridge';
  defaultPath: string;
  snippet: string;
  cli: string | null;
  filename: string;
  format: ClientSnippetFormat;
  group: string;
}

export interface GenerateClientConfigOptions {
  clientId: string;
  endpointUrl: string;
  token?: string;
  authMode?: McpAuthMode;
  transport?: McpTransportMode;
  nodePath?: string;
  bridgePath?: string;
  cliPath?: string;
  surface?: 'full' | 'compact';
}

export interface GeneratedClientConfig {
  clientId: string;
  format: ClientSnippetFormat;
  extension: string;
  filename: string;
  content: string;
  writableJsonFragment: string | null;
  installHint: string;
}

export const CLIENTS: ReadonlyArray<McpClientMeta>;

export function resolveEndpointUrl(url: string, surface?: 'full' | 'compact'): string;

export function buildJsonConfigObject(options: GenerateClientConfigOptions): Record<string, unknown>;

export function generateClientConfig(options: GenerateClientConfigOptions): GeneratedClientConfig;

export function buildCurlProbeCommand(options: {
  endpointUrl: string;
  token?: string;
  authMode?: McpAuthMode;
}): string;
