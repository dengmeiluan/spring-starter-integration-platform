import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { stripComments } from './helpers/sourceText.ts';

/**
 * 平板档（641–1100）页头/工具栏占高契约（2026-11-23 v3.7）。
 *
 * <p>实测缺陷：`resource-locator.css` 曾在 ≤900 把页头竖排（flex-direction: column），
 * 与「页头固定单行」冲突——768 实测页头 105px、工具栏 136px，表格到 272px 才开局。
 * 用户反复投诉「上半部分文案占高、不同尺寸不一致」。
 *
 * <p>同批还对比了三个 aside 方案并逐个实拍：
 * ① 硬裁（无 overflow）——「搜索引」半截，最差；
 * ② 横滑 + 隐滚动条——桌面没有触摸手势，仍像被裁；
 * ③ **折行**——信息完整、不裁不淡（采用）。所以这里只守「不得 nowrap 硬裁」。
 *
 * <p>另一个被撤回的方案：把动作行改单行横滑轨 + 右缘渐隐省 40px，768 实拍
 * 「命令面板」被淡成「命令面」——桌面渐隐不是「还有更多」而是**半截词**。
 * 可操作控件一律折行不裁切。
 */
const resourceCss = stripComments(
  readFileSync(new URL('../src/styles/resource-locator.css', import.meta.url), 'utf8'),
);
const flatCss = stripComments(
  readFileSync(new URL('../src/styles/control-plane.css', import.meta.url), 'utf8'),
);

function tabletBand() {
  const match = flatCss.match(
    /@media \(max-width: 1100px\) and \(min-width: 641px\) \{([\s\S]*?)\n\}/,
  );
  assert.ok(match, '找不到 641–1100 媒体块');
  return match[1];
}

test('页头竖排只在手机档（≤640）生效', () => {
  const stackBlock = resourceCss.match(
    /@media \(max-width: (\d+)px\) \{\s*\.infra-page-heading \{\s*align-items: flex-start;\s*flex-direction: column;/,
  );
  assert.ok(stackBlock, '找不到页头竖排规则（可能被删或改了写法）');
  assert.equal(stackBlock[1], '640',
    `页头竖排的断点应为 640（768 实测竖排会把页头撑到 105px），实际 ${stackBlock[1]}`);
});

test('平板档 aside 必须可完整读到（折行或可滚，不许 nowrap 硬裁）', () => {
  const band = tabletBand();
  const asideBlock = band.match(/\.page-masthead-aside \{([\s\S]{0,260}?)\}/);
  assert.ok(asideBlock, '平板档没有 aside 规则');
  const body = asideBlock[1];
  const wraps = /flex-wrap: wrap/.test(body);
  const scrolls = /overflow-x: auto/.test(body);
  assert.ok(wraps || scrolls,
    '平板档 aside 既没折行也没 overflow 兜底——nowrap 内容会被硬裁且不可达');
});

test('平板档不得把动作行改成横滑轨（桌面渐隐=半截词）', () => {
  const band = tabletBand();
  assert.doesNotMatch(band, /\.infra-toolbar-row \{[\s\S]{0,160}?overflow-x: auto/,
    '平板档把动作行改成横滑轨了：≤640 才允许（桌面无触摸横滑，渐隐会变成半截词）');
});
