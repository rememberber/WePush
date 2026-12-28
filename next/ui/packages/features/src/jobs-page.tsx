import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { type Account, type Audience, type Job, type Message, type Schedule, type LiveConfirmation, WePushClient } from "@wepush-next/api-client";
import { Badge, Button, EmptyState } from "@wepush-next/ui";
import { type PageId } from "./navigation";
import { formatScheduledTime, previewSchedule } from "./schedule-preview";
import { PanelHeader, shortId, Icon } from "./feature-shared";

export function JobsPage({ client, workspaceId, onNavigate, canWrite = true }: { client: WePushClient; workspaceId: string; canWrite?: boolean; onNavigate: (page: PageId) => void }) {
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [messages, setMessages] = useState<Message[]>([]);
  const [audiences, setAudiences] = useState<Audience[]>([]);
  const [jobs, setJobs] = useState<Job[]>([]);
  const [schedules, setSchedules] = useState<Schedule[]>([]);
  const [name, setName] = useState("Welcome job");
  const [accountId, setAccountId] = useState("");
  const [messageId, setMessageId] = useState("");
  const [audienceId, setAudienceId] = useState("");
  const [concurrency, setConcurrency] = useState(8);
  const [saving, setSaving] = useState(false);
  const [runningJob, setRunningJob] = useState<string>();
  const [error, setError] = useState<string>();
  const [scheduleJobId, setScheduleJobId] = useState("");
  const [cronExpression, setCronExpression] = useState("0 0 9 * * *");
  const [timezone, setTimezone] = useState(() => Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC");
  const [scheduleSaving, setScheduleSaving] = useState(false);
  const [editingSchedule, setEditingSchedule] = useState<Schedule>();
  const [scheduleName, setScheduleName] = useState("");
  const nextRuns = useMemo(() => previewSchedule(cronExpression, timezone), [cronExpression, timezone]);
  const lock = useRef(false);
  const [liveAttempt, setLiveAttempt] = useState<{token: string; key: string}>();
  const [editingJob, setEditingJob] = useState<Job>();
  const [confirmation, setConfirmation] = useState<LiveConfirmation>();

  const load = useCallback(async () => {
    try {
      const [nextAccounts, nextMessages, nextAudiences, nextJobs, nextSchedules] = await Promise.all([
        client.accounts(workspaceId), client.messages(workspaceId), client.audiences(workspaceId),
        client.jobs(workspaceId), client.schedules(workspaceId),
      ]);
      setAccounts(nextAccounts); setMessages(nextMessages); setAudiences(nextAudiences); setJobs(nextJobs);
      setSchedules(nextSchedules);
      setAccountId((current) => current || nextAccounts[0]?.id || "");
      setMessageId((current) => current || nextMessages[0]?.id || "");
      setAudienceId((current) => current || nextAudiences[0]?.id || "");
      setScheduleJobId((current) => current || nextJobs[0]?.id || "");
      setError(undefined);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "任务资源加载失败");
    }
  }, [client, workspaceId]);
  useEffect(() => { void load(); }, [load]);

  async function createJob() {
    if (!canWrite || lock.current) return; lock.current = true;
    setSaving(true); setError(undefined);
    try {
      const request = { name, accountId, messageId, audienceId,
        policies: { concurrency: { minimum: 1, target: concurrency, maximum: Math.max(16, concurrency) } },
        enabled: true };
      if (editingJob) await client.updateJob(editingJob.id, request, workspaceId);
      else await client.createJob(request, workspaceId);
      await load();
      setEditingJob(undefined);
      setName(`Job ${jobs.length + 2}`);
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "任务创建失败");
    } finally {
      setSaving(false); lock.current = false;
    }
  }

  async function dryRun(job: Job) {
    if (!canWrite || lock.current) return; lock.current = true;
    setRunningJob(job.id); setError(undefined);
    try {
      await client.createRun(job.id, { dryRun: true, reason: "web-ui" }, crypto.randomUUID(), workspaceId);
      onNavigate("runs");
    } catch (nextError) {
      setError(nextError instanceof Error ? nextError.message : "Dry Run 创建失败");
    } finally {
      setRunningJob(undefined); lock.current = false;
    }
  }

  async function prepareLive(job: Job) {
    if (!canWrite || lock.current || liveAttempt) return; lock.current = true;
    setRunningJob(job.id); setError(undefined);
    try { setConfirmation(await client.confirmRun(job.id, workspaceId)); }
    catch (nextError) { setError(nextError instanceof Error ? nextError.message : "发送确认加载失败"); }
    finally { setRunningJob(undefined); lock.current = false; }
  }

  async function sendLive() {
    if (!canWrite || lock.current || !confirmation || !(Date.parse(confirmation.expiresAt) > Date.now())) return;
    const attempt = liveAttempt ?? { token: confirmation.confirmationToken, key: crypto.randomUUID() };
    if (attempt.token !== confirmation.confirmationToken) return;
    setLiveAttempt(attempt); lock.current = true; setRunningJob(confirmation.jobId);
    try {
      await client.createRun(confirmation.jobId, { dryRun: false, reason: "web-ui-live",
        confirmationToken: attempt.token }, attempt.key, workspaceId);
      setConfirmation(undefined); setLiveAttempt(undefined); onNavigate("runs");
    } catch (nextError) { setError(nextError instanceof Error ? nextError.message : "正式运行创建失败"); }
    finally { setRunningJob(undefined); lock.current = false; }
  }

  function editJob(job: Job) {
    setEditingJob(job); setName(job.name); setAccountId(job.accountId); setMessageId(job.messageId);
    setAudienceId(job.audienceId);
    const policy = job.policies.concurrency as { target?: number } | undefined;
    setConcurrency(policy?.target ?? 8);
  }

  async function jobAction(job: Job, kind: "copy" | "toggle" | "archive") {
    if (!canWrite || lock.current) return; lock.current = true;
    try {
      if (kind === "copy") { const copyName = window.prompt("任务副本名称", `${job.name} copy`); if (!copyName) return; await client.copyJob(job.id, copyName, workspaceId); }
      else await client.updateJob(job.id, kind === "archive" ? { archived: true }
        : { enabled: !job.enabled }, workspaceId);
      await load();
    } catch (nextError) { setError(nextError instanceof Error ? nextError.message : "任务操作失败"); } finally { lock.current = false; }
  }

  async function createSchedule() {
    if (!canWrite || lock.current || !scheduleJobId || !nextRuns.validZone || !nextRuns.syntaxValid) return;
    lock.current = true; setScheduleSaving(true); setError(undefined);
    try {
      // Saving or editing a schedule cannot silently enable future delivery.
      const request = { name: scheduleName.trim() || `Schedule ${schedules.length + 1}`, jobId: scheduleJobId,
        cronExpression: cronExpression.trim(), timezone, misfirePolicy: "SKIP" as const, enabled: false };
      if (editingSchedule) await client.updateSchedule(editingSchedule.id, request, workspaceId);
      else await client.createSchedule(request, workspaceId);
      setEditingSchedule(undefined); setScheduleName(""); await load();
    } catch (problem) { setError(problem instanceof Error ? problem.message : "调度保存失败"); }
    finally { lock.current = false; setScheduleSaving(false); }
  }

  async function toggleSchedule(schedule: Schedule) {
    if (!canWrite || lock.current) return;
    if (!schedule.enabled && !window.confirm(`启用后将执行真实发送。请确认任务、受众、时区 ${schedule.timezone} 和 Cron ${schedule.cronExpression}。Service 将计算下次执行时间。确认启用？`)) return;
    lock.current = true; setScheduleSaving(true); setError(undefined);
    try { await client.setScheduleEnabled(schedule.id, !schedule.enabled, workspaceId); await load(); }
    catch (problem) { setError(problem instanceof Error ? problem.message : "调度更新失败"); }
    finally { lock.current = false; setScheduleSaving(false); }
  }

  function editSchedule(schedule: Schedule) {
    setEditingSchedule(schedule); setScheduleName(schedule.name); setScheduleJobId(schedule.jobId);
    setTimezone(schedule.timezone); setCronExpression(schedule.cronExpression);
  }
  async function deleteSchedule(schedule: Schedule) {
    if (!canWrite || lock.current || !window.confirm(`删除调度 ${schedule.name}？`)) return;
    lock.current = true; setScheduleSaving(true);
    try { await client.deleteSchedule(schedule.id, workspaceId); await load(); }
    catch (problem) { setError(problem instanceof Error ? problem.message : "调度删除失败"); }
    finally { lock.current = false; setScheduleSaving(false); }
  }

  const ready = Boolean(accountId && messageId && audienceId && name.trim());
  return (
    <div className="page resource-page">
      <section className="page-heading page-heading--compact">
        <div><p className="eyebrow">EXECUTION DEFINITION</p><h2>任务与调度</h2><p>组合账号、消息、受众与执行策略，先 Dry Run 再正式发送。</p></div>
        <Badge tone={ready ? "success" : "warning"}>{ready ? "Ready" : "需要上游资源"}</Badge>
      </section>
      {error ? <div className="inline-error">{error}</div> : null}
      <div className="composer-layout">
        <section className="panel composer-panel compact-form">
          <PanelHeader title={editingJob ? "编辑任务" : "新建任务"} description="Run 创建时会冻结所有资源修订" />
          <label className="simple-field"><span>名称</span><input value={name} onChange={(event) => setName(event.target.value)} /></label>
          <label className="simple-field"><span>账号</span><select value={accountId} onChange={(event) => setAccountId(event.target.value)}><option value="">请选择</option>{accounts.map((item) => <option key={item.id} value={item.id}>{item.name}</option>)}</select></label>
          <label className="simple-field"><span>消息</span><select value={messageId} onChange={(event) => setMessageId(event.target.value)}><option value="">请选择</option>{messages.map((item) => <option key={item.id} value={item.id}>{item.name} · r{item.revision}</option>)}</select></label>
          <label className="simple-field"><span>受众</span><select value={audienceId} onChange={(event) => setAudienceId(event.target.value)}><option value="">请选择</option>{audiences.map((item) => <option key={item.id} value={item.id}>{item.name} · {item.recordCount} items</option>)}</select></label>
          <label className="simple-field"><span>目标并发</span><input type="number" min={1} max={256} value={concurrency} onChange={(event) => setConcurrency(Number(event.target.value))} /></label>
          <div className="form-actions"><Button variant="primary" disabled={!canWrite || !ready || saving} onClick={() => void createJob()}>{saving ? "保存中…" : editingJob ? "保存修改" : "保存任务"}</Button>{editingJob ? <Button onClick={() => setEditingJob(undefined)}>取消</Button> : null}</div>
        </section>
        <section className="panel resource-list-panel">
          <div className="list-toolbar"><strong>任务定义</strong><Badge>{jobs.length}</Badge><Button variant="ghost" onClick={() => void load()}>刷新</Button></div>
          {jobs.length === 0 ? <EmptyState icon={<Icon name="task" />} title="还没有任务" description="先创建账号、消息和受众，再在左侧组合执行定义。" /> : null}
          <div className="job-card-list">{jobs.map((job) => <article key={job.id}>
            <div className="job-card-heading"><div><strong>{job.name}</strong><small>{shortId(job.id)}</small></div><Badge tone={job.enabled ? "success" : "neutral"}>{job.status}</Badge></div>
            <div className="job-links"><span>Account <code>{shortId(job.accountId)}</code></span><span>Message <code>{shortId(job.messageId)}</code></span><span>Audience <code>{shortId(job.audienceId)}</code></span></div>
            <div className="job-actions"><Button disabled={!canWrite || !job.enabled || Boolean(runningJob)} onClick={() => void dryRun(job)}>Dry Run</Button><Button variant="primary" disabled={!canWrite || !job.enabled || Boolean(runningJob) || Boolean(liveAttempt)} onClick={() => void prepareLive(job)}>正式发送</Button><Button variant="ghost" onClick={() => editJob(job)}>编辑</Button><Button variant="ghost" disabled={!canWrite} onClick={() => void jobAction(job, "copy")}>复制</Button><Button variant="ghost" disabled={!canWrite} onClick={() => void jobAction(job, "toggle")}>{job.enabled ? "停用" : "启用"}</Button>{!job.archived ? <Button variant="ghost" disabled={!canWrite} onClick={() => void jobAction(job, "archive")}>归档</Button> : null}</div>
          </article>)}</div>
          {confirmation ? <div className="live-confirmation"><h3>正式发送确认</h3><p>Provider: {confirmation.providerId} {confirmation.providerVersion}</p><p>账号: {confirmation.accountName}</p><p>受众: {confirmation.audienceName} · {confirmation.audienceCount} 人</p><p>目标并发: {confirmation.targetConcurrency} · 限速: {confirmation.rateLimitPermits === Number.MAX_SAFE_INTEGER ? "无限制" : `${confirmation.rateLimitPermits}/${confirmation.rateLimitPeriod}`}</p><p>预计发送规模: {confirmation.estimatedItems}</p><pre>{JSON.stringify(confirmation.policies, null, 2)}</pre><div className="form-actions"><Button variant="primary" disabled={!canWrite || Boolean(runningJob) || !(Date.parse(confirmation.expiresAt) > Date.now())} onClick={() => void sendLive()}>{liveAttempt ? "按原幂等键重试" : "我已核对，开始发送"}</Button><Button disabled={Boolean(liveAttempt) || Boolean(runningJob)} onClick={() => setConfirmation(undefined)}>取消</Button>{liveAttempt ? <p className="inline-error">此前发送结果待核实；请在运行中心检查，避免重复发送。</p> : null}</div></div> : null}
        </section>
      </div>
      <section className="panel recent-panel schedule-panel">
        <PanelHeader title="Cron 调度" description="Service 以数据库幂等键触发，PostgreSQL Server 模式由 advisory lock 选主" />
        <div className="schedule-composer">
          <label className="simple-field"><span>调度名称</span><input disabled={!canWrite || scheduleSaving} value={scheduleName} onChange={event => setScheduleName(event.target.value)} placeholder="选填" /></label>
          <label className="simple-field"><span>任务</span><select disabled={!canWrite || scheduleSaving} value={scheduleJobId} onChange={(event) => setScheduleJobId(event.target.value)}><option value="">请选择</option>{jobs.map((job) => <option key={job.id} value={job.id}>{job.name}</option>)}</select></label>
          <label className="simple-field"><span>六段 Cron</span><input disabled={!canWrite || scheduleSaving} value={cronExpression} onChange={(event) => setCronExpression(event.target.value)} /></label>
          <label className="simple-field"><span>调度时区</span><input list="schedule-timezones" disabled={!canWrite || scheduleSaving} value={timezone} onChange={event => setTimezone(event.target.value)} /></label>
          <datalist id="schedule-timezones">{["UTC","Asia/Shanghai","Asia/Tokyo","America/New_York","Europe/London",Intl.DateTimeFormat().resolvedOptions().timeZone].filter((value,index,items) => items.indexOf(value)===index).map(value => <option key={value} value={value} />)}</datalist>
          <Button variant="primary" disabled={!canWrite || scheduleSaving || !scheduleJobId || !nextRuns.validZone || !nextRuns.syntaxValid} onClick={() => void createSchedule()}>{editingSchedule ? "保存为停用调度" : "创建停用调度"}</Button>
          {editingSchedule ? <Button onClick={() => { setEditingSchedule(undefined); setScheduleName(""); }}>取消编辑</Button> : null}
        </div>
        <div className="api-safety-note"><p>新建和编辑后的调度默认停用，错过的时间不补发（SKIP），启用时再次确认真实发送。</p></div>
        <div role="status" className="schedule-preview"><strong>下次执行预览 · {timezone || "未选择时区"}</strong>
          {!nextRuns.validZone ? <p>请输入有效 IANA 时区，如 Asia/Shanghai。</p> : !nextRuns.syntaxValid ? <p>请输入六段 Cron（秒 分 时 日 月 周）。</p> : nextRuns.supported && nextRuns.times.length ? <ul>{nextRuns.times.map(time => <li key={time.toISOString()}>{formatScheduledTime(time, timezone)}</li>)}</ul> : <p>复杂表达式由 Service 计算；保存停用调度后查看准确时间。</p>}
          <small>本地常见表达式估算，夏令时及复杂规则以 Service 计算为准。</small>
        </div>
        {schedules.length === 0 ? <EmptyState icon={<Icon name="task" />} title="还没有调度" description="选择一个已启用任务并设置 Cron 表达式。" /> : null}
        <div className="resource-card-list">{schedules.map((schedule) => <article key={schedule.id}>
          <span className="resource-card-icon"><Icon name="task" /></span>
          <div><strong>{schedule.name}</strong><small>{schedule.cronExpression} · {schedule.timezone}</small><code>{schedule.enabled ? "下次执行" : "参考时间（停用）"} {formatScheduledTime(schedule.nextFireAt, schedule.timezone)}</code></div>
          <div className="heading-actions"><Button variant="ghost" disabled={scheduleSaving} onClick={() => editSchedule(schedule)}>完整编辑</Button><Button variant="ghost" disabled={!canWrite || scheduleSaving} onClick={() => void toggleSchedule(schedule)}>{schedule.enabled ? "停用" : "启用"}</Button><Button variant="ghost" disabled={!canWrite || scheduleSaving} onClick={() => void deleteSchedule(schedule)}>删除</Button></div>
        </article>)}</div>
      </section>
    </div>
  );
}
