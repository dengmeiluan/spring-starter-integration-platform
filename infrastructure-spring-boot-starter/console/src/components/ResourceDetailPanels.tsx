import { useCallback, useEffect, useRef, useState } from 'react';
import { consolePrefsStorage } from '../store/consolePrefs.ts';
import { Alert, Button, Input, Tooltip, Typography } from 'antd';
import { EditOutlined, QuestionCircleOutlined, ReloadOutlined } from '@ant-design/icons';
import { CopyButton } from './CopyButton';
import { FoldSection } from './FoldSection';
import { KeyValueList } from './KeyValueList';
import { ApiError } from '../api/request';
import { isRequestCancelled } from '../api/apiError';
import EmptyState from './EmptyState';
import { PanelSkeleton } from './console/PanelSkeleton';
import { type SortKind } from './console/tableSort';
import { SoftBreakText } from './SoftBreakText';
import { StatusDot } from './StatusDot';
import SemanticTag, { EnvTag } from './SemanticTag';
import {
  chunkHorizontalColumns,
  isCopyWorthyEntry,
  isMachineValueLabel,
  localizeKvEnumValue,
  localizeKvLabel,
  normalizeKvDisplayValue,
  partitionPanelKvEntries,
  semanticTagOfKvValue,
  shouldRenderSparkline,
} from '../features/resource-locator/kvPresentation';
import { panelCellStyle, panelCellTone } from '../features/resource-locator/panelCellTone';
import {
  getInfrastructureResourcePanels,
  saveInfrastructureResourceNote,
  InfrastructureResourcePanelEntryState,
  InfrastructureResourcePanelSectionVO,
  InfrastructureResourcePanelVO,
} from '../api/infrastructure';
import {
  recordLagSamples,
  sparklinePoints,
  sparklineTitle,
  SparklineHistory,
} from '../features/resource-locator/panelSparkline';
import {
  barValueOf,
  PANEL_COL_WIDTHS_STORAGE_KEY,
  panelWidthKey,
  storageSplitOf,
  StorageSplit,
} from '../features/resource-locator/panelTableView';
import { panelAgeText } from '../features/resource-locator/resourcePagePresentation';
import { EMPTY_VALUE } from '../utils/emptyValue.ts';
import { ConsoleTable, type ConsoleTableColumn } from './table/ConsoleTable';

/**
 * 2026-09-04 资源元信息面板通用渲染器：消费 ResourceDetailPanelProvider 的结构化
 * sections（kv-table / child-table / metrics 三型），按 provider 下发 TTL 自动刷新
 * +手动刷新。所有取数/格式化都在服务端完成，这里只渲染——口径单一炮位纪律。
 *
 * 加载纪律与定义区同款：失败停手（errorCode 守卫防重入风暴），重试由按钮驱动；
 * 竞态用 requestRef 作废旧响应（A 资源晚到响应污染 B 抽屉的既有教训）。
 */
/** 面板缓存键：资源 + 来源环境（换环境必须重载，不能复用上一环境的面板）。 */
function cacheKeyOf(resourceKey: string, environment?: string): string {
  return `${resourceKey}|${environment || ''}`;
}

interface ResourceDetailPanelsProps {
  resourceKey: string;
  /** 2026-11-27：抽屉级「来源环境」——与表结构共用同一维度；空=自动 fail-over。 */
  environment?: string;
  active: boolean;
  /** 2026-09-05 第二十六轮：值/单元格点击复制回调（页面注入 copySafeIdentifier，
   *  toast 与 message 上下文留在页面层，渲染器保持无副作用）。 */
  onCopy?: (value: string, label: string) => void;
  /** 2026-09-05 第二十七轮：面板内资源名跳转回调（按 PANEL_NAV_TARGETS 语义位触发）。 */
  onNavigate?: (resourceName: string, resourceType: string) => void;
  /** 2026-09-06 第三十七轮：整份面板 JSON 复制回调（便捷性——面板数据可带走，
   *  与 onCopy 同为注入式：格式化与 toast 留页面层）。未注入则不渲染按钮。 */
  onCopyJson?: (json: string, label: string) => void;
  /** 2026-11-22 V21：资源标注（负责人/备注）的当前值——页面从 detail VO 传入。
   *  undefined = 页面未提供（旧调用方），分节不渲染；对象内字段 null = 未标注（合法态）。 */
  resourceNote?: { ownerName: string | null; note: string | null };
  /** 2026-11-22 V21：是否有 config 写权（PUT note 后端双权）；无权只读、不显编辑钮。 */
  canEditNote?: boolean;
  /** 2026-11-22 V21：保存成功回调（页面刷新 detail——owner/note 随 detail 重新下发）。 */
  onNoteSaved?: () => void;
  /** 2026-12-08：下方云 OpenAPI 实时卡已成功加载数据时为 true，用于抑制冗余的本地直连失败告警条。 */
  cloudLiveReady?: boolean;
  /** 2026-12-08：下方云 OpenAPI 实时卡已加载出交互式消费组表时为 true，隐藏重复静态 groups 子表。 */
  cloudLiveHasGroups?: boolean;
}

const ENV_ENTRY_LABEL_PATTERN = /^(?:来源环境|当前环境|环境|environment)$/i;

function inferEnvironmentFromPanels(panels?: InfrastructureResourcePanelVO): string | undefined {
  if (!panels?.sections?.length) return undefined;
  for (const section of panels.sections) {
    if (section.type !== 'KV_TABLE' || !section.entries?.length) continue;
    for (const entry of section.entries) {
      if (ENV_ENTRY_LABEL_PATTERN.test((entry.label || '').trim())) {
        const cleaned = normalizeKvDisplayValue(entry.label, entry.value);
        if (cleaned !== EMPTY_VALUE) return cleaned;
      }
    }
  }
  return undefined;
}

const CLOUD_GROUPS_DEDUP_PANEL_KINDS = new Set([
  'ROCKETMQ_TOPIC',
  'ROCKETMQ_TOPIC_CLOUD',
  'KAFKA_TOPIC',
]);

const TICK_MS = 1_000;

