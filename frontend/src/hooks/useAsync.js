import { useCallback, useEffect, useRef, useState } from 'react';

/**
 * Runs an async read (fn receives an AbortSignal) and tracks loading/error/data.
 * It runs again when `key` changes or reload() is called, and cancels the previous call.
 * While a reload for the same key runs, the last data stays visible so pages do not flash empty;
 * data from a different key is never shown.
 */
export function useAsync(fn, key = '') {
  const [result, setResult] = useState({ key: null, base: null, data: null, error: null });
  const [nonce, setNonce] = useState(0);
  const fnRef = useRef(fn);
  const fullKey = `${key}#${nonce}`;

  useEffect(() => {
    fnRef.current = fn;
  });

  useEffect(() => {
    const controller = new AbortController();
    let active = true;
    fnRef.current(controller.signal).then(
      (data) => {
        if (active) setResult({ key: fullKey, base: key, data, error: null });
      },
      (error) => {
        if (active && error?.name !== 'AbortError') {
          setResult((old) => ({ key: fullKey, base: key, data: old.base === key ? old.data : null, error }));
        }
      },
    );
    return () => {
      active = false;
      controller.abort();
    };
  }, [fullKey, key]);

  const reload = useCallback(() => setNonce((n) => n + 1), []);
  const loading = result.key !== fullKey;
  const data = result.base === key ? result.data : null;
  return { data, error: loading ? null : result.error, loading, reload };
}
