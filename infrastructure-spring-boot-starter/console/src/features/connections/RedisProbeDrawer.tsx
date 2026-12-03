import { Alert, Button, Drawer, Input, Space, Typography } from 'antd';
import { DrawerFooter } from '../../components/DrawerFooter';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
import SemanticTag from '../../components/SemanticTag';
import { panelCellStyle, panelCellTone } from '../resource-locator/panelCellTone';
import { formatDuration } from '../../utils/datetime.ts';
import { DrawerResizeHandle } from '../../components/DrawerResizeHandle';
/* eslint-disable @typescript-eslint/no-explicit-any */
// Plan2-E1 壳瘦身：Redis Key 探活抽屉（仅测试环境开放），自 ConnectionsPage 拆出。
// 2.0.53：socketConnected 死 prop 删除——探活走 HTTP（probeRedisKey），断连不影响本抽屉。
export interface RedisProbeDrawerProps {
  closeRedisKeyProbe: () => void;
  probeElapsedMs: number | null;
  probeError: string | null;
  probeKey: string;
  probeLoading: boolean;
  probePresentation: any;
  probeResult: any;
  probeTarget: any;
  runRedisKeyProbe: () => void;
  safeEndpointSummary: any;
  setProbeElapsedMs: (v: any) => void;
  setProbeError: (v: any) => void;
  setProbeKey: (v: any) => void;
  setProbeResult: (v: any) => void;
}