/*
 * 2026-11-20 W3：分节折叠记忆（infra.locator.sectionsCollapsed.v1，Lead 预登记键）。
 * 键值=「资源类型(panelKind) : 节名(section.key)」，Set 序列化为 JSON 数组。
 * section.key 是 provider 契约里的稳定机器名（PANEL_NAV_TARGETS 同口径）——比展示
 * 用 title 稳（改文案不会把用户折叠态弄丢）。默认展开（未收录 = 展开）。
 */
const PANEL_SECTIONS_COLLAPSED_KEY = 'infra.locator.sectionsCollapsed.v1';

const panelSectionStorageKey = (panelKind: string, sectionKey: string) => `${panelKind}:${sectionKey}`;

/*
 * 2026-11-22 V21：「负责人 / 备注」分节的折叠记忆键。provider 分节的键是
 * `${panelKind}:${section.key}`（panelKind 由后端下发），本分节是 catalog 级用户
 * 标注、不在 provider 契约里——用独立固定前缀 RESOURCE_NOTE，不与任何 provider
 * kind 冲突（kind 枚举值由后端控制， RESOURCE_NOTE 不在其列）。
 */
const NOTE_SECTION_STORAGE_KEY = 'RESOURCE_NOTE:note';

/** owner/note 列宽（与后端 V21 列宽逐字一致，输入层先挡一轮）。 */
const NOTE_OWNER_MAX_LENGTH = 128;
const NOTE_TEXT_MAX_LENGTH = 1024;

function readCollapsedPanelSections(): Set<string> {
  try {
    const raw = consolePrefsStorage.getItem(PANEL_SECTIONS_COLLAPSED_KEY);
    if (!raw) {
      return new Set();
    }
    const parsed: unknown = JSON.parse(raw);
    return Array.isArray(parsed)
      ? new Set(parsed.filter((item): item is string => typeof item === 'string'))
      : new Set();
  } catch {
    /* 非浏览器环境/隐私模式/坏存量：按「全部展开」继续，不因此白屏 */
    return new Set();
  }
}

/**
 * 2026-09-05 第二十七轮：面板→资源的跳转联动映射（panelKind+sectionKey+列序→
 * 目标资源类型）。仅登记子表中「该列的值是目录内另一资源名」的语义位——
 * 新 provider 落地时在此登记（契约测试锁映射集合，防漂移）。
 */
const PANEL_NAV_TARGETS: Record<string, Record<string, {
  columnIndex: number;
  resourceType: string;
  label: string;
}>> = {
  KAFKA_TOPIC: {
    groups: { columnIndex: 0, resourceType: 'CONSUMER_GROUP', label: '消费组' },
  },
  KAFKA_CONSUMER_GROUP: {
    partitions: { columnIndex: 0, resourceType: 'TOPIC', label: 'Topic' },
  },
  // RocketMQ 自建来源消费组子表（云端变体 ROCKETMQ_TOPIC_CLOUD 的 groups 恒空行，不注册）
  ROCKETMQ_TOPIC: {
    groups: { columnIndex: 0, resourceType: 'CONSUMER_GROUP', label: '消费组' },
  },
  // RocketMQ 消费组面板（第二十九轮）：队列位点明细第 0 列=Topic 名（扫描器产出 TOPIC）
  ROCKETMQ_CONSUMER_GROUP: {
    queues: { columnIndex: 0, resourceType: 'TOPIC', label: 'Topic' },
  },
  ELASTICSEARCH_INDEX: {
    aliases: { columnIndex: 0, resourceType: 'ALIAS', label: '别名' },
  },
  // 2026-11-21 波8 R166 B4·ES ALIAS 面板：目标索引子表第 0 列=索引名（scanner 产出 INDEX）
  ELASTICSEARCH_ALIAS: {
    targets: { columnIndex: 0, resourceType: 'INDEX', label: '索引' },
  },
  // 2026-11-21 波8 R166 B4·ES 数据流面板：后备索引子表第 0 列=索引名（同为 INDEX 资源）
  ELASTICSEARCH_DATA_STREAM: {
    targets: { columnIndex: 0, resourceType: 'INDEX', label: '索引' },
  },
  // 2026-12-08：QUEUE / EXCHANGE 已纳入资源中心类型枚举与 URL 白名单，点亮 RabbitMQ 双向钻取。
  RABBITMQ_EXCHANGE: {
    bindings: { columnIndex: 0, resourceType: 'QUEUE', label: '队列' },
  },
  RABBITMQ_QUEUE: {
    bindings: { columnIndex: 0, resourceType: 'EXCHANGE', label: '交换机' },
  },
};

