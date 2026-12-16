import { useEffect, useRef } from 'react';
import { defaultKeymap, history, historyKeymap, indentWithTab } from '@codemirror/commands';
import { json } from '@codemirror/lang-json';
import { yaml } from '@codemirror/lang-yaml';
import { codeFolding, defaultHighlightStyle, foldGutter, foldKeymap, indentOnInput, StreamLanguage, syntaxHighlighting } from '@codemirror/language';
import { properties } from '@codemirror/legacy-modes/mode/properties';
import { shell } from '@codemirror/legacy-modes/mode/shell';
import { sql } from '@codemirror/legacy-modes/mode/sql';
import { xml } from '@codemirror/legacy-modes/mode/xml';
import { getOriginalDoc, MergeView, originalDocChangeEffect, unifiedMergeView } from '@codemirror/merge';
import { Compartment, EditorState, Transaction, type Extension } from '@codemirror/state';
import { EditorView, highlightActiveLine, highlightActiveLineGutter, keymap, lineNumbers } from '@codemirror/view';

export interface CodeMirrorMergeViewProps {
  original: string;
  modified: string;
  format?: string;
  mode?: 'split' | 'unified';
  collapseUnchanged?: boolean;
  className?: string;
  style?: React.CSSProperties;
  height?: number | string;
  ariaLabel?: string;
}

const mergeTheme = EditorView.theme({
  '&': { color: 'var(--infra-text)', backgroundColor: 'var(--infra-bg-code)', fontFamily: 'var(--infra-font-mono)', fontSize: 'var(--infra-font-size-muted)' },
  '.cm-content': { padding: 'var(--infra-space-3) 0' },
  '.cm-gutters': { color: 'var(--infra-text-tertiary)', backgroundColor: 'var(--infra-bg-code)', borderRight: '1px solid var(--infra-border)' },
  '.cm-scroller': { overflow: 'auto', fontFamily: 'inherit' },
  '.cm-mergeView': { border: '1px solid var(--infra-border)', borderRadius: 'var(--infra-radius-md)', backgroundColor: 'var(--infra-bg-code)', height: '100%' },
  '.cm-mergeViewEditors': { backgroundColor: 'var(--infra-bg-code)' },
  '&.cm-merge-a.cm-light .cm-changedText, &.cm-light .cm-deletedChunk .cm-deletedText': { background: 'var(--infra-error-bg)', textDecoration: 'underline wavy var(--infra-error)' },
  '&.cm-merge-b.cm-light .cm-changedText': { background: 'var(--infra-success-bg)', textDecoration: 'underline wavy var(--infra-success)' },
  '&.cm-merge-a.cm-dark .cm-changedText, &.cm-dark .cm-deletedChunk .cm-deletedText': { background: 'var(--infra-error-bg)', textDecoration: 'underline wavy var(--infra-error)' },
  '&.cm-merge-b.cm-dark .cm-changedText': { background: 'var(--infra-success-bg)', textDecoration: 'underline wavy var(--infra-success)' },
  '.cm-merge-a .cm-changedLine, .cm-deletedChunk': { backgroundColor: 'var(--infra-error-bg)' },
  '.cm-merge-b .cm-changedLine, .cm-inlineChangedLine': { backgroundColor: 'var(--infra-success-bg)' },
}, { dark: false });

const mergeDarkTheme = EditorView.theme({
  '&': { color: 'var(--infra-text)', backgroundColor: 'var(--infra-bg-code)' },
  '.cm-mergeView, .cm-mergeViewEditors': { backgroundColor: 'var(--infra-bg-code)' },
}, { dark: true });

const mergeLightTheme = EditorView.theme({}, { dark: false });

function languageFor(format: string | undefined): Extension {
  const normalized = (format ?? '').trim().toLowerCase();
  if (normalized === 'json' || normalized === 'jsonc') return json();
  if (normalized === 'yaml' || normalized === 'yml') return yaml();
  if (normalized === 'properties' || normalized === 'property') return StreamLanguage.define(properties);
  if (normalized === 'sql') return StreamLanguage.define(sql({}));
  if (normalized === 'xml' || normalized === 'html') return StreamLanguage.define(xml);
  if (normalized === 'shell' || normalized === 'sh' || normalized === 'bash') return StreamLanguage.define(shell);
  return [];
}

function currentThemeIsDark(): boolean {
  return document.documentElement.dataset.theme === 'dark';
}

function editorExtensions(format: string | undefined, readOnly: boolean, label: string, themeCompartment: Compartment, languageCompartment: Compartment, ariaCompartment: Compartment): Extension[] {
  return [
    mergeTheme,
    themeCompartment.of(currentThemeIsDark() ? mergeDarkTheme : mergeLightTheme),
    languageCompartment.of(languageFor(format)),
    EditorState.readOnly.of(readOnly),
    EditorView.editable.of(!readOnly),
    ariaCompartment.of(EditorView.contentAttributes.of({ role: 'textbox', 'aria-label': label, spellcheck: 'false' })),
    lineNumbers(),
    highlightActiveLine(),
    highlightActiveLineGutter(),
    foldGutter(),
    codeFolding(),
    indentOnInput(),
    syntaxHighlighting(defaultHighlightStyle, { fallback: true }),
    history(),
    keymap.of([...defaultKeymap, ...historyKeymap, ...foldKeymap, indentWithTab]),
  ];
}

