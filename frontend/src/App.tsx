import { useEffect, useState } from 'react';
import { NavLink, Route, Routes, useLocation } from 'react-router-dom';
import { api, currentUser, setCurrentUser } from './api/client';
import type { Meta } from './api/types';
import { MetaContext } from './lib/useMeta';
import ReviewList from './pages/ReviewList';
import NewReview from './pages/NewReview';
import ReviewDetail from './pages/ReviewDetail';
import KnowledgeSearch from './pages/KnowledgeSearch';
import BankReviews from './pages/BankReviews';
import RulesView from './pages/RulesView';
import MetricsView from './pages/MetricsView';
import Playground from './pages/Playground';
import HowItWorks from './pages/HowItWorks';
import SystemSettingsPage from './pages/SystemSettingsPage';
import { setWebLlmConfigUrl } from './lib/webllm';
import { useUnsavedGuard } from './lib/unsaved';

const MENU_KEY = 'tm-menu-collapsed';

/** Sekme başlıkları; inceleme sayfası kayıt yüklenince kendi başlığını yazar. */
const PAGE_TITLES: Record<string, string> = {
  '/': 'İncelemeler',
  '/new': 'Yeni inceleme',
  '/how-it-works': 'Nasıl çalışır?',
  '/knowledge': 'Bilgi tabanı (RAG)',
  '/knowledge/bank': "Banka geçmiş review'ları",
  '/rules': 'Kurallar ve risk',
  '/metrics': 'İzleme metrikleri',
  '/playground': 'Test ekranı (OCR/LLM)',
  '/settings': 'Sistem parametreleri',
};

function readMenuCollapsed(): boolean {
  try {
    return localStorage.getItem(MENU_KEY) === '1';
  } catch {
    return false;
  }
}

