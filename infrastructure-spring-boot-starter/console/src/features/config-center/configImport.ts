/*
 * 批量导入的纯函数层（2026-11-22 整组导入闭环：承接「整组逐文件下载」的导出面）。
 *
 * <h3>为什么独立 .ts</h3>
 * 弹窗组件 import 了 antd 组件树，判据放组件内无法被 node:test 直测
 * （contentValidator / groupExport 同款裁决）。这里钉的是「哪些文件根本不许发」
 * 与「已存在文件发不发」的裁决——判据错了就是把坏配置批量写进目标环境，值得钉单测。
 *
 * <h3>守卫判据的三个来源（全部复用既有单源，不另立第二套）</h3>
 * <ul>
 *   <li>行级校验：contentValidator.validateConfigContent（编辑抽屉同一判据源——
 *       error 级拦发布、warn/info 只提示不拦，configPublishFlow.canPublish 同档位）；</li>
 *   <li>512K 上限：与服务端 GET /config 的读取截断阈值同量级（宿主默认 512K）——
 *       发布一份超过读取阈值的配置，之后任何读取都是截断残文，等于自埋雷；</li>
 *   <li>脱敏导出件：groupExport.groupExportFileBody 给 masked 内容前置 `# MASKED:` 头注释
 *       （「文件被带走后脱离了 UI 的『已脱敏』Alert，头部注释是唯一随行的真相」）——
 *       导入侧嗅探同一标记拦回灌，与编辑抽屉「脱敏态禁发」同精神：掩码写成新版本
 *       是写路径最危险的事故形态。</li>
 * </ul>
 */
import { validateConfigContent } from './contentValidator.ts';
import { strFromU8, unzipSync } from 'fflate';
import { z } from 'zod';
import { CONFIG_ARCHIVE_MANIFEST, type GroupExportArchiveFile } from './groupExport.ts';

/**
 * 单份导入内容的字节上限（512K）：与服务端读取截断阈值同量级。
 * 超限文件在清单阶段就标红禁发——不等服务端发布成功后才发现「读不回来全文」。
 */
export const IMPORT_MAX_CONTENT_BYTES = 512 * 1024;

/**
 * 单轮导入的文件数上限（30）：整组克隆 / 整组 diff 的 GROUP_DIFF_MAX_FILES 同纪律——
 * 批量动作 = 文件数 × 请求数（探测+发布各一轮），不设限就是请求风暴。
 */
export const IMPORT_MAX_FILES = 30;

export const IMPORT_MAX_ARCHIVE_BYTES = IMPORT_MAX_CONTENT_BYTES * IMPORT_MAX_FILES;

const archiveManifestFile = z.object({
  path: z.string().min(1),
  namespaceId: z.string(),
  group: z.string(),
  dataId: z.string().min(1),
  format: z.string().min(1),
  masked: z.boolean(),
});
const archiveManifest = z.object({
  version: z.literal(1),
  files: z.array(archiveManifestFile).min(1).max(IMPORT_MAX_FILES),
});

export interface ConfigImportZipFile extends GroupExportArchiveFile {
  path: string;
  fileName: string;
  sizeBytes: number;
}

