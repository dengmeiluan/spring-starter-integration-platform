import React from 'react';
import { Alert, Button, Skeleton, Typography } from 'antd';
import {
  fetchConfigReferencingResources,
  type ConfigReferencingResource,
} from '../../api/configCenter';
import SemanticTag from '../../components/SemanticTag';
// 资源域既有标签器（HEALTHY→健康 等，LOCATION_HEALTH_FILTER_OPTIONS 单源）——
// 跨 features import 纯视图助手（ResourceLocatorPage 引 connections 域同款先例）。
import { locationHealthLabel } from '../resource-locator/resourceLocatorView';
// 行跳转出口：资源中心名称检索 + from 返回条 + postMessage 双轨（crossModuleNav 收口）。
import { goResourceLocatorFromConfigCenter } from '../../pages/crossModuleNav';
import { useNavigate } from '../../shell/reactRouterShim';

/*
 * 抽屉内嵌的「引用资源」面板（2026-11-22 配置→资源反查，照 ConfigListenersPanel 范式）。
 *
 * <h3>三态诚实（任务钉的口径）</h3>
 * <ul>
 *   <li>accessible=false：无资源读权限（或宿主未装配资源目录）——「无资源读权限」，
 *       绝不渲染成空列表（「看不了」被读成「没有引用」是误判源）；</li>
 *   <li>errorCode 非空：服务端查询异常 fail-closed 降级——错误态 + 重试，空列表不是结论；</li>
 *   <li>accessible=true 且 resources 空：「无资源位置引用此配置」（真没有）。</li>
 * </ul>
 *
 * <h3>行可点</h3> 行主体（资源名）是 button：跳资源中心检索该资源名
 * （goResourceLocatorFromConfigCenter——q=资源名子串 + from=服务配置返回条 +
 * postMessage 双轨，与配置行右键「在资源中心检索此 Data ID」同一条出口）。
 * 资源中心没有 resourceKey 深链参数（parseLocatorQuery 只认 q/env/product/type/
 * source 筛选键），名称检索是既有 URL 构造的唯一语义——resourceKey/title 悬停可见。
 *
 * <h3>字段降级纪律</h3> logicalFamilyKey/locationHealth 可空（null=该行没有）：
 * familyKey 缺席不渲染该段（短 hash 对人无信息量）；健康缺席显示「未验证」中性签
 * （快照记录没有=没做过连接验证，这是事实不是未知错误）。
 *
 * <h3>懒加载</h3> 挂载才拉（打开抽屉/激活面板不预取）；truncated 如实标注
 * 「命中超上限被截断」（服务端默认 20 上限 50）。
 */

