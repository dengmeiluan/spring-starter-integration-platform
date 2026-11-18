import React from 'react';
import { Alert, Drawer, Select, Skeleton, Space, Tag, Typography } from 'antd';
import type { ConfigDiff } from '../../api/configCenter';

/**
 * 跨环境配置对比抽屉。
 *
 * <p><b>三种状态严格分开</b>（这一页最容易出的错就是让它们互相冒充）：
 * <ul>
 *   <li>{@code paired=false}：<b>没配上对</b>——必须明说，绝不能渲染成「无差异」；</li>
 *   <li>{@code paired=true && identical}：两边一致（这时候「无差异」才是真话）；</li>
 *   <li>{@code paired=true && !identical}：有差异，并排展示。</li>
 * </ul>
 *
 * <p>原文不打码是既定口径，所以这里也不做任何遮蔽；并排展示让人同时看到两侧上下文。
 * 窄屏降级为行内（右侧内容折到左侧下方），避免横向挤压到不可读。
 */
export default function ConfigDiffDrawer({
  open,
  onClose,
  diff,
  loading,
  failed,
  candidateDataIds,
  onPickRightDataId,
  onRetry,
}: {
  open: boolean;
  onClose: () => void;
  diff: ConfigDiff | null;
  loading: boolean;
  failed: boolean;
  candidateDataIds: string[];
  onPickRightDataId: (dataId: string) => void;
  onRetry: () => void;
}) {
  const summary = diff
    ? `+${diff.addedLines} −${diff.removedLines} ~${diff.changedLines}`
    : '';

  return (
    <Drawer
      open={open}
      onClose={onClose}
      width={1080}
      destroyOnHidden
      title={diff ? `${diff.leftDataId} ↔ ${diff.rightDataId ?? '未配对'}` : '配置对比'}
      extra={diff && diff.paired ? (
        <Space size={8}>
          <Tag>{diff.pairingRule === 'MANUAL' ? '手动配对'
            : diff.pairingRule === 'ENVIRONMENT_NORMALIZED' ? '按环境名归一化配对'
            : '同名配对'}</Tag>
          <Typography.Text type="secondary">{summary}</Typography.Text>
        </Space>
      ) : null}
    >
      {loading ? <Skeleton active title={false} paragraph={{ rows: 12 }} /> : null}

      {!loading && failed ? (
        <Alert
          type="error"
          showIcon
          message="对比未能完成"
          description="请求失败、数据面超时，或目标命名空间没有可配对的同名配置（后端把「未找到」当失败返回）。这不代表两份配置相同——若右侧未配对，请在下方显式选一个 Data ID 再重试。"
          action={<Typography.Link onClick={onRetry}>重试</Typography.Link>}
        />
      ) : null}

      {!loading && !failed && diff && !diff.paired ? (
        <Alert
          type="warning"
          showIcon
          message="未配对：没找到可对比的另一侧配置"
          description={(
            <Space direction="vertical" size={6} style={{ width: '100%' }}>
              <Typography.Text>
                已在 <Tag>{diff.rightNamespaceId}</Tag> 里按「同名」与「去掉环境前缀/后缀后同名」
                查找，都没有配上。<Typography.Text strong>这不代表两边没有差异——是还没比过。</Typography.Text>
              </Typography.Text>
              <Space size={8}>
                <Typography.Text type="secondary">手动指定右侧 Data ID：</Typography.Text>
                <Select
                  showSearch
                  placeholder="选择要对比的 Data ID"
                  style={{ minWidth: 320 }}
                  options={candidateDataIds.map((dataId) => ({ label: dataId, value: dataId }))}
                  onChange={onPickRightDataId}
                />
              </Space>
            </Space>
          )}
        />
      ) : null}

      {!loading && !failed && diff && diff.paired && diff.identical ? (
        <Alert
          type="success"
          showIcon
          message="两份配置内容一致"
          description="已逐行比对（换行符差异不算差异）。"
        />
      ) : null}

      {!loading && !failed && diff && diff.paired && diff.truncated ? (
        <Alert
          type="warning"
          showIcon
          style={{ marginTop: 8 }}
          message="任一侧原文被截断，下面的对比只覆盖已取到的部分"
        />
      ) : null}

      {!loading && !failed && diff && diff.paired && !diff.identical ? (
        <div className="config-center-diff">
          <div className="config-center-diff-head">
            <span>{diff.leftEnvironment || diff.leftNamespaceId} · {diff.leftGroup}</span>
            <span>{diff.rightEnvironment || diff.rightNamespaceId} · {diff.rightGroup}</span>
          </div>
          <div className="config-center-diff-body">
            {diff.lines.map((line, index) => (
              <div
                key={`${line.leftNumber}-${line.rightNumber}-${index}`}
                className={`config-center-diff-row is-${line.kind.toLowerCase()}`}
              >
                <span className="config-center-diff-num">{line.leftNumber || ''}</span>
                <span className="config-center-diff-cell">{line.left ?? ''}</span>
                <span className="config-center-diff-num">{line.rightNumber || ''}</span>
                <span className="config-center-diff-cell">{line.right ?? ''}</span>
              </div>
            ))}
          </div>
        </div>
      ) : null}
    </Drawer>
  );
}
