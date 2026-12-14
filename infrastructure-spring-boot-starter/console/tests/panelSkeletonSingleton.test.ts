import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripComments } from './helpers/sourceText.ts';
import test from 'node:test';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

/**
 * 面板/抽屉「首载占位」单例契约（2026-11-27「同类数据同一组件」）。
 *
 * 收敛前同一语义三种占位：
 * - 居中转圈：`.page-loading` + `<Spin />`（资源详情 Tabs 四个面板、分布抽屉 ×2、
 *   资源详情面板，共 8 处）；
 * - 资源目录自造包装：`.infra-resource-skeleton` + 裸 Skeleton；
 * - 相邻面板（详情/内容检索）已是裸 Skeleton。
 * 同一「面板未就绪」三种节奏与占位高度，加载时页面先跳一下。
 *
 * 收敛后：{@link PanelSkeleton} 一份（antd Skeleton 尊重 prefers-reduced-motion，
 * 门禁按 `.ant-skeleton` 判就绪）+ 单一包装类 `.console-panel-skeleton`；
 * 行数由宿主按内容密度给。
 */
const read = (file: string) => stripComments(
  readFileSync(new URL(`../src/${file}`, import.meta.url), 'utf8'),
).replace(/\r\n/g, '\n');

const HOSTS = [
  'components/ResourceDetailPanels.tsx',
  'features/resource-locator/ResourceDistributionDrawers.tsx',
  'pages/ResourceLocatorPage.tsx',
];

test('三个宿主首载占位全部走 PanelSkeleton', () => {
  for (const file of HOSTS) {
    const source = file === 'pages/ResourceLocatorPage.tsx' ? resourceLocatorImplementationSource() : read(file);
    assert.match(source, /import \{ PanelSkeleton \} from/, `${file}：未 import PanelSkeleton`);
    assert.match(source, /<PanelSkeleton\b/, `${file}：没有 PanelSkeleton 使用点`);
    assert.doesNotMatch(
      source,
      /className="page-loading"/,
      `${file}：又出现居中转圈页脚（.page-loading + Spin）——首载占位必须给骨架`,
    );
    assert.doesNotMatch(
      source,
      /infra-resource-skeleton/,
      `${file}：资源目录自造骨架包装复活——应走 PanelSkeleton`,
    );
  }
});

test('旧包装类零残留（CSS 只留收编注记）', () => {
  const polish = readFileSync(new URL('../src/styles/polish.css', import.meta.url), 'utf8');
  assert.doesNotMatch(polish, /^\.page-loading\s*\{/m, 'polish.css 里还有 .page-loading 规则');
  const locator = readFileSync(new URL('../src/styles/resource-locator.css', import.meta.url), 'utf8');
  assert.doesNotMatch(locator, /^\.infra-resource-skeleton\s*\{/m, 'resource-locator.css 里还有 .infra-resource-skeleton 规则');
});

test('PanelSkeleton 基座：antd Skeleton + status 语义 + 单一包装类（双根作用域）', () => {
  const source = read('components/console/PanelSkeleton.tsx');
  assert.match(source, /<Skeleton active title=\{(title|false)\} paragraph=\{\{ rows \}\} \/>/, '必须用 antd Skeleton（门禁按 .ant-skeleton 判就绪）');
  assert.match(source, /role="status"/, '加载占位必须带 status 角色');
  assert.match(source, /aria-label=\{ariaLabel\}/, '缺无障碍标签透传');
  assert.match(source, /console-panel-skeleton/, '缺统一包装类');
  const css = readFileSync(new URL('../src/styles/control-plane.css', import.meta.url), 'utf8');
  assert.match(
    css,
    /body :is\(\.infra-console-shell, \.infra-console-layer\) \.console-panel-skeleton/,
    'CSS 必须双根（抽屉 portal 也要命中）',
  );
});
