import React from 'react';
import { createRoot } from 'react-dom/client';
import dayjs from 'dayjs';
import 'dayjs/locale/zh-cn';
import ConsoleApp from './ConsoleApp';
import 'antd/dist/reset.css';
// 设计令牌先于 theme.css 落地：tokens.css 由 src/design/tokens.ts 生成，
// 声明 --infra-*（唯一来源）与 --qh-*（兼容别名），theme.css 与 pages/*.css 只消费不声明。
import './design/tokens.css';
import './theme.css';

dayjs.locale('zh-cn');

// 首屏渲染前同步预设主题，避免深色记忆用户先闪一帧亮色。
document.documentElement.dataset.theme =
  localStorage.getItem('infra-console-theme') === 'dark' ? 'dark' : 'light';

createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <ConsoleApp />
  </React.StrictMode>,
);