function archivePathSegment(value: string): string {
  if (value === '') return '~';
  if (value === '.' || value === '..') return value.replace(/\./g, '%2E');
  return encodeURIComponent(value).replace(/[!'()*~]/g, (character) => `%${character.charCodeAt(0).toString(16).toUpperCase()}`);
}

function safeArchivePath(path: string): boolean {
  if (!path || path.startsWith('/') || path.includes('\\') || path.includes('\0')) return false;
  return path.split('/').every((part) => {
    if (!part || part === '.' || part === '..') return false;
    if (part === '~') return true;
    try {
      return part === archivePathSegment(decodeURIComponent(part));
    } catch {
      return false;
    }
  });
}

function archiveError(error: z.ZodError): Error {
  const details = error.issues.map((issue) => {
    const path = issue.path.length ? issue.path.join('.') : 'manifest';
    return `${path} ${issue.message}`;
  });
  return new Error(`${CONFIG_ARCHIVE_MANIFEST} 字段错误：${details.join('；')}`);
}

export function parseConfigImportZip(archive: Uint8Array): ConfigImportZipFile[] {
  if (archive.byteLength > IMPORT_MAX_ARCHIVE_BYTES) {
    throw new Error(`ZIP 压缩包超过 ${Math.round(IMPORT_MAX_ARCHIVE_BYTES / 1024)}K 上限`);
  }
  let entries: Record<string, Uint8Array>;
  const archivePaths = new Set<string>();
  let totalExpandedBytes = 0;
  try {
    entries = unzipSync(archive, {
      filter: (entry) => {
        const isDirectory = entry.name.endsWith('/');
        const path = isDirectory ? entry.name.slice(0, -1) : entry.name;
        if (!safeArchivePath(path)) throw new Error(`ZIP 文件路径不安全：${entry.name}`);
        if (isDirectory) return false;
        if (archivePaths.size >= IMPORT_MAX_FILES + 1) throw new Error(`ZIP 文件数超过 ${IMPORT_MAX_FILES} 份上限`);
        archivePaths.add(entry.name);
        if (entry.originalSize > IMPORT_MAX_CONTENT_BYTES) throw new Error(`${entry.name} 超过 512K 上限`);
        totalExpandedBytes += entry.originalSize;
        if (totalExpandedBytes > IMPORT_MAX_ARCHIVE_BYTES) {
          throw new Error(`ZIP 解压后总大小超过 ${Math.round(IMPORT_MAX_ARCHIVE_BYTES / 1024)}K 上限`);
        }
        return true;
      },
    }) as Record<string, Uint8Array>;
  } catch (error) {
    if (error instanceof Error && (/不安全|上限/.test(error.message))) throw error;
    throw new Error('ZIP 压缩包损坏或无法解压');
  }
  const unsafeEntry = Object.keys(entries).find((path) => path !== CONFIG_ARCHIVE_MANIFEST && !safeArchivePath(path));
  if (unsafeEntry) {
    throw new Error(`ZIP 文件路径不安全：${unsafeEntry}`);
  }
  const manifestBytes = entries[CONFIG_ARCHIVE_MANIFEST];
  if (!manifestBytes) {
    throw new Error(`缺少 ${CONFIG_ARCHIVE_MANIFEST}，请使用配置中心导出的 ZIP`);
  }
  let manifestValue: unknown;
  try {
    manifestValue = JSON.parse(strFromU8(manifestBytes));
  } catch {
    throw new Error(`${CONFIG_ARCHIVE_MANIFEST} 不是有效 JSON`);
  }
  const parsed = archiveManifest.safeParse(manifestValue);
  if (!parsed.success) {
    throw archiveError(parsed.error);
  }
  const referenced = new Set<string>();
  const files = parsed.data.files.map((file) => {
    if (!safeArchivePath(file.path)) {
      throw new Error(`${CONFIG_ARCHIVE_MANIFEST} 路径不安全：${file.path}`);
    }
    if (referenced.has(file.path)) {
      throw new Error(`${CONFIG_ARCHIVE_MANIFEST} 存在重复路径：${file.path}`);
    }
    referenced.add(file.path);
    const bytes = entries[file.path];
    if (!bytes) {
      throw new Error(`${CONFIG_ARCHIVE_MANIFEST} 引用的文件不存在：${file.path}`);
    }
    if (bytes.byteLength > IMPORT_MAX_CONTENT_BYTES) {
      throw new Error(`${file.path} 超过 512K 上限`);
    }
    const expectedPath = [file.namespaceId, file.group, file.dataId].map(archivePathSegment).join('/');
    if (expectedPath !== file.path) {
      throw new Error(`${CONFIG_ARCHIVE_MANIFEST} 路径与 namespace/group/dataId 不一致：${file.path}`);
    }
    return {
      ...file,
      content: strFromU8(bytes),
      fileName: file.path.split('/').pop() ?? file.dataId,
      sizeBytes: bytes.byteLength,
    };
  });
  const unexpectedFile = [...archivePaths].find((path) => path !== CONFIG_ARCHIVE_MANIFEST && !referenced.has(path));
  if (unexpectedFile) {
    throw new Error(`ZIP 包含未列入 ${CONFIG_ARCHIVE_MANIFEST} 的文件：${unexpectedFile}`);
  }
  return files;
}

/**
 * 文件名 → 预填 dataId：取 basename（剥掉 Windows/macOS 路径段）再去掉最后一个
 * 扩展名。`app.properties` → `app`；无扩展名 / `.` 在首位（隐藏文件）整名保留；
 * `app.dev.yaml` 只剥最后一段（→ `app.dev`）。dataId 在清单里可编辑——预填是
 * 起点不是结论。
 */
export function filenameToDataId(filename: string): string {
  const base = filename.replace(/\\/g, '/').split('/').pop() ?? '';
  const dot = base.lastIndexOf('.');
  return dot > 0 ? base.slice(0, dot) : base;
}

/**
 * 扩展名 + 内容形态 → format（喂 contentValidator 校验器 / 界面展示）。
 *
 * 扩展名优先（.properties/.yaml/.yml/.json）；`.txt` 与未知扩展名做内容嗅探：
 * 首个非空白字符是 `{` 或 `[` → json，否则 text（不硬猜——text 没有语法就没有体检项，
 * 校验器返回空是如实的「不知道」，不是漏检）。
 */
export function sniffImportFormat(filename: string, content: string): string {
  const base = (filename.replace(/\\/g, '/').split('/').pop() ?? '').toLowerCase();
  if (base.endsWith('.properties')) {
    return 'properties';
  }
  if (base.endsWith('.yaml') || base.endsWith('.yml')) {
    return 'yaml';
  }
  if (base.endsWith('.json')) {
    return 'json';
  }
  const first = content.replace(/^\uFEFF/, '').trimStart()[0];
  return first === '{' || first === '[' ? 'json' : 'text';
}

/**
 * 脱敏导出件嗅探：整组/单份导出给 masked 内容前置的头注释（groupExport.groupExportFileBody
 * 产出，`# MASKED：…`——冒号是全角，判据只钉 `# MASKED` 前缀词不钉冒号形态，两种都拦）。
 * BOM 容忍——file.text() 不剥 BOM，带 BOM 的脱敏导出件同样要拦。
 */
export function isMaskedExportFile(content: string): boolean {
  return content.replace(/^\uFEFF/, '').startsWith('# MASKED');
}

/**
 * 行级禁发门：超 512K / 脱敏导出件 / 校验 error 级问题。返回禁发原因（清单行标红），
 * 可发返回 null。warn/info 不拦（编辑抽屉 canPublish 同档位：它们是建议不是事故）。
 */
export function importBlockReason(opts: {
  content: string;
  format: string;
  sizeBytes: number;
}): string | null {
  if (opts.sizeBytes > IMPORT_MAX_CONTENT_BYTES) {
    return `超过 512K 上限（实际 ${Math.round(opts.sizeBytes / 1024)} KB）——服务端读取通道按 512K 截断，发布后读不回全文`;
  }
  if (isMaskedExportFile(opts.content)) {
    return '脱敏导出件（首行 # MASKED 标记），禁止回灌发布——掩码不是真实配置';
  }
  const error = validateConfigContent(opts.content, opts.format)
    .find((issue) => issue.level === 'error');
  if (error) {
    return `校验未过：第 ${error.line} 行 ${error.message}`;
  }
  return null;
}

/** 已存在行的动作三态：不存在=新建（CREATE 哨兵）；存在且勾「跳过」=跳过；否则=覆盖（CAS）。 */
export type ImportRowAction = 'create' | 'skip' | 'overwrite';

export function importRowAction(exists: boolean, skipExists: boolean): ImportRowAction {
  if (!exists) {
    return 'create';
  }
  return skipExists ? 'skip' : 'overwrite';
}

/** 执行失败的分类（判别在组件层用 api 的 isXxx 完成，这里只管文案——纯函数不碰 axios 链）。 */
export type ImportFailureKind = 'conflict' | 'public-write' | 'production' | 'masked' | 'no-base' | 'network';

export function importFailureText(kind: ImportFailureKind): string {
  if (kind === 'conflict') {
    return '目标内容已变更（CAS 冲突），该文件未导入——请核对后重试';
  }
  if (kind === 'public-write') {
    return 'public 命名空间严格禁止写入（服务端无条件拒绝，无任何开关可放行）';
  }
  if (kind === 'production') {
    return '生产命名空间默认禁发（allow-publish-production 由宿主运维决策，以实际为准）';
  }
  if (kind === 'masked') {
    return '含已脱敏密钥配置禁止控制台覆盖发布（MASKED_CONFIG_WRITE_FORBIDDEN）';
  }
  if (kind === 'no-base') {
    return '目标基准缺失（探测无 ETag），无法带乐观锁覆盖——绝不无锁直发';
  }
  return '发布失败（网络/服务端异常），该文件未导入';
}
