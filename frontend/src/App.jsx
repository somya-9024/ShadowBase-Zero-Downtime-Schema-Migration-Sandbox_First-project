import React, { useCallback, useEffect, useRef, useState } from 'react';
import { api } from './api.js';
import { useShadowStream } from './hooks/useShadowStream.js';
import { usePersistentState } from './hooks/usePersistentState.js';
import { buildMigrationFile, buildMigrationFilename, downloadText } from './utils/exportScript.js';
import EnvironmentBar from './components/EnvironmentBar.jsx';
import MigrationEditor from './components/MigrationEditor.jsx';
import MetricsDashboard from './components/MetricsDashboard.jsx';
import ErrorConsole from './components/ErrorConsole.jsx';
import AnalysisPanel from './components/AnalysisPanel.jsx';
import SchemaTree from './components/SchemaTree.jsx';
import TrafficControls from './components/TrafficControls.jsx';
import LayoutToggles from './components/LayoutToggles.jsx';
import Verdict from './components/Verdict.jsx';
import { computeVerdict } from './utils/verdict.js';

const DEFAULT_SCRIPT = `-- Write your schema migration here, then press "Validate" (Ctrl/Cmd+Enter).
-- Example: dropping a column that production still writes to will light up the console.
ALTER TABLE customers DROP COLUMN phone;
`;

const MAX_LINES = 500;
let lineSeq = 0;

const upsert = (list, item) =>
  list.some((e) => e.id === item.id) ? list.map((e) => (e.id === item.id ? item : e)) : [...list, item];

