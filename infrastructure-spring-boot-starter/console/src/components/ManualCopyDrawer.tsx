import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Drawer, Typography } from 'antd';
import DrawerFooter from './DrawerFooter';
import CopyDiagnosticsModal from './CopyDiagnosticsModal';
import { useResizableDrawer } from '../hooks/useResizableDrawer';
import { copyWithManualFallback, useManualCopyStore } from '../utils/manualCopy';

/**
 * 手动复制兜底抽屉（全站唯一实例挂在 ConsoleApp）：自动复制被浏览器拒绝时，
 * 把内容放进只读 textarea 并全选聚焦——用户直接 Ctrl+C（Mac ⌘C）完成复制。
 * 每次打开（含失败重试复开）都重新全选，防上次 ESC 关闭后焦点/选区残留。
 */
export default function ManualCopyDrawer() {
  const open = useManualCopyStore((s) => s.open);
  const value = useManualCopyStore((s) => s.value);
  const label = useManualCopyStore((s) => s.label);
  const closeManualCopy = useManualCopyStore((s) => s.closeManualCopy);
  const textareaRef = useRef<HTMLTextAreaElement | null>(null);
  const [diagOpen, setDiagOpen] = useState(false);
  // 2026-11-21 R117 尾批：抽屉宽度拖拽+记忆（ExportDrawer 同款三行接线；键已登记 prefsKeys）
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.app.manualCopyDrawer.width.v1');

  // 打开动效完成后 rc-drawer 会把焦点塞给面板容器 DIV 且可能在数帧内多次发生
  // （嵌套抽屉实测：rAF 与打开完成回调的单次 select 都被顶掉，selectedLen=0）——
  // 轮询夺回：直到 textarea 持焦且全选，或超时让位（用户已手动点击，onFocus 兜底）。
  useEffect(() => {
    if (!open) {
      return;
    }
    let attempts = 0;
    let timer: ReturnType<typeof setTimeout>;
    const selectAll = () => {
      const node = textareaRef.current;
      if (!node) {
        return;
      }
      node.focus();
      node.select();
      attempts += 1;
      if (document.activeElement === node || attempts >= 12) {
        return;
      }
      timer = setTimeout(selectAll, 100);
    };
    timer = setTimeout(selectAll, 60);
    return () => clearTimeout(timer);
  }, [open, value]);

  // 重试走统一链路：环境恢复（如获得焦点）后 execCommand 可成功，成功即整抽屉关闭；
  // 仍失败时抽屉本就开着（重复 open 不重触发全选 effect）——直接重新全选兜住。
  // 216 批：copied-unverified 同样算成功关抽屉（乐观路径已写入，摘要 toast 可核对）
  const retry = async () => {
    const outcome = await copyWithManualFallback(value, label);
    if (outcome !== 'manual') {
      closeManualCopy();
      return;
    }
    const node = textareaRef.current;
    if (node) {
      node.focus();
      node.select();
    }
  };

  return (
    <Drawer
      rootClassName="infra-console-layer"
      open={open}
      onClose={closeManualCopy}
      title={`${label}——手动复制`}
      // 窄视口/iframe 钳制：与五抽屉同款纪律（ExportDrawer 教训——固定 px 溢出横向滚动）
      width={drawerWidth ?? 'min(520px, 100vw)'}
      footer={(
        <DrawerFooter>
          <Button onClick={() => void retry()}>
            重新全选
          </Button>
          <Button type="primary" onClick={closeManualCopy}>
            完成
          </Button>
        </DrawerFooter>
      )}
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
        <Alert
          type="info"
        showIcon
        title="浏览器限制了自动复制"
        description="内容已为你全选：直接按 Ctrl+C（Mac 为 ⌘C）即可复制。"
      />
      <Typography.Paragraph type="secondary" className="infra-manual-copy-meta">
        {label} · {value.length} 字符
        {/* 221 批：假成功场景（toast 成功但粘贴空）一键自证——全插桩复制逐步状态，
            用户在真实环境截图回报即得决定性证据 */}
        <Button type="link" size="small" onClick={() => setDiagOpen(true)}>
          复制仍不成功？运行复制诊断
        </Button>
      </Typography.Paragraph>
      <textarea
        ref={textareaRef}
        className="infra-manual-copy-text"
        readOnly
        value={value}
        aria-label={`待复制内容：${label}`}
        onFocus={(event) => event.currentTarget.select()}
      />
      <CopyDiagnosticsModal open={diagOpen} onClose={() => setDiagOpen(false)} />
    </Drawer>
  );
}
