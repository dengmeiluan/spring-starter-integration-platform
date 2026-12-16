// 折叠分节单源守卫（2026-12-02 收编）。
//
// <h3>为什么要守卫</h3> 「点标题开合」此前三族各写一套 details/summary：
// MCP 的 .mcp-details（无指示符/单行省略/无 focus 处理）、Sources 的 .sources-guide-fold
// （› 指示符 + focus 环）、资源面板 .infra-panel-section-fold（DownOutlined caret +
// 受控 preventDefault）——同一交互三种指示语言。现统一为 components/FoldSection.tsx：
// 指示符（›，open 转 90°）、光标、字阶、focus-visible 内描边只有一份（polish.css .infra-fold*），
// host 只表达内容与布局差异（受控 onToggle / 非受控原生 / 静态 open 原样下传）。
//
// <h3>判据</h3>
// ① 全源扫描：除 components/FoldSection.tsx 外不许出现裸 `<details`。
// ② 折叠头外观不许回到各宿主 CSS：`.mcp-details-summary`/`.sources-guide-title`/
//    `.infra-panel-section-head` 不许再声明 cursor/list-style/::before 指示符。
// ③ 组件契约：受控档 preventDefault + aria-expanded；非受控档原生开合。
// ④ 负控（历史留档）：临时文件裸 details 会被咬。
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { stripComments } from './helpers/sourceText.ts';

const here = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(here, '../src');
const read = (rel: string) => stripComments(fs.readFileSync(path.join(SRC, rel), 'utf8'));

function listSources(): string[] {
  return fs.readdirSync(SRC, { recursive: true })
    .map((p) => String(p).replace(/\\/g, '/'))
    .filter((p) => /\.tsx?$/.test(p) && !p.endsWith('.d.ts'));
}

test('折叠分节单源：除 components/FoldSection.tsx 外不许裸 <details', () => {
  const offenders: string[] = [];
  for (const rel of listSources()) {
    if (rel === 'components/FoldSection.tsx') {
      continue;
    }
    if (/<details(?=[\s>])/.test(read(rel))) {
      offenders.push(rel);
    }
  }
  assert.deepEqual(offenders, [], `裸 <details> 回潮（改用 components/FoldSection）：${offenders.join(', ')}`);
});

test('折叠头外观单源：宿主 CSS 不许再声明 cursor/list-style/指示符', () => {
  const offenders: string[] = [];
  for (const rel of fs.readdirSync(path.join(SRC, 'styles')).filter((f) => f.endsWith('.css')).map((f) => `styles/${f}`)) {
    const css = read(rel);
    for (const sel of ['.mcp-details-summary', '.sources-guide-title', '.infra-panel-section-head']) {
      const block = new RegExp(`\\${sel}\\s*\\{([^}]*)\\}`).exec(css)?.[1] ?? '';
      if (/cursor:\s*pointer|list-style:|::before/.test(block)) {
        offenders.push(`${rel} ${sel}`);
      }
    }
  }
  assert.deepEqual(offenders, [], `折叠头外观出现第二处声明（应在 polish.css .infra-fold*）：${offenders.join(', ')}`);
});

test('组件契约：受控档 preventDefault + aria-expanded；非受控档原生开合', () => {
  const src = read('components/FoldSection.tsx');
  assert.match(src, /event\.preventDefault\(\)/, '受控档必须 preventDefault（否则原生开合覆盖受控 state）');
  assert.match(src, /onToggle\(!open\)/, '受控档必须把取反值上抛，开合由外部 state 决定');
  assert.match(src, /aria-expanded=\{onToggle \? open : undefined\}/, '受控档才挂 aria-expanded（非受控由原生 details 表达）');
  assert.match(src, /className=\{`infra-fold/, '必须落单源类 infra-fold');
});