export function ResourceDetailPanels({ resourceKey, environment, active, onCopy, onNavigate, onCopyJson, resourceNote, canEditNote, onNoteSaved, cloudLiveReady, cloudLiveHasGroups }: ResourceDetailPanelsProps) {
  const [panels, setPanels] = useState<InfrastructureResourcePanelVO>();
  const [loading, setLoading] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [errorCode, setErrorCode] = useState<string>();
  const [errorMessage, setErrorMessage] = useState<string>();
  const [nowMs, setNowMs] = useState(() => Date.now());
  const requestRef = useRef(0);
  const loadedKeyRef = useRef<string | undefined>(undefined);
  // 第四十二轮：堆积趋势采样历史（resourceKey→label→值序列，内存 ref——
  // 会话内趋势语义，抽屉关闭/刷新页面即从零积累）。TTL 与手动刷新统一在此采样。
  const historyRef = useRef<SparklineHistory>(new Map());
  // W3：分节收起记忆（默认全展开；坏存量/无 localStorage 静默回展开）
  const [collapsedSections, setCollapsedSections] = useState<Set<string>>(readCollapsedPanelSections);
  const togglePanelSection = useCallback((storageKey: string) => {
    setCollapsedSections((current) => {
      const next = new Set(current);
      if (next.has(storageKey)) {
        next.delete(storageKey);
      } else {
        next.add(storageKey);
      }
      try {
        consolePrefsStorage.setItem(PANEL_SECTIONS_COLLAPSED_KEY, JSON.stringify([...next]));
      } catch {
        /* 写不进只影响「记忆」，本次切换不受影响 */
      }
      return next;
    });
  }, []);

  /** 2026-11-27：该端点真实读中间件——关抽屉/换资源/换环境即 abort，不让请求白跑。 */
  const abortRef = useRef<AbortController | null>(null);
  const load = useCallback((key: string, mode: 'initial' | 'refresh', env?: string) => {
    const requestId = ++requestRef.current;
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    if (mode === 'initial') {
      setLoading(true);
    } else {
      setRefreshing(true);
    }
    setErrorCode(undefined);
    setErrorMessage(undefined);
    getInfrastructureResourcePanels(key, env, { signal: controller.signal }).then((result) => {
      if (requestId !== requestRef.current) {
        return;
      }
      recordLagSamples(historyRef.current, key, result);
      setPanels(result);
      loadedKeyRef.current = cacheKeyOf(key, env);
    }).catch((error: unknown) => {
      if (requestId !== requestRef.current || isRequestCancelled(error)) {
        // 取消不是失败：不落失败态、不清已有面板（用户主动关/换的，别弹红）
        return;
      }
      setPanels(undefined);
      const diagMessage = error instanceof ApiError
        ? error.message?.trim()
        : (error instanceof Error ? error.message?.trim() : undefined);
      setErrorCode(error instanceof ApiError && error.domainCode
        ? error.domainCode : 'REQUEST_FAILED');
      setErrorMessage(diagMessage || undefined);
    }).finally(() => {
      if (requestId === requestRef.current) {
        setLoading(false);
        setRefreshing(false);
      }
    });
  }, []);

  // 组件卸载（关抽屉）时中止在飞请求。
  useEffect(() => () => {
    abortRef.current?.abort();
  }, []);

  // 换资源/换来源环境即作废旧请求并清态（防 A 资源面板写进 B 抽屉、也防跨环境串值）
  useEffect(() => {
    requestRef.current += 1;
    abortRef.current?.abort();
    setPanels(undefined);
    setErrorCode(undefined);
    setErrorMessage(undefined);
    setLoading(false);
    setRefreshing(false);
    loadedKeyRef.current = undefined;
  }, [resourceKey, environment]);

  // 懒加载：切入本 tab 且当前资源未加载过时拉取；失败停手（重试按钮驱动）
  useEffect(() => {
    if (!active || !resourceKey) {
      return;
    }
    if (loading || errorCode || loadedKeyRef.current === cacheKeyOf(resourceKey, environment)) {
      return;
    }
    load(resourceKey, 'initial', environment);
  }, [active, resourceKey, environment, loading, errorCode, load]);

  // TTL 自动刷新：仅在 tab 可见时驱动；静默刷新保留旧数据（is-refetching 语义）
  useEffect(() => {
    if (!active || errorCode) {
      return;
    }
    const timer = window.setInterval(() => {
      setNowMs(Date.now());
      const current = panels;
      if (!current || loading || refreshing
        || !current.ttlSeconds || current.ttlSeconds <= 0) {
        return;
      }
      if (Date.now() - current.generatedAtEpochMs >= current.ttlSeconds * 1_000) {
        load(resourceKey, 'refresh', environment);
      }
    }, TICK_MS);
    return () => window.clearInterval(timer);
  }, [active, panels, loading, refreshing, errorCode, resourceKey, environment, load]);

  if (!active) {
    return null;
  }
  const ageSeconds = panels
    ? Math.max(0, Math.round((nowMs - panels.generatedAtEpochMs) / 1_000)) : null;
  // 读 ref 不建依赖：重渲由 setPanels 驱动（采样先行写入，重渲时历史已含最新样本）
  const sparklineOf = (label: string): number[] => {
    const bucket = historyRef.current.get(resourceKey);
    return bucket?.get(label) || [];
  };
  const resolvedEnv = environment || inferEnvironmentFromPanels(panels);
  const visibleSections = panels && Array.isArray(panels.sections)
    ? panels.sections.filter((section) => !(
      cloudLiveReady
      && cloudLiveHasGroups
      && section.type === 'CHILD_TABLE'
      && section.key === 'groups'
      && CLOUD_GROUPS_DEDUP_PANEL_KINDS.has(panels.panelKind)
    ))
    : [];
  return (
    <div className="infra-detail-stack" data-testid="resource-detail-panels">
      <div className="infra-panel-toolbar">
        <span className="infra-panel-toolbar-meta">
          {resolvedEnv ? <EnvTag environment={resolvedEnv} /> : null}
          <Typography.Text type="secondary" className="infra-panel-freshness">
            {panels
              ? `${panelAgeText(ageSeconds) ?? ''} · 每 ${panels.ttlSeconds} 秒自动刷新`
              : '实时元信息'}
          </Typography.Text>
        </span>
        <span className="infra-panel-toolbar-actions">
          <Button
            size="small"
            icon={<ReloadOutlined />}
            loading={refreshing}
            disabled={loading || !!errorCode}
            onClick={() => load(resourceKey, 'refresh', environment)}
          >
            刷新
          </Button>
          {onCopyJson && panels ? (
            <CopyButton
              size="small"
              type="default"
              label="复制面板 JSON"
              text="复制 JSON"
              tooltip="将整份面板数据（各分节 JSON）复制到剪贴板"
              onCopy={() => onCopyJson(
                JSON.stringify(panels.sections, null, 2),
                '面板 JSON',
              )}
            />
          ) : null}
        </span>
      </div>
      {loading ? <PanelSkeleton rows={6} ariaLabel="正在加载资源详情面板" /> : null}
      {resourceNote ? (
        <ResourceNoteSection
          resourceKey={resourceKey}
          note={resourceNote}
          canEdit={!!canEditNote}
          onSaved={onNoteSaved}
          collapsed={collapsedSections.has(NOTE_SECTION_STORAGE_KEY)}
          onToggleCollapsed={() => togglePanelSection(NOTE_SECTION_STORAGE_KEY)}
        />
      ) : null}
      {errorCode ? (() => {
        const isSupersededByCloud = Boolean(cloudLiveReady) && (
          errorCode === 'SOURCE_DISABLED'
          || errorCode === 'RESOURCE_LOCATION_MISSING'
          || errorCode === 'LOCATION_NOT_FOUND'
          || errorCode === 'ENVIRONMENT_NOT_FOUND'
          || (Boolean(errorMessage) && /未找到该环境|无位置|未启用|location/i.test(errorMessage || ''))
        );
        if (isSupersededByCloud) {
          return (
            <div
              className="infra-muted"
              data-note="panels-superseded-by-cloud-live"
              style={{ fontSize: 12, padding: '2px 0' }}
            >
              本地直连元信息未开启或当前环境无直连位置
              {errorMessage && errorMessage !== errorCode ? `（${errorMessage}）` : ''}
              ，实时数据已由下方云 OpenAPI 面板提供。
            </div>
          );
        }
        const fallbackDescription = errorCode === 'UNSUPPORTED_RESOURCE_TYPE'
          ? '该资源类型暂未接入元信息面板（可反馈运营补充 provider）'
          : errorCode === 'SOURCE_DISABLED'
            ? '来源不可用或已登记来源未授权当前操作'
            : '服务端实时取数失败，可点击重试';
        const resolvedDescription = errorMessage && errorMessage !== errorCode
          ? (errorCode !== 'REQUEST_FAILED' ? `${errorMessage}（${errorCode}）` : errorMessage)
          : fallbackDescription;
        return (
          <Alert
            showIcon
            type="warning"
            title="元信息加载失败"
            description={resolvedDescription}
            action={(
              <Button
                size="small"
                loading={loading}
                onClick={() => load(resourceKey, 'initial', environment)}
              >
                重试
              </Button>
            )}
          />
        );
      })() : null}
      {panels && (!Array.isArray(panels.sections) || panels.sections.length === 0) ? (
        <EmptyState description={null}>
          <Typography.Text type="secondary">来源未返回任何面板数据</Typography.Text>
        </EmptyState>
      ) : null}
      {panels && visibleSections.length > 0 ? visibleSections.map((section) => (
        <PanelSection
          key={section.key}
          section={section}
          panelKind={panels.panelKind}
          collapsed={collapsedSections.has(panelSectionStorageKey(panels.panelKind, section.key))}
          onToggleCollapsed={() => togglePanelSection(panelSectionStorageKey(panels.panelKind, section.key))}
          onCopy={onCopy}
          onNavigate={onNavigate}
          sparklineOf={sparklineOf}
        />
      )) : null}
    </div>
  );
}

