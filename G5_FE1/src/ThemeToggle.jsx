import {Moon, Sun} from 'lucide-react';

export default function ThemeToggle({theme, onToggle}) {
 const enabled = theme === 'dark';
 const Icon = enabled ? Sun : Moon;
 return <button
  type="button"
  className="icon-btn theme-toggle"
  aria-label="Chế độ tối"
  aria-pressed={enabled}
  title={enabled ? 'Chuyển sang chế độ sáng' : 'Chuyển sang chế độ tối'}
  onClick={onToggle}
 ><Icon size={18} aria-hidden="true"/></button>;
}
