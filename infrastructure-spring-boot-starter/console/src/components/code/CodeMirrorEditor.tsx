import { useEffect, useRef } from 'react';
import { defaultKeymap, history, historyKeymap, indentWithTab } from '@codemirror/commands';
import { json } from '@codemirror/lang-json';
import { yaml } from '@codemirror/lang-yaml';
import { foldGutter, foldKeymap, codeFolding, defaultHighlightStyle, indentOnInput, syntaxHighlighting, StreamLanguage } from '@codemirror/language';
import { lintGutter, setDiagnostics, linter, type Diagnostic } from '@codemirror/lint';
import { properties } from '@codemirror/legacy-modes/mode/properties';
import { shell } from '@codemirror/legacy-modes/mode/shell';
import { sql } from '@codemirror/legacy-modes/mode/sql';
import { xml } from '@codemirror/legacy-modes/mode/xml';
import { search, searchKeymap, SearchQuery, setSearchQuery } from '@codemirror/search';
import { Compartment, EditorState, Transaction, type Extension } from '@codemirror/state';
import { EditorView, drawSelection, highlightActiveLine, highlightActiveLineGutter, keymap, lineNumbers } from '@codemirror/view';
import type { ContentIssue } from '../../features/config-center/contentValidator';

export interface CodeMirrorEditorProps {
  value: string;
  onChange?: (value: string) => void;
  format?: string;
  readOnly?: boolean;
  lineWrapping?: boolean;
  issues?: readonly ContentIssue[];
  ariaLabel?: string;
  searchQuery?: string;
  activeLine?: number;
  onSelectionChange?: (selection: { line: number; column: number; from: number; to: number }) => void;
  className?: string;
  style?: React.CSSProperties;
  height?: number | string;
}

const editorStyle = EditorView.theme({
  '&': {
    color: 'var(--infra-text)',
    backgroundColor: 'var(--infra-bg-code)',
    fontFamily: 'var(--infra-font-mono)',
    fontSize: 'var(--infra-font-size-muted)',
    border: '1px solid var(--infra-border)',
    borderRadius: 'var(--infra-radius-md)',
    height: '100%',
  },
  '.cm-content': { caretColor: 'var(--infra-primary)', minHeight: '1.5em', padding: 'var(--infra-space-3) 0' },
  '.cm-gutters': { color: 'var(--infra-text-tertiary)', backgroundColor: 'var(--infra-bg-code)', borderRight: '1px solid var(--infra-border)', paddingRight: 'var(--infra-space-2)' },
  '.cm-activeLine': { backgroundColor: 'var(--infra-fill)' },
  '.cm-activeLineGutter': { color: 'var(--infra-primary)', backgroundColor: 'var(--infra-primary-bg)' },
  '.cm-scroller': { overflow: 'auto', height: '100%', fontFamily: 'inherit' },
  '.cm-selectionBackground, ::selection': { backgroundColor: 'var(--infra-primary-bg) !important' },
  '.cm-foldPlaceholder': { color: 'var(--infra-text-secondary)', backgroundColor: 'var(--infra-fill-secondary)', border: '1px solid var(--infra-border)' },
  '.cm-tooltip': { backgroundColor: 'var(--infra-panel-bg)', color: 'var(--infra-text)', border: '1px solid var(--infra-border)' },
}, { dark: false });

const darkEditorStyle = EditorView.theme({
  '&': { color: 'var(--infra-text)', backgroundColor: 'var(--infra-bg-code)' },
  '.cm-tooltip': { backgroundColor: 'var(--infra-panel-bg)', color: 'var(--infra-text)', border: '1px solid var(--infra-border)' },
}, { dark: true });

const languageFor = (format: string | undefined): Extension => {
  const normalized = (format ?? '').trim().toLowerCase();
  if (normalized === 'json' || normalized === 'jsonc') return json();
  if (normalized === 'yaml' || normalized === 'yml') return yaml();
  if (normalized === 'properties' || normalized === 'property') return StreamLanguage.define(properties);
  if (normalized === 'sql') return StreamLanguage.define(sql({}));
  if (normalized === 'xml' || normalized === 'html') return StreamLanguage.define(xml);
  if (normalized === 'shell' || normalized === 'sh' || normalized === 'bash') return StreamLanguage.define(shell);
  return [];
};

function diagnosticsFor(state: EditorState, issues: readonly ContentIssue[] | undefined): Diagnostic[] {
  if (!issues?.length) return [];
  return issues.map((issue) => {
    const lineNumber = Math.max(1, Math.min(issue.line, state.doc.lines));
    const line = state.doc.line(lineNumber);
    const end = Math.max(line.from + 1, line.to);
    return {
      from: line.from,
      to: end,
      severity: issue.level === 'error' ? 'error' : issue.level === 'warn' ? 'warning' : 'info',
      message: issue.hint ? `${issue.message}。${issue.hint}` : issue.message,
      source: '配置校验',
    } satisfies Diagnostic;
  });
}

function currentThemeIsDark(): boolean {
  return document.documentElement.dataset.theme === 'dark';
}

