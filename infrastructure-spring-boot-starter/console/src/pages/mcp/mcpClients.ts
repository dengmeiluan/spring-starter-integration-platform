

/**
 * 客户端矩阵（取自 `.recon/mcp-alignment.md` §D 的 20 项，裁到本仓真实可用的 15 项 + 边界块）。
 *
 * 裁掉的是纯 ES 工作台入口（DBX 边界保留成「不是客户端」的说明块）。每项四个字段：
 * `configPath` 是官方配置文件位置（CLI 类可写入的也标它），`snippet` 是片段类型，
 * `kind` 是它和 MCP 的关系（CLI 可写入 / CLI 手动粘贴 / IDE 配置文件 / 桌面 GUI /
 * stdio 桥 / 非客户端）。「CLI 手动粘贴」= CLI 在场但 install --write 拒写
 * （YAML/Bash 语法配置，与 infra-mcp-cli.mjs 的 refusalReason 同判）——诚实档，
 * 不与「CLI 可写入」混标（R168）。
 */
export interface ClientProfile {
  id: string;
  name: string;
  kind: string;
  configPath: string;
  snippet: 'json' | 'toml' | 'command' | 'yaml' | 'ui' | 'none';
  /**
   * UI 添加型专属（snippet: 'ui'）：设置界面路径 + 操作步骤，渲染成步骤小卡而非代码块。
   * 这类客户端没有「可复制的配置文件」，给 JSON 片段只会诱导用户去找不存在的文件。
   */
  uiSteps?: string[];
  note: string;
}


