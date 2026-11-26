import React from 'react';
import { describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import ErrorConsole from '../components/ErrorConsole.jsx';
import MetricsDashboard from '../components/MetricsDashboard.jsx';
import AnalysisPanel from '../components/AnalysisPanel.jsx';
import LayoutToggles from '../components/LayoutToggles.jsx';
import { formatPercent, rateLevel } from '../utils/format.js';

const errorLine = {
  id: 1, kind: 'error', ts: 1700000000000, table: 'customers', op: 'INSERT', sqlState: '42703',
  message: 'column "phone" of relation "customers" does not exist',
  sql: 'INSERT INTO "customers" ("id","phone") VALUES (?, ?)',
};
const okLine = { id: 2, kind: 'ok', ts: 1700000001000, table: 'orders', op: 'INSERT', sql: 'INSERT INTO "orders" ...' };

describe('ErrorConsole', () => {
  it('shows SQL exceptions with their SQLSTATE', () => {
    render(<ErrorConsole lines={[errorLine]} showReplays={false} onToggleReplays={() => {}} onClear={() => {}} />);
    expect(screen.getByText(/does not exist/)).toBeInTheDocument();
    expect(screen.getByText('[42703]')).toBeInTheDocument();
    expect(screen.getByTestId('error-count')).toHaveTextContent('1 error');
  });

  it('hides successful replays unless toggled on', () => {
    const { rerender } = render(
      <ErrorConsole lines={[errorLine, okLine]} showReplays={false} onToggleReplays={() => {}} onClear={() => {}} />,
    );
    expect(screen.queryByText('OK')).not.toBeInTheDocument();
    rerender(<ErrorConsole lines={[errorLine, okLine]} showReplays onToggleReplays={() => {}} onClear={() => {}} />);
    expect(screen.getByText('OK')).toBeInTheDocument();
  });

  it('shows an empty-state hint and reports clear clicks', () => {
    const onClear = vi.fn();
    render(<ErrorConsole lines={[]} showReplays={false} onToggleReplays={() => {}} onClear={onClear} />);
    expect(screen.getByText(/waiting for shadow traffic/)).toBeInTheDocument();
    fireEvent.click(screen.getByText('Clear'));
    expect(onClear).toHaveBeenCalledOnce();
  });
});

describe('MetricsDashboard', () => {
  it('renders counters and error rate', () => {
    render(
      <MetricsDashboard
        metric={{ replayed: 1200, failed: 30, errorRate: 0.0244, qps: 12.5 }}
        history={[1, 2, 3]}
        usage={{ consumed: 99, columns: [{ table: 'customers', column: 'phone', count: 40 }] }}
      />,
    );
    expect(screen.getByText('1,200')).toBeInTheDocument();
    expect(screen.getByText('2.4%')).toBeInTheDocument();
    expect(screen.getByText('12.5/s')).toBeInTheDocument();
    expect(screen.getByText('phone')).toBeInTheDocument();
  });

  it('copes with no data at all', () => {
    render(<MetricsDashboard metric={null} history={[]} usage={null} />);
    expect(screen.getByText('0.0%')).toBeInTheDocument();
    expect(screen.getByText('No traffic seen yet.')).toBeInTheDocument();
  });
});

describe('AnalysisPanel', () => {
  it('lists warnings and jumps to the line on click', () => {
    const onJump = vi.fn();
    const analysis = {
      statementCount: 1, blocking: true,
      warnings: [{ severity: 'HIGH', code: 'DROP_COLUMN', message: 'DROP COLUMN customers.phone is heavily used', line: 3 }],
    };
    render(<AnalysisPanel analysis={analysis} onJump={onJump} />);
    expect(screen.getByText('risky')).toBeInTheDocument();
    fireEvent.click(screen.getByText(/heavily used/));
    expect(onJump).toHaveBeenCalledWith(3);
  });

  it('says so when nothing is risky', () => {
    render(<AnalysisPanel analysis={{ statementCount: 2, blocking: false, warnings: [] }} onJump={() => {}} />);
    expect(screen.getByText(/no risky changes/)).toBeInTheDocument();
  });
});

describe('LayoutToggles', () => {
  it('toggles panel visibility through onChange', () => {
    const onChange = vi.fn();
    const layout = { schema: true, metrics: true, console: true, consoleRight: false };
    render(<LayoutToggles layout={layout} onChange={onChange} />);
    fireEvent.click(screen.getByText('Metrics'));
    expect(onChange).toHaveBeenCalledWith({ ...layout, metrics: false });
    fireEvent.click(screen.getByText('Console right'));
    expect(onChange).toHaveBeenLastCalledWith({ ...layout, consoleRight: true });
  });
});

describe('format helpers', () => {
  it('formats percentages and levels', () => {
    expect(formatPercent(0.5)).toBe('50.0%');
    expect(formatPercent(undefined)).toBe('0.0%');
    expect(rateLevel(0)).toBe('ok');
    expect(rateLevel(0.02)).toBe('warn');
    expect(rateLevel(0.2)).toBe('bad');
  });
});
