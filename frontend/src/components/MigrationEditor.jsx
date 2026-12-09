import React, { useEffect, useImperativeHandle, useRef, forwardRef } from 'react';
import Editor from '@monaco-editor/react';

const SQL_KEYWORDS = [
  'ALTER TABLE', 'ADD COLUMN', 'DROP COLUMN', 'RENAME COLUMN', 'CREATE TABLE', 'CREATE INDEX',
  'DROP TABLE', 'INSERT INTO', 'UPDATE', 'DELETE FROM', 'SELECT', 'FROM', 'WHERE', 'NOT NULL',
  'DEFAULT', 'PRIMARY KEY', 'REFERENCES', 'UNIQUE', 'JOIN', 'ON', 'SET', 'VALUES',
];

/** Editor colours that match the app: deep indigo background, soft pastel syntax colours. */
function defineShadowTheme(monaco) {
  monaco.editor.defineTheme('shadowbase', {
    base: 'vs-dark',
    inherit: true,
    rules: [
      { token: 'keyword', foreground: 'a5a3ff', fontStyle: 'bold' },
      { token: 'keyword.sql', foreground: 'a5a3ff', fontStyle: 'bold' },
      { token: 'comment', foreground: '6d72a8', fontStyle: 'italic' },
      { token: 'string', foreground: '4be3a6' },
      { token: 'string.sql', foreground: '4be3a6' },
      { token: 'number', foreground: 'ffcb6b' },
      { token: 'predefined.sql', foreground: '8ab4ff' },
      { token: 'operator.sql', foreground: 'ff7a90' },
    ],
    colors: {
      'editor.background': '#12132b',
      'editor.foreground': '#dadcff',
      'editorLineNumber.foreground': '#565b94',
      'editorLineNumber.activeForeground': '#a5a3ff',
      'editor.lineHighlightBackground': '#1a1c3d',
      'editor.selectionBackground': '#3d3bf366',
      'editorCursor.foreground': '#a5a3ff',
      'editorGutter.background': '#12132b',
      'minimap.background': '#0f1024',
      'scrollbarSlider.background': '#2a2d5c88',
    },
  });
}

/**
 * IDE-like SQL editor (Microsoft Monaco). Features:
 *  - SQL syntax highlighting, line numbers, minimap
 *  - completion for the live shadow schema (tables / columns)
 *  - analyzer warnings shown as red / yellow squiggles on the offending line
 *  - Ctrl/Cmd+Enter = validate (dry run)
 */
const MigrationEditor = forwardRef(function MigrationEditor(
  { value, onChange, schema, analysis, onValidate, readOnly },
  ref,
) {
  const editorRef = useRef(null);
  const monacoRef = useRef(null);
  const providerRef = useRef(null);
  const schemaRef = useRef(schema);
  const validateRef = useRef(onValidate);

  schemaRef.current = schema;
  validateRef.current = onValidate;

  useImperativeHandle(ref, () => ({
    revealLine(line) {
      const editor = editorRef.current;
      if (!editor) return;
      editor.revealLineInCenter(line);
      editor.setPosition({ lineNumber: line, column: 1 });
      editor.focus();
    },
  }));

  function handleMount(editor, monaco) {
    editorRef.current = editor;
    monacoRef.current = monaco;

    if (providerRef.current) providerRef.current.dispose();
    providerRef.current = monaco.languages.registerCompletionItemProvider('sql', {
      triggerCharacters: ['.', ' '],
      provideCompletionItems(model, position) {
        const word = model.getWordUntilPosition(position);
        const range = {
          startLineNumber: position.lineNumber,
          endLineNumber: position.lineNumber,
          startColumn: word.startColumn,
          endColumn: word.endColumn,
        };
        const kinds = monaco.languages.CompletionItemKind;
        const suggestions = [];
        for (const table of schemaRef.current || []) {
          suggestions.push({
            label: table.name,
            kind: kinds.Struct,
            insertText: table.name,
            detail: `table (${table.columns.length} columns)`,
            range,
          });
          for (const col of table.columns) {
            suggestions.push({
              label: col.name,
              kind: kinds.Field,
              insertText: col.name,
              detail: `${table.name}.${col.name}  ${col.type}${col.primaryKey ? '  PK' : ''}${col.nullable ? '' : '  NOT NULL'}`,
              range,
            });
          }
        }
        for (const kw of SQL_KEYWORDS) {
          suggestions.push({ label: kw, kind: kinds.Keyword, insertText: kw, range });
        }
        return { suggestions };
      },
    });

    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.Enter, () => {
      if (validateRef.current) validateRef.current();
    });
  }

  // analyzer warnings -> editor markers
  useEffect(() => {
    const monaco = monacoRef.current;
    const editor = editorRef.current;
    if (!monaco || !editor || !editor.getModel()) return;
    const model = editor.getModel();
    const severity = {
      HIGH: monaco.MarkerSeverity.Error,
      MEDIUM: monaco.MarkerSeverity.Warning,
      LOW: monaco.MarkerSeverity.Info,
      INFO: monaco.MarkerSeverity.Hint,
    };
    const markers = ((analysis && analysis.warnings) || [])
      .filter((w) => w.line >= 1 && w.line <= model.getLineCount())
      .map((w) => ({
        severity: severity[w.severity] || monaco.MarkerSeverity.Info,
        message: w.message,
        startLineNumber: w.line,
        startColumn: 1,
        endLineNumber: w.line,
        endColumn: model.getLineMaxColumn(w.line),
        source: 'ShadowBase',
      }));
    monaco.editor.setModelMarkers(model, 'shadowbase', markers);
  }, [analysis]);

  useEffect(
    () => () => {
      if (providerRef.current) providerRef.current.dispose();
    },
    [],
  );

  return (
    <Editor
      height="100%"
      defaultLanguage="sql"
      theme="shadowbase"
      beforeMount={defineShadowTheme}
      value={value}
      onChange={(v) => onChange(v ?? '')}
      onMount={handleMount}
      options={{
        readOnly,
        fontSize: 14,
        fontFamily: "'JetBrains Mono', 'Fira Code', Consolas, monospace",
        minimap: { enabled: true },
        scrollBeyondLastLine: false,
        automaticLayout: true,
        wordWrap: 'on',
        tabSize: 2,
        renderLineHighlight: 'all',
        suggestOnTriggerCharacters: true,
        padding: { top: 10 },
      }}
    />
  );
});

export default MigrationEditor;