export default function App() {
  const [meta, setMeta] = useState<Meta | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [user, setUser] = useState(currentUser());
  const [menuCollapsed, setMenuCollapsed] = useState(readMenuCollapsed);
  useUnsavedGuard();
  const { pathname } = useLocation();
  // İnceleme sayfası tam genişlikte açılır; geri dönüş sayfa başlığındaki bağlantıdadır
  const focused = pathname.startsWith('/reviews/');

  useEffect(() => {
    const name = PAGE_TITLES[pathname] ?? (pathname.startsWith('/reviews/') ? 'İnceleme' : null);
    document.title = name ? `${name} · TM Asistan` : 'TM Asistan';
  }, [pathname]);

  useEffect(() => {
    try {
      localStorage.setItem(MENU_KEY, menuCollapsed ? '1' : '0');
    } catch {
      // depolama kapalıysa tercih yalnızca bu oturumda geçerli olur
    }
  }, [menuCollapsed]);

  useEffect(() => {
    const load = () =>
      api.meta().then((m) => {
        setMeta(m);
        setError(null);
        setWebLlmConfigUrl(m.llm.browserConfigUrl);
      }).catch((e) => setError(`Backend'e ulaşılamadı: ${e.message}`));
    load();
    // Sistem parametreleri kaydedilince menü ve ekranlar yeni değerleri görsün
    window.addEventListener('tm-meta-refresh', load);
    return () => window.removeEventListener('tm-meta-refresh', load);
  }, []);

  return (
    <MetaContext.Provider value={meta}>
      <div className="layout">
        {!focused && <nav className={'side' + (menuCollapsed ? ' collapsed' : '')} aria-label="Ana menü">
          <div className="side-head">
            <button
              type="button"
              className="menu-toggle"
              onClick={() => setMenuCollapsed((c) => !c)}
              aria-expanded={!menuCollapsed}
              aria-label={menuCollapsed ? 'Menüyü göster' : 'Menüyü gizle'}
              title={menuCollapsed ? 'Menüyü göster' : 'Menüyü gizle'}
            >
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true">
                <path d="M4 6h16M4 12h16M4 18h16" />
              </svg>
            </button>
            <div className="brand">
              <span className="brand-mark" aria-hidden="true">
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="#fff" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round">
                  <path d="M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z" />
                  <path d="M9 12l2 2 4-4" />
                </svg>
              </span>
              <span className="brand-text">
                <strong>TM Asistan</strong>
                <span>Threat modeling</span>
              </span>
            </div>
          </div>
          <NavLink to="/new" className="nav-new" title="Yeni inceleme">
            <span aria-hidden="true">+</span><span className="nav-label">Yeni inceleme</span>
          </NavLink>
          <NavItem to="/" end icon="list">İncelemeler</NavItem>
          <NavItem to="/knowledge" icon="book">Bilgi tabanı</NavItem>
          <NavItem to="/rules" icon="rules">Kurallar ve risk</NavItem>
          <NavItem to="/metrics" icon="chart">İzleme metrikleri</NavItem>
          <NavItem to="/how-it-works" icon="help">Nasıl çalışır?</NavItem>
          <div className="nav-group">Yönetim</div>
          <NavItem to="/playground" icon="flask">Test ekranı (OCR/LLM)</NavItem>
          <NavItem to="/settings" icon="settings">Sistem parametreleri</NavItem>
          <div className="side-foot">
            {meta && (
              <>
                <div className="kv"><span>Sunucu LLM</span><b>{meta.llm.serverProvider}</b></div>
                <div className="kv"><span>Model</span><b>{meta.llm.serverModel}</b></div>
                <div className="kv"><span>Arama</span><b>{meta.retrievalMode}</b></div>
              </>
            )}
            <label style={{ display: 'block', marginTop: 10 }}>
              Kullanıcı
              <input
                value={user}
                onChange={(e) => {
                  setUser(e.target.value);
                  setCurrentUser(e.target.value);
                }}
                aria-label="Kullanıcı adı"
              />
            </label>
          </div>
        </nav>}
        <main className="main">
          {error && <div className="notice error">{error}</div>}
          <Routes>
            <Route path="/" element={<ReviewList />} />
            <Route path="/new" element={<NewReview />} />
            <Route path="/reviews/:id" element={<ReviewDetail />} />
            <Route path="/knowledge" element={<KnowledgeSearch />} />
            <Route path="/knowledge/bank" element={<BankReviews />} />
            <Route path="/rules" element={<RulesView />} />
            <Route path="/metrics" element={<MetricsView />} />
            <Route path="/how-it-works" element={<HowItWorks />} />
            <Route path="/playground" element={<Playground />} />
            <Route path="/settings" element={<SystemSettingsPage />} />
          </Routes>
        </main>
      </div>
    </MetaContext.Provider>
  );
}

const ICONS: Record<string, JSX.Element> = {
  list: <><path d="M8 6h12M8 12h12M8 18h12" /><path d="M4 6h.01M4 12h.01M4 18h.01" /></>,
  book: <><path d="M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2z" /><path d="M4 19V5" /><path d="M9 7h6" /></>,
  rules: <><path d="M5 4h14v16H5z" /><path d="M9 9l2 2 4-4M9 15h6" /></>,
  chart: <><path d="M4 20V10M10 20V4M16 20v-7M22 20H2" /></>,
  help: <><circle cx="12" cy="12" r="9" /><path d="M9.5 9.5a2.5 2.5 0 1 1 3.5 2.3c-.7.3-1 .8-1 1.7M12 17h.01" /></>,
  flask: <><path d="M9 3h6M10 3v6l-5 9a2 2 0 0 0 2 3h10a2 2 0 0 0 2-3l-5-9V3" /><path d="M8 15h8" /></>,
  settings: <><path d="M4 6h10M18 6h2M4 12h4M12 12h8M4 18h12M20 18h0" /><circle cx="16" cy="6" r="2" /><circle cx="10" cy="12" r="2" /><circle cx="18" cy="18" r="2" /></>,
};

function NavItem({ to, end, icon, children }: { to: string; end?: boolean; icon: string; children: string }) {
  return (
    <NavLink to={to} end={end} title={children} className={({ isActive }) => 'nav' + (isActive ? ' active' : '')}>
      <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        {ICONS[icon]}
      </svg>
      <span className="nav-label">{children}</span>
    </NavLink>
  );
}
