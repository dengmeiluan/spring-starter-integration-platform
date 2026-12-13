import { Button, Modal, Popconfirm } from 'antd';
import type { ButtonProps } from 'antd';
import { useState } from 'react';
import type { ReactNode } from 'react';
import { useAuthStore } from '../store/auth';

/**
 * 二次确认的唯一实现（2026-12-07 收敛同职责多实现）。
 *
 * 此前全站散落 `Modal.confirm`（6 处）与 `Popconfirm`（6 处）：取消文案、危险色、
 * 默认焦点、在途锁（导出期间 ESC/遮罩能关掉确认框而任务在后台继续）各写各的。
 * 现在只保留两种形态，且**只有本文件**允许直接触碰 antd 的确认原语
 * （tests/confirmActionContract.test.ts 守护）：
 *
 * - {@link confirmAction}：命令式居中确认框（不锚定在某个按钮上：关闭进度窗、轮换/撤销密钥、
 *   导出生产只读凭据等），返回 `Promise<boolean>`。
 * - {@link ConfirmButton}：锚定在触发按钮旁的气泡确认（导出整组、删除平台链接、重扫来源等）。
 *
 * <h3>主题</h3>
 * 沿用既有调用的静态 `Modal.confirm`：控制台暗色走 `[data-theme='dark']` 的 CSS 变量级联
 * （styles/antd-dark-vars.css），静态弹层挂在 body 下同样被级联覆盖，与迁移前渲染一致。
 * 确认层类名（`.ant-modal-confirm` / `.ant-popover-confirm`）也保持不变——
 * hooks/useModalEnter 的「确认层在场让路」探测依赖它们。
 */
export interface ConfirmActionOptions {
  /** 确认框标题，如「撤销「xxx」？」。 */
  title: ReactNode;
  /** 正文：后果说明（字符串或富内容）。 */
  content?: ReactNode;
  /** 确认钮文案（动词，与动作同名：「撤销」「轮换」「关闭弹窗」）。 */
  okText: string;
  /** 取消钮文案，缺省「取消」。 */
  cancelText?: string;
  /** 确认钮是否危险色（不可逆/高风险动作）。 */
  danger?: boolean;
  /**
   * 默认焦点落「取消」：antd 默认聚焦确认钮，打开后顺手回车就会执行——
   * 不可逆/改一圈客户端配置这类动作必须置 true。
   */
  focusCancel?: boolean;
  /**
   * 可选：在确认框**内**执行动作。确认钮进 loading，在途期间锁住取消/ESC/遮罩
   * （防「框关了、任务还在后台跑、用户失去在途锚点」），完成后关闭并 resolve `true`。
   * 抛错时确认框保持打开并解锁（与 antd onOk 拒绝语义一致），错误继续上抛。
   * 不传时确认即关闭，由调用方在 `await` 之后自行执行。
   */
  onConfirm?: () => unknown;
}

/**
 * 命令式二次确认：用户点确认 resolve `true`，取消/ESC/遮罩 resolve `false`。
 *
 * ```ts
 * if (await confirmAction({ title: '关闭进度弹窗？', okText: '关闭弹窗' })) { ... }
 * ```
 */
export function confirmAction({
  title,
  content,
  okText,
  cancelText = '取消',
  danger = false,
  focusCancel = false,
  onConfirm,
}: ConfirmActionOptions): Promise<boolean> {
  return new Promise<boolean>((resolve) => {
    const instance = Modal.confirm({
      title,
      content,
      okText,
      cancelText,
      okButtonProps: danger ? { danger: true } : undefined,
      autoFocusButton: focusCancel ? 'cancel' : 'ok',
      onOk: () => {
        if (!onConfirm) {
          resolve(true);
          return undefined;
        }
        // Modal.confirm 的 props 在调用时快照，在途锁必须经 instance.update 翻转。
        const lock = (locked: boolean) => instance.update({
          cancelButtonProps: { disabled: locked },
          maskClosable: !locked,
          keyboard: !locked,
        });
        lock(true);
        // 返回 Promise：确认钮自动进 loading，且 resolve 前不自动关闭。
        return Promise.resolve()
          .then(onConfirm)
          .then(
            () => {
              resolve(true);
            },
            (error: unknown) => {
              lock(false);
              throw error;
            },
          );
      },
      onCancel: () => {
        resolve(false);
      },
    });
  });
}

/** {@link ConfirmButton} 的入参：按钮外观沿用 antd ButtonProps，确认层字段带 confirm 前缀。 */
export interface ConfirmButtonProps extends Omit<ButtonProps, 'onClick' | 'title'> {
  /** 气泡确认标题。 */
  confirmTitle: ReactNode;
  /** 气泡确认正文（后果说明）。 */
  confirmDescription?: ReactNode;
  /** 确认钮文案。 */
  okText: string;
  /** 取消钮文案，缺省「取消」。 */
  cancelText?: string;
  /** 确认钮危险色（与按钮自身的 `danger` 外观独立）。 */
  confirmDanger?: boolean;
  /**
   * 确认后执行；返回 Promise 时确认钮与触发钮一起进 loading，
   * 且气泡在 resolve 前不关闭（慢网下不会「秒关、零反馈、连点打出第二个请求」）。
   */
  onConfirm: () => unknown;
  /** 跳过确认直接执行（如「当前无已选项、替换无损」时）。 */
  skipConfirm?: boolean;
  /** 按钮原生 title（悬停提示）。 */
  title?: string;
  /**
   * 权限门：无权限时不渲染——与 components/PermissionButton 同一判据
   * （permissions.includes，selector 返回原始布尔值以触发重渲染）。
   */
  permission?: string;
}

/**
 * 锚定在按钮旁的气泡二次确认（antd Popconfirm 的唯一接线处）。
 */
export function ConfirmButton({
  confirmTitle,
  confirmDescription,
  okText,
  cancelText = '取消',
  confirmDanger = false,
  onConfirm,
  skipConfirm = false,
  permission,
  loading,
  disabled,
  ...buttonProps
}: ConfirmButtonProps) {
  const [pending, setPending] = useState(false);
  const permitted = useAuthStore((state) => (permission ? state.permissions.includes(permission) : true));
  if (!permitted) {
    return null;
  }
  const run = () => {
    const result = onConfirm();
    if (result && typeof (result as PromiseLike<unknown>).then === 'function') {
      setPending(true);
      return Promise.resolve(result).finally(() => setPending(false));
    }
    return undefined;
  };
  const busy = Boolean(loading) || pending;
  const button = (
    <Button
      {...buttonProps}
      disabled={disabled}
      loading={busy}
      onClick={skipConfirm ? () => { void run(); } : undefined}
    />
  );
  if (skipConfirm) {
    return button;
  }
  return (
    <Popconfirm
      title={confirmTitle}
      description={confirmDescription}
      okText={okText}
      cancelText={cancelText}
      okButtonProps={{ danger: confirmDanger, loading: busy }}
      disabled={Boolean(disabled) || busy}
      onConfirm={run}
    >
      {button}
    </Popconfirm>
  );
}
