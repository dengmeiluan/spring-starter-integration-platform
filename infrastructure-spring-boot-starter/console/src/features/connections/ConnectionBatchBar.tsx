import type { ReactNode } from 'react';
import { useState } from 'react';
import { Button, Checkbox, Dropdown, Radio, Segmented, Select, Space, Tooltip, Typography } from 'antd';
import { ClearOutlined, CopyOutlined, DownOutlined, DownloadOutlined, SafetyCertificateOutlined, UpOutlined } from '@ant-design/icons';
import PermissionButton from '../../components/PermissionButton';
import type { InfrastructureConnectionVO, InfrastructureExportDeduplicationMode, InfrastructureProviderSelectionMode } from '../../api/infrastructure';
import type { ConnectionSelection } from './connectionSelection';
// 这两个类型不在 connectionPagePresentation：TemplateFamily 在 connectionTemplateView，
// VerificationTarget 在 connectionWorkbenchGuidance。原先的导入在运行时其实是 undefined。
import type { ConnectionTemplateFamily } from './connectionTemplateView';
import type { ConnectionVerificationTarget } from './connectionWorkbenchGuidance';
import DistributionBar from '../../components/DistributionBar';
import SemanticTag from '../../components/SemanticTag';

/**
 * 批量操作条：选中连接后的「本地调试方案」（坐标台 2026-11-13 自 4k 行页面下沉）。
 *
 * 这一条带回答的问题是：**我勾了 N 条，接下来把它们变成什么东西**。
 * 所以它按「范围 → 数据 → 策略 → 格式 → 动作」排成一条可读的流水线，而不是一堆按钮。
 *
 * 三条不变量：
 * 1. **范围与数据面分离**：范围（当前页/全部筛选）在左侧，去重与 Provider 策略在中间，
 *    格式与凭据在右侧——改任何一项都必须先让预检失效（`onInvalidate`），
 *    否则「格式改了但预检还是旧的」会让用户导出一份自己没选的东西；
 * 2. **生产红线只在动作上兜底**：`禁止写入` 的连接永不进可验证集，凭据勾选在生产快照
 *    过期时禁用；文案说明「生产仅允许后端确认的只读账号」；
 * 3. **禁用必有理由**：每个禁用按钮外面套 `connection-quick-action-guard` span 挂 Tooltip，
 *    不让用户面对一个灰按钮猜原因。
 */
export interface ConnectionBatchBarProps {
  selection: ConnectionSelection;
  selectionCount: number;
  selectionMode: 'PAGE' | 'FILTER_ALL';
  records: InfrastructureConnectionVO[];
  total: number;
  snapshotVersion: string;
  snapshotExpired: boolean;
  preflightLoading: boolean;
  exporting: boolean;
  includeCredentials: boolean;
  deduplicationMode: InfrastructureExportDeduplicationMode;
  preferredProvider: string | undefined;
  providerSelectionMode: InfrastructureProviderSelectionMode;
  exportFamily: ConnectionTemplateFamily;
  templateFamilyLabels: Record<ConnectionTemplateFamily, string>;
  providerOptions: { label: string; value: string }[];
  providerLabel: (provider: string) => string;
  providerStrategyDescription: (
    mode: InfrastructureProviderSelectionMode,
    preferredLabel?: string,
  ) => string;
  selectedEnvironmentSegments: Parameters<typeof DistributionBar>[0]['items'];
  selectedProductSegments: Parameters<typeof DistributionBar>[0]['items'];
  selectedVerificationTarget: ConnectionVerificationTarget | null;
  selectedLoadedRecords: InfrastructureConnectionVO[];
  verifyBlockedReason: string | undefined;
  exportBlockedReason: string | undefined;
  jobStarting: string | null;
  onSelectionModeChange: (mode: 'PAGE' | 'FILTER_ALL') => void;
  onIncludeCredentialsChange: (value: boolean) => void;
  onDeduplicationModeChange: (value: InfrastructureExportDeduplicationMode) => void;
  onPreferredProviderChange: (value: string | undefined) => void;
  onProviderSelectionModeChange: (value: InfrastructureProviderSelectionMode) => void;
  onExportFamilyChange: (value: ConnectionTemplateFamily) => void;
  onOpenFieldCopy: (records: InfrastructureConnectionVO[]) => void;
  onCopyCoordinates: (records: InfrastructureConnectionVO[]) => void;
  onVerifySelected: () => void;
  onPreflight: () => void;
  onClear: () => void;
  /** 任何导出参数变化都要让上一轮预检失效。 */
  onInvalidate: () => void;
}