/*
 * 2026-11-22 V21：「负责人 / 备注」分节——RESOURCE 行是 scanner 单向产出，这里给
 * 用户「给这个 topic 标负责人 / 写备注」的落点（infra_resource_note，按 resource_key
 * 一资源一行）。数据由页面从 detail VO 传入（与 provider 实时分节不同：catalog 级
 * 标注随 detail 到达，panels 加载失败/为空都不影响本分节）；保存走 PUT note +
 * onNoteSaved 通知页面刷新 detail。无 config 写权（canEdit=false）只读、不显编辑钮
 * ——与后端 view+config 双权对齐，前端只是不提供入口，真正的门禁在服务端。
 */
function ResourceNoteSection({
  resourceKey,
  note,
  canEdit,
  onSaved,
  collapsed,
  onToggleCollapsed,
}: {
  resourceKey: string;
  note: { ownerName: string | null; note: string | null };
  canEdit: boolean;
  onSaved?: () => void;
  collapsed: boolean;
  onToggleCollapsed: () => void;
}) {
  const [editing, setEditing] = useState(false);
  const [ownerDraft, setOwnerDraft] = useState('');
  const [noteDraft, setNoteDraft] = useState('');
  const [saving, setSaving] = useState(false);
  const [saveFailed, setSaveFailed] = useState(false);

  // 换资源即退出编辑态（防 A 资源草稿写进 B 资源的分节）
  useEffect(() => {
    setEditing(false);
    setSaveFailed(false);
  }, [resourceKey]);

  const startEdit = () => {
    setOwnerDraft(note.ownerName ?? '');
    setNoteDraft(note.note ?? '');
    setSaveFailed(false);
    setEditing(true);
  };

  const save = async () => {
    setSaving(true);
    setSaveFailed(false);
    try {
      // trim 后空串归 null（清空标注）；输入层 maxLength 已按后端列宽先挡一轮
      await saveInfrastructureResourceNote(
        resourceKey,
        ownerDraft.trim() || null,
        noteDraft.trim() || null,
      );
      setEditing(false);
      onSaved?.();
    } catch {
      // 页面增强语义：失败内联提示 + 草稿保留（重试不必重敲），不冒充成功
      setSaveFailed(true);
    } finally {
      setSaving(false);
    }
  };

  return (
    <section className="infra-panel-section" data-testid="resource-note-section">
      {/* 2026-12-02 折叠块单源：details/summary 收进 FoldSection（› 指示符 + focus 环单源），
          受控开合语义不变（open={!collapsed} + onToggleCollapsed）。 */}
      <FoldSection
        className="infra-panel-section-fold"
        summaryClassName="infra-panel-section-head"
        open={!collapsed}
        onToggle={() => onToggleCollapsed()}
        summaryTitle={collapsed ? '展开「负责人 / 备注」' : '收起「负责人 / 备注」'}
        summary={(
          <span className="infra-panel-section-head-inner">
            <span className="infra-panel-fold-title">
              <Typography.Text strong>负责人 / 备注</Typography.Text>
            </span>
            <Typography.Text type="secondary" className="infra-panel-note">团队标注，随目录展示</Typography.Text>
          </span>
        )}
      >
        {editing ? (
          <div className="infra-note-editor" data-testid="resource-note-editor">
            <div className="infra-note-editor-field">
              <Typography.Text type="secondary">负责人</Typography.Text>
              <Input
                aria-label="负责人"
                data-testid="resource-note-owner-input"
                value={ownerDraft}
                maxLength={NOTE_OWNER_MAX_LENGTH}
                placeholder="如：交易组-张三（≤128 字符）"
                onChange={(event) => setOwnerDraft(event.target.value)}
              />
            </div>
            <div className="infra-note-editor-field">
              <Typography.Text type="secondary">备注</Typography.Text>
              <Input.TextArea
                aria-label="备注"
                data-testid="resource-note-text-input"
                value={noteDraft}
                maxLength={NOTE_TEXT_MAX_LENGTH}
                autoSize={{ minRows: 2, maxRows: 6 }}
                placeholder="业务背景 / 注意事项（≤1024 字符）"
                onChange={(event) => setNoteDraft(event.target.value)}
              />
            </div>
            {saveFailed ? (
              <Alert
                showIcon
                type="warning"
                message="保存失败，可重试（草稿已保留）"
              />
            ) : null}
            <div className="infra-note-editor-actions">
              <Button
                size="small"
                type="primary"
                loading={saving}
                data-testid="resource-note-save"
                onClick={() => { void save(); }}
              >
                保存
              </Button>
              <Button
                size="small"
                disabled={saving}
                data-testid="resource-note-cancel"
                onClick={() => { setEditing(false); setSaveFailed(false); }}
              >
                取消
              </Button>
            </div>
          </div>
        ) : (
          <div data-testid="resource-note-readonly">
            <KeyValueList
              columns={1}
              density="compact"
              className="infra-panel-kv"
              ariaLabel="负责人与备注"
              items={[
                {
                  key: 'ownerName',
                  label: '负责人',
                  value: note.ownerName
                    ? <Typography.Text>{note.ownerName}</Typography.Text>
                    : <Typography.Text type="secondary">—</Typography.Text>,
                },
                {
                  key: 'note',
                  label: '备注',
                  value: note.note
                    ? <Typography.Text style={{ whiteSpace: 'pre-wrap' }}>{note.note}</Typography.Text>
                    : <Typography.Text type="secondary">—</Typography.Text>,
                },
              ]}
            />
          </div>
        )}
        {!editing && canEdit ? (
          <Button
            size="small"
            icon={<EditOutlined />}
            data-testid="resource-note-edit"
            onClick={startEdit}
          >
            编辑
          </Button>
        ) : null}
      </FoldSection>
    </section>
  );
}

