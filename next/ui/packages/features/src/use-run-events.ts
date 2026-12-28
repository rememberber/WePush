import { useEffect, useRef, useState } from "react";
import type { WePushClient } from "@wepush-next/api-client";

export interface VisibleRunEvent { id: string; type: string; data: string }
export const terminalRun = (state?: string) => ["CANCELLED", "SUCCEEDED", "PARTIAL", "FAILED"].includes(state ?? "");
const terminalEvent = (event: VisibleRunEvent) => ["RUN_FINALIZED", "RUN_FAILED_TO_START"].includes(event.type);
const wait = (delay: number, signal: AbortSignal): Promise<void> => new Promise(resolve => {
  if (signal.aborted) { resolve(); return; }
  const finish = () => { window.clearTimeout(timer); signal.removeEventListener("abort", finish); resolve(); };
  const timer = window.setTimeout(finish, delay);
  signal.addEventListener("abort", finish, { once: true });
});

/** One stream per selected run. A clean EOF is also a disconnect, not a
 * reason to spin. Only a genuinely long-lived connection resets backoff. */
export function useRunEvents(client: WePushClient, workspaceId: string, runId: string | undefined,
  state: string | undefined, onRefresh: () => void) {
  const [visible, setVisible] = useState<{ client: WePushClient; workspaceId: string; runId?: string; events: VisibleRunEvent[] }>({ client, workspaceId, runId, events: [] });
  const current = useRef({ client, workspaceId, runId, state, onRefresh });
  current.current = { client, workspaceId, runId, state, onRefresh };
  const stream = useRef<{ stop: () => void; terminal: () => void } | undefined>(undefined);

  useEffect(() => {
    setVisible({ client, workspaceId, runId, events: [] });
    if (!runId) return;
    const controller = new AbortController();
    let lastSequence = "";
    let terminalSeen = false;
    let refreshTimer: number | undefined;
    let terminalTimer: number | undefined;
    let failures = 0;
    let attempted = false;
    const same = () => !controller.signal.aborted && current.current.client === client
      && current.current.workspaceId === workspaceId && current.current.runId === runId;
    const scheduleRefresh = () => {
      if (refreshTimer !== undefined) return;
      refreshTimer = window.setTimeout(() => {
        refreshTimer = undefined;
        if (same()) current.current.onRefresh();
      }, 500);
    };
    const finalRefresh = () => {
      window.clearTimeout(refreshTimer);
      refreshTimer = undefined;
      if (same()) current.current.onRefresh();
    };
    const finish = () => { window.clearTimeout(terminalTimer); finalRefresh(); controller.abort(); };
    const terminal = () => {
      if (!same() || terminalTimer !== undefined) return;
      // Read a bounded final replay even if the server doesn't close a
      // terminal run's emitter or the final event is unavailable.
      terminalTimer = window.setTimeout(finish, 4_000);
    };
    stream.current = { stop: () => controller.abort(), terminal };
    if (terminalRun(current.current.state)) terminal();
    void (async () => {
      while (same() && !terminalSeen) {
        if (attempted && terminalRun(current.current.state)) { finish(); break; }
        attempted = true;
        const started = performance.now();
        try {
          await client.streamRunEvents(runId, lastSequence, event => {
            if (!same()) return;
            if (!/^\d+$/.test(event.id)) return;
            if (lastSequence && BigInt(event.id) <= BigInt(lastSequence)) return;
            // Advance on each delivered frame, even if the reader subsequently
            // errors before streamRunEvents can return its final checkpoint.
            lastSequence = event.id;
            setVisible(previous => previous.client === client && previous.workspaceId === workspaceId && previous.runId === runId
              ? { ...previous, events: [...previous.events, event].slice(-200) } : previous);
            if (terminalEvent(event)) { terminalSeen = true; finalRefresh(); controller.abort(); }
            else scheduleRefresh();
          }, workspaceId, controller.signal);
        } catch {
          // Both transport failure and normal EOF follow the same backoff.
        }
        if (!same() || terminalSeen) break;
        if (terminalRun(current.current.state)) { finish(); break; }
        if (performance.now() - started >= 10_000) failures = 0;
        const base = Math.min(15_000, 500 * 2 ** Math.min(failures++, 5));
        await wait(Math.min(15_000, Math.round(base * (0.8 + Math.random() * 0.4))), controller.signal);
      }
    })();
    return () => {
      controller.abort();
      window.clearTimeout(refreshTimer);
      window.clearTimeout(terminalTimer);
      stream.current = undefined;
    };
  }, [client, workspaceId, runId]);

  useEffect(() => { if (terminalRun(state)) stream.current?.terminal(); }, [state, client, workspaceId, runId]);
  return visible.client === client && visible.workspaceId === workspaceId && visible.runId === runId ? visible.events : [];
}
