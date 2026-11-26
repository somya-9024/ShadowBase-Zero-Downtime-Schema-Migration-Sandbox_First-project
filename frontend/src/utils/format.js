export function formatTime(ts) {
  const d = new Date(ts);
  const p = (n, w = 2) => String(n).padStart(w, '0');
  return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
}

export function formatPercent(rate) {
  return `${((rate || 0) * 100).toFixed(1)}%`;
}

export function formatCount(n) {
  return new Intl.NumberFormat('en-US').format(n || 0);
}

/** error-rate -> 'ok' | 'warn' | 'bad' (drives the card colour) */
export function rateLevel(rate) {
  if (rate >= 0.1) return 'bad';
  if (rate > 0) return 'warn';
  return 'ok';
}
