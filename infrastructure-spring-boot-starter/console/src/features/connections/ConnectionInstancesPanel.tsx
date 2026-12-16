import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Button, Select, Tooltip, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import { useNavigate } from 'react-router';
import { SearchInput } from '../../components/SearchInput';
import {
  fetchConnectionInstances,
  type InfrastructureConnectionInstanceListVO,
  type InfrastructureConnectionInstanceVO,
  type InfrastructureConnectionOptionsVO,
  type InfrastructureConnectionVO,
} from '../../api/infrastructure';
import { isRequestCancelled } from '../../api/apiError';
import { copyWithToast } from '../../utils/manualCopy';
import { buildConfigCenterUrl, postCrossModuleNavToHost } from '../../pages/crossModuleNav';
import { CONNECTION_TO_CONFIG_FROM } from './connectionColumnRenderers';
import SemanticTag, { EnvTag } from '../../components/SemanticTag';
import { productFamilyTone } from './connectionPagePresentation';
import { CopyButton } from '../../components/CopyButton';
import { EmptyState } from '../../components/EmptyState';
import { ResetFiltersButton } from '../../components/console/ResetFiltersButton';
import { ConsoleTable } from '../../components/table/ConsoleTable';

/**
 * 连接中心「实例视图」（2026-11-25）：按 (productType, instanceId) 去重后的实例列表，
 * 展开一行看到该实例下全部连接配置条目（dataId/命名空间/环境/端点），可进详情抽屉
 * 或跳配置中心。
 *
 * <p><b>为什么是页内视图而不是新页面</b>：连接中心的用户心智就是「找连接」。新开一个
 * 顶级页会让同一份数据出现两个入口、导航更重，而聚合本身仍受同一 view 权限约束。
 *
 * <p><b>未标注实例不合并</b>：来源没给 instanceId 的行各自成组并带「未标注实例」后缀
 * （后端分组器保证），本面板不做二次归并——把不能证明同源的行合并就是编造答案。</p>
 */
export interface ConnectionInstancesPanelProps {
  options: InfrastructureConnectionOptionsVO;
  onOpenConnection: (record: InfrastructureConnectionVO) => void;
}

const PAGE_SIZE_OPTIONS = ['20', '50', '100'];

