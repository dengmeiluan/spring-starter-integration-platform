import type { TableProps } from 'antd';
import { Button, Dropdown, Tag, Tooltip, Typography } from 'antd';
import { CopyOutlined, FileTextOutlined, InfoCircleOutlined, MoreOutlined, SearchOutlined } from '@ant-design/icons';
import type { InfrastructureConnectionVO } from '../../api/infrastructure';
import { HighlightText } from '../../components/HighlightText';
import PermissionButton from '../../components/PermissionButton';
import EnvTag from '../../components/EnvTag';
import HitSegments from '../../components/HitSegments';
import { MASKED_SECRET } from '../../pages/secretVisibility';
// 2026-11-22 from 返回条：CONNECTIONS_PATH 常量收口（ConnectionTableRegion 引
// crossModuleNav 的同款分层先例——crossModuleNav 只 import api 类型，无环）。
import { CONNECTIONS_PATH } from '../../pages/crossModuleNav';
// 经 vite alias，'react-router' 即 shell/reactRouterShim——这里直取 shim 实现
//（useNavigate 非 React hook、无内部状态），别名去 use* 前缀避开 hooks lint；
// 0 参调用工厂取导航闭包（闭包在调用时才触碰 window/history，模块加载无副作用）。
import { useNavigate as navigateConsoleRoute } from '../../shell/reactRouterShim';
import { connectionArchitectureLabel, connectionClientConfigBlockedReason, connectionCopyActionHint, connectionProviderLabel } from './connectionCapabilities';
import { connectionCredentialPresentation, connectionHealthRowPresentation, connectionNamespaceIdentity, connectionProductLabel, connectionProductionBadge, preferredConnectionCopyFormat } from './connectionsView';
import { copyLabel, credentialStatusTone, displayValue, productFamilyTone } from './connectionPagePresentation';
import SemanticTag from '../../components/SemanticTag';
import { consoleSortIcon, sortCycleLabel } from '../../components/console/tableKit';

const navigateInConsole = navigateConsoleRoute();

/*
 * 2026-11-22 from 返回条（连接→配置生产方）：跳服务配置页时携带的来源元信息。
 * path 走 crossModuleNav.CONNECTIONS_PATH 常量（站内路径单一真相源——字面量两处
 * 漂移的教训见该文件 R161/R188 收口注释；ConnectionTableRegion 引 crossModuleNav
 * 同款分层先例）。
 * 2026-11-22 波14 W-A5 导出：DetailDrawer footer 与 ⌘K 面板 CONFIG 分支（经
 * buildConfigCenterUrl）两个同页入口复用同一常量——「连接中心→配置」的 from
 * 只此一份，入口再多也不漂移。
 */
export const CONNECTION_TO_CONFIG_FROM = { path: CONNECTIONS_PATH, label: '连接中心' };

/*
 * 2026-11-22 跨页域布局残余清零：连接表机器值等宽档——endpoint 摘要 / namespace /
 * Data ID / 实例名这类「可逐字符核对的标识」（复制给同事/贴回终端）此前只靠灰阶
 * secondary，与散文列（健康描述）无字体区分。判据是 components/ResourceDetailPanels.tsx
 * 的 machineValueKeyOf（endpoint/uri/host/addr/节点/地址 形态键）在 connections 域的
 * 同构实现：**本地纯函数 + 注释回链，不跨 features import**（resource-locator 域不该
 * 被连接表反向耦合；原判据键名是 KV label，这里是列字段名，口径各自维护）。命中列的
 * 值文本走 connections.css 的 .connection-cell-machine（--infra-font-mono +
 * tabular-nums，.connection-name-primary 同款先例）；键名漂移时静默降级回正文字体
 * （可读性不受损，仅少一档等宽——原判例同款降级哲学）。title 全文（R159-C4）保持不动。
 */
