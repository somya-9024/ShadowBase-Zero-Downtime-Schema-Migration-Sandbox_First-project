import React, { useEffect, useRef } from 'react';
import { formatTime } from '../utils/format.js';

/**
 * Live terminal: SQL exceptions produced by replaying production traffic on the shadow schema
 * (red), plus migration results and - optionally - successful replays (dim).
 */
export default function ErrorConsole({ lines, showReplays, onToggleReplays, onClear }) {
  const bodyRef = useRef(null);
  const stickRef = useRef(true);

  const visible = lines.filter((l) => showReplays || l.kind !== 'ok');
  const errorCount = lines.filter((l) => l.kind === 'error').length;

  useEffect(() => {
    const el = bodyRef.current;
    if (el && stickRef.current) el.scrollTop = el.scrollHeight;
  }, [visible.length]);

  function handleScroll() {
    const el = bodyRef.current;
    if (!el) return;
    stickRef.current = el.scrollHeight - el.scrollTop - el.clientHeight < 40;
  }

  return (
    <section className="panel console" aria-label="Error console">
      <header className="panel-head">
        <h2>
          Shadow Traffic Console{' '}
          <span className={`pill ${errorCount ? 'pill-bad' : 'pill-ok'}`} data-testid="error-count">
            {errorCount} {errorCount === 1 ? 'error' : 'errors'}
          </span>
        </h2>
        <div className="panel-actions">
          <label className="check">
            <input type="checkbox" checked={showReplays} onChange={(e) => onToggleReplays(e.target.checked)} />
            show successful replays
          </label>
          <button className="btn btn-ghost btn-sm" onClick={onClear}>
            Clear
          </button>
        </div>
      </header>
      <div className="console-body" ref={bodyRef} onScroll={handleScroll} role="log" aria-live="polite">
        {visible.length === 0 && (
          <div className="console-empty">
            $ waiting for shadow traffic... SQL exceptions will appear here in real time.
          </div>
        )}
        {visible.map((l) => (
          <div key={l.id} className={`line line-${l.kind}`}>
            <span className="ts">{formatTime(l.ts)}</span>
            {l.kind === 'error' && (
              <>
                <span className="tag tag-error">ERROR</span>
                <span className="where">
                  {l.table} {l.op}
                </span>
                {l.sqlState && <span className="state">[{l.sqlState}]</span>}
                <span className="msg">{l.message}</span>
                <div className="sql">{l.sql}</div>
              </>
            )}
            {l.kind === 'ok' && (
              <>
                <span className="tag tag-ok">OK</span>
                <span className="where">
                  {l.table} {l.op}
                </span>
                <span className="sql inline">{l.sql}</span>
              </>
            )}
            {(l.kind === 'migration-ok' || l.kind === 'migration-fail' || l.kind === 'info') && (
              <>
                <span className={`tag ${l.kind === 'migration-fail' ? 'tag-error' : 'tag-info'}`}>
                  {l.kind === 'info' ? 'INFO' : 'MIGRATION'}
                </span>
                <span className="msg">{l.message}</span>
              </>
            )}
          </div>
        ))}
      </div>
    </section>
  );
}
