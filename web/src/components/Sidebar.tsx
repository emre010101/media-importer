import { useState } from 'react';
import { ArrowUpRight, BookOpen, Clapperboard, Compass, Download, History, LayoutDashboard, Library, Menu, Monitor, Settings, X } from 'lucide-react';
import type { JellyfinStatus, SystemStatus } from '../lib/api';
import { ThemeToggle } from './ThemeToggle';

export type Page = 'overview' | 'downloads' | 'library' | 'catalog' | 'discover' | 'history' | 'system' | 'settings';

const PAGES = [
  { id: 'overview', label: 'Overview', icon: LayoutDashboard },
  { id: 'downloads', label: 'Downloads', icon: Download },
  { id: 'library', label: 'Library', icon: Library },
  { id: 'catalog', label: 'Catalog', icon: BookOpen },
  { id: 'discover', label: 'Discover', icon: Compass },
  { id: 'history', label: 'History', icon: History },
  { id: 'system', label: 'System', icon: Monitor },
  { id: 'settings', label: 'Settings', icon: Settings },
] as const;

interface Props {
  page: Page;
  setPage: (next: Page) => void;
  system: SystemStatus | null;
  jellyfin: JellyfinStatus | null;
  onOpenJellyfin: () => void;
}

export function Sidebar({ page, setPage, system, jellyfin, onOpenJellyfin }: Props) {
  const [open, setOpen] = useState(false);

  return (
    <aside className="self-start border-b border-edge bg-panel md:sticky md:top-0 md:flex md:h-screen md:flex-col md:border-b-0 md:border-r">
      <div className="flex items-center justify-between gap-3 px-4 py-4 md:px-5 md:py-6">
        <button type="button" className="flex items-center gap-3 text-left" onClick={() => {
          setPage('overview');
          setOpen(false);
        }}>
          <span className="grid size-9 place-items-center rounded-lg border border-accent/30 bg-accent/10 text-accent">
            <Clapperboard size={19} aria-hidden="true" />
          </span>
          <span className="font-semibold tracking-tight">Media Importer</span>
        </button>
        <button type="button" className="btn md:hidden" aria-label={open ? 'Close navigation' : 'Open navigation'}
          aria-controls="app-navigation" aria-expanded={open} onClick={() => setOpen(!open)}>
          {open ? <X size={18} aria-hidden="true" /> : <Menu size={18} aria-hidden="true" />}
        </button>
      </div>

      <div id="app-navigation" className={`${open ? 'flex' : 'hidden'} min-h-0 flex-1 flex-col md:flex`}>
        <nav className="space-y-1 px-3 pb-3 md:flex-1 md:overflow-y-auto" aria-label="Main navigation">
          {PAGES.map(({ id, label, icon: Icon }) => (
            <button key={id} type="button" className="nav-item" aria-current={page === id ? 'page' : undefined}
              onClick={() => {
                setPage(id);
                setOpen(false);
              }}>
              <Icon size={17} aria-hidden="true" />
              {label}
            </button>
          ))}
        </nav>

        <div className="space-y-3 border-t border-edge p-4">
          {jellyfin?.integrationEnabled && jellyfin.publicUrl ? (
            <button type="button" className="btn w-full justify-between" onClick={onOpenJellyfin}>
              Open Jellyfin <ArrowUpRight size={16} aria-hidden="true" />
            </button>
          ) : null}
          <div className="flex items-center justify-between gap-2">
            {system?.version ? <span className="text-xs text-muted">v{system.version}</span> : <span />}
            <ThemeToggle />
          </div>
        </div>
      </div>
    </aside>
  );
}
