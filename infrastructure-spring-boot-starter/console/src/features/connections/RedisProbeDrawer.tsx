import { Alert, Button, Input, Space, Typography } from 'antd';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { KeyValueList, type KeyValueItem } from '../../components/KeyValueList';
import SemanticTag from '../../components/SemanticTag';
import { panelCellStyle, panelCellTone } from '../resource-locator/panelCellTone';
import { formatDuration } from '../../utils/datetime.ts';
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

  const probeKvItems: KeyValueItem[] = probePresentation
    ? [
      {
        key: 'connectivity',
        label: '连通性',
        value: <SemanticTag tone={probePresentation.tone}>{probePresentation.reachableText}</SemanticTag>,
      },
      {
        key: 'matchedKeys',
        label: '命中 Key 数',
        value: <PanelToneText title="命中 Key 数" value={String(probePresentation.matchedKeys)} />,
      },
      {
        key: 'type',
        label: 'Key 类型',
        mono: true,
        value: probeResult?.type ? <code>{probeResult.type}</code> : null,
        hidden: !probeResult?.type,
      },
      {
        key: 'ttl',
        label: 'TTL',
        value: probeResult?.ttlSeconds != null
          ? (Number(probeResult.ttlSeconds) < 0 ? '永久' : `剩余 ${Number(probeResult.ttlSeconds).toLocaleString()} 秒`)
          : null,
        hidden: probeResult?.ttlSeconds == null,
      },
      ...(probeResult?.value !== undefined && probeResult?.value !== null
        ? [{
          key: 'value',
          label: probeResult?.valueTruncated ? 'Key 值（已截断）' : 'Key 值',
          span: 'full' as const,
          value: <pre className="infra-redis-value" aria-label="Key 值">{String(probeResult.value)}</pre>,
        }]
        : (probeResult?.type && String(probeResult.type).toLowerCase() !== 'string')
          ? [{
            key: 'value',
            label: 'Key 值',
            span: 'full' as const,
            value: `非 string 类型（${String(probeResult.type)}）：本轮仅提供 string 键的 key-value 查询`,
          }]
          : []),
      {
        key: 'elapsed',
        label: '耗时（端到端）',
        value: <PanelToneText title="耗时" value={probeElapsedMs !== null ? formatDuration(probeElapsedMs) : '—'} />,
      },
    ]
    : [];

  return (
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      storageKey="infra.connections.redisProbeDrawer.width.v1"
      defaultWidth="min(520px, 100vw)"
      title={probeTarget ? `Redis Key 探活：${probeTarget.displayName}` : 'Redis Key 探活'}
      open={Boolean(probeTarget)}
      destroyOnHidden
      onClose={closeRedisKeyProbe}
      footer={(
        <>
          <Button onClick={closeRedisKeyProbe}>关闭</Button>
          <Button
            type="primary"
            loading={probeLoading}
            disabled={!probeKey.trim() || probeLoading}
            onClick={() => void runRedisKeyProbe()}
          >
            开始探活
          </Button>
        </>
      )}
    >
      <Space orientation="vertical" size={12} style={{ width: '100%' }}>
        <Alert
          type="info"
          showIcon
          title="测试环境（dev/qa/uat）：EXISTS/TYPE/TTL + string 键取值（值经截断与凭据打码）；不枚举 Key。生产环境仍只做 EXISTS/TYPE/TTL，不返回值内容。"
        />
        {probeTarget ? (
          <Typography.Text type="secondary">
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
            <KeyValueList
              columns={2}
              density="compact"
              className="infrastructure-detail-grid"
              ariaLabel="Redis Key 探活结果"
              items={probeKvItems}
            />
          </div>
        ) : null}
      </Space>
    </ConsoleDrawer>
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