function PanelSection({
  section,
  panelKind,
  collapsed,
  onToggleCollapsed,
  onCopy,
  onNavigate,
  sparklineOf,
}: {
  section: InfrastructureResourcePanelSectionVO;
  panelKind: string;
  /** W3：本节是否收起（记忆态由宿主渲染器持有，见 PANEL_SECTIONS_COLLAPSED_KEY）。 */
  collapsed: boolean;
  onToggleCollapsed: () => void;
  onCopy?: (value: string, label: string) => void;
  onNavigate?: (resourceName: string, resourceType: string) => void;
  sparklineOf?: (label: string) => number[];
}) {
  return (
    <section className="infra-panel-section">
      {/* 2026-12-02 折叠块单源：details/summary 收进 FoldSection（› 指示符 + focus 环单源），
          受控开合语义不变（open={!collapsed} + onToggleCollapsed）。
          子表检索词等局部态收起不丢（display 隐藏而非卸载）。 */}
      <FoldSection
        className="infra-panel-section-fold"
        summaryClassName="infra-panel-section-head"
        open={!collapsed}
        onToggle={() => onToggleCollapsed()}
        summaryTitle={collapsed ? `展开「${section.title}」` : `收起「${section.title}」`}
        summary={(
          <span className="infra-panel-section-head-inner">
            <span className="infra-panel-fold-title">
              <Typography.Text strong>{section.title}</Typography.Text>
            </span>
            {section.note ? (
              <Typography.Text type="secondary" className="infra-panel-note">
                {section.note}
              </Typography.Text>
            ) : null}
          </span>
        )}
      >
        {section.type === 'KV_TABLE' ? (
          <KvTable section={section} onCopy={onCopy} sparklineOf={sparklineOf} />
        ) : null}
        {section.type === 'CHILD_TABLE' ? (
          <ChildTable
            section={section}
            panelKind={panelKind}
            onCopy={onCopy}
            onNavigate={onNavigate}
          />
        ) : null}
        {section.type === 'METRICS' ? <Metrics section={section} /> : null}
      </FoldSection>
    </section>
  );
}

const COPYABLE_PLACEHOLDER = EMPTY_VALUE;

function isCopyableValue(value: string | undefined): value is string {
  return Boolean(value) && value !== COPYABLE_PLACEHOLDER;
}

function stateType(state: InfrastructureResourcePanelEntryState | undefined) {
  // OK 走默认文字色：一屏指标全绿反而没有层级，绿色只留给需要提醒的 WARN/ERROR
  switch (state) {
    case 'WARN': return 'warning' as const;
    case 'ERROR': return 'danger' as const;
    default: return undefined;
  }
}

/**
 * 2026-11-19 状态圆点（色盲冗余）：WARN/ERROR 此前只靠文字色（橙/红）承载，
 * 红绿色盲用户两态不可辨。值前补同色 7px 圆点（.infra-dot，polish.css）——
 * 色块 +「有无圆点」双通道，与 ES 控制台的状态点同范式。OK/NEUTRAL 不画
 * （与 stateType 同口径：一屏全绿反而没有层级，色只留给需要提醒的态）。
 */
const STATE_DOT_TONE: Partial<Record<InfrastructureResourcePanelEntryState, 'warn' | 'err'>> = {
  WARN: 'warn',
  ERROR: 'err',
};

function StateDot({ state }: { state: InfrastructureResourcePanelEntryState | undefined }) {
  const tone = state ? STATE_DOT_TONE[state] : undefined;
  if (!tone) {
    return null;
  }
  return <StatusDot tone={tone} />;
}

interface KvEntryRow {
  label: string;
  value: string;
  displayValue: string;
  hint: string | null;
  state: InfrastructureResourcePanelEntryState;
}

