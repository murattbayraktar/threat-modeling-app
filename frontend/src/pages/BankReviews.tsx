import KnowledgeTabs from '../components/KnowledgeTabs';
import { useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../api/client';
import type { BankJob, BankJobStatus, BankRecord } from '../api/types';

const STATUS_LABEL: Record<BankJobStatus, string> = {
  PROCESSING: 'İşleniyor', WAITING_USER: 'Onay bekliyor', PUBLISHED: 'Yayında', REJECTED: 'Reddedildi', REVOKED: 'Geri alındı', FAILED: 'Başarısız',
};
const STATUS_PILL: Record<BankJobStatus, string> = {
  PROCESSING: 'pill purple', WAITING_USER: 'pill orange', PUBLISHED: 'pill green', REJECTED: 'pill gray', REVOKED: 'pill gray', FAILED: 'pill red',
};
const STRIDE = ['SPOOFING', 'TAMPERING', 'REPUDIATION', 'INFORMATION_DISCLOSURE', 'DENIAL_OF_SERVICE', 'ELEVATION_OF_PRIVILEGE'];
const RISKS = ['UNKNOWN', 'LOW', 'MEDIUM', 'HIGH', 'CRITICAL'];
const ACCEPT = '.docx,.pdf,.md,.markdown,.txt,.drawio,.xml';

/** Banka geçmiş review'larının bilgi tabanına alınması: 1 Yükle → 2 İşleniyor → 3 Önizleme/onay → 4 Yayında. */
export default function BankReviews() {
  const [jobs, setJobs] = useState<BankJob[]>([]);
  const [activeId, setActiveId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const active = jobs.find((j) => j.id === activeId) ?? null;

  const refresh = useCallback(() => api.bankJobs().then((js) => { setJobs(js); setError(null); }).catch((e) => setError((e as Error).message)), []);
  useEffect(() => { refresh(); }, [refresh]);

  // İşlem sürerken ilerlemeyi tazele.
  const processing = jobs.some((j) => j.status === 'PROCESSING');
  useEffect(() => {
    if (!processing) return;
    const t = setInterval(refresh, 2000);
    return () => clearInterval(t);
  }, [processing, refresh]);

  function upsert(j: BankJob) {
    setJobs((prev) => [j, ...prev.filter((x) => x.id !== j.id)]);
  }

  return (
    <>
      <div className="stack" style={{ gap: 4 }}>
        <h1>Banka geçmiş review'ları</h1>
        <span className="muted">Geçmiş inceleme dokümanlarından tehdit ve karar kayıtları çıkarılır; onayınızdan sonra bilgi tabanına (bankaya özel) eklenir ve yeni incelemelerde emsal olarak kullanılır.</span>
      </div>
      <KnowledgeTabs />
      <Steps job={active} />
      {error && <div className="notice error">{error}</div>}
      {!active && <UploadCard onCreated={(j) => { upsert(j); setActiveId(j.id); }} onError={setError} />}
      {active && <JobView key={active.id + active.status} job={active} onChange={upsert} onClose={() => setActiveId(null)} onError={setError} />}
      <section className="card stack">
        <strong>Yüklemeler</strong>
        {jobs.length === 0 ? <span className="small muted">Henüz yükleme yok.</span> : (
          <table className="tbl">
            <thead><tr><th>Proje / dosya</th><th>Durum</th><th>Kayıt</th><th>Yükleyen</th><th>Tarih</th><th /></tr></thead>
            <tbody>
              {jobs.map((j) => (
                <tr key={j.id}>
                  <td>{j.project ?? '-'}<div className="small muted">{j.files.join(', ')}</div></td>
                  <td><span className={STATUS_PILL[j.status]}>{STATUS_LABEL[j.status]}</span></td>
                  <td>{j.status === 'PUBLISHED' ? j.published : j.records.length}</td>
                  <td>{j.createdBy}</td>
                  <td className="small">{new Date(j.createdAt).toLocaleString('tr-TR')}</td>
                  <td><button className="btn small" onClick={() => setActiveId(j.id)}>Aç</button></td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>
    </>
  );
}

function Steps({ job }: { job: BankJob | null }) {
  const step = !job ? 1 : job.status === 'PROCESSING' ? 2 : job.status === 'WAITING_USER' || job.status === 'FAILED' ? 3 : 4;
  const names = ['Yükle', 'İşleniyor', 'Önizleme ve onay', 'Yayında'];
  return (
    <div className="row" style={{ gap: 8 }}>
      {names.map((n, i) => (
        <span key={n} className={i + 1 === step ? 'pill blue' : i + 1 < step ? 'pill green' : 'pill gray'}>{i + 1}. {n}</span>
      ))}
    </div>
  );
}

function UploadCard({ onCreated, onError }: { onCreated: (j: BankJob) => void; onError: (m: string | null) => void }) {
  const [files, setFiles] = useState<File[]>([]);
  const [project, setProject] = useState('');
  const [date, setDate] = useState('');
  const [busy, setBusy] = useState(false);
  const input = useRef<HTMLInputElement>(null);

  async function submit() {
    setBusy(true);
    onError(null);
    try {
      const form = new FormData();
      files.forEach((f) => form.append('files', f));
      if (project.trim()) form.append('project', project.trim());
      if (date) form.append('reviewDate', date);
      onCreated(await api.bankUpload(form));
      setFiles([]);
    } catch (e) {
      onError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  return (
    <section className="card stack">
      <strong>1. Geçmiş review dokümanlarını yükleyin</strong>
      <div className="notice info">Bu içerik bankaya özeldir ve yalnızca yetkili kullanıcılar tarafından yüklenebilir. Kişisel veri ve hesap/kart numaraları kayıtlara yazılmaz; ham dosya onay veya ret sonrası silinir.</div>
      <div className="row">
        <input style={{ width: 260 }} placeholder="Proje / sistem adı (opsiyonel)" value={project} onChange={(e) => setProject(e.target.value)} aria-label="Proje adı" />
        <input type="date" value={date} onChange={(e) => setDate(e.target.value)} aria-label="Review tarihi" />
      </div>
      <div
        className="card"
        style={{ borderStyle: 'dashed', textAlign: 'center', cursor: 'pointer' }}
        onClick={() => input.current?.click()}
        onDragOver={(e) => e.preventDefault()}
        onDrop={(e) => { e.preventDefault(); setFiles([...files, ...Array.from(e.dataTransfer.files)]); }}
      >
        <input ref={input} type="file" multiple accept={ACCEPT} hidden onChange={(e) => setFiles([...files, ...Array.from(e.target.files ?? [])])} />
        <span className="muted">Dosyaları sürükleyin veya seçmek için tıklayın (docx, pdf, md, txt; en fazla 10 dosya)</span>
      </div>
      {files.length > 0 && (
        <div className="stack" style={{ gap: 4 }}>
          {files.map((f, i) => (
            <div key={i} className="row between small">
              <span>{f.name} <span className="muted">({Math.round(f.size / 1024)} KB)</span></span>
              <button className="btn small" onClick={() => setFiles(files.filter((_, k) => k !== i))}>Kaldır</button>
            </div>
          ))}
        </div>
      )}
      <div><button className="btn primary" disabled={busy || files.length === 0} onClick={submit}>{busy ? 'Yükleniyor…' : 'Yükle ve işle'}</button></div>
    </section>
  );
}

function JobView({ job, onChange, onClose, onError }: { job: BankJob; onChange: (j: BankJob) => void; onClose: () => void; onError: (m: string | null) => void }) {
  // JobView durum değişince yeniden oluşturulur (key); düzenleme durumu o andaki sunucu kayıtlarıyla başlar.
  const [recs, setRecs] = useState<BankRecord[]>(job.records);
  const [busy, setBusy] = useState(false);

  async function act(fn: () => Promise<BankJob>) {
    setBusy(true);
    onError(null);
    try {
      onChange(await fn());
    } catch (e) {
      onError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  const patch = (id: string, p: Partial<BankRecord>) => setRecs(recs.map((r) => (r.id === id ? { ...r, ...p } : r)));
  const selected = recs.filter((r) => r.selected).length;

  return (
    <section className="card stack">
      <div className="row between">
        <div className="row">
          <strong>{job.project ?? job.files.join(', ')}</strong>
          <span className={STATUS_PILL[job.status]}>{STATUS_LABEL[job.status]}</span>
        </div>
        <button className="btn small" onClick={onClose}>Yeni yükleme</button>
      </div>
      {job.warnings.map((w, i) => <div key={i} className="notice warn">{w}</div>)}
      {job.error && <div className="notice error">{job.error}</div>}

      {job.status === 'PROCESSING' && (
        <div className="stack" style={{ gap: 6 }}>
          <span className="small muted">Doküman ayrıştırılıyor ve kayıtlar çıkarılıyor… ({job.done}/{job.total || '?'}) Sayfayı kapatabilirsiniz; işlem arka planda sürer.</span>
          <progress value={job.done} max={Math.max(job.total, 1)} style={{ width: '100%' }} />
        </div>
      )}

      {job.status === 'WAITING_USER' && (
        <>
          <div className="row between">
            <span className="small muted">{selected}/{recs.length} kayıt seçili. Başlık ve açıklama zorunludur. Onaylanmayan hiçbir kayıt bilgi tabanına girmez.</span>
            <div className="row">
              <button className="btn small" onClick={() => setRecs(recs.map((r) => ({ ...r, selected: true })))}>Tümünü seç</button>
              <button className="btn small" onClick={() => setRecs(recs.map((r) => ({ ...r, selected: false })))}>Temizle</button>
            </div>
          </div>
          {recs.length === 0 && <div className="notice info">Dokümanlardan kayıt çıkarılamadı. Reddedip farklı bir doküman yükleyebilirsiniz.</div>}
          {recs.map((r) => (
            <div key={r.id} className="card stack" style={{ gap: 6, opacity: r.selected ? 1 : 0.6 }}>
              <div className="row">
                <input type="checkbox" checked={r.selected} onChange={(e) => patch(r.id, { selected: e.target.checked })} aria-label={`${r.id} seç`} />
                <input style={{ flex: 1 }} value={r.title} onChange={(e) => patch(r.id, { title: e.target.value })} aria-label="Başlık" />
                <input style={{ width: 170 }} placeholder="Bileşen" value={r.component} onChange={(e) => patch(r.id, { component: e.target.value })} aria-label="Bileşen" />
                <select value={r.risk} onChange={(e) => patch(r.id, { risk: e.target.value })} aria-label="Risk">{RISKS.map((x) => <option key={x}>{x}</option>)}</select>
              </div>
              <textarea rows={2} value={r.description} onChange={(e) => patch(r.id, { description: e.target.value })} aria-label="Açıklama" />
              <div className="row">
                <input style={{ flex: 1 }} placeholder="Alınan karar" value={r.decision} onChange={(e) => patch(r.id, { decision: e.target.value })} aria-label="Karar" />
                <input style={{ flex: 1 }} placeholder="Önlem" value={r.mitigation} onChange={(e) => patch(r.id, { mitigation: e.target.value })} aria-label="Önlem" />
              </div>
              <div className="row small" style={{ gap: 8 }}>
                {STRIDE.map((s) => (
                  <label key={s} className="row" style={{ gap: 4 }}>
                    <input type="checkbox" checked={r.stride.includes(s)} onChange={(e) => patch(r.id, { stride: e.target.checked ? [...r.stride, s] : r.stride.filter((x) => x !== s) })} />
                    {s}
                  </label>
                ))}
              </div>
            </div>
          ))}
          <div className="row">
            <button className="btn primary" disabled={busy || selected === 0} onClick={() => act(() => api.bankApprove(job.id, recs))}>Onayla ve yayınla ({selected})</button>
            <button className="btn" disabled={busy} onClick={() => act(() => api.bankReject(job.id))}>Reddet</button>
          </div>
        </>
      )}

      {job.status === 'FAILED' && <div><button className="btn" disabled={busy} onClick={() => act(() => api.bankReject(job.id))}>Kaydı kapat (ham dosyayı sil)</button></div>}

      {job.status === 'PUBLISHED' && (
        <div className="stack" style={{ gap: 6 }}>
          <div className="notice info">{job.published} kayıt bilgi tabanına eklendi. Arama ve tehdit üretiminde "BANKA" kapsamlı emsal olarak kullanılacak.</div>
          <div><button className="btn" disabled={busy} onClick={() => { if (confirm('Bu yüklemenin kayıtları bilgi tabanından kaldırılsın mı?')) act(() => api.bankRevoke(job.id)); }}>Yayından kaldır (geri al)</button></div>
        </div>
      )}
      {(job.status === 'REVOKED' || job.status === 'REJECTED') && <span className="small muted">Bu yükleme artık bilgi tabanında değil.</span>}
    </section>
  );
}

export type { BankJob };
