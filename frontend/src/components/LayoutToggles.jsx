import React from 'react';

const ITEMS = [
  ['schema', 'Schema'],
  ['metrics', 'Metrics'],
  ['console', 'Console'],
];

/** Show / hide panels and move the console to the right-hand side. Persisted by the parent. */
export default function LayoutToggles({ layout, onChange }) {
  return (
    <div className="layout-toggles" role="group" aria-label="Layout">
      {ITEMS.map(([key, label]) => (
        <button
          key={key}
          type="button"
          className={`toggle ${layout[key] ? 'on' : ''}`}
          aria-pressed={layout[key]}
          onClick={() => onChange({ ...layout, [key]: !layout[key] })}
        >
          {label}
        </button>
      ))}
      <button
        type="button"
        className={`toggle ${layout.consoleRight ? 'on' : ''}`}
        aria-pressed={layout.consoleRight}
        onClick={() => onChange({ ...layout, consoleRight: !layout.consoleRight })}
        title="Dock the console to the right"
      >
        Console right
      </button>
    </div>
  );
}
