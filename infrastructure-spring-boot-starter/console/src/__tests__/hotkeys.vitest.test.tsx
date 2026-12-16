import { act, render } from '@testing-library/react';
import { useRef } from 'react';
import { HotkeysProvider } from 'react-hotkeys-hook';
import { describe, expect, it, vi } from 'vitest';
import { displayHotkeyKeys } from '../features/hotkeys';
import { usePageHotkeys } from '../hooks/usePageHotkeys';

describe('page hotkeys', () => {
  it('ignores extra modifiers and triggers the registered mod+k shortcut', () => {
    const onTrigger = vi.fn();

    function Page() {
      const root = useRef<HTMLDivElement>(null);
      usePageHotkeys(root, [{ id: 'palette', onTrigger }]);
      return <div ref={root} className="infra-keepalive-page" />;
    }

    render(
      <HotkeysProvider>
        <Page />
      </HotkeysProvider>,
    );

    act(() => {
      document.body.dispatchEvent(new KeyboardEvent('keydown', {
        key: 'k',
        code: 'KeyK',
        ctrlKey: true,
        shiftKey: true,
        bubbles: true,
      }));
    });
    expect(onTrigger).not.toHaveBeenCalled();

    act(() => {
      document.body.dispatchEvent(new KeyboardEvent('keydown', {
        key: 'k',
        code: 'KeyK',
        ctrlKey: true,
        bubbles: true,
      }));
    });
    expect(onTrigger).toHaveBeenCalledOnce();
  });

  it('formats modifier keys for macOS and Windows', () => {
    expect(displayHotkeyKeys('mod+k', 'MacIntel')).toBe('⌘ K');
    expect(displayHotkeyKeys('mod+k', 'Win32')).toBe('Ctrl K');
  });
});
