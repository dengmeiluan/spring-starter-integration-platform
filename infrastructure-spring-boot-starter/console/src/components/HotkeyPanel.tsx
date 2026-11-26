import { Drawer, Tag, Typography } from 'antd';
import { HOTKEYS, HOTKEY_DOMAINS } from '../features/hotkeys';
import { useResizableDrawer } from '../hooks/useResizableDrawer';

/* 二百四十四批（质感工作流 #1）：键盘速查面板——? 键或头部 ? 钮唤起。
   只渲染 hotkeys.ts 登记表（单一事实源）；无弹窗纪律下用 Drawer
   （点遮罩/Esc 即关）。 */

export function HotkeyPanel({ open, onClose }: { open: boolean; onClose: () => void }) {
  // 2026-11-21 R117 尾批：抽屉宽度拖拽+记忆（ExportDrawer 同款三行接线；键已登记
  // prefsKeys）。默认仍 380；hook 全局钳位下限 420，拖窄诉求以默认宽为准。
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.app.hotkeyPanel.width.v1');
  return (
    <Drawer
      rootClassName="infra-console-layer"
      open={open}
      onClose={onClose}
      title="键盘速查"
      placement="right"
      /* 2026-11-21 视觉小刀：默认宽 100vw 钳——窄视口/iframe 下 380 固定宽溢出，
         与 FieldCopyDrawer 等四弹层的 min(…px, 100vw) 同款纪律 */
      width={drawerWidth ?? 'min(380px, 100vw)'}
      destroyOnHidden
    >
      {/* 左缘拖拽手柄：与 ExportDrawer/PlatformLinkEditModal 同款（样式由 detail-drawer.css
          的 .infra-drawer-resize-handle 提供，ConsoleApp 全局引入），双击恢复默认宽度。 */}
      <div
        className="infra-drawer-resize-handle"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖拽调整抽屉宽度，双击恢复默认"
        title="拖拽调整抽屉宽度；双击恢复默认宽度"
        onMouseDown={startDrawerResize}
        onDoubleClick={resetDrawerWidth}
      />
      {HOTKEY_DOMAINS.map((domain) => (
        <section key={domain} style={{ marginBottom: 16 }}>
          <Typography.Text type="secondary" style={{ fontSize: 11 }}>
            {domain}
          </Typography.Text>
          <div style={{ marginTop: 6 }}>
            {HOTKEYS.filter((entry) => entry.domain === domain).map((entry) => (
              <div
                key={entry.id}
                style={{ display: 'flex', alignItems: 'baseline', gap: 8, padding: '3px 0' }}
              >
                <Tag className="infra-kbd-hint" style={{ marginInlineEnd: 0, flex: '0 0 auto' }}>
                  {entry.keys}
                </Tag>
                <Typography.Text style={{ fontSize: 12 }}>{entry.label}</Typography.Text>
              </div>
            ))}
          </div>
        </section>
      ))}
      <Typography.Text type="secondary" style={{ fontSize: 11 }}>
        快捷键以 hotkeys.ts 登记表为准——面板里没有的就是不存在的。
      </Typography.Text>
    </Drawer>
  );
}

export default HotkeyPanel;
