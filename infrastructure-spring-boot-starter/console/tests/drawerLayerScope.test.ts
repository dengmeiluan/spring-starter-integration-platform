import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 抽屉 portal 作用域契约（2026-11-27；2026-12-07 统一收编进 ConsoleDrawer）。
 *
 * 2026-11-27 实测：antd Drawer 内容走 portal 挂到 body，`.ant-drawer` 的祖先链是
 * body（**没有** `.infra-console-shell`）。于是控制面皮肤规则必须双根书写
 * `:is(.infra-console-shell, .infra-console-layer)`，且全站唯一抽屉外壳
 * `ConsoleDrawer` 必须无条件为底层 `<Drawer>` 挂上 `infra-console-layer` 根类
 * （不允许宿主逐个手动传，防止新增抽屉漏挂导致 portal 内皮肤与统一类退回默认）。
 */
const consoleRoot = fileURLToPath(new URL('../src', import.meta.url));

function* walk(dir: string): Generator<string> {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) {
      yield* walk(full);
    } else if (/\.tsx$/.test(name) && !name.endsWith('.test.tsx')) {
      yield full;
    }
  }
}

test('全站只允许 ConsoleDrawer 渲染裸 antd Drawer，且所有抽屉宿主都挂 infra-console-layer', () => {
  const rawDrawerFiles: string[] = [];
  const consoleDrawerHosts: string[] = [];
  const missingLayerHosts: string[] = [];

  const wrapperSource = stripComments(
    readFileSync(new URL('../src/components/ConsoleDrawer.tsx', import.meta.url), 'utf8'),
  ).replace(/\r\n/g, '\n');
  const wrapperEnforcesLayer = /rootClassName\s*=[\s\S]{0,120}infra-console-layer/.test(wrapperSource);

  for (const file of walk(consoleRoot)) {
    const rel = file.replace(/\\/g, '/').split('/src/')[1];
    const source = stripComments(readFileSync(file, 'utf8')).replace(/\r\n/g, '\n');
    if (/<Drawer\b/.test(source)) {
      rawDrawerFiles.push(rel);
    }
    const opens = source.match(/<ConsoleDrawer\b/g) ?? [];
    if (opens.length > 0) {
      consoleDrawerHosts.push(rel);
      if (!wrapperEnforcesLayer) {
        const layers = source.match(/rootClassName="infra-console-layer"/g) ?? [];
        if (layers.length < opens.length) {
          missingLayerHosts.push(`${rel}（${opens.length} 抽屉 / ${layers.length} 根类）`);
        }
      }
    }
  }

  assert.deepEqual(
    rawDrawerFiles,
    ['components/ConsoleDrawer.tsx'],
    `全站只允许 ConsoleDrawer 渲染裸 <Drawer>，发现绕过外壳：${rawDrawerFiles.join('、')}`,
  );
  assert.ok(consoleDrawerHosts.length >= 15, `只扫到 ${consoleDrawerHosts.length} 个 ConsoleDrawer 宿主——普查异常`);
  assert.ok(
    wrapperEnforcesLayer,
    `ConsoleDrawer.tsx 未默认注入 rootClassName="infra-console-layer"（导致以下宿主缺层类：${missingLayerHosts.join('；')}）`,
  );
});

test('抽屉皮肤规则双根（壳 + 抽屉根类，落盘于 control-plane.css）', () => {
  const css = readFileSync(new URL('../src/styles/control-plane.css', import.meta.url), 'utf8');
  for (const part of ['ant-drawer-content', 'ant-drawer-header', 'ant-drawer-title', 'ant-drawer-footer', 'ant-drawer-mask']) {
    assert.match(
      css,
      new RegExp(`body :is\\(\\.infra-console-shell, \\.infra-console-layer\\) \\.${part}\\b`),
      `${part} 规则仍只按壳前缀写——抽屉 portal 里不生效`,
    );
  }
  assert.doesNotMatch(
    css,
    /body \.infra-console-shell \.ant-drawer-(content|header|title|footer|mask)\b/,
    '仍有单根抽屉规则残留',
  );
});
