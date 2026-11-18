import type { ReactNode } from 'react';
import { DetailDrawer } from './DetailDrawer';
import { RedisProbeDrawer } from './RedisProbeDrawer';
import { FieldCopyDrawer } from './FieldCopyDrawer';
import { ExportDrawer } from './ExportDrawer';
import type {
  InfrastructureConnectionVO,
  InfrastructureExportPreflightVO,
  RedisKeyProbeResult,
} from '../../api/infrastructure';
import type { ConnectionCopyField } from './connectionTableActions';
import type { ConnectionTemplateFamily } from './connectionTemplateView';

/**
 * 连接页的**四个抽屉挂载点**（2026-11-13 自 4k 行页面下沉）。
 *
 * <h3>为什么单独成块</h3>
 * 四个抽屉共 72 个 props，此前平铺在页面 JSX 尾部——它们与页面的关系是「谁被打开、
 * 打开时用哪份数据」，而不是「什么时候打开」。把挂载收成一处之后，页面里只剩
 * **四行调用**，读起来是结构图：外壳 / 工具栏 / 表区 / 抽屉 / 命令面板。
 *
 * <h3>两条随挂载搬走的纪律</h3>
 * <ol>
 *   <li>**抽屉只在需要时挂载**：`open` 为假时抽屉内部不渲染内容（`destroyOnHidden`），
 *       但组件本身必须始终在树上——否则「打开」这一步会因为组件未挂载而丢掉入场动效与焦点。</li>
 *   <li>**同一份安全摘要只算一次**：`safeEndpointSummary` 与 `preflight` 被多个抽屉共用，
 *       由页面传入而不是各自计算——两份实现迟早漂移成两种口径（一份脱敏、一份漏脱敏）。</li>
 * </ol>
 */
export interface ConnectionDrawerHostProps {
  // ── 详情抽屉 ────────────────────────────────────────────────────────────
  detail: {
    refreshPermission: string;
    /** 是**取色函数**而不是颜色值：页面传的是 (value) => tone。 */
    accessColor: (value: string) => string;
    closeDetails: () => void;
    /** 同上：连接性取色函数。 */
    connectivityColor: (value: string) => string;
    copySafeCoordinates: (records: InfrastructureConnectionVO[]) => Promise<void>;
    copySafeDetailValue: (value: string, label: string) => Promise<void>;
    drawerDecision: unknown;
    drawerOpen: boolean;
    drawerPrimaryAction: ReactNode;
    drawerStatusText: string;
    /** 无阻塞原因时没有提示语（页面侧是三元表达式，可能为 undefined）。 */
    drawerStatusTooltip: string | undefined;
    /** 页面侧显式声明为 'success' | 'warning' | 'danger' | undefined——如实标注而不是硬凑默认值。 */
    drawerStatusTone: 'success' | 'warning' | 'danger' | undefined;
    drawerTabs: unknown;
    drawerVerificationTarget: unknown;
    drawerVerifyBlockedReason: string | null;
    /** 导出模板族：DetailDrawer 只用它做 Boolean(exportFamily) 判断，是**值**不是回调。 */
    exportFamily: ConnectionTemplateFamily;
    /** 单个连接导出：DetailDrawer 以 exportOne(selected) 调用，必须收记录。 */
    exportOne: (record: InfrastructureConnectionVO) => void;
    jobStarting: string | null;
    longJobActive: boolean;
    messageApi: unknown;
    openConnectionInResourceLocator: (record: InfrastructureConnectionVO) => void;
    /** Redis 探活：DetailDrawer 以 openRedisKeyProbe(selected) 调用。 */
    openRedisKeyProbe: (record: InfrastructureConnectionVO) => void;
    preflight: InfrastructureExportPreflightVO | null;
    safeEndpointSummary: (value: string | null) => string;
    selected: InfrastructureConnectionVO | null;
    selectionCount: number;
    snapshotExpired: boolean;
    socketConnected: boolean;
    startLongJob: unknown;
    verifyOne: (record: InfrastructureConnectionVO) => void;
  };

  // ── 探活抽屉 ────────────────────────────────────────────────────────────
  redisProbe: {
    closeRedisKeyProbe: () => void;
    probeElapsedMs: number | null;
    probeError: string | null;
    probeKey: string;
    probeLoading: boolean;
    probePresentation: unknown;
    probeResult: unknown;
    probeTarget: unknown;
    runRedisKeyProbe: () => void;
    safeEndpointSummary: (value: string | null) => string;
    setProbeElapsedMs: (value: number | null) => void;
    setProbeError: (value: string | null) => void;
    setProbeKey: (value: string) => void;
    setProbeResult: (value: RedisKeyProbeResult | null) => void;
  };

  // ── 字段复制抽屉 ────────────────────────────────────────────────────────
  fieldCopy: {
    copyFieldOptions: Array<{ value: string; label: string }>;
    copySafeFields: (targetRecords: InfrastructureConnectionVO[], fields?: ConnectionCopyField[]) => Promise<void>;
    // ConnectionCopyField 是 11 个字面量字段名的联合，不是任意字符串：
    // 声明成 string[] 会放过拼错的字段名（运行期取到 undefined 却不报错）。
    fieldCopyFields: ConnectionCopyField[];
    fieldCopyOpen: boolean;
    fieldCopyRecords: InfrastructureConnectionVO[];
    setFieldCopyFields: (fields: ConnectionCopyField[]) => void;
    setFieldCopyOpen: (open: boolean) => void;
    setFieldCopyRecords: (records: InfrastructureConnectionVO[]) => void;
    copyingFields: boolean;
  };

