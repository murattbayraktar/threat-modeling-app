import { useCallback, useEffect, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { api } from '../api/client';
import type { ReviewDetail as Detail } from '../api/types';
import StepRail from '../components/StepRail';
import BrowserLlmPanel from '../components/BrowserLlmPanel';
import ModelEditor from '../components/ModelEditor';
import ThreatReview from '../components/ThreatReview';
import ReportView from '../components/ReportView';
import TracePanel from '../components/TracePanel';
import DocumentsPanel from '../components/DocumentsPanel';
import CandidatesPanel from '../components/CandidatesPanel';
import { DATA_CLASSIFICATION_LABEL, STATUS_LABEL, STEP_STATUS_LABEL } from '../lib/labels';
import { confirmDiscard } from '../lib/unsaved';
import { STEPS, boxStates, elapsed, liveStepNo } from '../lib/phases';

const ACTOR_LABEL: Record<string, string> = { SYSTEM: 'Sistem', LLM: 'LLM', ANALYST: 'Analist' };

export default function ReviewDetail() {
  const { id } = useParams<{ id: string }>();
  const [detail, setDetail] = useState<Detail | null>(null);
  // Seçili adım URL'de (?adim=3) tutulur; varsa kullanıcı bir adımı sabitlemiştir, yoksa ekran canlı akışı izler
  const [params, setParams] = useSearchParams();
  const [showTrace, setShowTrace] = useState(false);
  const [now, setNow] = useState(() => Date.now());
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
        return d;
      });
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

  // Süre göstergesi akış sürerken saniyede bir yenilenir
  const ticking = !!detail && (detail.running || detail.review.status === 'IN_PROGRESS') && !detail.stopped;
  useEffect(() => {
    if (!ticking) return;
    const t = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(t);
  }, [ticking]);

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
  const states = boxStates(detail.steps);
  const pinnedNo = Number(params.get('adim')) || null;
  const pinned = pinnedNo !== null && pinnedNo >= 1 && pinnedNo <= STEPS.length && states[pinnedNo - 1].status !== 'PENDING';
  const selectedNo = pinned ? pinnedNo! : liveStepNo(states);
  const sel = states[selectedNo - 1];
  const live = detail.running && !detail.stopped;

  function select(no: number) {
    if (no === selectedNo && !showTrace) return;
    if (!confirmDiscard()) return;
    setShowTrace(false);
    setParams({ adim: String(no) }, { replace: true });
  }
  function followLive() {
    if (!confirmDiscard()) return;
    setShowTrace(false);
    setParams({}, { replace: true });
  }
  function act(fn: () => Promise<unknown>) {
    setError(null);
    fn().then(refresh).catch((e) => setError((e as Error).message));
  }
  function restart() {
    if (!window.confirm('Akış baştan çalıştırılacak: model, tehdit ve inceleme kararları silinir (dokümanlar korunur). Devam edilsin mi?')) return;
    if (!confirmDiscard()) return;
    setParams({}, { replace: true });
    act(() => api.restart(r.id));
  }

  const statusText = detail.stopped ? 'Durduruldu' : STATUS_LABEL[r.status];
  const current = detail.steps.find((s) => s.status !== 'DONE');
  const tab = STEPS[selectedNo - 1].tab;

  return (
    <>
      <header className="review-head">
        <div className="stack" style={{ gap: 4, minWidth: 0 }}>
          <div className="row small"><Link to="/">‹ İncelemeler</Link><span className="mono">{r.code}</span></div>
          <div className="row">
            <h1>{r.title}</h1>
            <span className={'pill ' + (detail.stopped ? 'gray' : 'blue')}>{statusText}</span>
            <span className="pill gray">LLM: {r.llmMode === 'BROWSER' ? 'Tarayıcı' : 'Sunucu'}</span>
          </div>
          <span className="muted small">{[r.businessUnit, r.dataClassification && (DATA_CLASSIFICATION_LABEL[r.dataClassification] ?? r.dataClassification), r.analyst && `Analist: ${r.analyst}`].filter(Boolean).join(' · ')}</span>
        </div>
        <div className="row no-print head-actions">
          <span className="head-stat" title="Toplam süre">⏱ <strong>{elapsed(detail.steps, now)}</strong></span>
          <span className="head-stat" title="LLM çağrı sayısı"><strong>{detail.llmCallCount ?? 0}</strong> çağrı</span>
          {failed && <button className="btn primary" onClick={() => act(() => api.retry(r.id))}>Başarısız adımı yeniden dene</button>}
          {r.llmMode === 'BROWSER' && <button className="btn" onClick={() => act(() => api.setLlmMode(r.id, 'SERVER'))}>Sunucu LLM'ine geç</button>}
          {live && <button className="btn" onClick={() => act(() => api.stop(r.id))}>■ Durdur</button>}
          {detail.stopped && <button className="btn primary" onClick={() => act(() => api.resume(r.id))}>▶ Devam et</button>}
          <button className="btn" onClick={restart}>↻ Baştan çalıştır</button>
          <button className="btn" aria-pressed={showTrace} onClick={() => (showTrace ? followLive() : setShowTrace(true))}>Kanıt ve iz</button>
        </div>
      </header>

      <div className="no-print"><StepRail steps={detail.steps} selected={showTrace ? 0 : selectedNo} onSelect={select} /></div>

      {loadError && (
        <div className="notice warn" role="alert">Güncel durum alınamadı ({loadError}). Ekrandaki bilgiler eski olabilir; yeniden deneniyor.</div>
      )}
      {error && <div className="notice error" role="alert">{error}</div>}
      {detail.stopped && <div className="notice warn" role="status">Akış durduruldu. Sürdürmek için "Devam et", sıfırdan başlamak için "Baştan çalıştır" kullanın.</div>}

      {r.llmMode === 'BROWSER' && detail.pendingLlmCallId && (
        <BrowserLlmPanel key={detail.pendingLlmCallId} reviewId={r.id} onChanged={refresh} />
      )}

      {!showTrace && (
        <section className="step-head card no-print" aria-label="Seçili adım">
          <div className="row between">
            <div className="stack" style={{ gap: 2 }}>
              <strong>{selectedNo}. {sel.def.label} <span className={`pill ${sel.status === 'DONE' ? 'green' : sel.status === 'FAILED' ? 'red' : 'gray'}`}>{STEP_STATUS_LABEL[sel.status]}</span></strong>
              <span className="muted small">{sel.def.hint}</span>
            </div>
            {pinned && <button type="button" className="btn small link" onClick={followLive}>Canlı akışa dön</button>}
          </div>
          <ul className="substeps small">
            {detail.steps.filter((s) => (sel.def.stages as readonly string[]).includes(s.stage)).map((s) => (
              <li key={s.stage} className={s.status}>
                <span>{s.label}</span>
                <span className="muted">{ACTOR_LABEL[s.actor]} · {STEP_STATUS_LABEL[s.status]}{s.message ? ` – ${s.message}` : ''}</span>
              </li>
            ))}
          </ul>
        </section>
      )}
      {!showTrace && pinned && current && !(sel.def.stages as readonly string[]).includes(current.stage) && (
        <div className="notice info no-print" role="status">
          Akış şu an <strong>{current.label}</strong> adımında ({STEP_STATUS_LABEL[current.status]}). Seçili adım: {sel.def.label}.
        </div>
      )}

      <div className="tabpanel">
        {showTrace && <TracePanel reviewId={r.id} version={version} />}
        {!showTrace && tab === 'documents' && <DocumentsPanel reviewId={r.id} documents={detail.documents} version={version} />}
        {!showTrace && tab === 'model' && <ModelEditor reviewId={r.id} version={version} onChanged={refresh} />}
        {!showTrace && tab === 'candidates' && <CandidatesPanel reviewId={r.id} version={version} />}
        {!showTrace && tab === 'threats' && <ThreatReview key={selectedNo === 8 ? 'review' : 'view'} detail={detail} version={version} onChanged={refresh} readOnly={selectedNo !== 8} />}
        {!showTrace && tab === 'report' && <ReportView review={r} version={version} onChanged={refresh} />}
      </div>
    </>
  );
}
