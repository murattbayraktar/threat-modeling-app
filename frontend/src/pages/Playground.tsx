import { useMemo, useState } from 'react';
import { api } from '../api/client';
import type { PgExtractResult, PgParseResult, PgSection, SystemModel } from '../api/types';
import ArchitectureDiagram from '../components/ArchitectureDiagram';
import { canSendSourceImage, extractInBrowser, extractionConfigFromMeta, needsBrowserExtraction, prepareSourceImagesForLlm } from '../lib/browserExtract';
import { useMeta } from '../lib/useMeta';

type Tab = 'diagram' | 'components' | 'flows' | 'prompt' | 'raw' | 'json' | 'errors';

/** LLM çıktısını diyagram bileşeninin beklediği modele çevirir; şema doğrulaması kalan çıktıda alanlar eksik olabilir. */
function toDiagramModel(json: PgExtractResult['json'], fallbackName: string): SystemModel {
  const raw = (json ?? {}) as unknown as Partial<SystemModel>;
  const components = (raw.components ?? []).map((c) => ({ ...c, name: c.name ?? c.id, dataClasses: c.dataClasses ?? [] }));
  return {
    schemaVersion: '',
    system: { name: raw.system?.name || fallbackName, description: raw.system?.description ?? '' },
    components,
    dataFlows: (raw.dataFlows ?? []).map((f) => ({ ...f, dataClasses: f.dataClasses ?? [] })),
    trustBoundaries: [],
    missingInformation: [],
    assumptions: [],
  };
}

