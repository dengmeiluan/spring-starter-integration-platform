import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import ts from 'typescript';

/**
 * 2026-11-13：工具栏调用点改成 `<ToolbarFilters {...toolbarProps} />` —— 属性名不再出现在 JSX 上，
 * 而是由 `useConnectionToolbarProps` 组装。所以守卫要比对的是「装配处传的字段」，
 * 不是「调用点写了几个 =」。这里同时抓两处并求并集：
 *   - 页面调用点上**显式**写的属性（插槽）；
 *   - 装配 hook 的 return 对象里的字段（`useConnectionToolbarProps`）。
 * 断言语义不变：契约里的每一项都必须在这两处之一出现。
 */
function assembledProps(file) {
  const text = readFileSync(file, 'utf8');
  const start = text.indexOf('return useMemo<ToolbarFiltersProps>(() => ({');
  if (start < 0) return [];
  const bodyStart = text.indexOf('({', start) + 2;
  let depth = 1;
  let end = bodyStart;
  for (let i = bodyStart; i < text.length; i += 1) {
    if (text[i] === '{') depth += 1;
    if (text[i] === '}') {
      depth -= 1;
      if (depth === 0) { end = i; break; }
    }
  }
  // 装配对象里既有 `xxx:` 也有 ES6 简写 `xxx,`——**两种都得算**。
  // 第一版只抓 `^\s{4}(name):`，把 23 个简写字段全漏了，于是报「漏传了 23 项」：
  // 页面是清白的，是守卫的读取口径太窄。（与上一轮「越界读取」是同一类错误的另一面：读取不全。）
  const shorthand = [...text.slice(bodyStart, end).matchAll(/^\s{4}([A-Za-z_][\w]*),\s*$/gm)]
    .map((m) => m[1]);
  const explicit = [...text.slice(bodyStart, end).matchAll(/^\s{4}([A-Za-z_][\w]*):/gm)]
    .map((m) => m[1]);
  return [...explicit, ...shorthand];
}


/**
 * 璋冪敤鐐?鈫?濂戠害 瀹堝崼锛?026-11-13锛夈€? *
 * <h3>瀹冭ˉ鐨勬槸涓婁竴杞暀涓嬬殑娲?/h3>
 * 涓婁竴杞妸 `ToolbarFilters` 鐨?41 涓?`any` 鍐荤粨鎴愮被鍨嬪绾︺€備絾**绫诲瀷鍙繚璇併€屼紶鐨勪笢瑗垮銆?*锛? * 淇濊瘉涓嶄簡銆岃浼犵殑閮戒紶浜嗐€嶏細椤甸潰灏戜紶涓€涓洖璋冩椂 TypeScript 浠嶇劧閫氳繃锛堜紶 undefined 鍦?JSX 閲屽悎娉曪級锛? * 鐩村埌杩愯鏃舵墠鐐搞€傛湰瀹堝崼鎶婃瘡涓皟鐢ㄧ偣**瀹為檯浼犵殑灞炴€у悕**鎶撳嚭鏉ワ紝涓庡绾︽瘮瀵癸細
 * 灏戜竴涓氨绾紝澶氫竴涓紙濂戠害閲屾病鏈夌殑鍚嶅瓧锛変篃绾⑩€斺€斿悗鑰呮剰鍛崇潃濂戠害婕忕櫥璁颁簡銆? *
 * <h3>涓轰粈涔堢敤 TypeScript 缂栬瘧鍣?API 鑰屼笉鏄鍒?/h3>
 * JSX 灞炴€у€奸噷鏈夊璞″瓧闈㈤噺銆佺澶村嚱鏁般€佸祵濂楃粍浠讹紝姝ｅ垯涓€瀹氫細琚煇涓?`/>` 鎴?`}` 楠楀埌
 * 锛堟垜绗竴鐗堟鍒欏彧鎶撳埌 1 涓睘鎬у悕锛屽疄闄呮槸 41 涓級銆? */
const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE_ROOT = resolve(HERE, '..');
const PAGE = join(CONSOLE_ROOT, 'src/pages/ConnectionsPage.tsx');
/** 杩炲甫璇诲彇璋冪敤鐐规墍鍦ㄧ殑涓嬫矇妯″潡锛氱粍浠跺彲鑳藉湪椤甸潰閲岋紝涔熷彲鑳藉湪椤甸潰鎸傝浇鐨勫尯鍩熷３閲屻€?*/
const REGION = join(CONSOLE_ROOT, 'src/features/connections/ConnectionTableRegion.tsx');

function parseFile(file) {
  const text = readFileSync(file, 'utf8');
  return { text, sf: ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true, ts.ScriptKind.TSX) };
}

