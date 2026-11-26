import React from 'react';

/** Demo helper: imitates an application writing to production. */
export default function TrafficControls({ traffic, onStart, onStop, onBurst, mode, onMode }) {
  return (
    <div className="traffic" role="group" aria-label="Demo traffic">
      <span className="muted small">Demo traffic</span>
      <select value={mode} onChange={(e) => onMode(e.target.value)} aria-label="Traffic mode" disabled={traffic.running}>
        <option value="synthetic">synthetic (no Kafka)</option>
        <option value="prod">prod DB → Debezium → Kafka</option>
      </select>
      {traffic.running ? (
        <button className="btn btn-danger btn-sm" onClick={onStop}>
          ■ Stop
        </button>
      ) : (
        <button className="btn btn-primary btn-sm" onClick={() => onStart(mode)}>
          ▶ Start
        </button>
      )}
      <button className="btn btn-ghost btn-sm" onClick={onBurst} title="Send 25 events at once">
        Burst ×25
      </button>
    </div>
  );
}