export default function CodeMirrorEditor({
  value,
  onChange,
  format,
  readOnly = false,
  lineWrapping = false,
  issues,
  ariaLabel = '配置内容',
  searchQuery,
  activeLine,
  onSelectionChange,
  className,
  style,
  height,
}: CodeMirrorEditorProps) {
  const hostRef = useRef<HTMLDivElement>(null);
  const viewRef = useRef<EditorView | null>(null);
  const valueRef = useRef(value);
  const syncingRef = useRef(false);
  const onChangeRef = useRef(onChange);
  const selectionRef = useRef(onSelectionChange);
  const issuesRef = useRef(issues);
  const languageCompartment = useRef(new Compartment()).current;
  const editableCompartment = useRef(new Compartment()).current;
  const wrappingCompartment = useRef(new Compartment()).current;
  const themeCompartment = useRef(new Compartment()).current;
  const ariaCompartment = useRef(new Compartment()).current;

  useEffect(() => { onChangeRef.current = onChange; }, [onChange]);
  useEffect(() => { selectionRef.current = onSelectionChange; }, [onSelectionChange]);
  useEffect(() => { issuesRef.current = issues; }, [issues]);

  useEffect(() => {
    if (!hostRef.current) return undefined;
    const updateListener = EditorView.updateListener.of((update) => {
      if (update.docChanged) {
        valueRef.current = update.state.doc.toString();
        if (syncingRef.current) syncingRef.current = false;
        else onChangeRef.current?.(valueRef.current);
      }
      if (update.selectionSet) {
        const range = update.state.selection.main;
        const line = update.state.doc.lineAt(range.head);
        selectionRef.current?.({ line: line.number, column: range.head - line.from + 1, from: range.from, to: range.to });
      }
    });
    const view = new EditorView({
      state: EditorState.create({
        doc: value,
        extensions: [
          editorStyle,
          themeCompartment.of(currentThemeIsDark() ? darkEditorStyle : editorStyle),
          languageCompartment.of(languageFor(format)),
          editableCompartment.of([EditorState.readOnly.of(readOnly), EditorView.editable.of(!readOnly)]),
          wrappingCompartment.of(lineWrapping ? EditorView.lineWrapping : []),
          ariaCompartment.of(EditorView.contentAttributes.of({ role: 'textbox', 'aria-label': ariaLabel, spellcheck: 'false' })),
          lineNumbers(),
          highlightActiveLine(),
          highlightActiveLineGutter(),
          drawSelection(),
          foldGutter(),
          codeFolding(),
          indentOnInput(),
          syntaxHighlighting(defaultHighlightStyle, { fallback: true }),
          history(),
          linter(null),
          lintGutter(),
          search({ top: true }),
          keymap.of([...defaultKeymap, ...historyKeymap, ...searchKeymap, ...foldKeymap, indentWithTab]),
          updateListener,
        ],
      }),
      parent: hostRef.current,
    });
    viewRef.current = view;
    valueRef.current = value;
    view.dispatch({ effects: setDiagnostics(view.state, diagnosticsFor(view.state, issuesRef.current)).effects });
    if (searchQuery) view.dispatch({ effects: setSearchQuery.of(new SearchQuery({ search: searchQuery })) });
    return () => {
      view.destroy();
      viewRef.current = null;
    };
    // The editor is deliberately created once. Compartment effects below update its mode.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const view = viewRef.current;
    if (!view) return;
    if (value !== valueRef.current && value !== view.state.doc.toString()) {
      syncingRef.current = true;
      view.dispatch({ changes: { from: 0, to: view.state.doc.length, insert: value }, annotations: Transaction.addToHistory.of(false) });
      valueRef.current = value;
    }
  }, [value]);

  useEffect(() => {
    const view = viewRef.current;
    if (!view) return;
    view.dispatch({ effects: [
      languageCompartment.reconfigure(languageFor(format)),
      editableCompartment.reconfigure([EditorState.readOnly.of(readOnly), EditorView.editable.of(!readOnly)]),
      wrappingCompartment.reconfigure(lineWrapping ? EditorView.lineWrapping : []),
      ariaCompartment.reconfigure(EditorView.contentAttributes.of({ role: 'textbox', 'aria-label': ariaLabel, spellcheck: 'false' })),
    ] });
  }, [ariaLabel, editableCompartment, format, languageCompartment, lineWrapping, readOnly, wrappingCompartment, ariaCompartment]);

  useEffect(() => {
    const view = viewRef.current;
    if (!view) return;
    view.dispatch({ effects: setDiagnostics(view.state, diagnosticsFor(view.state, issues)).effects });
  }, [issues]);

  useEffect(() => {
    const view = viewRef.current;
    if (!view || searchQuery == null) return;
    view.dispatch({ effects: setSearchQuery.of(new SearchQuery({ search: searchQuery })) });
  }, [searchQuery]);

  useEffect(() => {
    const view = viewRef.current;
    if (!view || !activeLine || activeLine < 1 || activeLine > view.state.doc.lines) return;
    const line = view.state.doc.line(activeLine);
    view.dispatch({ selection: { anchor: line.from }, effects: EditorView.scrollIntoView(line.from, { y: 'center' }) });
  }, [activeLine]);

  useEffect(() => {
    const view = viewRef.current;
    if (!view) return;
    const observer = new MutationObserver(() => {
      view.dispatch({ effects: themeCompartment.reconfigure(currentThemeIsDark() ? darkEditorStyle : editorStyle) });
    });
    observer.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
    return () => observer.disconnect();
  }, [themeCompartment]);

  const classes = ['infra-code-mirror', className].filter(Boolean).join(' ');
  return <div ref={hostRef} className={classes} style={{ ...style, height: height ?? style?.height }} data-format={format ?? 'text'} data-line-wrapping={lineWrapping ? 'true' : 'false'} />;
}