/** Test ekranı: belge → (opsiyonel OCR) → metin çıkarma → LLM → bileşenler. Hiçbir şey kaydedilmez. */
export default function Playground() {
  const meta = useMeta();
  const xcfg = extractionConfigFromMeta(meta?.extraction);
  const [file, setFile] = useState<File | null>(null);
  const [useOcr, setUseOcr] = useState(true);
  const [includeSourceImages, setIncludeSourceImages] = useState(false);
  const [omittedSourcePages, setOmittedSourcePages] = useState(0);
  const [systemName, setSystemName] = useState('Test sistemi');
  const [busy, setBusy] = useState<'parse' | 'extract' | null>(null);
  const [progress, setProgress] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [parsed, setParsed] = useState<PgParseResult | null>(null);
  const [sections, setSections] = useState<PgSection[]>([]);
  const [result, setResult] = useState<PgExtractResult | null>(null);
  const [tab, setTab] = useState<Tab>('diagram');

  const ocrAvailable = xcfg.pdfText || xcfg.ocr;
  const ocrWanted = useOcr && ocrAvailable && !!file && needsBrowserExtraction(file, xcfg);

  async function runParse() {
    if (!file) return;
    setError(null);
    setParsed(null);
    setResult(null);
    setBusy('parse');
    try {
      const form = new FormData();
      form.append('file', file, file.name);
      if (ocrWanted) {
        setProgress('Tarayıcıda metin çıkarılıyor…');
        const r = await extractInBrowser(file, (m, ratio) =>
          setProgress(`${m}${ratio !== undefined ? ` %${Math.round(ratio * 100)}` : ''}`), xcfg);
        if (r && r.text.trim()) {
          form.append('clientText', r.text);
          form.append('clientMethod', r.method);
        }
      }
      setProgress('Sunucuda ayrıştırılıyor…');
      const res = await api.playgroundParse(form);
      setParsed(res);
      setSections(res.parsed.sections);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(null);
      setProgress('');
    }
  }

  async function runExtract() {
    if (!parsed) return;
    setError(null);
    setResult(null);
    setOmittedSourcePages(0);
    setBusy('extract');
    try {
      let sourceImages: string[] = [];
      if (includeSourceImages && file) {
        const prepared = await prepareSourceImagesForLlm(file, (message) => setProgress(message));
        sourceImages = prepared.dataUrls;
        setOmittedSourcePages(prepared.omittedPages);
      }
      const res = await api.playgroundExtract(systemName, [{ ...parsed.parsed, sections }], sourceImages);
      setResult(res);
      setTab(res.valid ? 'diagram' : 'errors');
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(null);
      setProgress('');
    }
  }

  const edited = parsed && JSON.stringify(sections) !== JSON.stringify(parsed.parsed.sections);
  const json = result?.json;
  // useMemo: diyagram yerleşimi yalnızca yeni bir LLM sonucu geldiğinde yeniden hesaplanır.
  const model = useMemo(() => toDiagramModel(result?.json ?? null, 'Test sistemi'), [result]);
  const componentIds = new Set(model.components.map((c) => c.id));
  const danglingFlows = model.dataFlows.filter((f) => !componentIds.has(f.source) || !componentIds.has(f.target));

  return (
    <>
      <div className="stack" style={{ gap: 4 }}>
        <h1>Test ekranı</h1>
        <span className="muted">
          Tek bir belgeyi inceleme kaydı açmadan adım adım çalıştırın: metin çıkarma / OCR çıktısını ve LLM'in döndürdüğü bileşenleri görün. Hiçbir şey kaydedilmez.
        </span>
      </div>
      {error && <div className="notice error">{error}</div>}

      <section className="card stack">
        <h2>1. Belge ve OCR</h2>
        <div className="row" style={{ gap: 12, flexWrap: 'wrap' }}>
          <label className="btn">
            Dosya seç
            <input type="file" hidden onChange={(e) => {
              const nextFile = e.target.files?.[0] ?? null;
              setFile(nextFile);
              setIncludeSourceImages(false);
              setParsed(null);
              setResult(null);
            }} />
          </label>
          <span>{file ? `${file.name} (${Math.round(file.size / 1024)} KB)` : 'Dosya seçilmedi'}</span>
        </div>
        <label className="row" style={{ gap: 8 }}>
          <input type="checkbox" checked={useOcr && ocrAvailable} disabled={!ocrAvailable} onChange={(e) => setUseOcr(e.target.checked)} />
          OCR / tarayıcı metin çıkarımı kullan
        </label>
        <span className="muted small">
          {ocrAvailable
            ? `Açıkken: ${[xcfg.pdfText && 'PDF metni (pdf.js)', xcfg.ocr && `OCR (tesseract.js · ${xcfg.languages})`].filter(Boolean).join(' + ')}. Kapalıyken dosya doğrudan sunucuda ayrıştırılır (OCR adımı atlanır).`
            : 'Sistem parametrelerinde OCR ve tarayıcı PDF metni kapalı; dosya yalnızca sunucuda ayrıştırılır.'}
          {file && useOcr && ocrAvailable && !ocrWanted && ' Bu dosya türü için OCR gerekmiyor.'}
        </span>
        <div className="row" style={{ gap: 12 }}>
          <button className="btn primary" disabled={!file || busy !== null} onClick={runParse}>
            {busy === 'parse' ? 'Çalışıyor…' : 'Metni çıkar'}
          </button>
          {progress && <span className="muted small">{progress}</span>}
        </div>
      </section>

      {parsed && (
        <section className="card stack">
          <h2>2. Metin çıkarma çıktısı</h2>
          <div className="row small muted" style={{ gap: 16, flexWrap: 'wrap' }}>
            <span>Yöntem: <b className="mono">{parsed.parsed.extractionMethod}</b></span>
            <span>Biçim: <b>{parsed.parsed.format}</b></span>
            <span>{parsed.parsed.sections.length} bölüm · {parsed.charCount} karakter</span>
            <span>{parsed.durationMs} ms</span>
            <span>İstemci OCR metni: <b>{parsed.ocrSupplied ? 'gönderildi' : 'yok'}</b></span>
          </div>
          {parsed.parsed.warnings.map((w, i) => <div key={i} className="notice info">{w}</div>)}
          {parsed.parsed.sections.length === 0 && <div className="notice error">Metin çıkarılamadı. OCR'ı açıp tekrar deneyin.</div>}
          <span className="muted small">Metni LLM'e göndermeden önce düzenleyebilirsiniz.</span>
          {sections.map((s, i) => (
            <label key={s.id} className="field">
              <span className="mono small">#{s.id} {s.heading}</span>
              <textarea rows={Math.min(12, Math.max(3, s.text.split('\n').length + 1))} value={s.text}
                onChange={(e) => setSections((prev) => prev.map((x, idx) => (idx === i ? { ...x, text: e.target.value } : x)))} />
            </label>
          ))}
          <label className="field">Sistem adı<input value={systemName} onChange={(e) => setSystemName(e.target.value)} /></label>
          {file && canSendSourceImage(file) && (
            <div className="stack" style={{ gap: 4 }}>
              <label className="row" style={{ gap: 8 }}>
                <input type="checkbox" checked={includeSourceImages} onChange={(e) => setIncludeSourceImages(e.target.checked)} />
                OCR metnine ek olarak kaynak görseli de modele gönder
              </label>
              <span className="muted small">
                Görsel, OCR metniyle birlikte yapılandırılmış LLM uç noktasına gönderilir; görsel destekli model gerekir.
                PDF için yalnızca ilk 4 sayfa eklenir.
              </span>
            </div>
          )}
          <div className="row" style={{ gap: 12 }}>
            <button className="btn primary" disabled={busy !== null || sections.length === 0} onClick={runExtract}>
              {busy === 'extract' ? 'LLM çalışıyor…' : "LLM'e gönder"}
            </button>
            {busy === 'extract' && progress && <span className="muted small">{progress}</span>}
            {edited && <span className="muted small">Düzenlenmiş metin gönderilecek.</span>}
            {meta && <span className="muted small">Sunucu LLM: {meta.llm.serverProvider} · {meta.llm.serverModel}</span>}
          </div>
        </section>
      )}

      {result && (
        <section className="card stack">
          <h2>3. LLM sonucu</h2>
          <div className="row small muted" style={{ gap: 16, flexWrap: 'wrap' }}>
            <span>İstemci: <b>{result.client}</b></span>
            <span>Model: <b>{result.model ?? '-'}</b></span>
            <span>{result.attempts} deneme · {result.durationMs} ms</span>
            <span>Şema doğrulaması: <b>{result.valid ? 'geçti' : 'başarısız'}</b></span>
            <span>Görsel eki: <b>{result.imageCount}</b></span>
            {omittedSourcePages > 0 && <span className="notice info">PDF'in ilk 4 sayfası dışında {omittedSourcePages} sayfa gönderilmedi.</span>}
            {result.truncated && <span className="notice info">Metin sınıra göre kısaltıldı</span>}
          </div>
          <div className="tabs" role="tablist">
            {([['diagram', 'Diyagram'], ['components', `Bileşenler (${json?.components?.length ?? 0})`], ['flows', `Veri akışları (${json?.dataFlows?.length ?? 0})`],
              ['prompt', 'Prompt'], ['raw', 'Ham LLM çıktısı'], ['json', 'Doğrulanmış JSON'],
              ['errors', `Hatalar (${result.errors.length})`]] as [Tab, string][]).map(([k, label]) => (
              <button key={k} role="tab" className={'tab' + (tab === k ? ' active' : '')} onClick={() => setTab(k)}>{label}</button>
            ))}
          </div>
          {tab === 'diagram' && (json ? (
            <>
              {danglingFlows.length > 0 && (
                <div className="notice info">
                  Tanımsız bileşene bağlandığı için çizilemeyen akışlar: {danglingFlows.map((f) => f.id).join(', ')}
                </div>
              )}
              <ArchitectureDiagram model={model} />
            </>
          ) : <div className="notice error">Geçerli çıktı yok; "Hatalar" ve "Ham LLM çıktısı" sekmelerine bakın.</div>)}
          {tab === 'components' && (json ? (
            <>
              <table className="tbl">
                <thead><tr><th>Ad</th><th>Tür</th><th>Teknoloji</th><th>Bölge</th><th>İnternete açık</th><th>Kimlik doğrulama</th><th>Veri sınıfları</th><th>Güven</th></tr></thead>
                <tbody>
                  {(json.components ?? []).map((c) => (
                    <tr key={c.id} title={c.description}>
                      <td><b>{c.name}</b><div className="mono small muted">{c.id}</div></td>
                      <td>{c.type}</td><td>{c.technology || '-'}</td><td>{c.zone || '-'}</td>
                      <td>{c.internetFacing === undefined ? '-' : c.internetFacing ? 'Evet' : 'Hayır'}</td>
                      <td>{c.authentication || '-'}</td><td>{(c.dataClasses ?? []).join(', ') || '-'}</td>
                      <td>{c.confidence ?? '-'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              {(json.missingInformation?.length ?? 0) > 0 && (<><h3>Eksik bilgi</h3><pre className="code light">{JSON.stringify(json.missingInformation, null, 2)}</pre></>)}
              {(json.assumptions?.length ?? 0) > 0 && (<><h3>Varsayımlar</h3><pre className="code light">{JSON.stringify(json.assumptions, null, 2)}</pre></>)}
            </>
          ) : <div className="notice error">Geçerli çıktı yok; "Hatalar" ve "Ham LLM çıktısı" sekmelerine bakın.</div>)}
          {tab === 'flows' && <pre className="code light">{JSON.stringify(json?.dataFlows ?? [], null, 2)}</pre>}
          {tab === 'prompt' && (
            <>
              <h3>System</h3><pre className="code">{result.systemPrompt}</pre>
              <h3>User</h3><pre className="code">{result.userPrompt}</pre>
            </>
          )}
          {tab === 'raw' && <pre className="code">{result.rawOutput ?? '(çıktı yok)'}</pre>}
          {tab === 'json' && <pre className="code">{json ? JSON.stringify(json, null, 2) : '(geçerli JSON yok)'}</pre>}
          {tab === 'errors' && (result.errors.length ? <pre className="code light">{result.errors.join('\n')}</pre> : <span className="muted">Doğrulama hatası yok.</span>)}
        </section>
      )}
    </>
  );
}
