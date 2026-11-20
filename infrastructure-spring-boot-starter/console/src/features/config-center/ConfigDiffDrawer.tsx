import React, { useState } from 'react';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
import { Alert, Button, Drawer, Select, Skeleton, Space, Typography } from 'antd';
import SemanticTag from '../../components/SemanticTag';
import type { ConfigDiff } from '../../api/configCenter';
import { diffLinesForView } from './diffView';
import { classifyConfigLine, configValueKind } from './configLineTokenize';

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
   * 2026-11-19：差异摘要（+N −N ~N）此前是一段裸 secondary 文本——三种变化
   * 共用一个灰字，扫一眼分不清"净新增还是净删除"。改为语义色（增 success/删 error/
   * 改 warning），保持扁平小字不加徽章：这里要的是"一眼定向"，不是"大字报"。
   */
  const summaryNode = diff ? (
    <Typography.Text style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
      <span style={{ color: 'var(--qh-success)' }}>+{diff.addedLines}</span>
      {' '}
      <span style={{ color: 'var(--qh-error)' }}>−{diff.removedLines}</span>
      {' '}
      <span style={{ color: 'var(--qh-warning)' }}>~{diff.changedLines}</span>
    </Typography.Text>
  ) : null;
  /*
   * 2026-11-18：长配置对比里真正变化的可能只有几行，其余全是 EQUAL 上下文。
   * 「只看差异」开关 + 差异计数由纯函数 diffView 计算（有单测）。
   */
  const [onlyDiff, setOnlyDiff] = useState(false);
  const viewSummary = diffLinesForView(diff?.lines ?? [], onlyDiff);

  // 2026-11-19：对比抽屉此前固定 1080px，而"两栏并排看差异"恰恰是最需要宽度的场景。
  // 与配置原文抽屉/连接抽屉/资源抽屉同款：左缘拖拽调宽 + 双击恢复（偏好按 key 记忆）。
  const { drawerWidth, startDrawerResize, resetDrawerWidth } =
    useResizableDrawer('infra.config.diffDrawer.width.v1');

  return (
    <Drawer
      open={open}
      onClose={onClose}
      width={drawerWidth ?? 1080}
      destroyOnHidden
      title={diff ? `${diff.leftDataId} ↔ ${diff.rightDataId ?? '未配对'}` : '配置对比'}
      extra={diff && diff.paired ? (
        <Space size={8}>
          <SemanticTag tone="neutral">{diff.pairingRule === 'MANUAL' ? '手动配对'
            : diff.pairingRule === 'ENVIRONMENT_NORMALIZED' ? '按环境名归一化配对'
            : '同名配对'}</SemanticTag>
          {summaryNode}
        </Space>
      ) : null}
    >
      <div
        className="infra-drawer-resize-handle"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖拽调整抽屉宽度，双击恢复默认"
        title="拖拽调整抽屉宽度；双击恢复默认宽度"
        onMouseDown={startDrawerResize}
        onDoubleClick={resetDrawerWidth}
      />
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
            options={namespaceOptions}
            onChange={onPickRightNamespace}
            placeholder="选择要对比的命名空间"
            // 2026-11-20：目标环境下拉补 showSearch——与同抽屉「手动指定 Data ID」下拉
            // 同款：真实环境命名空间一多（qa/uat/prd/灰度…），只能滚动找没有输入快。
            showSearch
            optionFilterProp="label"
          />
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            目标环境的 Data ID 由后端按「同名 → 去环境前后缀」自动配对
          </Typography.Text>
        </Space>
      ) : null}

      {loading ? <Skeleton active title={false} paragraph={{ rows: 12 }} /> : null}

      {!loading && failed ? (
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
                  options={candidateDataIds.map((dataId) => ({ label: dataId, value: dataId }))}
                  onChange={onPickRightDataId}
                />
              </Space>
            </Space>
          )}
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
                已在 <SemanticTag tone="neutral">{diff.rightNamespaceId}</SemanticTag> 里按「同名」与「去掉环境前缀/后缀后同名」
                查找，都没有配上。<Typography.Text strong>这不代表两边没有差异——是还没比过。</Typography.Text>
              </Typography.Text>
              <Space size={8}>
                <Typography.Text type="secondary">手动指定目标环境的 Data ID：</Typography.Text>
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
            <Button
              size="small"
              type={onlyDiff ? 'primary' : 'default'}
              onClick={() => setOnlyDiff((prev) => !prev)}
              aria-pressed={onlyDiff}
              title="只显示新增/删除/变更的行，隐藏未变化的上下文"
            >
              只看差异（{viewSummary.changedCount}）
            </Button>
            <span>{diff.rightEnvironment || diff.rightNamespaceId} · {diff.rightGroup}</span>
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
    </Drawer>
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
