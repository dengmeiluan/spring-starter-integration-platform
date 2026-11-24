#!/usr/bin/env node
/*
 * **指定机器一键拉取**的自证门禁（2026-11-24，零依赖、不出网）。
 *
 * <p>验的不是「脚本能跑」，而是三层限制里的**机器身份**这一层真的闭合：
 * 本机生成密钥对 → 用私钥签名 → 对端只持公钥验签 → 放行；错密钥/重放/超时一律拒。
 *
 * <p>这里用 Node 写「对端」，与服务器侧 {@code ProductionExportGuard} 使用**同一签名串**
 * （{@link canonicalString} 是唯一构造点）。服务器侧另有一条 Java 测试
 * （{@code ProductionExportPartnerKeyTest}）把同一签名串与同一头名钉死——
 * 两侧各有一条断言指同一个字面格式，跨语言漂移会同时红。
 *
 * 用法：node scripts/verify-dbx-partner-pull.mjs
 */
import { createServer } from 'node:http';
import { createVerify, generateKeyPairSync } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  canonicalString, exportHeaders, pull,
} from './dbx-partner-pull.mjs';

const results = [];
const record = (name, ok, detail = '') => {
  results.push({ name, ok, detail });
  console.log(`${ok ? '  PASS' : '  FAIL'}  ${name}${detail ? ` — ${detail}` : ''}`);
};

const DIR = join(fileURLToPath(new URL('.', import.meta.url)), '..', '.tmp-partner-pull');
mkdirSync(DIR, { recursive: true });

const KEY_ID = 'ci-worker-01';
const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
const publicKeyBase64 = publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
const privateKeyPem = privateKey.export({ type: 'pkcs8', format: 'pem' });
const keyFile = join(DIR, 'export.key');
writeFileSync(keyFile, privateKeyPem);

/** 导出器产物的最小同形件：生产一条（三件套）+ 测试一条（不带只读）。 */
const PAYLOAD = {
  format: 'dbx-config',
  generatedAt: new Date().toISOString(),
  scope: 'all',
  omittedProduction: 0,
  connections: [
    {
      id: 'infra-dbx-prod', name: '[PROD/TEST] 订单库', db_type: 'mysql', host: '10.20.30.40',
      port: 3306, username: 'order_app', database: 'order_db', password: '', save_password: false,
      read_only: true, is_production: true, production_badge_scope: 'connection',
    },
    {
      id: 'infra-dbx-test', name: '[QA] 会话缓存', db_type: 'redis', host: '10.31.1.5',
      port: 6379, username: '', password: '', save_password: false,
    },
  ],
  skipped: [{ name: 'demo-rabbit', reason: '缺管理端口' }],
};

const usedNonces = new Set();
let lastReject = '';
const server = createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  const keyId = req.headers['x-infra-export-key'];
  const timestamp = req.headers['x-infra-export-timestamp'];
  const nonce = req.headers['x-infra-export-nonce'];
  const signature = req.headers['x-infra-export-signature'];
  const reject = (code, why) => {
    lastReject = why;
    res.writeHead(403, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ code, data: { code, why } }));
  };
  if (!keyId || !timestamp || !nonce || !signature) {
    return reject('PRODUCTION_EXPORT_SIGNATURE_REQUIRED', 'missing');
  }
  if (keyId !== KEY_ID) return reject('PRODUCTION_EXPORT_SIGNATURE_INVALID', 'unknown-key');
  if (Math.abs(Date.now() / 1000 - Number(timestamp)) > 300) {
    return reject('PRODUCTION_EXPORT_SIGNATURE_INVALID', 'skew');
  }
  const nonceKey = `${keyId}:${nonce}`;
  if (usedNonces.has(nonceKey)) return reject('PRODUCTION_EXPORT_SIGNATURE_INVALID', 'replay');
  const verifier = createVerify('RSA-SHA256');
  verifier.update(canonicalString({
    method: req.method,
    pathAndQuery: `${url.pathname}${url.search}`,
    timestamp,
    nonce,
    body: Buffer.alloc(0),
  }));
  const valid = verifier.verify(
    { key: Buffer.from(publicKeyBase64, 'base64'), format: 'der', type: 'spki' }, signature, 'base64');
  if (!valid) return reject('PRODUCTION_EXPORT_SIGNATURE_INVALID', 'bad-signature');
  usedNonces.add(nonceKey);
  if (url.searchParams.get('scope') === 'non-production') {
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({
      ...PAYLOAD,
      scope: 'non-production',
      connections: PAYLOAD.connections.filter((c) => !c.is_production),
      omittedProduction: 1,
    }));
    return;
  }
  res.writeHead(200, { 'content-type': 'application/json' });
  res.end(JSON.stringify(PAYLOAD));
});

