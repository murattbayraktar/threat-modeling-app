import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api/client';
import type { ReviewSummary } from '../api/types';
import { LEVEL_LABEL, STATUS_LABEL, fmtDate, levelClass } from '../lib/labels';
import { PHASES, phaseIndex } from '../lib/phases';

const STATUS_CLASS: Record<string, string> = {
  IN_PROGRESS: 'pill gray', WAITING_MODEL_APPROVAL: 'pill orange', WAITING_LLM: 'pill gray',
  IN_EXPERT_REVIEW: 'pill blue', COMPLETED: 'pill green', FAILED: 'pill red',
};

/** Analistten işlem bekleyen durumlar; listenin üstünde kart olarak gösterilir. */
const ACTION: Record<string, string> = {
  FAILED: 'Hatayı incele', WAITING_MODEL_APPROVAL: 'Modeli gözden geçir', IN_EXPERT_REVIEW: 'Karar vermeye devam et', WAITING_LLM: 'Tarayıcı LLM adımını aç',
};
const ACTION_ORDER = Object.keys(ACTION);
const MAX_WAITING = 4;

type SortKey = 'title' | 'status' | 'stage' | 'risk' | 'analyst' | 'updated';
interface Sort { key: SortKey; desc: boolean }

/** desc: sütuna ilk tıklamada uygulanan yön (risk ve tarih büyükten küçüğe başlar). */
const COLUMNS: { key: SortKey; label: string; desc: boolean }[] = [
  { key: 'title', label: 'Proje', desc: false },
  { key: 'status', label: 'Durum', desc: false },
  { key: 'stage', label: 'Aşama', desc: false },
  { key: 'risk', label: 'Risk özeti', desc: true },
  { key: 'analyst', label: 'Analist', desc: false },
  { key: 'updated', label: 'Güncelleme', desc: true },
];
const DEFAULT_SORT: Sort = { key: 'updated', desc: true };
const SORT_KEY = 'tm-review-sort';

const text = (a = '', b = '') => a.localeCompare(b, 'tr', { numeric: true, sensitivity: 'base' });
/** Durum sıralaması: önce analistten işlem bekleyenler, sonra işlenen ve tamamlananlar. */
const STATUS_ORDER = [...ACTION_ORDER, 'IN_PROGRESS', 'COMPLETED'];

const COMPARE: Record<SortKey, (a: ReviewSummary, b: ReviewSummary) => number> = {
  title: (a, b) => text(a.review.title, b.review.title),
  status: (a, b) => STATUS_ORDER.indexOf(a.review.status) - STATUS_ORDER.indexOf(b.review.status),
  stage: (a, b) => phaseIndex(a.review.currentStage) - phaseIndex(b.review.currentStage),
  // Önce kritik sayısı, eşitse yüksek, orta, düşük
  risk: (a, b) => ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'].reduce((r, l) => r || (a.threatLevels[l] ?? 0) - (b.threatLevels[l] ?? 0), 0),
  analyst: (a, b) => text(a.review.analyst, b.review.analyst),
  updated: (a, b) => a.review.updatedAt.localeCompare(b.review.updatedAt),
};

function readSort(): Sort {
  try {
    const s = JSON.parse(localStorage.getItem(SORT_KEY) ?? '');
    return COLUMNS.some((c) => c.key === s.key) ? { key: s.key, desc: !!s.desc } : DEFAULT_SORT;
  } catch {
    return DEFAULT_SORT;
  }
}

const FILTERS: { id: string; label: string; match: (status: string) => boolean }[] = [
  { id: 'ALL', label: 'Tümü', match: () => true },
  { id: 'ACTION', label: 'Aksiyon bekleyen', match: (s) => s in ACTION },
  { id: 'RUNNING', label: 'İşleniyor', match: (s) => s === 'IN_PROGRESS' },
  { id: 'COMPLETED', label: 'Tamamlanan', match: (s) => s === 'COMPLETED' },
  { id: 'FAILED', label: 'Hata', match: (s) => s === 'FAILED' },
];

