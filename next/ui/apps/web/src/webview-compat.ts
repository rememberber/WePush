// Safari/WebKit versions predating AbortSignal.any/timeout must retain request
// cancellation and deadlines. Native implementations always take precedence.
if (!AbortSignal.timeout) {
  AbortSignal.timeout = (milliseconds: number) => {
    const controller = new AbortController();
    setTimeout(() => controller.abort(new DOMException("Request timed out", "TimeoutError")), milliseconds);
    return controller.signal;
  };
}
if (!AbortSignal.any) {
  AbortSignal.any = (signals: AbortSignal[]) => {
    const controller = new AbortController();
    const aborted = signals.find((signal) => signal.aborted);
    if (aborted) { controller.abort(aborted.reason); return controller.signal; }
    const listeners = new Map<AbortSignal, () => void>();
    for (const signal of signals) {
      if (listeners.has(signal)) continue;
      const listener = () => {
        for (const [source, handler] of listeners) source.removeEventListener("abort", handler);
        listeners.clear();
        controller.abort(signal.reason);
      };
      listeners.set(signal, listener);
      signal.addEventListener("abort", listener, { once: true });
    }
    return controller.signal;
  };
}
