import { Typography } from 'antd';
import { displayHotkeyKeys, HOTKEYS, HOTKEY_DOMAINS } from '../features/hotkeys';
import { ConsoleDrawer } from './ConsoleDrawer';
import { SemanticTag } from './SemanticTag';

/* 二百四十四批（质感工作流 #1）：键盘速查面板——? 键或头部 ? 钮唤起。
   只渲染 hotkeys.ts 登记表（单一事实源）；统一走 ConsoleDrawer。 */

export function HotkeyPanel({ open, onClose }: { open: boolean; onClose: () => void }) {
  return (
    <ConsoleDrawer
      open={open}
      onClose={onClose}
      title="键盘速查"
      storageKey="infra.app.hotkeyPanel.width.v1"
      defaultWidth="min(380px, 100vw)"
      destroyOnHidden
    >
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
                <SemanticTag tone="neutral" className="infra-kbd-hint" style={{ marginInlineEnd: 0, flex: '0 0 auto' }}>
                  {displayHotkeyKeys(entry.keys)}
                </SemanticTag>
                <Typography.Text style={{ fontSize: 12 }}>{entry.label}</Typography.Text>
              </div>
            ))}
          </div>
        </section>
      ))}
      <Typography.Text type="secondary" style={{ fontSize: 11 }}>
        快捷键以 hotkeys.ts 登记表为准——面板里没有的就是不存在的。
      </Typography.Text>
    </ConsoleDrawer>
  );
}

export default HotkeyPanel;