export default function ReviewList() {
  const [items, setItems] = useState<ReviewSummary[] | null>(null);
  const [q, setQ] = useState('');
  const [filter, setFilter] = useState<string>('ALL');
  const [error, setError] = useState<string | null>(null);
  const [sort, setSort] = useState(readSort);
  const [clearing, setClearing] = useState(false);

  /** Test amaçlı: tüm incelemeleri, belgeleri ve yüklenen dosyaları kalıcı olarak siler. */
  async function clearAll() {
    const n = items?.length ?? 0;
    if (!window.confirm(`Tüm incelemeler (${n} kayıt), belgeleri, tehditleri ve yüklenen dosyalar kalıcı olarak silinecek. Sistem parametreleri ve bilgi tabanı etkilenmez. Bu işlem geri alınamaz. Devam edilsin mi?`)) return;
    setClearing(true);
    try {
      await api.deleteAllReviews();
      setItems(await api.reviews());
      setError(null);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setClearing(false);
    }
  }

  function sortBy(key: SortKey, firstDesc: boolean) {
    const next = { key, desc: sort.key === key ? !sort.desc : firstDesc };
    setSort(next);
    try {
      localStorage.setItem(SORT_KEY, JSON.stringify(next));
    } catch {
      // tercih yalnızca bu oturumda geçerli olur
    }
  }

  useEffect(() => {
    const load = () => api.reviews().then((list) => { setItems(list); setError(null); }).catch((e) => setError(e.message));
    load();
    const t = setInterval(load, 5000);
    return () => clearInterval(t);
  }, []);

  const matcher = FILTERS.find((x) => x.id === filter) ?? FILTERS[0];
  const shown = (items ?? []).filter((i) =>
    matcher.match(i.review.status) &&
    (q === '' || `${i.review.code} ${i.review.title} ${i.review.businessUnit} ${i.review.analyst}`.toLowerCase().includes(q.toLowerCase())))
    // Eşit değerlerde en son güncellenen üstte kalır
    .sort((a, b) => (sort.desc ? -1 : 1) * COMPARE[sort.key](a, b) || COMPARE.updated(b, a));
  const waiting = (items ?? []).filter((i) => i.review.status in ACTION)
    .sort((a, b) => ACTION_ORDER.indexOf(a.review.status) - ACTION_ORDER.indexOf(b.review.status) || b.review.updatedAt.localeCompare(a.review.updatedAt));

  return (
    <>
      <div className="row between" style={{ alignItems: 'flex-end' }}>
        <div className="stack" style={{ gap: 4 }}>
          <h1>İncelemeler</h1>
          <span className="muted">Önce sizden aksiyon bekleyen kayıtlar gösterilir.</span>
        </div>
        <div className="row">
          <input type="search" placeholder="Kayıt, proje veya analist ara" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Ara" style={{ width: 320, maxWidth: '100%' }} />
          <button type="button" className="btn" onClick={clearAll} disabled={clearing || !items?.length} title="Test amaçlı: tüm incelemeleri ve detaylarını siler">
            {clearing ? 'Siliniyor…' : 'Tümünü sil (test)'}
          </button>
          <Link to="/new" className="btn primary">+ Yeni inceleme</Link>
        </div>
      </div>
      {error && (
        <div className="notice error" role="alert">{items === null ? 'Liste alınamadı' : 'Liste güncellenemedi'}: {error} Yeniden deneniyor.</div>
      )}
      {waiting.length > 0 && (
        <section className="stack" aria-label="Sizi bekleyenler">
          <div className="waiting">
            {waiting.slice(0, MAX_WAITING).map(({ review: r, pendingDecisions }) => (
              <Link key={r.id} to={`/reviews/${r.id}`} className={'card waiting-card' + (r.status === 'FAILED' ? ' failed' : '')} title={`${r.title} · ${STATUS_LABEL[r.status]}`}>
                <span className="mono muted">{r.code}</span>
                <strong>{r.title}</strong>
                <span className="small muted">{[r.businessUnit, pendingDecisions ? `${pendingDecisions} karar bekliyor` : ''].filter(Boolean).join(' · ') || '\u00a0'}</span>
                <span className="small go">{ACTION[r.status]} →</span>
              </Link>
            ))}
          </div>
          {waiting.length > MAX_WAITING && (
            <div><button type="button" className="btn small link" onClick={() => setFilter('ACTION')}>Bekleyen {waiting.length} kaydın tümünü listede göster</button></div>
          )}
        </section>
      )}
      <div className="card flush">
        <div className="card-head">
          <div className="row" style={{ gap: 8 }}>
            {FILTERS.map((x) => (
              <button key={x.id} type="button" className="filter" aria-pressed={filter === x.id} onClick={() => setFilter(x.id)}>
                {x.label}{items !== null ? ` · ${items.filter((i) => x.match(i.review.status)).length}` : ''}
              </button>
            ))}
          </div>
        </div>
        <div className="scroll-x">
          <table className="tbl compact review-list">
            <thead>
              <tr>
                {COLUMNS.map((c) => {
                  const active = sort.key === c.key;
                  return (
                    <th key={c.key} aria-sort={active ? (sort.desc ? 'descending' : 'ascending') : undefined}>
                      <button type="button" className="th-sort" onClick={() => sortBy(c.key, c.desc)}>
                        {c.label}<span aria-hidden="true">{active ? (sort.desc ? '↓' : '↑') : '↕'}</span>
                      </button>
                    </th>
                  );
                })}
              </tr>
            </thead>
            <tbody>
              {items === null && <tr><td colSpan={6} className="muted">{error ? 'Kayıtlar henüz alınamadı.' : 'Yükleniyor…'}</td></tr>}
              {items !== null && items.length > 0 && shown.length === 0 && (
                <tr><td colSpan={6} className="muted">
                  Arama veya filtreyle eşleşen kayıt yok.{' '}
                  <button type="button" className="btn small link" onClick={() => { setQ(''); setFilter('ALL'); }}>Filtreleri temizle</button>
                </td></tr>
              )}
              {items !== null && items.length === 0 && (
                <tr><td colSpan={6} className="muted">Kayıt yok. <Link to="/new">Yeni inceleme başlatın</Link> veya örnek projelerden birini deneyin.</td></tr>
              )}
              {shown.map(({ review: r, threatLevels, pendingDecisions }) => (
                <tr key={r.id}>
                  <td className="title-cell" style={{ overflowWrap: 'anywhere' }}>
                    <Link to={`/reviews/${r.id}`} className="title-link">{r.title}</Link>
                    <div className="small muted">{[r.code, r.businessUnit, r.llmMode === 'BROWSER' ? 'Tarayıcı LLM' : ''].filter(Boolean).join(' · ')}</div>
                  </td>
                  <td>
                    <span className={STATUS_CLASS[r.status]}>{STATUS_LABEL[r.status]}</span>
                    {pendingDecisions > 0 && <div className="small muted">{pendingDecisions} karar bekliyor</div>}
                  </td>
                  <td className="stage-cell">{phaseIndex(r.currentStage) + 1} · {PHASES[phaseIndex(r.currentStage)].label}</td>
                  <td>
                    <div className="row" style={{ gap: 4 }}>
                      {['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'].filter((l) => threatLevels[l]).map((l) => (
                        <span key={l} className={levelClass(l)}>{threatLevels[l]} {LEVEL_LABEL[l].toLowerCase()}</span>
                      ))}
                      {Object.keys(threatLevels).length === 0 && <span className="muted">–</span>}
                    </div>
                  </td>
                  <td>{r.analyst}</td>
                  <td className="muted">{fmtDate(r.updatedAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </>
  );
}