const MACHINE_VALUE_KEY_PATTERN = /endpoint|uri|url|host|addr(ess)?|port|node|instance|namespace|dataid|regionid|(^|[a-z])id($|[^a-z])|版本|地址|节点|接入点/i;
function machineValueKeyOf(key: string): boolean {
  return MACHINE_VALUE_KEY_PATTERN.test(key || '');
}

/**
 * 2026-11-20 W3 连接→配置文件打通（零成本高频动线）：连接 VO 已带 namespaceId /
 * group / dataId（api/infrastructure.ts），一键带坐标跳服务配置页原文。
 *
 * URL 契约走接收端现成的 `cc-ns` / `cc-group` / `cc-kw`
 * （configCenterUrlState.readConfigCenterUrlState）；导航经 reactRouterShim 落成
 * 壳 hash（#/config-center）+ 真实 search——与页面 useNavigate 同一实现。
 *
 * VO 缺任一坐标字段时返回 null，调用方**不渲染入口**（诚实降级：坐标不全时给一个
 * 跳过去搜不出东西的按钮，不如不给）。行菜单与详情抽屉 footer 两入口共用。
 *
 * 2026-11-22 from 返回条（生产方补齐）：可选 `from` 参数以裸 `from`（JSON）追加——
 * 配置页消费端（parseConfigCenterFrom + 页头返回条）据此提供「← 返回来源页」。
 * **无默认值是有意的**：本函数被资源页（ResourceLocatorPage 刀4 经
 * locationConfigProfileUrl 委托）复用——连接侧行菜单跳转传连接中心 from，资源页
 * 委托不传（那里自己的 from 属资源页接线，本文件不代填，填了就是错误来源标注）。
 * 值校验/编码与 crossModuleNav.buildConfigCenterUrl 同一套（normalizeFromTarget 在
 * 构造端复用不可达——pages→features 反向 import 破坏分层，这里本地等价实现）。
 */
export function connectionConfigProfileUrl(
  record: Pick<InfrastructureConnectionVO, 'namespaceId' | 'group' | 'dataId'>,
  from?: { path: string; label: string },
): string | null {
  const { namespaceId, group, dataId } = record;
  if (!namespaceId || !group || !dataId) {
    return null;
  }
  const params = new URLSearchParams({
    'cc-ns': namespaceId,
    'cc-group': group,
    'cc-kw': dataId,
  });
  const safeFromPath = (from?.path ?? '').trim();
  const safeFromLabel = (from?.label ?? '').trim();
  // 与 normalizeFromTarget 同判据：站内绝对路径、非协议相对（//）、不含 #（双 hash 坏 URL）
  if (safeFromLabel && safeFromPath.startsWith('/') && !safeFromPath.startsWith('//')
    && !safeFromPath.includes('#')) {
    params.set('from', JSON.stringify({ path: safeFromPath, label: safeFromLabel }));
  }
  return `/config-center?${params.toString()}`;
}

/**
 * 连接表「每一格怎么画」——列渲染器集合（2026-11-13 自 4k 行页面下沉）。
 *
 * <h3>边界（这一层只做一件事）</h3>
 * 输入一行连接 + 一组注入的回调，输出一个单元格。它**不持有状态、不发请求、不做派生计算**：
 * 健康/凭据/身份的判定都在各自的 presentation helper 里，页面负责把结果传进来。
 *
 * <h3>三条随实现搬走的界面契约（丢一条就是回归）</h3>
 * <ol>
 *   <li>**健康即沉默**：HEALTHY 行渲染 `null`——主行零状态元素。谁在这里给健康行加
 *       Tag/文字，「HEALTHY 行零状态元素」的契约测试立刻红。</li>
 *   <li>**行内动作必须阻断冒泡**：行点击会开抽屉，复制钮/验证钮不 `stopPropagation`
 *       会「点一下就跳到抽屉」，用户实测过这个。</li>
 *   <li>**不可用要说明原因**：客户端配置复制不可用时，Tooltip 挂在 guard `<span>` 上
 *       （disabled 按钮不派发鼠标事件），且 hint 必须 `tabIndex={0}`——键盘用户也要能看到原因。</li>
 * </ol>
 */
