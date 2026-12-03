import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 预览站端口单源守卫（2026-12-02）。
 *
 * 此前 14 个门禁脚本各自抄一遍默认端口（8898 / 8899 / 8892 / 19021 / 8877 / 8871），
 * 互相还对不上：同一条命令换个脚本就打到了别的端口。更糟的是缺探活的那几个
 * （probe-interactions 首当其冲）连不上也照样 exit 0——门禁全绿但根本没测。
 *
 * 收编后端口只从 scripts/previewPort.mjs 取。这个守卫钉四件事：
 *  1. 除 previewPort.mjs 外，scripts/*.mjs 的代码里不许再出现那七个端口字面量；
 *  2. 除 previewPort.mjs 外，不许有第二个地方读 PREVIEW_PORT 环境变量；
 *  3. 白名单四条例外必须仍然存在（防白名单腐烂成万能豁免）；
 *  4. 探活必须真的会失败——死端口 spawn 必须非零退出，活端口必须放行。
 *
 * 第 4 条是本次真正要修的东西。不是变量名统一，是「探不到就不能算过」。
 * 只断「没有字面量」的话，下次有人把 assertPreviewUp 改成吞异常，字面量检查照样全绿。
 */
const SELF = 'previewPort.mjs';

/** 白名单：这四处不该改，各有独立语义。每条带 mustContain，反向断言它仍在。 */
const ALLOWED = [
  { file: 'build-scripts-index.mjs', mustContain: '8899', reason: '生成的脚本文档示例 URL，是给人看的文字，不是连接目标' },
  { file: 'preflight-ci.mjs', mustContain: '8899', reason: 'SKIP 提示文案，告诉用户去哪儿开预览站' },
  { file: 'verify-capability-visible.mjs', mustContain: '8840', reason: '自起 dist/demo 静态服务，服务构建产物，与预览站无关' },
  { file: 'verify-error-state.mjs', mustContain: '8898', reason: 'FLAT_PREVIEW_FAIL=1 的第二个预览实例，故意指向错误态站点' },
];

const PORT_NEEDLES = ['8898', '8899', '8892', '8877', '8871', '19021', '8840'];

const SCRIPTS_DIR = fileURLToPath(new URL('../scripts/', import.meta.url));
const CONSOLE_ROOT = fileURLToPath(new URL('..', import.meta.url));

const listScripts = () => readdirSync(SCRIPTS_DIR, { withFileTypes: true })
  .filter((entry) => entry.isFile() && entry.name.endsWith('.mjs'))
  .map((entry) => entry.name)
  .sort();

const readScript = (name) => stripComments(readFileSync(SCRIPTS_DIR + name, 'utf8'));

const findPorts = (code) => PORT_NEEDLES.filter((needle) => code.includes(needle));

test('除 previewPort.mjs 外不接受出现端口字面量（白名单除外）', () => {
  const allowedFiles = new Set(ALLOWED.map((entry) => entry.file));
  const offenders = [];
  for (const file of listScripts()) {
    if (file === SELF || allowedFiles.has(file)) continue;
    const hits = findPorts(readScript(file));
    if (hits.length > 0) offenders.push(file + ' -> ' + hits.join(','));
  }
  assert.deepEqual(offenders, [], '端口必须从 ./previewPort.mjs 取，不许各脚本自己抄一份：' + offenders.join(' | '));
});

test('除 previewPort.mjs 外没有第二个地方读 PREVIEW_PORT', () => {
  const offenders = [];
  for (const file of listScripts()) {
    if (file === SELF) continue;
    if (readScript(file).includes('process.env.PREVIEW_PORT')) offenders.push(file);
  }
  assert.deepEqual(offenders, [], '环境变量读取只许发生在 previewPort.mjs，否则优先级规则会分叉：' + offenders.join(' | '));
});

