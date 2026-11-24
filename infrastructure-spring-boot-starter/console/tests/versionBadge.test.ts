import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

/*
 * 版本徽标契约（2026-11-24 用户令「quotehub 页面没显示当前版本，不知道升级没」）。
 *
 * <p>版本必须来自**发布件的真相**（starter pom），构建期注入；不能用 console/package.json
 * （两套版本号会漂）。徽标贴左轨底、收起档隐藏、完整版本与构建时刻进 title。
 */

const here = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => stripComments(
  fs.readFileSync(path.resolve(here, rel), 'utf8'),
).replace(/\r\n/g, '\n');
const vite = read('../vite.config.ts');
const buildInfo = read('../src/lib/buildInfo.ts');
const app = read('../src/ConsoleApp.tsx');
const css = read('../src/styles/wechat-flat.css');

test('版本来源：vite 构建期从 starter pom 读取 project version 并注入', () => {
  assert.match(vite, /readFileSync\(fileURLToPath\(new URL\('\.\.\/pom\.xml', import\.meta\.url\)\), 'utf8'\)/,
    '构建配置必须读 starter pom');
  assert.match(vite, /<artifactId>infrastructure-spring-boot-starter<\\\/artifactId>\\s\*<version>\(\[\^<\]\+\)<\\\/version>/,
    '必须按 artifactId 锚定 project version（parent 的 2.7.18 不能当版本）');
  assert.match(vite, /__INFRA_VERSION__: JSON\.stringify\(projectVersion\)/, '版本必须注入');
  assert.match(vite, /__INFRA_BUILT_AT__: JSON\.stringify\(new Date\(\)\.toISOString\(\)\)/, '构建时刻必须注入');
});

test('回落与短版本：未注入时 dev 不炸；RELEASE 后缀在徽标里去掉', () => {
  assert.match(buildInfo, /typeof __INFRA_VERSION__ === 'string' \? __INFRA_VERSION__ : 'dev'/, '缺注入要回落 dev');
  assert.match(buildInfo, /CONSOLE_VERSION\.replace\(\/\\\.RELEASE\$\/i, ''\)/, '短版本必须去掉 .RELEASE');
});

test('徽标落点：左轨底贴右缘、11px 三级灰、收起档隐藏、title 含完整版本与构建时刻', () => {
  assert.match(app, /className="infra-spine-version"/, '缺版本徽标');
  assert.match(app, /v\{CONSOLE_VERSION_SHORT\}/, '徽标必须显示短版本');
  assert.match(app, /title=\{`基础设施控制台 v\$\{CONSOLE_VERSION\}/, 'title 必须含完整版本');
  assert.match(app, /构建于 \$\{CONSOLE_BUILT_AT\}/, 'title 必须含构建时刻');
  assert.match(css, /\.infra-spine-version \{[\s\S]{0,200}?margin-left: auto;/, '徽标必须贴右缘（不推挤左侧按钮）');
  assert.match(css, /\.infra-spine\.is-collapsed \.infra-spine-version \{\s*display: none;/, '收起档必须隐藏（58px 放不下）');
  assert.match(css, /\.infra-spine-version \{[\s\S]{0,200}?font-variant-numeric: tabular-nums;/, '版本号须等宽数字');
});
