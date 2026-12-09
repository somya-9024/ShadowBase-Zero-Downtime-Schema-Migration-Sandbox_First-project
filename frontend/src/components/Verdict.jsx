import React from 'react';

const ICONS = {
  ok: (
    <path
      d="M5 12.5l4.5 4.5L19 7.5"
      fill="none"
      stroke="currentColor"
      strokeWidth="2.6"
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  ),
  bad: (
    <path
      d="M6.5 6.5l11 11M17.5 6.5l-11 11"
      fill="none"
      stroke="currentColor"
      strokeWidth="2.6"
      strokeLinecap="round"
    />
  ),
  warn: <path d="M12 6v7.5M12 17.5v.01" fill="none" stroke="currentColor" strokeWidth="2.8" strokeLinecap="round" />,
  idle: <path d="M8 5.5v13l10-6.5z" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinejoin="round" />,
};

/** The one-glance answer: is the migration safe to ship? */
export default function Verdict({ level, title, detail }) {
  return (
    <section className={`verdict verdict-${level}`} role="status" aria-live="polite" data-testid="verdict">
      <span className="verdict-icon" aria-hidden="true">
        <svg width="24" height="24" viewBox="0 0 24 24">
          {ICONS[level] || ICONS.idle}
        </svg>
      </span>
      <div>
        <strong className="verdict-title">{title}</strong>
        <p className="verdict-detail">{detail}</p>
      </div>
    </section>
  );
}
