import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { AddJobForm } from './AddJobForm';

describe('AddJobForm', () => {
  it('submits a magnet link', async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn().mockResolvedValue(undefined);
    render(<AddJobForm onSubmit={onSubmit} />);

    await user.type(screen.getByLabelText('Source'), 'magnet:?xt=urn:btih:abc');
    await user.click(screen.getByRole('button', { name: 'Queue download' }));

    expect(onSubmit).toHaveBeenCalledWith({
      source: 'magnet:?xt=urn:btih:abc',
      title: undefined,
      year: undefined,
    });
  });

  it('passes an optional title and year override', async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn().mockResolvedValue(undefined);
    render(<AddJobForm onSubmit={onSubmit} />);

    await user.type(screen.getByLabelText('Source'), 'https://example.test/movie.torrent');
    await user.type(screen.getByLabelText('Title override'), 'The Matrix');
    await user.type(screen.getByLabelText('Year'), '1999');
    await user.click(screen.getByRole('button', { name: 'Queue download' }));

    expect(onSubmit).toHaveBeenCalledWith({
      source: 'https://example.test/movie.torrent',
      title: 'The Matrix',
      year: 1999,
    });
  });

  it('requires a source', async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn();
    render(<AddJobForm onSubmit={onSubmit} />);

    await user.click(screen.getByRole('button', { name: 'Queue download' }));

    expect(onSubmit).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('Paste a magnet link');
  });

  it('rejects an out-of-range year before calling the API', async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn();
    render(<AddJobForm onSubmit={onSubmit} />);

    await user.type(screen.getByLabelText('Source'), 'magnet:?xt=urn:btih:abc');
    await user.type(screen.getByLabelText('Year'), '1800');
    await user.click(screen.getByRole('button', { name: 'Queue download' }));

    expect(onSubmit).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('Year must be');
  });

  it('shows an API error and keeps the form usable', async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn().mockRejectedValue(new Error('This torrent is already tracked'));
    render(<AddJobForm onSubmit={onSubmit} />);

    await user.type(screen.getByLabelText('Source'), 'magnet:?xt=urn:btih:abc');
    await user.click(screen.getByRole('button', { name: 'Queue download' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('already tracked');
    expect(screen.getByRole('button', { name: 'Queue download' })).toBeEnabled();
  });
});
