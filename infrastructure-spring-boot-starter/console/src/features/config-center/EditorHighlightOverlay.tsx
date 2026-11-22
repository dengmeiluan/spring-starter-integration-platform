import React, { useLayoutEffect, useMemo, useRef } from 'react';
import type { ContentIssueLevel } from './contentValidator';
import { EDITOR_PADDING_X, editorSharedGeometry, tokenizeEditorDraft } from './editorOverlay';

/*
 * 配置编辑抽屉的 overlay 语法高亮垫底层（2026-11-22）：textarea 文字/选区透明化、
 * 光标保留（ConfigEditDrawer 侧接线），背后这块**几何同构**的 pre 渲染分色内容——
 * 视觉=「编辑器有语法高亮」，行为=textarea 原生（草稿/Tab/校验门/diff 全不动，
 * 零新依赖、零重编辑器）。分词模型/共享几何常量在 editorOverlay.ts（纯函数层，
 * 单测直测——node:test 无 JSX 转换，noticeReducer 抽出同款裁决）。
 *
 * <h3>几何严格一致</h3>
 * pre 与 textarea 的全部排版属性由同一函数 editorSharedGeometry 生成（两侧永远同源）；
 * scrollTop/scrollLeft 由本层监听 textarea 的 scroll 事件同步（gutterRef 同款机制，
 * 不改抽屉侧 onScroll）；textarea 出现垂直滚动条时内容区变窄，pre 右 padding 动态补
 * 上滚动条宽（offsetWidth-clientWidth 实测），软换行折行点才不会错位。
 *
 * <h3>IME 中文输入红线</h3>
 * compositionstart→hidden（本层 visibility:hidden，布局不闪）+ textarea 文字恢复不透明
 * （is-composing 类，见 ConfigEditDrawer）；compositionend→恢复。中文是主用户，合成期间
 * 绝不许「拼音草稿 + 底层分色旧文」双影。compositionend 与最终 draft 更新在同一次
 * React commit 里落定，无中间态。
 *
 * <h3>超大配置降级</h3>
 * 超 EDITOR_OVERLAY_MAX_LINES 行不做分词（tokenizeEditorDraft 返回 degraded），本层只画
 * 纯文本行 + 问题行背景档——校验门扫读不受降级影响（编辑手感优先，实测数字见
 * configCenterEditorOverlay.test.ts）。
 */
export default function EditorHighlightOverlay({
  draft,
  format,
  lineIssues,
  wrap,
  hidden,
  textareaRef,
}: {
  draft: string;
  format: string;
  /** 行号（1-based）→ 最高问题级别（contentValidator 口径，与行号槽同一张表）。 */
  lineIssues: ReadonlyMap<number, ContentIssueLevel>;
  /** 软换行两态（与 textarea wrap="soft"/"off" 同步切换，white-space 两侧同步）。 */
  wrap: boolean;
  /** IME 合成中：visibility:hidden 收起本层（textarea 文字同时恢复不透明，防双影）。 */
  hidden: boolean;
  textareaRef: React.RefObject<HTMLTextAreaElement | null>;
}) {
  const overlayRef = useRef<HTMLPreElement | null>(null);
  const model = useMemo(() => tokenizeEditorDraft(draft, format), [draft, format]);

  /*
   * 滚动同步 + 滚动条宽度补偿（容差零的另一半）：scrollTop/scrollLeft 跟随 textarea；
   * textarea 出现垂直滚动条时内容区变窄，pre 的右 padding 补上实测滚动条宽，折行点
   * 才与 textarea 逐字符一致。监听三源：scroll 事件（用户滚/程序赋值/jumpToLine）、
   * ResizeObserver（resize 手柄拖高后滚动条出现/消失）、内容变化后的 layout effect
   * （每键渲染完立即校准）。直接 DOM 赋值，不触发 React 重渲。
   */
  useLayoutEffect(() => {
    const area = textareaRef.current;
    const pre = overlayRef.current;
    if (!area || !pre) {
      return;
    }
    const sync = () => {
      pre.scrollTop = area.scrollTop;
      pre.scrollLeft = area.scrollLeft;
      // offsetWidth-clientWidth = 垂直滚动条占位宽（textarea border 0，无 border 干扰）
      pre.style.paddingRight = `${EDITOR_PADDING_X + area.offsetWidth - area.clientWidth}px`;
    };
    sync();
    area.addEventListener('scroll', sync);
    const observer = new ResizeObserver(sync);
    observer.observe(area);
    return () => {
      area.removeEventListener('scroll', sync);
      observer.disconnect();
    };
  }, [textareaRef, model, wrap, hidden]);

  return (
    <pre
      ref={overlayRef}
      aria-hidden="true"
      data-testid="cc-edit-overlay"
      className="cc-edit-overlay"
      style={{
        ...editorSharedGeometry(wrap),
        position: 'absolute',
        inset: 0,
        overflow: 'hidden',
        pointerEvents: 'none',
        userSelect: 'none',
        color: 'var(--qh-text)',
        visibility: hidden ? 'hidden' : 'visible',
      }}
    >
      {model.lines
        ? model.lines.map((segments, index) => {
          const level = lineIssues.get(index + 1);
          const lineClass = level === 'error' || level === 'warn' ? `cce-line is-${level}` : 'cce-line';
          // 空行给零宽空格撑起行高（空 block 高度为 0，后续行会整体上移错位）
          if (segments.length === 1 && segments[0].text === '') {
            return <span key={index} className={lineClass}>{'\u200B'}</span>;
          }
          return (
            <span key={index} className={lineClass}>
              {segments.map((segment, segIndex) => (
                segment.tone === 'plain'
                  ? segment.text
                  : <span key={segIndex} className={`cce-${segment.tone}`}>{segment.text}</span>
              ))}
            </span>
          );
        })
        /* 降级路径：不分色，但问题行背景档保留（校验门扫读不受降级影响）。 */
        : draft.split('\n').map((line, index) => {
          const level = lineIssues.get(index + 1);
          const lineClass = level === 'error' || level === 'warn' ? `cce-line is-${level}` : 'cce-line';
          return <span key={index} className={lineClass}>{line || '\u200B'}</span>;
        })}
    </pre>
  );
}
