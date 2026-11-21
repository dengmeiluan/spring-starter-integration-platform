import { useState } from 'react';
import { Alert, Button, Modal, Radio, Typography } from 'antd';
// 2026-11-21 P3 债清偿：三档宽度常量与档位解析抽到纯 .ts（copyDiagSize）——
// node 原生 runner 也能静态 import 直测，不再依赖 vitest 分支逃生门。
import { COPY_DIAG_WIDTHS, resolveCopyDiagSize, type CopyDiagSize } from './copyDiagSize';

/**
 * 221 批：复制诊断面板——把「剪贴板为什么写不进去」的取证放进用户的真实环境。
 *
 * 背景（2026-09-09 连续三轮复验）：独立/同构 iframe 环境复制链路全部健康，
 * 唯用户 IAB（内嵌 WebView）里「toast 成功但粘贴为空」——无头环境无法复现，
 * 且非安全上下文没有剪贴板读 API，唯一的数据源是用户手里的真实浏览器。
 * 面板运行一次全插桩复制，把每一步的状态直接显示出来（原生可选中复制），
 * 用户截图/粘贴回报即得决定性证据。
 */
interface ProbeStep {
  label: string;
  value: string;
  tone?: 'ok' | 'bad' | 'info';
}

/**
 * 诊断步骤键值行（R160 视觉分层，P0 tone 丢弃修复）：此前 label:value 纯文本塞
 * pre，ProbeStep.tone 采集后被丢弃——八步插桩里「哪步失败」全靠逐字读值猜。
 * 改为键值两段渲染：键=secondary 档、值=500 字重，tone 分色（ok=success /
 * bad=error / info·缺省=中性，色由 polish.css .infra-copy-diag-line[data-tone]
 * 单源定义）。行文本仍是 `${label}: ${value}` + 显式 \n 文本节点——原生选中
 * 复制的产物与原纯文本逐字一致（导出全文纯文本能力不变，取证人无感）。
 */
function ProbeStepLines({ steps }: { steps: readonly ProbeStep[] }) {
  return (
    <pre className="infra-copy-diag-report" aria-label="复制诊断步骤">
      {steps.map((step, index) => (
        <span key={`${step.label}-${index}`} className="infra-copy-diag-line" data-tone={step.tone ?? 'info'}>
          <span className="infra-copy-diag-key">{step.label}: </span>
          <span className="infra-copy-diag-val">{step.value}</span>
          {'\n'}
        </span>
      ))}
    </pre>
  );
}

/* R117 尾批：三档宽度（S=560 即原固定宽）。宽度档常量/解析已抽 copyDiagSize.ts。 */
const COPY_DIAG_SIZE_KEY = 'infra.app.copyDiagModal.size.v1';

function readStoredSize(): CopyDiagSize {
  try {
    return resolveCopyDiagSize(window.localStorage.getItem(COPY_DIAG_SIZE_KEY));
  } catch {
    /* 非浏览器环境/隐私模式：默认档 */
    return 'S';
  }
}

function probeEnv(): ProbeStep[] {
  return [
    { label: '安全上下文 isSecureContext', value: String(window.isSecureContext) },
    { label: 'clipboard API', value: String(typeof navigator.clipboard?.writeText === 'function' ? '存在' : '不存在') },
    { label: 'document.hasFocus()', value: String(document.hasFocus()) },
    { label: '当前焦点元素', value: document.activeElement?.tagName || '(无)' },
    { label: '顶层/嵌套', value: window.top === window.self ? '顶层打开' : 'iframe 嵌套' },
  ];
}

