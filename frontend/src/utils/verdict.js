import { formatCount } from './format.js';

/**
 * One plain-language answer to "is this migration safe?" for the banner at the top of the workspace.
 * level: idle | ok | warn | bad
 */
export function computeVerdict({ ready, metric, analysis, trafficRunning }) {
  if (!ready) {
    return {
      level: 'idle',
      title: 'Spin up a shadow database to begin',
      detail: 'ShadowBase clones production into a safe copy, so you can test a migration without touching real data.',
    };
  }

  const replayed = (metric && metric.replayed) || 0;
  const failed = (metric && metric.failed) || 0;

  if (failed > 0) {
    return {
      level: 'bad',
      title: 'Not safe to ship',
      detail: `${formatCount(failed)} production ${failed === 1 ? 'write' : 'writes'} failed on the shadow database. See the console for the SQL errors.`,
    };
  }
  if (analysis && analysis.blocking) {
    return {
      level: 'warn',
      title: 'Risky change detected',
      detail:
        'Production still writes to something this script removes. Validate it, then apply it to the shadow to see what breaks.',
    };
  }
  if (replayed === 0) {
    return {
      level: 'idle',
      title: 'Ready for a test',
      detail: trafficRunning
        ? 'Waiting for the first production writes to arrive...'
        : 'Press Start to replay production-style traffic, then apply your migration.',
    };
  }
  return {
    level: 'ok',
    title: 'Safe so far',
    detail: `${formatCount(replayed)} production writes replayed with no errors.`,
  };
}
