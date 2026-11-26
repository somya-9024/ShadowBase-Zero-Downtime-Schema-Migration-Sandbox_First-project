import React from 'react';

const LABEL = { HIGH: 'High risk', MEDIUM: 'Warning', LOW: 'Note', INFO: 'Info' };

/** Static-analysis findings (JSqlParser AST on the server). Click a finding to jump to its line. */
export default function AnalysisPanel({ analysis, onJump }) {
  const warnings = (analysis && analysis.warnings) || [];

  return (
    <section className="panel analysis" aria-label="Migration analysis">
      <header className="panel-head">
        <h2>
          AST Analysis{' '}
          {analysis && (
            <span className={`pill ${analysis.blocking ? 'pill-bad' : warnings.length ? 'pill-warn' : 'pill-ok'}`}>
              {analysis.blocking ? 'risky' : warnings.length ? 'review' : 'looks safe'}
            </span>
          )}
        </h2>
      </header>
      {warnings.length === 0 ? (
        <p className="muted small">
          {analysis
            ? `${analysis.statementCount} statement(s) analysed - no risky changes detected.`
            : 'Start typing a migration to analyse it.'}
        </p>
      ) : (
        <ul className="warnings">
          {warnings.map((w, i) => (
            <li key={`${w.code}-${w.line}-${i}`} className={`warning warning-${w.severity.toLowerCase()}`}>
              <button type="button" onClick={() => onJump && onJump(w.line)} title="Go to line">
                <span className="sev">{LABEL[w.severity] || w.severity}</span>
                <span className="wmsg">{w.message}</span>
                <span className="wline">L{w.line}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
