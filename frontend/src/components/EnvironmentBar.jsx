import React, { useState } from 'react';

/** Create / select / pause / reset / destroy shadow environments (each one is a Docker container). */
export default function EnvironmentBar({ envs, selectedId, onSelect, onCreate, onDestroy, onReset, onToggleReplay, busy }) {
  const [name, setName] = useState('');
  const selected = envs.find((e) => e.id === selectedId);
  const starting = selected && selected.status === 'STARTING';

  function submit(e) {
    e.preventDefault();
    onCreate(name.trim());
    setName('');
  }

  return (
    <div className="envbar">
      <div className="env-tabs" role="tablist" aria-label="Shadow environments">
        {envs.map((e) => (
          <button
            key={e.id}
            role="tab"
            aria-selected={e.id === selectedId}
            className={`env-tab ${e.id === selectedId ? 'active' : ''}`}
            onClick={() => onSelect(e.id)}
          >
            <span className={`dot dot-${e.status.toLowerCase()}`} />
            {e.name}
          </button>
        ))}
        <form className="env-new" onSubmit={submit}>
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="new shadow name (optional)"
            aria-label="New environment name"
          />
          <button className="btn btn-primary btn-sm" type="submit" disabled={busy === 'create'}>
            + Spin up shadow DB
          </button>
        </form>
      </div>

      {selected && (
        <div className="env-status">
          <span className={`pill pill-${selected.status === 'READY' ? 'ok' : selected.status === 'FAILED' ? 'bad' : 'warn'}`}>
            {starting && <span className="spinner" />} {selected.status}
          </span>
          <span className="muted small env-msg" title={selected.statusMessage}>
            {selected.statusMessage}
          </span>
          {selected.jdbcUrl && <code className="jdbc small">{selected.jdbcUrl.replace('?loggerLevel=OFF&stringtype=unspecified', '')}</code>}
          <div className="env-actions">
            <button
              className="btn btn-ghost btn-sm"
              disabled={selected.status !== 'READY'}
              onClick={() => onToggleReplay(selected)}
            >
              {selected.replayEnabled ? 'Pause replay' : 'Resume replay'}
            </button>
            <button
              className="btn btn-ghost btn-sm"
              disabled={selected.status === 'STARTING'}
              onClick={() => onReset(selected)}
              title="Drop the shadow schema and re-clone it from production"
            >
              Reset from prod
            </button>
            <button className="btn btn-danger btn-sm" onClick={() => onDestroy(selected)}>
              Destroy
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
