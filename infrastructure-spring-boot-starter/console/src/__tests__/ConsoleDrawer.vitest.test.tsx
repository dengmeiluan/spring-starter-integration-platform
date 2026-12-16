import { App as AntdApp, ConfigProvider } from 'antd';
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { ConsoleDrawer } from '../components/ConsoleDrawer';
import { useConsolePrefsStore } from '../store/consolePrefs.ts';

describe('ConsoleDrawer', () => {
  it('renders the native resizable drawer at its remembered width', async () => {
    useConsolePrefsStore.getState().setDrawerWidth('test.drawer.width', 812);

    render(
      <ConfigProvider>
        <AntdApp>
          <ConsoleDrawer
            open
            title="Drawer test"
            storageKey="test.drawer.width"
          >
            <p>Drawer content</p>
          </ConsoleDrawer>
        </AntdApp>
      </ConfigProvider>,
    );

    expect(await screen.findByText('Drawer content')).toBeVisible();
    expect(document.querySelector('.ant-drawer-content-wrapper')).toHaveStyle({ width: '812px' });
    expect(document.querySelector('.ant-drawer-resizable-dragger')).toBeInTheDocument();
  });
});
