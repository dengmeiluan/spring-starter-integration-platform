import { Button, Checkbox, Dropdown, Input, Modal, Popover, Space, Tooltip, Typography } from 'antd';
import type { MenuProps } from 'antd';
import { ClearOutlined, ClockCircleOutlined, ColumnHeightOutlined, DeleteOutlined, DownloadOutlined, LayoutOutlined, SettingOutlined } from '@ant-design/icons';
import { useState } from 'react';
import { DENSITIES, deletePreset, loadPresets, savePreset, type PresetCatalog } from './connectionTablePrefs.ts';
import type { Density } from './connectionTablePrefs';
// 2026-11-19 R37：删除布局的反馈走 notify 单源。为什么直接 import 而不经页面注入：
// notify 是模块级函数（window 事件派发），不依赖 React 上下文——哑组件可用且这是
// 最小接线（CopyViewLinkButton 先例）；「应用」的反馈因走页面 applyColumnPreset
// 回调，留在页面侧发（两处反馈同一载体，不会劈成两条链路）。
import { notify } from '../../components/NoticeHost';
/* eslint-disable @typescript-eslint/no-explicit-any */

/**
 * Plan2-E1 壳瘦身：列表控制行（密度/列设置/重置筛选/冻结选择提示/计数），
 * 自 ConnectionsPage 拆出。
 * 二百四十四批：表格域动作（表数据导出族/自动刷新档位）收编入本行——
 * 此前两个 Dropdown 挂在表格区 flex 纵向容器里被拉伸成两行整宽按钮（用户截图痛斥）。
 */
export interface ConnectionListControlsProps {
  /* 2026-11-19 CMP R6-UI（ES 法则 7 的救急出口）：列布局 preset 的应用通道
     （readPreset→applyPreset→tablePrefs.v2 落盘）由页面注入——本组件不碰列注册表。 */
  applyColumnPreset: (name: string) => void;
  applyTableDensity: (density: any) => void;

  dispatchSelection: (a: any) => void;
  frozenFilterChanged: boolean;
  hasActiveFilters: boolean;
  resetFilters: () => void;
  resetTablePrefs: () => void;
  resetColumnWidths: () => void;
  selection: any;
  selectionCount: number;
  tablePrefs: any;
  toggleColumnVisibility: (key: any) => void;
  visibleColumnKeys: any;
  /* 二百四十四批：表格域动作 */
  exportTable: (fmt: 'csv' | 'json' | 'md' | 'xlsx') => void;
  /* 2026-11-24：DBX 一键导入配置（全部去重连接；生产只读；文件不含密码）。 */
  exportDbxConfig: (scope?: 'all' | 'non-production') => void;
  autoRefreshSec: number;
  setAutoRefreshSec: (sec: number) => void;
}

