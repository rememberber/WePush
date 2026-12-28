export type SchedulePreview = { validZone: boolean; syntaxValid: boolean; times: Date[]; supported: boolean };

export function previewSchedule(expression: string, timezone: string, now = new Date()): SchedulePreview {
  let formatter: Intl.DateTimeFormat;
  try {
    // Explicit time zones are required, not the machine zone or guessed offset.
    if (!timezone.trim()) throw new Error();
    formatter = new Intl.DateTimeFormat("en-US", { timeZone: timezone, hourCycle: "h23", weekday: "short", hour: "2-digit", minute: "2-digit" });
  } catch { return { validZone: false, syntaxValid: false, times: [], supported: false }; }
  const parts = expression.trim().split(/\s+/);
  const syntaxValid = parts.length === 6 && parts.every(part => /^[\dA-Za-z*?,/#LW-]+$/.test(part));
  const [second = "", minute = "", hour = "", dom, month, dow] = parts;
  const dayMap: Record<string, string> = { "0":"Sun","1":"Mon","2":"Tue","3":"Wed","4":"Thu","5":"Fri","6":"Sat","7":"Sun", SUN:"Sun", MON:"Mon", TUE:"Tue", WED:"Wed", THU:"Thu", FRI:"Fri", SAT:"Sat" };
  const regular = [second, minute, hour].every(part => /^\d{1,2}$/.test(part)) &&
    Number(second) < 60 && Number(minute) < 60 && Number(hour) < 24 &&
    (dom === "*" || dom === "?") && month === "*" && (dow === "*" || dow === "?" || Boolean(dow && Object.hasOwn(dayMap, dow.toUpperCase())));
  if (!syntaxValid || !regular) return { validZone: true, syntaxValid, times: [], supported: false };
  const wantedDay = dow && Object.hasOwn(dayMap, dow.toUpperCase()) ? dayMap[dow.toUpperCase()] : undefined;
  const times: Date[] = [];
  // Scan real instants minute-by-minute, so nonexistent spring-forward times are
  // skipped and duplicated fall-back times are represented explicitly.
  const lower = Math.floor(now.getTime() / 60_000) * 60_000;
  for (let i = 0; i <= 15 * 24 * 60 && times.length < 2; i++) {
    const time = new Date(lower + i * 60_000 + Number(second) * 1000);
    if (time <= now) continue;
    const fields = Object.fromEntries(formatter.formatToParts(time).map(part => [part.type, part.value]));
    if (Number(fields.hour) === Number(hour) && Number(fields.minute) === Number(minute) && (!wantedDay || fields.weekday === wantedDay)) times.push(time);
  }
  return { validZone: true, syntaxValid: true, times, supported: true };
}
export function formatScheduledTime(value: string | Date, timezone: string): string {
  try { return new Intl.DateTimeFormat("zh-CN", { timeZone: timezone, dateStyle: "medium", timeStyle: "long", hourCycle: "h23" }).format(new Date(value)); }
  catch { return "尚无可用下次执行时间"; }
}
