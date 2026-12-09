import { useState } from 'react';

export interface AddJobInput {
  source: string;
  title?: string;
  year?: number;
}

interface Props {
  onSubmit: (input: AddJobInput) => Promise<void>;
}

export function AddJobForm({ onSubmit }: Props) {
  const [source, setSource] = useState('');
  const [title, setTitle] = useState('');
  const [year, setYear] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const submit = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError(null);

    const trimmedSource = source.trim();
    if (!trimmedSource) {
      setError('Paste a magnet link or an HTTP(S) .torrent URL.');
      return;
    }

    let parsedYear: number | undefined;
    if (year.trim()) {
      const value = Number(year.trim());
      if (!Number.isInteger(value) || value < 1888 || value > 2100) {
        setError('Year must be a whole number between 1888 and 2100.');
        return;
      }
      parsedYear = value;
    }

    setBusy(true);
    try {
      await onSubmit({
        source: trimmedSource,
        title: title.trim() || undefined,
        year: parsedYear,
      });
      setSource('');
      setTitle('');
      setYear('');
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Could not queue the job.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="card space-y-3" onSubmit={submit} aria-label="Add download">
      <div>
        <h2 className="text-base font-semibold">Add a download</h2>
        <p className="mt-1 text-sm text-muted">
          Magnet link or HTTP(S) <code>.torrent</code> URL. Title and year are optional overrides.
        </p>
      </div>
      <label className="block text-sm">
        <span className="mb-1 block text-fg">Source</span>
        <input
          className="input"
          name="source"
          value={source}
          onChange={(event) => setSource(event.target.value)}
          placeholder="magnet:?xt=urn:btih:…"
          autoComplete="off"
          spellCheck={false}
        />
      </label>
      <div className="grid gap-3 sm:grid-cols-[1fr_8rem]">
        <label className="block text-sm">
          <span className="mb-1 block text-fg">Title override</span>
          <input
            className="input"
            name="title"
            value={title}
            onChange={(event) => setTitle(event.target.value)}
            placeholder="Optional"
          />
        </label>
        <label className="block text-sm">
          <span className="mb-1 block text-fg">Year</span>
          <input
            className="input"
            name="year"
            inputMode="numeric"
            value={year}
            onChange={(event) => setYear(event.target.value)}
            placeholder="Optional"
          />
        </label>
      </div>
      {error ? (
        <p className="rounded-lg border border-rose-500/40 bg-rose-500/10 px-3 py-2 text-sm text-rose-300" role="alert">
          {error}
        </p>
      ) : null}
      <div className="flex items-center justify-end">
        <button className="btn btn-primary" type="submit" disabled={busy}>
          {busy ? 'Queueing…' : 'Queue download'}
        </button>
      </div>
    </form>
  );
}
