import React, { useState } from 'react';
import { PanelSkeleton } from '../../components/console/PanelSkeleton';
import { LoadFailureAlert } from '../../components/LoadFailureAlert';
import { Alert, Button, Typography } from 'antd';
import { ReloadOutlined } from '@ant-design/icons';
import type { ConfigContentMatch, ConfigContentSearchResult } from '../../api/configCenter';
import SemanticTag from '../../components/SemanticTag';
import { EmptyState } from '../../components/EmptyState';
import { HighlightText } from '../../components/HighlightText';
import { SoftBreakText } from '../../components/SoftBreakText';
import { ConsoleTable } from '../../components/table/ConsoleTable';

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
 * <h3>2026-12-02 收编引擎</h3> 命中结果此前是一段自绘 config-center-row 行列表
 * （无列宽/无表内查找/无引擎空态）——与主列表、xns 面板并成三套列表渲染。现命中
 * 集合交给 ConsoleTableSurface：坐标三列（数据文件/分组/位置）有列宽记忆与表内
 * 查找；preview 高亮作为行尾的展开行（引擎 onRow 的反向：命中行下一行走 tbody
 * 子行不现实，故 preview 作为第四列的独立行内块，随行宽换行）。
 */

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
        <PanelSkeleton rows={8} />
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
        <LoadFailureAlert
          title="内容检索未完成"
          description="请求失败或数据面超时——这不代表没有命中，请重试；也可缩短关键词或限定单个命名空间。"
          onRetry={onRetry}
        />
      </section>
    );
  }
  if (!result) {
    return (
      <section className="config-center-list" aria-label="配置内容检索结果">
        <EmptyState
          compact
          description="输入关键词检索配置内容"
          hint="输入关键词后按回车或稍候，将检索配置文件的内容原文（当前命名空间）——空关键词不发起检索。"
        />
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
        <EmptyState
          compact
          description="没有命中内容"
          hint={`已扫描 ${result.scannedConfigs} 份配置，没有一行包含该关键词；换个更短的词，或切回「按坐标」查 Data ID。`}
        />
      ) : (
        <ConsoleTable<ConfigContentMatch>
          tableId="config|content-search"
          density="compact"
          rowKey={(match) => `${match.namespaceId}/${match.group}/${match.dataId}/${match.lineNumber}`}
          storageKey="infra.configCenter.contentSearchColWidths.v1"
          fitToContainer
          findTextOf={(match) => `${match.dataId} ${match.group} ${match.namespaceId} ${match.lineNumber}`}
          rowClassName={() => 'config-center-data-row'}
          onRowActivate={onOpenMatch}
          rowProps={(match) => ({
            title: `打开 ${match.namespaceId} / ${match.group} / ${match.dataId}（第 ${match.lineNumber} 行）`,
          })}
          data={result.matches}
          pagination={{ pageSize: 20, pageSizeOptions: [10, 20, 50], showSizeChanger: true, visibility: 'overflow' }}
          columns={[
            {
              key: 'dataId',
              widthKey: 'config|content-search|dataId',
              title: '数据文件',
              width: 220,
              render: (_value: unknown, match) => (
                <span className="config-center-row-dataid" title={match.dataId}><SoftBreakText text={match.dataId} /></span>
              ),
            },
            {
              key: 'group',
              widthKey: 'config|content-search|group',
              title: '分组',
              width: 200,
              render: (_value: unknown, match) => (
                <span className="config-center-row-group" title={match.group}><SoftBreakText text={match.group} /></span>
              ),
            },
            {
              key: 'position',
              widthKey: 'config|content-search|position',
              title: '位置',
              width: 200,
              render: (_value: unknown, match) => (
                <span className="config-center-row-group" style={{ fontVariantNumeric: 'tabular-nums' }} title={`${match.namespaceId} · 第 ${match.lineNumber} 行`}>
                  <SoftBreakText text={match.namespaceId} /> · 行 {match.lineNumber}
                </span>
              ),
            },
            {
              key: 'preview',
              widthKey: 'config|content-search|preview',
              title: '命中内容',
              width: 240,
              render: (_value: unknown, match) => {
                if (match.secretLine) {
                  /* 密钥行：只回坐标（契约 preview 恒空）——渲染分支不碰 preview，内容一个字不上屏 */
                  return <SemanticTag tone="warning" title="该行命中在密钥/凭据行：服务端只回坐标不回内容">密钥行 · 仅坐标</SemanticTag>;
                }
                return (
                  <span style={{ fontSize: 12, fontFamily: 'var(--qh-mono)', color: 'var(--qh-text-secondary)', overflowWrap: 'break-word', whiteSpace: 'normal' }}>
                    <HighlightText text={match.preview ?? ''} keyword={keyword} literal />
                  </span>
                );
              },
            },
          ]}
        />
      )}
    </section>
  );
}