await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const base = `http://127.0.0.1:${server.address().port}/api/infrastructure/connections/dbx-config`;

try {
  // ① 正常路径：私钥签名 → 全量导出落盘 → 生产行自带只读三件套
  const out = join(DIR, 'pulled.json');
  const result = await pull({ url: base, keyId: KEY_ID, privateKeyFile: keyFile, out });
  const written = JSON.parse(readFileSync(out, 'utf8'));
  const prod = written.connections.find((row) => row.is_production);
  record('私钥签名 → 导出落盘', result.connections === 2 && result.skipped === 1,
    `${result.connections} 条 / 跳过 ${result.skipped}`);
  record('生产行带只读三件套（DBX 侧写入被拒的依据）',
    Boolean(prod) && prod.read_only === true && prod.is_production === true
      && prod.production_badge_scope === 'connection',
    prod ? `read_only=${prod.read_only} badge=${prod.production_badge_scope}` : '没有生产行');
  record('文件不含密码（password 空 + save_password=false）',
    written.connections.every((row) => row.password === '' && row.save_password === false));

  // ② 错机器：另一把私钥（公钥未登记）→ 必须拒
  const other = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const wrongKeyFile = join(DIR, 'wrong.key');
  writeFileSync(wrongKeyFile, other.privateKey.export({ type: 'pkcs8', format: 'pem' }));
  let wrongRejected = false;
  try {
    await pull({ url: base, keyId: KEY_ID, privateKeyFile: wrongKeyFile, out: join(DIR, 'wrong.json') });
  } catch {
    wrongRejected = lastReject === 'bad-signature';
  }
  record('错机器（公钥未登记）被拒', wrongRejected, `reject=${lastReject}`);

  // ③ 重放：同一 nonce 第二次必须拒
  const ts = String(Math.floor(Date.now() / 1000));
  const nonce = 'replay-nonce-0001';
  const { signRequest } = await import('./dbx-partner-pull.mjs');
  const signature = signRequest({
    privateKey, method: 'GET', pathAndQuery: '/api/infrastructure/connections/dbx-config',
    timestamp: ts, nonce, body: Buffer.alloc(0),
  });
  const headers = exportHeaders({ keyId: KEY_ID, timestamp: ts, nonce, signature });
  const first = await fetch(base, { headers });
  const second = await fetch(base, { headers });
  record('重放（同 nonce）被拒', first.status === 200 && second.status === 403,
    `${first.status} → ${second.status}`);

  // ④ 超时：时间戳偏移 1 小时 → 拒
  const skewTs = String(Math.floor(Date.now() / 1000) - 3600);
  const skewNonce = 'skew-nonce-0002';
  const skewHeaders = exportHeaders({
    keyId: KEY_ID, timestamp: skewTs, nonce: skewNonce,
    signature: signRequest({
      privateKey, method: 'GET', pathAndQuery: '/api/infrastructure/connections/dbx-config',
      timestamp: skewTs, nonce: skewNonce, body: Buffer.alloc(0),
    }),
  });
  const skew = await fetch(base, { headers: skewHeaders });
  record('时间戳超容差被拒', skew.status === 403 && lastReject === 'skew', `status=${skew.status}`);

  // ⑤ 仅测试域：不带生产行，省略数如实
  const testOnly = await pull({
    url: `${base}?scope=non-production`, keyId: KEY_ID, privateKeyFile: keyFile,
    out: join(DIR, 'test-only.json'), scope: 'non-production',
  });
  const testOnlyPayload = JSON.parse(readFileSync(testOnly.file, 'utf8'));
  record('仅测试域导出不含生产行且省略数如实',
    testOnlyPayload.scope === 'non-production'
      && testOnlyPayload.omittedProduction === 1
      && testOnlyPayload.connections.every((row) => !row.is_production));
} finally {
  server.close();
}

const failed = results.filter((r) => !r.ok);
console.log(`\n=== 汇总：${results.length - failed.length}/${results.length} 通过 ===`);
if (failed.length) {
  failed.forEach((r) => console.log(`  - ${r.name}`));
  process.exitCode = 1;
}
