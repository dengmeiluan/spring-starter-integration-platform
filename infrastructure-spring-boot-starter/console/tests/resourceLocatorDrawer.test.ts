import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const resourceLocatorPage = readFileSync(
  new URL('../src/pages/ResourceLocatorPage.tsx', import.meta.url),
  'utf8',
);

test('renders the table comment above the field structure tabs', () => {
  assert.match(
    resourceLocatorPage,
    /tableMetadata\?\.tableComment[\s\S]{0,400}?ellipsis=\{\{ rows: 2, expandable: true, symbol: '展开' \}\}/,
  );
});

test('exposes a comment column in the field structure table', () => {
  // 第四十八轮：备注列挂列宽记忆（默认 220 保留，可拖拽覆盖）
  assert.match(
    resourceLocatorPage,
    /dataIndex: 'comment',\s*\n\s*width: defColWidths\['def\|comment'\] \?\? 220, ellipsis: true,\s*\n\s*onHeaderCell: \(\) => defResizeProps\('def\|comment'\),/,
  );
});

test('the field search also matches column comments', () => {
  assert.match(
    resourceLocatorPage,
    /\(column\.comment \|\| ''\)\.toLowerCase\(\)\.includes\(normalizedColumnKeyword\)/,
  );
});

test('field table fills the 720 drawer without a horizontal track (2.0.53)', () => {
  // 2.0.53：抽屉 920→720 收窄后，字段表四列在内容宽内自适应（注释列仍有足宽），
  // 横向滚动轨道在详情抽屉里是噪音——scroll 只保留纵滚。
  assert.doesNotMatch(resourceLocatorPage, /scroll=\{\{ x: 920, y: 300 \}\}/);
  assert.match(resourceLocatorPage, /scroll=\{\{ y: 300 \}\}/);
});

test('uses the Ant Design 6 Drawer width prop for the resource detail drawer', () => {
  const drawerTag = resourceLocatorPage.match(/<Drawer[\s\S]*?>/)?.[0];

  assert.ok(drawerTag);
  // 第三十六轮：宽度可拖拽记忆（useResizableDrawer）——undefined 回退默认字符串；
  // 第四十三轮：默认 720→1080（弹窗内表格空间，用户反馈「弹窗要做大一点」）
  assert.match(drawerTag, /width=\{drawerWidth \?\? 'min\(1080px, 100vw\)'\}/);
  // 手柄 div 在 Drawer children 里（非开标签属性）——全文检索
  assert.match(resourceLocatorPage, /className="infra-drawer-resize-handle"/);
});

test('drawer title truncates the logical name and carries type/env/shard badges', () => {
  assert.match(
    resourceLocatorPage,
    /truncateAroundKeyword\(detail\.resource\.logicalResourceName, null, 48\)/,
  );
  assert.match(resourceLocatorPage, /infra-resource-drawer-badges/);
  assert.match(resourceLocatorPage, /resourceTypeLabel\(detail\.resource\.resourceType\)/);
  assert.match(resourceLocatorPage, /envBadges\(detail\.resource\.environments/);
  assert.match(resourceLocatorPage, /shardBadge\(detail\.resource\.shardPatterns/);
});

test('drawer footer carries the primary find-connection action with resource context', () => {
  // 2.0.53 第六轮：主操作从头部 extra 沉底 DrawerFooter（连接侧五抽屉同款语言）
  assert.match(resourceLocatorPage, /footer=\{detail \? \(/);
  assert.match(resourceLocatorPage, /<DrawerFooter>/);
  // Task 10：跳转携带来源元信息（from），连接中心据此渲染来源条并可返回本页。
  // B1：from.path 由 locatorReturnPath(query) 生成，带上当前完整筛选查询，返回时原样恢复搜索状态。
  // 220 批：navigate → goConnections（postMessage 门户桥+内部兜底双轨，IAB 丢 query 修复）
  assert.match(
    resourceLocatorPage,
    /goConnections\(buildResourceToConnectionUrl\(\{[\s\S]{0,220}\.\.\.detail\.resource,[\s\S]{0,220}from: \{[\s\S]{0,220}path: locatorReturnPath\(query\),[\s\S]{0,220}label: `\$\{detail\.resource\.resourceName\} 资源详情`,/,
  );
  // 220 批：三个跳连接中心调用点全走 goConnections 双轨出口，不得有裸 navigate 回潮
  assert.doesNotMatch(resourceLocatorPage, /navigate\(buildResourceToConnectionUrl/);
  assert.match(resourceLocatorPage, /postCrossModuleNavToHost\(shimUrl\)/);
  // 负向锁：主操作不得回潮到头部 extra（旧位置删除而非改名，防"双挂"回潮）
  assert.doesNotMatch(resourceLocatorPage, /extra=\{detail \? \(/);
});

test('drawer opens on the merged locations tab by default', () => {
  assert.match(resourceLocatorPage, /useState<ResourceDetailTabKey>\('locations'\)/);
  // 记忆性审计#2（2026-09-04）：显式 tab 优先，未指定时落回上次停留 tab（ref 记忆）
  assert.match(resourceLocatorPage, /setDetailTabKey\(tabKey \|\| lastDetailTabKeyRef\.current \|\| 'locations'\)/);
  assert.match(resourceLocatorPage, /lastDetailTabKeyRef\.current = next/);
});
