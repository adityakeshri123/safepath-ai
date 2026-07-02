import { useCallback, useEffect, useState } from 'react';
import { ApiError } from '../api/client';

/** Discriminated union describing an in-flight / settled async load. */
export type AsyncState<T> =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'ready'; data: T };

/** What `useAsync` returns: the state plus retry/freshness affordances. */
export type AsyncValue<T> = AsyncState<T> & {
  /** Re-runs the loader with a visible loading state (for Retry buttons). */
  reload: () => void;
  /** Wall-clock time of the last successful load; null before the first one. */
  lastUpdatedAt: Date | null;
};

export interface UseAsyncOptions {
  /**
   * Poll interval in ms. When set, the loader silently re-runs on this cadence
   * so fresh data (e.g. a newly filed hazard) appears without a reload. A
   * failed background poll keeps the last good data on screen instead of
   * flashing an error.
   */
  refreshMs?: number;
}

function toMessage(err: unknown, fallback: string): string {
  if (err instanceof ApiError) return err.message;
  if (err instanceof Error) return err.message;
  return fallback;
}

/**
 * Runs an async loader (re-running when `deps` change or `reload` is called)
 * and tracks its loading / error / ready state. Optionally polls on an
 * interval; the timer is cleared on unmount and state is never set after
 * unmount.
 *
 * @param loader   Function returning the promise to await.
 * @param fallback Message used when the thrown value isn't an Error.
 * @param deps     Dependency list; the loader re-runs when these change.
 * @param options  Extras such as `refreshMs` for background polling.
 */
export function useAsync<T>(
  loader: () => Promise<T>,
  fallback: string,
  deps: ReadonlyArray<unknown> = [],
  options: UseAsyncOptions = {},
): AsyncValue<T> {
  const { refreshMs } = options;
  const [state, setState] = useState<AsyncState<T>>({ status: 'loading' });
  const [lastUpdatedAt, setLastUpdatedAt] = useState<Date | null>(null);
  // Bumping this re-runs the effect below with a fresh loading state.
  const [version, setVersion] = useState(0);

  const reload = useCallback(() => setVersion((v) => v + 1), []);

  useEffect(() => {
    let cancelled = false;
    let hasData = false;

    const run = (silent: boolean): void => {
      if (!silent) setState({ status: 'loading' });
      loader()
        .then((data) => {
          if (cancelled) return;
          hasData = true;
          setState({ status: 'ready', data });
          setLastUpdatedAt(new Date());
        })
        .catch((err: unknown) => {
          if (cancelled) return;
          // Background polls that fail keep showing the last good data; only
          // foreground loads (or polls before any success) surface the error.
          if (!silent || !hasData) {
            setState({ status: 'error', message: toMessage(err, fallback) });
          }
        });
    };

    run(false);
    const timer =
      refreshMs != null && refreshMs > 0
        ? window.setInterval(() => run(true), refreshMs)
        : undefined;

    return () => {
      cancelled = true;
      if (timer !== undefined) window.clearInterval(timer);
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [version, refreshMs, ...deps]);

  return { ...state, reload, lastUpdatedAt };
}
