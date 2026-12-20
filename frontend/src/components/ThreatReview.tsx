import { useEffect, useMemo, useState, type CSSProperties } from 'react';
import { api } from '../api/client';
import type { Decision, Mitigation, ReviewDetail, Stride, SystemModel, ThreatView } from '../api/types';
import { DECISION_LABEL, LEVEL_LABEL, SOURCE_LABEL, STRIDE_LABEL, STRIDE_SHORT, decisionClass, levelClass } from '../lib/labels';
import { confirmDiscard, useUnsaved } from '../lib/unsaved';
import ErrorNotice from './ErrorNotice';
import PaneResizer, { usePaneWidth } from './PaneResizer';

/** Uzman incelemesi: tehditleri kabul/red/yanlış pozitif olarak işaretleme, risk ve önlem düzenleme. */
export default function ThreatReview({ detail, version, onChanged, readOnly = false }: { detail: ReviewDetail; version: number; onChanged: () => void; readOnly?: boolean }) {
  const reviewId = detail.review.id;
  const editable = !readOnly && detail.steps.some((s) => s.stage === 'EXPERT_REVIEW' && s.status === 'WAITING_USER');
  const [threats, setThreats] = useState<ThreatView[]>([]);
  const [selected, setSelected] = useState<string | null>(null);
  const [filters, setFilters] = useState({ level: '', stride: '', decision: '', q: '' });
  const [model, setModel] = useState<SystemModel | null>(null);
  const [adding, setAdding] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // Detay panelinden yapılan işlemin hatası, panelde düğmelerin yanında gösterilir
  const [detailError, setDetailError] = useState<{ id: string; message: string } | null>(null);
  // Artırıldığında detay paneli sunucudaki güncel değerlerle yeniden kurulur
  const [revision, setRevision] = useState(0);
  const [detailDirty, setDetailDirty] = useState(false);
  const [listWidth, setListWidth, resetListWidth] = usePaneWidth('tm-threat-list-width');
  // Tam listede detay gizlenir ama kaldırılmaz; kaydedilmemiş düzenleme korunur
  const [fullList, setFullList] = useState(false);

  const load = () => api.threats(reviewId).then(setThreats);
  useEffect(() => {
    load();
    api.model(reviewId).then((m) => setModel(m.current?.model ?? null));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [reviewId, version]);

  const shown = useMemo(() => threats
    .filter((t) => !filters.level || t.level === filters.level)
    .filter((t) => !filters.stride || t.stride === filters.stride)
    .filter((t) => !filters.decision || t.decision === filters.decision)
    .filter((t) => !filters.q || `${t.title} ${t.targetName} ${t.code}`.toLowerCase().includes(filters.q.toLowerCase()))
    .sort((a, b) => (b.score ?? 0) - (a.score ?? 0)), [threats, filters]);

  if (threats.length === 0 && !editable) {
    return <div className="card muted">Tehditler, model onaylandıktan sonra kural motoru + RAG + LLM ile üretilir.</div>;
  }
  const sel = threats.find((t) => t.id === selected) ?? shown[0];
  const decided = threats.filter((t) => t.decision !== 'PENDING').length;
  const pct = threats.length ? Math.round((decided / threats.length) * 100) : 0;
  const pendingCount = threats.length - decided;
  const byLevel = (l: string) => threats.filter((t) => t.level === l && t.decision !== 'REJECTED' && t.decision !== 'FALSE_POSITIVE').length;

  async function update(t: ThreatView, u: Parameters<typeof api.updateThreat>[2], onError = (message: string) => setDetailError({ id: t.id, message })) {
    setError(null);
    setDetailError(null);
    try {
      const updated = await api.updateThreat(reviewId, t.id, u);
      setThreats((prev) => prev.map((x) => (x.id === t.id ? updated : x)));
      onChanged();
      return true;
    } catch (e) {
      onError((e as Error).message);
      return false;
    }
  }

  async function complete() {
    if (!confirmDiscard()) return;
    setRevision((v) => v + 1);
    setAdding(false);
    setError(null);
    try {
      await api.completeReview(reviewId);
      onChanged();
    } catch (e) {
      setError((e as Error).message);
    }
  }

  async function bulkAccept() {
    const waiting = shown.filter((t) => t.decision === 'PENDING');
    // AI'ın uygulanmaz bulduğu tehditler toplu kabule girmez; tek tek değerlendirilir
    const pending = waiting.filter((t) => t.ai.applicable);
    const skipped = waiting.length - pending.length;
    const skippedText = skipped ? `AI'ın uygulanmaz bulduğu ${skipped} tehdit hariç tutulacak; bunları tek tek değerlendirin.` : '';
    if (pending.length === 0) {
      alert(['Toplu kabul edilecek bekleyen tehdit yok.', skippedText].filter(Boolean).join('\n\n'));
      return;
    }
    // Açık düzenlemesi olan tehdit de listedeyse, düzenlemenin kabule girmeyeceği söylenir
    const losesEdit = detailDirty && pending.some((t) => t.id === sel?.id);
    const editText = losesEdit ? `${sel.code} üzerindeki kaydedilmemiş düzenleme kaybolacak.` : '';
    if (!confirm([`${pending.length} tehdit kabul edilecek.`, skippedText, editText, 'Devam edilsin mi?'].filter(Boolean).join('\n\n'))) return;
    if (losesEdit) setRevision((v) => v + 1);
    // İlk hatada durulur; sonraki başarılı istek hata mesajını silmesin
    for (const t of pending) {
      if (!(await update(t, { decision: 'ACCEPTED' }, (m) => setError(`${t.code} kabul edilemedi: ${m}`)))) break;
    }
  }

  /** Karar kaydedilince listede sıradaki karar bekleyen tehdide geçilir; yoksa seçim korunur. */
  function advance(from: string) {
    const at = shown.findIndex((t) => t.id === from);
    const next = [...shown.slice(at + 1), ...shown.slice(0, Math.max(at, 0))].find((t) => t.decision === 'PENDING' && t.id !== from);
    setDetailDirty(false);
    setSelected(next?.id ?? from);
  }

  function selectThreat(id: string) {
    if (id !== sel?.id) {
      if (!confirmDiscard()) return;
      setSelected(id);
    }
    setFullList(false);
  }

  return (
    <div className="stack">
      <div className="card summary">
        <div className="row"><span className="muted small">Risk dağılımı</span>
          <div className="row" style={{ gap: 4 }}>{['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'].map((l) => <span key={l} className={levelClass(l)}>{byLevel(l)} {LEVEL_LABEL[l].toLowerCase()}</span>)}</div>
        </div>
        <div className="row"><span className="muted small">STRIDE dağılımı</span>
          <div className="row" style={{ gap: 4 }}>{Object.keys(STRIDE_SHORT).map((s) => <span key={s} className="pill gray" title={STRIDE_LABEL[s]}>{STRIDE_SHORT[s]} {threats.filter((t) => t.stride === s).length}</span>)}</div>
        </div>
        <div className="row"><span className="muted small">Analist kararı</span>
          <strong>{decided} / {threats.length}</strong>
          <div className="meter" style={{ width: 90 }}><div style={{ width: `${pct}%` }} /></div>
        </div>
      </div>
      {editable && (
        <div className="row no-print">
          <button className="btn success" onClick={complete} disabled={pendingCount > 0} aria-describedby={pendingCount > 0 ? 'complete-blocked' : undefined}>İncelemeyi tamamla ve rapor üret</button>
          <button className="btn" onClick={bulkAccept}>Filtredeki bekleyenleri kabul et</button>
          <button className="btn" onClick={() => { if (!adding || confirmDiscard()) setAdding(!adding); }}>+ Manuel tehdit</button>
          {pendingCount > 0 && (
            <span className="small muted">
              <span id="complete-blocked">Tamamlamak için {pendingCount} tehdide daha karar verin.</span>{' '}
              <button type="button" className="btn small link" onClick={() => setFilters({ level: '', stride: '', decision: 'PENDING', q: '' })}>Bekleyenleri göster</button>
            </span>
          )}
        </div>
      )}
      <ErrorNotice message={error} />
      {adding && model && <NewThreatForm model={model} onCancel={() => setAdding(false)} onSave={async (n) => {
        try {
          await api.addThreat(reviewId, n);
          setAdding(false);
          load();
          onChanged();
        } catch (e) { setError((e as Error).message); }
      }} />}
      <div className={'threat-layout' + (fullList ? ' full' : '')} style={{ '--list-w': `${listWidth}px` } as CSSProperties}>
        <section className="threat-listing card flush" aria-label="Tehdit listesi">
          <div className="card-head">
            <div className="row between" style={{ flexBasis: '100%', gap: 8 }}>
              <strong>{shown.length === threats.length ? `${threats.length} tehdit` : `${shown.length} / ${threats.length} tehdit`}</strong>
              <button type="button" className="btn small" aria-pressed={fullList} onClick={() => setFullList(!fullList)}>{fullList ? 'Bölünmüş görünüm' : 'Tam liste'}</button>
            </div>
            <div className="row threat-filters" style={{ gap: 8, flex: 1 }}>
              <input type="search" placeholder="Ara" aria-label="Tehdit ara" value={filters.q} onChange={(e) => setFilters({ ...filters, q: e.target.value })} />
              <select aria-label="Risk filtresi" value={filters.level} onChange={(e) => setFilters({ ...filters, level: e.target.value })}>
                <option value="">Tüm riskler</option>{Object.keys(LEVEL_LABEL).map((l) => <option key={l} value={l}>{LEVEL_LABEL[l]}</option>)}
              </select>
              <select aria-label="STRIDE filtresi" value={filters.stride} onChange={(e) => setFilters({ ...filters, stride: e.target.value })}>
                <option value="">Tüm STRIDE</option>{Object.keys(STRIDE_LABEL).map((s) => <option key={s} value={s}>{STRIDE_LABEL[s]}</option>)}
              </select>
              <select aria-label="Karar filtresi" value={filters.decision} onChange={(e) => setFilters({ ...filters, decision: e.target.value })}>
                <option value="">Tüm kararlar</option>{Object.keys(DECISION_LABEL).map((d) => <option key={d} value={d}>{DECISION_LABEL[d]}</option>)}
              </select>
            </div>
          </div>
          <div className="threat-items">
            {shown.map((t) => (
              <button key={t.id} type="button" className="threat-item" aria-current={sel?.id === t.id ? 'true' : undefined} onClick={() => selectThreat(t.id)}>
                <span className="row between" style={{ gap: 8 }}>
                  <span className={levelClass(t.level)}>{LEVEL_LABEL[t.level ?? ''] ?? '–'} · {t.score ?? '–'}{t.expert.score != null ? ' (uzman)' : ''}</span>
                  <span className={decisionClass(t.decision)}>{DECISION_LABEL[t.decision]}</span>
                </span>
                <strong>{t.title}</strong>
                <span className="small muted">{t.code} · {STRIDE_LABEL[t.stride]} · {t.targetName}</span>
                {(t.aiAdditional || !t.ai.applicable || t.ai.fromRuleTemplate || t.ruleId === 'MANUAL') && (
                  <span className="row" style={{ gap: 4 }}>
                    {t.aiAdditional && <span className="pill gray">AI ek önerisi</span>}
                    {!t.ai.applicable && <span className="pill gray">AI: uygulanmaz</span>}
                    {t.ai.fromRuleTemplate && <span className="pill gray">kural şablonu</span>}
                    {t.ruleId === 'MANUAL' && <span className="pill gray">manuel</span>}
                  </span>
                )}
              </button>
            ))}
            {threats.length > 0 && shown.length === 0 && (
              <div className="muted" style={{ padding: 16 }}>
                Filtreyle eşleşen tehdit yok.{' '}
                <button type="button" className="btn small link" onClick={() => setFilters({ level: '', stride: '', decision: '', q: '' })}>Filtreleri temizle</button>
              </div>
            )}
          </div>
        </section>
        {!fullList && <PaneResizer width={listWidth} onResize={setListWidth} onReset={resetListWidth} label="Tehdit listesi genişliği" />}
        {sel && <ThreatDetail key={`${sel.id}:${revision}`} threat={sel} editable={editable} onUpdate={(u) => update(sel, u)}
          error={detailError?.id === sel.id ? detailError.message : null}
          onSaved={() => setRevision((v) => v + 1)}
          onDecided={() => advance(sel.id)}
          // Düzenleme başlayınca seçim sabitlenir; filtre değişince panel başka tehdide geçmez
          onDirtyChange={(d) => { setDetailDirty(d); if (d) setSelected(sel.id); }} />}
      </div>
    </div>
  );
}

function ThreatDetail({ threat: t, editable, error, onUpdate, onSaved, onDecided, onDirtyChange }: {
  threat: ThreatView; editable: boolean; error: string | null; onUpdate: (u: Parameters<typeof api.updateThreat>[2]) => Promise<boolean>;
  onSaved: () => void; onDecided: () => void; onDirtyChange: (dirty: boolean) => void;
}) {
  const [panel, setPanel] = useState<'controls' | 'ai' | 'sources'>('controls');
  const [title, setTitle] = useState(t.title);
  const [description, setDescription] = useState(t.description);
  const [l, setL] = useState<number | ''>(t.expert.likelihood ?? '');
  const [i, setI] = useState<number | ''>(t.expert.impact ?? '');
  const [rationale, setRationale] = useState(t.expert.rationale ?? '');
  const [note, setNote] = useState(t.expert.note ?? '');
  const [mitigations, setMitigations] = useState<Mitigation[]>(t.mitigations);
  const textChanged = title !== t.title || description !== t.description;
  const riskChanged = (l !== '' && l !== t.expert.likelihood) || (i !== '' && i !== t.expert.impact);
  const mitChanged = JSON.stringify(mitigations) !== JSON.stringify(t.mitigations);
  const overridden = t.expert.likelihood != null || t.expert.impact != null;
  const rationaleChanged = (riskChanged || overridden) && rationale !== (t.expert.rationale ?? '');
  const noteChanged = note !== (t.expert.note ?? '');
  const edited = textChanged || riskChanged || mitChanged || rationaleChanged;
  const dirty = editable && (edited || noteChanged);
  useUnsaved(dirty);
  useEffect(() => {
    onDirtyChange(dirty);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [dirty]);

  /** decision verilmezse yalnızca düzenlemeler kaydedilir, karar değişmez. */
  async function save(decision?: Decision) {
    const ok = await onUpdate({
      decision,
      title: textChanged ? title : undefined,
      description: textChanged ? description : undefined,
      likelihood: riskChanged && l !== '' ? l : undefined,
      impact: riskChanged && i !== '' ? i : undefined,
      rationale: riskChanged || rationaleChanged ? rationale : undefined,
      mitigations: mitChanged ? mitigations : undefined,
      note: noteChanged ? note : note || undefined,
    });
    if (ok) {
      onSaved();
      if (decision && decision !== 'PENDING') onDecided();
    }
  }

  /** Yalnızca risk alanlarını sıfırlar; paneldeki diğer düzenlemeler korunur. */
  async function resetRisk() {
    if (await onUpdate({ resetRisk: true })) {
      setL('');
      setI('');
    }
  }

  const sys = t.system;
  const noteCount = t.sources.length + t.issues.length;
  return (
    <article className="card stack threat-detail" aria-label="Tehdit detayı">
      <div className="row" style={{ gap: 8 }}>
        <span className="mono muted">{t.code}</span>
        <span className="pill gray">{STRIDE_LABEL[t.stride]}</span>
        <span className={levelClass(t.level)}>{LEVEL_LABEL[t.level ?? ''] ?? '–'}</span>
        <span className={decisionClass(t.decision)}>{DECISION_LABEL[t.decision]}</span>
        {dirty && <span className="pill orange">Kaydedilmemiş değişiklik</span>}
      </div>
      {editable ? <input value={title} onChange={(e) => setTitle(e.target.value)} style={{ fontWeight: 600, fontSize: 18 }} aria-label="Başlık" /> : <h2>{t.title}</h2>}
      <div className="small muted">Hedef: {t.targetName} ({t.targetId}) {t.ruleId && `· Kural ${t.ruleId}`}</div>
      {editable ? <textarea className="threat-desc" rows={3} value={description} onChange={(e) => setDescription(e.target.value)} aria-label="Açıklama" /> : <p className="threat-desc">{t.description}</p>}

      {!t.ai.applicable && <div className="notice warn small">AI bu tehdidi uygulanmaz buldu: {t.ai.notApplicableReason}</div>}
      <div className="stack" style={{ gap: 8 }}>
        {t.riskSummary && <span>{t.riskSummary}</span>}
        <div className="values">
          <div className="value">
            <span className="small muted">Sistem (metodoloji)</span>
            <b>{sys ? `${sys.likelihood} × ${sys.impact} = ${sys.score}` : '–'}</b>
            <span>{sys && <span className={levelClass(sys.level)}>{LEVEL_LABEL[sys.level]}</span>}</span>
          </div>
          <div className="value ai">
            <span className="small muted">AI önerisi</span>
            <b>{t.ai.suggestedLikelihood ?? '–'} × {t.ai.suggestedImpact ?? '–'}</b>
            <span className="small muted">hesaba girmez</span>
          </div>
          <div className="value">
            <span className="small muted">Uzman</span>
            <b>{t.expert.score != null ? `${t.expert.likelihood ?? sys?.likelihood ?? '–'} × ${t.expert.impact ?? sys?.impact ?? '–'} = ${t.expert.score}` : '–'}</b>
            <span className="small muted">{overridden ? 'sistem değerinin yerine geçer' : 'girilmedi'}</span>
          </div>
        </div>
        {sys && (
          <details>
            <summary className="small">Risk hesabının izi ({sys.trace.length} ayarlama · başlangıç {sys.baselineLikelihood}×{sys.baselineImpact}, {sys.baselineSource === 'THREAT_RULE' ? 'kural varsayılanı' : 'STRIDE varsayılanı'})</summary>
            {sys.trace.map((s, idx) => (
              <div key={idx} className="small" style={{ marginTop: 4 }}>
                <span className="mono">{s.ruleId}</span> {s.field === 'likelihood' ? 'olasılık' : 'etki'} {s.before} → {s.after} ({s.op} {s.value}): {s.description}
              </div>
            ))}
            <div className="small muted" style={{ marginTop: 4 }}>{sys.methodologyVersion} · {sys.riskRulesVersion}</div>
          </details>
        )}
      </div>

      <figure className="quote">
        <figcaption className="row between">
          <strong className="small">Hedefin dokümandaki dayanağı</strong>
          <span className={t.evidence.documented ? 'pill green' : 'pill orange'}>{t.evidence.documented ? 'Dokümanda' : 'Varsayım'}</span>
        </figcaption>
        {t.evidence.quote
          ? <>
              <blockquote>“{t.evidence.quote}”</blockquote>
              <span className="small muted">{[t.evidence.document, t.evidence.section].filter(Boolean).join(' · ')}</span>
              {!t.evidence.documented && <span className="small muted">Alıntı dokümanda bulunamadı; doğrulayın.</span>}
            </>
          : <span className="small muted">Bu hedef için doküman alıntısı yok.</span>}
        <span className="small muted">Alıntı, hedef öğenin dokümanda geçtiğini gösterir; tehdidin kendisini kanıtlamaz.</span>
      </figure>

      {editable && (
        <div className="stack" style={{ gap: 6 }}>
          <strong className="small">Uzman risk değerlendirmesi (isteğe bağlı)</strong>
          <div className="row">
            <label className="field">Olasılık<select value={l} onChange={(e) => setL(e.target.value ? Number(e.target.value) : '')}><option value="">Sistem</option>{[1, 2, 3, 4, 5].map((v) => <option key={v} value={v}>{v}</option>)}</select></label>
            <label className="field">Etki<select value={i} onChange={(e) => setI(e.target.value ? Number(e.target.value) : '')}><option value="">Sistem</option>{[1, 2, 3, 4, 5].map((v) => <option key={v} value={v}>{v}</option>)}</select></label>
          </div>
          {(riskChanged || overridden) && <textarea rows={2} placeholder="Değişiklik gerekçesi (zorunlu)" aria-label="Değişiklik gerekçesi" value={rationale} onChange={(e) => setRationale(e.target.value)} />}
          {overridden && <button className="btn small link" onClick={resetRisk}>Sistem değerine dön</button>}
        </div>
      )}

      <div className="tabs">
        {([['controls', `Kontroller (${mitigations.length})`], ['ai', 'AI analizi'], ['sources', `Kaynaklar ve notlar (${noteCount})`]] as const).map(([id, label]) => (
          <button key={id} type="button" className={'tab' + (panel === id ? ' active' : '')} aria-pressed={panel === id} onClick={() => setPanel(id)}>{label}</button>
        ))}
      </div>

      {panel === 'controls' && (
        <div className="stack" style={{ gap: 6 }}>
        <strong className="small">Önerilen kontroller</strong>
        {mitigations.length === 0 && <span className="small muted">Önlem önerisi yok.</span>}
        {mitigations.map((m, idx) => (
          <div key={idx} className="stack" style={{ gap: 4, borderTop: '1px solid var(--line-2)', paddingTop: 6 }}>
            {editable ? (
              <>
                <input aria-label={`${idx + 1}. kontrol başlığı`} value={m.title} onChange={(e) => setMitigations(mitigations.map((x, j) => (j === idx ? { ...x, title: e.target.value, origin: 'EXPERT' } : x)))} />
                <textarea aria-label={`${idx + 1}. kontrol açıklaması`} rows={2} value={m.description} onChange={(e) => setMitigations(mitigations.map((x, j) => (j === idx ? { ...x, description: e.target.value, origin: 'EXPERT' } : x)))} />
              </>
            ) : (
              <span className="small"><strong>{m.title}</strong> – {m.description}</span>
            )}
            <div className="row small" style={{ gap: 4 }}>
              {m.sourceIds.map((s) => <span key={s} className="pill blue">{s}</span>)}
              <span className="muted">{m.origin === 'AI' ? 'AI önerisi' : m.origin === 'EXPERT' ? 'uzman' : m.origin}</span>
              {editable && <button className="btn small link" aria-label={`${idx + 1}. kontrolü kaldır`} onClick={() => setMitigations(mitigations.filter((_, j) => j !== idx))}>Kaldır</button>}
            </div>
          </div>
        ))}
        {editable && <button className="btn small" onClick={() => setMitigations([...mitigations, { title: '', description: '', sourceIds: [], origin: 'EXPERT' }])}>+ Kontrol ekle</button>}
        </div>
      )}

      {panel === 'ai' && (
        <div className="stack">
        {t.ai.attackScenario && <div><strong>Saldırı senaryosu (AI):</strong> {t.ai.attackScenario}</div>}
        {t.ai.assumptions?.length > 0 && (
        <div className="small">
          <strong>AI varsayımları (doğrulayın):</strong>
          <ul style={{ margin: '4px 0 0', paddingLeft: 18 }}>{t.ai.assumptions.map((a, idx) => <li key={idx}>{a}</li>)}</ul>
        </div>
      )}

          {t.ai.riskRationale && <div><strong>AI risk gerekçesi:</strong> {t.ai.riskRationale}</div>}
          {!t.ai.attackScenario && !t.ai.riskRationale && !t.ai.assumptions?.length && <span className="muted">AI açıklaması yok.</span>}
        </div>
      )}

      {panel === 'sources' && (
        <div className="stack">
        {t.sources.length > 0 && (
        <details open>
          <summary className="small">Kaynaklar ({t.sources.length})</summary>
          {t.sources.map((s) => (
            <div key={s.id} className="small" style={{ marginTop: 4 }}>
              <span className="mono">{s.id}</span> · {SOURCE_LABEL[s.source] ?? s.source} · {s.title}{' '}
              {s.reference?.startsWith('http') && <a href={s.reference} target="_blank" rel="noreferrer">bağlantı</a>}
            </div>
          ))}
        </details>
      )}
          {t.issues.length > 0 && (
        <details open>
          <summary className="small">Doğrulama notları ({t.issues.length})</summary>
          {t.issues.map((iss, idx) => <div key={idx} className="small" style={{ marginTop: 4 }}><span className="mono">{iss.code}</span> – {iss.message}</div>)}
        </details>
      )}

          {noteCount === 0 && <span className="muted">Kaynak veya doğrulama notu yok.</span>}
        </div>
      )}

      {editable && (
        <>
          <textarea rows={2} placeholder="Analist notu" aria-label="Analist notu" value={note} onChange={(e) => setNote(e.target.value)} />
          <div className="row threat-actions">
            {error && <div style={{ flexBasis: '100%' }}><ErrorNotice message={error} /></div>}
            <button className="btn success" onClick={() => save('ACCEPTED')}>{edited ? 'Düzenleyerek kabul et' : 'Kabul et'}</button>
            <button className="btn" onClick={() => save('REJECTED')}>Reddet</button>
            <button className="btn" onClick={() => save('FALSE_POSITIVE')}>Yanlış pozitif</button>
            <button className="btn" disabled={!dirty} onClick={() => save()}>Kaydet</button>
            {t.decision !== 'PENDING' && <button className="btn small link" onClick={() => save('PENDING')}>Kararı geri al</button>}
          </div>
        </>
      )}
      {t.expert.decidedBy && <div className="small muted">{t.decision === 'PENDING' ? 'Son düzenleme' : 'Son karar'}: {t.expert.decidedBy} · {t.expert.decidedAt && new Date(t.expert.decidedAt).toLocaleString('tr-TR')}</div>}
    </article>
  );
}

function NewThreatForm({ model, onSave, onCancel }: { model: SystemModel; onSave: (t: Parameters<typeof api.addThreat>[1]) => void; onCancel: () => void }) {
  const targets = [
    ...model.components.map((c) => ({ id: c.id, name: c.name })),
    ...model.dataFlows.map((f) => ({ id: f.id, name: `${model.components.find((c) => c.id === f.source)?.name} → ${model.components.find((c) => c.id === f.target)?.name}` })),
  ];
  const [stride, setStride] = useState<Stride>('SPOOFING');
  const [targetId, setTargetId] = useState(targets[0]?.id ?? '');
  const [title, setTitle] = useState('');
  const [description, setDescription] = useState('');
  const [mitigation, setMitigation] = useState('');
  useUnsaved(!!(title || description || mitigation));
  return (
    <section className="card stack">
      <h2 style={{ margin: 0 }}>Manuel tehdit</h2>
      <div className="row">
        <label className="field">STRIDE<select value={stride} onChange={(e) => setStride(e.target.value as Stride)}>{Object.keys(STRIDE_LABEL).map((s) => <option key={s} value={s}>{STRIDE_LABEL[s]}</option>)}</select></label>
        <label className="field">Hedef<select value={targetId} onChange={(e) => setTargetId(e.target.value)}>{targets.map((t) => <option key={t.id} value={t.id}>{t.id} · {t.name}</option>)}</select></label>
      </div>
      <label className="field">Başlık<input value={title} onChange={(e) => setTitle(e.target.value)} /></label>
      <label className="field">Açıklama<textarea rows={2} value={description} onChange={(e) => setDescription(e.target.value)} /></label>
      <label className="field">Önlem<input value={mitigation} onChange={(e) => setMitigation(e.target.value)} /></label>
      <div className="row">
        <button className="btn primary" onClick={() => onSave({ stride, targetId, title, description, mitigations: mitigation ? [{ title: mitigation, description: '', sourceIds: [], origin: 'EXPERT' }] : [] })}>Ekle</button>
        <button className="btn" onClick={onCancel}>Vazgeç</button>
      </div>
      <span className="small muted">Risk skoru metodolojiye göre sistem tarafından hesaplanır; isterseniz eklendikten sonra uzman değeri girebilirsiniz.</span>
    </section>
  );
}
