import { readFileSync } from 'node:fs';
import { fileURLToPath, URL } from 'node:url';
import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

/*
 * 版本徽标：构建期从 starter 的 pom 读 project version（发布件的真相），连同构建时刻注入。
 * 保证界面显示的构建版本与打包出的 Maven 产物完全一致。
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
    // 禁止将开发态公共目录打进生产发布 jar。
    copyPublicDir: false,
  },
  server: {
    port: 5174,
    strictPort: true,
    proxy: {
      // 本地开发默认代理到 demo-host / 宿主服务（可用 INFRA_DEV_PROXY_TARGET 覆盖）
      '/api': { target: process.env.INFRA_DEV_PROXY_TARGET || 'http://127.0.0.1:8080', changeOrigin: true },
      '/ws': { target: (process.env.INFRA_DEV_PROXY_TARGET || 'http://127.0.0.1:8080').replace(/^http/, 'ws'), ws: true },
    },
  },
});