export default function App() {
  const [envs, setEnvs] = useState([]);
  const [selectedId, setSelectedId] = usePersistentState('sb.selected', null);
  const [schema, setSchema] = useState([]);
  const [script, setScript] = usePersistentState('sb.script', DEFAULT_SCRIPT);
  const [analysis, setAnalysis] = useState(null);
  const [lines, setLines] = useState([]);
  const [metrics, setMetrics] = useState({});
  const [history, setHistory] = useState({});
  const [usage, setUsage] = useState({ consumed: 0, columns: [] });
  const [traffic, setTraffic] = useState({ running: false, mode: 'synthetic' });
  const [trafficMode, setTrafficMode] = usePersistentState('sb.trafficMode', 'synthetic');
  const [layout, setLayout] = usePersistentState('sb.layout', {
    schema: true,
    metrics: true,
    console: true,
    consoleRight: false,
    showReplays: false,
  });
  const [busy, setBusy] = useState(null);
  const [toast, setToast] = useState(null);

  const editorRef = useRef(null);
  const layoutRef = useRef(layout);
  layoutRef.current = layout;

  const selected = envs.find((e) => e.id === selectedId) || null;
  const ready = selected && selected.status === 'READY';

  const notify = useCallback((message) => {
    setToast(message);
    window.setTimeout(() => setToast((t) => (t === message ? null : t)), 6000);
  }, []);

  const pushLine = useCallback((line) => {
    setLines((prev) => [...prev, { id: ++lineSeq, ...line, ts: line.timestamp || Date.now() }].slice(-MAX_LINES));
  }, []);

  // ---- live stream -----------------------------------------------------------------
  const connected = useShadowStream({
    environment: (view) => setEnvs((prev) => upsert(prev, view)),
    'environment-removed': ({ id }) => setEnvs((prev) => prev.filter((e) => e.id !== id)),
    metrics: (snap) => {
      setMetrics((prev) => ({ ...prev, [snap.envId]: snap }));
      setHistory((prev) => ({ ...prev, [snap.envId]: [...(prev[snap.envId] || []).slice(-59), snap.qps] }));
    },
    error: (err) => pushLine({ kind: 'error', ...err }),
    replay: (log) => {
      if (layoutRef.current.showReplays) pushLine({ kind: 'ok', ...log });
    },
    usage: setUsage,
  });

  // ---- initial load ------------------------------------------------------------------
  useEffect(() => {
    api.listEnvs().then(setEnvs).catch((e) => notify(`Cannot reach backend: ${e.message}`));
    api.traffic().then(setTraffic).catch(() => {});
  }, [notify]);

  useEffect(() => {
    if (envs.length && !envs.some((e) => e.id === selectedId)) setSelectedId(envs[0].id);
    if (!envs.length && selectedId) setSelectedId(null);
  }, [envs, selectedId, setSelectedId]);

  // schema + stored errors whenever the selected environment becomes READY (also after reset / migration)
  const selectedStatus = selected ? selected.status : null;
  const loadEnvironmentData = useCallback((id) => {
    api.schema(id).then(setSchema).catch(() => {});
    api
      .errors(id)
      .then((errs) =>
        setLines((prev) =>
          [
            ...prev.filter((l) => !(l.kind === 'error' && l.envId === id)),
            ...errs.map((e) => ({ id: ++lineSeq, kind: 'error', ...e, ts: e.timestamp })),
          ]
            .sort((a, b) => a.ts - b.ts)
            .slice(-MAX_LINES),
        ),
      )
      .catch(() => {});
  }, []);

  useEffect(() => {
    if (selectedId && selectedStatus === 'READY') loadEnvironmentData(selectedId);
    else setSchema([]);
  }, [selectedId, selectedStatus, loadEnvironmentData]);

  // ---- live AST analysis (debounced) -----------------------------------------------------
  useEffect(() => {
    const timer = window.setTimeout(() => {
      api.analyze(script).then(setAnalysis).catch(() => {});
    }, 500);
    return () => window.clearTimeout(timer);
  }, [script]);

  // ---- actions ------------------------------------------------------------------------
  const guarded = useCallback(
    async (name, fn) => {
      setBusy(name);
      try {
        await fn();
      } catch (e) {
        notify(e.message);
      } finally {
        setBusy(null);
      }
    },
    [notify],
  );

  const createEnv = (name) =>
    guarded('create', async () => {
      const view = await api.createEnv(name);
      setEnvs((prev) => upsert(prev, view));
      setSelectedId(view.id);
    });

  const destroyEnv = (env) => {
    if (!window.confirm(`Destroy "${env.name}" and its Docker container?`)) return;
    guarded('destroy', async () => {
      await api.destroyEnv(env.id);
      setEnvs((prev) => prev.filter((e) => e.id !== env.id));
      setLines((prev) => prev.filter((l) => l.envId !== env.id));
    });
  };

  const resetEnv = (env) =>
    guarded('reset', async () => {
      const view = await api.resetEnv(env.id);
      setEnvs((prev) => upsert(prev, view));
      pushLine({ kind: 'info', envId: env.id, message: 'Re-cloning schema and data from production...' });
    });

  const toggleReplay = (env) =>
    guarded('replay', async () => {
      const view = await api.setReplay(env.id, !env.replayEnabled);
      setEnvs((prev) => upsert(prev, view));
    });

  const runMigration = (dryRun) => {
    if (!ready) return;
    guarded(dryRun ? 'validate' : 'apply', async () => {
      const r = await api.migrate(selected.id, script, dryRun);
      setAnalysis(r.analysis);
      if (r.success) {
        pushLine({
          kind: 'migration-ok',
          envId: selected.id,
          message: `${dryRun ? 'Validated (rolled back)' : 'Applied'} in ${r.durationMs} ms - ${r.message}`,
        });
        if (!dryRun) loadEnvironmentData(selected.id);
      } else {
        pushLine({
          kind: 'migration-fail',
          envId: selected.id,
          message: `${dryRun ? 'Validation' : 'Migration'} FAILED${r.sqlState ? ` [${r.sqlState}]` : ''}: ${r.message}`,
        });
      }
    });
  };

  const exportScript = () => {
    const file = buildMigrationFile(script, {
      envName: selected ? selected.name : 'none',
      warnings: (analysis && analysis.warnings) || [],
    });
    downloadText(buildMigrationFilename(), file);
  };

  const clearConsole = () =>
    guarded('clear', async () => {
      if (selected) await api.clearErrors(selected.id);
      setLines((prev) => prev.filter((l) => !selected || l.envId !== selected.id));
      if (selected) {
        setMetrics((prev) => ({ ...prev, [selected.id]: undefined }));
        setHistory((prev) => ({ ...prev, [selected.id]: [] }));
      }
    });

  const startTraffic = (mode) => guarded('traffic', async () => setTraffic(await api.startTraffic(mode)));
  const stopTraffic = () => guarded('traffic', async () => setTraffic(await api.stopTraffic()));
  const burst = () => guarded('traffic', async () => api.burst(25));

  // ---- render --------------------------------------------------------------------------
  const consoleLines = lines.filter((l) => selected && l.envId === selected.id);
  const consoleEl = layout.console && (
    <ErrorConsole
      lines={consoleLines}
      showReplays={layout.showReplays}
      onToggleReplays={(v) => setLayout({ ...layout, showReplays: v })}
      onClear={clearConsole}
    />
  );
  const showRight = layout.metrics || (layout.console && layout.consoleRight);
  const verdict = computeVerdict({
    ready: Boolean(ready),
    metric: selected ? metrics[selected.id] : null,
    analysis,
    trafficRunning: traffic.running,
  });

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          {/* a database and, behind it, its shadow copy */}
          <svg width="40" height="40" viewBox="0 0 34 34" aria-hidden="true">
            <path d="M13 13c0-2.2 4-4 9-4s9 1.8 9 4v13c0 2.2-4 4-9 4s-9-1.8-9-4z" fill="#3d3bf3" opacity=".25" />
            <path d="M3 9c0-2.2 4-4 9-4s9 1.8 9 4v13c0 2.2-4 4-9 4s-9-1.8-9-4z" fill="#3d3bf3" />
            <ellipse cx="12" cy="9" rx="9" ry="4" fill="#9a98ff" />
            <path d="M3 16c0 2.2 4 4 9 4s9-1.8 9-4" fill="none" stroke="#fff" strokeOpacity=".55" strokeWidth="1.6" />
          </svg>
          <div>
            <h1>ShadowBase</h1>
            <span className="tagline">Zero-downtime schema migration sandbox</span>
          </div>
        </div>
        <div className="topbar-right">
          <TrafficControls
            traffic={traffic}
            mode={trafficMode}
            onMode={setTrafficMode}
            onStart={startTraffic}
            onStop={stopTraffic}
            onBurst={burst}
          />
          <LayoutToggles layout={layout} onChange={setLayout} />
          <span className={`pill ${connected ? 'pill-ok' : 'pill-bad'}`} title="Server-Sent Events stream">
            {connected ? 'live' : 'offline'}
          </span>
        </div>
      </header>

      <EnvironmentBar
        envs={envs}
        selectedId={selectedId}
        onSelect={setSelectedId}
        onCreate={createEnv}
        onDestroy={destroyEnv}
        onReset={resetEnv}
        onToggleReplay={toggleReplay}
        busy={busy}
      />

      {toast && (
        <div className="toast" role="alert" onClick={() => setToast(null)}>
          {toast}
        </div>
      )}

      <main className="workspace">
        {layout.schema && (
          <aside className="side side-left">
            <SchemaTree schema={schema} />
          </aside>
        )}

        <div className="center">
          <Verdict {...verdict} />

          <section className="panel editor-panel">
            <header className="panel-head">
              <h2>Migration Script</h2>
              <div className="panel-actions">
                <button
                  className="btn btn-ghost btn-sm"
                  disabled={!ready || busy !== null}
                  onClick={() => runMigration(true)}
                  title="Run inside a transaction and roll back (Ctrl/Cmd+Enter)"
                >
                  {busy === 'validate' ? 'Validating...' : 'Validate (dry run)'}
                </button>
                <button
                  className="btn btn-primary btn-sm"
                  disabled={!ready || busy !== null}
                  onClick={() => runMigration(false)}
                  title="Commit the migration to the SHADOW database only"
                >
                  {busy === 'apply' ? 'Applying...' : 'Apply to shadow'}
                </button>
                <button className="btn btn-ghost btn-sm" onClick={exportScript}>
                  Export .sql
                </button>
              </div>
            </header>
            <div className="editor-wrap">
              <MigrationEditor
                ref={editorRef}
                value={script}
                onChange={setScript}
                schema={schema}
                analysis={analysis}
                onValidate={() => runMigration(true)}
              />
            </div>
          </section>

          <AnalysisPanel analysis={analysis} onJump={(line) => editorRef.current && editorRef.current.revealLine(line)} />

          {!layout.consoleRight && consoleEl}
        </div>

        {showRight && (
          <aside className="side side-right">
            {layout.metrics && (
              <MetricsDashboard
                metric={selected ? metrics[selected.id] : null}
                history={selected ? history[selected.id] : []}
                usage={usage}
              />
            )}
            {layout.consoleRight && consoleEl}
          </aside>
        )}
      </main>
    </div>
  );
}
