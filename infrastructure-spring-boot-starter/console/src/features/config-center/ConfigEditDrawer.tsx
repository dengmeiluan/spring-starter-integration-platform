import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Alert, Button, Drawer, Modal, Skeleton, Space, Typography } from 'antd';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
import {
  getConfigContent,
  isProductionPublishForbidden,
  isPublishConflict,
  publishConfig,
  type ConfigContent,
} from '../../api/configCenter';
import {
  canEnterPublishConfirm,
  canPublish,
  contentChanged,
  createRemoteSnapshot,
  diffDraftAgainstRemote,
  publishBlockNotice,
  resolvePublishStep,
  summarizeDraftDiff,
  type PublishBlockNotice,
  type RemoteSnapshot,
} from './configPublishFlow';
import { validateConfigContent, type ContentIssueLevel } from './contentValidator';
import { notify } from '../../components/NoticeHost';

/**
 * 配置编辑抽屉（2026-11-21 K2F，写路径四步走：草稿 → diff 预览 → 校验门 → 受控发布）。
 *
 * <h3>与查看器（ConfigContentDrawer）的分界</h3>
 * 查看器是「读路径」——校验只读不阻断（其契约测试锁死「面板不得出现阻断动作」）。
 * 本抽屉是「写路径」——校验是门禁：error 级问题必须拦住发布按钮。两边复用同一个
 * 纯函数 validateConfigContent（判据单源），但**各立消费**：这里的结果喂给
 * canPublish/canEnterPublishConfirm（configPublishFlow，有单测），不动查看器与其测试。
 *
 * <h3>草稿的持有裁决：只存组件内存，不落盘</h3>
 * 页面在 KeepAlive 下保持挂载，切页签回来草稿仍在；但**不进 sessionStorage/localStorage**
 * ——配置原文可能含口令（连接串/密钥），落盘等于把凭据写进浏览器存储，被 XSS 或
 * 同机用户捞走。代价是「浏览器刷新即丢」，界面常驻 hint 说明这一取舍。
 *
 * <h3>乐观锁</h3>
 * 打开时拉原文 + ETag（= 内容 md5 hex）；发布带 baseMd5=ETag，服务端比对不一致回
 * 409 PUBLISH_CONFLICT——此时**草稿保留**，给「重新拉取远端」动作（重取原文+新 ETag
 * 并自动重开对比），绝不静默覆盖别人的发布。
 *
 * <h3>脱敏/截断禁发</h3>
 * 服务端脱敏（masked=true）或截断（truncated=true）的原文**禁止从这里发布**——
 * 否则会把 `******` 掩码或半截内容当新版本写回线上，这是写路径最危险的事故形态。
 */
export interface ConfigEditTarget {
  namespaceId: string;
  group: string;
  dataId: string;
  format: string;
}

/** 编辑器行高（px）：textarea 与行号槽共用同一值钉死对齐（不读 computedStyle） */
const EDITOR_LINE_HEIGHT = 20;

