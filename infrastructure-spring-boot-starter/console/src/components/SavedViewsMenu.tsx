import { Button, Dropdown, Input, Typography } from 'antd';
import type { SavedViewsState } from '../hooks/useSavedViews';
import { InlineLoading } from './console/InlineLoading';
import { confirmAction } from './confirmAction';

/**
 * 常用视图下拉菜单单源（2026-12-07 合并 ToolbarFilters 与 ResourceLocatorPage 两套手写菜单）。
 *
 * 应用在前、保存在底、删除管理收尾且统一经 confirmAction 确认；加载/失败/从未保存三态互斥。
 */
export interface SavedViewsMenuProps {
  views: SavedViewsState;
  size?: 'small' | 'middle';
  className?: string;
}

export function SavedViewsMenu({ views, size = 'small', className }: SavedViewsMenuProps) {
  const {
    savedViews,
    savedViewName,
    setSavedViewName,
    savingView,
    savedViewsLoading,
    savedViewsFailed,
    reloadSavedViews,
    applySavedView,
    removeSavedView,
    confirmSaveView,
  } = views;

  return (
    <Dropdown
      trigger={['click']}
      onOpenChange={(open) => {
        if (open) reloadSavedViews();
      }}
      menu={{
        items: [
          ...savedViews.map((view) => ({
            key: `apply:${view.id}`,
            label: view.name,
          })),
          ...(savedViews.length ? [{ type: 'divider' as const }] : []),
          ...(savedViews.length ? [{
            key: 'delete-group-label',
            type: 'group' as const,
            label: '管理视图',
            children: savedViews.map((view) => ({
              key: `delete:${view.id}`,
              label: `删除：${view.name}`,
              onClick: () => {
                void confirmAction({
                  title: '删除常用视图',
                  content: `确定删除「${view.name}」？删除后无法从界面恢复。`,
                  okText: '删除',
                  danger: true,
                  focusCancel: true,
                  onConfirm: () => removeSavedView(view),
                });
              },
            })),
          }] : []),
        ],
        onClick: ({ key }: { key: string }) => {
          const view = savedViews.find((item) => `apply:${item.id}` === key);
          if (view) applySavedView(view);
        },
      }}
      popupRender={(menu) => (
        <div className="infra-saved-view-menu">
          {savedViewsLoading ? (
            <InlineLoading className="infra-saved-view-menu-loading" text="视图列表加载中…" />
          ) : savedViewsFailed ? (
            <Typography.Text type="secondary" className="infra-saved-view-menu-hint">
              视图列表加载失败（接口暂不可用）——不是没有保存过，可关闭后重开重试
            </Typography.Text>
          ) : !savedViews.length ? (
            <Typography.Text type="secondary" className="infra-saved-view-menu-hint">
              还没有保存过视图：设置筛选后在下方命名保存，下次一键恢复
            </Typography.Text>
          ) : null}
          {menu}
          <div className="infra-saved-view-menu-foot">
            <Input
              size="small"
              aria-label="视图名称"
              placeholder="视图名称"
              value={savedViewName}
              maxLength={128}
              onChange={(event) => setSavedViewName(event.target.value)}
              onPressEnter={confirmSaveView}
            />
            <Button
              size="small"
              type="primary"
              loading={savingView}
              disabled={!savedViewName.trim()}
              onClick={confirmSaveView}
            >
              存为视图
            </Button>
          </div>
        </div>
      )}
    >
      <Button size={size} className={className} aria-label="常用视图">
        常用视图
      </Button>
    </Dropdown>
  );
}

export default SavedViewsMenu;