export function ConnectionListControls(props: ConnectionListControlsProps) {
  const {
    applyColumnPreset,
    applyTableDensity,
    dispatchSelection,
    exportTable,
    exportDbxConfig,
    autoRefreshSec,
    setAutoRefreshSec,
    frozenFilterChanged,
    hasActiveFilters,
    resetFilters,
    resetTablePrefs,
    resetColumnWidths,
    selection,
    selectionCount,
    tablePrefs,
    toggleColumnVisibility,
    visibleColumnKeys,
  } = props;
  /* 2026-11-19 CMP R6-UI（ES 法则 7 的救急出口）：「视图」聚合菜单——列布局命名
     preset 的三组入口（存当前/应用已存/尾随删除）。为什么：tablePrefs.v2 只有
     「当前一份」，列被调乱后没有「一键回到我调好的那版」的出口。内核（snapshotOf/
     savePreset/loadPresets/deletePreset，localStorage 键空间）在 connectionTablePrefs，
     这里只做菜单编排与取名弹窗；应用动作经页面注入的 applyColumnPreset 走既有
     tablePrefs.v2 落盘通道，preset 不另设状态。样式全由 antd 组件自带——css 净增 0。 */
  const [presetCatalog, setPresetCatalog] = useState<PresetCatalog>([]);
  const [presetSaveOpen, setPresetSaveOpen] = useState(false);
  const [presetName, setPresetName] = useState('');
  const saveCurrentPreset = () => {
    // 重名=覆盖保位是内核语义（savePreset 内裁定，名册顺序=首次登记顺序），不另弹确认。
    // 八字段快照（snapshotOf）由内核在 savePreset 内部摄取——UI 只交当前 prefs 状态。
    setPresetCatalog(savePreset(presetName, tablePrefs));
    setPresetSaveOpen(false);
  };
  const presetMenuItems: MenuProps['items'] = [
    { key: 'preset-save', label: '保存当前布局…' },
    ...(presetCatalog.length ? presetCatalog.map((entry) => ({
      key: `preset-apply:${entry.name}`,
      label: (
        <Space size={4}>
          <span>{entry.name}</span>
          <Button
            type="text"
            size="small"
            icon={<DeleteOutlined />}
            aria-label={`删除布局 ${entry.name}`}
            title="删除该布局"
            onClick={(event) => {
              event.stopPropagation(); // 删除点击不冒泡成所在项的「应用」
              setPresetCatalog(deletePreset(entry.name));
              // 2026-11-19 R37：删除成功要一声确认（菜单还开着，不像保存那样
              // 弹窗关闭即反馈），info 档带名字——与应用成功的 success 同款结构。
              notify(`已删除布局 ${entry.name}`);
            }}
          />
        </Space>
      ),
    })) : [{ key: 'preset-empty', disabled: true, label: '还没有保存的布局' }]),
  ];
  return (
        <div className="connection-list-controls">
          <Space size={8} wrap>
            {/* 无筛选时不渲染（云控制台惯例）——非常驻置灰占位。
                2.0.53：全站同一动作同一词——与资源中心 chips 行、空态引导统一为「清除全部筛选」 */}
            {hasActiveFilters ? (
              <Button
                icon={<ClearOutlined />}
                onClick={resetFilters}
              >
                清除全部筛选
              </Button>
            ) : null}
            {selectionCount ? (
              <Button
                type="text"
                icon={<ClearOutlined />}
                onClick={() => dispatchSelection({ type: 'CLEAR' })}
              >
                清空选择
              </Button>
            ) : null}
          </Space>
          <Space size={6} wrap className="connection-controls-cluster">
            {/* 二百七十八批（两板块统一设计）：控件行升默认 32px 档——与资源中心
                控件行同构（此前 size="small" 24px 造成跨页控件高度梯度）；弹层内
                重置类次级钮保留 small（按钮档位纪律：工具栏=默认/弹层次级=small）。
                2026-11-23 密度收口：五个文字钮占 ~500px，把查询行挤成第二行。
                密度/列/布局/导出/自动刷新改图标钮 + Tooltip（动作不变），
                控件组宽度降到 ~200px，1440/1280 查询与动作回到同一行。 */}
            <Tooltip title={`表格密度：${DENSITIES.find((item) => item.key === tablePrefs.density)?.label ?? '标准'}`}>
              <Dropdown
                trigger={['click']}
                menu={{
                  items: DENSITIES.map((density) => ({ key: density.key, label: density.label })),
                  selectable: true,
                  selectedKeys: [tablePrefs.density],
                  onClick: (info) => applyTableDensity(info.key as Density),
                }}
              >
                <Button icon={<ColumnHeightOutlined />} aria-label="表格密度" />
              </Dropdown>
            </Tooltip>
            <Popover
              trigger="click"
              placement="bottomRight"
              content={(
                <div className="connection-column-settings">
                  <Checkbox.Group
                    aria-label="表格列"
                    value={visibleColumnKeys}
                    onChange={(values) => toggleColumnVisibility(values as string[])}
                    options={tablePrefs.columns.map((column: any) => ({
                      label: column.title,
                      value: column.key,
                      // 冻结列（环境/连接名）不可隐藏：sticky 定位依赖列存在，也是行身份的最小集。
                      disabled: column.fixed === 'left',
                    }))}
                  />
                  <Button size="small" onClick={resetTablePrefs}>
                    重置列
                  </Button>
                  {tablePrefs.widths && Object.keys(tablePrefs.widths).length ? (
                    <Button size="small" onClick={resetColumnWidths}>
                      恢复默认列宽
                    </Button>
                  ) : null}
                </div>
              )}
            >
              <Tooltip title="列设置">
                <Button icon={<SettingOutlined />} aria-label="列设置" />
              </Tooltip>
            </Popover>
            {/* 2026-11-19 CMP R6-UI：「视图」聚合菜单（列布局 preset，救急出口）。
                打开时重读名册——另一个页签/手改 storage 后不渲染陈旧列表；
                应用动作经页面注入的 applyColumnPreset（readPreset→applyPreset→
                既有 tablePrefs.v2 落盘通道），本组件不碰列注册表。 */}
            <Dropdown
              trigger={['click']}
              onOpenChange={(open) => { if (open) setPresetCatalog(loadPresets()); }}
              menu={{
                items: presetMenuItems,
                onClick: (info) => {
                  if (info.key === 'preset-save') {
                    setPresetName('');
                    setPresetSaveOpen(true);
                    return;
                  }
                  if (info.key.startsWith('preset-apply:')) {
                    applyColumnPreset(info.key.slice('preset-apply:'.length));
                  }
                },
              }}
            >
              <Tooltip title="列布局视图">
                <Button icon={<LayoutOutlined />}>视图</Button>
              </Tooltip>
            </Dropdown>
            {/* 二百四十四批：表格域动作入列（与资源中心工具行同构）——导出族下拉
                （所见即所导：可见列 × 当前过滤集）+ 自动刷新档位（0=关不默认开）。 */}
            <Dropdown
              trigger={['click']}
              menu={{
                items: [
                  { key: 'csv', label: '导出 CSV' },
                  { key: 'json', label: '导出 JSON' },
                  { key: 'md', label: '导出 Markdown' },
                  { key: 'xlsx', label: '导出 XLSX' },
                  { type: 'divider' },
                  // 全部去重连接 → DBX 原生可直导；不是当前筛选页、不含密码。
                  // 生产行需超管授权（OAuth 自动完成）；仅测试环境是显式降级入口。
                  { key: 'dbx-config', label: 'DBX 连接配置（全部连接）' },
                  { key: 'dbx-config-test', label: 'DBX 连接配置（仅测试环境）' },
                ],
                onClick: (info) => {
                  if (info.key === 'dbx-config') {
                    exportDbxConfig();
                    return;
                  }
                  if (info.key === 'dbx-config-test') {
                    exportDbxConfig('non-production');
                    return;
                  }
                  exportTable(info.key as 'csv' | 'json' | 'md' | 'xlsx');
                },
              }}
            >
              <Tooltip title="导出表格">
                <Button icon={<DownloadOutlined />} aria-label="导出表格" />
              </Tooltip>
            </Dropdown>
            <Dropdown
              trigger={['click']}
              menu={{ items: [
                { key: '0', label: '关闭自动刷新' },
                { key: '10', label: '每 10 秒' },
                { key: '30', label: '每 30 秒' },
                { key: '60', label: '每 60 秒' },
              ], selectable: true, selectedKeys: [String(autoRefreshSec)],
                onClick: (info) => setAutoRefreshSec(Number(info.key)) }}
            >
              <Tooltip title={`自动刷新：${autoRefreshSec ? `每 ${autoRefreshSec} 秒` : '已关闭'}`}>
                <Button
                  icon={<ClockCircleOutlined />}
                  aria-label={`自动刷新${autoRefreshSec ? `：每 ${autoRefreshSec} 秒` : ''}`}
                  className={autoRefreshSec ? 'is-active' : undefined}
                >
                  {autoRefreshSec ? <span className="connection-controls-badge">{autoRefreshSec}s</span> : null}
                </Button>
              </Tooltip>
            </Dropdown>
            {/* 2.0.28：常规计数三处已有（KPI tooltip/分段器/底部分页器），此处只保留
                条件性的冻结态提示——常驻"共 N 条 · 第 x/y 页"是重复信息占地。 */}
            {selection.mode === 'FILTER_ALL' ? (
              <Typography.Text type="secondary">
                {frozenFilterChanged ? '已按原筛选冻结选择' : '已冻结筛选范围'}
              </Typography.Text>
            ) : null}
          </Space>
            {/* 2026-11-19 CMP R6-UI：保存布局的取名弹窗（antd 受控 Modal，css 净增 0）。
                空白名前置拦截（钮置灰），内核 savePreset 对空白名还会再拒收一次——双保险。 */}
            <Modal
              title="保存当前布局"
              open={presetSaveOpen}
              /* 2026-11-21 视觉小刀：窄视口/iframe 钳制（PageQuickPalette 同款）——
                  antd Modal 默认 520 固定宽在窄视口溢出 */
              width="min(520px, 100vw)"
              okText="保存"
              cancelText="取消"
              okButtonProps={{ disabled: !presetName.trim() }}
              onOk={saveCurrentPreset}
              onCancel={() => setPresetSaveOpen(false)}
            >
              <Input
                aria-label="布局名称"
                placeholder="布局名称（同名将覆盖）"
                value={presetName}
                onChange={(event) => setPresetName(event.target.value)}
                onPressEnter={() => { if (presetName.trim()) saveCurrentPreset(); }}
              />
            </Modal>
        </div>
  );
}
