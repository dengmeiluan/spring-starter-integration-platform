import React, { useEffect, useState } from 'react';
import {
  AutoComplete,
  Button,
  Checkbox,
  Drawer,
  Form,
  Input,
  InputNumber,
} from 'antd';
import DrawerFooter from '../components/DrawerFooter';
// 2026-11-19 R23b：反馈迁 notify 单源（useMessage→notify，文案不变）；R24（R11 复活）：
// 保存成功的 toast 附「打开」动作——保存→直接 window.open 新窗口验证，闭环不摆设。
import { notify } from '../components/NoticeHost';
import { useModalEnter } from '../hooks/useModalEnter';
import { useResizableDrawer } from '../hooks/useResizableDrawer';
import { createPlatformLink, updatePlatformLink } from '../api/infrastructure';
import type { InfrastructurePlatformLinkVO } from '../api/infrastructure';
import { ApiError } from '../api/request';
import { useAuthStore } from '../store/auth';
import {
  buildPlatformLinkSavePayload,
  platformLinkErrorText,
} from './platformLinksView';
import type { PlatformLinkFormValues } from './platformLinksView';

export interface PlatformLinkEditModalProps {
  open: boolean;
  /** null=新增；非 null=编辑该条目 */
  editing: InfrastructurePlatformLinkVO | null;
  /** 既有分组建议值（页面从列表数据去重得到） */
  existingGroups: string[];
  onCancel: () => void;
  onSaved: () => void;
}

// 常用环境建议值：与 platformLinkEnvironmentTone 的口径对齐；允许自由输入
const ENVIRONMENT_SUGGESTIONS = ['dev', 'qa', 'uat', 'prd'];

