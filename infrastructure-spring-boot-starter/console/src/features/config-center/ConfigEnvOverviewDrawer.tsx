import React, { useEffect, useRef, useState } from 'react';
import { Alert, Button, Drawer, Typography } from 'antd';
import { getConfigContent } from '../../api/configCenter';
import { ApiError } from '../../api/apiError';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
import EnvTag from '../../components/EnvTag';
import { shortMd5 } from './history';

/*
 * 单条配置的多环境总览（2026-11-21 写侧闭环）：行右键「全环境查此 Data ID」的落点。
 *
 * <h3>为什么独立抽屉（GroupDiffDrawer 同款裁决）</h3>
 * 一次总览要持有 N 个环境各自的过程态（有无/一致/md5），塞进 ConfigCenterPage
 * （已 2600+ 行）会把页面状态区再撑大一截；抽屉自带生命周期（关闭即弃）。
 *
 * <h3>数据面取舍：逐环境 get 而不是逐环境 diff</h3>
 * 总览要回答「各环境**有没有**这份配置、内容**是否一致**」——逐环境调 GET /config
 * （getConfigContent 带 etag=内容 md5）就够：有没有 = 请求成败，是否一致 = md5 互比。
 * 单文件对比（要看差异明细）走既有 ConfigDiffDrawer，不在这里重复。
 *
 * <h3>失败隔离（GroupDiffDrawer 同判例）</h3>
 * 某环境超时/不可达只落该行 error 态，不连坐——一个环境挂掉把总览结论废掉，
 * 等于一次网络抖动毁掉 N 次已成功的请求。行内如实标「不可达」。
 */

/** 一个环境的探测行。 */
interface EnvRow {
  namespaceId: string;
  namespaceName: string;
  environment: string | null;
  state: 'running' | 'ok' | 'absent' | 'error';
  /** state=ok 时该环境的内容 md5（etag 通道）；其余态为 null。 */
  md5: string | null;
  errorText?: string;
}

