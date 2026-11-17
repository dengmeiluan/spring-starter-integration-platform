import React, { useState } from 'react';
import { Alert, Button, Drawer, Skeleton, Space, Tag, Typography, message } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import type { ConfigContent } from '../../api/configCenter';
import { copiedToastText, copyWithManualFallback } from '../../utils/manualCopy';
import SemanticTag from '../../components/SemanticTag';

/**
 * 配置原文抽屉。
 *
 * 三个决定，都是有意为之：
 * 1. **不做语法高亮**——排障看的是字符级内容（缩进、换行、空白），高亮会让人误读；
 *    只做等宽字体与软换行开关。
 * 2. **截断必须明示**：`truncated` 为真时顶部红字说明，否则读者会以为看到的是全文。
 * 3. **public 徽标常驻**：让人一眼看清自己在看什么范围的内容。
 * 4. **脱敏必须明示**：生产命名空间下账号/密钥类键的值由服务端打码（`masked`）。
 *    这是与连接中心一致的凭据纪律——配置原文不能成为「凭据不外泄」的旁路。
 */
export default function ConfigContentDrawer({
  open,
  onClose,
  content,
  loading,
  failed,
  wrapLines,
  onToggleWrap,
  onRetry,
}: {
  open: boolean;
  onClose: () => void;
  content: ConfigContent | null;
  loading: boolean;
  failed: boolean;
  wrapLines: boolean;
  onToggleWrap: () => void;
  onRetry: () => void;
}) {
  const [copying, setCopying] = useState(false);
  return (
    <Drawer
      open={open}
      onClose={onClose}
      width={860}
      title={content ? content.dataId : '配置原文'}
      destroyOnHidden
      extra={(
        <Space size={8}>
          <Button size="small" onClick={onToggleWrap}>
            {wrapLines ? '关闭软换行' : '开启软换行'}
          </Button>
          <Button
            size="small"
            loading={copying}
            onClick={async () => {
              if (!content) {
                return;
              }
              // 产线是 HTTP 嵌 iframe，navigator.clipboard 可能不存在——走仓内既有兜底通道，
              // 而不是裸 `?.`（那样是静默无操作，用户以为复制成功了）
              setCopying(true);
              try {
                const outcome = await copyWithManualFallback(content.content, content.dataId);
                message.success(copiedToastText(content.dataId, content.content, outcome));
              } catch {
                message.error('复制失败，请重试');
              } finally {
                setCopying(false);
              }
            }}
            disabled={!content}
          >
            复制全文
          </Button>
        </Space>
      )}
    >
      {loading ? <Skeleton active title={false} paragraph={{ rows: 12 }} /> : null}
      {!loading && failed ? (
        <Alert
          type="error"
          showIcon
          message="配置原文未加载"
          description="请求失败或数据面超时——这不代表该配置不存在，请重试。"
          action={<Button size="small" icon={<ReloadOutlined />} onClick={onRetry}>重试</Button>}
        />
      ) : null}
      {!loading && !failed && content ? (
        <>
          <div className="config-center-drawer-meta">
            <Space size={8} wrap>
              <Tag>{content.namespaceId}</Tag>
              <Tag>{content.group}</Tag>
              <Tag>{content.format}</Tag>
              {content.publicGroup ? <SemanticTag tone="neutral">public</SemanticTag> : <SemanticTag tone="info">非 public</SemanticTag>}
              <Typography.Text type="secondary">{content.sizeBytes} 字符</Typography.Text>
            </Space>
          </div>
          {content.masked ? (
            <Alert
              type="info"
              showIcon
              className="config-center-drawer-masked"
              message="生产凭据已脱敏"
              description="该命名空间属生产环境：账号/密钥类配置项的值已打码为 ******，键名与结构保持原样。这是与连接中心一致的凭据纪律，不是配置缺失或读取失败。"
            />
          ) : null}
          {content.truncated ? (
            <Alert
              type="warning"
              showIcon
              className="config-center-drawer-truncated"
              message="已截断"
              description="配置超过展示阈值，下面是前 512K 字符；完整内容请通过 MCP get-config 或数据面直接获取。"
            />
          ) : null}
          <pre className={`config-center-content${wrapLines ? ' is-wrapped' : ''}`}>
            {content.content}
          </pre>
        </>
      ) : null}
    </Drawer>
  );
}