export function ConnectionBatchBar(props: ConnectionBatchBarProps): ReactNode {
  const {
    selection, selectionCount, selectionMode, records, total, snapshotVersion,
    snapshotExpired, preflightLoading, exporting, includeCredentials,
    deduplicationMode, preferredProvider, providerSelectionMode, exportFamily,
    selectedVerificationTarget, selectedLoadedRecords,
  } = props;

  const invalidate = (apply: () => void) => {
    apply();
    props.onInvalidate();
  };

  /* 2026-11-20 W3：批量栏可收起——勾选后这条带 min-height:132px 常驻不可收，
   * 短视口里挤掉表格行。对齐五页读数带收起范式（头部收起钮 + 一行摘要 + 展开钮；
   * aria-expanded + 方向图标）。**刻意不用 useChromeCollapse**：该 hook 必写
   * localStorage 偏好键，而批量栏收起没有预登记键、prefsKeys.ts 本批禁改——
   * 收起只入会话态即可（刷新回到展开）。收起只藏控件，**不动 selection**
   * （勾选状态在宿主页，收起/展开零丢失）。 */
  const [collapsed, setCollapsed] = useState(false);

  if (collapsed) {
    return (
      <div className="connection-batch-bar is-collapsed">
        <div className="connection-batch-collapsed">
          <SemanticTag tone="info">已选 {selectionCount.toLocaleString()} 项</SemanticTag>
          <Typography.Text type="secondary" ellipsis={{ tooltip: true }}>
            勾选保持不变；批量操作栏已收起
          </Typography.Text>
          <Button
            size="small"
            type="text"
            aria-expanded="false"
            title="展开批量操作栏"
            icon={<DownOutlined />}
            onClick={() => setCollapsed(false)}
          >
            展开
          </Button>
        </div>
      </div>
    );
  }

  return (
    <div className="connection-batch-bar">
      {/* 2.0.35：范围选择内聚到导出面板（此前散在列表控制行的 toggle 别扭且抢占视觉） */}
      <Segmented
        aria-label="导出范围"
        size="small"
        value={selectionMode}
        onChange={(value) => props.onSelectionModeChange(value as 'PAGE' | 'FILTER_ALL')}
        options={[
          { label: `当前页 ${records.length}`, value: 'PAGE', disabled: !records.length },
          { label: `全部筛选 ${total.toLocaleString()}`, value: 'FILTER_ALL', disabled: !snapshotVersion || !total },
        ]}
      />
      <div className="connection-batch-summary">
        <div className="connection-local-debug-heading">
          <div>
            <Typography.Text strong>本地调试方案</Typography.Text>
            <Typography.Text type="secondary" ellipsis={{ tooltip: true }}>
              先得到无重复连接，再按 Provider 和目标工具生成可重入的调试包
            </Typography.Text>
          </div>
          <Space size={[4, 4]} wrap>
            <SemanticTag tone="info">已选 {selectionCount}</SemanticTag>
            {selectedVerificationTarget?.count !== selectionCount ? (
              <SemanticTag tone={selectedVerificationTarget ? 'warning' : 'neutral'}>
                可验证 {selectedVerificationTarget?.count || 0}
              </SemanticTag>
            ) : null}
            {/* 214 批审计#13b：文本 Tag→堆叠条+Tooltip 图例 */}
            <DistributionBar dimension="环境" items={props.selectedEnvironmentSegments} />
            <DistributionBar dimension="产品" items={props.selectedProductSegments} />
            {/* 窄化必须落在 selection.mode 上：selectionMode 是另一个 prop（ConnectionsPage 从
              selection.mode 派生），TS 不能据此窄化联合类型；此前若两者不一致还会读 undefined.length。 */}
            {selection.mode === 'FILTER_ALL' && selection.excludedIds.length ? (
              <SemanticTag tone="warning">手工排除 {selection.excludedIds.length}</SemanticTag>
            ) : null}
            {/* W3：收起钮（五页读数带同范式）——收起后只剩一行「已选 N 项」摘要 */}
            <Button
              size="small"
              type="text"
              aria-expanded="true"
              title="收起批量操作栏，给表格让出高度（勾选保持不变）"
              icon={<UpOutlined />}
              onClick={() => setCollapsed(true)}
            />
          </Space>
        </div>
        <div className="connection-local-debug-grid">
          <section className="connection-local-debug-step">
            <Typography.Text type="secondary">1 · 数据范围</Typography.Text>
            <Select<InfrastructureExportDeduplicationMode>
              aria-label="去重方式"
              value={deduplicationMode}
              options={[
                { label: '唯一连接（推荐）', value: 'UNIQUE_CONNECTION' },
                { label: '按配置引用（可能重复）', value: 'SOURCE_REFERENCE' },
              ]}
              onChange={(value) => invalidate(() => props.onDeduplicationModeChange(value))}
            />
            <Typography.Text type="secondary">
              {deduplicationMode === 'UNIQUE_CONNECTION'
                ? '同一物理连接只导出一次，Nacos 来源引用保留在预检明细。'
                : '用于排障追溯；每个 Group / Data ID 都会单独输出。'}
            </Typography.Text>
          </section>

          <section className="connection-local-debug-step">
            <Typography.Text type="secondary">2 · Provider 策略</Typography.Text>
            <div className="connection-provider-controls">
              <Select
                aria-label="主 Provider"
                allowClear
                showSearch
                optionFilterProp="label"
                value={preferredProvider}
                options={props.providerOptions.map((opt) => ({ ...opt, title: opt.label }))}
                placeholder="主 Provider（可选）"
                onChange={(value) => invalidate(() => props.onPreferredProviderChange(value))}
                // R159-C3：弹层放宽到选项实际宽（ToolbarFilters 判例）——两列网格里
                // 的 Select 宽度有限，Provider 全名（如「Nacos 配置中心」）会被截断。
                popupMatchSelectWidth={false}
              />
              <Select<InfrastructureProviderSelectionMode>
                aria-label="Provider 策略"
                value={providerSelectionMode}
                disabled={!preferredProvider}
                options={[
                  { label: '优先目标，缺失时回退', value: 'PREFER_WITH_FALLBACK', title: '优先目标，缺失时回退' },
                  { label: '仅保留目标 Provider', value: 'ONLY_PREFERRED', title: '仅保留目标 Provider' },
                ]}
                onChange={(value) => invalidate(() => props.onProviderSelectionModeChange(value))}
                // R159-C3：同上——窄格里的固定短语选项同样可能被弹层裁断
                popupMatchSelectWidth={false}
              />
            </div>
            <Typography.Text type="secondary">
              {props.providerStrategyDescription(
                providerSelectionMode,
                preferredProvider ? props.providerLabel(preferredProvider) : undefined,
              )}
            </Typography.Text>
          </section>

          <section className="connection-local-debug-step">
            <Typography.Text type="secondary">3 · 导出格式（三大类）</Typography.Text>
            {/* 2.0.53：Segmented → 竖排 Radio——三选项 min-content ≈330px 在 1.35fr 列
                （实测 ~310px）里放不下，nowrap 的 Segmented 溢出列边界、被右侧动作列
                按钮压住只剩半截（DOM 实测「Nacos 安全坐标」label x1007-1119 与按钮
                y439-471 重叠）。竖排 Radio 天然换行且与步内控件形态协调。 */}
            <Radio.Group
              aria-label="导出格式家族"
              value={exportFamily}
              onChange={(event) => invalidate(
                () => props.onExportFamilyChange(event.target.value as ConnectionTemplateFamily),
              )}
            >
              {(Object.keys(props.templateFamilyLabels) as ConnectionTemplateFamily[])
                .map((family) => (
                  <Radio key={family} value={family}>{props.templateFamilyLabels[family]}</Radio>
                ))}
            </Radio.Group>
            <Typography.Text type="secondary">
              {exportFamily === 'PROPERTIES' && 'Spring Boot 2.3.12 / bootstrap.properties'}
              {exportFamily === 'MACHINE_JSON' && 'JSON / YAML / ENV 等机器可读模板（Node、Python 等）'}
              {exportFamily === 'NACOS_COORDINATES' && '不含任何秘密的 Nacos 坐标安全清单（JSON）'}
            </Typography.Text>
            <Tooltip title="测试环境按权限导出；生产仅允许后端确认的只读账号，写权限和未知权限永不导出">
              <Checkbox
                checked={includeCredentials}
                disabled={snapshotExpired || preflightLoading || exporting}
                onChange={(event) => invalidate(
                  () => props.onIncludeCredentialsChange(event.target.checked),
                )}
              >
                包含权限允许的短时凭据
              </Checkbox>
            </Tooltip>
          </section>
        </div>
      </div>
      <Space className="connection-local-debug-actions" size={8} wrap>
        <Dropdown
          trigger={['click']}
          menu={{
            items: [
              {
                key: 'copy-selected-fields',
                icon: <CopyOutlined />,
                label: '选择字段复制',
                onClick: () => props.onOpenFieldCopy(selectedLoadedRecords),
              },
              {
                key: 'copy-selected-coordinates',
                icon: <CopyOutlined />,
                label: '复制 Nacos 安全坐标',
                onClick: () => props.onCopyCoordinates(selectedLoadedRecords),
              },
            ],
          }}
        >
          <Button icon={<CopyOutlined />} disabled={!selectedLoadedRecords.length}>
            批量复制
          </Button>
        </Dropdown>
        <Tooltip title={props.verifyBlockedReason} trigger={['hover', 'focus']}>
          <span
            className="connection-quick-action-guard"
            tabIndex={props.verifyBlockedReason ? 0 : -1}
            aria-label={props.verifyBlockedReason
              ? `只读验证不可用：${props.verifyBlockedReason}`
              : undefined}
          >
            <PermissionButton
              permission="infra:connection:config"
              icon={<SafetyCertificateOutlined />}
              loading={props.jobStarting === 'VERIFY'}
              disabled={Boolean(props.verifyBlockedReason)}
              onClick={props.onVerifySelected}
            >
              只读验证
            </PermissionButton>
          </span>
        </Tooltip>
        <Tooltip title={props.exportBlockedReason} trigger={['hover', 'focus']}>
          <span
            className="connection-quick-action-guard"
            tabIndex={props.exportBlockedReason ? 0 : -1}
            aria-label={props.exportBlockedReason
              ? `预检并生成不可用：${props.exportBlockedReason}`
              : undefined}
          >
            <PermissionButton
              permission="infra:connection:config"
              type="primary"
              icon={<DownloadOutlined />}
              loading={preflightLoading}
              disabled={Boolean(props.exportBlockedReason)}
              onClick={props.onPreflight}
            >
              预检并生成
            </PermissionButton>
          </span>
        </Tooltip>
        <Button icon={<ClearOutlined />} onClick={props.onClear}>清空</Button>
      </Space>
    </div>
  );
}