/** 鎶撴煇鏂囦欢閲屾煇缁勪欢鎵€鏈夎皟鐢ㄧ偣瀹為檯浼犵殑灞炴€у悕銆?*/
function callSitePropsIn(parsed, tagName) {
  const found = [];
  const visit = (node) => {
    if (ts.isJsxElement(node) || ts.isJsxSelfClosingElement(node)) {
      const opening = ts.isJsxElement(node) ? node.openingElement : node;
      if (opening.tagName.getText(parsed.sf) === tagName) {
        found.push(opening.attributes.properties
          .filter((property) => ts.isJsxAttribute(property))
          .map((property) => property.name.getText(parsed.sf)));
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(parsed.sf);
  return found;
}

/**
 * 璇诲绾﹂噷澹版槑鐨勫睘鎬у悕鈥斺€?*鍙彇涓绘帴鍙ｄ綋鍐?*锛屼笉璺ㄥ嚭鍒扮浉閭荤殑绫诲瀷澹版槑銆? *
 * 绗竴鐗堢敤 `/^\s{2}(name)\??:/gm` 鍏ㄦ枃浠舵壂锛屾妸 `ConnectionSelectOption` 鐨? * `label` / `value` 涔熷綋鎴?ToolbarFilters 鐨勫繀濉」锛屼簬鏄畧鍗姤銆屾紡浼犱簡 label, value銆嶁€斺€? * 椤甸潰纭疄鏄竻鐧界殑锛堥偅涓ら」涓嶆槸瀹冪殑 props锛夈€?*瀹堝崼瓒婄晫璇诲彇锛屽氨浼氶€犲嚭鑷繁鐨勮鎶ャ€?*
 */
function contractProps(file, interfaceName) {
  const text = readFileSync(join(CONSOLE_ROOT, file), 'utf8');
  const start = text.indexOf(`export interface ${interfaceName} {`);
  assert.ok(start >= 0, `濂戠害閲屾壘涓嶅埌 interface ${interfaceName}`);
  // 浠庢帴鍙ｅ紑濮嬭姳鎷彿璧凤紝鏁版嫭鍙锋壘鍒板畠鐨勯棴鍚堜綅缃紙鎺ュ彛浣撳唴鍙兘鏈夊祵濂楀璞＄被鍨嬶級
  let depth = 0;
  let bodyStart = -1;
  let body = '';
  for (let i = start; i < text.length; i += 1) {
    const char = text[i];
    if (char === '{') {
      depth += 1;
      if (depth === 1 && bodyStart < 0) {
        bodyStart = i + 1;
      }
    } else if (char === '}') {
      depth -= 1;
      if (depth === 0) {
        body = text.slice(bodyStart, i);
        break;
      }
    }
  }
  // 鍙**椤跺眰**鎴愬憳锛氱缉杩涗袱绌烘牸 + 鍚嶅瓧 + 鍙€?? + 鍐掑彿
  return [...body.matchAll(/^\s{2}([A-Za-z_][\w]*)\??:\s/gm)].map((match) => match[1]);
}

const CASES = [
  {
    component: 'ToolbarFilters',
    contractFile: 'src/features/connections/toolbarFiltersProps.ts',
    interfaceName: 'ToolbarFiltersProps',
    files: [PAGE],
  },
];

for (const { component, contractFile, interfaceName, files } of CASES) {
  test(`${component}：调用点必须把契约里的每一项都传（少传 = 运行时才炸）`, () => {
    const sites = files.flatMap((file) => callSitePropsIn(parseFile(file), component));
    assert.equal(sites.length, 1, `${component} 应有一处调用`);
    const declared = new Set(contractProps(contractFile, interfaceName));
    // 装配 hook 的字段 + 调用点显式属性 一起算（spread 之后属性名不再出现在 JSX 上）
    const passed = new Set([
      ...sites[0],
      ...assembledProps(join(CONSOLE_ROOT, 'src/hooks/useConnectionToolbarProps.ts')),
    ]);

    const missing = [...declared].filter((name) => !passed.has(name));
    const undeclared = [...passed].filter((name) => !declared.has(name));

    assert.deepEqual(missing, [], `${component} 调用点漏传了：${missing.join(', ')}`);
    assert.deepEqual(undeclared, [], `${component} 传了契约里没有的属性：${undeclared.join(', ')}——契约漏登记`);
  });
}

// 2026-11-13：表格与批量条随「表格区域壳」下沉到 ConnectionTableRegion —— 调用点搬到那里了，
// 守卫跟着搬，**上限不减**：迁移中掉参数必须照样红。
const SNELL_CASES = [
  { component: 'ConnectionsTable', file: REGION, minimum: 24 },
  { component: 'ConnectionBatchBar', file: PAGE, minimum: 37 },
];

for (const { component, file, minimum } of SNELL_CASES) {
  test(`${component}：调用点传参数量下限（防止迁移中悄悄掉项）`, () => {
    const sites = callSitePropsIn(parseFile(file), component);
    assert.equal(sites.length, 1, `${component} 应有一处调用`);
    assert.ok(
      sites[0].length >= minimum,
      `${component} 传参从 ${minimum} 掉到 ${sites[0].length}——迁移中丢了参数`,
    );
  });
}