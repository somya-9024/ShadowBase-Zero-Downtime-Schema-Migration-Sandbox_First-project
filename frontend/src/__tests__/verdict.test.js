import { describe, expect, it } from 'vitest';
import { computeVerdict } from '../utils/verdict.js';

const base = { ready: true, metric: { replayed: 0, failed: 0 }, analysis: null, trafficRunning: false };

describe('computeVerdict', () => {
  it('asks for a shadow database first', () => {
    expect(computeVerdict({ ...base, ready: false }).level).toBe('idle');
  });

  it('is bad as soon as replayed writes fail', () => {
    const v = computeVerdict({ ...base, metric: { replayed: 50, failed: 3 } });
    expect(v.level).toBe('bad');
    expect(v.detail).toContain('3 production writes');
  });

  it('warns about a risky script before anything has failed', () => {
    const v = computeVerdict({ ...base, analysis: { blocking: true, warnings: [] } });
    expect(v.level).toBe('warn');
  });

  it('waits for traffic when nothing was replayed yet', () => {
    expect(computeVerdict(base).detail).toMatch(/Press Start/);
    expect(computeVerdict({ ...base, trafficRunning: true }).detail).toMatch(/Waiting/);
  });

  it('is ok when traffic replays without errors', () => {
    const v = computeVerdict({ ...base, metric: { replayed: 1200, failed: 0 } });
    expect(v.level).toBe('ok');
    expect(v.detail).toContain('1,200');
  });
});
