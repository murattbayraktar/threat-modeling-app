import { useCallback, useEffect, useState, type KeyboardEvent } from 'react';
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
import { DATA_CLASSIFICATION_LABEL, STATUS_LABEL } from '../lib/labels';
import { confirmDiscard, hasUnsaved } from '../lib/unsaved';

type Tab = 'documents' | 'model' | 'candidates' | 'threats' | 'report' | 'trace';

const TABS: { id: Tab; label: string }[] = [
  { id: 'documents', label: 'Dokümanlar' },
  { id: 'model', label: 'Mimari model' },
  { id: 'candidates', label: 'Adaylar ve kaynaklar' },
  { id: 'threats', label: 'Tehditler' },
  { id: 'report', label: 'Rapor' },
  { id: 'trace', label: 'İzlenebilirlik' },
];

/** Ok tuşları yalnızca odağı taşır; sekme Enter/Boşluk ile açılır (paneller veri yüklediği için). */
function moveTabFocus(e: KeyboardEvent<HTMLDivElement>) {
  const tabs = Array.from(e.currentTarget.querySelectorAll<HTMLButtonElement>('[role=tab]'));
  const at = tabs.indexOf(document.activeElement as HTMLButtonElement);
  if (at < 0) return;
  const to = { ArrowRight: at + 1, ArrowLeft: at - 1, Home: 0, End: tabs.length - 1 }[e.key];
  if (to === undefined) return;
  e.preventDefault();
  tabs[(to + tabs.length) % tabs.length].focus();
}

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

  const load = useCallback(async () => {
    try {
      const d = await api.review(id!);
      setDetail((prev) => {
        if (!prev || prev.review.status !== d.review.status || prev.modelVersion !== d.modelVersion || prev.threats !== d.threats) {
          setVersion((v) => v + 1);
        }
        // Akış yeni bir analist adımına geçtiyse ilgili sekmeyi aç
        // Kaydedilmemiş düzenleme varken sekme kendiliğinden değiştirilmez
        if (prev && prev.review.status !== d.review.status && !hasUnsaved()) setTab(defaultTab(d));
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

  return (
    <>
      {loadError && (
        <div className="notice warn" role="alert">Güncel durum alınamadı ({loadError}). Ekrandaki bilgiler eski olabilir; yeniden deneniyor.</div>
      )}
      {error && <div className="notice error" role="alert">{error}</div>}
      <div className="row between">
        <div className="stack" style={{ gap: 4 }}>
          <div className="muted small"><Link to="/">İncelemeler</Link> / {r.code}</div>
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
        </div>
      </div>

      <PipelineProgress steps={detail.steps} />

      {r.llmMode === 'BROWSER' && detail.pendingLlmCallId && (
        <BrowserLlmPanel key={detail.pendingLlmCallId} reviewId={r.id} onChanged={refresh} />
      )}

      <div className="tabs no-print" role="tablist" aria-label="İnceleme bölümleri" onKeyDown={moveTabFocus}>
        {TABS.map((t) => (
          <button key={t.id} id={`tab-${t.id}`} role="tab" aria-selected={tab === t.id} aria-controls="review-tabpanel" tabIndex={tab === t.id ? 0 : -1} className={'tab' + (tab === t.id ? ' active' : '')} onClick={() => { if (t.id !== tab && confirmDiscard()) setTab(t.id); }}>
            {t.label}
            {t.id === 'threats' && detail.threats > 0 ? ` (${detail.threats})` : ''}
          </button>
        ))}
      </div>

      <div className="tabpanel" role="tabpanel" id="review-tabpanel" aria-labelledby={tab ? `tab-${tab}` : undefined} tabIndex={0}>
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