test('使用预览原语的脚本必须导入 previewPort.mjs（漏导入 = 启动即 ReferenceError）', () => {
  // 2026-12-02 实测：端口收编把 9 个脚本改成调用 previewPort()/previewBase() 等，
  // 却忘了加 import——脚本跑起来第一行就 ReferenceError，门禁形同虚设。
  const offenders = [];
  for (const file of listScripts()) {
    if (file === SELF) continue;
    const code = readScript(file);
    if (!/\b(previewPort|previewBase|previewOrigin|assertPreviewUp)\(/.test(code)) continue;
    if (!code.includes("from './previewPort.mjs'")) offenders.push(file);
  }
  assert.deepEqual(
    offenders,
    [],
    '脚本使用了预览原语但没有导入 ./previewPort.mjs（启动即 ReferenceError）：' + offenders.join(', '),
  );
});

test('previewPort.mjs 仍是唯一真源，五个导出都在', () => {
  const src = readScript(SELF);
  assert.ok(src.includes('export const DEFAULT_PREVIEW_PORT'), '必须导出 DEFAULT_PREVIEW_PORT');
  assert.ok(src.includes('export function previewPort'), '必须导出 previewPort()');
  assert.ok(src.includes('export function previewOrigin'), '必须导出 previewOrigin()');
  assert.ok(src.includes('export function previewBase'), '必须导出 previewBase()');
  assert.ok(src.includes('export async function assertPreviewUp'), '必须导出 assertPreviewUp()');
  assert.ok(src.includes('DEFAULT_PREVIEW_PORT = 8899'), '默认端口变了——若有意为之，同步改本断言并核查所有门禁调用方式');
});

test('白名单没有腐烂：四条例外都还在，且仍带各自端口', () => {
  for (const entry of ALLOWED) {
    const code = readScript(entry.file);
    assert.ok(code.includes(entry.mustContain), '白名单条目已失效，请删除它：' + entry.file + ' 里找不到 ' + entry.mustContain + '（理由：' + entry.reason + '）');
  }
});

test('探活会真的判死：死端口必须让进程非零退出', () => {
  const probe = [
    "import { assertPreviewUp } from './scripts/previewPort.mjs';",
    "await assertPreviewUp('http://127.0.0.1:59123/index.html', '负控');",
    "console.log('SHOULD_NOT_REACH');",
  ].join(String.fromCharCode(10));

  const res = spawnSync(process.execPath, ['--input-type=module', '-e', probe], {
    cwd: CONSOLE_ROOT,
    encoding: 'utf8',
    timeout: 30000,
  });

  assert.notEqual(res.status, 0, '死端口竟然通过了探活——assertPreviewUp 已失去牙齿');
  assert.ok(!String(res.stdout ?? '').includes('SHOULD_NOT_REACH'), 'exit 之后还在继续执行，探活的 process.exit 被绕过了');
});

test('探活对真实可服务端口放行（反向对照，防止恒假死）', () => {
  const probe = [
    "import { createServer } from 'node:http';",
    "import { assertPreviewUp } from './scripts/previewPort.mjs';",
    "const srv = createServer((_req, res) => { res.writeHead(200); res.end('ok'); });",
    "await new Promise((resolve) => srv.listen(0, '127.0.0.1', resolve));",
    "const port = srv.address().port;",
    "const up = await assertPreviewUp('http://127.0.0.1:' + port + '/index.html', '反向对照');",
    'srv.close();',
    "console.log('REACHED:' + up.endsWith('/index.html'));",
  ].join(String.fromCharCode(10));

  const res = spawnSync(process.execPath, ['--input-type=module', '-e', probe], {
    cwd: CONSOLE_ROOT,
    encoding: 'utf8',
    timeout: 30000,
  });

  assert.equal(res.status, 0, '活端口被判死了——assertPreviewUp 过于激进：' + String(res.stderr ?? '').slice(-300));
  assert.ok(String(res.stdout ?? '').includes('REACHED:true'), '探活通过后没有返回 base 地址');
});
