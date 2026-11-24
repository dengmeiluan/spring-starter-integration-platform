// **在线演示站构建**（2026-11-14）
//
// 产出 `dist/demo/`：一个纯静态目录，可直接丢到 GitHub Pages。
// 它包含：
//   - 真实 `vite build` 产物（与发布到 jar 里的完全同一份代码）
//   - 合成数据层（`demo-backend.mjs`，替换 window.fetch）
//   - 顶部一条**诚实标注**的横幅：这是演示数据，不连任何后端
//
// 为什么不改前端源码加 `DEMO_MODE` 分支：
// 演示是「同一份构建产物 + 一层外部注入」，这样**演示站永远不会和真实控制台分叉**。
// 一旦在源码里开分支，就会慢慢长出「演示能用、生产不行」的差异。
import { execFileSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { build } from 'esbuild';

const HERE = dirname(fileURLToPath(import.meta.url));
const CONSOLE = join(HERE, '..');
const OUT = join(CONSOLE, 'dist', 'demo');
const BUILD_DIR = join(CONSOLE, '..', 'src', 'main', 'resources', 'static', 'infrastructure-console');

console.log('1/4 构建控制台（vite build）…');
execFileSync('npm', ['run', 'build'], { cwd: CONSOLE, stdio: 'inherit', shell: process.platform === 'win32' });

console.log('2/4 复制产物到 dist/demo …');
if (existsSync(OUT)) rmSync(OUT, { recursive: true, force: true });
mkdirSync(OUT, { recursive: true });
cpSync(BUILD_DIR, OUT, { recursive: true });

console.log('3/4 打包合成数据层（esbuild → 单文件 IIFE）…');
const bundled = await build({
  entryPoints: [join(HERE, 'demo-backend.mjs')],
  bundle: true,
  format: 'iife',
  globalName: '__InfraDemo',
  write: false,
  target: ['es2020'],
  logLevel: 'silent',
});
const demoScript = bundled.outputFiles[0].text;

// 找到 vite 产出的入口 JS（index-*.js）与 CSS，注入到 HTML 之前
const indexHtmlPath = join(OUT, 'index.html');
let html = readFileSync(indexHtmlPath, 'utf8');

// 演示横幅 + 合成数据脚本：注入到 <head> 末尾，
// 用 defer 之外的同步脚本，保证在入口模块执行前完成 fetch 替换。
const injection = `
  <!-- 在线演示：合成数据，不连后端。真实部署不包含这一段。 -->
  <style>
    #infra-demo-banner {
      position: fixed; left: 0; right: 0; bottom: 0; z-index: 2147483000;
      display: flex; align-items: center; gap: 10px;
      padding: 8px 14px;
      font: 12px/1.5 "Segoe UI", "PingFang SC", system-ui, sans-serif;
      color: #4a3a00; background: #fdf6e3; border-top: 1px solid #e8d9a8;
    }
    #infra-demo-banner button {
      margin-left: auto; border: 1px solid #c9b98a; border-radius: 6px;
      background: #fff; color: #4a3a00; font: inherit; padding: 2px 10px; cursor: pointer;
    }
    html[data-theme='dark'] #infra-demo-banner {
      color: #f0e2b6; background: #2b2111; border-top-color: #594214;
    }
    html[data-theme='dark'] #infra-demo-banner button {
      background: transparent; border-color: #594214; color: #f0e2b6;
    }
  </style>
  <script>${demoScript}</script>
  <script>
    // 2026-11-23 全栈审计：安装必须**同步**发生在入口 module script 之前。
    // module script 在 DOMContentLoaded 之前执行；此前把它包在 DOMContentLoaded 里，
    // 控制台的 session/connections 请求全部先打到静态服务器 404，演示站只剩空壳
    // （实测根节点 innerHTML=0）。横幅仍等 DOM 就绪再插。
    if (window.__InfraDemo && window.__InfraDemo.installDemoBackend) {
      window.__InfraDemo.installDemoBackend();
    }
    document.addEventListener('DOMContentLoaded', function () {
    var bar = document.createElement('div');
    bar.id = 'infra-demo-banner';
    bar.innerHTML = '<span>演示数据：本页不连接任何后端，全部内容为合成数据。</span>';
    var close = document.createElement('button');
    close.type = 'button';
    close.textContent = '知道了';
    close.onclick = function () { bar.remove(); };
    bar.appendChild(close);
    document.body.appendChild(bar);
  });</script>
`;

html = html.replace('</head>', `${injection}\n</head>`);
writeFileSync(indexHtmlPath, html, 'utf8');

console.log('4/4 完成');
console.log(`  产物目录：${OUT}`);