export interface ConnectionColumnRendererInputs {
  /** 是否紧凑布局（窄视口精简列内容）。 */
  compactLayout: boolean;
  /** 当前是否处于结果内查找激活态（决定命中段高亮）。 */
  searchActive: boolean;
  /** 已生效的查找关键词（已防抖）。 */
  searchAppliedKw: string;
  /** 快照是否过期（过期时复制动作不可用）。 */
  snapshotExpired: boolean;
  /** 行身份解析（连接名列的主/副标识）。 */
  resolveRowIdentity: (record: InfrastructureConnectionVO) => { primary: string; secondary: string };
  /** 页面关键词（非查找态的高亮源）。 */
  keyword: string | null | undefined;
  copySafeDetailValue: (value: string, label: string) => Promise<void>;
  copySafeCoordinates: (records: InfrastructureConnectionVO[]) => Promise<void>;
  copySafeFields: (records: InfrastructureConnectionVO[]) => Promise<void>;
  copySecret: (record: InfrastructureConnectionVO, format: string) => Promise<void>;
  openDetails: (record: InfrastructureConnectionVO) => void;
  verifyOne: (record: InfrastructureConnectionVO) => void;
  openConnectionInResourceLocator: (record: InfrastructureConnectionVO) => void;
  /** 凭据动作在途键（决定行内 loading）。 */
  secretActionKeyRef: { current: string | null };
  /** 任务启动态（决定行内验证按钮 loading）。 */
  jobStarting: string | null;
}

/** 列渲染器集合：key 与列定义里的 `key` 一一对应。 */
export type ConnectionColumnRenderers =
  Record<string, NonNullable<TableProps<InfrastructureConnectionVO>['columns']>[number]>;