export default function ConfigEditDrawer({
  open,
  onClose,
  target,
  onPublished,
}: {
  open: boolean;
  onClose: () => void;
  target: ConfigEditTarget | null;
  /** 发布成功后的回调（页面刷新列表）。 */
  onPublished: () => void;
}) {
  const [remote, setRemote] = useState<RemoteSnapshot | null>(null);
  /** 原文的元数据（format/masked/truncated）——发布禁发判据在它身上。 */
  const [remoteMeta, setRemoteMeta] = useState<ConfigContent | null>(null);
  const [remoteLoading, setRemoteLoading] = useState(false);
  const [remoteFailed, setRemoteFailed] = useState(false);
  const [draft, setDraft] = useState('');
  const [diffOpen, setDiffOpen] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [blockNotice, setBlockNotice] = useState<PublishBlockNotice | null>(null);
  const [focusLine, setFocusLine] = useState<number | null>(null);
  const textareaRef = useRef<HTMLTextAreaElement | null>(null);
  const gutterRef = useRef<HTMLPreElement | null>(null);
  /** 防串台 epoch（ConfigDiffDrawer ignoreEpochRef 同范式）：换目标/重取时作废在途回包。 */
  const fetchEpochRef = useRef(0);

  const loadRemote = useCallback(async (tgt: ConfigEditTarget, opts: { resetDraft: boolean }) => {
    const epoch = fetchEpochRef.current + 1;
    fetchEpochRef.current = epoch;
    setRemoteLoading(true);
    setRemoteFailed(false);
    try {
      const result = await getConfigContent({
        namespaceId: tgt.namespaceId,
        group: tgt.group,
        dataId: tgt.dataId,
      });
      if (fetchEpochRef.current !== epoch) {
        return;
      }
      setRemote(createRemoteSnapshot(result.content.content, result.etag));
      setRemoteMeta(result.content);
      if (opts.resetDraft) {
        setDraft(result.content.content);
      }
    } catch {
      if (fetchEpochRef.current !== epoch) {
        return;
      }
      setRemote(null);
      setRemoteMeta(null);
      setRemoteFailed(true);
    } finally {
      if (fetchEpochRef.current === epoch) {
        setRemoteLoading(false);
      }
    }
  }, []);

  /*
   * 打开/换目标：整体重置会话态并拉原文 + ETag（草稿随之重建）。
   * 依赖 target 引用（页面层每次打开都 set 新对象）；关抽屉不重置——
   * 草稿留在组件内存里，KeepAlive 切页签回来还在（见类头注释的持有裁决）。
   */
  useEffect(() => {
    if (!open || !target) {
      return;
    }
    setDraft('');
    setDiffOpen(false);
    setConfirmOpen(false);
    setPublishing(false);
    setBlockNotice(null);
    setFocusLine(null);
    setRemote(null);
    setRemoteMeta(null);
    void loadRemote(target, { resetDraft: true });
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 依赖打开动作（open 翻 true）+ 目标引用，loadRemote 是无依赖稳定引用
  }, [open, target, loadRemote]);

  /* ── 派生态（全部 memo：textarea 每键重渲只算必须算的） ── */

  const format = remoteMeta?.format ?? target?.format ?? '';
  const issues = useMemo(
    () => validateConfigContent(draft, format),
    [draft, format],
  );
  const errorCount = useMemo(() => issues.filter((issue) => issue.level === 'error').length, [issues]);
  const warnCount = useMemo(() => issues.filter((issue) => issue.level === 'warn').length, [issues]);
  /** 行号 → 最高问题级别（校验面板行号槽标色 + 编辑器行号槽标色同一张表）。 */
  const lineTopIssue = useMemo(() => {
    const rank: Record<ContentIssueLevel, number> = { error: 0, warn: 1, info: 2 };
    const map = new Map<number, ContentIssueLevel>();
    for (const issue of issues) {
      const prev = map.get(issue.line);
      if (!prev || rank[issue.level] < rank[prev]) {
        map.set(issue.line, issue.level);
      }
    }
    return map;
  }, [issues]);
  const draftLines = useMemo(() => draft.split('\n'), [draft]);
  const changed = remote ? contentChanged(draft, remote.content) : false;
  const diffLines = useMemo(
    () => (remote ? diffDraftAgainstRemote(remote.content, draft) : []),
    [remote, draft],
  );
  const diffSummary = useMemo(() => summarizeDraftDiff(diffLines), [diffLines]);
  const step = resolvePublishStep({ diffOpen, confirmOpen });

  /*
   * 发布禁发判据（disabled 的每一项都要能在界面上找到对应说明，不许静默灰）：
   * - masked/truncated：原文被脱敏/截断，发布会把掩码/半截内容写回线上；
   * - !changed：内容未变；
   * - 校验门：有 error 级问题（canPublish，configPublishFlow 单测钉住）。
   */
  const publishLockedByMeta = remoteMeta?.masked === true || remoteMeta?.truncated === true;
  const gateBlocked = !canPublish(issues);
  // 校验门 + 内容未变合并走 canEnterPublishConfirm（configPublishFlow 单测钉住的守卫，
  // 与确认弹层的语义同源——不会出现「按钮亮着、确认层又被拦」的两张皮）
  const gate = canEnterPublishConfirm({ contentChanged: changed, issues });
  const publishDisabled = publishing || remoteLoading || !remote || publishLockedByMeta || !gate;

  /* ── 行跳转（校验面板点击 → textarea 定位选中该行） ── */

  const jumpToLine = useCallback((lineNo: number) => {
    const textarea = textareaRef.current;
    if (!textarea || lineNo < 1) {
      return;
    }
    const lines = draft.split('\n');
    if (lineNo > lines.length) {
      return;
    }
    let offset = 0;
    for (let i = 0; i < lineNo - 1; i += 1) {
      offset += lines[i].length + 1;
    }
    textarea.focus();
    textarea.setSelectionRange(offset, offset + (lines[lineNo - 1]?.length ?? 0));
    // 滚到目标行落在视口上 1/3 处（行高钉死 EDITOR_LINE_HEIGHT，不读 computedStyle）
    textarea.scrollTop = Math.max(0, (lineNo - 1) * EDITOR_LINE_HEIGHT - textarea.clientHeight / 3);
    setFocusLine(lineNo);
    window.setTimeout(() => setFocusLine(null), 1600);
  }, [draft]);

  /* ── 发布（第四步：受控发布） ── */

  const doPublish = useCallback(async () => {
    if (!target || !remote) {
      return;
    }
    setPublishing(true);
    try {
      const receipt = await publishConfig({
        namespaceId: target.namespaceId,
        group: target.group,
        dataId: target.dataId,
        content: draft,
        baseMd5: remote.etag,
      });
      notify(`已发布 ${receipt.dataId}${receipt.md5 ? `（md5 ${receipt.md5}）` : ''}`);
      onPublished();
      onClose();
    } catch (error) {
      // 失败分类走 api 判别（isPublishConflict/isProductionPublishForbidden），文案归一
      // 走纯函数 publishBlockNotice——409 给重取出口、403 说人话「宿主没开配置」，
      // 不让任何一种被伪装成「网络异常请重试」。
      if (isPublishConflict(error)) {
        setBlockNotice(publishBlockNotice('PUBLISH_CONFLICT'));
      } else if (isProductionPublishForbidden(error)) {
        setBlockNotice(publishBlockNotice('PRODUCTION_PUBLISH_FORBIDDEN'));
      } else {
        setBlockNotice(publishBlockNotice(null));
      }
      setConfirmOpen(false);
    } finally {
      setPublishing(false);
    }
  }, [target, remote, draft, onPublished, onClose]);

  /** 409 冲突后的「重新拉取远端」：重取原文 + 新 ETag；草稿保留，重开对比让人再看一眼再发。 */
  const refetchRemoteKeepDraft = useCallback(() => {
    if (!target) {
      return;
    }
    setBlockNotice(null);
    void loadRemote(target, { resetDraft: false }).then(() => {
      notify('已重新拉取远端最新内容；草稿已保留，请再对比一次差异后发布', { tone: 'info' });
      setDiffOpen(true);
    });
  }, [target, loadRemote]);

  // 弹层宽度记忆（ConfigDiffDrawer 同款：左缘拖拽 + 双击恢复，偏好按键记忆）
  const { drawerWidth, startDrawerResize, resetDrawerWidth } =
    useResizableDrawer('infra.config.editDrawer.width.v1');

  const stepName = step === 'edit' ? '① 草稿' : step === 'preview' ? '② 对比预览' : '④ 受控发布';

  return (
    <Drawer
      open={open}
      onClose={onClose}
      width={drawerWidth ?? 960}
      destroyOnHidden
      title={target ? `编辑 ${target.dataId}` : '编辑配置'}
      extra={(
        <Space size={8} wrap>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>{stepName}</Typography.Text>
          <Button
            size="small"
            type={diffOpen ? 'primary' : 'default'}
            onClick={() => setDiffOpen((prev) => !prev)}
            aria-pressed={diffOpen}
            disabled={!remote || remoteLoading}
            title="left=当前持有的远端原文快照，right=草稿；行级 +/- 分色"
          >
            与远端对比{changed ? `（+${diffSummary.added} −${diffSummary.removed} ~${diffSummary.changed}）` : ''}
          </Button>
          <Button
            size="small"
            type="primary"
            disabled={publishDisabled}
            title={
              gateBlocked ? '校验门：有 error 级问题，修完再发'
                : publishLockedByMeta ? '原文被服务端脱敏/截断，禁止从这里发布（会把掩码/半截内容写回线上）'
                  : !changed ? '内容未变化' : '受控发布：确认后携带乐观锁 baseMd5 发布'
            }
            onClick={() => setConfirmOpen(true)}
          >
            发布…
          </Button>
        </Space>
      )}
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

      {remoteLoading ? <Skeleton active title={false} paragraph={{ rows: 10 }} /> : null}

      {!remoteLoading && remoteFailed ? (
        <Alert
          type="error"
          showIcon
          message="原文拉取失败"
          description={(
            <>
              <Typography.Text>没拿到远端原文就没有对比基准，编辑无从谈起。</Typography.Text>
              <div style={{ marginTop: 8 }}>
                <Button size="small" onClick={() => target && void loadRemote(target, { resetDraft: true })}>重试</Button>
              </div>
            </>
          )}
        />
      ) : null}

      {blockNotice ? (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 12 }}
          message={blockNotice.title}
          description={(
            <>
              <Typography.Text style={{ fontSize: 12 }}>{blockNotice.description}</Typography.Text>
              {blockNotice.refetchable ? (
                <div style={{ marginTop: 8 }}>
                  <Button size="small" onClick={refetchRemoteKeepDraft}>重新拉取远端</Button>
                </div>
              ) : null}
            </>
          )}
        />
      ) : null}

      {publishLockedByMeta ? (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 12 }}
          message="原文被服务端脱敏或截断，本编辑器已禁发"
          description="脱敏内容里的掩码（******）或半截原文一旦发布，会把掩码/残文当作新版本写回线上。请到数据面控制台或 MCP 通道处理这份配置。"
        />
      ) : null}

      {!remoteLoading && !remoteFailed && remote ? (
        <>
          {/*
            草稿持有裁决的界面说明（常驻小字）：草稿只在内存（KeepAlive 切页签保留），
            刷新即丢——因为配置原文可能含口令，刻意不落任何浏览器存储。
          */}
          <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', marginBottom: 8 }}>
            草稿仅保存在内存中（切页签不丢，刷新页面即丢）——配置原文可能含口令，刻意不写入任何浏览器存储。
            {remote.etag ? ` 乐观锁基准：拉取于 ${new Date(remote.fetchedAtEpochMs).toLocaleTimeString()} 的版本。` : ' 当前网关未返回 ETag，发布不带乐观锁。'}
          </Typography.Text>

          {diffOpen ? (
            <div className="config-center-diff" data-testid="cc-edit-diff" style={{ marginBottom: 12 }}>
              <div className="config-center-diff-head">
                <span>远端快照 · {target?.namespaceId}</span>
                <span>草稿</span>
              </div>
              <div className="config-center-diff-body" style={{ maxHeight: 320 }}>
                {diffSummary.identical ? (
                  <div className="config-center-diff-row is-equal">
                    <span className="config-center-diff-num" />
                    <span className="config-center-diff-cell">草稿与远端快照一致</span>
                    <span className="config-center-diff-num" />
                    <span className="config-center-diff-cell" />
                  </div>
                ) : diffLines.map((line, index) => (
                  <div
                    key={`${line.leftNumber}-${line.rightNumber}-${index}`}
                    className={`config-center-diff-row is-${line.kind.toLowerCase()}`}
                  >
                    <span className="config-center-diff-num">{line.leftNumber || ''}</span>
                    <span className="config-center-diff-cell">{line.left ?? ''}</span>
                    <span className="config-center-diff-num">{line.rightNumber || ''}</span>
                    <span className="config-center-diff-cell">{line.right ?? ''}</span>
                  </div>
                ))}
              </div>
            </div>
          ) : null}

          {/*
            编辑器主体：自绘「行号槽 + 等宽 textarea」（不引重编辑器——写路径改的常是
            几行键值，编辑器能力只需要等宽/行号/滚动同步三样）。行号槽复用查看器
            renderLineNoSlot 的形态语言（问题行按最高级别标色）但独立实现：查看器的
            行号渲染在 pre 原文里，这里是 textarea 旁的 gutter，滚动同步靠 onScroll。
          */}
          <div style={{ display: 'flex', border: '1px solid var(--qh-border-secondary)', borderRadius: 'var(--infra-radius-md)', background: 'var(--qh-bg-code)' }}>
            <pre
              ref={gutterRef}
              aria-hidden="true"
              style={{ margin: 0, padding: '8px 6px 8px 0', width: 52, textAlign: 'right', overflow: 'hidden', flexShrink: 0, borderRight: '1px solid var(--qh-border-secondary)', fontFamily: 'var(--qh-mono)', fontSize: 12, lineHeight: `${EDITOR_LINE_HEIGHT}px`, color: 'var(--qh-text-tertiary)', userSelect: 'none', fontVariantNumeric: 'tabular-nums' }}
            >
              {draftLines.map((_, index) => renderGutterSlot(index + 1, lineTopIssue.get(index + 1), focusLine === index + 1))}
            </pre>
            <textarea
              ref={textareaRef}
              value={draft}
              onChange={(event) => setDraft(event.target.value)}
              onScroll={(event) => {
                if (gutterRef.current) {
                  gutterRef.current.scrollTop = event.currentTarget.scrollTop;
                }
              }}
              spellCheck={false}
              wrap="off"
              aria-label={`${target?.dataId ?? ''} 草稿编辑区`}
              style={{ flex: 1, minHeight: 320, border: 0, outline: 'none', resize: 'vertical', padding: '8px 12px', fontFamily: 'var(--qh-mono)', fontSize: 12, lineHeight: `${EDITOR_LINE_HEIGHT}px`, background: 'transparent', color: 'var(--qh-text)', whiteSpace: 'pre', overflowX: 'auto', caretColor: 'var(--qh-primary)' }}
            />
          </div>

          {/*
            校验门面板（第三步）：全量问题 + 行号可点跳转。与查看器问题面板的差别
            在结论句：那边「只读不阻断」，这边明说「error 会拦住发布」——门禁语义。
          */}
          <div style={{ marginTop: 12, borderTop: '1px solid var(--infra-border)', paddingTop: 8 }}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              校验门：{errorCount > 0 ? (
                <Typography.Text strong style={{ color: 'var(--qh-error)' }}>{errorCount} 个错误</Typography.Text>
              ) : '无错误'}
              {' · '}
              {warnCount} 个警告
              {' · '}
              {errorCount > 0 ? '有错误时发布被拦（warn 不拦）' : '错误清零后可发布（warn 不拦）'}
              {' · '}行号可点跳转
            </Typography.Text>
            {issues.length > 0 ? (
              <div style={{ marginTop: 6, maxHeight: 180, overflowY: 'auto' }}>
                {issues.map((issue, index) => (
                  <div key={`${issue.line}-${index}`} style={{ display: 'flex', gap: 8, alignItems: 'baseline', padding: '2px 0' }}>
                    <span style={{ fontSize: 12, color: issueSlotColor(issue.level) }}>
                      第 {issue.line} 行
                    </span>
                    <button
                      type="button"
                      className="cc-val-toggle"
                      onClick={() => jumpToLine(issue.line)}
                      title="跳转到该行"
                    >
                      跳转
                    </button>
                    <Typography.Text style={{ fontSize: 12 }}>{issue.message}</Typography.Text>
                    {issue.hint ? (
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>{issue.hint}</Typography.Text>
                    ) : null}
                  </div>
                ))}
              </div>
            ) : (
              <div style={{ marginTop: 6 }}>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  体检完毕，没发现问题（重复键 / 缺分隔符 / tab 缩进 / JSON 语法这类常见坑都查过一遍）
                </Typography.Text>
              </div>
            )}
          </div>
        </>
      ) : null}

      {/*
        发布确认弹层（受控 Modal 而非命令式 Modal.confirm：步骤状态机的 confirmOpen
        布尔要参与 resolvePublishStep，命令式弹层拿不到这个态）。
        四要素齐备：右上关闭（closable）/ 取消按钮 / 主行动「确认发布」/ 说明文案
        （坐标 + 变更摘要 + 乐观锁语义 + 即时生效警示）。
      */}
      <Modal
        open={confirmOpen}
        title={`发布 ${target?.dataId ?? ''} 到 ${target?.namespaceId ?? ''}？`}
        okText="确认发布"
        cancelText="取消"
        closable
        confirmLoading={publishing}
        onOk={() => void doPublish()}
        onCancel={() => {
          if (!publishing) {
            setConfirmOpen(false);
          }
        }}
      >
        <Space direction="vertical" size={6}>
          <Typography.Text>
            分组 <Typography.Text code>{target?.group}</Typography.Text>
            ，变更 +{diffSummary.added} −{diffSummary.removed} ~{diffSummary.changed}。
          </Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {remote?.etag
              ? '携带乐观锁 baseMd5 发布：若远端在你看完对比之后又被人改过，服务端会拒绝（409），草稿保留。'
              : '当前网关未返回 ETag，发布不带乐观锁。'}
          </Typography.Text>
          <Typography.Text type="warning" style={{ fontSize: 12 }}>
            发布后立即对全部监听客户端生效——请再确认对比预览里的每一处变更都是有意的。
          </Typography.Text>
        </Space>
      </Modal>
    </Drawer>
  );
}

