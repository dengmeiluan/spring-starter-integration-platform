import assert from 'node:assert/strict';
import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';

/**
 * 抽屉 portal 作用域契约（2026-11-27）。
 *
 * 2026-11-27 实测：antd Drawer 内容走 portal 挂到 body，`.ant-drawer` 的祖先链是
 * body（**没有** `.infra-console-shell`）。于是 wechat-flat.css 里那批
 * `body .infra-console-shell .ant-drawer-*` 皮肤规则（圆角/发丝线头脚/遮罩）
 * 从未命中过任何抽屉——抽屉一直是 antd 原样；统一类（ShowMoreRow/PanelSkeleton）
 * 落进抽屉也退回 UA 默认。
 *
 * 修法：全部控制台抽屉挂 `rootClassName="infra-console-layer"`，皮肤规则与统一类
 * 一律写成双根 `:is(.infra-console-shell, .infra-console-layer)`。本契约同时钉住
 * 「抽屉数量 == 根类数量」——新增抽屉漏挂即红。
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

test('每个控制台抽屉都挂 infra-console-layer（数量对等）', () => {
  let drawers = 0;
  let layers = 0;
  const missing: string[] = [];
  for (const file of walk(consoleRoot)) {
    const source = stripComments(readFileSync(file, 'utf8')).replace(/\r\n/g, '\n');
    const open = source.match(/<Drawer\b/g) ?? [];
    const root = source.match(/rootClassName="infra-console-layer"/g) ?? [];
    drawers += open.length;
    layers += root.length;
    if (root.length < open.length) {
      missing.push(`${file.replace(/\\/g, '/').split('/src/')[1]}（${open.length} 抽屉 / ${root.length} 根类）`);
    }
  }
  assert.ok(drawers > 0, '一个 Drawer 都没扫到——普查入口错了');
  assert.deepEqual(missing, [], `以下文件有抽屉未挂 infra-console-layer（抽屉皮肤与统一类在 portal 里会失效）：${missing.join('；')}`);
  assert.equal(layers, drawers, `根类数量(${layers}) != 抽屉数量(${drawers})`);
});

test('抽屉皮肤规则双根（壳 + 抽屉根类）', () => {
  const css = readFileSync(new URL('../src/styles/wechat-flat.css', import.meta.url), 'utf8');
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
