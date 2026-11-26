import { useEffect, useRef, useState } from 'react';

const EVENTS = ['environment', 'environment-removed', 'metrics', 'error', 'replay', 'usage', 'migration'];

/**
 * Opens ONE Server-Sent-Events connection to /api/stream and dispatches named events to the
 * latest handlers. EventSource reconnects automatically if the backend restarts.
 *
 * handlers: { environment, 'environment-removed', metrics, error, replay, usage, migration }
 */
export function useShadowStream(handlers) {
  const ref = useRef(handlers);
  ref.current = handlers; // always call the newest closures without reconnecting
  const [connected, setConnected] = useState(false);

  useEffect(() => {
    const source = new EventSource('/api/stream');
    source.onopen = () => setConnected(true);
    source.onerror = () => setConnected(false);
    const listeners = EVENTS.map((name) => {
      const fn = (e) => {
        let data;
        try {
          data = JSON.parse(e.data);
        } catch {
          return;
        }
        const handler = ref.current[name];
        if (handler) handler(data);
      };
      source.addEventListener(name, fn);
      return [name, fn];
    });
    return () => {
      listeners.forEach(([name, fn]) => source.removeEventListener(name, fn));
      source.close();
    };
  }, []);

  return connected;
}
