import React from 'react';
import { formatCount, formatPercent, rateLevel } from '../utils/format.js';

export function Sparkline({ values, width = 240, height = 48 }) {
  if (!values || values.length < 2) {
    return <svg className="spark" width={width} height={height} aria-label="throughput chart" />;
  }
  const max = Math.max(1, ...values);
  const step = width / (values.length - 1);
  const points = values
    .map((v, i) => `${(i * step).toFixed(1)},${(height - 4 - (v / max) * (height - 8)).toFixed(1)}`)
    .join(' ');
  return (
    <svg
      className="spark"
      width={width}
      height={height}
      viewBox={`0 0 ${width} ${height}`}
      preserveAspectRatio="none"
      aria-label="throughput chart"
    >
      <polyline
        points={points}
        fill="none"
        stroke="currentColor"
        strokeWidth="2.5"
        strokeLinejoin="round"
        strokeLinecap="round"
        vectorEffect="non-scaling-stroke"
      />
    </svg>
  );
}

function Card({ label, value, level, children }) {
  return (
    <div className={`card card-${level || 'neutral'}`}>
      <div className="card-label">{label}</div>
      <div className="card-value">{value}</div>
      {children}
    </div>
  );
}

/** Queries replayed / error rate / throughput for the selected environment + hot production columns. */
export default function MetricsDashboard({ metric, history, usage }) {
  const m = metric || { replayed: 0, failed: 0, errorRate: 0, qps: 0 };
  const columns = (usage && usage.columns) || [];
  const maxCount = Math.max(1, ...columns.map((c) => c.count));

  return (
    <section className="panel metrics" aria-label="Metrics dashboard">
      <header className="panel-head">
        <h2>Replay Metrics</h2>
      </header>
      <div className="cards">
        <Card label="Queries Replayed" value={formatCount(m.replayed)} level="ok" />
        <Card label="Error Rate" value={formatPercent(m.errorRate)} level={rateLevel(m.errorRate)}>
          <div className="card-sub">{formatCount(m.failed)} failed</div>
        </Card>
        <Card label="Prod Events Consumed" value={formatCount(usage ? usage.consumed : 0)} level="neutral" />
        <Card label="Throughput" value={`${(m.qps || 0).toFixed(1)}/s`} level="neutral">
          <Sparkline values={history} />
        </Card>
      </div>

      <h3 className="subhead">Hot production columns</h3>
      {columns.length === 0 ? (
        <p className="muted small">No traffic seen yet.</p>
      ) : (
        <ul className="hot">
          {columns.map((c) => (
            <li key={`${c.table}.${c.column}`}>
              <span className="hot-name">
                {c.table}.<strong>{c.column}</strong>
              </span>
              <span className="hot-bar">
                <span style={{ width: `${(c.count / maxCount) * 100}%` }} />
              </span>
              <span className="hot-count">{formatCount(c.count)}</span>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
