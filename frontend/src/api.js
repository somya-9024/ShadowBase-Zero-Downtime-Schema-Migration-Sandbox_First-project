// Thin wrapper around the ShadowBase REST API (proxied to :8080 by Vite).

async function request(path, options = {}) {
  const res = await fetch(path, {
    headers: { 'Content-Type': 'application/json' },
    ...options,
  });
  if (!res.ok) {
    let message = res.statusText;
    try {
      const body = await res.json();
      if (body && body.error) message = body.error;
    } catch {
      /* body was not JSON */
    }
    throw new Error(message || `HTTP ${res.status}`);
  }
  return res.status === 204 ? null : res.json();
}

const post = (path, body) =>
  request(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) });

export const api = {
  listEnvs: () => request('/api/environments'),
  createEnv: (name) => post('/api/environments', { name }),
  destroyEnv: (id) => request(`/api/environments/${id}`, { method: 'DELETE' }),
  resetEnv: (id) => post(`/api/environments/${id}/reset`),
  setReplay: (id, enabled) =>
    request(`/api/environments/${id}/replay`, { method: 'PUT', body: JSON.stringify({ enabled }) }),
  schema: (id) => request(`/api/environments/${id}/schema`),
  errors: (id) => request(`/api/environments/${id}/errors`),
  clearErrors: (id) => request(`/api/environments/${id}/errors`, { method: 'DELETE' }),
  migrate: (id, script, dryRun) => post(`/api/environments/${id}/migrations`, { script, dryRun }),
  analyze: (script) => post('/api/analyze', { script }),
  traffic: () => request('/api/dev/traffic'),
  startTraffic: (mode) => post(`/api/dev/traffic/start?mode=${encodeURIComponent(mode)}`),
  stopTraffic: () => post('/api/dev/traffic/stop'),
  burst: (count) => post(`/api/dev/traffic/burst?count=${count}`),
};
