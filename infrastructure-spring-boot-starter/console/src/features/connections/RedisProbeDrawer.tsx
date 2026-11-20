import { Alert, Button, Drawer, Input, Space, Typography } from 'antd';
import { DrawerFooter } from '../../components/DrawerFooter';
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
  return (
    <>
        {/* 2.0.47 无弹窗收尾:最后两个弹窗转右侧抽屉(与预检/刷新同款,点遮罩即关) */}
        <Drawer
          width="min(520px, 100vw)"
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
          <Space orientation="vertical" size={12} style={{ width: '100%' }}>
            <Alert
              type="info"
              showIcon
              title="仅测试环境（dev/qa/uat）连接支持探活；仅执行 EXISTS/TYPE/TTL 只读检查，不枚举 Key、不读取值内容。"
            />
            {probeTarget ? (
              <Typography.Text type="secondary">
                目标连接：{probeTarget.displayName} · 端点 {safeEndpointSummary(probeTarget.endpointSummary)}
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
                  <div><dt>连通性</dt><dd>{probePresentation.reachableText}</dd></div>
                  <div><dt>命中 Key 数</dt><dd>{probePresentation.matchedKeys}</dd></div>
                  {/* Key 类型（string/hash/zset…）是机器枚举值，包 <code> 走等宽——原
                      className="infra-mono" 全仓 CSS 无定义（死类），实际渲染正文字体；
                      detail-grid 内 code 已有 --qh-mono 规则（detail-drawer.css）。 */}
                  {probeResult?.type ? <div><dt>Key 类型</dt><dd><code>{probeResult.type}</code></dd></div> : null}
                  {probeResult?.ttlSeconds != null ? (
                    <div><dt>TTL</dt><dd>{Number(probeResult.ttlSeconds) < 0 ? '永久' : `剩余 ${Number(probeResult.ttlSeconds).toLocaleString()} 秒`}</dd></div>
                  ) : null}
                  <div>
                    <dt>耗时</dt>
                    <dd>{probeElapsedMs !== null ? `${probeElapsedMs.toLocaleString()} ms（端到端）` : '—'}</dd>
                  </div>
                </dl>
              </div>
            ) : null}
          </Space>
        </Drawer>
    </>
  );
}
