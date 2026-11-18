#!/usr/bin/env node
/**
 * 校验「部署出去的 console 产物是否真的是最新」。
 *
 * <p>为什么要有这个脚本：2026-11-18 我用手搓的 HTTP 请求校验了三次，两次结论是错的——
 * <ol>
 *   <li>用便捷 API 读 gzip 响应会按错误编码解码：**ASCII 串能对上、中文全丢**，
 *       于是「改动没上线」的假红出现，诱使我重跑构建，而重跑正好掩盖真问题；</li>
 *   <li>压缩后**常量名会被 minify 掉**（`DOCTOR_SCHEMA_VERSION` 在 bundle 里本来就不存在），
 *       拿标识符当判据会得到永久的假红。</li>
 * </ol>
 *
 * <p>所以判据统一成：**原始字节按 UTF-8 解码 + 优先用 ASCII 字符串字面量**（CSS 类/组件名），
 * 中文只作「解码是否正确」的探针。默认标记集是跨越多个版本的功能指纹——全中说明产物足够新。
 *
 * <p>用法：
 * <pre>
 *   node scripts/verify-deployed-console.mjs --port 8899 --base ""          # 预览站（根目录即产物）
 *   node scripts/verify-deployed-console.mjs --port 7788 --context /quotehub
 *   node scripts/verify-deployed-console.mjs --port 7788 --context /quotehub --expect mcp-doctor
 * </pre>
 * 退出码：0 全中；1 有缺失或请求失败。
 */
import { readdirSync, statSync } from 'node:fs';
import { setTimeout as sleep } from 'node:timers/promises';

const args = process.argv.slice(2);
/**
 * 取参数。支持 `--name value`、`--name=value`，以及**显式空值**（`--base=` 或 `--base ""`）。
 *
 * <p>为什么要支持空值：预览站根目录就是产物目录，`--base ''` 是合法用法。
 * 但 PowerShell 会把空串参数**吞掉**，于是 `--base` 后面什么都没有——
 * 第一版把这当成「没传」而退回默认 `/infrastructure-console`，结果请求被 SPA 回退成
 * index.html，脚本报「入口 chunk 返回 HTML」。**参数解析不严，错误会伪装成路径问题。**
 */
const argOf = (name, fallback) => {
  const flag = '--' + name;
  const equalsForm = args.find((value) => value.startsWith(flag + '='));
  if (equalsForm) {
    return equalsForm.slice(flag.length + 1);
  }
  const index = args.indexOf(flag);
  if (index < 0) {
    return fallback;
  }
  const next = args[index + 1];
  // 后面紧跟另一个开关（或到底了）→ 视为显式空值
  return next === undefined || next.startsWith('--') ? '' : next;
};

const port = Number(argOf('port', 8899));
const context = argOf('context', '');
/** 产物挂载前缀：宿主下是 /infrastructure-console；预览站根目录即产物目录（传空串）。 */
const basePath = argOf('base', '/infrastructure-console');
const base = 'http://127.0.0.1:' + port + context + basePath;

/** 默认标记：全是 ASCII 字面量，且分别来自不同轮次的功能。 */
const DEFAULT_MARKERS = [
  ['mcp-sr-only', '无障碍：只给读屏的文本类名'],
  ['mcp-bysum', '按 key / 按工具 汇总带'],
  ['mcp-sort-button', '可排序列头'],
  ['mcp-verdict', '体检结论面板'],
  ['mcp-doctor', '体检读数'],
  ['schemaVersion', '体检 JSON 契约版本'],
  ['aria-pressed', '可点读数的按下态（「即将耗尽」下钻）'],
  ['mcp-meter-value', '配额读数（含「剩 N 次」）'],
  ['mcp-scope-group', 'KEY INSPECTOR「范围」页签的分组标题'],
  ['data-label', '窄档表格的列名（表头藏了列名跟着值走）'],
  ['data-narrow', '窄档收起的次要列（值都在排障包里）'],
];

/** 中文探针：解码方式错了这一条必红。 */
const UTF8_CANARY = '调用审计';

const expectMarkers = args.filter((value, index) => args[index - 1] === '--expect');

async function fetchText(url) {
  const response = await fetch(url);
  if (!response.ok) {
    throw new Error(`HTTP ${response.status} for ${url}`);
  }
  // 关键：拿原始字节自己解 UTF-8，不经任何「帮我猜编码」的便捷层
  const buffer = Buffer.from(await response.arrayBuffer());
  return { text: buffer.toString('utf8'), length: buffer.length };
}

