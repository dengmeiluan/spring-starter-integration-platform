import { App as AntdApp, ConfigProvider } from 'antd';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactNode } from 'react';
import { HotkeysProvider } from 'react-hotkeys-hook';
import { describe, expect, it, vi } from 'vitest';
import { CommandPalette, QuickCommandPalette } from '../components/CommandPalette';
import { requestCommandPaletteOpen } from '../components/commandPaletteEvents';
import type { PaletteCommand } from '../pages/commandPaletteView';

vi.mock('react-router', () => ({ useNavigate: () => vi.fn() }));
vi.mock('../api/infrastructure', () => ({
  listRecentObjects: vi.fn().mockResolvedValue([]),
  recordRecentObject: vi.fn().mockResolvedValue(undefined),
}));

const renderInAntd = (node: ReactNode) => render(
  <HotkeysProvider>
    <ConfigProvider>
      <AntdApp>{node}</AntdApp>
    </ConfigProvider>
  </HotkeysProvider>,
);

describe('command palettes', () => {
  it('filters quick commands fuzzily and runs the selected command with Enter', async () => {
    const user = userEvent.setup();
    const run = vi.fn();
    renderInAntd(
      <QuickCommandPalette
        actions={[
          { id: 'redis', label: '打开 Redis 集群', keywords: ['cache'], run: vi.fn() },
          { id: 'kafka', label: '打开 Kafka 主题', keywords: ['stream'], run },
        ]}
        navActions={[]}
      />,
    );

    await user.keyboard('{Control>}k{/Control}');
    const input = await screen.findByRole('combobox', { name: '快速动作搜索' });
    await user.type(input, 'kafk');
    expect(screen.getAllByRole('option')).toHaveLength(1);
    expect(screen.getByRole('option')).toHaveTextContent('打开 Kafka 主题');
    expect(screen.getByRole('option').querySelector('mark')).toHaveTextContent('Kafk');
    await user.keyboard('{Enter}');

    expect(run).toHaveBeenCalledOnce();
  });

  it('keeps empty commands and recent items in the same keyboard list as the rendered options', async () => {
    const user = userEvent.setup();
    const onRunCommand = vi.fn();
    const emptyCommands: PaletteCommand[] = Array.from({ length: 5 }, (_, index) => ({
      key: `command-${index + 1}`,
      label: `第${index + 1}条命令`,
      kind: 'custom',
    }));
    renderInAntd(
      <CommandPalette
        open
        onClose={vi.fn()}
        onToggleFilter={vi.fn()}
        onRunCommand={onRunCommand}
        onOpenItem={vi.fn()}
        searchFn={vi.fn().mockResolvedValue([])}
        emptyCommands={emptyCommands}
        recentObjectTypes={['CONNECTION']}
      />,
    );

    const input = await screen.findByRole('combobox', { name: '命令面板搜索' });
    expect(screen.getAllByRole('option')).toHaveLength(5);
    await user.click(input);
    await user.keyboard('{ArrowDown}{ArrowDown}{ArrowDown}{ArrowDown}{Enter}');

    expect(onRunCommand).toHaveBeenCalledWith(emptyCommands[4]);
  });

  it('opens from the left-rail event and ignores it while inactive', async () => {
    const user = userEvent.setup();
    renderInAntd(<QuickCommandPalette actions={[]} />);

    requestCommandPaletteOpen();
    expect(await screen.findByRole('combobox', { name: '快速动作搜索' })).toBeVisible();

    await user.keyboard('{Escape}');
    const { unmount } = renderInAntd(<QuickCommandPalette actions={[]} active={false} />);
    requestCommandPaletteOpen();
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(screen.getAllByRole('combobox', { name: '快速动作搜索' })).toHaveLength(1);
    unmount();
  });

  it('routes the pipeline navigation action after clearing search parameters', async () => {
    const user = userEvent.setup();
    window.history.replaceState(null, '', '/index.html?env=prod#/connections');
    renderInAntd(<QuickCommandPalette actions={[]} />);

    requestCommandPaletteOpen();
    const input = await screen.findByRole('combobox', { name: '快速动作搜索' });
    await user.type(input, '接入链路');
    await user.keyboard('{Enter}');

    expect(window.location.hash).toBe('#/pipeline');
    expect(window.location.search).toBe('');
  });
});
