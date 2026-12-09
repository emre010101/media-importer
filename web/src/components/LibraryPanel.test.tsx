import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { makeJellyfinStatus } from '../test/fixtures';

const mocks = vi.hoisted(() => ({
  jellyfinLibrary: vi.fn(),
}));

vi.mock('../lib/api', () => ({
  api: { jellyfinLibrary: mocks.jellyfinLibrary },
}));

import { LibraryPanel } from './LibraryPanel';

describe('LibraryPanel', () => {
  beforeEach(() => {
    mocks.jellyfinLibrary.mockReset();
  });

  it('explains that Jellyfin is optional when disabled', () => {
    render(
      <LibraryPanel status={makeJellyfinStatus()} scanBusy={false} onScan={vi.fn()} onRefresh={vi.fn()} />,
    );

    expect(screen.getByText(/Jellyfin is optional and currently disabled/)).toBeInTheDocument();
    expect(mocks.jellyfinLibrary).not.toHaveBeenCalled();
  });

  it('shows a missing API key state', () => {
    render(
      <LibraryPanel
        status={makeJellyfinStatus({ integrationEnabled: true, configured: false, message: 'No key' })}
        scanBusy={false}
        onScan={vi.fn()}
        onRefresh={vi.fn()}
      />,
    );

    expect(screen.getByText('API key missing')).toBeInTheDocument();
    expect(screen.getByText('No key')).toBeInTheDocument();
  });

  it('lists posters for a reachable library', async () => {
    mocks.jellyfinLibrary.mockResolvedValue([
      {
        id: 'abcdef0123456789abcdef0123456789',
        name: 'The Matrix',
        year: 1999,
        posterUrl: '/api/v1/jellyfin/items/abcdef0123456789abcdef0123456789/poster',
      },
    ]);
    render(
      <LibraryPanel
        status={makeJellyfinStatus({
          integrationEnabled: true,
          configured: true,
          reachable: true,
          serverName: 'Home Jellyfin',
        })}
        scanBusy={false}
        onScan={vi.fn()}
        onRefresh={vi.fn()}
      />,
    );

    expect(await screen.findByText('The Matrix')).toBeInTheDocument();
    expect(screen.getByAltText('Poster for The Matrix')).toHaveAttribute(
      'src',
      '/api/v1/jellyfin/items/abcdef0123456789abcdef0123456789/poster',
    );
    expect(screen.getByText(/indexing not verified/)).toBeInTheDocument();
  });

  it('searches the library and requests a scan', async () => {
    const user = userEvent.setup();
    const onScan = vi.fn();
    mocks.jellyfinLibrary.mockResolvedValue([]);
    render(
      <LibraryPanel
        status={makeJellyfinStatus({ integrationEnabled: true, configured: true, reachable: true })}
        scanBusy={false}
        onScan={onScan}
        onRefresh={vi.fn()}
      />,
    );

    await user.type(screen.getByPlaceholderText('Search movies'), 'matrix');
    await user.click(screen.getByRole('button', { name: 'Search' }));
    await waitFor(() => expect(mocks.jellyfinLibrary).toHaveBeenCalledWith('matrix'));

    await user.click(screen.getByRole('button', { name: 'Scan library' }));
    expect(onScan).toHaveBeenCalled();
    expect(await screen.findByText(/No movies matched/)).toBeInTheDocument();
  });
});
