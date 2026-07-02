import { useEffect, useState } from 'react';
import { ApiError } from '../api/client';

/** Discriminated union describing an in-flight / settled async load. */
export type AsyncState<T> =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'ready'; data: T };

function toMessage(err: unknown, fallback: string): string {
  if (err instanceof ApiError) return err.message;
  if (err instanceof Error) return err.message;
  return fallback;
}

/**
 * Runs an async loader once (re-running when `deps` change) and tracks its
 * loading / error / ready state. Guards against setting state after unmount.
 *
 * @param loader   Function returning the promise to await.
 * @param fallback Message used when the thrown value isn't an Error.
 * @param deps     Dependency list; the loader re-runs when these change.
 */
export function useAsync<T>(
  loader: () => Promise<T>,
  fallback: string,
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  deps: ReadonlyArray<unknown> = [],
): AsyncState<T> {
  const [state, setState] = useState<AsyncState<T>>({ status: 'loading' });

  useEffect(() => {
    let cancelled = false;
    setState({ status: 'loading' });
    loader()
      .then((data) => {
        if (!cancelled) setState({ status: 'ready', data });
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setState({ status: 'error', message: toMessage(err, fallback) });
        }
      });
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, deps);

  return state;
}