/*
 * 编辑器行号槽（独立实现，形态语言对齐查看器 renderLineNoSlot：问题行按最高级别
 * 标色——error 红 / warn 黄 / info 青点 / 干净行灰）。全内联（查看器同款裁决：
 * 不为本刀另开 CSS 改动，样式预算零增量）；focusLine 是「跳转到达」的短暂高亮。
 */
function renderGutterSlot(
  lineNumber: number,
  level: ContentIssueLevel | undefined,
  focused: boolean,
): React.ReactNode {
  const base: React.CSSProperties = {
    display: 'block',
    paddingRight: 6,
    fontVariantNumeric: 'tabular-nums',
    ...(focused ? { background: 'var(--qh-primary-bg)', color: 'var(--qh-primary)' } : null),
  };
  if (level === 'error') {
    return <span style={{ ...base, color: 'var(--qh-error)', fontWeight: 600 }}>{lineNumber}</span>;
  }
  if (level === 'warn') {
    return <span style={{ ...base, color: 'var(--infra-warning)', fontWeight: 600 }}>{lineNumber}</span>;
  }
  if (level === 'info') {
    return <span style={base}>{lineNumber}</span>;
  }
  return <span style={base}>{lineNumber}</span>;
}

/** 校验面板行号槽的档色（与 gutter 同口径：error 红 / warn 黄 / info 中性）。 */
function issueSlotColor(level: ContentIssueLevel): string {
  if (level === 'error') {
    return 'var(--qh-error)';
  }
  if (level === 'warn') {
    return 'var(--infra-warning)';
  }
  return 'var(--qh-text-tertiary)';
}
