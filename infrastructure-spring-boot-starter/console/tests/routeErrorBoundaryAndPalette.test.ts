import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { platformLinkErrorText } from '../src/pages/platformLinksView.ts';
import { isHotkeyTargetActive } from '../src/hooks/usePageHotkeys.ts';
import { stripComments } from './helpers/sourceText.ts';

test('platformLinkErrorText 对 DATA_STORE_UNAVAILABLE 走统一 failureHints 中文提示而非「未知状态」', () => {
  const msg = platformLinkErrorText('DATA_STORE_UNAVAILABLE');
  assert.doesNotMatch(msg, /未知状态/, `不应落入未知状态兜底，实际=${msg}`);
  assert.match(msg, /数据存储暂时不可用/, `应复用 failureHints 标准中文提示，实际=${msg}`);
});

test('KeepAlive 多页共存下 isHotkeyTargetActive 仅激活当前可见页（Review Focus #5）', () => {
  const makeNode = (hidden: boolean) => ({
    closest(selector: string) {
      if (selector !== '.infra-keepalive-page') return null;
      return {
        hasAttribute(attr: string) {
          return attr === 'hidden' && hidden;
        },
      };
    },
  });

  const hiddenPageHost = makeNode(true);
  const visiblePageHost = makeNode(false);

  assert.equal(isHotkeyTargetActive(hiddenPageHost), false, '隐藏 KeepAlive 页不得抢占 ⌘K');
  assert.equal(isHotkeyTargetActive(visiblePageHost), true, '当前可见 KeepAlive 页必须响应 ⌘K');
  assert.equal(isHotkeyTargetActive(null), true, '非 KeepAlive 独立挂载页默认允许响应');

  const paletteSrc = stripComments(readFileSync(new URL('../src/components/CommandPalette.tsx', import.meta.url), 'utf8'));
  assert.match(
    paletteSrc,
    /usePageHotkeys\(hostRef,\s*\[/,
    'QuickCommandPalette 必须传实例自身的 hostRef，不能传全局共享 selector .infra-quick-palette-host',
  );
});

test('RouteErrorBoundary 存在且实现完整错误捕获与一键恢复契约', () => {
  const src = stripComments(readFileSync(new URL('../src/components/RouteErrorBoundary.tsx', import.meta.url), 'utf8'));
  assert.match(src, /getDerivedStateFromError/, '必须实现 getDerivedStateFromError');
  assert.match(src, /componentDidCatch/, '必须实现 componentDidCatch');
  assert.match(src, /重新加载页面|重试/, '必须提供恢复操作按钮');

  const appSrc = stripComments(readFileSync(new URL('../src/ConsoleApp.tsx', import.meta.url), 'utf8'));
  assert.match(appSrc, /const ConnectionsPage = React\.lazy\(/, 'ConnectionsPage 必须改为 React.lazy 首屏懒加载');
  assert.match(appSrc, /<RouteErrorBoundary/, '每个 KeepAlive 路由页必须包裹 RouteErrorBoundary');
  assert.match(appSrc, /<SourcesPage active=\{/, 'SourcesPage 必须接收 active 以在隐藏态暂停 SSE');
  assert.match(appSrc, /<PipelinePage active=\{/, 'PipelinePage 必须接收 active 以在隐藏态暂停轮询');
});
