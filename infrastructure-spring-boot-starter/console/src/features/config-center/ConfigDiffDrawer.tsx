import React, { useEffect, useRef, useState } from 'react';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
import { Alert, Button, Select, Space, Typography } from 'antd';
import SemanticTag from '../../components/SemanticTag';
import request, { LONG_TASK_TIMEOUT_MS } from '../../api/request';
import type { ConfigDiff } from '../../api/configCenter';
import { diffLinesForView } from './diffView';
import { classifyConfigLine, configValueKind } from './configLineTokenize';
import { clampDiffSplit, persistDiffSplit, readDiffSplitPref, DIFF_SPLIT_DEFAULT, DIFF_SPLIT_MAX, DIFF_SPLIT_MIN } from './diffSplit';
import { SplitterHandle } from '../../components/SplitterHandle';
import { isProductionDomain } from '../connections/environmentDomains';
import { resolveMaskedConfigBadge } from './configPublishFlow';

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
  rightNamespaceId,
  namespaceOptions,
  onPickRightNamespace,
  candidatesLoading,
}: {
  open: boolean;
  onClose: () => void;
  diff: ConfigDiff | null;
  loading: boolean;
  failed: boolean;
  candidateDataIds: string[];
  onPickRightDataId: (dataId: string) => void;
  onRetry: () => void;
  /**
   * 2026-11-18：目标环境可选。
   * 此前 `openDiff` 固定拿「第一个其它命名空间」，想要 qa→prd 只能听天由命；
   * 候选 Data ID 也用错了侧（拿的是**当前**命名空间的列表，右侧候选应当是目标环境的）。
   */
  rightNamespaceId?: string | null;
  namespaceOptions?: Array<{ label: string; value: string }>;
  onPickRightNamespace?: (namespaceId: string) => void;
  candidatesLoading?: boolean;
}) {
  /*
   * 2026-11-21 R149-FE：忽略空白/注释开关（会话态，默认关，不持久化）。
   *
   * 排障时注释漂移会淹没真实键值差异——「忽略注释」把 `#`/`//` 起头行的变更从
   * 差异里剔除，「忽略空白」剔除行首行尾空白差异。开关由**本抽屉自行重发** diff
   * 请求（坐标取自当前 diff 回包）：页面层 openDiff/rerunDiff 不感知这两个口径，
   * 关掉开关即回落父组件传入的原口径结果，两侧互不踩。
   *
   * 防串台用 epoch 计数（与 GroupDiffDrawer 同范式）：快速连点两个开关时只有
   * 最后一次的回包落地；父 diff 引用变化（重试/换目标环境）时若开关仍开着，
   * 依新坐标自动重算——摘要与 +N−N 计数随开关自动刷新就是这么来的。
   */
  const [ignoreWhitespace, setIgnoreWhitespace] = useState(false);
  const [ignoreComments, setIgnoreComments] = useState(false);
  const [overrideDiff, setOverrideDiff] = useState<ConfigDiff | null>(null);
  const [overrideLoading, setOverrideLoading] = useState(false);
  const [overrideFailed, setOverrideFailed] = useState(false);
  const ignoreEpochRef = useRef(0);
  const ignoreActive = ignoreWhitespace || ignoreComments;
  useEffect(() => {
    if (!ignoreActive) {
      // 全关：丢掉覆盖结果回落父 diff（原口径），并作废在途请求
      ignoreEpochRef.current += 1;
      setOverrideDiff(null);
      setOverrideLoading(false);
      setOverrideFailed(false);
      return;
    }
    if (!diff || !diff.paired) {
      return;
    }
    const epoch = ignoreEpochRef.current + 1;
    ignoreEpochRef.current = epoch;
    setOverrideLoading(true);
    setOverrideFailed(false);
    // get<unknown, ConfigDiff>：响应拦截器已把 {code,data} 解包，直接声明解包后类型
    //（与 api/configCenter.listConfigNamespaces 同款写法；本抽屉不复用 diffConfig
    // 是因为该口径的两个开关参数只在抽屉会话态存在，不进共享 API 签名）。
    request.get<unknown, ConfigDiff>('/infrastructure/config-center/diff', {
      timeout: LONG_TASK_TIMEOUT_MS,
      params: {
        leftNamespaceId: diff.leftNamespaceId,
        leftGroup: diff.leftGroup,
        leftDataId: diff.leftDataId,
        rightNamespaceId: diff.rightNamespaceId,
        ...(ignoreWhitespace ? { ignoreWhitespace: true } : {}),
        ...(ignoreComments ? { ignoreComments: true } : {}),
      },
    })
      .then((result) => {
        if (ignoreEpochRef.current !== epoch) {
          return;
        }
        setOverrideDiff(result);
      })
      .catch(() => {
        if (ignoreEpochRef.current !== epoch) {
          return;
        }
        // 失败≠忽略口径下无差异：清覆盖回落原口径，并用提示条说清"忽略口径未知"
        setOverrideDiff(null);
        setOverrideFailed(true);
      })
      .finally(() => {
        if (ignoreEpochRef.current !== epoch) {
          return;
        }
        setOverrideLoading(false);
      });
  }, [ignoreActive, ignoreWhitespace, ignoreComments, diff]);

  /** 生效口径：开关任一开着用覆盖结果；覆盖未回来/失败时暂以父 diff 兜底展示。 */
  const effectiveDiff = ignoreActive ? (overrideDiff ?? diff) : diff;
  const viewLoading = loading || (ignoreActive && overrideLoading);
  const diffMasked = Boolean(
    effectiveDiff && (
      effectiveDiff.masked === true
      || effectiveDiff.keyDiff?.changed?.some((item) => item.valueDiffMasked)
      || effectiveDiff.lines.some(
        (line) => Boolean(line.left?.includes('******') || line.right?.includes('******')),
      )
    ),
  );
  const diffHasProductionSide = Boolean(
    effectiveDiff && (
      isProductionDomain(effectiveDiff.leftEnvironment)
      || isProductionDomain(effectiveDiff.rightEnvironment)
    ),
  );
  const diffMaskedMeta = resolveMaskedConfigBadge({
    masked: diffMasked,
    isProduction: diffHasProductionSide,
  });

  /*
   * 2026-11-19：差异摘要（+N −N ~N）此前是一段裸 secondary 文本——三种变化
   * 共用一个灰字，扫一眼分不清"净新增还是净删除"。改为语义色（增 success/删 error/
   * 改 warning），保持扁平小字不加徽章：这里要的是"一眼定向"，不是"大字报"。
   * 摘要基于生效口径（R149）：开忽略开关后 +N −N ~N 随重发结果自动重算。
   */
  const summaryNode = effectiveDiff ? (
    <Typography.Text style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
      <span style={{ color: 'var(--qh-success)' }}>+{effectiveDiff.addedLines}</span>
      {' '}
      <span style={{ color: 'var(--qh-error)' }}>−{effectiveDiff.removedLines}</span>
      {' '}
      <span style={{ color: 'var(--qh-warning)' }}>~{effectiveDiff.changedLines}</span>
    </Typography.Text>
  ) : null;
  /*
   * 2026-11-18：长配置对比里真正变化的可能只有几行，其余全是 EQUAL 上下文。
   * 「只看差异」开关 + 差异计数由纯函数 diffView 计算（有单测）。
   */
  const [onlyDiff, setOnlyDiff] = useState(false);
  const viewSummary = diffLinesForView(effectiveDiff?.lines ?? [], onlyDiff);

  /*
   * 2026-11-22 diff 左右列宽拖拽：行内四段（左行号/左格/右行号/右格）等宽，长键名行
   * 只能拖抽屉整体——补「左右分割手柄」调左右内容格比例（行号槽 44px 固定不动）。
   * 偏好与 ConfigEditDrawer 的同构 diff 视图共用一键（见 diffSplit.ts 头注释）；
   * 键盘 ←→ ±4% / Shift ±16%（rail 手柄同 ARIA separator 模式），双击复位 50/50。
   */
  const [splitPct, setSplitPct] = useState(readDiffSplitPref);
  const diffBoxRef = useRef<HTMLDivElement | null>(null);
  const startSplitResize = (event: React.PointerEvent<HTMLDivElement>) => {
    const box = diffBoxRef.current;
    if (!box) {
      return;
    }
    event.preventDefault();
    const rect = box.getBoundingClientRect();
    const contentWidth = rect.width - 88;
    if (contentWidth <= 0) {
      return;
    }
    let latest = splitPct;
    let rafId: number | null = null;
    let pendingX: number | null = null;
    const applyVisual = (clientX: number) => {
      latest = clampDiffSplit(((clientX - rect.left - 44) / contentWidth) * 100);
      box.style.setProperty('--cc-diff-left', `${latest}fr`);
      box.style.setProperty('--cc-diff-right', `${100 - latest}fr`);
      box.style.setProperty('--diff-split-pct', String(latest));
    };
    const onMove = (move: PointerEvent) => {
      pendingX = move.clientX;
      if (rafId !== null) {
        return;
      }
      if (typeof requestAnimationFrame === 'function') {
        rafId = requestAnimationFrame(() => {
          rafId = null;
          if (pendingX !== null) {
            const x = pendingX;
            pendingX = null;
            applyVisual(x);
          }
        });
      } else {
        const x = pendingX;
        pendingX = null;
        applyVisual(x);
      }
    };
    const onUp = () => {
      if (rafId !== null && typeof cancelAnimationFrame === 'function') {
        cancelAnimationFrame(rafId);
        rafId = null;
      }
      if (pendingX !== null) {
        applyVisual(pendingX);
        pendingX = null;
      }
      document.removeEventListener('pointermove', onMove);
      document.removeEventListener('pointerup', onUp);
      document.body.style.cursor = '';
      document.body.style.userSelect = '';
      // 松手才提交 React state 与落盘（拖拽中仅按 rAF 更新 CSS 变量，千行 diff 零重渲）
      setSplitPct(latest);
      persistDiffSplit(latest);
    };
    document.addEventListener('pointermove', onMove);
    document.addEventListener('pointerup', onUp);
    document.body.style.cursor = 'col-resize';
    document.body.style.userSelect = 'none';
  };
  const resetSplit = () => {
    setSplitPct(DIFF_SPLIT_DEFAULT);
    persistDiffSplit(DIFF_SPLIT_DEFAULT);
  };
  const nudgeSplit = (deltaPct: number) => {
    setSplitPct((prev) => {
      const next = clampDiffSplit(prev + deltaPct);
      persistDiffSplit(next);
      return next;
    });
  };
  /** 分割手柄 JSX：两抽屉同构视图共用同一形态（ConfigEditDrawer 同款逐字）。 */
  const splitHandle = (
        <SplitterHandle
      className="cc-diff-split-handle"
      label="拖拽调整对比左右列宽，双击恢复各半"
      title="拖拽调整左右列宽；双击恢复 50/50；方向键微调"
      value={splitPct}
      min={DIFF_SPLIT_MIN}
      max={DIFF_SPLIT_MAX}
      style={{ left: 'calc(44px + (100% - 88px) * var(--diff-split-pct, 50) / 100 - 4px)' }}
      testId="cc-diff-split-handle"
      onPointerDown={startSplitResize}
      onDoubleClick={resetSplit}
      onKeyDown={(event) => {
        const step = event.shiftKey ? 16 : 4;
        if (event.key === 'ArrowLeft') {
          event.preventDefault();
          nudgeSplit(-step);
        } else if (event.key === 'ArrowRight') {
          event.preventDefault();
          nudgeSplit(step);
        } else if (event.key === 'Home') {
          event.preventDefault();
          resetSplit();
        }
      }}
    />
  );

  return (
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      open={open}
      onClose={onClose}
      storageKey="infra.config.diffDrawer.width.v1"
      defaultWidth="min(1080px, 100vw)"
      destroyOnHidden
      title={effectiveDiff ? `${effectiveDiff.leftDataId} ↔ ${effectiveDiff.rightDataId ?? '未配对'}` : '配置对比'}
      extra={effectiveDiff && effectiveDiff.paired ? (
        <Space size={8} wrap>
          <SemanticTag tone="neutral">{effectiveDiff.pairingRule === 'MANUAL' ? '手动配对'
            : effectiveDiff.pairingRule === 'ENVIRONMENT_NORMALIZED' ? '按环境名归一化配对'
            : '同名配对'}</SemanticTag>
          {diffMaskedMeta ? (
            <SemanticTag tone="warning" title="含已脱敏密钥 · 控制台锁定只读（防 ****** 覆盖或误删真实凭据）">
              {diffMaskedMeta.badge}
            </SemanticTag>
          ) : null}
          {summaryNode}
        </Space>
      ) : null}
    >
      {/*
        目标环境选择：此前只能对比「第一个其它命名空间」，qa→prd 这种最常见的对比路径反而做不到。
        选中后由页面重新发起对比（右侧 Data ID 交给后端按同名/去环境前后缀配对）。
      */}
      {onPickRightNamespace && namespaceOptions && namespaceOptions.length > 0 ? (
        <Space size={8} style={{ marginBottom: 12 }} wrap>
          <Typography.Text type="secondary">目标环境</Typography.Text>
          <Select
            size="small"
            style={{ minWidth: 200 }}
            value={rightNamespaceId ?? undefined}
            options={namespaceOptions.map((opt) => ({ ...opt, title: opt.label }))}
            onChange={onPickRightNamespace}
            placeholder="选择要对比的命名空间"
            // 2026-11-20：目标环境下拉补 showSearch——与同抽屉「手动指定 Data ID」下拉
            // 同款：真实环境命名空间一多（qa/uat/prd/灰度…），只能滚动找没有输入快。
            showSearch
            optionFilterProp="label"
            // R159-G2：弹层放宽到选项实际宽（K2F 范式，同上方手动指定 Data ID 下拉），
            // option 补 title 供悬停看全长命名空间 ID——props 传入的 options 没带 title，
            // 渲染处补齐而不是改 props 类型（调用方不止一处）。
            popupMatchSelectWidth={false}
          />
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            目标环境的 Data ID 由后端按「同名 → 去环境前后缀」自动配对
          </Typography.Text>
        </Space>
      ) : null}

      {/*
        R149-FE 忽略口径工具行。独立成行而不是塞进下方 diff-head 工具行：
        「忽略注释」可能把「有差异」翻成「内容一致」，若开关只住在 diff-head 里，
        一致视图不渲染 diff-head → 开关永远关不掉（死锁）。所以只要拿到 diff 就
        常驻本行。开关开着时摘要与 +N−N 用的都是重发结果（effectiveDiff）。
      */}
      {diff ? (
        <Space size={8} style={{ marginBottom: 12 }} wrap data-testid="cc-diff-ignore-toggles">
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>对比口径</Typography.Text>
          <Button
            size="small"
            type={ignoreWhitespace ? 'primary' : 'default'}
            onClick={() => setIgnoreWhitespace((prev) => !prev)}
            aria-pressed={ignoreWhitespace}
            title="忽略行首行尾空白差异"
          >
            忽略空白
          </Button>
          <Button
            size="small"
            type={ignoreComments ? 'primary' : 'default'}
            onClick={() => setIgnoreComments((prev) => !prev)}
            aria-pressed={ignoreComments}
            title="# 或 // 起头的注释行变更不计入差异"
          >
            忽略注释
          </Button>
          {effectiveDiff && effectiveDiff.paired && !effectiveDiff.identical ? (
            <Button
              size="small"
              type={onlyDiff ? 'primary' : 'default'}
              onClick={() => setOnlyDiff((prev) => !prev)}
              aria-pressed={onlyDiff}
              title="只显示新增/删除/变更的行，隐藏未变化的上下文"
            >
              只看差异（{viewSummary.changedCount}）
            </Button>
          ) : null}
          {overrideLoading ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>按忽略口径重新对比中…</Typography.Text>
          ) : null}
        </Space>
      ) : null}

      {ignoreActive && overrideFailed ? (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 8 }}
          message="按忽略口径重新对比失败"
          description="当前展示的是完整口径的结果；忽略空白/注释口径下的结论未知，不代表该口径下两份配置相同。"
        />
      ) : null}

      {viewLoading ? <PanelSkeleton rows={12} /> : null}

      {!viewLoading && failed ? (
        <Alert
          type="error"
          showIcon
          message="对比请求失败"
          description={(
            <Space direction="vertical" size={6} style={{ width: '100%' }}>
              <Typography.Text>
                这次请求没有拿到结果（数据面超时或服务端异常）。
                <Typography.Text strong>这不代表两份配置相同</Typography.Text>，也不代表它们配不上对。
              </Typography.Text>
              {/*
                2026-11-18：这句文案此前把三种状态合并成一句
                「请求失败、数据面超时，或目标命名空间没有可配对的同名配置（后端把「未找到」当失败返回）」。
                实际上「没配上对」由下方 paired=false 分支单独表达，混在这里会让人以为
                "对比失败＝没有同名配置"——我自己就被它误导了三轮，去查配对逻辑而不是查分组。
                这里只描述**这一支真正代表的事**：请求失败。
              */}
              <Typography.Text type="secondary">
                想确认是"配不上"还是"内容有差异"：先重试一次；仍失败时用下面的手动指定目标环境的 Data ID。
              </Typography.Text>
              <Space size={8} wrap>
                <Typography.Text type="secondary">手动指定目标环境的 Data ID：</Typography.Text>
                <Select
                  showSearch
                  size="small"
                  loading={candidatesLoading}
                  disabled={!candidateDataIds.length}
                  placeholder={candidateDataIds.length ? '选择要对比的 Data ID' : '该命名空间暂无可用 Data ID'}
                  style={{ minWidth: 320 }}
                  options={candidateDataIds.map((dataId) => ({ label: dataId, value: dataId, title: dataId }))}
                  onChange={onPickRightDataId}
                  // 2026-11-21 K2F 顺手：Data ID 是长等宽串，下拉宽度贴输入框会被截成
                  // 无信息量前缀——弹层放宽到选项实际宽（连接中心下拉同款判例），
                  // option 补 title 供悬停看全名。
                  popupMatchSelectWidth={false}
                />
              </Space>
            </Space>
          )}
          action={<Button size="small" onClick={onRetry}>重试</Button>}
        />
      ) : null}

      {!viewLoading && !failed && effectiveDiff && !effectiveDiff.paired ? (
        <Alert
          type="warning"
          showIcon
          message="未配对：没找到可对比的另一侧配置"
          description={(
            <Space direction="vertical" size={6} style={{ width: '100%' }}>
              <Typography.Text>
                已在 <SemanticTag tone="neutral">{effectiveDiff.rightNamespaceId}</SemanticTag> 里按「同名」与「去掉环境前缀/后缀后同名」
                查找，都没有配上。<Typography.Text strong>这不代表两边没有差异——是还没比过。</Typography.Text>
              </Typography.Text>
              <Space size={8}>
                <Typography.Text type="secondary">手动指定目标环境的 Data ID：</Typography.Text>
                <Select
                  showSearch
                  placeholder="选择要对比的 Data ID"
                  style={{ minWidth: 320 }}
                  options={candidateDataIds.map((dataId) => ({ label: dataId, value: dataId, title: dataId }))}
                  onChange={onPickRightDataId}
                  // 2026-11-21 K2F 顺手：与上方失败态的同一下拉同款（放宽弹层 + option title）
                  popupMatchSelectWidth={false}
                />
              </Space>
            </Space>
          )}
        />
      ) : null}

      {!viewLoading && !failed && effectiveDiff && effectiveDiff.paired && effectiveDiff.identical ? (
        <Alert
          type="success"
          showIcon
          message="两份配置内容一致"
          description="已逐行比对（换行符差异不算差异）。"
        />
      ) : null}

      {!viewLoading && !failed && effectiveDiff && effectiveDiff.paired && effectiveDiff.truncated ? (
        <Alert
          type="warning"
          showIcon
          style={{ marginTop: 8 }}
          message="任一侧原文被截断，下面的对比只覆盖已取到的部分"
        />
      ) : null}

      {!viewLoading && !failed && effectiveDiff && effectiveDiff.paired && diffMaskedMeta ? (
        <Alert
          type="info"
          showIcon
          style={{ marginTop: 8, marginBottom: 8 }}
          message={diffHasProductionSide ? '生产密钥已脱敏' : '含脱敏密钥'}
          description="含已脱敏密钥 · 控制台锁定只读（防 ****** 覆盖或误删真实凭据）。对比结果中包含服务端打码为 ****** 的账号与密钥，两侧均显示 ****** 不代表真实凭据一致。"
        />
      ) : null}

      {!viewLoading && !failed && effectiveDiff && effectiveDiff.paired && !effectiveDiff.identical ? (
        <div
          className="config-center-diff"
          ref={diffBoxRef}
          style={{ '--cc-diff-left': `${splitPct}fr`, '--cc-diff-right': `${100 - splitPct}fr`, '--diff-split-pct': String(splitPct) } as React.CSSProperties}
        >
          {splitHandle}
          <div className="config-center-diff-head">
            <span title={`${effectiveDiff.leftEnvironment || effectiveDiff.leftNamespaceId} · ${effectiveDiff.leftGroup}`}>
              {effectiveDiff.leftEnvironment || effectiveDiff.leftNamespaceId} · {effectiveDiff.leftGroup}
            </span>
            <span title={`${effectiveDiff.rightEnvironment || effectiveDiff.rightNamespaceId} · ${effectiveDiff.rightGroup}`}>
              {effectiveDiff.rightEnvironment || effectiveDiff.rightNamespaceId} · {effectiveDiff.rightGroup}
            </span>
          </div>
          <div className="config-center-diff-body">
            {viewSummary.lines.map((line, index) => (
              <div
                key={`${line.leftNumber}-${line.rightNumber}-${index}`}
                className={`config-center-diff-row is-${line.kind.toLowerCase()}`}
              >
                <span className="config-center-diff-num">{line.leftNumber || ''}</span>
                <span className="config-center-diff-cell">{renderDiffCell(line.left)}</span>
                <span className="config-center-diff-num">{line.rightNumber || ''}</span>
                <span className="config-center-diff-cell">{renderDiffCell(line.right)}</span>
              </div>
            ))}
          </div>
        </div>
      ) : null}
    </ConsoleDrawer>
  );
}

