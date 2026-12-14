import React from 'react';
import { createRoot } from 'react-dom/client';
import dayjs from 'dayjs';
import 'dayjs/locale/zh-cn';
import './styles/tailwind.css';
import ConsoleApp from './ConsoleApp';
import { useConsolePrefsStore } from './store/consolePrefs.ts';

dayjs.locale('zh-cn');

// 首屏渲染前同步预设主题，避免深色记忆用户先闪一帧亮色。
document.documentElement.dataset.theme = useConsolePrefsStore.getState().theme;

createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <ConsoleApp />
  </React.StrictMode>,
);