/**
 * 2026-12-08 全局 KV 表格化重构：
 * 1) 识别 ≤5 项核心计数/体量/健康指标提炼为顶部紧凑 KPI 指标带（无冗余复制按钮）；
 * 2) 其余属性以全站统一标准表格（ConsoleTable）呈现，哨兵值 -1 清洗为 '—'，
 *    布尔/状态挂 SemanticTag，机器标识走等宽 code，智能白名单按需展示 CopyButton。
 */
function KvTable({
  section,
  onCopy,
  sparklineOf,
}: {
  section: InfrastructureResourcePanelSectionVO;
  onCopy?: (value: string, label: string) => void;
  sparklineOf?: (label: string) => number[];
}) {
  const entries = section.entries || [];
  if (entries.length === 0) {
    /* 2026-12-02：与同文件子表空态同一实现（compact）——此前这里手写
       「Typography 暂无数据」，同文件两套空态。 */
    return <EmptyState compact description="暂无数据" />;
  }
  const { kpiEntries, tableEntries } = partitionPanelKvEntries(entries);
  const horizontalBands = chunkHorizontalColumns(tableEntries, 4);
  // 第四十四轮：数据/索引成对出现且可逆解析时，KV 下方补存储分布占比条
  const split = storageSplitOf(entries);

  const renderKvValue = (
    entry: KvEntryRow,
    options?: { allowCopy?: boolean; strong?: boolean },
  ) => {
    const series = sparklineOf ? sparklineOf(entry.label) : [];
    const tag = semanticTagOfKvValue(entry.label, entry.displayValue);
    const mono = isMachineValueLabel(entry.label);
    const canCopy = Boolean(
      options?.allowCopy !== false
      && onCopy
      && isCopyWorthyEntry(entry.label, entry.displayValue),
    );
    return (
      <span className="infra-panel-kv-value-row">
        <StateDot state={entry.state} />
        {tag ? (
          <SemanticTag tone={entry.state === 'ERROR' ? 'error' : entry.state === 'WARN' ? 'warning' : tag.tone}>
            {tag.text}
          </SemanticTag>
        ) : (
          <Typography.Text
            type={stateType(entry.state)}
            strong={options?.strong}
            className="infra-panel-value"
          >
            {mono ? <code>{entry.displayValue}</code> : <span>{entry.displayValue}</span>}
          </Typography.Text>
        )}
        {series.length >= 2 ? <TrendSparkline values={series} label={entry.label} /> : null}
        {canCopy && onCopy ? (
          <CopyButton
            className="infra-panel-kv-copy"
            label={`复制${entry.label}`}
            size="small"
            stopPropagation
            onCopy={() => onCopy(entry.displayValue, entry.label)}
          />
        ) : null}
      </span>
    );
  };

  return (
    <div className="infra-panel-kv">
      {kpiEntries.length > 0 ? (
        <div className="infra-panel-kpi-strip" role="region" aria-label={`${section.title}关键指标`}>
          {kpiEntries.map((entry) => {
            const kpiTone = entry.state === 'ERROR'
              ? 'is-err'
              : entry.state === 'WARN'
                ? 'is-warn'
                : (entry.label.includes('堆积') && entry.displayValue === '0')
                  || entry.displayValue === '正常'
                  || entry.displayValue === '健康'
                  ? 'is-ok'
                  : '';
            return (
              <div key={entry.label} className={`infra-panel-kpi-item${kpiTone ? ` ${kpiTone}` : ''}`}>
                <span className="infra-panel-kpi-label">
                  {entry.label}
                  {entry.hint ? (
                    <Tooltip title={entry.hint}>
                      <QuestionCircleOutlined className="infra-panel-hint-icon" />
                    </Tooltip>
                  ) : null}
                </span>
                <div className="infra-panel-kpi-value">
                  {renderKvValue(entry, { allowCopy: false, strong: true })}
                </div>
              </div>
            );
          })}
        </div>
      ) : null}
      {horizontalBands.length > 0 ? (
        <div className="infra-hkv-bands">
          {horizontalBands.map((band, bandIdx) => {
            const singleRow: Record<string, KvEntryRow> = {};
            const cols: ConsoleTableColumn<Record<string, KvEntryRow>>[] = band.map((entry, colIdx) => {
              const colKey = `f_${bandIdx}_${colIdx}`;
              singleRow[colKey] = entry;
              const colLabel = localizeKvLabel(entry.label);
              return {
                key: colKey,
                title: (
                  <span className="infra-panel-kv-attr-label">
                    {colLabel}
                    {entry.hint ? (
                      <Tooltip title={entry.hint}>
                        <QuestionCircleOutlined className="infra-panel-hint-icon" />
                      </Tooltip>
                    ) : null}
                  </span>
                ),
                width: 'auto',
                resizable: false,
                ellipsis: false,
                render: () => (
                  <span className="cell-wrap">
                    {renderKvValue({
                      ...entry,
                      label: colLabel,
                      displayValue: localizeKvEnumValue(entry.displayValue),
                    }, { allowCopy: true })}
                  </span>
                ),
              };
            });
            return (
              <ConsoleTable<Record<string, KvEntryRow>>
                key={`${section.key}-band-${bandIdx}`}
                tableId={`panel|kv|${section.key}|b${bandIdx}`}
                density="compact"
                tableLayout="auto"
                search={false}
                pagination={false}
                rowKey={() => `${section.key}-row-${bandIdx}`}
                data={[singleRow]}
                columns={cols}
              />
            );
          })}
        </div>
      ) : null}
      {split && split.dataBytes + split.indexBytes > 0 ? <StorageSplitBar split={split} /> : null}
    </div>
  );
}