export default function ConfigReferencingResourcesPanel({
  namespaceId,
  group,
  dataId,
}: {
  namespaceId: string;
  group: string;
  dataId: string;
}): React.JSX.Element {
  const [resources, setResources] = React.useState<ConfigReferencingResource[]>([]);
  const [loading, setLoading] = React.useState(true);
  const [failed, setFailed] = React.useState(false);
  const [unauthorized, setUnauthorized] = React.useState(false);
  const [truncated, setTruncated] = React.useState(false);
  const navigateConsoleRoute = useNavigate();

  const load = React.useCallback(async () => {
    setLoading(true);
    setFailed(false);
    setUnauthorized(false);
    setTruncated(false);
    let result;
    try {
      result = await fetchConfigReferencingResources({ namespaceId, group, dataId });
    } catch {
      // 网络/5xx 失败按 failed 态呈现 + 重试（errorCode 降级在 200 体内，走下面分支）
      setFailed(true);
      return;
    } finally {
      setLoading(false);
    }
    if (!result.accessible) {
      setUnauthorized(true);
      return;
    }
    setResources(result.resources);
    setTruncated(result.truncated);
  }, [namespaceId, group, dataId]);

  React.useEffect(() => {
    setResources([]);
    void load();
  }, [load]);

  if (loading) {
    return <Skeleton active title={false} paragraph={{ rows: 6 }} />;
  }
  if (unauthorized) {
    return (
      <Alert
        type="info"
        showIcon
        message="无资源读权限"
        description="查看引用资源需要资源中心读权限（infra:resource-locator:view），当前账号未授予——这不是「没有引用」，配置原文与历史不受影响。"
      />
    );
  }
  if (failed) {
    return (
      <Alert
        type="error"
        showIcon
        message="引用资源未加载"
        description="请求失败或服务异常——这不代表没有资源引用此配置，请重试。"
        action={<Button size="small" onClick={() => void load()}>重试</Button>}
      />
    );
  }
  if (!resources.length) {
    return (
      <Alert
        type="info"
        showIcon
        message="无资源位置引用此配置"
        description="资源目录的活跃位置行中没有以该 Data ID 为坐标的记录（dataId 精确匹配）。非连接类配置命不中属预期。"
      />
    );
  }
  return (
    <div aria-label="引用资源列表">
      {/* 波15 W-B5：头部口径句 '4px 6px' → '4px 8px'（DetailDrawer 同节协同值；左缘随行内距 8px 对齐） */}
      <Typography.Text
        type="secondary"
        style={{ display: 'block', padding: '4px 8px', fontSize: 12 }}
      >
        以该 Data ID 为坐标的活跃资源位置（资源目录事实表，dataId 精确匹配）——共 {resources.length} 条
        {truncated ? '，命中超上限被截断（默认 20 上限 50，收窄 group/namespace 可精确定位）' : ''}。
        行可点，跳资源中心检索该资源名。
      </Typography.Text>
      {resources.map((row) => (
        <div
          key={row.resourceKey}
          style={{
            display: 'flex',
            width: '100%',
            gap: 12,
            /* 波15 W-B5 标尺归一：'7px 6px' → '8px 8px'（DetailDrawer 工蚁同节协同值，4/8 纪律） */
            padding: '8px 8px',
            borderTop: '1px solid var(--qh-border-secondary)',
            alignItems: 'baseline',
            justifyContent: 'space-between',
          }}
        >
          {/* 行主体可点：跳资源中心检索该资源名（from=服务配置返回条） */}
          <button
            type="button"
            onClick={() => goResourceLocatorFromConfigCenter(row.resourceName, navigateConsoleRoute)}
            title={`在资源中心检索 ${row.resourceName}（resourceKey ${row.resourceKey}）`}
            style={{
              border: 0,
              background: 'transparent',
              padding: 0,
              cursor: 'pointer',
              textAlign: 'left',
              flex: '1 1 auto',
              minWidth: 0,
              overflowWrap: 'break-word',
              color: 'inherit',
              font: 'inherit',
              textDecoration: 'underline',
              textDecorationColor: 'var(--qh-border-secondary)',
              textUnderlineOffset: 2,
            }}
          >
            {row.resourceName}
          </button>
          <SemanticTag tone="neutral" title={`resourceType ${row.resourceType}`}>{row.resourceType}</SemanticTag>
          <SemanticTag tone="neutral" title={`productType ${row.productType}`}>{row.productType}</SemanticTag>
          {row.environment ? <SemanticTag tone="info" title={`environment ${row.environment}`}>{row.environment}</SemanticTag> : null}
          {row.logicalFamilyKey ? (
            <Typography.Text
              type="secondary"
              style={{ fontFamily: 'var(--qh-mono)', fontSize: 12, whiteSpace: 'nowrap' }}
              title={`logicalFamilyKey ${row.logicalFamilyKey}（分片/重组族键）`}
            >
              #{row.logicalFamilyKey.slice(0, 8)}
            </Typography.Text>
          ) : null}
          {row.locationHealth ? (
            <SemanticTag
              tone={row.locationHealth === 'BLOCKED' ? 'error'
                : row.locationHealth === 'DEGRADED' ? 'warning'
                  : row.locationHealth === 'HEALTHY' ? 'info' : 'neutral'}
              title={`locationHealth ${row.locationHealth}（该位置连接配置的快照健康结论）`}
            >
              {locationHealthLabel(row.locationHealth)}
            </SemanticTag>
          ) : (
            <SemanticTag tone="neutral" title="该位置 dataId 上没有 PUBLISHED 快照记录（未做过连接验证）">未验证</SemanticTag>
          )}
        </div>
      ))}
    </div>
  );
}
