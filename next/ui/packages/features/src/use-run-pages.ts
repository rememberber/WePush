import { useCallback, useEffect, useRef, useState } from "react";
import type { ResourcePage } from "@wepush-next/api-client";

type Loader<T> = (cursor: string | undefined, signal: AbortSignal) => Promise<ResourcePage<T>>;
interface Snapshot<T> {
  loader: Loader<T>;
  rows: T[];
  cursor?: string;
  loading: boolean;
  appending: boolean;
  error?: string;
}
interface Session<T> extends Snapshot<T> {
  controller: AbortController;
  depth: number;
  patchRevision: number;
  flight?: Promise<void>;
  refreshAgain: boolean;
  appendAgain: boolean;
}

/**
 * Own one request chain per query. Polling replays the loaded cursor depth
 * rather than replacing it with page one. It may fetch one additional page to
 * keep the previously loaded tail when new records arrive at the head.
 */
export function useRunPages<T>(loader: Loader<T>, idOf: (row: T) => string, pollMs = 1500) {
  const active = useRef<Session<T> | undefined>(undefined);
  const [snapshot, setSnapshot] = useState<Snapshot<T>>({ loader, rows: [], loading: true, appending: false });
  const keyOf = useRef(idOf);
  keyOf.current = idOf;

  const request = useCallback((append: boolean): Promise<void> => {
    const session = active.current;
    if (!session || session.controller.signal.aborted) return Promise.resolve();
    if (session.flight) {
      if (append && !session.appending) session.appendAgain = true;
      else if (!append) session.refreshAgain = true;
      return session.flight;
    }
    if (append && !session.cursor) return Promise.resolve();
    const current = () => active.current === session && !session.controller.signal.aborted;
    const publish = () => {
      if (current()) setSnapshot({ loader: session.loader, rows: session.rows, cursor: session.cursor,
        loading: session.loading, appending: session.appending, error: session.error });
    };
    session.appending = append;
    publish();
    const revision = session.patchRevision;
    session.flight = (async () => {
      try {
        const byId = new Map<string, T>();
        if (append) session.rows.forEach(row => byId.set(keyOf.current(row), row));
        const tail = session.rows.at(-1);
        const tailId = tail === undefined ? undefined : keyOf.current(tail);
        let cursor = append ? session.cursor : undefined;
        const seen = new Set<string>();
        let pages = 0;
        const depth = append ? 1 : Math.max(1, session.depth);
        do {
          const page = await session.loader(cursor, AbortSignal.any([session.controller.signal, AbortSignal.timeout(15_000)]));
          if (!current()) return;
          page.items.forEach(row => byId.set(keyOf.current(row), row));
          pages++;
          const next = page.page.hasMore ? page.page.nextCursor : undefined;
          if (next && (next === cursor || seen.has(next))) throw new Error("分页游标重复，请重新筛选后重试。");
          if (next) seen.add(next);
          cursor = next;
          if (!cursor) break;
        } while (pages < depth || (!append && depth > 1 && pages === depth && tailId !== undefined && !byId.has(tailId)));
        if (!current()) return;
        // A receipt observation updated locally while these reads were in
        // flight; never overwrite it with an older response.
        if (revision !== session.patchRevision) {
          session.refreshAgain = true;
          return;
        }
        session.rows = [...byId.values()];
        session.cursor = cursor;
        session.depth = append ? session.depth + pages : pages;
        session.error = undefined;
      } catch (problem) {
        if (current()) session.error = problem instanceof Error ? problem.message : "加载分页数据失败";
      } finally {
        session.flight = undefined;
        session.loading = false;
        session.appending = false;
        publish();
        if (current()) {
          const nextAppend = session.appendAgain;
          const nextRefresh = session.refreshAgain;
          session.appendAgain = session.refreshAgain = false;
          // A user's explicit Load more wins over a coalesced background poll.
          if (nextAppend && session.cursor) void request(true);
          else if (nextRefresh) void request(false);
        }
      }
    })();
    return session.flight;
  }, []);

  useEffect(() => {
    const session: Session<T> = { loader, controller: new AbortController(), rows: [], loading: true,
      appending: false, depth: 1, patchRevision: 0, refreshAgain: false, appendAgain: false };
    active.current = session;
    setSnapshot({ loader, rows: [], loading: true, appending: false });
    void request(false);
    const timer = pollMs > 0 ? window.setInterval(() => void request(false), pollMs) : undefined;
    return () => { session.controller.abort(); window.clearInterval(timer); if (active.current === session) active.current = undefined; };
  }, [loader, pollMs, request]);

  const refresh = useCallback(() => request(false), [request]);
  const loadMore = useCallback(() => request(true), [request]);
  const patch = useCallback((update: (rows: T[]) => T[]) => {
    const session = active.current;
    if (!session || session.controller.signal.aborted) return;
    session.patchRevision++;
    session.rows = update(session.rows);
    setSnapshot({ loader: session.loader, rows: session.rows, cursor: session.cursor, loading: session.loading,
      appending: session.appending, error: session.error });
  }, []);
  // Render never displays data belonging to the preceding selection/filter,
  // even during the single frame before effect cleanup runs.
  const visible: Snapshot<T> = snapshot.loader === loader ? snapshot : { loader, rows: [], loading: true, appending: false };
  return { ...visible, refresh, loadMore, patch };
}