// 第四十四轮（2026-09-07 可视化轴第三批）：存储分布占比条——TABLE 概览与
// DATABASE 汇总中「数据/索引」成对出现时，KV 下方补双色堆叠条（数据=品牌青、
// 索引=琥珀），一眼看出索引膨胀配比；图例展示服务端格式化原文，悬停条给
// 索引占比。0 字节总量的表诚实不画（无分布信息）。
function StorageSplitBar({ split }: { split: StorageSplit }) {
  const total = split.dataBytes + split.indexBytes;
  const dataPct = Math.round((split.dataBytes / total) * 100);
  const title = `${split.dataLabel} ${split.dataText} · ${split.indexLabel} ${split.indexText}`
    + ` · 索引占比 ${100 - dataPct}%`;
  return (
    <div className="infra-storage-split">
      <div className="infra-storage-split-bar" title={title} aria-label={title}>
        <span className="infra-storage-split-data" style={{ width: `${dataPct}%` }} />
        <span className="infra-storage-split-index" style={{ width: `${100 - dataPct}%` }} />
      </div>
      <div className="infra-storage-split-legend">
        <span className="infra-storage-split-legend-item">
          <i className="infra-storage-split-dot infra-storage-split-dot-data" />
          {split.dataLabel} {split.dataText}
        </span>
        <span className="infra-storage-split-legend-item">
          <i className="infra-storage-split-dot infra-storage-split-dot-index" />
          {split.indexLabel} {split.indexText}
        </span>
      </div>
    </div>
  );
}

// 第四十二轮（2026-09-07 可视化轴第二批）：堆积趋势 sparkline——KV 概览堆积条目
// 值旁内联 SVG 折线（渲染器 TTL/手动刷新统一采样最近 N 次），零依赖。折线+低透明
// 度面积+末端点标当前值；纯展示层不参与点击（复制语义留在值上，互不干扰）。
const SPARKLINE_WIDTH = 72;
const SPARKLINE_HEIGHT = 18;
const SPARKLINE_PAD = 2;

function TrendSparkline({ values, label }: { values: number[]; label: string }) {
  if (!shouldRenderSparkline(values)) {
    return null;
  }
  const points = sparklinePoints(values, SPARKLINE_WIDTH, SPARKLINE_HEIGHT, SPARKLINE_PAD);
  if (points.length === 0) {
    return null;
  }
  const line = points.map(([x, y]) => `${x.toFixed(1)},${y.toFixed(1)}`).join(' ');
  const [firstX] = points[0];
  const [lastX, lastY] = points[points.length - 1];
  const floor = SPARKLINE_HEIGHT - 1;
  const area = `${line} ${lastX.toFixed(1)},${floor} ${firstX.toFixed(1)},${floor}`;
  const title = `${label}：${sparklineTitle(values)}`;
  return (
    <span className="infra-panel-sparkline" title={title} aria-label={title}>
      <svg
        width={SPARKLINE_WIDTH}
        height={SPARKLINE_HEIGHT}
        viewBox={`0 0 ${SPARKLINE_WIDTH} ${SPARKLINE_HEIGHT}`}
        aria-hidden="true"
        focusable="false"
      >
        <polygon className="infra-panel-sparkline-area" points={area} />
        <polyline className="infra-panel-sparkline-line" points={line} />
        <circle className="infra-panel-sparkline-dot" cx={lastX.toFixed(1)} cy={lastY.toFixed(1)} r="2" />
      </svg>
    </span>
  );
}

// 第四十一轮（2026-09-07 可视化轴第一批）：堆积类量纲列内联条形编码——列名含
// 「堆积」即画相对条（条宽=本列最大值归一化，值解析千分位纯数值；max<=0 不画）。
// 零依赖纯 CSS 相对量级视觉，Kafka/RocketMQ 六个堆积列 section 直接受益；服务端
// 仍是数值与格式的单一炮位，这里只做列内相对编码（不做跨列/跨行语义）。
// 第四十六轮：关键词扩为集合（堆积/量/大小/体量），值解析 barValueOf=
// 千分位纯数值 ∪ 字节格式化文本（formatBytes 输出）——DATABASE 库表体量子表
// （数据量/索引量/总量）同款受益；排序比较器同口径（compareCellValues）。
// 千分位解析器与趋势采样在 features/resource-locator/panelSparkline（42 轮迁入，
// 列条形与 KV sparkline 共用同一解码口径）。
const BAR_COLUMN_KEYWORDS = ['堆积', '量', '大小', '体量'];

interface PanelChildRow {
  key: string;
  cells: string[];
  [column: string]: unknown;
}

/**
 * 抽屉面板子表（2026-12-01 收编为 ConsoleTable）。
 *
 * 截图实报：订阅 Group 表头横向拖动 → 浏览器选中文字（橙色选区），列宽不变；
 * 每列常显双三角且表头底色/焦点条各自为政。根因不是某一处 CSS，而是这张表
 * 与列表/实时卡各自维护一套 resize + sort 接线。现在统一交给 ConsoleTable：
 * 整格拖拽调宽、点击排序、三态 caret、列宽记忆与键盘手柄全部同源。
 */
