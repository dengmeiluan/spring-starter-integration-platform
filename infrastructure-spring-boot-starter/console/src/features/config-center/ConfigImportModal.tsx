/*
 * 批量导入弹窗（2026-11-22 整组导入闭环）：本地文件 → 逐份受控发布。
 *
 * <h3>定位：与整组克隆（ConfigCenterPage 克隆 Modal）的分工</h3>
 * 克隆的宾语是**服务端已有的一组配置**（源环境现场 fetch），导入的宾语是**用户本地
 * 文件**（file input 读文本）——两者共享同一发布纪律（探测基准 → CREATE/CAS 双路 →
 * 并发 ≤3 → N/M+失败清单，失败不中断），但守卫面不同：导入多了「校验门 / 512K 上限 /
 * 脱敏导出件嗅探」三道闸（本地文件没人替它把过关），克隆多了「源内容脱敏禁克隆」。
 * 判据全部在纯函数 configImport.ts（有单测），本组件只做接线与呈现。
 *
 * <h3>三段式（对照克隆 Modal）</h3>
 * ① 目标 ns + group 覆写：ns Select 判例三件套（showSearch / 弹层放宽 / option 原生
 *    title），public 与生产目标置灰（克隆/蓝本/新建同一判据——红线不容两种入口强度）；
 * ② 清单预览：每行 = 文件名 → dataId（文件名去扩展名预填，可编辑）+ 嗅探 format +
 *    大小 + 探测结论（新建 / 已存在→默认勾「跳过」，取消勾选=带乐观锁覆盖）；
 * ③ 执行：并发 ≤3（runConcurrencyPool，groupExport 共用落点）逐份 publish——新建走
 *    CREATE 哨兵、覆盖走探测时存的 ETag 做 CAS；进度 N/M + 失败清单（原因分类），
 *    结束汇总「成功 N / 跳过 M / 失败 K」+ 失败清单可复制。
 *
 * <h3>探测与基准（克隆 runCloneGroup 同款纪律）</h3>
 * 每份文件发布前现场 getConfigContent（suppressGlobalError——全新 ns 的主用例每份
 * 404，逐份弹全局 toast 是风暴，失败语义由本弹窗清单承担）：200 → 已存在 +
 * baseMd5=ETag；404/CONFIG_NOT_FOUND → 新建（CREATE 哨兵）；**其余失败 → 该行标红
 * 禁发**——catch 吞一切错误把「读取失败」当「不存在」，CREATE 哨兵会跳过 CAS 无锁
 * 覆盖目标既有内容（克隆终审 P1 同裁决）。200 但无 ETag 的旧网关：覆盖路径没有基准，
 * 该行只能跳过（Checkbox 置灰），绝不无锁直发。
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { Button, Checkbox, Input, Modal, Select, Space, Tooltip, Typography } from 'antd';
import {
  getConfigContent,
  isConfigNotFound,
  isMaskedConfigWriteForbidden,
  isProductionPublishForbidden,
  isPublicWriteForbidden,
  isPublishConflict,
  publishConfig,
  type ConfigNamespace,
} from '../../api/configCenter';
import { notify } from '../../components/notice';
import { consolePrefsStorage } from '../../store/consolePrefs.ts';
import { copyWithToast } from '../../utils/manualCopy';
import { isPublicNamespaceShape } from './configPublishFlow';
import { runConcurrencyPool, GROUP_EXPORT_POOL_CONCURRENCY } from './groupExport';
import {
  IMPORT_MAX_FILES,
  IMPORT_MAX_ARCHIVE_BYTES,
  filenameToDataId,
  importBlockReason,
  importFailureText,
  importRowAction,
  parseConfigImportZip,
  sniffImportFormat,
  type ImportFailureKind,
} from './configImport';

/*
 * 2026-11-22 固定 maxHeight 补「展开」出口（姊妹漏修）：清单预览 maxHeight 260（≈6 行）
 * 此前只能内滚——单轮上限 50 份的长清单逐行核对 dataId/探测结论要一直拖滚动条。
 * 收起 260（既有密度不变）/ 展开 70vh（抽屉两处展开出口同裁决：弹层自身不滚动，
 * 70vh 上限防把执行按钮挤出视口）。**偏好持久化**（'1'/'0' 载荷，键已登记 prefsKeys）：
 * 弹窗本体是即开即走的会话态（克隆 Modal 同纪律），但清单展开是「发布前怎么核对」的
 * 工作偏好——与 editDiffExpanded/contentIssuesExpanded 同一语言，跨会话成立；
 * palette/克隆清单两处「一次性动作」弹窗的会话态展开不在此口径（见 prefsKeys 判例注释）。
 */
