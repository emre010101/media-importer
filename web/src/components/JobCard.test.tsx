import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { makeJob } from '../test/fixtures';
import { JobCard } from './JobCard';

describe('JobCard', () => {
  it('renders progress for an active download', () => {
    render(<JobCard job={makeJob()} onAction={vi.fn()} onResolve={vi.fn()} />);

    expect(screen.getByText('The Matrix')).toBeInTheDocument();
    expect(screen.getByText('45%')).toBeInTheDocument();
    expect(screen.getByText('DOWNLOADING')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Pause' })).toBeInTheDocument();
  });

  it('invokes the requested action', async () => {
    const user = userEvent.setup();
    const onAction = vi.fn();
    const job = makeJob();
    render(<JobCard job={job} onAction={onAction} onResolve={vi.fn()} />);

    await user.click(screen.getByRole('button', { name: 'Pause' }));

    expect(onAction).toHaveBeenCalledWith('pause', job);
  });

  it('shows readiness and starts an explicit import', async () => {
    const user = userEvent.setup();
    const onAction = vi.fn();
    const job = makeJob({
      status: 'READY_TO_IMPORT',
      progress: 1,
      allowedTransitions: ['IMPORTING', 'NEEDS_REVIEW', 'FAILED', 'CANCELLED'],
    });
    render(<JobCard job={job} onAction={onAction} onResolve={vi.fn()} />);

    await user.click(screen.getByRole('button', { name: 'Import now' }));

    expect(onAction).toHaveBeenCalledWith('import', job);
  });

  it('submits a resolve form for jobs needing review', async () => {
    const user = userEvent.setup();
    const onResolve = vi.fn();
    const job = makeJob({
      status: 'NEEDS_REVIEW',
      reviewReason: 'Could not determine the movie year',
      allowedTransitions: ['QUEUED', 'READY_TO_IMPORT', 'CANCELLED', 'FAILED'],
    });
    render(<JobCard job={job} onAction={vi.fn()} onResolve={onResolve} />);

    await user.click(screen.getByRole('button', { name: 'Resolve' }));
    await user.clear(screen.getByLabelText('Title'));
    await user.type(screen.getByLabelText('Title'), 'The Matrix');
    await user.clear(screen.getByLabelText('Year'));
    await user.type(screen.getByLabelText('Year'), '1999');
    await user.click(screen.getByRole('button', { name: 'Save resolution' }));

    expect(onResolve).toHaveBeenCalledWith(job, { title: 'The Matrix', year: 1999 });
  });

  it('shows failures without offering pause', () => {
    const job = makeJob({
      status: 'FAILED',
      failureCode: 'DOWNLOAD_ERROR',
      failureMessage: 'Transmission is unavailable',
      allowedTransitions: ['QUEUED', 'CANCELLED'],
    });
    render(<JobCard job={job} onAction={vi.fn()} onResolve={vi.fn()} />);

    expect(screen.getByText(/Transmission is unavailable/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Pause' })).not.toBeInTheDocument();
  });
});
