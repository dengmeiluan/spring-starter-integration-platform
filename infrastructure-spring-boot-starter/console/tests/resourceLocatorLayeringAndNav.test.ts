import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';
import { resourceLocatorImplementationSource } from './helpers/resourceLocatorSource.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const source = resourceLocatorImplementationSource();

// 2026-11-20 用户令「扁平化不代表没有高亮区分：属性定义/元数据/键值配置要分层」——
// 本文件钉资源域四刀的新契约（既有 page contract 未覆盖，防后续回退）。

// 刀1：位置卡元数据分层——命名空间/Nacos 坐标是机器值（<code> 等宽 + 一键复制），
// 安全属性等人类可读值保持裸文本
test('位置卡元数据：命名空间/Nacos 坐标机器值等宽呈现并复制原始坐标（不带合并行全角括号注释）', () => {
  // 波14 W-A7 任务8：判据从「中文化 label 匹配」改为原始 key（LocatorMetadataRow
  // 新增 key 字段）——文案改版不再影响判定，且新键后端先上线时不会误入坐标档
  assert.match(source, /machineCopy = row\.key === 'namespace'/);
  assert.match(source, /: row\.key === 'nacosCoordinate'/);
  // Nacos 坐标复制原始两段拼接（与 detailMetadataRows 的显示值同一构造）
  assert.match(source, /\[location\.group, location\.dataId\]\.filter\(Boolean\)\.join\(','\)/);
  assert.match(source, /<code>\{row\.value\}<\/code>/);
  // 复制钮沿用同抽屉实例名/父级路径先例形态（2026-12-02 收敛到 CopyButton 单组件，
  // 可访问名仍带具体 label、复制仍走 copySafeIdentifier——意图不变，只换了按钮外壳）
  assert.match(source, /label=\{`复制\$\{row\.label\}`\}/);
  assert.match(source, /copySafeIdentifier\(machineCopy, row\.label\)/);
  // 非机器值走类型档 span（metadataValueKind 判 number/datetime/identifier/text）
  assert.match(source, /data-kind=\{metadataValueKind\(row\.key\)\}/);
});

// 刀2：资源抽屉「身份」kv 的资源名称与抽屉头部 .infra-resource-drawer-name 同一 mono 口径
test('资源抽屉身份 kv：资源名称值包 <code> 归一等宽口径', () => {
  // 2026-12-08：收编为单一 4 列横向列头概览表（KeyValueList columns={4}），资源名称条目仍包 <code> + mono: true。
  assert.match(
    source,
    /\{\s*key: 'name',\s*label: '资源名称',\s*value: <code>\{detail\.resource\.resourceName\}<\/code>,\s*mono: true\s*\}/,
  );
});

// 刀3：页头「多源 N」弹层与读数带「来源」弹层是同一来源维度的两个入口——
// 检索+分批复用 sourcePickerView 且共用同一对 state，不再全量铺开
test('页头多源弹层：sourcePickerView 检索+分批对齐读数带入口（共用 sourceFilter/sourceReveal）', () => {
  assert.match(source, /sourceCountsForPicker = useMemo\(/);
  // sourceCounts 的量纲 logicalCount 适配成 sourcePickerView 的 itemCount 口径
  assert.match(source, /itemCount: source\.logicalCount/);
  // 弹层列表走筛后可见集，不再全量 map
  assert.match(source, /sourceCountsForPicker\.visible\.map\(\(source\) =>/);
  // 检索框绑定共用 state；输入即重置分批
  assert.match(source, /value=\{sourceFilter\}/);
  assert.match(source, /setSourceReveal\(SOURCE_REVEAL_STEP\)/);
  // 2026-12-03 收编 ShowMoreRow：label 改为模板字符串（${…}）。
  assert.match(source, /显示更多（还有 \$\{sourceCountsForPicker\.remaining\} 个）/);
});

// 刀4：资源→配置打通——位置行三坐标齐全时「查看配置」走 cc-* 深链，
// 复用连接中心 W3 connectionConfigProfileUrl（cc-ns/cc-group/cc-kw 同一 URL 契约）
test('位置行声明配置：三坐标齐全才渲染「查看配置」，cc-* 深链复用 connectionConfigProfileUrl', () => {
  assert.match(source, /import \{ connectionConfigProfileUrl \} from '\.\.\/\.\.\/features\/connections\/connectionColumnRenderers'/);
  assert.match(source, /const locationConfigProfileUrl = \(location: \{/);
  // 缺任一坐标返回 null，调用方不渲染入口（W3「缺字段不降级成灰项」同一判例）
  assert.match(source, /if \(!namespaceId \|\| !group \|\| !dataId\) \{/);
  // 波12 from 往返环：资源侧入口标注来源（配置页消费端点亮「← 返回 资源中心」）
  assert.match(
    source,
    /return connectionConfigProfileUrl\(\s*\{ namespaceId, group, dataId \},\s*\{ path: RESOURCE_LOCATOR_PATH, label: '资源中心' \},\s*\);/,
  );
  assert.match(source, /\{locationConfigProfileUrl\(source\) \? \(/);
  assert.match(source, /navigate\(target\)/);
});