const IMPORT_PREVIEW_EXPANDED_PREF_KEY = 'infra.config.importPreviewExpanded.v1';
const IMPORT_PREVIEW_MAX_COLLAPSED = 260;
const IMPORT_PREVIEW_MAX_EXPANDED = '70vh';

/** 清单的一行：本地文件 + 探测/执行状态。 */
interface ImportRow {
  key: string;
  fileName: string;
  sizeBytes: number;
  content: string;
  /** 文件名去扩展名预填，可编辑；为空 = 该行不可发。 */
  dataId: string;
  format: string;
  /** 选文件时的静态禁发原因（校验 error / 超 512K / 脱敏导出件 / 读失败 / 撞名）；null=可发。 */
  blockReason: string | null;
  /** 目标 ns 探测结论；pending=待探测（dataId 改动后回到 pending）。 */
  probe: 'pending' | 'probing' | 'absent' | 'exists' | 'probe-failed';
  /** 探测拿到的 ETag（=目标当前内容 md5）；覆盖路径的 CAS 基准。 */
  baseMd5: string | null;
  /** 已存在行的「跳过」勾选（默认勾选——覆盖是显式动作不是默认动作）。 */
  skipExists: boolean;
  /** 执行终态；waiting=尚未轮到/未开始。 */
  status: 'waiting' | 'published' | 'skipped' | 'failed';
  /** status=failed 时的原因文案。 */
  failure: string | null;
}

/** 执行进度（克隆 cloneProgress 同形态，另加 skipped 计数）。 */
interface ImportProgress {
  done: number;
  ok: number;
  skipped: number;
  failures: Array<{ dataId: string; fileName: string; reason: string }>;
}