function replaceDocument(view: EditorView, value: string): void {
  if (view.state.doc.toString() === value) return;
  view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: value }, annotations: Transaction.addToHistory.of(false) });
}

export default function CodeMirrorMergeView({
  original,
  modified,
  format,
  mode = 'split',
  collapseUnchanged = true,
  className,
  style,
  height,
  ariaLabel = '配置差异',
}: CodeMirrorMergeViewProps) {
  const hostRef = useRef<HTMLDivElement>(null);
  const mergeRef = useRef<MergeView | null>(null);
  const unifiedRef = useRef<EditorView | null>(null);
  const themeCompartment = useRef(new Compartment()).current;
  const languageCompartment = useRef(new Compartment()).current;
  const ariaCompartment = useRef(new Compartment()).current;
  const unifiedMergeCompartment = useRef(new Compartment()).current;

  useEffect(() => {
    if (!hostRef.current) return undefined;
    const mountSplit = () => {
      if (!hostRef.current) return;
      const merge = new MergeView({
        parent: hostRef.current,
        a: { doc: original, extensions: editorExtensions(format, true, `${ariaLabel} 原始内容`, themeCompartment, languageCompartment, ariaCompartment) },
        b: { doc: modified, extensions: editorExtensions(format, true, `${ariaLabel} 修改内容`, themeCompartment, languageCompartment, ariaCompartment) },
        highlightChanges: true,
        gutter: true,
        collapseUnchanged: collapseUnchanged ? { margin: 3, minSize: 4 } : undefined,
      });
      mergeRef.current = merge;
    };
    const mountUnified = () => {
      if (!hostRef.current) return;
      const view = new EditorView({
        parent: hostRef.current,
        state: EditorState.create({
          doc: modified,
          extensions: [
            ...editorExtensions(format, true, ariaLabel, themeCompartment, languageCompartment, ariaCompartment),
            unifiedMergeCompartment.of(unifiedMergeView({
              original,
              allowInlineDiffs: true,
              highlightChanges: true,
              gutter: true,
              collapseUnchanged: collapseUnchanged ? { margin: 3, minSize: 4 } : undefined,
            })),
          ],
        }),
      });
      unifiedRef.current = view;
    };
    if (mode === 'split') mountSplit();
    else mountUnified();
    return () => {
      mergeRef.current?.destroy();
      mergeRef.current = null;
      unifiedRef.current?.destroy();
      unifiedRef.current = null;
    };
    // The view is initialized once per mode. Prop updates are applied below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [mode]);

  useEffect(() => {
    const merge = mergeRef.current;
    const view = unifiedRef.current;
    if (merge) {
      replaceDocument(merge.a, original);
      replaceDocument(merge.b, modified);
      merge.a.dispatch({ effects: languageCompartment.reconfigure(languageFor(format)) });
      merge.b.dispatch({ effects: languageCompartment.reconfigure(languageFor(format)) });
      merge.a.dispatch({ effects: ariaCompartment.reconfigure(EditorView.contentAttributes.of({ role: 'textbox', 'aria-label': `${ariaLabel} 原始内容`, spellcheck: 'false' })) });
      merge.b.dispatch({ effects: ariaCompartment.reconfigure(EditorView.contentAttributes.of({ role: 'textbox', 'aria-label': `${ariaLabel} 修改内容`, spellcheck: 'false' })) });
      merge.reconfigure({
        highlightChanges: true,
        gutter: true,
        collapseUnchanged: collapseUnchanged ? { margin: 3, minSize: 4 } : undefined,
      });
    }
    if (view) {
      replaceDocument(view, modified);
      view.dispatch({ effects: languageCompartment.reconfigure(languageFor(format)) });
      view.dispatch({ effects: ariaCompartment.reconfigure(EditorView.contentAttributes.of({ role: 'textbox', 'aria-label': ariaLabel, spellcheck: 'false' })) });
      const previousOriginal = getOriginalDoc(view.state);
      const changes = view.state.changes({ from: 0, to: previousOriginal.length, insert: original });
      view.dispatch({ effects: originalDocChangeEffect(view.state, changes) });
      view.dispatch({ effects: unifiedMergeCompartment.reconfigure(unifiedMergeView({
        original,
        allowInlineDiffs: true,
        highlightChanges: true,
        gutter: true,
        collapseUnchanged: collapseUnchanged ? { margin: 3, minSize: 4 } : undefined,
      })) });
    }
  }, [ariaLabel, collapseUnchanged, format, languageCompartment, modified, original, ariaCompartment, unifiedMergeCompartment]);

  useEffect(() => {
    const views = mergeRef.current ? [mergeRef.current.a, mergeRef.current.b] : unifiedRef.current ? [unifiedRef.current] : [];
    if (!views.length) return;
    const observer = new MutationObserver(() => {
      const theme = currentThemeIsDark() ? mergeDarkTheme : mergeLightTheme;
      for (const view of views) view.dispatch({ effects: themeCompartment.reconfigure(theme) });
    });
    observer.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
    return () => observer.disconnect();
  }, [themeCompartment, mode]);

  const classes = ['infra-code-mirror-merge', className].filter(Boolean).join(' ');
  return <div ref={hostRef} className={classes} style={{ ...style, height: height ?? style?.height }} data-mode={mode} data-format={format ?? 'text'} />;
}

