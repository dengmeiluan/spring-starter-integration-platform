/*
 * SoftBreakText 单源契约（2026-12-02 收敛）：
 * 曾 2 处组件定义（ContentSearchPanel / ConfigCenterPage）+ 5 处 inline .map(<wbr />)
 * 克隆，共 7 份同职责实现。现全部收敛到 components/SoftBreakText.tsx（通用展示组件，
 * 不再挂在 config-center 域下）：任何宿主不得本地定义、不得内联拼装 wbr 节点。
 */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (rel: string) =>
  readFileSync(new URL(`../src/${rel}`, import.meta.url), 'utf8');

const HOSTS: Array<[string, RegExp]> = [
  ['pages/ConfigCenterPage.tsx', /from '\.\.\/components\/SoftBreakText'/],
  ['features/config-center/ContentSearchPanel.tsx', /from '\.\.\/\.\.\/components\/SoftBreakText'/],
  ['features/config-center/ConfigPublishStreamDrawer.tsx', /from '\.\.\/\.\.\/components\/SoftBreakText'/],
  ['features/config-center/GroupDiffDrawer.tsx', /from '\.\.\/\.\.\/components\/SoftBreakText'/],
  ['features/config-center/GroupEnvMatrixDrawer.tsx', /from '\.\.\/\.\.\/components\/SoftBreakText'/],
  ['components/ResourceCloudLiveSection.tsx', /from '\.\/SoftBreakText'/],
  ['components/ResourceDetailPanels.tsx', /from '\.\/SoftBreakText'/],
];

test('SoftBreakText 单源：宿主只引入共享组件，不得本地定义或内联拼 wbr', () => {
  for (const [host, importPattern] of HOSTS) {
    const src = read(host);
    assert.match(src, importPattern, `${host} 没从共享模块引入 SoftBreakText`);
    assert.doesNotMatch(
      src,
      /(const|function) SoftBreakText\b/,
      `${host} 又本地定义了一份 SoftBreakText`,
    );
    assert.doesNotMatch(
      src,
      /softBreakPoints\([^)]*\)\.map\(/,
      `${host} 还在内联拼装 wbr 节点（应改用 <SoftBreakText />）`,
    );
  }
});

test('SoftBreakText 本体：复用 softBreakPoints 分词器，插 <wbr />', () => {
  const shared = read('components/SoftBreakText.tsx');
  assert.match(shared, /export function SoftBreakText\(/);
  assert.match(shared, /softBreakPoints\(text\)/);
  assert.match(shared, /<wbr \/>/);
});
