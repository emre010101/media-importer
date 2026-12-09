const STYLES: Record<string, string> = {
  QUEUED: 'border-slate-500/40 bg-slate-500/10 text-fg',
  SUBMITTING: 'border-accent/30 bg-accent/10 text-accent',
  DOWNLOADING: 'border-accent/30 bg-accent/10 text-accent',
  VERIFYING: 'border-accent/30 bg-accent/10 text-accent',
  READY_TO_IMPORT: 'border-accent/30 bg-accent/10 text-accent',
  IMPORTING: 'border-accent/30 bg-accent/10 text-accent',
  NEEDS_REVIEW: 'border-danger/30 bg-danger/10 text-danger',
  COMPLETED: 'border-success/30 bg-success/10 text-success',
  PAUSED: 'border-slate-500/40 bg-slate-500/10 text-fg',
  FAILED: 'border-danger/30 bg-danger/10 text-danger',
  CANCELLED: 'border-slate-600/40 bg-slate-600/10 text-muted',
};

export function StatusBadge({ status }: { status: string }) {
  const style = STYLES[status] ?? 'border-edge bg-white/5 text-fg';
  return (
    <span
      className={`inline-flex items-center rounded-full border px-2 py-0.5 text-xs font-semibold tracking-wide ${style}`}
    >
      {status.replaceAll('_', ' ')}
    </span>
  );
}
