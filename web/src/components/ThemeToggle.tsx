import { Moon, Sun } from 'lucide-react';
import { useTheme, type Theme } from '../lib/theme';

export function ThemeToggle() {
  const { theme, resolved, setTheme } = useTheme();

  const labels: Record<Theme, string> = {
    light: 'Light theme',
    dark: 'Dark theme',
    system: 'Use system theme',
  };

  return (
    <button
      type="button"
      className="btn text-xs"
      aria-label={labels[theme]}
      title={labels[theme]}
      onClick={() => {
        const next: Theme = theme === 'light' ? 'dark' : theme === 'dark' ? 'system' : 'light';
        setTheme(next);
      }}
    >
      {resolved === 'dark' ? <Moon className="w-4 h-4" /> : <Sun className="w-4 h-4" />}
      <span className="sr-only">{labels[theme]}</span>
    </button>
  );
}
