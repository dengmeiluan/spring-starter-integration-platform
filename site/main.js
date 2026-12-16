(() => {
  const WORKBENCH_MODES = {
    diagnose: {
      label: 'MCP ONE-HOP HUB / INFRA_DIAGNOSE',
      state: '6 VIRTUAL-THREAD ACTIONS · 0 NULLS',
      metricLabel: 'ENV-DIFF',
      metricValue: '297 ms',
      metricSub: '6-WAY PARALLEL · DRAFT 2020-12',
      badges: [
        { text: 'ONE-HOP SRE HUB', tone: 'is-teal' },
        { text: '0 ONEOF / 0 NULLS', tone: '' },
        { text: 'NEXTCALL SELF-HEAL', tone: 'is-amber' },
      ],
      code: `{
  <span class="tok-k">"tool"</span>: <span class="tok-v">"infra_diagnose"</span>,
  <span class="tok-k">"arguments"</span>: {
    <span class="tok-s">"action"</span>: <span class="tok-v">"env-diff"</span>,
    <span class="tok-s">"target"</span>: <span class="tok-v">"order-service"</span>,
    <span class="tok-s">"leftEnvironment"</span>: <span class="tok-v">"qa"</span>,
    <span class="tok-s">"rightEnvironment"</span>: <span class="tok-v">"uat"</span>
  },
  <span class="tok-c">// 13 tools / 76 ops (RO keys auto-trim to 9) · 14 SRE prompts</span>
}`,
    },
    tokens: {
      label: 'TOKEN BUDGET / X-MCP-COMPACT-TEXT',
      state: 'CENSUS -95% · COMPACT HEADER -51.9%',
      metricLabel: 'WIRE SAVING',
      metricValue: '51.9%',
      metricSub: '24,707 B → 11,886 B · FULL STRUCTURED',
      badges: [
        { text: 'X-MCP-COMPACT-TEXT', tone: 'is-teal' },
        { text: 'QUERY / KEYWORD / Q', tone: '' },
        { text: '33+ AI CLIENTS', tone: 'is-amber' },
      ],
      code: `<span class="tok-k">POST</span> /mcp <span class="tok-s">HTTP/1.1</span>
<span class="tok-s">Authorization</span>: <span class="tok-v">Bearer $INFRA_MCP_TOKEN</span>
<span class="tok-s">X-MCP-Compact-Text</span>: <span class="tok-n">true</span>

<span class="tok-c"># content[0].text: 11,389 chars → 60 chars summary</span>
<span class="tok-c"># structuredContent: 100% preserved Draft 2020-12 payload</span>
$ <span class="tok-k">infra-mcp</span> install cursor --url http://127.0.0.1:18080/mcp --write`,
    },
    spi: {
      label: '4-TIER CREDENTIAL SCOPE / PRODUCTION GUARD',
      state: 'FAIL-CLOSED 6-ENV ALLOWLIST · META FALLBACK',
      metricLabel: 'PROD WRITE',
      metricValue: 'BLOCKED',
      metricSub: 'DEV/QA/UAT/TEST/TESTING/SIT ONLY',
      badges: [
        { text: 'FAIL-CLOSED -32003', tone: 'is-amber' },
        { text: 'MISCONFIG -> META', tone: 'is-teal' },
        { text: 'PER-ITEM BATCH QUOTA', tone: '' },
      ],
      code: `<span class="tok-k">infrastructure</span>:
  <span class="tok-s">mcp</span>:
    <span class="tok-s">path</span>: <span class="tok-v">/infra-mcp</span>             <span class="tok-c"># coexists cleanly with other MCP starters</span>
    <span class="tok-s">keys</span>:
      - <span class="tok-s">credential-scope</span>: <span class="tok-v">endpoint</span>  <span class="tok-c"># invalid YAML falls back to strictest meta</span>
        <span class="tok-s">namespaces</span>: [<span class="tok-v">ns-order</span>]      <span class="tok-c"># server-side WHERE pushdown</span>
<span class="tok-c">// Any write/delete on prod or unknown env =&gt; JSON-RPC -32003 FORBIDDEN</span>`,
    },
    resources: {
      label: 'POLARDB PG 16 / V35 EXPLAIN ANALYZE',
      state: 'INDEX ONLY SCAN · HEAP FETCHES 0',
      metricLabel: 'EXECUTION',
      metricValue: '15.2 ms',
      metricSub: '61,339 LOGICAL DOCS · ~36× FASTER',
      badges: [
        { text: 'V35 COVERING INDEX', tone: 'is-teal' },
        { text: 'LOCK_TIMEOUT 10S', tone: '' },
        { text: 'SINGLE-PASS RECONCILE', tone: 'is-amber' },
      ],
      code: `<span class="tok-k">GroupAggregate</span> (actual time=<span class="tok-n">0.271..15.146</span> rows=<span class="tok-n">13</span>)
  Group Key: <span class="tok-s">product_type</span>
  -&gt; <span class="tok-k">Index Only Scan</span> using <span class="tok-v">idx_infra_resource_search_doc_stats_v35</span>
     on <span class="tok-s">infra_resource_search_doc</span> (rows=<span class="tok-n">61339</span>)
     Index Cond: (catalog_origin = <span class="tok-v">'REAL'</span>)
     <span class="tok-c">-- Planning Time: 0.620 ms | Execution Time: 15.172 ms</span>`,
    },
    connections: {
      label: 'CONNECTIONS / READ-ONLY PROBE',
      state: '8 INFRA TYPES · 0 SECRETS EXPOSED',
      metricLabel: 'VERIFIED',
      metricValue: '15 / 22',
      metricSub: 'P95 38ms · ZERO PLAIN PASSWORDS',
      badges: [
        { text: 'READ-ONLY', tone: 'is-teal' },
        { text: 'ZERO CREDENTIAL LEAK', tone: '' },
        { text: 'PROD PROTECTED', tone: 'is-amber' },
      ],
      code: `{
  <span class="tok-k">"snapshot"</span>: <span class="tok-v">"pshot-live-1"</span>,
  <span class="tok-k">"providers"</span>: [<span class="tok-s">"NACOS"</span>, <span class="tok-s">"ALIYUN"</span>, <span class="tok-s">"SELF_HOSTED"</span>],
  <span class="tok-k">"products"</span>: [
    <span class="tok-s">"PostgreSQL"</span>, <span class="tok-s">"MySQL"</span>, <span class="tok-s">"Redis"</span>, <span class="tok-s">"Kafka"</span>,
    <span class="tok-s">"RocketMQ"</span>, <span class="tok-s">"RabbitMQ"</span>, <span class="tok-s">"ES"</span>, <span class="tok-s">"Milvus"</span>
  ],
  <span class="tok-k">"credentialPolicy"</span>: <span class="tok-v">"NEVER_EXPOSED_IN_API_OR_EXPORT"</span>,
  <span class="tok-k">"readOnlyProbe"</span>: { <span class="tok-s">"reachable"</span>: <span class="tok-n">15</span>, <span class="tok-s">"total"</span>: <span class="tok-n">22</span>, <span class="tok-s">"p95Ms"</span>: <span class="tok-n">38</span> }
}`,
    },
    configs: {
      label: 'CONFIG CENTER / CROSS-ENV AST DIFF',
      state: 'MULTI-NAMESPACE · AUTO MASKED',
      metricLabel: 'SECRETS MASKED',
      metricValue: '100%',
      metricSub: 'CODEMIRROR 6 + MERGE VIEW',
      badges: [
        { text: 'AST VALIDATOR', tone: 'is-teal' },
        { text: 'MASKED SNAPSHOT IN PG', tone: '' },
        { text: 'ZERO EXISTENCE LEAK', tone: 'is-amber' },
      ],
      code: `<span class="tok-c">--- qa / DEFAULT_GROUP / order-service.properties</span>
<span class="tok-c">+++ uat / DEFAULT_GROUP / order-service.properties</span>
  <span class="tok-s">spring.datasource.url</span>=<span class="tok-v">jdbc:postgresql://pg-primary:5432/orders</span>
  <span class="tok-s">spring.datasource.password</span>=<span class="tok-v">******</span>
<span class="tok-k">- cache.redis.timeout-ms</span>=<span class="tok-n">1500</span>
<span class="tok-n">+ cache.redis.timeout-ms</span>=<span class="tok-n">800</span>`,
    },
  };

  const GALLERY_SHOTS = {
    'mcp-workbench': {
      src: './assets/mcp-workbench.png',
      route: '#/mcp · TOOLS · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/mcp',
      altZh: 'MCP 工具目录真实控制台截图：AI 一跳快捷诊断、13 工具 / 76 动作 / 14 提示词与无截断 JSON-RPC / CLI 双层预览',
      altEn: 'Real MCP Tool Catalog screenshot: one-hop AI diagnose presets, 13 tools / 76 actions / 14 prompts and non-truncating JSON-RPC & CLI preview',
      captionZh: 'MCP 工具目录：内置 infra_diagnose 六动作一跳排障预设、13 读写分离工具 / 76 动作 / 14 套 SRE 提示词与无截断双层 JSON-RPC / CLI 预览。',
      captionEn: 'MCP Tool Catalog: 6 one-hop infra_diagnose presets, 13 read/write-split tools / 76 actions / 14 SRE prompts and non-truncating JSON-RPC & CLI previews.',
    },
    'mcp-clients': {
      src: './assets/mcp-clients.png',
      route: '#/mcp · 33+ AI CLIENTS · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/mcp',
      altZh: 'MCP 33 家 AI 客户端接入矩阵真实截图：Bearer / X-Mcp-Token 鉴权切换、四步向导与实时配置生成',
      altEn: 'Real MCP 33+ AI Client Matrix screenshot: Bearer vs X-Mcp-Token header switch, 4-step onboarding and live config generator',
      captionZh: 'MCP 客户端接入矩阵：内置 33 家主流 AI 客户端（Claude Code / Cursor / Codex / VS Code 等），支持 Bearer 与 X-Mcp-Token 一键切换、四步向导与零 Clone 探活。',
      captionEn: 'MCP Client Onboarding Matrix: 33+ AI clients (Claude Code, Cursor, Codex, VS Code & more) with Bearer / X-Mcp-Token toggle, 4-step checklist and copyable probe commands.',
    },
    'mcp-keys': {
      src: './assets/mcp-keys.png',
      route: '#/mcp · KEYS & QUOTAS · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/mcp',
      altZh: 'MCP 分级密钥与配额治理真实截图：权限点矩阵、读数带、近 7 天 ECharts 用量趋势与密钥台账',
      altEn: 'Real MCP Scoped Keys & Quotas screenshot: permission matrix, readout band, 7-day ECharts usage chart and key ledger',
      captionZh: 'MCP 密钥与配额治理：展示四枚 MCP 权限点自检、密钥读数带、近 7 天 ECharts 调用趋势、四档凭据口径、环境/工具白名单与 Bucket4j 配额保护。',
      captionEn: 'MCP Key & Quota Governance: live permission matrix, key readouts, 7-day ECharts usage bar chart, 4-tier credential scopes and Bucket4j PG quotas.',
    },
    'mcp-audit': {
      src: './assets/mcp-audit.png',
      route: '#/mcp · HMAC SECURITY AUDIT · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/mcp',
      altZh: 'MCP 统一安全审计真实截图：HMAC 防篡改主库、MCP/UI/WS 通道归因与生产写拦截实证',
      altEn: 'Real MCP Unified Security Audit screenshot: HMAC tamper-evident ledger, AI/UI/WS channel attribution and blocked production write evidence',
      captionZh: 'HMAC 统一安全与调用审计：同屏汇总 MCP / UI / WS / 系统四通道高危事件，开启 HMAC 防篡改主库校验，直击生产写拦截（-32003）留痕。',
      captionEn: 'HMAC Unified Security Audit: correlates MCP, UI, WS and system events in one tamper-evident ledger, showing real blocked production write guards.',
    },
    'hero-console': {
      src: './assets/hero-console.png',
      route: '#/connections · LIGHT · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/connections',
      altZh: '连接中心真实控制台截图：多云基础设施连接发现、只读连通验证与零明文凭据保护',
      altEn: 'Real Connection Center screenshot: multi-cloud discovery, read-only probes and zero plain-text credentials',
      captionZh: '连接中心（亮色）：统一收编 Nacos、阿里云与自建来源的 8 类基础设施连接，展示快照新鲜度、只读探活与安全复制状态，生产环境自动锁定「只读观测」。',
      captionEn: 'Connection Center (Light): discovers 8 infrastructure product families from Nacos, cloud APIs and self-hosted sources with read-only health verification and zero secret leakage.',
    },
    'connections-dark': {
      src: './assets/connections-dark.png',
      route: '#/connections · DARK THEME · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/connections',
      altZh: '连接中心暗色主题真实截图：共享语义令牌的高对比暗夜运维界面',
      altEn: 'Connection Center dark theme screenshot: shared semantic tokens with WCAG 2.1 AA dark contrast',
      captionZh: '暗色主题（Dark Mode）：与亮色模式共享同一套语义色板，全部文字与徽标对比度经自动化门禁锁死 ≥ 4.5:1（Playwright WCAG 2.1 AA 42/42）。',
      captionEn: 'Dark Theme: shares semantic design tokens with light mode, with every text and semantic badge verified >= 4.5:1 across Playwright WCAG 2.1 AA (42/42).',
    },
    'resource-locator': {
      src: './assets/resource-locator.png',
      route: '#/resource-locator · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/resource-locator',
      altZh: '资源中心真实控制台截图：跨源逻辑资源聚合、结构漂移标识与分面检索',
      altEn: 'Real Resource Center screenshot: cross-source logical groups, schema drift indicators and faceted search',
      captionZh: '资源中心：将跨源库表、Topic 与索引收敛为逻辑资源视图，标出结构一致/漂移状态，底层由 PG 16 V35 覆盖索引驱动 15.2ms 聚合与 BM25 检索。',
      captionEn: 'Resource Center: rolls up physical tables, topics and indices into logical groups with schema drift detection, backed by PG 16 V35 covering-index 15.2ms aggregations.',
    },
    'config-center': {
      src: './assets/config-center.png',
      route: '#/config-center · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/config-center',
      altZh: '服务配置中心真实控制台截图：多命名空间原文浏览、CodeMirror 6 视图与敏感值自动脱敏',
      altEn: 'Real Config Center screenshot: multi-namespace viewer, CodeMirror 6 editor and automatic secret masking',
      captionZh: '服务配置中心：多命名空间只读浏览、CodeMirror 6 语法高亮与跨环境 AST 对比、敏感口令自动脱敏，并可一键反查引用到的基础设施资源。',
      captionEn: 'Config Center: multi-namespace browser with CodeMirror 6 highlighting, cross-environment AST diff, automatic password masking and reverse resource references.',
    },
    'sources-rules': {
      src: './assets/sources-rules.png',
      route: '#/sources · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/sources',
      altZh: '接入与规则真实控制台截图：来源优先级与右侧实时可复制 YAML 匹配契约',
      altEn: 'Sources & Rules screenshot: P10-P40 priority merge and live copyable declarative YAML contract',
      captionZh: '接入与规则：按 P10–P40 来源优先级自动去重合并，右侧实时渲染可复制的声明式 YAML 匹配契约，规则写错在启动期即 fail-fast 报错。',
      captionEn: 'Sources & Rules: deduplicates cross-source hits by P10-P40 priority and renders live copyable declarative YAML match rules validated fail-fast at startup.',
    },
    'pipeline-topology': {
      src: './assets/pipeline-topology.png',
      route: '#/pipeline · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/pipeline',
      altZh: '接入链路真实控制台截图：实例到命名空间、连接、连通与资源的五段健康归因',
      altEn: 'Integration Pipeline screenshot: 5-stage health dots from instance to namespace, connection, probe and resource',
      captionZh: '接入链路：以五段健康圆点串联「实例解析 → 命名空间 → 连接聚合 → 连通验证 → 资源解析」，一键筛选「可达但连不上 / 不可达 / 有缺口」异常链路。',
      captionEn: 'Integration Pipeline: traces 5 health stages from instance to namespace, connection, probe and resource with one-click gap filtering and honest attribution.',
    },
    'platform-links': {
      src: './assets/platform-links.png',
      route: '#/platform-links · REAL CHROMIUM 1440×860 · SYNTHETIC DATA',
      href: './demo/#/platform-links',
      altZh: '平台链接真实控制台截图：分组管理的内部平台脱敏凭据台账与跨页跳转',
      altEn: 'Platform Links screenshot: grouped internal portal directory with masked credentials and cross-page links',
      captionZh: '平台链接：按安全、可观测、配置中心与数据服务分组收编内网平台入口与加密凭据，默认脱敏、按需留痕查看，并支持直跳关联连接、资源与 MCP。',
      captionEn: 'Platform Links: organizes internal engineering portals and encrypted credentials by domain with audited reveal/copy and deep links to connections, resources and MCP.',
    },
  };

  const HOST_SNIPPETS = {
    agent: `# 1. Paste AGENT_SETUP.md into Claude Code / Cursor / Codex / Antigravity:
#    https://github.com/dengmeiluan/spring-starter-integration-platform/blob/master/AGENT_SETUP.md
# 2. Or auto-install into any of 33+ AI clients directly via CLI:
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs detect --json
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs install cursor \\
  --url http://127.0.0.1:18080/mcp --token "$INFRA_MCP_TOKEN" --write
node infrastructure-spring-boot-starter/mcp/infra-mcp-cli.mjs probe \\
  --url http://127.0.0.1:18080/mcp --token "$INFRA_MCP_TOKEN"`,
    maven: `<dependency>
  <groupId>io.github.dengmeiluan.infra</groupId>
  <artifactId>infrastructure-spring-boot-starter</artifactId>
  <version>3.0.0.RELEASE</version>
</dependency>`,
    spi: `@Component
public class HostSecurityContext implements InfrastructureSecurityContext {

  @Override
  public InfraUser currentUser() {
    // Read user + 13 infra:* permissions from host security context
    return HostAuthHolder.currentInfraUser();
  }

  @Override
  public InfraUser authenticateToken(String token) {
    // Invoked on WebSocket /ws/infrastructure handshakes — keep cheap
    return HostAuthHolder.verifyToken(token);
  }
}`,
    demo: `# Zero external dependencies (embedded H2 + 7-page Console + /mcp)
cd infrastructure-spring-boot-starter && mvn clean install -DskipTests
cd ../infrastructure-demo-host && mvn spring-boot:run

# Console: http://127.0.0.1:18080/infrastructure-console/index.html#/mcp
# MCP:     POST http://127.0.0.1:18080/mcp`,
  };

  const I18N = {
    'zh-CN': {
      'nav.skip': '跳到主要内容',
      'nav.workbench': '控制面',
      'nav.mcp': 'AI 原生 MCP',
      'nav.showcase': '11 张实拍',
      'nav.architecture': 'PG 16 引擎',
      'nav.host': '宿主 SPI',
      'nav.demo': '打开演示',
      'hero.eyebrow': '3.0.0.RELEASE · AI 原生 MCP 基础设施控制面 · 瘦库 BOOT-INF=0',
      'hero.title': 'AI 原生 MCP 控制面，<br /><em>一跳 SRE 诊断。</em>',
      'hero.lede': '为 AI 时代 Spring Boot 3.4（Java 21）打造的嵌入式基础设施控制面。将 Nacos、PolarDB / PostgreSQL、MySQL、Redis、Kafka、RocketMQ、RabbitMQ、Elasticsearch、Milvus 统一收编至 PG 16 V35（15.2ms 聚合），向 33+ AI Agent 提供严格契约、极省 Token、生产写删硬禁的一跳 MCP 诊断网关。',
      'hero.ctaDemo': '体验 MCP 演示',
      'hero.ctaAgent': 'AI 一键搭建',
      'hero.ctaReleases': '下载三端 EXE',
      'hero.note': '离线合成数据演示 · 7 个路由零后端直跑 · Fail-Closed 白名单生产写删永不可用',
      'wb.tab.diagnose': 'MCP 一跳诊断',
      'wb.tab.tokens': '省 Token · 33 客户端',
      'wb.tab.spi': '四档凭据 · 生产硬禁',
      'wb.tab.resources': '资源中心 · PG V35',
      'wb.tab.connections': '连接中心',
      'wb.tab.configs': '配置中心 · Diff',
      'spec.s1.label': '读写分离 · 权限自裁',
      'spec.s1.sub': '只读 Key 自动裁剪为 9 工具 · 14 提示词 · 3 URI + 3 模板',
      'spec.s2.label': '双层 LLM Token 工程',
      'spec.s2.sub': 'census 摘要 + Compact-Text 无损 structuredContent',
      'spec.s3.label': 'PG 16 V35 索引仅扫描',
      'spec.s3.sub': '61,339 逻辑资源聚合 · 提速 ~36×',
      'spec.s4.label': '三端单文件 stdio 桥',
      'spec.s4.sub': 'Win / Linux / macOS ARM64 + 一键备份落盘 CLI',
      'spec.s5.label': '全栈自动化门禁',
      'spec.s5.sub': '5,574 Java · 2,631 契约 · 240 可达 · 42 AA',
      'mcp.title': '面向 AI 时代原生重构，<br /><em>而不是把 MCP 当附录。</em>',
      'mcp.lede': '从多轮胶水盲查进化到一跳有界并发诊断：全量注册 13 读写分离工具 / 76 动作 / 14 套 SRE 提示词 / 6 资源与模板，严格遵循 JSON Schema Draft 2020-12（0 oneOf / 0 null），只读 Key 自动裁剪至 9 个安全工具（≤ 32 KB），配错凭据口径自动回落最严 meta 档，生产写删在代码层永久禁止。',
      'mcp.agentLink': '复制 AI 一键接入契约',
      'mcp.playbooks.title': '三条真实 SRE 自然语言剧本（接入即可一跳触发）',
      'mcp.pb1.prompt': '用 infra_diagnose 的 env-diff 对比 qa 与 uat 的 order-service，列出配置、连接和健康差异及证据。',
      'mcp.pb2.prompt': '用 infra_diagnose 的 blast-radius 查 order-service 关联连接重启的影响范围，标明受影响服务、配置引用与证据。',
      'mcp.pb3.prompt': '用 infra_diagnose 的 triage 排查 uat 订单服务超时线索，给出脱敏证据与下一步可执行只读建议。',
      'mcp.c1': '无状态 JSON-RPC 与发现卡（server/discover + ?surface=compact），支持 Bearer / X-Mcp-Token、Batch 逐条审计配额、429/403 分层与 2s 异步真取消；发送 X-MCP-Compact-Text: true 再省 51.9% 流量并 100% 保留 structuredContent。',
      'mcp.c2.title': '三端单文件 stdio 可执行桥',
      'mcp.c2': '基于 Node SEA 构建的零依赖单文件二进制（Windows x64 / Linux x64 / macOS ARM64），凭据仅经环境变量注入、永不进二进制，Release 同步附带 SHA256SUMS 与三端真机 E2E 冒烟。',
      'mcp.c3.title': '一键探测与安全落盘 CLI',
      'mcp.c3': '内置 33+ 主流 AI 客户端单源模板生成器，支持 detect / probe / install --write / call，拒绝写入占位符 token，合并写入前自动备份原配置，配合 AGENT_SETUP.md 实现零人工闭环。',
      'mcp.docLink': '阅读完整 MCP 协议与权限契约',
      'showcase.title': '十一张真实控制台画面，<br /><em>四联 MCP 专题，所见即演示。</em>',
      'showcase.lede': '全部 11 张画面均由当前源码构建的 React 19 + Ant Design 6 + Tailwind v4 控制台在真实无头 Chromium（1440×860）中拍摄，涵盖 4 张 MCP 专题（工具目录 / 33 家客户端 / 分级密钥与趋势 / HMAC 统一安全审计）与全七页亮暗双主题，与 <a class="inline-link" href="./demo/">/demo/ 在线演示站</a> 完全同源。',
      'gal.t1': 'MCP 工具目录',
      'gal.t2': 'MCP 33 客户端',
      'gal.t3': 'MCP 密钥配额',
      'gal.t4': 'HMAC 安全审计',
      'gal.t5': '连接中心',
      'gal.t6': '暗色主题',
      'gal.t7': '资源中心',
      'gal.t8': '配置中心',
      'gal.t9': '接入与规则',
      'gal.t10': '接入链路',
      'gal.t11': '平台链接',
      'gal.open': '在演示站打开此页',
      'arch.title': '不是拼凑的运维脚本，<br /><em>是原生 PG 16 驱动的现代引擎。</em>',
      'arch.lede': '全部运行时底座告别脆弱手搓实现：MCP 密钥、Bucket4j 限流桶、HMAC 防篡改审计、脱敏 Nacos 配置快照、依赖拓扑与三阶统一检索（EXACT / PREFIX / BM25）原生收编至 PostgreSQL 16，配合 Java 21 虚拟线程并发读与 Caffeine 3 长尾 SWR 缓存，做到冷热一致、毫秒响应。',
      'arch.p1.title': '覆盖索引与单趟对账',
      'arch.p1.body': 'V35 物化 source_count 并建立覆盖索引 idx_infra_resource_search_doc_stats_v35（带 lock_timeout=10s），61,339 文档聚合降至 15.2ms；计数对账由 2N 子查询重写为单趟 GROUP BY。',
      'arch.p2.title': '有界并发与 30m SWR',
      'arch.p2.body': 'infra_diagnose 的 env-diff（6 路并行，297ms）、triage、分面聚合与收养审计全跑在有界虚拟线程上；Caffeine 3 SWR 修复 60 秒过早逐出，全源授权自动走零子查询短路。',
      'arch.p3.title': '瘦库零胖包 · 宿主优先',
      'arch.p3.body': 'spring-boot-maven-plugin 硬锁 skip=true，CI 断言 BOOT-INF=0 与 AutoConfiguration.imports；认证、审计、缓存、连接提供方与匹配规则全部声明式 SPI，缺核心 SPI 启动期 fail-fast。',
      'arch.p4.title': '生产写删永不可用',
      'arch.p4.body': '环境判定走 fail-closed 白名单（仅 dev / qa / uat / test / testing / sit 归类测试域，空值与未知环境一律按生产处理），McpProductionGuard 从协议层锁死生产写删，且经反向破坏测试自证必咬。',
      'compare.title': '和常见零散方案的实质区别',
      'compare.col1': '工程维度',
      'compare.col2': '零散脚本 / 独立运维台 / 自建 MCP 桥',
      'compare.col3': 'spring-starter-integration-platform 3.0.0.RELEASE',
      'compare.r1.k': '接入与交付形态',
      'compare.r1.old': '额外维护一套独立系统与登录账号，菜单与权限割裂',
      'compare.r1.now': '单 Maven 依赖瘦库嵌入（BOOT-INF=0），无缝复用宿主登录态与权限 SPI',
      'compare.r2.k': '检索与目录统计性能',
      'compare.r2.old': '实时扫 Nacos / 中间件或 2N 相关子查询，动辄秒级超时',
      'compare.r2.now': '原生 PG 16 V35 覆盖索引 15.2ms Index-Only Scan + 三阶 BM25 / Trigram 统一检索',
      'compare.r3.k': 'AI Agent 排障体验',
      'compare.r3.old': '手写多轮胶水调用、schema 含 oneOf/null 导致严格客户端拒收、payload 270KB 爆上下文',
      'compare.r3.now': '13 工具 / 76 动作 / 14 提示词 + infra_diagnose 一跳 6 路并发 + Draft 2020-12 零 null + Compact-Text 省 51.9%',
      'compare.r4.k': '生产安全红线',
      'compare.r4.old': '靠前端隐藏按钮或口头约定，凭据明文滞留在日志/配置导出中',
      'compare.r4.now': 'McpProductionGuard fail-closed 生产写删硬禁 + 四档凭据配错回落 meta + HMAC 防篡改审计',
      'compare.r5.k': '开源交付与供应链',
      'compare.r5.old': '仅放几张设计稿，缺离线演示、跨平台分发与可复现校验',
      'compare.r5.now': '真机无后端 7 页演示 + GitHub Packages + Sources/Javadoc/CycloneDX SBOM + 三端单文件 EXE + SHA256SUMS',
      'arch.docLink': '阅读完整架构文档',
      'host.title': '三步嵌进宿主应用，<br /><em>或 60 秒本地起 Demo Host。</em>',
      'host.lede': '引入单个瘦库依赖、提供一个 InfrastructureSecurityContext Bean 即可接入现有系统（多 MCP Starter 共存可自定义 infrastructure.mcp.path）；想先体验？仓内自带零外部依赖（内嵌 H2）的 infrastructure-demo-host，开箱即起七页控制台与 /mcp 端点。',
      'host.agentSetup': 'AI 一键搭建契约 (AGENT_SETUP)',
      'host.quickstart': '完整 5 分钟上手',
      'host.spi': '声明式 SPI 契约',
      'cta.title': '把企业基础设施安全交给 AI 时代，<br /><em>用一个可验证控制面收口。</em>',
      'cta.body': '如果它让你的 AI Agent 排障从 6 轮缩成 1 跳、帮你省下了一套独立运维台，或者第一次把生产基础设施安全接入 Claude Code / Cursor / Codex——欢迎在 GitHub 点亮 Star。',
      'cta.demo': '先玩 MCP 演示',
      'foot.sub': '3.0.0.RELEASE · Java 21 · Spring Boot 3.4 · PolarDB PG 16 · AI-Native MCP',
      'btn.copy': '复制',
      'btn.copied': '已复制',
      'btn.copySnippet': '复制代码',
    },
    en: {
      'nav.skip': 'Skip to main content',
      'nav.workbench': 'Control Plane',
      'nav.mcp': 'AI-Native MCP',
      'nav.showcase': '11 Captures',
      'nav.architecture': 'PG 16 Engine',
      'nav.host': 'Host SPI',
      'nav.demo': 'Open Demo',
      'hero.eyebrow': '3.0.0.RELEASE · AI-NATIVE MCP INFRASTRUCTURE CONTROL PLANE · SLIM BOOT-INF=0',
      'hero.title': 'AI-native MCP control plane,<br /><em>one-hop SRE diagnostics.</em>',
      'hero.lede': 'An embeddable Spring Boot 3.4 (Java 21) infrastructure control plane built for the AI era. Unifies Nacos, PolarDB / PostgreSQL, MySQL, Redis, Kafka, RocketMQ, RabbitMQ, Elasticsearch & Milvus on PG 16 V35 (15.2ms rollups) with a strict-contract, token-engineered, fail-closed MCP gateway for 33+ AI Agents.',
      'hero.ctaDemo': 'Live MCP Demo',
      'hero.ctaAgent': 'AI One-Shot Setup',
      'hero.ctaReleases': '3-OS MCP EXEs',
      'hero.note': 'Zero-backend synthetic demo · 7 live routes · Fail-closed allowlist permanently blocks prod writes & deletes',
      'wb.tab.diagnose': 'MCP 1-Hop',
      'wb.tab.tokens': 'Tokens · 33 Clients',
      'wb.tab.spi': 'Scopes · Prod Guard',
      'wb.tab.resources': 'Resources · PG V35',
      'wb.tab.connections': 'Connections',
      'wb.tab.configs': 'Configs · Diff',
      'spec.s1.label': 'Read/Write Split · Scoped',
      'spec.s1.sub': 'RO keys auto-trim to 9 tools · 14 prompts · 3 URIs + 3 templates',
      'spec.s2.label': 'Two-Tier Token Engineering',
      'spec.s2.sub': 'census summary + Compact-Text lossless structured',
      'spec.s3.label': 'PG 16 V35 Index-Only Scan',
      'spec.s3.sub': '61,339 logical docs · ~36× speedup',
      'spec.s4.label': '3-OS Single-File stdio',
      'spec.s4.sub': 'Win / Linux / macOS ARM64 + safe backup CLI',
      'spec.s5.label': 'Verified Quality Gates',
      'spec.s5.sub': '5,574 Java · 2,631 contracts · 240 reach · 42 AA',
      'mcp.title': 'Built for the AI era first,<br /><em>not bolted on as an appendix.</em>',
      'mcp.lede': 'Move from 6 blind glue calls to one-hop virtual-thread diagnostics: 13 read/write-split tools, 76 actions, 14 built-in SRE prompts and 6 resources/templates. Strict JSON Schema Draft 2020-12 (0 oneOf, 0 nulls), auto-trimmed 9-tool read-only manifests (<= 32 KB), 4-tier scopes with meta fallback, and fail-closed production write bans.',
      'mcp.agentLink': 'Open AI one-shot setup contract',
      'mcp.playbooks.title': 'Three real copy-paste SRE prompts (one hop as soon as connected)',
      'mcp.pb1.prompt': 'Use infra_diagnose env-diff to compare order-service between qa and uat, listing config, connection, and health differences with evidence.',
      'mcp.pb2.prompt': 'Use infra_diagnose blast-radius on order-service connections to map impacted apps, config references, and evidence before restart.',
      'mcp.pb3.prompt': 'Use infra_diagnose triage to investigate uat order-service timeout clues, returning masked evidence and the next read-only call.',
      'mcp.c1': 'Stateless Streamable HTTP JSON-RPC & discovery card (server/discover + ?surface=compact) with Bearer / X-Mcp-Token, per-item batch quota, 429 vs 403 separation and 2s async cancellation. Send X-MCP-Compact-Text: true for -51.9% wire size.',
      'mcp.c2.title': '3-OS Single-File stdio Bridge',
      'mcp.c2': 'Zero-dependency Node SEA binaries for Windows x64, Linux x64 and macOS ARM64. Credentials flow strictly via env vars, never embedded in binaries, shipped with SHA256SUMS and 3-OS E2E smoke tests.',
      'mcp.c3.title': '33+ Client Auto-Installer CLI',
      'mcp.c3': 'Single-source config generator supporting detect / probe / install --write / call across 33+ AI clients, refusing placeholder tokens and backing up configs before merge alongside AGENT_SETUP.md.',
      'mcp.docLink': 'Read full MCP protocol & permission contract',
      'showcase.title': 'Eleven real console views.<br /><em>Four MCP surfaces, identical to the demo.</em>',
      'showcase.lede': 'All 11 screenshots below were captured in headless Chromium (1440×860) from the exact built React 19 + Ant Design 6 + Tailwind v4 Console bundled into <a class="inline-link" href="./demo/">/demo/</a> — featuring 4 dedicated MCP surfaces plus all 7 light/dark views.',
      'gal.t1': 'MCP Tools',
      'gal.t2': 'MCP 33 Clients',
      'gal.t3': 'MCP Keys & Quotas',
      'gal.t4': 'HMAC Audit',
      'gal.t5': 'Connections',
      'gal.t6': 'Dark Theme',
      'gal.t7': 'Resources',
      'gal.t8': 'Config Center',
      'gal.t9': 'Sources & Rules',
      'gal.t10': 'Pipeline',
      'gal.t11': 'Platform Links',
      'gal.open': 'Open this view in demo',
      'arch.title': 'Not brittle ops scripts.<br /><em>A native PG 16 modern engine.</em>',
      'arch.lede': 'MCP keys, Bucket4j quotas, HMAC tamper-evident audits, masked Nacos config snapshots, dependency graphs and 3-tier unified search (EXACT / PREFIX / BM25) all live natively in PostgreSQL 16, paired with Java 21 virtual threads and Caffeine 3 30-minute SWR caching.',
      'arch.p1.title': 'Covering Index & Single-Pass Reconcile',
      'arch.p1.body': 'V35 materializes source_count with covering index idx_infra_resource_search_doc_stats_v35 (bounded lock_timeout=10s), cutting 61,339-doc catalog stats to 15.2ms while rewriting 2N reconciliation subqueries into one GROUP BY.',
      'arch.p2.title': 'Virtual Threads & 30m SWR Cache',
      'arch.p2.body': 'infra_diagnose env-diff (6-way parallel, 297ms), triage, connection facets and adoption audits execute on bounded virtual threads with zero premature 60s SWR eviction.',
      'arch.p3.title': 'Slim Library JAR · Host First',
      'arch.p3.body': 'spring-boot-maven-plugin locks skip=true and CI enforces BOOT-INF=0 with AutoConfiguration.imports. Security, audit, cache, providers and declarative rules plug in via SPI.',
      'arch.p4.title': 'Production Writes & Deletes Blocked',
      'arch.p4.body': 'Fail-closed allowlist (only dev/qa/uat/test/testing/sit count as test; null, blank and unknown environments count as production). McpProductionGuard blocks production writes & deletes at the protocol layer and is mutation-tested.',
      'compare.title': 'How it differs from ad-hoc tooling',
      'compare.col1': 'Dimension',
      'compare.col2': 'Ad-hoc Scripts / Standalone Portal / Custom MCP Bridge',
      'compare.col3': 'spring-starter-integration-platform 3.0.0.RELEASE',
      'compare.r1.k': 'Delivery & Embedding',
      'compare.r1.old': 'Separate service, separate login, disconnected permissions',
      'compare.r1.now': 'Single slim Maven starter (BOOT-INF=0) inheriting host auth & permission SPI',
      'compare.r2.k': 'Search & Catalog Speed',
      'compare.r2.old': 'Live Nacos/middleware polling or 2N subqueries causing timeouts',
      'compare.r2.now': 'PG 16 V35 15.2ms Index-Only Scan + 3-tier BM25 / Trigram unified search',
      'compare.r3.k': 'AI Agent Ergonomics',
      'compare.r3.old': 'Multi-hop glue calls, oneOf/null schema rejections, 270KB context bloat',
      'compare.r3.now': '13 tools / 76 ops / 14 prompts + 1-hop infra_diagnose + Draft 2020-12 0 nulls + Compact-Text (-51.9%)',
      'compare.r4.k': 'Production Safety',
      'compare.r4.old': 'UI-hidden buttons or manual discipline, secrets leaking in exports',
      'compare.r4.now': 'Fail-closed McpProductionGuard + 4-tier scope meta fallback + HMAC tamper-evident audit',
      'compare.r5.k': 'Open-Source Supply Chain',
      'compare.r5.old': 'Mockup screenshots only, no offline demo or reproducible checksums',
      'compare.r5.now': 'Real 7-page zero-backend demo + GitHub Packages + Sources/Javadoc/SBOM + 3-OS EXEs + SHA256SUMS',
      'arch.docLink': 'Read full architecture guide',
      'host.title': 'Embed in three steps,<br /><em>or boot Demo Host in 60 seconds.</em>',
      'host.lede': 'Add one slim Maven starter and provide an InfrastructureSecurityContext bean (customize infrastructure.mcp.path to coexist with sibling MCP starters). Want to explore locally? Boot the zero-dependency H2 infrastructure-demo-host out of the box.',
      'host.agentSetup': 'AI One-Shot Setup (AGENT_SETUP)',
      'host.quickstart': 'Full 5-Minute Quickstart',
      'host.spi': 'Declarative SPI Contract',
      'cta.title': 'Bring enterprise infra safely into the AI era<br /><em>with one verifiable control plane.</em>',
      'cta.body': 'If it shrinks AI incident triage from 6 hops to 1, saves you a separate ops portal, or lets you wire production infra safely into Claude Code / Cursor / Codex — star the repository on GitHub.',
      'cta.demo': 'Try Live MCP Demo',
      'foot.sub': '3.0.0.RELEASE · Java 21 · Spring Boot 3.4 · PolarDB PG 16 · AI-Native MCP',
      'btn.copy': 'Copy',
      'btn.copied': 'Copied',
      'btn.copySnippet': 'Copy snippet',
    },
  };

  let currentLang = 'zh-CN';
  let currentGallery = 'mcp-workbench';
  let currentHostTab = 'agent';

  const wbButtons = Array.from(document.querySelectorAll('[data-workbench-tab]'));
  const wbLabel = document.querySelector('[data-workbench-label]');
  const wbState = document.querySelector('[data-workbench-state]');
  const wbCode = document.querySelector('[data-workbench-code]');
  const wbMetricLabel = document.querySelector('[data-workbench-metric-label]');
  const wbMetricValue = document.querySelector('[data-workbench-metric-value]');
  const wbMetricSub = document.querySelector('[data-workbench-metric-sub]');
  const wbBadges = document.querySelector('[data-workbench-badges]');

  function activateWorkbench(mode, moveFocus = false) {
    const entry = WORKBENCH_MODES[mode];
    if (!entry) return;
    wbButtons.forEach((btn) => {
      const active = btn.dataset.workbenchTab === mode;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-selected', String(active));
      btn.tabIndex = active ? 0 : -1;
      if (active && moveFocus) btn.focus();
    });
    if (wbLabel) wbLabel.textContent = entry.label;
    if (wbState) wbState.textContent = entry.state;
    if (wbCode) {
      wbCode.innerHTML = entry.code;
      const pre = wbCode.parentElement;
      if (pre) {
        pre.classList.remove('mode-flash');
        void pre.offsetWidth;
        pre.classList.add('mode-flash');
      }
    }
    if (wbMetricLabel) wbMetricLabel.textContent = entry.metricLabel;
    if (wbMetricValue) wbMetricValue.textContent = entry.metricValue;
    if (wbMetricSub) wbMetricSub.textContent = entry.metricSub;
    if (wbBadges) {
      wbBadges.innerHTML = entry.badges
        .map((b) => `<span class="badge-chip${b.tone ? ' ' + b.tone : ''}">${b.text}</span>`)
        .join('');
    }
  }

  wbButtons.forEach((btn, idx) => {
    btn.addEventListener('click', () => activateWorkbench(btn.dataset.workbenchTab));
    btn.addEventListener('keydown', (event) => {
      if (event.key === 'Home') {
        event.preventDefault();
        activateWorkbench(wbButtons[0].dataset.workbenchTab, true);
        return;
      }
      if (event.key === 'End') {
        event.preventDefault();
        activateWorkbench(wbButtons[wbButtons.length - 1].dataset.workbenchTab, true);
        return;
      }
      if (!['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(event.key)) return;
      event.preventDefault();
      const delta = event.key === 'ArrowDown' || event.key === 'ArrowRight' ? 1 : -1;
      const next = wbButtons[(idx + delta + wbButtons.length) % wbButtons.length];
      activateWorkbench(next.dataset.workbenchTab, true);
    });
  });

  const galleryButtons = Array.from(document.querySelectorAll('[data-gallery-tab]'));
  const galleryImg = document.querySelector('[data-gallery-image]');
  const galleryRoute = document.querySelector('[data-gallery-route]');
  const galleryCaption = document.querySelector('[data-gallery-caption]');
  const galleryLink = document.querySelector('[data-gallery-link]');

  function activateGallery(key, moveFocus = false) {
    const shot = GALLERY_SHOTS[key];
    if (!shot) return;
    currentGallery = key;
    galleryButtons.forEach((btn) => {
      const active = btn.dataset.galleryTab === key;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-selected', String(active));
      btn.tabIndex = active ? 0 : -1;
      if (active && moveFocus) btn.focus();
    });
    if (galleryImg) {
      galleryImg.src = shot.src;
      galleryImg.alt = currentLang === 'en' ? shot.altEn : shot.altZh;
    }
    if (galleryRoute) galleryRoute.textContent = shot.route;
    if (galleryCaption) galleryCaption.textContent = currentLang === 'en' ? shot.captionEn : shot.captionZh;
    if (galleryLink) galleryLink.href = shot.href;
  }

  galleryButtons.forEach((btn, idx) => {
    btn.addEventListener('click', () => activateGallery(btn.dataset.galleryTab));
    btn.addEventListener('keydown', (event) => {
      if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return;
      event.preventDefault();
      let nextIdx = idx;
      if (event.key === 'Home') nextIdx = 0;
      else if (event.key === 'End') nextIdx = galleryButtons.length - 1;
      else nextIdx = (idx + (event.key === 'ArrowRight' ? 1 : -1) + galleryButtons.length) % galleryButtons.length;
      activateGallery(galleryButtons[nextIdx].dataset.galleryTab, true);
    });
  });

  const hostTabs = Array.from(document.querySelectorAll('[data-host-tab]'));
  const hostCode = document.querySelector('[data-host-code]');

  function activateHostTab(key) {
    if (!HOST_SNIPPETS[key]) return;
    currentHostTab = key;
    hostTabs.forEach((btn) => {
      const active = btn.dataset.hostTab === key;
      btn.classList.toggle('is-active', active);
      btn.setAttribute('aria-selected', String(active));
    });
    if (hostCode) hostCode.textContent = HOST_SNIPPETS[key];
  }

  hostTabs.forEach((btn) => {
    btn.addEventListener('click', () => activateHostTab(btn.dataset.hostTab));
  });

  async function copyText(text, button) {
    const dict = I18N[currentLang];
    const original = button.textContent;
    try {
      await navigator.clipboard.writeText(text);
    } catch {
      const area = document.createElement('textarea');
      area.value = text;
      area.style.position = 'fixed';
      area.style.opacity = '0';
      document.body.appendChild(area);
      area.select();
      document.execCommand('copy');
      area.remove();
    }
    button.classList.add('is-copied');
    button.textContent = dict['btn.copied'];
    window.setTimeout(() => {
      button.classList.remove('is-copied');
      button.textContent = original;
    }, 1500);
  }

  document.querySelectorAll('[data-copy]').forEach((btn) => {
    btn.addEventListener('click', () => copyText(btn.dataset.copy || '', btn));
  });

  document.querySelectorAll('[data-copy-i18n]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const key = btn.getAttribute('data-copy-i18n');
      const text = (key && I18N[currentLang]?.[key]) || '';
      if (text) copyText(text, btn);
    });
  });

  const copyHostBtn = document.querySelector('[data-copy-host]');
  if (copyHostBtn) {
    copyHostBtn.addEventListener('click', () => copyText(HOST_SNIPPETS[currentHostTab] || '', copyHostBtn));
  }

  const langToggle = document.querySelector('[data-language-toggle]');
  function applyLanguage(lang) {
    currentLang = lang === 'en' ? 'en' : 'zh-CN';
    const dict = I18N[currentLang];
    document.documentElement.lang = currentLang;
    document.querySelectorAll('[data-i18n]').forEach((el) => {
      const key = el.getAttribute('data-i18n');
      if (key && dict[key]) el.textContent = dict[key];
    });
    document.querySelectorAll('[data-i18n-html]').forEach((el) => {
      const key = el.getAttribute('data-i18n-html');
      if (key && dict[key]) el.innerHTML = dict[key];
    });
    if (langToggle) {
      langToggle.textContent = currentLang === 'en' ? '中文' : 'EN';
    }
    activateGallery(currentGallery);
  }

  if (langToggle) {
    langToggle.addEventListener('click', () => {
      applyLanguage(currentLang === 'zh-CN' ? 'en' : 'zh-CN');
    });
  }

  activateWorkbench('diagnose');
  activateGallery('mcp-workbench');
  activateHostTab('agent');
})();