/** 构建列渲染器集合。纯函数：同一组输入 → 同一组渲染器。 */
export function buildConnectionColumnRenderers(
  inputs: ConnectionColumnRendererInputs,
): ConnectionColumnRenderers {
  const {
    compactLayout,
    searchActive,
    searchAppliedKw,
    snapshotExpired,
    resolveRowIdentity,
    keyword,
    copySafeDetailValue,
    copySafeCoordinates,
    copySafeFields,
    copySecret,
    openDetails,
    verifyOne,
    openConnectionInResourceLocator,
    secretActionKeyRef,
    jobStarting,
  } = inputs;

  return {
    provider: {
      title: '提供商',
      dataIndex: 'providerType',
      render: (value: string | null, record) => (
        <div className="connection-compact-cell connection-compact-cell-stacked">
          <Typography.Text title={connectionProviderLabel(value)} className="connection-cell-text">
            <HitSegments text={connectionProviderLabel(value)} kw={searchAppliedKw} active={searchActive} />
          </Typography.Text>
          <Typography.Text type="secondary" title={displayValue(record.regionId)} className="connection-cell-text">
            {displayValue(record.regionId)}
          </Typography.Text>
        </div>
      ),
    },
    product: {
      title: '产品',
      dataIndex: 'productType',
      // title 兜底：列宽收紧后长品名（Elasticsearch）Tag 截断时仍有原生提示
      // 2026-11-19 刀1：产品是「身份」不是「状态」——从 antd 默认底 Tag 换分类档
      // SemanticTag（productFamilyTone 纯函数同值恒同色，与详情抽屉/资源中心产品列
      // 同一 hash 口径：同产品跨页同色）。HitSegments 命中高亮链保持不动。
      render: (value: string) => (
        <SemanticTag tone={productFamilyTone(value)} title={connectionProductLabel(value)}>
          <HitSegments text={connectionProductLabel(value)} kw={searchAppliedKw} active={searchActive} />
        </SemanticTag>
      ),
    },
    name: {
      title: '连接名',
      dataIndex: 'displayName',
      sorter: true,
      sortIcon: consoleSortIcon,
      // 2026-11-27 三态循环（首点→反向→默认序）+ 同句法 tooltip，与配置/MCP 表头一致。
      sortDirections: ['ascend', 'descend', null],
      showSorterTooltip: { title: sortCycleLabel('连接名', 'text') },
      render: (_: string, record) => {
        const identity = resolveRowIdentity(record);
        // Plan2-B3 槽 1 = 连接名+环境。2.0.53：改上下堆叠（水平 flex 里 tag 组与名称
        // 互挤，「tdmy…」截断的根源）；「凭据来源」后缀移除——与凭据列（同列已承载
        // 来源与可用性说明）重复，一格一话。生产徽标紧随环境标签（「生产 禁止写入」
        // 连读红线不变）。
        const productionBadge = connectionProductionBadge(record);
        return (
          <div className="connection-compact-cell connection-compact-cell-stacked connection-name-cell">
            {/* 质感轮：身份先行——名称是行的主角，环境/权限徽标与区域降为第二行 */}
            <Typography.Text strong title={identity.primary} className="connection-cell-text connection-name-primary">
              {/* 二百四十四批：搜索态下命中段 <mark> 切分，非搜索态沿用页面关键词高亮 */}
              {searchActive
                ? <HitSegments text={identity.primary} kw={searchAppliedKw} active />
                : <HighlightText text={identity.primary} keyword={keyword} />}
            </Typography.Text>
            <div className="connection-name-meta">
              <div className="connection-name-tags">
                {/* 213 批审计#2：环境徽标统一 EnvTag（生产=琥珀、测试=蓝），与资源中心同口径 */}
                <EnvTag environment={record.environment} />
                {productionBadge ? (
                  <SemanticTag
                    tone={productionBadge.tone === 'error' ? 'error' : 'warning'}
                    title={productionBadge.tooltip}
                  >
                    {productionBadge.label}
                  </SemanticTag>
                ) : null}
                {record.stale ? (
                  <SemanticTag tone="warning" title="连接来自旧快照，重新解析后恢复实时状态">旧快照</SemanticTag>
                ) : null}
              </div>
              {compactLayout ? (
                <Typography.Text
                  type="secondary"
                  className="connection-name-region connection-cell-text"
                  title={`${connectionProviderLabel(record.providerType)} · ${connectionProductLabel(record.productType)}`}
                >
                  {connectionProviderLabel(record.providerType)} · {connectionProductLabel(record.productType)}
                </Typography.Text>
              ) : null}
              {identity.secondary ? (
                <Typography.Text type="secondary" title={identity.secondary} className="connection-cell-text connection-name-region">
                  {searchActive
                    ? <HitSegments text={identity.secondary} kw={searchAppliedKw} active />
                    : <HighlightText text={identity.secondary} keyword={keyword} />}
                </Typography.Text>
              ) : null}
            </div>
            <Button
              className="connection-name-hover-actions"
              size="small"
              type="text"
              aria-label="复制连接名"
              title="复制连接名"
              icon={<CopyOutlined />}
              onClick={(event) => {
                event.stopPropagation();
                void copySafeDetailValue(identity.primary, '连接名');
              }}
            />
          </div>
        );
      },
    },
    health: {
      title: '健康',
      dataIndex: 'healthState',
      // 审计#4：入口挂健康列——「按最近验证排」是健康排查最高频排序诉求，
      // 后端白名单早有 verifiedAt（服务端排序，与 name 列同机制）
      sorter: true,
      sortIcon: consoleSortIcon,
      sortDirections: ['descend', 'ascend', null],
      showSorterTooltip: { title: sortCycleLabel('健康', 'time') },
      render: (_: string | null, record) => {
        const row = connectionHealthRowPresentation(record);
        // 健康即沉默（机械守卫）：HEALTHY 行渲染 null——主行零状态元素。
        // 谁在这里给健康行加 Tag/文字，「HEALTHY 行零状态元素」的契约测试就会红。
        if (row.silent) return null;
        // 2.0.53 降噪：UNKNOWN（未验证/不适用）是主导状态，缩为一枚弱化徽标（人话进
        // tooltip），逐行验证入口降为 hover 显形——不与 DEGRADED/BLOCKED 抢注意力。
        if (row.quiet) {
          return (
            <div className="connection-health-cell is-quiet" data-tone="quiet">
              <Tag
                className="connection-health-quiet-tag"
                title={row.text || '尚未执行只读验证'}
              >
                {record.reasonCode === 'VERIFICATION_NOT_APPLICABLE' ? '免验证' : '尚未验证'}
              </Tag>
              {record.healthNextAction && record.healthNextActionLabel ? (
                <PermissionButton
                  className="connection-row-quiet-action"
                  permission="infra:connection:view"
                  // 行内也要 loading：verifyOne 有 longJobActive 防重入，但无视觉
                  // 反馈时用户会连点（与抽屉内同动作 loading 对齐）
                  loading={jobStarting === 'VERIFY'}
                  onClick={(event) => {
                    event.stopPropagation();
                    if (['RETRY_VERIFY', 'RUN_VERIFY', 'READONLY_PRECHECK'].includes(record.healthNextAction!)) {
                      verifyOne(record);
                    } else {
                      openDetails(record);
                    }
                  }}
                >
                  {record.healthNextActionLabel}
                </PermissionButton>
              ) : null}
            </div>
          );
        }
        return (
          <div className="connection-health-cell" data-tone={row.tone}>
            <Typography.Text type="secondary" title={row.text} className="connection-cell-text">
              <HitSegments text={row.text || ''} kw={searchAppliedKw} active={searchActive} />
            </Typography.Text>
            {row.action ? (
              <PermissionButton
                permission="infra:connection:view"
                onClick={(event) => {
                  // 行点击会开抽屉，行内动作钮必须阻断冒泡。
                  event.stopPropagation();
                  if (['RETRY_VERIFY', 'RUN_VERIFY', 'READONLY_PRECHECK'].includes(row.action!.code)) {
                    verifyOne(record);
                  } else {
                    // COMPLETE_CREDENTIAL / VIEW_SOURCE_CONFIG：抽屉里有对应的下一步引导
                    openDetails(record);
                  }
                }}
              >
                {row.action.label}
              </PermissionButton>
            ) : null}
          </div>
        );
      },
    },
    credential: {
      title: '凭据',
      render: (_, record) => {
        const presentation = connectionCredentialPresentation(record);
        // 2026-11-23 密度收口：说明句「默认脱敏，点击后短时显示并记录审计」过去每行
        // 都占第二行，把 52px 行撑到 74px。行为解释改走悬停 Tooltip（同一句话），
        // 行内只留状态标签——表格是扫描面，不是说明书。
        return (
          <Tooltip title={presentation.description}>
            <span className="connection-credential-tag">
              <SemanticTag tone={credentialStatusTone(presentation.status)}>
                <HitSegments text={presentation.label} kw={searchAppliedKw} active={searchActive} />
              </SemanticTag>
            </span>
          </Tooltip>
        );
      },
    },
    architecture: {
      title: '架构',
      dataIndex: 'architectureType',
      render: (value) => connectionArchitectureLabel(value),
    },
    instance: {
      title: '实例坐标',
      dataIndex: 'nacosServerAddress',
      render: (value: string | null, record) => {
        const addressSummary = safeEndpointSummary(value);
        const addressCopyable = Boolean(addressSummary)
          && addressSummary !== '-'
          && addressSummary !== MASKED_SECRET;
        return (
          <div className="connection-compact-cell connection-compact-cell-stacked">
            <Typography.Text
              title={displayValue(record.instanceName || record.instanceId)}
              className={machineValueKeyOf('instanceName') ? 'connection-cell-text connection-cell-machine' : 'connection-cell-text'}
            >
              <HighlightText
                text={displayValue(record.instanceName || record.instanceId)}
                keyword={keyword}
              />
            </Typography.Text>
            <div className="connection-address-line">
              <Typography.Text
                type="secondary"
                title={addressSummary}
                className={machineValueKeyOf('nacosServerAddress') ? 'connection-cell-text connection-cell-machine' : 'connection-cell-text'}
              >
                {addressSummary}
              </Typography.Text>
              {addressCopyable ? (
                <Tooltip title="复制 Nacos 地址">
                  <Button
                    aria-label={`复制 Nacos 地址 ${addressSummary}`}
                    className="connection-address-copy"
                    type="text"
                    icon={<CopyOutlined />}
                    onClick={(event) => {
                      // 行点击会打开抽屉，复制钮必须阻断冒泡。
                      event.stopPropagation();
                      void copySafeDetailValue(addressSummary, 'Nacos 地址');
                    }}
                  />
                </Tooltip>
              ) : null}
            </div>
          </div>
        );
      },
    },
    namespace: {
      title: 'Namespace',
      dataIndex: 'namespaceId',
      render: (_: string | null, record) => {
        const namespaceIdentity = connectionNamespaceIdentity(record);
        const nsCopyable = Boolean(namespaceIdentity.primary) && namespaceIdentity.primary !== '-';
        return (
          <div className="connection-compact-cell">
            <div className="connection-address-line">
              <Typography.Text
                title={namespaceIdentity.primary}
                className={machineValueKeyOf('namespaceId') ? 'connection-cell-text connection-cell-machine' : 'connection-cell-text'}
              >
                {namespaceIdentity.primary}
              </Typography.Text>
              {nsCopyable ? (
                <Tooltip title="复制 Namespace">
                  <Button
                    aria-label={`复制 Namespace ${namespaceIdentity.primary}`}
                    className="connection-address-copy"
                    type="text"
                    icon={<CopyOutlined />}
                    onClick={(event) => {
                      event.stopPropagation();
                      void copySafeDetailValue(namespaceIdentity.primary, 'Namespace');
                    }}
                  />
                </Tooltip>
              ) : null}
            </div>
            {namespaceIdentity.secondary ? (
              <Typography.Text
                type="secondary"
                title={namespaceIdentity.secondary}
                className={machineValueKeyOf('namespaceId') ? 'connection-cell-text connection-cell-machine' : 'connection-cell-text'}
              >
                {namespaceIdentity.secondary}
              </Typography.Text>
            ) : null}
          </div>
        );
      },
    },
    dataId: {
      title: 'Data ID',
      dataIndex: 'dataId',
      render: (value: string, record) => {
        const rendered = displayValue(value);
        const copyable = Boolean(rendered) && rendered !== '-';
        return (
          <div className="connection-compact-cell">
            <div className="connection-address-line">
              <Typography.Text
                title={rendered}
                className={machineValueKeyOf('dataId') ? 'connection-cell-text connection-cell-machine' : 'connection-cell-text'}
              >
                {rendered}
              </Typography.Text>
              {copyable ? (
                <Tooltip title="复制 Data ID">
                  <Button
                    aria-label={`复制 Data ID ${rendered}`}
                    className="connection-address-copy"
                    type="text"
                    icon={<CopyOutlined />}
                    onClick={(event) => {
                      event.stopPropagation();
                      void copySafeDetailValue(rendered, 'Data ID');
                    }}
                  />
                </Tooltip>
              ) : null}
            </div>
            <Typography.Text type="secondary" title={displayValue(record.configFormat)} className="connection-cell-text">
              {displayValue(record.configFormat)}
            </Typography.Text>
          </div>
        );
      },
    },
    actions: {
      title: '操作',
      render: (_, record) => {
        const preferredFormat = preferredConnectionCopyFormat(record);
        const copyBusy = Boolean(secretActionKeyRef.current);
        const copyDisabled = copyBusy || snapshotExpired;
        return (
          <div className="connection-quick-actions" onClick={(event) => event.stopPropagation()}>
            {preferredFormat ? (
              // The disabled button dispatches no mouse events, so the tooltip has to hang
              // on a wrapper span; otherwise a greyed copy icon explains nothing.
              <Tooltip
                title={connectionCopyActionHint({
                  formatLabel: copyLabel(preferredFormat),
                  snapshotExpired,
                  otherActionRunning: copyBusy,
                })}
                trigger={['hover', 'focus']}
              >
                <span
                  className="connection-quick-action-guard"
                  tabIndex={copyDisabled ? 0 : -1}
                  aria-label={copyDisabled
                    ? `复制客户端配置不可用：${connectionCopyActionHint({
                      formatLabel: copyLabel(preferredFormat),
                      snapshotExpired,
                      otherActionRunning: copyBusy,
                    })}`
                    : undefined}
                >
                  <PermissionButton
                    permission="infra:connection:config"
                    aria-label="复制首选客户端配置"
                    type="text"
                    icon={<CopyOutlined />}
                    loading={secretActionKeyRef.current === `copy:${record.connectionId}:${preferredFormat}`}
                    disabled={copyDisabled}
                    onClick={() => void copySecret(record, preferredFormat)}
                  />
                </span>
              </Tooltip>
            ) : (
              // Never let the primary action vanish without its reason: the record's own
              // reasonCode is the only thing that tells the user what to do next.
              // The hint is focusable, so it must also open on focus; hover alone would
              // hide the reason from keyboard users.
              <Tooltip title={connectionClientConfigBlockedReason(record)} trigger={['hover', 'focus']}>
                <span
                  className="connection-quick-action-hint"
                  tabIndex={0}
                  role="note"
                  aria-label={`客户端配置不可用：${connectionClientConfigBlockedReason(record)}`}
                >
                  <InfoCircleOutlined />
                </span>
              </Tooltip>
            )}
            <Dropdown
              trigger={['click']}
              menu={{
                items: [
                  {
                    key: 'copy-safe-fields',
                    icon: <CopyOutlined />,
                    label: '复制安全字段',
                    onClick: () => void copySafeFields([record]),
                  },
                  {
                    key: 'copy-nacos-coordinates',
                    icon: <CopyOutlined />,
                    label: '复制 Nacos 坐标',
                    disabled: !record.allowedActions.includes('COPY_NACOS_COORDINATES'),
                    onClick: () => void copySafeCoordinates([record]),
                  },
                  { type: 'divider' },
                  {
                    key: 'find-in-resource-locator',
                    icon: <SearchOutlined />,
                    label: '在资源中心查找',
                    onClick: () => openConnectionInResourceLocator(record),
                  },
                  // W3 连接→配置文件：坐标齐全才渲染菜单项（缺字段不降级成灰项）。
                  // 2026-11-22 from 返回条：跳转带 from=连接中心——配置页页头渲染
                  // 「← 返回 来源」条（parseConfigCenterFrom 消费端）。
                  ...(connectionConfigProfileUrl(record, CONNECTION_TO_CONFIG_FROM) ? [{
                    key: 'view-config-profile',
                    icon: <FileTextOutlined />,
                    label: '查看配置文件',
                    onClick: () => {
                      const target = connectionConfigProfileUrl(record, CONNECTION_TO_CONFIG_FROM);
                      if (target) {
                        navigateInConsole(target);
                      }
                    },
                  }] : []),
                ],
              }}
            >
              <Button
                aria-label="更多连接操作"
                type="text"
                icon={<MoreOutlined />}
              />
            </Dropdown>
          </div>
        );
      },
    },
  };
}

/**
 * `safeEndpointSummary` 内联到此模块：它只服务「实例坐标」这一格，
 * 留在页面里会让新模块倒挂依赖页面（页面 → 模块 → 页面）。
 */
function safeEndpointSummary(value: string | null): string {
  if (!value) {
    return '-';
  }
  const schemeEnd = value.indexOf('://');
  if (schemeEnd >= 0) {
    const authority = value.slice(schemeEnd + 3).split(/[/?#]/, 1)[0];
    if (authority.includes('@')) {
      return MASKED_SECRET;
    }
  }
  return value;
}
