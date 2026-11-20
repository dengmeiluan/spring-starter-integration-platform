import React from 'react';
import { Alert, Button, Skeleton, Typography } from 'antd';
import {
  fetchConfigListeners,
  isListenerNotAvailable,
  type ConfigListener,
} from '../../api/configCenter';
import { shortMd5 } from './history';
import SemanticTag from '../../components/SemanticTag';

/*
 * 抽屉内嵌的配置监听者面板（2026-11-20 C2，照 ConfigHistoryPanel 范式）。
 *
 * <h3>能力探测透明（与历史面板同一口径）</h3>
 * 「监听者」按钮**常驻**——数据面支不支持，点开才知道：409（或 200 体
 * available=false）时内嵌一条诚实提示「该数据面不支持监听者查询」，
 * **不藏按钮**（藏了会被误读成「功能丢了/权限没了」，两种误读都比
 * 「点开看到不支持」更贵）。
 *
 * <h3>排障语义（任务钉的口径）</h3>
 * 头部一句「md5 与服务端不一致 = 该实例未生效」——监听者列表的用途不是
 * 「看有哪些订阅」，而是回答「我改了配置，哪些实例还没收到」。
 *
 * <h3>字段降级纪律</h3>
 * 五字段全可空（null=数据面没回填，不是空串）：ip/appName 是行坐标，缺了
 * 用 — 占位（保持行结构可扫读）；agent/md5/status 缺了不渲染该段——
 * 长文本字段用 — 占位没有信息量，少一段比伪造一段诚实。
 *
 * <h3>零新 CSS</h3> 行用内联样式（复用 --qh-* 令牌，历史面板同款判例），
 * 列表滚动复用外层 <pre> 的 max-height；行是**纯信息展示**（没有点选动作），
 * 用 div 而不是 button（不可点的东西不做按钮）。
 */

export default function ConfigListenersPanel({
  namespaceId,
  group,
  dataId,
}: {
  namespaceId: string;
  group: string;
  dataId: string;
}): React.JSX.Element {
  const [listeners, setListeners] = React.useState<ConfigListener[]>([]);
  const [loading, setLoading] = React.useState(true);
  const [failed, setFailed] = React.useState(false);
  const [unavailable, setUnavailable] = React.useState(false);

  const load = React.useCallback(async () => {
    setLoading(true);
    setFailed(false);
    setUnavailable(false);
    try {
      const result = await fetchConfigListeners({ namespaceId, group, dataId });
      if (!result.available) {
        // 200 但服务端声明不支持：与 409 同一条降级路径（防御位，见 api 注释）
        setUnavailable(true);
        return;
      }
      setListeners(result.listeners);
    } catch (error) {
      if (isListenerNotAvailable(error)) {
        setUnavailable(true);
        return;
      }
      // 其它失败（超时/5xx）按 failed 态呈现 + 重试，与历史面板同范式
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
        message="该数据面不支持监听者查询"
        description="当前接入的配置数据面没有开放监听者接口（HTTP 409 · LISTENER_NOT_AVAILABLE），通常受数据面版本/端点形态限制。这不是网络故障，也不是权限不足——配置原文与历史不受影响。"
      />
    );
  }
  if (failed) {
    return (
      <Alert
        type="error"
        showIcon
        message="监听者列表未加载"
        description="请求失败或数据面超时——这不代表没有实例订阅该配置，请重试。"
        action={<Button size="small" onClick={() => void load()}>重试</Button>}
      />
    );
  }
  if (!listeners.length) {
    return (
      <Alert
        type="info"
        showIcon
        message="暂无监听者"
        description="该配置当前没有客户端订阅（数据面返回空列表）。"
      />
    );
  }
  return (
    <div aria-label="配置监听者列表">
      <Typography.Text
        type="secondary"
        style={{ display: 'block', padding: '4px 6px', fontSize: 12 }}
      >
        排障口径：实例 md5 与服务端不一致 = 该实例还没收到最新配置（未生效）——共 {listeners.length} 位订阅者。
      </Typography.Text>
      {listeners.map((listener, index) => (
        <div
          key={`${listener.ip ?? 'no-ip'}-${index}`}
          style={{
            display: 'flex',
            width: '100%',
            gap: 12,
            padding: '7px 6px',
            borderTop: '1px solid var(--qh-border-secondary)',
            alignItems: 'baseline',
            justifyContent: 'space-between',
          }}
        >
          {/* ip/appName 是行坐标：缺了用 — 占位（行结构保持可扫读），不隐藏整段 */}
          <Typography.Text
            style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}
            title={listener.ip ?? undefined}
          >
            {listener.ip ?? '—'}
          </Typography.Text>
          <Typography.Text style={{ flex: '1 1 auto', minWidth: 0, overflowWrap: 'break-word' }} title={listener.appName ?? undefined}>
            {listener.appName ?? '—'}
          </Typography.Text>
          {/*
            长文本字段（agent）截断显示 + title 全文；没回填就不渲染——
            「—」对长文本没有信息量，少一段比伪造一段诚实。
          */}
          {listener.agent ? (
            <Typography.Text
              type="secondary"
              style={{ maxWidth: 220, fontSize: 12, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}
              title={listener.agent}
            >
              {listener.agent}
            </Typography.Text>
          ) : null}
          {listener.status ? (
            <SemanticTag tone="neutral" title={`status ${listener.status}`}>{listener.status}</SemanticTag>
          ) : null}
          {listener.md5 ? (
            <Typography.Text
              type="secondary"
              style={{ fontFamily: 'var(--qh-mono)', fontVariantNumeric: 'tabular-nums', whiteSpace: 'nowrap' }}
              title={listener.md5}
            >
              {shortMd5(listener.md5)}
            </Typography.Text>
          ) : null}
        </div>
      ))}
    </div>
  );
}
