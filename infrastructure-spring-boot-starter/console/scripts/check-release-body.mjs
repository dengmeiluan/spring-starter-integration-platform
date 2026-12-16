#!/usr/bin/env node
/*
 * Release 正文与多文件版本号自检（对标 平台发布基线 初版滚动更新规范）：
 *   1) starter pom、demo-host pom、CITATION.cff、console/package.json、mcp/package.json 版本一致；
 *   2) docs/release-body.md 首段以「本版 <version>」领起；
 *   3) 含 `infra_diagnose` 与 `MCP-Protocol-Version` 指纹（release.yml 发布后回读校验依赖它）；
 *   4) 第一行 `## ` 标题与 .github/workflows/release.yml 中的 TITLE 逐字一致。
 */
import { readFileSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');
const read = (p) => readFileSync(join(ROOT, p), 'utf8');

const starterPom = read('infrastructure-spring-boot-starter/pom.xml');
const at = starterPom.indexOf('<artifactId>infrastructure-spring-boot-starter</artifactId>');
const versionMatch = at >= 0 ? /<version>([^<]+)<\/version>/.exec(starterPom.slice(at)) : null;
if (!versionMatch) {
  console.error('[release-body] FAIL: 无法从 infrastructure-spring-boot-starter/pom.xml 解析版本号');
  process.exit(1);
}
const version = versionMatch[1].trim();
const semver = version.endsWith('.RELEASE') ? version.slice(0, -'.RELEASE'.length) : version;

const fails = [];

/* 1) 跨文件版本一致性 */
const demoPom = read('infrastructure-demo-host/pom.xml');
const demoAt = demoPom.indexOf('<artifactId>infrastructure-demo-host</artifactId>');
const demoVer = demoAt >= 0 ? /<version>([^<]+)<\/version>/.exec(demoPom.slice(demoAt))?.[1]?.trim() : null;
if (demoVer !== version) {
  fails.push(`infrastructure-demo-host/pom.xml 版本为 ${demoVer}，应为 ${version}`);
}

const citation = read('CITATION.cff');
const citVer = /^version:\s*(\S+)\s*$/m.exec(citation)?.[1];
if (citVer !== version) {
  fails.push(`CITATION.cff 版本为 ${citVer}，应为 ${version}`);
}

for (const pkgPath of [
  'infrastructure-spring-boot-starter/console/package.json',
  'infrastructure-spring-boot-starter/mcp/package.json',
]) {
  const pkgVer = JSON.parse(read(pkgPath)).version;
  if (pkgVer !== semver) {
    fails.push(`${pkgPath} 版本为 ${pkgVer}，应为 ${semver}（与 ${version} 对齐）`);
  }
}

/* 2) 首段点名当前版本 */
const body = read('docs/release-body.md');
const lines = body.split(/\r?\n/);
const firstVersionLine = lines.findIndex((l) => /本版\s*v?\d+\.\d+\.\d+(?:\.RELEASE)?/.test(l));
if (firstVersionLine < 0) {
  fails.push('docs/release-body.md 找不到「本版 x.y.z.RELEASE」段落');
} else {
  const declared = /本版\s*v?(\d+\.\d+\.\d+(?:\.RELEASE)?)/.exec(lines[firstVersionLine])[1];
  if (declared !== version) {
    fails.push(`docs/release-body.md 首段写的是 ${declared}，当前版本是 ${version}`);
  }
}

/* 3) 指纹串（release.yml 回读校验用） */
for (const fingerprint of ['infra_diagnose', 'MCP-Protocol-Version']) {
  if (!body.includes(fingerprint)) {
    fails.push(`docs/release-body.md 缺少指纹 \`${fingerprint}\``);
  }
}

/* 4) 标题与 release.yml 逐字一致 */
const workflow = read('.github/workflows/release.yml');
const titleMatch = /TITLE="([^"]+)"/.exec(workflow);
const expectedTitle = titleMatch ? titleMatch[1] : null;
const heading = (lines.find((l) => l.startsWith('## ')) || '').replace(/^##\s+/, '').trim();
if (!expectedTitle) {
  fails.push('.github/workflows/release.yml 中找不到 TITLE="..." 定义');
} else if (heading !== expectedTitle) {
  fails.push(`docs/release-body.md 标题「${heading}」与 release.yml 的「${expectedTitle}」不一致`);
}

if (fails.length) {
  console.error('[release-body] FAIL');
  for (const f of fails) console.error('  - ' + f);
  process.exit(1);
}
console.log(`[release-body] OK — 版本 ${version}（npm ${semver}）· 指纹就位 · 标题一致`);
