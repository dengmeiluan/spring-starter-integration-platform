import { readFileSync } from 'node:fs';
import { fileURLToPath, URL } from 'node:url';
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

/*
 * 版本徽标（2026-11-24 用户令「quotehub 页面没显示当前版本，不知道升级没」）：
 * 构建期从 starter 的 pom 读 project version（发布件的真相），连同构建时刻注入。
 * 不用 console/package.json 的 version——两套版本号会漂。
 */
const pomXml = readFileSync(fileURLToPath(new URL('../pom.xml', import.meta.url)), 'utf8');
const projectVersion = /<artifactId>infrastructure-spring-boot-starter<\/artifactId>\s*<version>([^<]+)<\/version>/
  .exec(pomXml)?.[1] ?? 'dev';

export default defineConfig({
  plugins: [tailwindcss(), react()],
  define: {
    __INFRA_VERSION__: JSON.stringify(projectVersion),
    __INFRA_BUILT_AT__: JSON.stringify(new Date().toISOString()),
  },
  base: './',
  resolve: {
    alias: [
      // 页面以 BrowserRouter 语义调 useNavigate 且挂载时读 window.location.search（页面零改动
      // 约束）；壳是 hash 路由，真 HashRouter 会把 query 关进 hash 导致挂载解析落空。
      // 故以 shim 替身映射 infra 路径 → 壳 hash + query 落真实 search，不引入 react-router 依赖。
      {
        find: /^react-router$/,
        replacement: fileURLToPath(new URL('./src/shell/reactRouterShim.ts', import.meta.url)),
      },
    ],
  },
  build: {
    outDir: '../src/main/resources/static/infrastructure-console',
    emptyOutDir: true,
    // 2.0.53 第七轮：vendor 拆块——antd+rc 全家桶占主 chunk 大头（此前单块 1.25MB）。
    // 框架代码与业务代码分离：框架块内容跨版本稳定，业务迭代不再打穿浏览器缓存。
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (!id.includes('node_modules')) {
            return undefined;
          }
          if (id.includes('/node_modules/echarts/') || id.includes('/node_modules/zrender/')) {
            return 'echarts';
          }
          if (id.includes('/node_modules/@codemirror/') || id.includes('/node_modules/@lezer/')) {
            return 'codemirror';
          }
          // 注意：@ant-design/icons 必须与 antd 同块——跨块初始化顺序会造成
          // 模块求值 TDZ 白屏（第七轮实测）；框架族整块缓存即可。
          if (id.includes('antd') || id.includes('@rc-component') || id.includes('rc-') || id.includes('@ant-design')) {
            return 'antd';
          }
          return 'vendor';
        },
      },
    },
    // public/debug-login.html 是本地验证工作流的 token 注入页，只随 vite dev
    // （npm run dev）服务，绝不进 jar/产线——2.0.19 曾误随包发布到产线（200 可达），
    // 2.0.20 起 build 不拷 public。本地 jar 验证走 quotehub target/classes 手工放置。
    copyPublicDir: false,
  },
  server: {
    port: 5174,
    strictPort: true,
    proxy: {
      // 7789 是本地验证规范端口（7788 已清理，登录互踢教训）
      '/quotehub/api': { target: 'http://quotehub.innodealing.com', changeOrigin: true },
      '/quotehub/ws': { target: 'ws://quotehub.innodealing.com', ws: true },
    },
  },
});