export const CLIENTS: ClientProfile[] = [
  /*
   * 2026-11-23 v3.6：本地**单文件 EXE** 接法（与 DBX 的 dbx-mcp.exe 同形态）。
   *
   * <p>为什么单列一条：其余 33 家全是「远程 HTTP」或「node + stdio 桥」，都要求
   * 客户端机器装了 Node 或能连内网端点；EXE 是**双击即用、无运行时依赖**的那条路
   * （用户实拍 DBX 配置页指的就是这种形态）。产物由 `mcp/build-exe.mjs` 用 Node 官方
   * SEA 构建，CI 三平台产出 artifact。
   *
   * <p>凭据纪律不变：EXE 内**不含**任何 token，URL/token 全部由客户端 env 注入——
   * 与「生产可写凭证永不暴露」同一条底线。
   */
  { id: 'generic-http', name: '通用 HTTP', kind: '通用远程 MCP', configPath: '（任意支持 streamable HTTP 的客户端）', snippet: 'json', note: '只有 mcpServers + Authorization: Bearer 两个约定，别的都靠客户端自己' },
  { id: 'claude-code', name: 'Claude Code', kind: 'CLI 可写入', configPath: '项目 .mcp.json 或 ~/.claude.json', snippet: 'command', note: 'claude mcp add --transport http 一条命令写进项目配置' },
  // 与 claude-code 是两个产品：桌面版只认 mcpServers，且改完必须**完全退出**再启动。
  // 这张表与 mcp/infra-mcp-cli.mjs 的 --client 清单必须逐字一致（守卫：mcpAccessPageContract）。
  { id: 'claude-desktop', name: 'Claude Desktop', kind: '桌面 GUI', configPath: '%APPDATA%\\Claude\\claude_desktop_config.json（macOS: ~/Library/Application Support/Claude/）', snippet: 'json', note: '只认 mcpServers；改完要完全退出再启动（关窗口不算）' },
  { id: 'cursor', name: 'Cursor', kind: 'IDE / 配置文件', configPath: '~/.cursor/mcp.json', snippet: 'json', note: '全局配置，改完需重启窗口才会重新握手' },
  { id: 'vscode', name: 'VS Code', kind: 'IDE / 配置文件', configPath: '.vscode/mcp.json', snippet: 'json', note: '用 servers 而不是 mcpServers，且 type 可写 http/sse' },
  { id: 'windsurf', name: 'Windsurf', kind: 'IDE / 配置文件', configPath: '~/.codeium/windsurf/mcp_config.json', snippet: 'json', note: '配置文件叫 mcp_config.json，不是 mcp.json' },
  { id: 'codex', name: 'Codex', kind: 'CLI 可写入', configPath: '~/.codex/config.toml', snippet: 'toml', note: 'TOML 表 [mcp_servers.<name>]，不是 JSON' },
  { id: 'deepseek-runtime', name: 'DeepSeekRuntime', kind: 'CLI 手动粘贴', configPath: 'cordis.yml', snippet: 'yaml', note: '插件条目 dsh-mcp-client，transport 写 streamable-http（YAML 配置，install --write 拒写）' },
  { id: 'opencode', name: 'OpenCode', kind: 'CLI 可写入', configPath: '~/.config/opencode/opencode.json', snippet: 'json', note: 'mcp.servers + type: remote（不是 http）' },
  { id: 'trae', name: 'TRAE', kind: 'CLI 可写入', configPath: '.trae/mcp.json', snippet: 'json', note: '项目级配置，随仓库走' },
  { id: 'codebuddy', name: 'CodeBuddy Code CLI', kind: 'CLI 可写入', configPath: '~/.codebuddy/.mcp.json', snippet: 'json', note: 'mcpServers + type: http' },
  { id: 'qoder', name: 'Qoder', kind: 'CLI 可写入', configPath: '~/.qoder/settings.json', snippet: 'json', note: 'settings.json 里的 mcpServers 段' },
  { id: 'cherry-studio', name: 'Cherry Studio', kind: '桌面 GUI', configPath: '设置 → MCP 服务器（面板）', snippet: 'ui', uiSteps: ['打开 设置 → MCP 服务器 → 添加服务器', '类型选 StreamableHTTP，粘贴端点 URL', 'Token 栏粘贴完整 key（也可切到 JSON 页签粘贴片段）'], note: '没有配置文件可改，一切在设置面板里点出来' },
  { id: 'antigravity', name: 'Antigravity', kind: 'IDE / 配置文件', configPath: '~/.gemini/config/mcp_config.json', snippet: 'json', note: '挂在 gemini 配置目录下，与 Gemini CLI 分住同一层' },
  // 2026-11-20 用户实报「罗列的客户端不够全」补的 7 家：每家 configPath 均按官方文档核实，
  // 宁可少而准——没核实到官方出处的（如部分国产插件的文件路径）不进这张表。
  { id: 'gemini-cli', name: 'Gemini CLI', kind: 'CLI 可写入', configPath: '~/.gemini/settings.json', snippet: 'json', note: 'mcpServers 只是 settings.json 里的一个键，不能整文件替换' },
  { id: 'cline', name: 'Cline', kind: 'VS Code 插件', configPath: '~/.cline/data/settings/cline_mcp_settings.json', snippet: 'json', note: '有专用的 cline_mcp_settings.json，与 VS Code 自己的 mcp.json 是两本账' },
  { id: 'roo-code', name: 'Roo Code', kind: 'VS Code 插件', configPath: '.roo/mcp.json（项目级）', snippet: 'json', note: 'Cline 系分叉，但认项目级 .roo/ 目录而不是全局文件' },
  { id: 'zed', name: 'Zed', kind: '编辑器 / 配置文件', configPath: '~/.config/zed/settings.json', snippet: 'json', note: '键叫 context_servers 而非 mcpServers，HTTP 端点要经 mcp-remote 桥' },
  { id: 'goose', name: 'Goose', kind: 'CLI 手动粘贴', configPath: '~/.config/goose/config.yaml', snippet: 'yaml', note: 'MCP server 在它那里叫 extension，配在顶级 extensions 键下（YAML 配置，install --write 拒写）' },
  { id: 'copilot-agent', name: 'Copilot Coding Agent', kind: '仓库托管', configPath: '.github/mcp.json（仓库根）', snippet: 'json', note: '随仓库走：PR / issue 里的 agent 读它，本地 IDE 不读这份' },
  { id: 'jetbrains', name: 'JetBrains AI Assistant', kind: 'IDE / 设置界面', configPath: 'Settings | AI | MCP（2025.1+）', snippet: 'ui', uiSteps: ['打开 Settings | AI | MCP（2025.1 起内置，无需插件）', 'Add Server 选 Streamable HTTP，填端点 URL 与 Authorization 头', '也可用 Import 从 Claude Desktop 的配置一键带入'], note: '没有独立配置文件，GUI 里加，还能一键导入 Claude Desktop 配置' },
  // 2026-11-21 波8 R162 名册扩展（CLI 侧 mcp/infra-mcp-cli.mjs 先落地，页面这边补齐
  // 对账——守卫「页面与 CLI 的 --client 清单必须一致」）。每家 configPath 按官方文档
  // 核实（铁律同上批：无官方出处不进清单）；片段形态与 CLI 侧 configFor 同判例。
  { id: 'continue', name: 'Continue', kind: 'IDE 插件', configPath: '~/.continue/config.yaml', snippet: 'yaml', note: 'mcpServers 是 YAML 列表（name/command/args/env）；远程 headers 无官方文档，走 stdio 桥' },
  { id: 'kilo-code', name: 'Kilo Code', kind: 'CLI 可写入', configPath: '~/.config/kilo/kilo.json', snippet: 'json', note: '清单嵌在 mcp 键下（OpenCode 系血统），远程条目 type: remote + headers' },
  { id: 'q-cli', name: 'Amazon Q Developer CLI', kind: 'CLI 可写入', configPath: '~/.aws/amazonq/mcp.json', snippet: 'json', note: '远程 http 只支持 OAuth/开放端点（headers 无官方文档），接入走 stdio 桥' },
  { id: 'crush', name: 'Crush', kind: 'CLI 手动粘贴', configPath: '~/.config/crush/crushrc', snippet: 'command', note: '配置是 crushrc（Bash 语法），官方接法就是 mcp add 命令行；旧 JSON 格式已 deprecated（install --write 拒写，片段手动粘贴执行）' },
  { id: 'warp', name: 'Warp', kind: 'CLI 可写入', configPath: '~/.warp/.mcp.json', snippet: 'json', note: '远程条目官方示例就是 url + headers（无 type/command 即远程），Bearer 可直连' },
  // 2026-11-21 波9 名册扩展（29→33，与 mcp/infra-mcp-cli.mjs 同批对账——守卫「页面与 CLI 的
  // --client 清单必须一致」）。四家官方文档全核实（铁律同上批：无官方出处不进清单）；
  // 四家 install --write 均可写（键结构清晰、JSON 深度合并可直达），kind 标「CLI 可写入」。
  // GitHub Copilot CLI：~/.copilot/mcp-config.json 顶层 mcpServers，远程条目 type:http+url+headers
  // （docs.github.com/en/copilot/how-tos/copilot-cli/customize-copilot/add-mcp-servers）。
  // 与 copilot-agent（.github/mcp.json 仓库托管）是两个客户端两条路径，不重复。
  { id: 'copilot-cli', name: 'GitHub Copilot CLI', kind: 'CLI 可写入', configPath: '~/.copilot/mcp-config.json', snippet: 'command', note: 'copilot mcp add --transport http 一条命令写进用户级配置；与 copilot-agent（仓库托管）是两条路径' },
  // Amp（Sourcegraph）：键是字面量 "amp.mcpServers"（点号在键名内、非嵌套），远程条目
  // url+headers 即远程、无 type 键（ampcode.com/docs/customize/mcp）；官方命令
  // amp mcp remote add <name> <url> --auth bearer。
  { id: 'amp', name: 'Amp', kind: 'CLI 可写入', configPath: '~/.config/amp/settings.json', snippet: 'json', note: '键是字面量 amp.mcpServers（点号在键名内，不是嵌套对象）；远程条目 url+headers 即远程，无 type 键' },
  // Droid（Factory）：用户级 ~/.factory/mcp.json 顶层 mcpServers，远程条目 type:http+url+headers
  // （docs.factory.com/harness/mcp）；官方命令 droid mcp add <name> <url> --type http --header …。
  { id: 'droid', name: 'Droid', kind: 'CLI 可写入', configPath: '~/.factory/mcp.json', snippet: 'json', note: 'mcpServers + type: http；官方命令 droid mcp add --type http --header Authorization' },
  // Augment Code / Auggie：Auggie CLI 的 ~/.augment/settings.json 顶层 mcpServers，远程条目
  // type:http+url+headers（docs.augmentcode.com/setup-augment/mcp + /cli/integrations）；
  // VS Code 插件侧走 Settings 面板 / Easy MCP。CLI 命令 auggie（无 mcp add 子命令，运行期 --mcp-config 覆盖）。
  { id: 'augment', name: 'Augment Code / Auggie', kind: 'CLI 可写入', configPath: '~/.augment/settings.json', snippet: 'json', note: 'mcpServers + type: http；VS Code 插件侧在 Settings 面板 / Easy MCP 里加' },
  // 2026-11-20 zcode 接入战役（与 mcp/infra-mcp-cli.mjs 的 --client 清单同批；CLI 侧条目
  // 先落地，页面这边补齐对账）：服务器清单嵌在 mcp.servers 层（不是顶层 mcpServers）；
  // http 直连会被其严格校验拒绝，须走 stdio 桥；Windows 下 command 须写 node 绝对路径。
  { id: 'zcode', name: 'ZCode', kind: 'CLI 可写入', configPath: '~/.zcode/cli/config.json', snippet: 'command', note: '清单在 mcp.servers 层（非顶层 mcpServers）；http 直连被其严格校验拒绝，须走 stdio 桥；Windows 的 command 须 node 绝对路径' },
  // note 环境变量名 2026-11-20 纠错：这里原来写 ESQ_MCP_URL/ESQ_MCP_TOKEN（es-rebuild 拷贝残留），
  // 桥实际读的是 INFRA_MCP_URL/INFRA_MCP_TOKEN（mcp/infra-mcp-stdio.mjs 与下载 .env 同名）。
  { id: 'stdio-bridge', name: 'stdio 桥', kind: 'stdio 桥', configPath: '指向本仓 mcp/infra-mcp-stdio.mjs', snippet: 'command', note: '给只支持 stdio 的客户端用：command: node + INFRA_MCP_URL/INFRA_MCP_TOKEN' },
  { id: 'local-node', name: '本地 Node CLI', kind: '本机直连', configPath: 'mcp/infra-mcp-cli.mjs', snippet: 'command', note: 'probe/install 两条命令，零依赖、可直接排障' },
  {
    id: 'not-a-client',
    name: 'MCP Server 不是客户端',
    kind: '非客户端',
    configPath: '—',
    snippet: 'none',
    note: '本控制台本身就是 MCP Server（/mcp 由它提供）。它不消费自己的工具面，所以这里没有「把它配进来」这回事',
  },
];


/**
 * 客户端家数的**唯一口径**。
 *
 * <p>`CLIENTS` 里混着最后那张「MCP Server 不是客户端」的边界说明卡（`snippet: 'none'`），
 * 它不是客户端。此前三处各自算：信号链用过滤后的 16，左轨角标与矩阵表头用
 * `CLIENTS.length` 得 17 —— 同一屏出现两个家数，读者只能猜哪个对。
 * 现在统一读这里。
 */
export const CLIENT_COUNT = CLIENTS.filter((client) => client.snippet !== 'none').length;

export const REAL_CLIENTS = CLIENTS.filter((client) => client.snippet !== 'none');


export type ClientKindCategory = 'all' | 'cli' | 'ide' | 'gui' | 'bridge';

export const clientCategoryOf = (profile: ClientProfile): Exclude<ClientKindCategory, 'all'> => {
  if (profile.kind.includes('CLI')) return 'cli';
  if (profile.snippet === 'ui' || profile.kind.includes('GUI')) return 'gui';
  if (
    profile.kind.includes('IDE')
    || profile.kind.includes('插件')
    || profile.kind.includes('编辑器')
    || profile.kind.includes('仓库')
  ) {
    return 'ide';
  }
  return 'bridge';
};