export default function PlatformLinkEditModal({
  open,
  editing,
  existingGroups,
  onCancel,
  onSaved,
}: PlatformLinkEditModalProps) {
  const [form] = Form.useForm<PlatformLinkFormValues>();
  const [submitting, setSubmitting] = useState(false);
  const sessionExpired = useAuthStore((state) => state.sessionExpired);
  // 勾选「清除已登记密码」时禁用并清空密码框——两者同填时 buildPlatformLinkSavePayload
  // 会静默丢弃新密码（clearSecret ? '' : ...），用户以为设置了新密码、保存后凭据被清空
  const clearSecretChecked = Form.useWatch('clearSecret', form) ?? false;
  useEffect(() => {
    if (clearSecretChecked) {
      form.setFieldValue('password', '');
    }
  }, [clearSecretChecked, form]);

  useEffect(() => {
    if (!open) {
      return;
    }
    // 先 resetFields 清掉上一次打开残留的校验红字（值由 setFieldsValue/resetFields 重置，
    // 校验态此前只在新增分支被清，编辑分支触发过校验失败后取消，红字会挂到下次打开）
    form.resetFields();
    if (editing) {
      form.setFieldsValue({
        platformGroup: editing.platformGroup,
        linkName: editing.linkName,
        environment: editing.environment,
        url: editing.url,
        account: editing.account ?? '',
        password: '',
        clearSecret: false,
        remark: editing.remark ?? '',
        sortNo: editing.sortNo,
      });
    }
  }, [open, editing, form]);

  const handleCancel = () => {
    // 提交在途不关弹窗：confirmLoading 只锁 OK，取消/遮罩/ESC 仍可关——关掉后用户失去
    // "保存中"锚点，与 ExportDrawer 的 exporting 锁口径对齐
    if (submitting) {
      return;
    }
    onCancel();
  };

  const handleOk = () => {
    if (sessionExpired) {
      notify('门户会话已失效，请回到门户重新进入本控制台', { tone: 'warning' });
      return;
    }
    form
      .validateFields()
      .then(async (values) => {
        const payload = buildPlatformLinkSavePayload(values);
        setSubmitting(true);
        try {
          if (editing) {
            await updatePlatformLink(editing.id, payload);
          } else {
            await createPlatformLink(payload);
          }
          // 2026-11-19 R24（R11 复活）：首个附动作 toast——保存成功直接给「打开」
          // 出口（window.open 新窗口验证刚存的地址），保存→验证真闭环，不是摆设。
          // url 已过必填+http/https 校验；仍按 VO 字段判空防御（空则按钮无害 no-op）。
          // noopener,noreferrer 与 PlatformLinkCard 的外链纪律同款。
          const savedUrl = (values.url || '').trim();
          notify('链接已保存', {
            tone: 'success',
            action: {
              label: '打开',
              onAction: () => {
                if (savedUrl) {
                  window.open(savedUrl, '_blank', 'noopener,noreferrer');
                }
              },
            },
          });
          onSaved();
        } catch (error) {
          const apiError = error instanceof ApiError ? error : null;
          notify(
            platformLinkErrorText(apiError?.domainCode ?? '', apiError?.message),
            { tone: 'warning' },
          );
        } finally {
          setSubmitting(false);
        }
      })
      .catch(() => {
        // 校验失败：antd 字段红字已呈现，rejection 在此消纳，避免 unhandledrejection 噪音
      });
  };

  // 2026-11-19：表单弹窗 Enter=提交（CMP R10，对标 ES 控制台法则 20）。
  // 字段校验闸沿用 handleOk 内的 validateFields——校验不过时 Enter 只触发红字、不发请求；
  // can 在这里只拦「提交在途」与「会话失效」两个同步态，不另造一套校验。
  const onFormKeyDown = useModalEnter({
    active: open,
    can: () => !submitting && !sessionExpired,
    onSubmit: handleOk,
  });

  // 抽屉宽度拖拽+记忆（与连接/资源/配置中心同一 hook）：默认宽仍是 min(640px,100vw)，
  // 拖宽松手写 localStorage（键已登记 prefsKeys），双击手柄恢复默认。
  const { drawerWidth, startDrawerResize, resetDrawerWidth }
    = useResizableDrawer('infra.platform-links.editDrawer.width.v1');

  return (
    // 2.0.53 全站 Modal=0 纪律的补漏（IAB 走查抓到）：平台链接新增/编辑此前仍是
    // 居中 Modal——8 字段纵向平铺在 720p 下 footer（保存主操作）完全出视口（实测
    // 截图 g2）。转右侧抽屉：body 全高、主操作常驻 footer。
    <Drawer
      rootClassName="infra-console-layer"
      title={editing ? `编辑平台链接：${editing.linkName}` : '新增平台链接'}
      open={open}
      onClose={handleCancel}
      width={drawerWidth ?? 'min(640px, 100vw)'}
      maskClosable={!submitting}
      keyboard={!submitting}
      footer={(
        <DrawerFooter>
          <Button disabled={submitting} onClick={handleCancel}>
            取消
          </Button>
          <Button type="primary" loading={submitting} onClick={handleOk}>
            {editing ? '保存' : '创建'}
          </Button>
        </DrawerFooter>
      )}
    >
      {/* 左缘拖拽手柄：与连接中心/资源中心/配置中心同款。样式由 detail-drawer.css 的
          `.infra-drawer-resize-handle`（absolute; left:0; height:100%; cursor:ew-resize）
          提供，ConsoleApp 全局引入，无需在本组件重复声明。双击恢复默认宽度。 */}
      <div
        className="infra-drawer-resize-handle"
        role="separator"
        aria-orientation="vertical"
        aria-label="拖拽调整抽屉宽度，双击恢复默认"
        title="拖拽调整抽屉宽度；双击恢复默认宽度"
        onMouseDown={startDrawerResize}
        onDoubleClick={resetDrawerWidth}
      />
      <Form
        form={form}
        layout="vertical"
        initialValues={{ sortNo: 0, clearSecret: false }}
        onKeyDown={onFormKeyDown}
      >
        <Form.Item
          name="platformGroup"
          label="平台分组"
          rules={[
            { required: true, message: '请填写平台分组，如 hermes / loki / sonar' },
            { max: 64, message: '平台分组不超过 64 字符' },
          ]}
        >
          <AutoComplete
            options={existingGroups.map((value) => ({ value }))}
            placeholder="如 hermes / loki / sonar；可输入新分组"
            filterOption={(input, option) =>
              (option?.value ?? '').toLowerCase().includes(input.toLowerCase())}
            /* 弹层随内容放宽（W-P2#3）：分组名可达 64 字符，等宽弹层（默认=触发框宽）会把
               长建议项截断且无 title——false=按内容自适应，与仓内 Select 同款范式 */
            popupMatchSelectWidth={false}
          />
        </Form.Item>
        <Form.Item
          name="linkName"
          label="条目名"
          rules={[
            { required: true, message: '请填写条目名' },
            { max: 128, message: '条目名不超过 128 字符' },
          ]}
        >
          <Input placeholder="如 Hermes 大盘-QA" />
        </Form.Item>
        <Form.Item
          name="environment"
          label="环境"
          rules={[{ max: 32, message: '环境不超过 32 字符' }]}
        >
          <AutoComplete
            options={ENVIRONMENT_SUGGESTIONS.map((value) => ({ value }))}
            placeholder="如 qa / uat / prd；无环境语义可留空"
            allowClear
            filterOption={(input, option) =>
              (option?.value ?? '').toLowerCase().includes(input.toLowerCase())}
            /* R159-P3：弹层随内容放宽——与同表单「平台分组」字段（上方）同口径：
               环境串可带后缀（qa-shard-01 这类自定义值），等宽弹层截断无 title */
            popupMatchSelectWidth={false}
          />
        </Form.Item>
        <Form.Item
          name="url"
          label="跳转地址"
          rules={[
            { required: true, message: '请填写跳转地址' },
            { max: 512, message: '跳转地址不超过 512 字符' },
            {
              validator: (_rule, value: string) => {
                const normalized = (value || '').trim().toLowerCase();
                // 空值交由 required 规则单独提示，避免与格式提示同时出现
                if (!normalized) {
                  return Promise.resolve();
                }
                if (normalized.startsWith('http://') || normalized.startsWith('https://')) {
                  return Promise.resolve();
                }
                return Promise.reject(new Error('跳转地址仅支持 http/https'));
              },
            },
          ]}
        >
          <Input placeholder="https://…（仅支持 http/https）" />
        </Form.Item>
        <Form.Item
          name="account"
          label="账号"
          rules={[{ max: 128, message: '账号不超过 128 字符' }]}
        >
          <Input placeholder="可留空（SSO 类平台无独立凭据）" autoComplete="off" />
        </Form.Item>
        <Form.Item
          name="password"
          label="密码"
          rules={[{ max: 256, message: '密码不超过 256 字符' }]}
        >
          <Input.Password
            placeholder={clearSecretChecked
              ? '已勾选清除已登记密码，新输入不会保存'
              : editing ? '留空则不修改密码' : '可留空（不登记凭据）'}
            autoComplete="new-password"
            disabled={clearSecretChecked}
          />
        </Form.Item>
        {editing?.hasSecret && (
          <Form.Item name="clearSecret" valuePropName="checked">
            <Checkbox>清除已登记的密码（保存后该条目无凭据）</Checkbox>
          </Form.Item>
        )}
        <Form.Item
          name="remark"
          label="备注"
          rules={[{ max: 512, message: '备注不超过 512 字符' }]}
        >
          <Input.TextArea rows={2} placeholder="如：只读账号，写操作走个人域账号" />
        </Form.Item>
        <Form.Item name="sortNo" label="组内排序号（小在前，0–99999）">
          <InputNumber min={0} max={99999} precision={0} style={{ width: 160 }} />
        </Form.Item>
      </Form>
    </Drawer>
  );
}
