import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { api } from '../api/client';
import type { ReviewDetail as Detail } from '../api/types';
import PipelineProgress from '../components/PipelineProgress';
import BrowserLlmPanel from '../components/BrowserLlmPanel';
import ModelEditor from '../components/ModelEditor';
import ThreatReview from '../components/ThreatReview';
import ReportView from '../components/ReportView';
import TracePanel from '../components/TracePanel';
import DocumentsPanel from '../components/DocumentsPanel';
import CandidatesPanel from '../components/CandidatesPanel';
import { DATA_CLASSIFICATION_LABEL, STATUS_LABEL, STEP_STATUS_LABEL } from '../lib/labels';
import { confirmDiscard } from '../lib/unsaved';
import { PHASES, phaseState } from '../lib/phases';

type Tab = 'documents' | 'model' | 'candidates' | 'threats' | 'report' | 'trace';

const TAB_LABEL: Record<Tab, string> = {
  documents: 'Dokümanlar', model: 'Mimari model', candidates: 'Adaylar ve kaynaklar', threats: 'Tehditler', report: 'Rapor', trace: 'İzlenebilirlik',
};

/** Aşama gezintisindeki her aşamanın açtığı sekme. */
const PHASE_TAB: Record<string, Tab> = { documents: 'documents', model: 'model', analysis: 'candidates', review: 'threats' };

function defaultTab(d: Detail): Tab {
  switch (d.review.status) {
    case 'WAITING_MODEL_APPROVAL': return 'model';
    case 'IN_EXPERT_REVIEW': return 'threats';
    case 'COMPLETED': return 'report';
    default: return d.modelVersion ? 'model' : 'documents';
  }
}