export function ConnectionInstancesPanel({ options, onOpenConnection }: ConnectionInstancesPanelProps) {
  const navigate = useNavigate();
  const [keyword, setKeyword] = useState('');
  const [productTypes, setProductTypes] = useState<string[]>([]);
  const [environments, setEnvironments] = useState<string[]>([]);
  const [pageNum, setPageNum] = useState(1);
  const [pageSize, setPageSize] = useState(20);
  const [data, setData] = useState<InfrastructureConnectionInstanceListVO | null>(null);
  const [loading, setLoading] = useState(false);
  const [failed, setFailed] = useState<string | null>(null);
  const [expanded, setExpanded] = useState<Set<string>>(() => new Set());
  const abortRef = useRef<AbortController | null>(null);
  const [reloadToken, setReloadToken] = useState(0);

  useEffect(() => {
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    setLoading(true);
    setFailed(null);
    fetchConnectionInstances(
      {
        keyword: keyword.trim() || undefined,
        productTypes: productTypes.length ? productTypes : undefined,
        environments: environments.length ? environments : undefined,
        pageNum,
        pageSize,
      },
      controller.signal,
    )
      .then((result) => {
        if (!controller.signal.aborted) {
          setData(result);
        }
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setFailed(error instanceof Error && error.message ? error.message : '实例列表加载失败');
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setLoading(false);
        }
      });
    return () => controller.abort();
  }, [keyword, productTypes, environments, pageNum, pageSize, reloadToken]);

  const toggleGroup = useCallback((key: string) => {
    setExpanded((current) => {
      const next = new Set(current);
      if (next.has(key)) {
        next.delete(key);
      } else {
        next.add(key);
      }
      return next;
    });
  }, []);

  /**
   * 「实例链接发我」是用户最常问的一句——实例卡必须能一键复制坐标。
   * 走全站 manualCopy 兜底链（HTTP 非安全上下文嵌 iframe 下 navigator.clipboard
   * 不存在，裸 writeText 是静默无操作）。
   */
  const copyInstanceCoordinate = useCallback(async (instance: InfrastructureConnectionInstanceVO) => {
    const parts = [instance.instanceName, instance.instanceId, instance.endpointSummary]
      .map((v) => (v ?? '').trim())
      .filter(Boolean);
    const value = parts.join(' · ');
    // 2026-12-02 复制回执单源：空值守卫在 copyWithToast（提示「实例坐标暂无可复制的值」）。
    await copyWithToast(value, '实例坐标');
  }, []);

  const openConfigCenter = useCallback((record: InfrastructureConnectionVO) => {
    const url = buildConfigCenterUrl({
      namespaceId: record.namespaceId ?? record.namespace ?? null,
      group: record.group ?? null,
      keyword: record.dataId ?? record.displayName ?? null,
      from: CONNECTION_TO_CONFIG_FROM,
    });
    if (!postCrossModuleNavToHost(url)) {
      navigate(url);
    }
  }, [navigate]);

  const total = data?.total ?? 0;
  const totalConnections = data?.totalConnections ?? 0;
  const instances = data?.instances ?? [];

  const productOptions = useMemo(
    () => options.productTypes.map((value) => ({ value, label: value })),
    [options.productTypes],
  );
  const envOptions = useMemo(
    () => options.environments.map((value) => ({ value, label: value })),
    [options.environments],
  );

  return (
    <section className="connection-instances-panel" aria-label="连接实例视图">
      <header className="connection-instances-bar">
        <div className="connection-instances-summary" role="status" aria-live="polite">
          <Typography.Text strong>{total.toLocaleString()} 个实例</Typography.Text>
          <Typography.Text type="secondary">
            {totalConnections.toLocaleString()} 条连接配置
          </Typography.Text>
        </div>
        <div className="connection-instances-filters">
          <div className="connection-instances-search">
            <SearchInput
              size="small"
              value={keyword}
              placeholder="搜索实例 / 端点 / dataId / 命名空间"
              ariaLabel="搜索实例或连接配置"
              onDebouncedChange={(value) => {
                setKeyword(value);
                setPageNum(1);
              }}
            />
          </div>
          <Select
            mode="multiple"
            allowClear
            size="small"
            className="connection-instances-select"
            aria-label="按产品筛选实例"
            placeholder="产品"
            value={productTypes}
            options={productOptions}
            onChange={(value) => {
              setProductTypes(value);
              setPageNum(1);
            }}
            maxTagCount="responsive"
          />
          <Select
            mode="multiple"
            allowClear
            size="small"
            className="connection-instances-select"
            aria-label="按环境筛选实例"
            placeholder="环境"
            value={environments}
            options={envOptions}
            onChange={(value) => {
              setEnvironments(value);
              setPageNum(1);
            }}
            maxTagCount="responsive"
          />
          <Tooltip title="重新加载实例列表（只读）">
            <Button
              size="small"
              icon={<ReloadOutlined />}
              aria-label="重新加载实例列表"
              loading={loading}
              onClick={() => setReloadToken((token) => token + 1)}
            />
          </Tooltip>
        </div>
      </header>

      <ConsoleTable<InfrastructureConnectionInstanceVO>
        tableId="connections|instances"
        className="connection-instances-table"
        data={instances}
        loading={loading}
        loadError={failed ? {
          title: '实例列表加载失败',
          description: failed,
          onRetry: () => setReloadToken((token) => token + 1),
        } : null}
        emptyText={(
          <EmptyState description="没有匹配当前条件的实例。">
            <ResetFiltersButton
              variant="quiet"
              onClick={() => {
                setKeyword('');
                setProductTypes([]);
                setEnvironments([]);
                setPageNum(1);
              }}
            />
          </EmptyState>
        )}
        search="hotkey"
        findTextOf={(instance) => [
          instance.productType ?? '',
          instance.instanceName,
          instance.instanceId ?? '',
          instance.endpointSummary ?? '',
          instance.environments.join(' '),
          `${instance.connectionCount} 条配置`,
          instance.healthyCount > 0 ? `${instance.healthyCount} 健康` : '',
        ].join(' ')}
        rowKey={(instance) => instance.instanceKey}
        pagination={{
          manual: true,
          total,
          page: pageNum,
          pageSize,
          size: 'small',
          showSizeChanger: true,
          showQuickJumper: true,
          visibility: 'always',
          className: 'connection-instances-pager',
          summary: `共 ${total.toLocaleString()} 个实例 · 第 ${pageNum}/${Math.max(1, Math.ceil(total / pageSize))} 页 · 每页 ${pageSize} 个`,
          pageSizeOptions: PAGE_SIZE_OPTIONS,
          onChange: (page, size) => {
            setPageNum(size === pageSize ? page : 1);
            setPageSize(size);
          },
        }}
        storageKey="infra.connections.instancesColWidths.v1"
        tableLayout="fixed"
        fitToContainer
        scroll={{ x: 760 }}
        columns={[
          {
            key: 'product',
            widthKey: 'conn-instances|product',
            title: '产品',
            width: 112,
            sortKind: 'text',
            sortValue: (instance) => instance.productType ?? '',
            render: (_: unknown, instance) =>
              instance.productType
                ? <SemanticTag tone={productFamilyTone(instance.productType)}>{instance.productType}</SemanticTag>
                : <span className="connection-instances-empty-cell">—</span>,
          },
          {
            key: 'instance',
            widthKey: 'conn-instances|instance',
            title: '实例',
            width: 196,
            ellipsis: true,
            sortKind: 'text',
            sortValue: (instance) => instance.instanceName,
            render: (_: unknown, instance) => (
              <span className="connection-instance-name-cell">
                <span className="connection-instance-name" title={instance.instanceName}>{instance.instanceName}</span>
                {instance.unassigned ? <SemanticTag tone="neutral" className="connection-instance-flag">未标注实例</SemanticTag> : null}
              </span>
            ),
          },
          {
            key: 'endpoint',
            widthKey: 'conn-instances|endpoint',
            title: '端点',
            width: 'auto',
            ellipsis: true,
            render: (_: unknown, instance) =>
              instance.endpointSummary
                ? <span className="connection-instance-endpoint" title={instance.endpointSummary}>{instance.endpointSummary}</span>
                : <span className="connection-instances-empty-cell">—</span>,
          },
          {
            key: 'environment',
            widthKey: 'conn-instances|environment',
            title: '环境',
            width: 108,
            render: (_: unknown, instance) => (
              <span className="connection-instance-envs">
                {instance.environments.length
                  ? instance.environments.map((env) => <EnvTag key={env} environment={env} />)
                  : <span className="connection-instances-empty-cell">—</span>}
              </span>
            ),
          },
          {
            key: 'count',
            widthKey: 'conn-instances|count',
            title: '配置',
            width: 144,
            sortKind: 'number',
            sortValue: (instance) => instance.connectionCount,
            render: (_: unknown, instance) => (
              <span className="connection-instance-count">
                {instance.connectionCount} 条配置
                {instance.healthyCount > 0 ? ` · ${instance.healthyCount} 健康` : ''}
              </span>
            ),
          },
          {
            key: 'actions',
            widthKey: 'conn-instances|actions',
            title: '动作',
            width: 96,
            searchable: false,
            resizable: false,
            render: (_: unknown, instance) => (
              <CopyButton
                label="复制实例坐标（名称 · 实例 ID · 端点）"
                text="复制坐标"
                type="link"
                tooltip="复制实例坐标（名称 · 实例 ID · 端点）"
                onCopy={() => void copyInstanceCoordinate(instance)}
              />
            ),
          },
        ]}
        expandable={{
          expandedRowKeys: [...expanded],
          onExpand: (isOpen, instance) => {
            if (isOpen !== expanded.has(instance.instanceKey)) toggleGroup(instance.instanceKey);
          },
          expandedRowRender: (instance) => (
            <ul className="connection-instance-children">
              {instance.records.map((record) => (
                <li key={record.connectionId} className="connection-instance-child">
                  <div className="connection-instance-child-main">
                    <span className="connection-instance-child-name" title={record.displayName}>
                      {record.displayName || record.dataId || record.connectionId}
                    </span>
                    <span className="connection-instance-child-meta">
                      {[record.dataId, record.group, record.namespaceId || record.namespace]
                        .filter(Boolean)
                        .join(' · ')}
                    </span>
                    <span className="connection-instance-child-tags">
                      {record.environment ? <EnvTag environment={record.environment} /> : null}
                      {record.healthState && record.healthState !== 'HEALTHY' ? (
                        <SemanticTag tone="warning" className="connection-instance-flag">{record.healthState}</SemanticTag>
                      ) : null}
                    </span>
                  </div>
                  <div className="connection-instance-child-actions">
                    <Button size="small" onClick={() => onOpenConnection(record)}>
                      详情
                    </Button>
                    {record.dataId ? (
                      <Button size="small" type="link" onClick={() => openConfigCenter(record)}>
                        配置中心
                      </Button>
                    ) : null}
                  </div>
                </li>
              ))}
            </ul>
          ),
        }}
      />
    </section>
  );
}

export default ConnectionInstancesPanel;
