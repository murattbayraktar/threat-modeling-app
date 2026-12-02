import { NavLink } from 'react-router-dom';

/** Bilgi tabanı altındaki iki ekran arasında geçiş. */
export default function KnowledgeTabs() {
  const cls = ({ isActive }: { isActive: boolean }) => 'tab' + (isActive ? ' active' : '');
  return (
    <nav className="tabs" aria-label="Bilgi tabanı bölümleri">
      <NavLink to="/knowledge" end className={cls}>Arama</NavLink>
      <NavLink to="/knowledge/bank" className={cls}>Banka geçmiş review'ları</NavLink>
    </nav>
  );
}
