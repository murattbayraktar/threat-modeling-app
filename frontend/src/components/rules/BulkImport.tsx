import { useState } from 'react';
import { api } from '../../api/client';
import ErrorNotice from '../ErrorNotice';
import type { ImportResult } from './types';

const MODES = [
  { id: 'MERGE', title: 'Ekle ve güncelle', hint: 'Dosyadaki kayıtlar eklenir veya güncellenir. Diğer kayıtlar kalır.' },
  { id: 'REPLACE', title: 'Listeyi dosyayla değiştir', hint: 'Dosyada sayfası bulunan kural listesinde, dosyada olmayan kayıtlar silinir.' },
] as const;

type Mode = (typeof MODES)[number]['id'];

export default function BulkImport({ canEdit, onApplied }: { canEdit: boolean; onApplied: () => Promise<void> }) {
  const [file, setFile] = useState<File | null>(null);
  const [mode, setMode] = useState<Mode>('MERGE');
  const [result, setResult] = useState<ImportResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [inputKey, setInputKey] = useState(0);

  async function run(apply: boolean, f = file, m = mode) {
    if (!f) return;
    setBusy(true);
    setError(null);
    try {
      const r = await api.importRules(f, m, apply);
      setResult(r);
      if (r.applied) {
        await onApplied();
        setFile(null);
        setInputKey((k) => k + 1);
      }
    } catch (e) {
      setResult(null);
      // Dosya seçildikten sonra diskte değiştirilirse tarayıcı gönderemez; yeniden seçilmesi gerekir
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function download() {
    setError(null);
    try {
      const url = URL.createObjectURL(await api.exportRules());
      const a = document.createElement('a');
      a.href = url;
      a.download = 'kurallar-ve-risk.xlsx';
      a.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      setError((e as Error).message);
    }
  }

  const changes = result?.sections.reduce((n, s) => n + s.added.length + s.updated.length + s.deleted.length, 0) ?? 0;
  const deletions = result?.sections.reduce((n, s) => n + s.deleted.length, 0) ?? 0;

  return (
    <>
      <section className="card stack">
        <h2 style={{ margin: 0 }}>1. Güncel listeyi indirin</h2>
        <span className="muted">Excel dosyasında kurallar, risk seviyeleri, STRIDE varsayılanları ve koşul yazımını anlatan bir Yardım sayfası bulunur. Satırları düzenleyin veya yeni satır ekleyin.</span>
        <div><button className="btn" onClick={download}>Excel olarak indir</button></div>
      </section>
      <section className="card stack">
        <h2 style={{ margin: 0 }}>2. Düzenlenen dosyayı yükleyin</h2>
        {!canEdit && <div className="notice info">Toplu yükleme için kural düzenleme yetkisi gerekir.</div>}
        <label className="field">Excel dosyası (.xlsx)
          <input key={inputKey} type="file" accept=".xlsx" disabled={!canEdit || busy} onChange={(e) => { setFile(e.target.files?.[0] ?? null); setResult(null); setError(null); }} />
        </label>
        <div className="choice-row" role="radiogroup" aria-label="Yükleme biçimi">
          {MODES.map((m) => (
            <button key={m.id} type="button" role="radio" aria-checked={mode === m.id} className={'choice' + (mode === m.id ? ' on' : '')} disabled={!canEdit || busy}
              onClick={() => { setMode(m.id); setResult(null); }}>
              <span className="choice-dot" aria-hidden="true" />
              <span><strong>{m.title}</strong><br /><span className="muted">{m.hint}</span></span>
            </button>
          ))}
        </div>
        <div><button className="btn primary" disabled={!file || busy || !canEdit} onClick={() => run(false)}>{busy ? 'İşleniyor…' : 'Önizle'}</button></div>
        <ErrorNotice message={error} />
      </section>
      {result && (
        <section className="card flush" aria-live="polite">
          <div className="card-head"><h2 style={{ margin: 0 }}>{result.applied ? 'Yükleme tamamlandı' : '3. Önizlemeyi onaylayın'}</h2></div>
          <div className="scroll-x">
            <table className="tbl">
              <thead><tr><th>Sayfa</th><th>Eklenecek</th><th>Güncellenecek</th><th>Silinecek</th><th>Değişmeyen</th></tr></thead>
              <tbody>
                {result.sections.map((s) => (
                  <tr key={s.name}><td>{s.name}</td><Ids ids={s.added} cls="pill green" /><Ids ids={s.updated} cls="pill blue" /><Ids ids={s.deleted} cls="pill red" /><td>{s.unchanged}</td></tr>
                ))}
              </tbody>
            </table>
          </div>
          {result.errors.length > 0 && (
            <>
              <div className="card-head"><div className="notice error" role="alert">{result.errors.length} hata var. Hatalar giderilmeden hiçbir değişiklik uygulanmaz.</div></div>
              <div className="scroll-x list-scroll">
                <table className="tbl compact">
                  <thead><tr><th>Sayfa</th><th>Satır</th><th>Hata</th></tr></thead>
                  <tbody>{result.errors.map((e, i) => <tr key={i}><td>{e.sheet}</td><td>{e.row ?? '–'}</td><td>{e.message}</td></tr>)}</tbody>
                </table>
              </div>
            </>
          )}
          <div className="card-head">
            {result.applied ? <div className="notice ok">Değişiklikler uygulandı. Yeni incelemeler güncel kuralları kullanır.</div>
              : result.errors.length === 0 && changes === 0 ? <span className="muted">Dosya güncel kurallarla aynı; uygulanacak değişiklik yok.</span>
                : result.errors.length === 0 ? (
                  <button className="btn primary" disabled={busy} onClick={() => {
                    if (deletions === 0 || window.confirm(`${deletions} kayıt silinecek. Devam edilsin mi?`)) run(true);
                  }}>{changes} değişikliği uygula</button>
                ) : <span className="muted">Dosyayı düzeltip yeniden seçin.</span>}
          </div>
        </section>
      )}
    </>
  );
}

function Ids({ ids, cls }: { ids: string[]; cls: string }) {
  return <td>{ids.length === 0 ? '0' : <div className="tags">{ids.map((id) => <span key={id} className={cls}>{id}</span>)}</div>}</td>;
}