export function RedisProbeDrawer(props: RedisProbeDrawerProps) {
  const {
    closeRedisKeyProbe, probeElapsedMs, probeError, probeKey, probeLoading,
    probePresentation, probeResult, probeTarget, runRedisKeyProbe,
    safeEndpointSummary, setProbeElapsedMs, setProbeError, setProbeKey,
    setProbeResult,
  } = props;
  // 2026-11-21 R117 尾批：抽屉宽度拖拽+记忆（ExportDrawer 同款三行接线；键已登记 prefsKeys）
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.connections.redisProbeDrawer.width.v1');
  return (
    <>
        {/* 2.0.47 无弹窗收尾:最后两个弹窗转右侧抽屉(与预检/刷新同款,点遮罩即关) */}
        <Drawer
      rootClassName="infra-console-layer"
          width={drawerWidth ?? 'min(520px, 100vw)'}
          title={probeTarget ? `Redis Key 探活：${probeTarget.displayName}` : 'Redis Key 探活'}
          open={Boolean(probeTarget)}
          destroyOnHidden
          onClose={closeRedisKeyProbe}
          footer={(
            <DrawerFooter>
              <Button onClick={closeRedisKeyProbe}>关闭</Button>
              <Button
                type="primary"
                loading={probeLoading}
                disabled={!probeKey.trim() || probeLoading}
                onClick={() => void runRedisKeyProbe()}

              >
                开始探活
              </Button>
            </DrawerFooter>
          )}
        >
          {/* 左缘拖拽手柄：与 ExportDrawer/PlatformLinkEditModal 同款（样式由 detail-drawer.css
              的 .infra-drawer-resize-handle 提供，ConsoleApp 全局引入），双击恢复默认宽度。 */}
          <DrawerResizeHandle onMouseDown={startDrawerResize} onDoubleClick={resetDrawerWidth} />
          <Space orientation="vertical" size={12} style={{ width: '100%' }}>
            <Alert
              type="info"
              showIcon
              title="测试环境（dev/qa/uat）：EXISTS/TYPE/TTL + string 键取值（值经截断与凭据打码）；不枚举 Key。生产环境仍只做 EXISTS/TYPE/TTL，不返回值内容。"
            />
            {probeTarget ? (
              <Typography.Text type="secondary">
                {/* R186 扁平高亮：host:port 是机器坐标（可逐字符核对），包 <code> 走
                    等宽——detail-grid 外裸 code 只有 UA 默认等宽，套跨页原语
                    .infra-code-chip（--qh-mono+淡底，Key 类型行的同语义升档）。 */}
                目标连接：{probeTarget.displayName} · 端点{' '}
                <code className="infra-code-chip">{safeEndpointSummary(probeTarget.endpointSummary)}</code>
              </Typography.Text>
            ) : null}
            <Input
              aria-label="探活 Key"
              allowClear
              maxLength={512}
              placeholder="输入完整 Key（如 order:123），不支持通配符枚举"
              value={probeKey}
              onChange={(event) => {
                // 结果不回显 Key 内容（红线 #1），继续展示上一次结果会让用户误以为属于新输入，
                // 因此编辑输入时同步作废旧结果与耗时。
                setProbeKey(event.target.value);
                setProbeResult(null);
                setProbeError(null);
                setProbeElapsedMs(null);
              }}
              onPressEnter={() => {
                if (probeKey.trim() && !probeLoading) {
                  void runRedisKeyProbe();
                }
              }}
            />
            {probeError ? (
              <Alert
                type="error"
                showIcon
                title="探活失败"
                description={probeError}
                action={(
                  <Button
                    size="small"
                    disabled={!probeKey.trim() || probeLoading}
                    onClick={() => void runRedisKeyProbe()}
                  >
                    重试
                  </Button>
                )}
              />
            ) : null}
            {probePresentation ? (
              <div className="connection-redis-probe-result">
                <Alert type={probePresentation.tone} showIcon title={probePresentation.conclusion} />
                <dl className="infrastructure-detail-grid">
                  <div>
                    <dt>连通性</dt>
                    <dd>
                      {/* R117 尾批：结论行分色——tone 由 redisKeyProbePresentation 按 outcome
                          裁定（成功 success 绿/失败 error 红/受限 warning），透传 SemanticTag。 */}
                      <SemanticTag tone={probePresentation.tone}>{probePresentation.reachableText}</SemanticTag>
                    </dd>
                  </div>
                  <div>
                    <dt>命中 Key 数</dt>
                    <dd><PanelToneText title="命中 Key 数" value={String(probePresentation.matchedKeys)} /></dd>
                  </div>
                  {/* Key 类型（string/hash/zset…）是机器枚举值，包 <code> 走等宽——原
                      className="infra-mono" 全仓 CSS 无定义（死类），实际渲染正文字体；
                      detail-grid 内 code 已有 --qh-mono 规则（detail-drawer.css）。 */}
                  {probeResult?.type ? <div><dt>Key 类型</dt><dd><code>{probeResult.type}</code></dd></div> : null}
                  {probeResult?.ttlSeconds != null ? (
                    <div><dt>TTL</dt><dd>{Number(probeResult.ttlSeconds) < 0 ? '永久' : `剩余 ${Number(probeResult.ttlSeconds).toLocaleString()} 秒`}</dd></div>
                  ) : null}
                  {/* 2026-11-29：string 键展示取值（测试域）。值已在服务端截断/打码，
                      这里只如实标注是否截断，不再做二次加工。 */}
                  {probeResult?.value !== undefined && probeResult?.value !== null ? (
                    <div>
                      <dt>{probeResult?.valueTruncated ? 'Key 值（已截断）' : 'Key 值'}</dt>
                      <dd>
                        <pre className="infra-redis-value" aria-label="Key 值">{String(probeResult.value)}</pre>
                      </dd>
                    </div>
                  ) : (probeResult?.type && String(probeResult.type).toLowerCase() !== 'string') ? (
                    <div>
                      <dt>Key 值</dt>
                      <dd>非 string 类型（{String(probeResult.type)}）：本轮仅提供 string 键的 key-value 查询</dd>
                    </div>
                  ) : null}
                  <div>
                    <dt>耗时（端到端）</dt>
                    <dd><PanelToneText title="耗时" value={probeElapsedMs !== null ? formatDuration(probeElapsedMs) : '—'} /></dd>
                  </div>
                </dl>
              </div>
            ) : null}
          </Space>
        </Drawer>
    </>
  );
}

/* R117 尾批：数值行对齐资源中心 panelCellTone 能力——判据/样式映射走
   resource-locator 的纯函数（ResourceDetailPanels 同款渲染），本组件不另造口径：
   数字量值（命中数/耗时）等宽数字+主色，占位符（—）退三级灰。 */
function PanelToneText({ title, value }: { title: string; value: string }) {
  const tone = panelCellTone(title, value);
  const toneStyle = panelCellStyle(tone);
  return (
    <Typography.Text
      strong={toneStyle.strong}
      type={toneStyle.secondary ? 'secondary' : undefined}
      style={{
        ...(toneStyle.fontVariantNumeric ? { fontVariantNumeric: 'tabular-nums' as const } : null),
        ...(toneStyle.color ? { color: toneStyle.color } : null),
      }}
    >
      {value}
    </Typography.Text>
  );
}
