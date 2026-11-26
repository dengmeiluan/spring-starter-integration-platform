import { Alert, Button, Checkbox, Drawer } from 'antd';
import { DrawerFooter } from '../../components/DrawerFooter';
import { useResizableDrawer } from '../../hooks/useResizableDrawer';
/* eslint-disable @typescript-eslint/no-explicit-any */
// Plan2-E1 壳瘦身：复制所选字段抽屉，自 ConnectionsPage 拆出。
type ConnectionCopyField = any;

export interface FieldCopyDrawerProps {
  CONNECTION_COPY_FIELD_OPTIONS: Array<{ value: string; label: string }>;
  copySafeFields: (targetRecords: any[], fields?: ConnectionCopyField[]) => Promise<void>;
  fieldCopyFields: string[];
  fieldCopyOpen: boolean;
  fieldCopyRecords: any[];
  setFieldCopyFields: (v: any) => void;
  setFieldCopyOpen: (v: boolean) => void;
  setFieldCopyRecords: (v: any) => void;
  /** 复制在途（大批量写剪贴板可感知）——主钮 loading 防双击双复制 */
  copyingFields?: boolean;
}

export function FieldCopyDrawer(props: FieldCopyDrawerProps) {
  const {
    CONNECTION_COPY_FIELD_OPTIONS, copySafeFields, fieldCopyFields,
    fieldCopyOpen, fieldCopyRecords, setFieldCopyFields, setFieldCopyOpen,
    setFieldCopyRecords, copyingFields,
  } = props;
  // 2026-11-21 R117 尾批：抽屉宽度拖拽+记忆（ExportDrawer 同款三行接线；键已登记 prefsKeys）
  const { drawerWidth, startDrawerResize, resetDrawerWidth } = useResizableDrawer('infra.connections.fieldCopyDrawer.width.v1');
  return (
    <>
        <Drawer
      rootClassName="infra-console-layer"
          width={drawerWidth ?? 'min(520px, 100vw)'}
          title="复制所选字段"
          open={fieldCopyOpen}
          onClose={() => {
            if (copyingFields) {
              return;
            }
            setFieldCopyOpen(false);
            setFieldCopyRecords([]);
          }}
          footer={(
            <DrawerFooter>
              {/* 间距/锁口径归 DrawerFooter（gap8）与 copyingFields 单点——此前内联
                  marginLeft:8 与 footer gap 叠成 16px、复制在途可双击双复制 */}
              <Button disabled={copyingFields} onClick={() => { setFieldCopyOpen(false); setFieldCopyRecords([]); }}>
                取消
              </Button>
              <Button
                type="primary"
                loading={copyingFields}
                disabled={!fieldCopyFields.length || !fieldCopyRecords.length}
                onClick={() => void copySafeFields(fieldCopyRecords, fieldCopyFields)}
              >
                复制到剪贴板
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
          <div className="connection-field-copy-dialog">
            <Alert
              type="info"
              showIcon
              title={`已选择 ${fieldCopyRecords.length} 条连接`}
              description="选择一个字段时按单列复制；选择多个字段时输出带表头的制表符文本，可直接粘贴到表格工具。仅包含当前列表已展示的安全字段。"
            />
            <Checkbox.Group
              aria-label="选择要复制的安全字段"
              className="connection-field-copy-options"
              options={CONNECTION_COPY_FIELD_OPTIONS}
              value={fieldCopyFields}
              onChange={(values: ConnectionCopyField[]) => setFieldCopyFields(values as ConnectionCopyField[])}
            />
          </div>
        </Drawer>
    </>
  );
}