export default function ReviewDetail() {
  const { id } = useParams<{ id: string }>();
  const [detail, setDetail] = useState<Detail | null>(null);
  const [tab, setTab] = useState<Tab | null>(null);
  const [version, setVersion] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  // Her başarısız yenilemede artar; böylece yeniden deneme zamanlayıcısı tekrar kurulur
  const [failures, setFailures] = useState(0);
  // Akış yeni bir analist adımına geçince ekran kendiliğinden değişmez; geçiş önerilir
  const [suggested, setSuggested] = useState<Tab | null>(null);

  const load = useCallback(async () => {
    try {
      const d = await api.review(id!);
      setDetail((prev) => {
        if (!prev || prev.review.status !== d.review.status || prev.modelVersion !== d.modelVersion || prev.threats !== d.threats) {
          setVersion((v) => v + 1);
        }
        if (prev && prev.review.status !== d.review.status) {
          setSuggested(['WAITING_MODEL_APPROVAL', 'IN_EXPERT_REVIEW', 'COMPLETED'].includes(d.review.status) ? defaultTab(d) : null);
        }
        return d;
      });
      setTab((t) => t ?? defaultTab(d));
      setLoadError(null);
    } catch (e) {
      setLoadError((e as Error).message);
      setFailures((n) => n + 1);
    }
  }, [id]);

  useEffect(() => {
    load();
  }, [load]);

  // Akış ilerlerken sık, beklerken seyrek yenile
  useEffect(() => {
    if (!detail) return;
    const active = detail.running || detail.review.status === 'IN_PROGRESS' || detail.review.status === 'WAITING_LLM';
    const t = setTimeout(load, active ? 1200 : 6000);
    return () => clearTimeout(t);
  }, [detail, failures, load]);

  // Önerilen ekran zaten açıksa öneri düşer
  useEffect(() => {
    if (suggested && suggested === tab) setSuggested(null);
  }, [suggested, tab]);

  const code = detail?.review.code;
  const title = detail?.review.title;
  useEffect(() => {
    if (code) document.title = `${code} ${title} · TM Asistan`;
  }, [code, title]);

  const refresh = useCallback(() => {
    setVersion((v) => v + 1);
    load();
  }, [load]);

  // Sayfanın tamamı yalnızca hiç veri alınamadıysa hataya döner; sonraki hatalar ekranı ve düzenlemeleri korur
  if (!detail) return loadError ? <div className="notice error" role="alert">{loadError}</div> : <div className="muted">Yükleniyor…</div>;
  const r = detail.review;
  const failed = detail.steps.find((s) => s.status === 'FAILED');
  const activeTab = tab ?? 'documents';
  const activePhase = activeTab === 'documents' ? 'documents' : activeTab === 'model' ? 'model' : activeTab === 'candidates' ? 'analysis' : activeTab === 'trace' ? null : 'review';

  function open(next: Tab) {
    if (next !== tab && !confirmDiscard()) return;
    setTab(next);
    if (next === suggested) setSuggested(null);
  }

  return (
    <>
      <header className="review-head">
        <div className="stack" style={{ gap: 4, minWidth: 0 }}>
          <div className="row small"><Link to="/">‹ İncelemeler</Link><span className="mono">{r.code}</span></div>
          <div className="row">
            <h1>{r.title}</h1>
            <span className="pill blue">{STATUS_LABEL[r.status]}</span>
            <span className="pill gray">LLM: {r.llmMode === 'BROWSER' ? 'Tarayıcı' : 'Sunucu'}</span>
          </div>
          <span className="muted small">{[r.businessUnit, r.dataClassification && (DATA_CLASSIFICATION_LABEL[r.dataClassification] ?? r.dataClassification), r.analyst && `Analist: ${r.analyst}`].filter(Boolean).join(' · ')}</span>
        </div>
        <div className="row no-print">
          {failed && <button className="btn primary" onClick={() => { setError(null); api.retry(r.id).then(refresh).catch((e) => setError(e.message)); }}>Başarısız adımı yeniden dene</button>}
          {r.llmMode === 'BROWSER' && <button className="btn" onClick={() => api.setLlmMode(r.id, 'SERVER').then(refresh)}>Sunucu LLM'ine geç</button>}
          <button className="btn" aria-pressed={activeTab === 'trace'} onClick={() => open('trace')}>Kanıt ve iz</button>
        </div>
      </header>

      <nav className="phases" aria-label="İnceleme aşamaları">
        {PHASES.map((p, i) => {
          const state = phaseState(detail.steps, p.stages);
          return (
            <button key={p.id} type="button" className={`phase ${state.status}`} aria-current={activePhase === p.id ? 'step' : undefined} onClick={() => open(PHASE_TAB[p.id])}>
              <strong>{state.status === 'DONE' ? '✓ ' : ''}{i + 1} {p.label}</strong>
              <span>{state.step ? `${state.step.label} · ${STEP_STATUS_LABEL[state.status]}` : STEP_STATUS_LABEL[state.status]}</span>
            </button>
          );
        })}
      </nav>

      {loadError && (
        <div className="notice warn" role="alert">Güncel durum alınamadı ({loadError}). Ekrandaki bilgiler eski olabilir; yeniden deneniyor.</div>
      )}
      {error && <div className="notice error" role="alert">{error}</div>}
      {suggested && suggested !== activeTab && (
        <div className="notice info row between no-print" role="status">
          <span>Akış ilerledi: <strong>{TAB_LABEL[suggested]}</strong> ekranı hazır.</span>
          <button type="button" className="btn small primary" onClick={() => open(suggested)}>{TAB_LABEL[suggested]} ekranını aç</button>
        </div>
      )}

      <div className="no-print"><PipelineProgress steps={detail.steps} /></div>

      {r.llmMode === 'BROWSER' && detail.pendingLlmCallId && (
        <BrowserLlmPanel key={detail.pendingLlmCallId} reviewId={r.id} onChanged={refresh} />
      )}

      {activePhase === 'review' && (
        <div className="tabs no-print">
          {(['threats', 'report'] as const).map((t) => (
            <button key={t} type="button" className={'tab' + (activeTab === t ? ' active' : '')} aria-current={activeTab === t ? 'page' : undefined} onClick={() => open(t)}>
              {TAB_LABEL[t]}{t === 'threats' && detail.threats > 0 ? ` (${detail.threats})` : ''}
            </button>
          ))}
        </div>
      )}

      <div className="tabpanel">
        {tab === 'documents' && <DocumentsPanel reviewId={r.id} documents={detail.documents} version={version} />}
        {tab === 'model' && <ModelEditor reviewId={r.id} version={version} onChanged={refresh} />}
        {tab === 'candidates' && <CandidatesPanel reviewId={r.id} version={version} />}
        {tab === 'threats' && <ThreatReview detail={detail} version={version} onChanged={refresh} />}
        {tab === 'report' && <ReportView review={r} version={version} onChanged={refresh} />}
        {tab === 'trace' && <TracePanel reviewId={r.id} version={version} />}
      </div>
    </>
  );
}
