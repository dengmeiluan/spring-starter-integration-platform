import React from 'react';
import { Alert, Button, Skeleton, Typography } from 'antd';
import { fetchPublishAudit, type ConfigPublishAuditRecord } from '../../api/configCenter';
import { formatHistoryTimestamp, shortMd5 } from './history';

/*
 * 发布记录面板（2026-11-21 写侧闭环）：配置详情抽屉内嵌，读 starter 内置审计表
 * （GET /publish-audit）。展示「时间 / 操作人 / 结果 / 内容 md5」——数据面 /history
 * 的 srcUser 回填的是服务账号，这里的 operator 才是 console 操作人。
 *
 * <h3>能力透明（历史/监听者面板同判例）</h3>
 * 按钮常驻，available=false（宿主无 DataSource、只有 SPI 账）时内嵌诚实提示——
 * 不藏按钮、不把「不可用」画成「没有发布过」的空列表。
 *
 * <h3>凭据纪律</h3>
 * contentMd5 是内容摘要（32 hex 短码 8 位展示），绝不是原文——服务端审计表里
 * 就没有原文这一列，本面板也不可能显示它。
 */
export default function ConfigPublishAuditPanel({
  namespaceId,
  group,
  dataId,
}: {
  namespaceId: string;
  group: string;
  dataId: string;
}): React.JSX.Element {
  const [records, setRecords] = React.useState<ConfigPublishAuditRecord[]>([]);
  const [loading, setLoading] = React.useState(true);
  const [failed, setFailed] = React.useState(false);
  const [unavailable, setUnavailable] = React.useState(false);

  const load = React.useCallback(async () => {
    setLoading(true);
    setFailed(false);
    setUnavailable(false);
    try {
      const result = await fetchPublishAudit({ namespaceId, group, dataId, pageNum: 1, pageSize: 20 });
      if (!result.available) {
        setUnavailable(true);
        return;
      }
      setRecords(result.records);
    } catch {
      setFailed(true);
    } finally {
      setLoading(false);
    }
  }, [namespaceId, group, dataId]);

  React.useEffect(() => {
    void load();
  }, [load]);

  if (loading) {
    return <Skeleton active title={false} paragraph={{ rows: 6 }} />;
  }
  if (unavailable) {
    return (
      <Alert
        type="info"
        showIcon
        message="该宿主未配置内置发布审计表"
        description="发布审计双写中的内置表（infra_config_publish_audit）需要宿主提供 DataSource；当前宿主只有 SPI 审计账（宿主侧审计链可查），控制台面板不可用。"
      />
    );
  }
  if (failed) {
    return (
      <Alert
        type="error"
        showIcon
        message="发布记录未加载"
        description="请求失败或服务端超时——这不代表没有发布记录，请重试。"
        action={<Button size="small" onClick={() => void load()}>重试</Button>}
      />
    );
  }
  if (!records.length) {
    return (
      <Alert
        type="info"
        showIcon
        message="暂无发布记录"
        description="该坐标在本控制台还没有发布过（内置审计表只记本 starter 写路径的决策）。"
      />
    );
  }
  return (
    <div aria-label="发布记录列表" data-testid="cc-publish-audit-panel">
      {/* 波15 W-B5：头部口径句 '4px 6px' → '4px 8px'（DetailDrawer 同节协同值；左缘随行内距 8px 对齐） */}
      <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', padding: '4px 8px' }}>
        时间 / 操作人 / 结果 / 内容 md5（只含摘要，无原文）· 最近 {records.length} 条
      </Typography.Text>
      {records.map((record) => (
        <div
          key={`${record.atEpochMs}-${record.reasonCode ?? 'ok'}`}
          style={{
            display: 'flex',
            gap: 12,
            /* 波15 W-B5 标尺归一：'7px 6px' → '8px 8px'（DetailDrawer 工蚁同节协同值，4/8 纪律） */
            padding: '8px 8px',
            borderTop: '1px solid var(--qh-border-secondary)',
            alignItems: 'baseline',
            justifyContent: 'space-between',
          }}
        >
          {/* 波9 B4：时间戳是机器读数——与同行 contentMd5 同走 --qh-mono 等宽（竖读对齐） */}
          <Typography.Text style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}>
            {formatHistoryTimestamp(record.atEpochMs)}
          </Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12, flex: '1 1 auto', textAlign: 'center' }}>
            {record.operator ?? '—（未记录操作人）'}
          </Typography.Text>
          <Typography.Text
            style={{
              fontSize: 12,
              whiteSpace: 'nowrap',
              color: record.success ? 'var(--qh-primary)' : 'var(--qh-error)',
            }}
            title={record.success ? '发布成功' : `被拒：${record.reasonCode ?? '未知原因'}`}
          >
            {record.success ? '成功' : `被拒 ${record.reasonCode ?? ''}`}
          </Typography.Text>
          <Typography.Text
            type="secondary"
            title={record.contentMd5 ?? undefined}
            style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums' }}
          >
            {record.contentMd5 ? shortMd5(record.contentMd5) : '—'}
          </Typography.Text>
        </div>
      ))}
    </div>
  );
}
