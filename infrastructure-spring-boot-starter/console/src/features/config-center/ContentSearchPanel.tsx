import React, { useState } from 'react';
import { Alert, Button, Skeleton, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import type { ConfigContentMatch, ConfigContentSearchResult } from '../../api/configCenter';
import SemanticTag from '../../components/SemanticTag';
import { splitPreviewHits } from './contentSearch';
import { softBreakPoints } from './softBreak';

/*
 * 配置内容检索结果面板（2026-11-20 C1）。
 *
 * <h3>位置语义</h3> 开启「按内容」模式时替代主列表渲染（与 xns 面板同一裁决：
 * 两个列表并排会让人分不清在看哪一份）。数据获取/防抖/空关键词守卫都在页面层，
 * 本组件只做呈现——状态机三态（骨架/失败重试/结果）与主列表同语言。
 *
 * <h3>密钥行纪律</h3> secretLine=true 的命中**只显示坐标**（契约 preview 恒空）：
 * 渲染分支直接不碰 preview——即便后端误回内容也不上屏。检索入口不能成为
 * 「顺手把密钥抄走」的旁路（与生产脱敏同一凭据纪律）。
 *
 * <h3>头部诚实标注</h3> scannedConfigs/truncated/errors 三件必须如实：
 * 截断不说=「命中就这么多」的谎；单份失败（errors）不连坐整体，但要给
 * 「N 份失败」+ 可展开明细，否则用户会以为扫描是完备的。
 *
 * <h3>零新 CSS</h3> 行复用 config-center-row 三轨（dataId/group/坐标列），
 * preview 高亮 mark 走 --qh-mark-* 令牌内联（config-center-content mark 的
 * 作用域样式覆盖不到本面板，令牌对齐刀1 判例）。
 */

/** 与页面同一软断行语言：按 [._-] 分段插 <wbr>（词中不撕裂）。 */
const SoftBreakText = ({ text }: { text: string }) => (
  <>
    {softBreakPoints(text).map((part, partIndex) => (
      <React.Fragment key={`${part}-${partIndex}`}>{part}<wbr /></React.Fragment>
    ))}
  </>
);

/** 命中词 mark：令牌内联（面板在 .config-center-content 作用域外，吃不到那条 mark 规则）。 */
const MARK_STYLE: React.CSSProperties = {
  padding: '0 1px',
  color: 'var(--qh-mark-text)',
  background: 'var(--qh-mark-bg)',
  fontWeight: 600,
};

export default function ContentSearchPanel({
  keyword,
  loading,
  failed,
  cancelled,
  result,
  onOpenMatch,
  onRetry,
  onCancel,
}: {
  /** 当前防抖后的检索词（preview 高亮按它分段）。 */
  keyword: string;
  loading: boolean;
  failed: boolean;
  /** 用户主动掐断（区别于失败）：服务端可能仍在扫，但客户端已断开。 */
  cancelled: boolean;
  result: ConfigContentSearchResult | null;
  /** 点击某条命中：打开该坐标的配置抽屉（由页面接线，含跨命名空间）。 */
  onOpenMatch: (match: ConfigContentMatch) => void;
  onRetry: () => void;
  onCancel: () => void;
}): React.JSX.Element {
  const [errorsExpanded, setErrorsExpanded] = useState(false);

  if (loading) {
    return (
      <section className="config-center-list" aria-label="配置内容检索结果">
        <Typography.Text type="secondary">正在扫描配置内容…（逐份读取原文，比列表检索慢）</Typography.Text>
        {/* 全量扫描最长 60s：必须给「现在就停」的出口，而不是只能等或切走页面 */}
        <div style={{ padding: '6px 0' }}>
          <Button size="small" onClick={onCancel}>取消检索</Button>
        </div>
        <Skeleton active title={false} paragraph={{ rows: 8 }} />
      </section>
    );
  }
  if (cancelled) {
    return (
      <section className="config-center-list" aria-label="配置内容检索结果">
        <Alert
          type="info"
          showIcon
          message="已取消检索"
          description="连接已断开，本次结果不会上屏；服务端可能还会扫完手上的这一批。重新检索会从当前命名空间重扫。"
          action={<Button size="small" icon={<ReloadOutlined />} onClick={onRetry}>重新检索</Button>}
        />
      </section>
    );
  }
  if (failed) {
    return (
      <section className="config-center-list" aria-label="配置内容检索结果">
        <Alert
          type="error"
          showIcon
          message="内容检索未完成"
          description="请求失败或数据面超时——这不代表没有命中，请重试；也可缩短关键词或限定单个命名空间。"
          action={<Button size="small" icon={<ReloadOutlined />} onClick={onRetry}>重试</Button>}
        />
      </section>
    );
  }
  if (!result) {
    return (
      <section className="config-center-list" aria-label="配置内容检索结果">
        <Typography.Text type="secondary">
          输入关键词后按回车或稍候，将检索配置文件的内容原文（当前命名空间）——空关键词不发起检索。
        </Typography.Text>
      </section>
    );
  }
  return (
    <section className="config-center-list" aria-label="配置内容检索结果">
      {/*
        头部诚实标注：命中数 / 扫描份数 / 耗时三项常驻；truncated 与 errors 是
        「结果不完备」的两条独立通道，各自显式，不许并入「命中 N 处」一句话里。
      */}
      {/* R186 扁平高亮：命中/扫描/耗时三读数 tabular-nums（内联零新 CSS，
          轮询重查时比例字宽跳字）。 */}
      <Typography.Text type="secondary" style={{ display: 'block', padding: '2px 0', fontVariantNumeric: 'tabular-nums' }}>
        命中 {result.matches.length} 处
        {result.truncated ? '（超过上限，已截断——换更具体的关键词或限定命名空间）' : ''}
        {' · '}扫描 {result.scannedConfigs} 份
        {result.durationMs > 0 ? ` · 耗时 ${(result.durationMs / 1000).toFixed(1)}s` : ''}
      </Typography.Text>
      {result.errors.length ? (
        <div style={{ padding: '2px 0 6px' }}>
          <Button
            size="small"
            type="text"
            aria-expanded={errorsExpanded}
            onClick={() => setErrorsExpanded((current) => !current)}
            title="单份失败不影响其余结果（不连坐）；展开看是哪几份"
          >
            {errorsExpanded ? '收起失败明细' : `${result.errors.length} 份失败`}
          </Button>
          {errorsExpanded ? (
            <div style={{ padding: '2px 0 0 10px' }}>
              {result.errors.map((item) => (
                <Typography.Text
                  key={item.dataId}
                  type="secondary"
                  style={{ display: 'block', fontSize: 12, color: 'var(--qh-text-tertiary)' }}
                  title={`${item.dataId}: ${item.error}`}
                >
                  {item.dataId}：{item.error}
                </Typography.Text>
              ))}
            </div>
          ) : null}
        </div>
      ) : null}
      {result.matches.length === 0 ? (
        <div className="connection-empty-state">
          <Typography.Text strong>没有命中内容</Typography.Text>
          <Typography.Text type="secondary">
            已扫描 {result.scannedConfigs} 份配置，没有一行包含该关键词；换个更短的词，或切回「按坐标」查 Data ID。
          </Typography.Text>
        </div>
      ) : result.matches.map((match) => (
        <div
          key={`${match.namespaceId}/${match.group}/${match.dataId}/${match.lineNumber}`}
          style={{ borderTop: '1px solid var(--qh-border-secondary)' }}
        >
          {/*
            坐标行复用主列表三轨（dataId / group / 第三轨）：点击打开该配置抽屉。
            命中可能落在非当前命名空间（跨 ns 检索时），打开坐标以行内 namespaceId 为准。
          */}
          <div className="config-center-row-wrap">
            <button
              type="button"
              className="config-center-row"
              onClick={() => onOpenMatch(match)}
              title={`打开 ${match.namespaceId} / ${match.group} / ${match.dataId}（第 ${match.lineNumber} 行）`}
            >
              <span className="config-center-row-dataid" title={match.dataId}><SoftBreakText text={match.dataId} /></span>
              <span className="config-center-row-group" title={match.group}><SoftBreakText text={match.group} /></span>
              {/* 行号是数值读法：轨内联 tabular-nums（namespaceId 字母不受影响），零新 CSS。 */}
              <span
                className="config-center-row-group"
                style={{ fontVariantNumeric: 'tabular-nums' }}
                title={`${match.namespaceId} · 第 ${match.lineNumber} 行`}
              >
                <SoftBreakText text={match.namespaceId} /> · 行 {match.lineNumber}
              </span>
            </button>
          </div>
          {match.secretLine ? (
            /* 密钥行：只回坐标（契约 preview 恒空）——渲染分支不碰 preview，内容一个字不上屏 */
            <div style={{ padding: '0 10px 6px 22px' }}>
              <SemanticTag tone="warning" title="该行命中在密钥/凭据行：服务端只回坐标不回内容">密钥行 · 仅坐标</SemanticTag>
            </div>
          ) : (
            <div
              style={{
                padding: '0 10px 6px 22px',
                fontSize: 12,
                fontFamily: 'var(--qh-mono)',
                color: 'var(--qh-text-secondary)',
                overflowWrap: 'break-word',
              }}
            >
              {splitPreviewHits(match.preview ?? '', keyword).map((part, index) => (
                part.hit
                  ? <mark key={index} style={MARK_STYLE}>{part.text}</mark>
                  : <React.Fragment key={index}>{part.text}</React.Fragment>
              ))}
            </div>
          )}
        </div>
      ))}
    </section>
  );
}
