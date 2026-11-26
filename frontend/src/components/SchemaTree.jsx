import React from 'react';

/** Current schema of the shadow database (refreshes after every applied migration). */
export default function SchemaTree({ schema }) {
  return (
    <section className="panel schema" aria-label="Shadow schema">
      <header className="panel-head">
        <h2>Shadow Schema</h2>
      </header>
      {(!schema || schema.length === 0) && <p className="muted small">No schema loaded.</p>}
      <div className="tree">
        {(schema || []).map((t) => (
          <details key={t.name} open>
            <summary>
              {t.name} <span className="muted">({t.columns.length})</span>
            </summary>
            <ul>
              {t.columns.map((c) => (
                <li key={c.name} title={`${c.type}${c.nullable ? '' : ' NOT NULL'}`}>
                  <span className="col">{c.name}</span>
                  <span className="type">{c.type}</span>
                  {c.primaryKey && <span className="badge">PK</span>}
                </li>
              ))}
            </ul>
          </details>
        ))}
      </div>
    </section>
  );
}