async function main() {
  const failures = [];
  let indexHtml;
  try {
    indexHtml = (await fetchText(base + '/index.html')).text;
    console.log('index.html  ' + indexHtml.length + ' 字符');
  } catch (error) {
    console.error('[FAIL] ' + error.message);
    process.exit(1);
  }

  const entry = indexHtml.match(/assets\/(index-[A-Za-z0-9_-]+\.js)/);
  if (!entry) {
    console.error('[FAIL] index.html 里找不到入口 chunk（assets/index-*.js）');
    process.exit(1);
  }
  let entryText = '';
  try {
    const fetched = await fetchText(base + '/assets/' + entry[1]);
    entryText = fetched.text;
  } catch (error) {
    failures.push('入口 chunk 取不到：' + error.message);
  }

  // 入口 chunk 只有 200 多 KB：若拿到的却很小，多半是被 SPA 回退成了 index.html（路径不对）
  if (entryText && entryText.trimStart().startsWith('<!doctype')) {
    console.error('[FAIL] 入口 chunk 返回的是 HTML——路径前缀不对（试试 --base / --context）');
    process.exit(1);
  }

  const chunkName = entryText ? (entryText.match(/McpAccessPage-([A-Za-z0-9_-]+)\.js/) || [])[0] : null;
  if (!chunkName) {
    failures.push('入口 chunk 里找不到 McpAccessPage-*.js（页面没被引用，或产物不完整）');
  }

  let bundle = '';
  if (chunkName) {
    try {
      const fetched = await fetchText(base + '/assets/' + chunkName);
      bundle = fetched.text;
      console.log(chunkName + '  ' + fetched.length + ' 字符');
    } catch (error) {
      failures.push(chunkName + ' 取不到：' + error.message);
    }
  }

  /**
 * **宿主供出的必须就是工作区这一版**（2026-11-19 补）。
 *
 * <p>Vite 产物按内容哈希命名，所以「chunk 名相同」= 同一份字节。这里拿宿主返回的 chunk 名
 * 与**本地当前构建**比对：不一致就说明宿主跑的是旧产物——那种情况下后面所有标记检查
 * 都在验一个过期的东西，而不是这一版。
 *
 * <p>为什么需要它：第 62 轮我验过一次「打包失败但以为成功」，验的就是旧 jar。
 * 标记检查对旧产物**可能照样通过**（旧版也有那些标记），只有哈希能分辨。
 * 本地没有产物时不判（提示一下即可）——那时无法比较，不能假装比过。
 */
let localChunks = [];
if (chunkName) {
  const localAssets = new URL('../../src/main/resources/static/infrastructure-console/assets/', import.meta.url);
  try {
    localChunks = readdirSync(localAssets).filter((name) => /^McpAccessPage-.*\.js$/.test(name));
  } catch {
    console.log('（本地没有构建产物，跳过「是否同一版」比对——想比对请先 npm run build）');
  }
  if (localChunks.length > 0 && !localChunks.includes(chunkName)) {
    failures.push(
      '宿主供出的不是工作区这一版：本地 ' + localChunks.join(' / ') + '，宿主 ' + chunkName
      + ' —— 先 build → install → package 再启动，否则你验的是旧产物',
    );
  }
}
/**
 * **源码不能比产物新**（2026-11-19 补）。
 *
 * <p>上一个检查只能发现「宿主和本地构建不是同一份」；如果**本地构建本身就落后于源码**
 * （改了 src 但没跑 build），两边会一致地旧——版本比对照样通过，而改动根本没进产物。
 * 这里比对文件时间：`console/src` 里最新的 mtime 若晚于本地 chunk 的 mtime，说明构建早于源码。
 *
 * <p>不用 git 状态判断，是因为它看不出发工作区/未提交的改动；时间戳直接反映「谁更新」。
 */
if (chunkName && localChunks.includes(chunkName)) {
  const chunkMtime = statSync(new URL('../../src/main/resources/static/infrastructure-console/assets/' + chunkName, import.meta.url)).mtimeMs;
  // 注意层级：本脚本在 console/scripts/ 下，console/src 是 ../src/；../../src/ 会跑到 starter 根。
  const srcRoot = new URL('../src/', import.meta.url);
  let newest = 0;
  let newestFile = null;
  const walk = (dir) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const child = new URL(entry.name + (entry.isDirectory() ? '/' : ''), dir);
      if (entry.isDirectory()) { walk(child); continue; }
      if (!/\.(tsx?|css)$/.test(entry.name)) continue;
      const mtime = statSync(child).mtimeMs;
      if (mtime > newest) { newest = mtime; newestFile = entry.name; }
    }
  };
  try {
    // src/styles 与 src/pages 等都在 console/src 下；这里从 console/src 起走
    walk(srcRoot);
  } catch {
    // 走不动就跳过（不判）
  }
  if (newest > chunkMtime + 1000) {
    failures.push(
      '源码比产物新：' + newestFile + ' 的修改时间晚于 ' + chunkName
      + ' —— 改了源码却没重建，产物里没有这些改动（先 npm run build）',
    );
  }
}

if (bundle) {
    for (const [marker, why] of DEFAULT_MARKERS.concat(expectMarkers.map((m) => [m, '命令指定']))) {
      if (!bundle.includes(marker)) {
        failures.push('缺标记 ' + marker + '（' + why + '）');
      }
    }
    if (!bundle.includes(UTF8_CANARY)) {
      failures.push('缺中文探针「' + UTF8_CANARY + '」——其它标记都在时，这说明**解码方式错了**，不是产物旧');
    }
  }

  // 偶发竞态自证：连读两次入口，chunk 名应当一致
  if (entryText) {
    await sleep(300);
    try {
      const again = await fetchText(base + '/assets/' + entry[1]);
      const second = (again.text.match(/McpAccessPage-([A-Za-z0-9_-]+)\.js/) || [])[0];
      if (second && chunkName && second !== chunkName) {
        failures.push('入口两次读到不同 chunk（' + chunkName + ' vs ' + second + '）——产物正在被并发构建');
      }
    } catch {
      // 二次读取失败不影响结论
    }
  }

  if (failures.length) {
    console.error('');
    console.error('=== FAIL ===');
    for (const failure of failures) {
      console.error('  - ' + failure);
    }
    process.exit(1);
  }
  console.log('');
  console.log('=== PASS：' + (DEFAULT_MARKERS.length + expectMarkers.length) + ' 个标记全中 ===');
}

main().catch((error) => {
  console.error('[FAIL] ' + error.message);
  process.exit(1);
});
