import { act, render, screen } from '@testing-library/react';
import { indentWithTab, redo, undo, undoDepth } from '@codemirror/commands';
import { EditorState } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { diagnosticCount } from '@codemirror/lint';
import { getChunks, getOriginalDoc } from '@codemirror/merge';
import { describe, expect, it, vi } from 'vitest';
import CodeMirrorEditor from '../components/code/CodeMirrorEditor';
import CodeMirrorMergeView from '../components/code/CodeMirrorMergeView';

function editorView(element: Element): EditorView {
  const view = EditorView.findFromDOM(element as HTMLElement);
  if (!view) throw new Error('CodeMirror EditorView is missing');
  return view;
}

describe('CodeMirrorEditor', () => {
  it('mounts an editable document and reports actual document edits', () => {
    const onChange = vi.fn();
    render(<CodeMirrorEditor value="port=8080" format="properties" onChange={onChange} />);

    const content = screen.getByRole('textbox', { name: '配置内容' });
    const view = editorView(content);
    expect(view.state.facet(EditorState.readOnly)).toBe(false);
    expect(content).toHaveAttribute('contenteditable', 'true');
    act(() => view.dispatch({ changes: { from: 5, to: 9, insert: '9090' } }));
    expect(onChange).toHaveBeenLastCalledWith('port=9090');
  });

  it('keeps the editor, gutters, and undo stack when wrapping and readonly change', () => {
    const { rerender } = render(<CodeMirrorEditor value="port=8080" format="properties" />);
    const content = screen.getByRole('textbox', { name: '配置内容' });
    const view = editorView(content);
    act(() => view.dispatch({ changes: { from: 0, insert: '# changed\n' } }));
    act(() => { expect(indentWithTab.run?.(view)).toBe(true); });
    expect(undoDepth(view.state)).toBeGreaterThan(0);

    rerender(<CodeMirrorEditor value={view.state.doc.toString()} format="yaml" lineWrapping readOnly />);
    expect(editorView(content)).toBe(view);
    expect(view.state.facet(EditorState.readOnly)).toBe(true);
    expect(content).toHaveAttribute('contenteditable', 'false');
    expect(document.querySelector('[data-line-wrapping="true"]')).toBeInTheDocument();
    expect(document.querySelector('.cm-lineNumbers')).toBeInTheDocument();
    expect(undoDepth(view.state)).toBeGreaterThan(0);

    rerender(<CodeMirrorEditor value={view.state.doc.toString()} format="yaml" lineWrapping />);
    act(() => { expect(undo(view)).toBe(true); });
    act(() => { expect(redo(view)).toBe(true); });
  });

  it('applies diagnostics and navigation without rebuilding the editor', () => {
    const { rerender } = render(<CodeMirrorEditor value={'one\ntwo\nthree'} format="text" />);
    const view = editorView(screen.getByRole('textbox', { name: '配置内容' }));
    rerender(
      <CodeMirrorEditor
        value={'one\ntwo\nthree'}
        activeLine={2}
        issues={[{ level: 'error', line: 2, message: '错误示例' }]}
        ariaLabel="配置原文"
        readOnly
      />,
    );
    expect(editorView(screen.getByRole('textbox', { name: '配置原文' }))).toBe(view);
    expect(view.state.doc.lineAt(view.state.selection.main.head).number).toBe(2);
    expect(diagnosticCount(view.state)).toBe(1);
  });

  it('renders only the viewport for a ten thousand line document', () => {
    const value = Array.from({ length: 10_000 }, (_, i) => `key${i}=value`).join('\n');
    render(<CodeMirrorEditor value={value} format="properties" readOnly height={320} />);
    expect(editorView(screen.getByRole('textbox', { name: '配置内容' })).state.doc.lines).toBe(10_000);
    expect(document.querySelectorAll('.cm-line').length).toBeLessThan(200);
  });
});

describe('CodeMirrorMergeView', () => {
  it('mounts two readonly editors with character-level changes', () => {
    const { container } = render(
      <CodeMirrorMergeView original="jdbc:mysql://localhost:3306/db" modified="jdbc:mysql://localhost:3307/db" />,
    );
    const contents = container.querySelectorAll('.cm-content');
    expect(contents).toHaveLength(2);
    for (const content of contents) {
      expect(editorView(content).state.facet(EditorState.readOnly)).toBe(true);
    }
    const chunks = getChunks(editorView(contents[0]).state)?.chunks;
    expect(chunks).toHaveLength(1);
    const firstChange = chunks?.[0]?.changes[0];
    expect(firstChange).toBeDefined();
    expect((firstChange?.toA ?? 0) - (firstChange?.fromA ?? 0)).toBeLessThan(10);
    expect(container.querySelector('.cm-changedText')).toBeInTheDocument();
  });

  it('updates both documents and switches to the unified inline view', () => {
    const { container, rerender } = render(<CodeMirrorMergeView original="jdbc:mysql://localhost:3306/db" modified="jdbc:mysql://localhost:3307/db" />);
    const firstView = editorView(container.querySelector('.cm-content')!);
    rerender(<CodeMirrorMergeView original="jdbc:mysql://localhost:3308/db" modified="jdbc:mysql://localhost:3309/db" />);
    expect(editorView(container.querySelector('.cm-content')!)).toBe(firstView);
    expect(firstView.state.doc.toString()).toBe('jdbc:mysql://localhost:3308/db');
    rerender(<CodeMirrorMergeView original="jdbc:mysql://localhost:3308/db" modified="jdbc:mysql://localhost:3310/db" mode="unified" />);
    expect(container.querySelectorAll('.cm-content')).toHaveLength(1);
    const view = editorView(container.querySelector('.cm-content')!);
    expect(view.state.doc.toString()).toBe('jdbc:mysql://localhost:3310/db');
    expect(view.state.facet(EditorState.readOnly)).toBe(true);
    expect(getChunks(view.state)?.chunks).toHaveLength(1);
    expect(container.querySelector('.cm-inlineChangedLine')).toBeInTheDocument();
    rerender(<CodeMirrorMergeView original="jdbc:mysql://localhost:3311/db" modified="jdbc:mysql://localhost:3312/db" mode="unified" collapseUnchanged={false} />);
    expect(editorView(container.querySelector('.cm-content')!).state.doc.toString()).toBe('jdbc:mysql://localhost:3312/db');
    expect(getOriginalDoc(view.state).toString()).toBe('jdbc:mysql://localhost:3311/db');
  });
});