async function probeCopyRun(onStep: (step: ProbeStep) => void): Promise<void> {
  const probeValue = `复制诊断探针-${Date.now()}`;
  const ta = document.createElement('textarea');
  ta.value = probeValue;
  ta.style.cssText = 'position:fixed;left:-9999px;top:0;opacity:0';
  document.body.appendChild(ta);
  ta.select();
  onStep({ label: 'select() 后 textarea 选区', value: `${ta.selectionStart}→${ta.selectionEnd}（应 0→${probeValue.length}）`, tone: ta.selectionEnd === probeValue.length ? 'ok' : 'bad' });
  const sel = window.getSelection();
  onStep({ label: 'window.getSelection()', value: sel && sel.toString() ? `有选区「${sel.toString().slice(0, 24)}…」` : '空（关键嫌疑）', tone: sel && sel.toString() ? 'ok' : 'bad' });
  let ret: string;
  try {
    ret = String(document.execCommand('copy'));
  } catch (error) {
    ret = `抛错: ${(error as Error).message}`;
  }
  onStep({ label: "execCommand('copy') 返回值", value: ret, tone: ret === 'true' ? 'info' : 'bad' });
  onStep({ label: '执行后焦点元素', value: document.activeElement?.tagName || '(无)' });
  document.body.removeChild(ta);
  if (navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(probeValue);
      onStep({ label: 'clipboard.writeText', value: '成功', tone: 'ok' });
    } catch (error) {
      onStep({ label: 'clipboard.writeText', value: `被拒: ${(error as Error).name}`, tone: 'bad' });
    }
  }
  // 只读验证（可能不存在/被拒）——能读到才是 100% 实锤
  if (navigator.clipboard?.readText) {
    try {
      const back = await navigator.clipboard.readText();
      onStep({ label: 'clipboard.readText 回读', value: back === probeValue ? '一致——剪贴板写入真实成功' : `不一致「${back.slice(0, 24)}」`, tone: back === probeValue ? 'ok' : 'bad' });
    } catch (error) {
      onStep({ label: 'clipboard.readText 回读', value: `不可读: ${(error as Error).name}`, tone: 'info' });
    }
  }
  onStep({ label: 'UserAgent', value: navigator.userAgent, tone: 'info' });
}

export default function CopyDiagnosticsModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [envSteps] = useState<ProbeStep[]>(() => (open ? probeEnv() : []));
  const [runSteps, setRunSteps] = useState<ProbeStep[]>([]);
  const [running, setRunning] = useState(false);
  // R117 尾批：Modal 形态不适用 useResizableDrawer（左缘手柄 + 视口-鼠标算宽都是
  // Drawer 右贴几何专用），仓库也无 Modal 宽度记忆先例——最小诚实实现：S/M/L 三档
  // 切换钮 + localStorage 记忆（键已登记 prefsKeys），S=560 即原固定宽。
  const [size, setSize] = useState<CopyDiagSize>(readStoredSize);
  const changeSize = (next: CopyDiagSize) => {
    setSize(next);
    try {
      window.localStorage.setItem(COPY_DIAG_SIZE_KEY, next);
    } catch {
      /* 非浏览器环境/隐私模式：仅内存态 */
    }
  };

  const run = async () => {
    setRunning(true);
    setRunSteps([]);
    const acc: ProbeStep[] = [];
    const onStep = (step: ProbeStep) => {
      acc.push(step);
      setRunSteps([...acc]);
    };
    try {
      await probeCopyRun(onStep);
    } finally {
      setRunning(false);
    }
  };

  return (
    <Modal
      open={open}
      onCancel={onClose}
      title="复制通道诊断"
      footer={(
        <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
          <Radio.Group
            size="small"
            optionType="button"
            aria-label="弹窗宽度档位"
            value={size}
            onChange={(event) => changeSize(resolveCopyDiagSize(String(event.target.value ?? '')))}
            options={(Object.keys(COPY_DIAG_WIDTHS) as CopyDiagSize[]).map((key) => ({
              value: key,
              label: key,
            }))}
          />
          <div style={{ display: 'flex', gap: 8 }}>
            <Button onClick={onClose}>关闭</Button>
            <Button type="primary" loading={running} onClick={() => void run()}>
              运行复制诊断
            </Button>
          </div>
        </div>
      )}
      /* 窄视口/iframe 钳制（W-P2#4）：固定 560px 在 <560 视口溢出——min 形态与
         ManualCopyDrawer 的 min(520px,100vw) 同款纪律；R117 尾批起 560 为 S 档基准，
         M/L 档同样被 100vw 兜底 */
      width={`min(${COPY_DIAG_WIDTHS[size]}px, 100vw)`}
    >
      <Alert
        type="info"
        showIcon
        title="诊断只读不改：点「运行复制诊断」后把本页截图发给维护者即可"
        style={{ marginBottom: 12 }}
      />
      <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
        环境信息
      </Typography.Paragraph>
      <ProbeStepLines steps={envSteps} />
      {runSteps.length ? (
        <>
          <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
            插桩复制逐步状态
          </Typography.Paragraph>
          {/* 与原 reportText 同口径：环境信息 + 插桩步骤全文回显（截图取证一屏全量） */}
          <ProbeStepLines steps={[...envSteps, ...runSteps]} />
        </>
      ) : null}
    </Modal>
  );
}