export default function ConfigEnvOverviewDrawer({
  open,
  onClose,
  namespaceId,
  group,
  dataId,
  namespaces,
}: {
  open: boolean;
  onClose: () => void;
  /** 锚定命名空间（发起右键时所在的 ns，排序时排最前）。 */
  namespaceId: string | null;
  group: string | null;
  dataId: string | null;
  namespaces: Array<{ namespaceId: string; namespaceName: string | null; environment: string | null }>;
}): React.JSX.Element {
  const [rows, setRows] = useState<EnvRow[]>([]);
  /** 防串台 epoch：关闭/换目标作废在途回包（ConfigEditDrawer fetchEpochRef 同范式）。 */
  const epochRef = useRef(0);
  const { drawerWidth, startDrawerResize, resetDrawerWidth } =
    useResizableDrawer('infra.config.envOverviewDrawer.width.v1');

  useEffect(() => {
    if (!open || !namespaceId || !dataId) {
      return;
    }
    const epoch = epochRef.current + 1;
    epochRef.current = epoch;
    const targets = [
      ...namespaces.filter((item) => item.namespaceId === namespaceId),
      ...namespaces.filter((item) => item.namespaceId !== namespaceId),
    ];
    setRows(targets.map((item) => ({
      namespaceId: item.namespaceId,
      namespaceName: item.namespaceName ?? '',
      environment: item.environment,
      state: 'running',
      md5: null,
    })));
    targets.forEach((item) => {
      getConfigContent({ namespaceId: item.namespaceId, group: group ?? '', dataId })
        .then((result) => {
          if (epochRef.current !== epoch) {
            return;
          }
          // etag 缺失（旧网关无响应头）时 md5 保持 null：行显示「md5 未知」，
          // 一致性结论只基于返回了 md5 的环境——**绝不编造指纹**（两个不同环境
          // 各自不同的内容若被兜底成同一值，会把「不一致」误报成「一致」）。
          setRows((prev) => prev.map((row) => (
            row.namespaceId === item.namespaceId
              ? { ...row, state: 'ok', md5: result.etag ?? null }
              : row
          )));
        })
        .catch((error: unknown) => {
          if (epochRef.current !== epoch) {
            return;
          }
          // 2026-11-21 兵蚁 P1-1 错误分流：CONFIG_NOT_FOUND（后端已把「不存在」与
          // 「无权限」合流到该域码）→ absent（「有无」恰是总览要回答的问题）；
          // 其余（超时/网关 5xx/未知形态）→ error 如实标「不可达」——绝不把
          // 「查不到」画成「没有」。errorText 只给域码/HTTP 码级的短摘要，
          // 不直出原始英文 message（wsActionErrorPresentation 同纪律）。
          const absent = error instanceof ApiError
            && error.domainCode === 'CONFIG_NOT_FOUND';
          const errorText = error instanceof ApiError
            ? `查询失败（${error.domainCode ?? `HTTP ${error.httpStatus ?? '网络'}` }）`
            : '查询失败（网络或未知错误）';
          setRows((prev) => prev.map((row) => (
            row.namespaceId === item.namespaceId
              ? (absent
                ? { ...row, state: 'absent' }
                : { ...row, state: 'error', errorText })
              : row
          )));
        });
    });
    // 加载态由行内 state=running「查询中…」承载（每行独立过程态，失败隔离的前提），
    // 不另设整表 loading——Skeleton 与「查询中…」双轨必然一轨是死状态（兵蚁 P3-1 已证）。
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 依赖打开动作与坐标；namespaces 由页面全量拉齐后引用稳定
  }, [open, namespaceId, group, dataId, namespaces]);

  const okRows = rows.filter((row) => row.state === 'ok');
  /** 锚定环境的 md5（diverged 时的着色基准）；null=锚定行未知，全体不着色。 */
  const anchorMd5 = okRows.find((row) => row.namespaceId === namespaceId)?.md5 ?? null;
  const md5KnownRows = okRows.filter((row) => row.md5);
  const md5Groups = new Map<string, number>();
  for (const row of md5KnownRows) {
    md5Groups.set(row.md5 ?? '', (md5Groups.get(row.md5 ?? '') ?? 0) + 1);
  }
  const consistent = md5KnownRows.length >= 2 && md5Groups.size === 1;
  const diverged = md5Groups.size > 1;
  const absentCount = rows.filter((row) => row.state === 'absent').length;
  const md5UnknownCount = okRows.length - md5KnownRows.length;

  return (
    <Drawer
      rootClassName="infra-console-layer"
      open={open}
      onClose={onClose}
      // 2026-11-21 W-F1：默认宽加 100vw 钳制——裸 720 在窄视口/606px iframe 直接溢出
      // （ManualCopyDrawer 的 min(520px,100vw) 同款纪律；记忆值由 useResizableDrawer 钳制）。
      width={drawerWidth ?? 'min(720px, 100vw)'}
      destroyOnHidden
      title={`全环境总览 · ${dataId ?? ''}`}
      extra={(
        <Button size="small" type="text" onClick={onClose} aria-label="关闭全环境总览">关闭</Button>
      )}
    >
      <div
        className="infra-drawer-resize-handle"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖拽调整抽屉宽度，双击恢复默认"
        title="拖拽调整宽度；双击恢复默认宽度"
        onMouseDown={startDrawerResize}
        onDoubleClick={resetDrawerWidth}
      />
      {rows.length === 0 ? (
        <Alert type="info" showIcon message="没有可查询的命名空间" description="命名空间列表尚未加载完成，稍后重试。" />
      ) : (
        <>
          {consistent ? (
            <Alert
              type="success"
              showIcon
              style={{ marginBottom: 12 }}
              message={`各环境内容一致（${md5KnownRows.length} 个环境，md5 ${shortMd5(md5KnownRows[0]?.md5 ?? '')}）`}
            />
          ) : null}
          {diverged ? (
            <Alert
              type="warning"
              showIcon
              style={{ marginBottom: 12 }}
              message={`各环境内容不一致（${md5Groups.size} 种 md5）`}
              description="下表按环境列出各自的 md5 短码；要看某个环境与锚定环境的具体差异，关闭本抽屉后用行内「与环境对比」。"
            />
          ) : null}
          {absentCount > 0 ? (
            <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', marginBottom: 8 }}>
              {absentCount} 个环境没有这份配置（读不到 ≠ 查询失败——查询失败的行会标「不可达」）。
            </Typography.Text>
          ) : null}
          {md5UnknownCount > 0 ? (
            <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', marginBottom: 8 }}>
              {md5UnknownCount} 个环境未返回 md5（旧网关无 ETag 响应头）——一致性结论仅基于返回了 md5 的环境。
            </Typography.Text>
          ) : null}
          <div aria-label="各环境配置状态表" data-testid="cc-env-overview-table">
            {rows.map((row) => (
              <div
                key={row.namespaceId}
                style={{
                  display: 'flex',
                  gap: 12,
                  /* 波15 W-B5 标尺归一：'7px 6px' → '8px 8px'（DetailDrawer 工蚁同节协同值，4/8 纪律） */
                  padding: '8px 8px',
                  borderTop: '1px solid var(--qh-border-secondary)',
                  alignItems: 'baseline',
                  justifyContent: 'space-between',
                }}
              >
                <Typography.Text strong={row.namespaceId === namespaceId} style={{ overflowWrap: 'break-word', flex: '1 1 auto' }}>
                  {row.namespaceId === namespaceId ? '◆ ' : ''}{row.namespaceName || row.namespaceId}
                </Typography.Text>
                {/* R186 扁平高亮：环境身份走 EnvTag 唯一口径（资源定位页/资源分布抽屉
                    同款消费；生产=琥珀/测试=中性，比裸 secondary 文本多一层可扫读的身份档）。 */}
                <EnvTag environment={row.environment} />
                <Typography.Text
                  title={row.state === 'error' ? row.errorText : undefined}
                  style={{
                    fontSize: 12,
                    whiteSpace: 'nowrap',
                    color: row.state === 'ok'
                      // 兵蚁 P3-1 补：锚定行 md5 未知（旧网关无 ETag）时全体不着色——
                      // undefined !== null/md5 会把全表误染 warning（含 md5 也未知的行）。
                      ? (diverged && anchorMd5 && row.md5 && row.md5 !== anchorMd5
                        ? 'var(--qh-warning)' : 'var(--qh-primary)')
                      : row.state === 'error' ? 'var(--qh-warning)' : undefined,
                  }}
                >
                  {row.state === 'running' ? '查询中…'
                    /* 波9 B5：md5 摘要是机器读数——从整段文案拆出单独 span 挂 mono
                       （--qh-mono），「有 · md5 」引导语保持正文字体 */
                    : row.state === 'ok' ? (row.md5
                      ? <>有 · md5 <span style={{ fontFamily: 'var(--qh-mono)' }}>{shortMd5(row.md5)}</span></>
                      : '有 · md5 未知')
                    : row.state === 'absent' ? '无此配置'
                        : `不可达 · ${row.errorText ?? '查询失败'}`}
                </Typography.Text>
              </div>
            ))}
          </div>
        </>
      )}
    </Drawer>
  );
}