export default function ConfigImportModal({
  open,
  onClose,
  namespaces,
  defaultNamespaceId,
  defaultGroup,
  onPublished,
}: {
  open: boolean;
  onClose: () => void;
  namespaces: ConfigNamespace[];
  /** 打开时预选的目标命名空间（当前页 ns）。 */
  defaultNamespaceId: string | null;
  /** group 覆写预填（当前页分组）；空串 = public 分组（后端 group 可空形态）。 */
  defaultGroup: string | null;
  /** 至少一份发布成功后的回调（页面刷新列表与命名空间计数）。 */
  onPublished: () => void;
}) {
  const [targetNs, setTargetNs] = useState<string | null>(null);
  const [groupOverride, setGroupOverride] = useState('');
  const [rows, setRows] = useState<ImportRow[]>([]);
  const [running, setRunning] = useState(false);
  const [progress, setProgress] = useState<ImportProgress | null>(null);
  /** 清单预览展开态（2026-11-22，见 IMPORT_PREVIEW_EXPANDED_PREF_KEY 注释；惰性读一次，不随 open 重置——偏好跨会话）。 */
  const [previewExpanded, setPreviewExpanded] = useState(
    () => consolePrefsStorage.getItem(IMPORT_PREVIEW_EXPANDED_PREF_KEY) === '1',
  );
  const togglePreviewExpanded = useCallback(() => {
    setPreviewExpanded((current) => {
      consolePrefsStorage.setItem(IMPORT_PREVIEW_EXPANDED_PREF_KEY, !current ? '1' : '0');
      return !current;
    });
  }, []);

  /*
   * 打开即重置（克隆 Modal 同款会话态纪律：即开即走，不跨会话残留）。
   * targetNs 预选当前 ns、group 预填当前分组——「导入到正在看的环境/分组」是主用例。
   */
  useEffect(() => {
    if (open) {
      setTargetNs(defaultNamespaceId);
      setGroupOverride(defaultGroup ?? '');
      setRows([]);
      setProgress(null);
      setRunning(false);
      scopeRef.current = null;
      probingKeysRef.current = new Set();
    }
  }, [open, defaultNamespaceId, defaultGroup]);

  /*
   * 文件选择：截前 IMPORT_MAX_FILES 份（超出如实提示），逐份读文本或 ZIP 归档 → dataId 预填 +
   * format 嗅探 + 行级禁发门（configImport.importBlockReason）。同 dataId 撞名后行
   * 禁发（两份文件发同一个 dataId，后发的会盖掉先发的——批量里必须显式拦）。
   */
  const handleFiles = useCallback(async (files: FileList | null) => {
    if (!files || files.length === 0) {
      return;
    }
    const picked = Array.from(files);
    const overflow = picked.length - IMPORT_MAX_FILES;
    const batch = picked.slice(0, IMPORT_MAX_FILES);
    const next: ImportRow[] = [];
    const seenDataIds = new Set<string>();
    const appendRow = (fileName: string, sizeBytes: number, content: string, dataId: string, format: string, masked = false, readError: string | null = null) => {
      let blockReason: string | null = readError ?? (masked
        ? '脱敏导出件（manifest 标记 masked），禁止回灌发布——掩码不是真实配置'
        : null);
      if (!dataId) {
        blockReason = '文件名解析不出 dataId';
      }
      if (!blockReason) {
        blockReason = importBlockReason({ content, format, sizeBytes });
      }
      if (!blockReason && seenDataIds.has(dataId)) {
        blockReason = '与其它文件预填出相同 dataId——逐份改开后再导入';
      }
      seenDataIds.add(dataId);
      next.push({
        key: `${fileName}:${sizeBytes}:${next.length}`,
        fileName,
        sizeBytes,
        content,
        dataId,
        format,
        blockReason,
        probe: 'pending',
        baseMd5: null,
        skipExists: true,
        status: 'waiting',
        failure: null,
      });
    };
    for (const file of batch) {
      if (file.name.toLowerCase().endsWith('.zip')) {
        if (file.size > IMPORT_MAX_ARCHIVE_BYTES) {
          notify(`ZIP 压缩包超过 ${Math.round(IMPORT_MAX_ARCHIVE_BYTES / 1024)}K 上限`, { tone: 'error' });
          continue;
        }
        try {
          const archiveRows = parseConfigImportZip(new Uint8Array(await file.arrayBuffer()));
          archiveRows.forEach((row) => appendRow(row.fileName, row.sizeBytes, row.content, row.dataId, row.format, row.masked));
        } catch (error) {
          notify(error instanceof Error ? error.message : 'ZIP 压缩包导入失败', { tone: 'error' });
        }
        continue;
      }
      let content = '';
      let blockReason: string | null = null;
      try {
        content = await file.text();
      } catch {
        blockReason = '文件读取失败（可能已被移动或无权限）';
      }
      const dataId = filenameToDataId(file.name);
      const format = sniffImportFormat(file.name, content);
      appendRow(file.name, file.size, content, dataId, format, false, blockReason);
    }
    setRows(next);
    setProgress(null);
    if (overflow > 0) {
      notify(`已选 ${picked.length} 份，单轮上限 ${IMPORT_MAX_FILES} 份——仅收录前 ${IMPORT_MAX_FILES} 份（整组克隆同纪律）`, { tone: 'warning' });
    }
  }, []);

  /*
   * 探测调度：目标坐标（ns+group）或任一行回到 pending 时，对 pending 行并发 ≤3 逐份
   * getConfigContent。三道竞态守卫：
   * ① scopeRef 记上次探测坐标——ns/group 换过则全部结论作废回 pending 重探（含在途
   *    probing 行，与 dataId 改动同守卫口径）；探测闭包捕获发起时 scope，落地前与
   *    scopeRef.current 比对——不等则丢弃并回 pending（在途返回的是旧坐标结论，落地
   *    新坐标行就是拿旧环境探出来的 ETag 去发布）；
   * ② probingKeysRef 记在途行——effect 因 rows 引用变化重入时，不重复探测同一行
   *    （StrictMode 双挂载同防）；行 key 在探测返回时自删，丢弃路径的 setRows 换引用
   *    重入 effect，新坐标重探由此接续；
   * ③ 落地前校验 item.probe==='probing'——dataId 改动把行重置回 pending 后，旧探测
   *    结果不落地（那是旧 dataId 的结论）。
   * 200 → 已存在 + baseMd5=ETag；404 → 新建；其余 → 该行标红（绝不把「读取失败」当
   * 「不存在」——克隆终审 P1 同裁决）。
   */
  const scopeRef = useRef<string | null>(null);
  const probingKeysRef = useRef<Set<string>>(new Set());
  useEffect(() => {
    if (!open || !targetNs || running) {
      return;
    }
    const group = groupOverride.trim();
    const scope = `${targetNs}\u0000${group}`;
    if (scopeRef.current !== scope) {
      scopeRef.current = scope;
      setRows((prev) => prev.map((row) => (
        row.probe === 'pending' ? row : { ...row, probe: 'pending', baseMd5: null }
      )));
      return;
    }
    const pending = rows.filter((row) => (
      row.probe === 'pending' && row.dataId.trim() && !probingKeysRef.current.has(row.key)
    ));
    if (pending.length === 0) {
      return;
    }
    pending.forEach((row) => probingKeysRef.current.add(row.key));
    const pendingKeys = new Set(pending.map((row) => row.key));
    setRows((prev) => prev.map((row) => (pendingKeys.has(row.key) ? { ...row, probe: 'probing' } : row)));
    void runConcurrencyPool(pending, async (row) => {
      let next: Pick<ImportRow, 'probe' | 'baseMd5'>;
      try {
        const result = await getConfigContent({
          namespaceId: targetNs,
          group,
          dataId: row.dataId.trim(),
          suppressGlobalError: true,
        });
        next = { probe: 'exists', baseMd5: result.etag };
      } catch (error) {
        next = isConfigNotFound(error)
          ? { probe: 'absent', baseMd5: null }
          : { probe: 'probe-failed', baseMd5: null };
      }
      probingKeysRef.current.delete(row.key);
      if (scopeRef.current !== scope) {
        // 坐标已在途切换：这是旧坐标的结论，不落地——重置回 pending（setRows 换引用
        // 重入 effect），新坐标重探由此接续。
        setRows((prev) => prev.map((item) => (
          item.key === row.key && item.probe !== 'pending' ? { ...item, probe: 'pending', baseMd5: null } : item
        )));
        return;
      }
      setRows((prev) => prev.map((item) => (
        item.key === row.key && item.probe === 'probing' ? { ...item, ...next } : item
      )));
    }, { concurrency: GROUP_EXPORT_POOL_CONCURRENCY });
  }, [open, targetNs, groupOverride, rows, running]);

  /*
   * 执行：并发 ≤3 逐份 publish。跳过行不发请求直接计数；新建发 CREATE 哨兵（远端
   * 已存在会被 409 拒——探测后被别人建了正是 CAS 要抓的）；覆盖发探测存的 ETag，
   * 无 ETag 按失败处理（绝不无锁直发，克隆同裁决）。禁发行/探测失败行在开始时落
   * 失败清单（红色禁发行与失败清单同一份账，不出现「清单里红的行去哪了」）。
   * 失败不中断；汇总 notify 在池 await 完成后用局部计数发出（StrictMode 下 setState
   * updater 双调用，notify 放 updater 里是双 toast——克隆终审 P2 同裁决）。
   */
  const runImport = useCallback(async () => {
    if (!targetNs || running) {
      return;
    }
    const group = groupOverride.trim();
    const executable = rows.filter((row) => (
      !row.blockReason && row.dataId.trim() && (row.probe === 'absent' || row.probe === 'exists')
    ));
    const executableKeys = new Set(executable.map((row) => row.key));
    const notRunnable = rows.filter((row) => !executableKeys.has(row.key));
    setRunning(true);
    setRows((prev) => prev.map((row) => ({ ...row, status: 'waiting', failure: null })));
    setProgress({ done: 0, ok: 0, skipped: 0, failures: [] });
    let ok = 0;
    let skipped = 0;
    const failures: ImportProgress['failures'] = [];
    for (const row of notRunnable) {
      const reason = row.blockReason
        ?? (row.dataId.trim() ? '目标状态探测失败（网络/权限），未纳入本轮导入' : 'dataId 未填写');
      failures.push({ dataId: row.dataId || row.fileName, fileName: row.fileName, reason });
    }
    setProgress(() => ({ done: notRunnable.length, ok: 0, skipped: 0, failures: [...failures] }));
    setRows((prev) => prev.map((row) => (
      !executableKeys.has(row.key) ? { ...row, status: 'failed', failure: row.blockReason ?? (row.dataId.trim() ? '目标状态探测失败（网络/权限），未纳入本轮导入' : 'dataId 未填写') } : row
    )));
    await runConcurrencyPool(executable, async (row) => {
      const action = importRowAction(row.probe === 'exists', row.skipExists);
      const patch = (partial: Partial<ImportRow>) => {
        setRows((prev) => prev.map((item) => (item.key === row.key ? { ...item, ...partial } : item)));
      };
      let failureText: string | null = null;
      if (action === 'skip') {
        skipped += 1;
        patch({ status: 'skipped' });
      } else {
        const baseMd5 = action === 'create' ? 'CREATE' : row.baseMd5;
        if (!baseMd5) {
          failureText = importFailureText('no-base');
        } else {
          try {
            await publishConfig({
              namespaceId: targetNs,
              group,
              dataId: row.dataId.trim(),
              content: row.content,
              baseMd5,
            });
          } catch (error) {
            const kind: ImportFailureKind = isPublishConflict(error)
              ? 'conflict'
              : isPublicWriteForbidden(error)
                ? 'public-write'
                : isMaskedConfigWriteForbidden(error)
                  ? 'masked'
                  : isProductionPublishForbidden(error)
                    ? 'production'
                    : 'network';
            failureText = importFailureText(kind);
          }
        }
        if (failureText) {
          failures.push({ dataId: row.dataId, fileName: row.fileName, reason: failureText });
          patch({ status: 'failed', failure: failureText });
        } else {
          ok += 1;
          patch({ status: 'published' });
        }
      }
      setProgress((prev) => ({
        done: (prev?.done ?? 0) + 1,
        ok: (prev?.ok ?? 0) + (action === 'skip' || failureText ? 0 : 1),
        skipped: (prev?.skipped ?? 0) + (action === 'skip' ? 1 : 0),
        failures: failureText
          ? [...(prev?.failures ?? []), { dataId: row.dataId, fileName: row.fileName, reason: failureText }]
          : [...(prev?.failures ?? [])],
      }));
    }, { concurrency: GROUP_EXPORT_POOL_CONCURRENCY });
    setRunning(false);
    notify(`批量导入完成：成功 ${ok}，跳过 ${skipped}，失败 ${failures.length} 份（见弹窗清单）`,
      failures.length ? { tone: 'warning' } : undefined);
    if (ok > 0) {
      onPublished();
    }
  }, [targetNs, groupOverride, rows, running, onPublished]);

  /** dataId 改动：该行探测结论作废（探测按坐标查，坐标变了结论不成立），回到 pending 重探。 */
  const updateDataId = useCallback((key: string, dataId: string) => {
    setRows((prev) => prev.map((row) => (
      row.key === key ? { ...row, dataId, probe: 'pending', baseMd5: null } : row
    )));
  }, []);

  const toggleSkip = useCallback((key: string, checked: boolean) => {
    setRows((prev) => prev.map((row) => (row.key === key ? { ...row, skipExists: checked } : row)));
  }, []);

  const executableCount = rows.filter((row) => (
    !row.blockReason && row.dataId.trim() && (row.probe === 'absent' || row.probe === 'exists')
  )).length;

  const failureClipboardText = (progress?.failures ?? [])
    .map((failure) => `${failure.dataId}（${failure.fileName}）：${failure.reason}`)
    .join('\n');

  return (
    <Modal
      open={open}
      title="批量导入配置"
      okText={running ? `导入中（${progress?.done ?? 0}/${rows.length}）` : progress ? '重新导入' : '开始导入'}
      cancelText="关闭"
      closable={!running}
      width="min(720px, 100vw)"
      okButtonProps={{ disabled: !targetNs || executableCount === 0 || running }}
      confirmLoading={running}
      maskClosable={!running}
      onCancel={() => {
        if (!running) {
          onClose();
        }
      }}
      onOk={() => void runImport()}
    >
      <Space direction="vertical" size={8} style={{ width: '100%' }}>
        <Space size={8} wrap>
          <Select
            // 判例三件套（克隆目标 ns Select 同款）：可搜索 + 弹层放宽 + option 原生 title。
            showSearch
            filterOption={(input, option) =>
              String(option?.value ?? '').toLowerCase().includes(input.trim().toLowerCase())}
            popupMatchSelectWidth={false}
            style={{ width: 'min(280px, 60vw)' }}
            aria-label="选择批量导入的目标命名空间"
            placeholder="选择目标环境"
            value={targetNs ?? undefined}
            onChange={(value: string | undefined) => setTargetNs(value ?? null)}
            disabled={running}
            options={namespaces.map((item) => ({
              value: item.namespaceId,
              label: item.namespaceId + (item.environment ? `（${item.environment}）` : ''),
              title: item.namespaceName || item.namespaceId,
              // 目标红线置灰（克隆/蓝本/新建同一判据）：public 无条件拒写、生产默认禁。
              disabled: isPublicNamespaceShape(item.namespaceId, item.namespaceName)
                || (item.environment ?? '').trim().toLowerCase() === 'prod',
            }))}
          />
          <Input
            style={{ width: 200 }}
            aria-label="批量导入的目标分组（可选覆写）"
            placeholder="目标分组（留空=public 分组）"
            value={groupOverride}
            onChange={(event) => setGroupOverride(event.target.value)}
            disabled={running}
          />
        </Space>
        <label
          style={{ display: 'inline-flex', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}
          onDragOver={(event) => event.preventDefault()}
          onDrop={(event) => {
            event.preventDefault();
            void handleFiles(event.dataTransfer.files);
          }}
        >
          <input
            type="file"
            multiple
            accept=".properties,.yaml,.yml,.json,.txt,.zip"
            style={{ maxWidth: 320 }}
            aria-label="选择要导入的配置文件（可多选）"
            disabled={running}
            onChange={(event) => {
              void handleFiles(event.target.files);
              // 清空 value：同一文件修正内容后可重选（ConfigEditDrawer 单文件导入同判例）
              event.target.value = '';
            }}
          />
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            文件名去扩展名预填 Data ID；单轮上限 {IMPORT_MAX_FILES} 份
          </Typography.Text>
        </label>
        {rows.length > 0 ? (
          <div style={{ borderTop: '1px solid var(--qh-border-secondary)', paddingTop: 8 }}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              共 {rows.length} 份，Data ID 可改（改后自动重探）
              {' '}
              {/* 全高/收起（2026-11-22）：长清单拉满弹窗内可视区，形态照 ConfigContentDrawer 校验面板同款尾钮 */}
              <button
                type="button"
                data-testid="cc-import-plan-expand"
                aria-expanded={previewExpanded}
                onClick={togglePreviewExpanded}
                title={previewExpanded ? '收起清单，回到首屏高度' : '展开清单至弹窗可视区高度'}
                style={{ border: 0, background: 'transparent', cursor: 'pointer', padding: '0 2px', fontSize: 12, color: 'var(--qh-text-secondary)', textDecoration: 'underline' }}
              >
                {previewExpanded ? '收起' : '全高'}
              </button>
            </Typography.Text>
            <div
              style={{ marginTop: 8, maxHeight: previewExpanded ? IMPORT_PREVIEW_MAX_EXPANDED : IMPORT_PREVIEW_MAX_COLLAPSED, overflowY: 'auto' }}
              data-testid="cc-import-plan"
            >
            {rows.map((row) => (
              <div
                key={row.key}
                style={{ display: 'flex', alignItems: 'center', gap: 8, padding: '2px 0', fontSize: 12, flexWrap: 'wrap' }}
              >
                <Typography.Text style={{ fontSize: 12 }} title={row.fileName}>{row.fileName}</Typography.Text>
                <Typography.Text type="secondary">→</Typography.Text>
                <Input
                  size="small"
                  style={{ width: 190 }}
                  aria-label={`导入 ${row.fileName} 的 Data ID`}
                  value={row.dataId}
                  onChange={(event) => updateDataId(row.key, event.target.value)}
                  disabled={running}
                  status={row.blockReason || !row.dataId.trim() ? 'error' : undefined}
                />
                <Typography.Text code style={{ fontSize: 12 }}>{row.format}</Typography.Text>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  {row.sizeBytes < 1024 ? `${row.sizeBytes} B` : `${Math.round(row.sizeBytes / 1024)} KB`}
                </Typography.Text>
                {row.blockReason ? (
                  <Typography.Text type="danger" style={{ fontSize: 12 }} title={row.blockReason}>禁发：{row.blockReason}</Typography.Text>
                ) : !row.dataId.trim() ? (
                  <Typography.Text type="danger" style={{ fontSize: 12 }}>dataId 未填写</Typography.Text>
                ) : row.probe === 'probing' ? (
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>探测中…</Typography.Text>
                ) : row.probe === 'absent' ? (
                  <Typography.Text style={{ fontSize: 12, color: 'var(--qh-success, #389e0d)' }}>新建（CREATE 哨兵）</Typography.Text>
                ) : row.probe === 'exists' ? (
                  <>
                    <Typography.Text type="warning" style={{ fontSize: 12 }}>
                      已存在{row.baseMd5 ? '' : '（探测无 ETag，不可覆盖）'}
                    </Typography.Text>
                    <Tooltip title="勾选=跳过该文件（默认）；取消勾选=以探测时的内容 md5 做乐观锁覆盖（被他人改过会 409 拒绝）">
                      <Checkbox
                        checked={row.skipExists}
                        onChange={(event) => toggleSkip(row.key, event.target.checked)}
                        disabled={running || !row.baseMd5}
                        aria-label={`跳过已存在的 ${row.fileName}`}
                      >
                        跳过
                      </Checkbox>
                    </Tooltip>
                  </>
                ) : row.probe === 'probe-failed' ? (
                  <Typography.Text type="danger" style={{ fontSize: 12 }}>探测失败（网络/权限），不纳入导入</Typography.Text>
                ) : null}
                {row.status === 'published' ? (
                  <Typography.Text style={{ fontSize: 12, color: 'var(--qh-success, #389e0d)' }}>已发布</Typography.Text>
                ) : null}
                {row.status === 'skipped' ? (
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>已跳过</Typography.Text>
                ) : null}
                {row.status === 'failed' && row.failure ? (
                  <Typography.Text type="danger" style={{ fontSize: 12 }} title={row.failure}>{row.failure}</Typography.Text>
                ) : null}
              </div>
            ))}
            </div>
          </div>
        ) : (
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            选择文件后逐份探测目标环境（并发 {GROUP_EXPORT_POOL_CONCURRENCY}）：不存在的走新建，已存在的默认跳过、可勾选覆盖。
          </Typography.Text>
        )}
        {progress ? (
          <div data-testid="cc-import-progress" style={{ borderTop: '1px solid var(--qh-border-secondary)', paddingTop: 8 }}>
            <Space size={8} wrap>
              <Typography.Text style={{ fontSize: 12, fontVariantNumeric: 'tabular-nums' }}>
                进度：{progress.done}/{rows.length}，成功 {progress.ok}，跳过 {progress.skipped}
                {progress.failures.length ? `，失败 ${progress.failures.length}` : ''}
                {running ? '（进行中，失败不中断）' : '（已完成）'}
              </Typography.Text>
              {progress.failures.length ? (
                <Button
                  size="small"
                  disabled={running}
                  onClick={() => {
                    // 2026-11-27 同形能力同一实现：走全站复制兜底链（非安全上下文下
                    // 裸 clipboard API 不存在，此前只弹「复制失败」；兜底链会先用
                    // execCommand 选区验证，彻底失败落手动复制抽屉）。
                    void (async () => {
                      await copyWithToast(failureClipboardText, '失败清单');
                    })();
                  }}
                >
                  复制失败清单
                </Button>
              ) : null}
            </Space>
            {progress.failures.length ? (
              <div style={{ marginTop: 4 }}>
                {progress.failures.map((failure) => (
                  <Typography.Text key={`${failure.fileName}:${failure.dataId}`} type="danger" style={{ display: 'block', fontSize: 12, padding: '1px 0' }} title={failure.reason}>
                    {failure.dataId}（{failure.fileName}）：{failure.reason}
                  </Typography.Text>
                ))}
              </div>
            ) : null}
          </div>
        ) : null}
      </Space>
    </Modal>
  );
}