function ChildTable({
  section,
  panelKind,
  onCopy,
  onNavigate,
}: {
  section: InfrastructureResourcePanelSectionVO;
  panelKind: string;
  onCopy?: (value: string, label: string) => void;
  onNavigate?: (resourceName: string, resourceType: string) => void;
}) {
  const columns = section.columns || [];
  const rows = section.rows || [];
  if (columns.length === 0 || rows.length === 0) {
    // 空态只经共享 EmptyState（compact 档，抽屉 Tab 等嵌套位）——不直引 antd Empty。
    return <EmptyState compact description="暂无数据" />;
  }
  /*
   * 列 kind 数据驱动：整列可解析为数值 → 首点降序（与列表数值列同律），否则文本升序。
   * 排序三态 / caret / 文案 / aria 全部由 ConsoleTable 统一提供。
   */
  const columnSortKind = (columnIndex: number): SortKind => {
    const values = rows
      .map((row) => row[columnIndex] ?? '')
      .filter((value) => value !== '' && value !== '—');
    return values.length > 0 && values.every((value) => barValueOf(value) !== null) ? 'number' : 'text';
  };
  const barMaxByColumn = new Map<number, number>();
  columns.forEach((title, columnIndex) => {
    if (!BAR_COLUMN_KEYWORDS.some((keyword) => title.includes(keyword))) {
      return;
    }
    let max = 0;
    rows.forEach((row) => {
      const value = barValueOf(row[columnIndex]);
      if (value !== null && value > max) {
        max = value;
      }
    });
    if (max > 0) {
      barMaxByColumn.set(columnIndex, max);
    }
  });
  const tableRows: PanelChildRow[] = rows.map((row, rowIndex) => {
    const record: PanelChildRow = { key: String(rowIndex), cells: row };
    columns.forEach((_, columnIndex) => {
      record[`c${columnIndex}`] = row[columnIndex] ?? EMPTY_VALUE;
    });
    return record;
  });
  return (
    <ConsoleTable<PanelChildRow>
      tableId={`panel|${panelKind}|${section.key}`}
      storageKey={PANEL_COL_WIDTHS_STORAGE_KEY}
      density="compact"
      search="auto"
      pagination={{ pageSize: 20 }}
      rowKey="key"
      data={tableRows}
      findTextOf={(row) => row.cells.join(' ')}
      onRowCopy={onCopy
        ? (row) => onCopy(columns.map((title, i) => `${title}: ${row.cells[i] ?? EMPTY_VALUE}`).join('\t'), section.title)
        : undefined}
      scroll={{ x: 'max-content' }}
      columns={columns.map((title, columnIndex): ConsoleTableColumn<PanelChildRow> => {
        const widthKey = panelWidthKey(panelKind, section.key, columnIndex);
        // 跳转语义位优先于复制（点击即查该资源，复制仍经 CopyButton 与其余列可用）；
        const navTarget = onNavigate ? PANEL_NAV_TARGETS[panelKind]?.[section.key] : undefined;
        const navigable = !!(navTarget && onNavigate && navTarget.columnIndex === columnIndex);
        const barMax = barMaxByColumn.get(columnIndex);
        return {
          key: `c${columnIndex}`,
          widthKey,
          dataIndex: `c${columnIndex}`,
          title,
          // 首列（标识列：消费组 / Topic / 字段名）给足宽并允许在 [._-] 处软断行
          width: columnIndex === 0 ? 200 : 120,
          ellipsis: columnIndex !== 0,
          className: 'infra-panel-cell',
          sortKind: columnSortKind(columnIndex),
          sortValue: (row) => String(row[`c${columnIndex}`] ?? ''),
          render: (value) => {
            const text = normalizeKvDisplayValue(title, value);
            const canCopy = Boolean(onCopy && isCopyableValue(text));
            if (navigable && navTarget && onNavigate) {
              const go = onNavigate;
              const target = navTarget;
              return (
                <span style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
                  <span
                    className="infra-panel-navigable"
                    role="button"
                    tabIndex={0}
                    title={`点击查看该${target.label}`}
                    onClick={() => go(text, target.resourceType)}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault();
                        go(text, target.resourceType);
                      }
                    }}
                  >
                    {text}
                  </span>
                  {canCopy && onCopy ? (
                    <CopyButton
                      label={`复制${title}`}
                      size="small"
                      stopPropagation
                      onCopy={() => onCopy(text, title)}
                    />
                  ) : null}
                </span>
              );
            }
            if (barMax) {
              const numeric = barValueOf(text);
              // 条最小 2% 保底可见（长尾小值仍有存在感），0/非数值不画
              const ratio = numeric !== null && numeric > 0
                ? Math.max(0.02, numeric / barMax) : 0;
              return (
                <span
                  className={canCopy ? 'infra-panel-bar-cell infra-panel-copyable' : 'infra-panel-bar-cell'}
                  role={canCopy ? 'button' : undefined}
                  tabIndex={canCopy ? 0 : undefined}
                  title={canCopy ? `点击复制：${title}` : undefined}
                  onClick={canCopy && onCopy ? () => onCopy(text, title) : undefined}
                  onKeyDown={canCopy && onCopy
                    ? (e) => {
                      if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault();
                        onCopy(text, title);
                      }
                    }
                    : undefined}
                >
                  {ratio > 0 ? (
                    <span
                      className="infra-panel-bar"
                      style={{ width: `${Math.round(ratio * 100)}%` }}
                    />
                  ) : null}
                  <span className="infra-panel-bar-value">{text}</span>
                </span>
              );
            }
            const tone = panelCellTone(title, text);
            const toneStyle = panelCellStyle(tone);
            const toneProps = {
              strong: toneStyle.strong,
              type: toneStyle.secondary ? ('secondary' as const) : undefined,
              style: {
                ...(toneStyle.fontVariantNumeric ? { fontVariantNumeric: 'tabular-nums' as const } : null),
                ...(toneStyle.color ? { color: toneStyle.color } : null),
              },
            };
            // 首列标识列软断行 + 显式 CopyButton；其余列保持点击复制
            return columnIndex === 0 ? (
              <span className="cell-wrap" style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
                <Typography.Text {...toneProps}>
                  <SoftBreakText text={text} />
                </Typography.Text>
                {canCopy && onCopy ? (
                  <CopyButton
                    label={`复制${title}`}
                    size="small"
                    stopPropagation
                    onCopy={() => onCopy(text, title)}
                  />
                ) : null}
              </span>
            ) : (
              <Typography.Text
                {...toneProps}
                className={canCopy ? 'infra-panel-copyable' : undefined}
                title={canCopy ? `点击复制：${title}` : undefined}
                onClick={canCopy && onCopy ? () => onCopy(text, title) : undefined}
              >
                {text}
              </Typography.Text>
            );
          },
        };
      })}
    />
  );
}

function Metrics({ section }: { section: InfrastructureResourcePanelSectionVO }) {
  const metrics = section.metrics || [];
  if (metrics.length === 0) {
    return <EmptyState compact description="暂无数据" />;
  }
  return (
    <div className="infra-panel-metrics">
      {metrics.map((metric) => (
        <div key={metric.label} className="infra-panel-metric">
          <div className="infra-panel-metric-value">
            <Typography.Text type={stateType(metric.state)} strong>
              <StateDot state={metric.state} />
              {metric.value}
            </Typography.Text>
            {metric.unit ? (
              <span className="infra-panel-metric-unit">{metric.unit}</span>
            ) : null}
          </div>
          <div className="infra-panel-metric-label">{metric.label}</div>
        </div>
      ))}
    </div>
  );
}
