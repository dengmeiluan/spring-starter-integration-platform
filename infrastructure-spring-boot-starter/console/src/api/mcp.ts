import request from './request';

/**
 * MCP 运营面板的数据面（只读）。
 *
 * 与其它三中心页面同构：单一 GET、`{code,data}` 信封由 axios 拦截器解包，
 * 这里**只读一层**——拦截器已经解过 `{code,data}`，再读一次 `.data` 会得到 undefined
 * （这个坑在服务配置中心那轮踩过，断言已禁止再犯）。
 */
export interface McpKeyRow {
  name: string;
  /** 只给布尔位：面板是 HTTP 端点，回显 token 等于把认证面复制一份进浏览器历史。 */
  tokenConfigured: boolean;
  permissions: string[];
  /** 配置值（API-key 上写的 allowWrite）。 */
  allowWrite: boolean;
  /** 生效值（服务端当下真正放不放行）。两者并列存在，面板要能区分「配置说要写」与「真能写」。 */
  effectiveAllowWrite: boolean;
}

export interface McpActionPolicy {
  action: string;
  write: boolean;
  /** 写动作恒为 BLOCKED_BY_POLICY；只读动作恒为 NOT_APPLICABLE。 */
  productionWrite: 'BLOCKED_BY_POLICY' | 'NOT_APPLICABLE';
}

export interface McpToolRow {
  name: string;
  readOnly: boolean;
  actions: string[];
  actionPolicy: McpActionPolicy[];
}

export interface McpOverview {
  enabled: boolean;
  transport: string;
  endpoint: string;
  protocolVersion: string;
  serverName?: string | null;
  serverVersion?: string | null;
  /** 生产写口径：恒为 BLOCKED_BY_POLICY（硬不变量，不是配置）。 */
  productionWrite: 'BLOCKED_BY_POLICY';
  keys: McpKeyRow[];
  tools: McpToolRow[];
  summary: {
    keys: number;
    writeKeys: number;
    tools: number;
    permissions: string[];
  };
}

export async function getMcpOverview(): Promise<McpOverview> {
  // 拦截器已解包 {code,data}：这里拿到的就是 data 本身
  return request.get<unknown, McpOverview>('/infrastructure/mcp/overview');
}
