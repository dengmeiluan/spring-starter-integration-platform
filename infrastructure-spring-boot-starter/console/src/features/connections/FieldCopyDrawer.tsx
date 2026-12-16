import { Alert, Button, Checkbox } from 'antd';
import { ConsoleDrawer } from '../../components/ConsoleDrawer';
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
  return (
    <ConsoleDrawer
      rootClassName="infra-console-layer"
      storageKey="infra.connections.fieldCopyDrawer.width.v1"
      defaultWidth="min(520px, 100vw)"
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
        <>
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
        </>
      )}
    >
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
    </ConsoleDrawer>
  );
}