  // ── 导出抽屉 ────────────────────────────────────────────────────────────
  exportPanel: {
    preflightOpen: boolean;
    setPreflightOpen: (open: boolean) => void;
    preflight: InfrastructureExportPreflightVO | null;
    setPreflight: (preflight: InfrastructureExportPreflightVO | null) => void;
    preflightError: boolean;
    runPreflight: () => void;
    exporting: boolean;
    includeCredentials: boolean;
    /** 未指定时为空（页面 state 是可选值）。 */
    preferredProvider: string | undefined;
    providerSelectionMode: string;
    snapshotExpired: boolean;
    confirmAndExport: () => void;
    preflightSummary: unknown;
    preflightReasons: any[] | null;
    preflightProviderBreakdown: unknown;
    preflightProviderExclusionGuidance: string | null;
    selectedTemplateTargets: any[] | null;
    preflightCategories: string[];
    preflightCategoryLabels: Record<string, string>;
  };
}

export function ConnectionDrawerHost(props: ConnectionDrawerHostProps): ReactNode {
  const { detail, redisProbe, fieldCopy, exportPanel } = props;

  return (
    <>
      <DetailDrawer
        REFRESH_PERMISSION={detail.refreshPermission}
        accessColor={detail.accessColor}
        closeDetails={detail.closeDetails}
        connectivityColor={detail.connectivityColor}
        copySafeCoordinates={detail.copySafeCoordinates}
        copySafeDetailValue={detail.copySafeDetailValue}
        drawerDecision={detail.drawerDecision}
        drawerOpen={detail.drawerOpen}
        drawerPrimaryAction={detail.drawerPrimaryAction}
        drawerStatusText={detail.drawerStatusText}
        drawerStatusTooltip={detail.drawerStatusTooltip}
        drawerStatusTone={detail.drawerStatusTone}
        drawerTabs={detail.drawerTabs}
        drawerVerificationTarget={detail.drawerVerificationTarget}
        drawerVerifyBlockedReason={detail.drawerVerifyBlockedReason}
        exportFamily={detail.exportFamily}
        exportOne={detail.exportOne}
        jobStarting={detail.jobStarting}
        longJobActive={detail.longJobActive}
        messageApi={detail.messageApi}
        openConnectionInResourceLocator={detail.openConnectionInResourceLocator}
        openRedisKeyProbe={detail.openRedisKeyProbe}
        preflight={detail.preflight}
        safeEndpointSummary={detail.safeEndpointSummary}
        selected={detail.selected}
        selectionCount={detail.selectionCount}
        snapshotExpired={detail.snapshotExpired}
        socketConnected={detail.socketConnected}
        startLongJob={detail.startLongJob}
        verifyOne={detail.verifyOne}
      />

      <RedisProbeDrawer
        closeRedisKeyProbe={redisProbe.closeRedisKeyProbe}
        probeElapsedMs={redisProbe.probeElapsedMs}
        probeError={redisProbe.probeError}
        probeKey={redisProbe.probeKey}
        probeLoading={redisProbe.probeLoading}
        probePresentation={redisProbe.probePresentation}
        probeResult={redisProbe.probeResult}
        probeTarget={redisProbe.probeTarget}
        runRedisKeyProbe={redisProbe.runRedisKeyProbe}
        safeEndpointSummary={redisProbe.safeEndpointSummary}
        setProbeElapsedMs={redisProbe.setProbeElapsedMs}
        setProbeError={redisProbe.setProbeError}
        setProbeKey={redisProbe.setProbeKey}
        setProbeResult={redisProbe.setProbeResult}
      />

      <FieldCopyDrawer
        CONNECTION_COPY_FIELD_OPTIONS={fieldCopy.copyFieldOptions}
        copySafeFields={fieldCopy.copySafeFields}
        fieldCopyFields={fieldCopy.fieldCopyFields}
        fieldCopyOpen={fieldCopy.fieldCopyOpen}
        fieldCopyRecords={fieldCopy.fieldCopyRecords}
        setFieldCopyFields={fieldCopy.setFieldCopyFields}
        setFieldCopyOpen={fieldCopy.setFieldCopyOpen}
        setFieldCopyRecords={fieldCopy.setFieldCopyRecords}
        copyingFields={fieldCopy.copyingFields}
      />

      <ExportDrawer
        preflightOpen={exportPanel.preflightOpen}
        setPreflightOpen={exportPanel.setPreflightOpen}
        preflight={exportPanel.preflight}
        setPreflight={exportPanel.setPreflight}
        preflightError={exportPanel.preflightError}
        runPreflight={exportPanel.runPreflight}
        exporting={exportPanel.exporting}
        includeCredentials={exportPanel.includeCredentials}
        preferredProvider={exportPanel.preferredProvider}
        providerSelectionMode={exportPanel.providerSelectionMode}
        snapshotExpired={exportPanel.snapshotExpired}
        confirmAndExport={exportPanel.confirmAndExport}
        preflightSummary={exportPanel.preflightSummary}
        preflightReasons={exportPanel.preflightReasons}
        preflightProviderBreakdown={exportPanel.preflightProviderBreakdown}
        preflightProviderExclusionGuidance={exportPanel.preflightProviderExclusionGuidance}
        selectedTemplateTargets={exportPanel.selectedTemplateTargets}
        PREFLIGHT_CATEGORIES={exportPanel.preflightCategories}
        PREFLIGHT_CATEGORY_LABELS={exportPanel.preflightCategoryLabels}
      />
    </>
  );
}