/*
 * 2026-11-19：diff 单元格此前是整行纯文本——而对比场景恰恰最需要看清
 * 「哪个 key、值从什么变到什么」，键名淹没在一整行里等于没标。
 * 这里复用配置原文抽屉同一分词器 `classifyConfigLine` 给单元格内的行加
 * 键/等号/值 三段前景分色；行级 added/removed/changed 底色原样保留，只叠前景。
 *
 * 为什么类名照挂还要内联 style：`.cc-key/.cc-eq/.cc-val` 的 CSS 选择器作用域
 * 限定在 `.config-center-content`（原文抽屉的 pre，config-center.css），diff 单元格
 * 在 `.config-center-diff-body` 里，只挂类不上色。类名保留作语义标记（探针/测试可
 * querySelector），分色用同值内联 var(--qh-*) 兜底；将来 Lead 放宽那三个类的
 * 作用域后，两边取值一致，不会打架。
 */
function renderDiffCell(text: string | undefined | null): React.ReactNode {
  const line = text ?? '';
  if (!line) {
    return line;
  }
  const token = classifyConfigLine(line);
  if (token.kind === 'kv') {
    /*
     * 2026-11-19 口径变更（用户明示「全部做完，全部升级」，推翻「不做值内部语法高亮」）：
     * 值按类型三态分色，与原文抽屉同款——布尔 var(--infra-code-type) /
     * 数字 var(--infra-code-string) / 字符串 var(--qh-primary)。仍只做类型级三态，
     * 不做引号内转义等深层语法。此处三态全部内联 var()（与键/等号同方案）。
     */
    const valueKind = configValueKind(token.value ?? '');
    const valueColor = valueKind === 'boolean'
      ? 'var(--infra-code-type)'
      : valueKind === 'number' ? 'var(--infra-code-string)' : 'var(--qh-primary)';
    return (
      <>
        <span className="cc-key" style={{ color: 'var(--qh-text)' }}>{token.key}</span>
        <span className="cc-eq" style={{ color: 'var(--qh-text-tertiary)' }}>{token.separator}</span>
        <span className="cc-val" style={{ color: valueColor }}>{token.value}</span>
      </>
    );
  }
  // 注释行同样复用原文抽屉口径：次级色弱化（类在 diff 作用域不生效，内联兜底）
  if (token.kind === 'comment') {
    return <span className="cc-line is-comment" style={{ color: 'var(--qh-text-tertiary)' }}>{line}</span>;
  }
  return line;
}
