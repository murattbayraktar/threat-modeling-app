import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api } from '../api/client';
import type { LlmMode, Sample } from '../api/types';
import { canSendSourceImage, extractInBrowser, extractionConfigFromMeta, needsBrowserExtraction, prepareSourceImagesForLlm } from '../lib/browserExtract';
import { AUTH_LABEL, DATA_CLASSIFICATION_LABEL, PROJECT_TYPE_LABEL, extractionLabel } from '../lib/labels';
import { useMeta } from '../lib/useMeta';
import { confirmDiscard, useUnsaved } from '../lib/unsaved';
import { ACCEPT, MAX_FILE_MB, MAX_TOTAL_MB, checkFiles, type AcceptedFile } from '../lib/uploadRules';
import ErrorNotice from '../components/ErrorNotice';

const DEFAULT_ANSWERS = { internetFacing: true, personalData: true, thirdParty: false, usesAi: false, payment: false, authMethod: 'UNKNOWN' };

interface FileEntry extends AcceptedFile {
  status: 'waiting' | 'extracting' | 'done' | 'skipped' | 'error';
  message?: string;
  text?: string;
  method?: string;
}

export default function NewReview() {
  const meta = useMeta();
  const nav = useNavigate();
  const [title, setTitle] = useState('');
  const [businessUnit, setBusinessUnit] = useState('');
  const [owner, setOwner] = useState('');
  const [projectType, setProjectType] = useState('NEW_APPLICATION');
  const [dataClassification, setDataClassification] = useState('GIZLI');
  const [answers, setAnswers] = useState(DEFAULT_ANSWERS);
  const [llmMode, setLlmMode] = useState<LlmMode>('SERVER');
  const [browserExtract, setBrowserExtract] = useState(true);
  const [sendImages, setSendImages] = useState(true);
  const [files, setFiles] = useState<FileEntry[]>([]);
  const [over, setOver] = useState(false);
  const fileInput = useRef<HTMLInputElement>(null);
  const [busy, setBusy] = useState(false);
  // Hata, onu doğuran düğmenin yanında gösterilir
  const [error, setError] = useState<string | null>(null);
  const [sampleError, setSampleError] = useState<string | null>(null);
  const [missing, setMissing] = useState<'title' | 'files' | null>(null);
  const [fileMessages, setFileMessages] = useState<string[]>([]);
  const titleInput = useRef<HTMLInputElement>(null);
  const pickButton = useRef<HTMLButtonElement>(null);
  const [samples, setSamples] = useState<Sample[]>([]);
  const [preview, setPreview] = useState<FileEntry | null>(null);
  const [step, setStep] = useState(1);
  // Eksik alan başka adımdaysa önce o adım açılır, odak çizimden sonra taşınır
  useEffect(() => {
    if (missing === 'title') titleInput.current?.focus();
    if (missing === 'files') pickButton.current?.focus();
  }, [missing, step]);

  const releaseGuard = useUnsaved(
    !!(title || businessUnit || owner || files.length) || projectType !== 'NEW_APPLICATION' || dataClassification !== 'GIZLI'
      || JSON.stringify(answers) !== JSON.stringify(DEFAULT_ANSWERS));

  // Bırakma alanının dışına bırakılan dosyayı tarayıcı açıp formu kaybettirmesin
  useEffect(() => {
    const block = (e: DragEvent) => {
      if (e.defaultPrevented || !e.dataTransfer?.types.includes('Files')) return;
      e.preventDefault();
      e.dataTransfer.dropEffect = 'none';
    };
    window.addEventListener('dragover', block);
    window.addEventListener('drop', block);
    return () => {
      window.removeEventListener('dragover', block);
      window.removeEventListener('drop', block);
    };
  }, []);

  useEffect(() => {
    api.samples().then(setSamples).catch(() => setSamples([]));
  }, []);
  useEffect(() => {
    if (meta) setLlmMode(meta.llm.defaultMode);
  }, [meta]);
  const xcfg = extractionConfigFromMeta(meta?.extraction);
  const extractionAvailable = xcfg.pdfText || xcfg.ocr;
  const useBrowserExtract = browserExtract && extractionAvailable;
  const extractLabel = [xcfg.pdfText && 'PDF metni (pdf.js)', xcfg.ocr && `görsel ve taranmış sayfalarda OCR (tesseract.js · ${xcfg.languages})`]
    .filter(Boolean).join(' + ');

  const imagesEnabled = meta?.extraction?.sendSourceImages === true;
  const maxImages = meta?.extraction?.maxSourceImages ?? 0;
  // Tarayıcı LLM'i görsel almaz
  const useImages = imagesEnabled && sendImages && llmMode === 'SERVER';

  function addFiles(list: FileList | null) {
    if (!list) return;
    const { accepted, messages } = checkFiles(files, Array.from(list));
    setFileMessages(messages);
    if (accepted.length === 0) return;
    setFiles((prev) => [...prev, ...accepted.map((f) => ({ ...f, status: 'waiting' as const }))]);
    if (missing === 'files') {
      setMissing(null);
      setError(null);
    }
  }

  function update(i: number, patch: Partial<FileEntry>) {
    setFiles((prev) => prev.map((f, idx) => (idx === i ? { ...f, ...patch } : f)));
  }

  async function runExtraction(list: FileEntry[]): Promise<Record<string, { text: string; method: string }>> {
    const out: Record<string, { text: string; method: string }> = {};
    for (let i = 0; i < list.length; i++) {
      const f = list[i];
      if (f.status === 'done' && f.text) {
        out[f.file.name] = { text: f.text, method: f.method! };
        continue;
      }
      if (!useBrowserExtract || !needsBrowserExtraction(f.file, xcfg)) {
        update(i, { status: 'skipped', message: 'Sunucuda ayrıştırılacak' });
        continue;
      }
      update(i, { status: 'extracting', message: 'Başlıyor…' });
      try {
        const r = await extractInBrowser(f.file, (m, ratio) =>
          update(i, { message: `${m}${ratio !== undefined ? ` %${Math.round(ratio * 100)}` : ''}` }), xcfg);
        if (r && r.text.trim()) {
          out[f.file.name] = { text: r.text, method: r.method };
          update(i, { status: 'done', text: r.text, method: r.method, message: `${r.text.length} karakter (${extractionLabel(`client:${r.method}`)})` });
        } else {
          update(i, { status: 'done', message: 'Metin bulunamadı' });
        }
      } catch (e) {
        update(i, { status: 'error', message: (e as Error).message });
      }
    }
    return out;
  }

  /** Sınır inceleme başınadır; dosyalar yükleme sırasıyla doldurur. */
  async function appendSourceImages(form: FormData, list: FileEntry[]) {
    let remaining = maxImages;
    let omitted = 0;
    for (let i = 0; i < list.length; i++) {
      const { file } = list[i];
      if (!canSendSourceImage(file)) continue;
      const prepared = await prepareSourceImagesForLlm(file, (message) => update(i, { message }), remaining);
      for (let p = 0; p < prepared.dataUrls.length; p++) {
        const blob = await (await fetch(prepared.dataUrls[p])).blob();
        form.append('sourceImages', blob, `${i}-${p + 1}.jpg`);
      }
      remaining -= prepared.dataUrls.length;
      omitted += prepared.omittedPages;
      update(i, {
        message: `${prepared.dataUrls.length} görsel modele eklenecek`
          + (prepared.omittedPages > 0 ? `, ${prepared.omittedPages} sayfa sınır nedeniyle atlandı` : ''),
      });
    }
    form.append('omittedSourceImages', String(omitted));
  }

  async function submit() {
    setError(null);
    setSampleError(null);
    setMissing(null);
    if (!title.trim()) {
      setMissing('title');
      setStep(1);
      return setError('Proje adı zorunlu');
    }
    if (files.length === 0) {
      setMissing('files');
      setStep(3);
      return setError('En az bir doküman ekleyin');
    }
    setBusy(true);
    try {
      const clientTexts = await runExtraction(files);
      const form = new FormData();
      form.append('meta', JSON.stringify({ title, businessUnit, owner, projectType, dataClassification, llmMode, answers }));
      files.forEach((f) => form.append('files', f.file, f.file.name));
      form.append('clientTexts', JSON.stringify(clientTexts));
      if (useImages) await appendSourceImages(form, files);
      const review = await api.createReview(form);
      releaseGuard();
      nav(`/reviews/${review.id}`);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function startSample(s: Sample) {
    // Örnek başlatmak formdan ayrılır; onay, kayıt oluşturulmadan önce istenir
    if (!confirmDiscard()) return;
    setBusy(true);
    setError(null);
    setSampleError(null);
    try {
      const clientTexts: Record<string, string> = {};
      if (useBrowserExtract && xcfg.ocr) {
        for (const f of s.files.filter((x) => /\.(png|jpe?g)$/i.test(x.fileName))) {
          const blob = await api.sampleFile(s.name, f.fileName);
          const r = await extractInBrowser(new File([blob], f.fileName, { type: f.contentType }), () => {}, xcfg);
          if (r?.text) clientTexts[f.fileName] = r.text;
        }
      }
      const review = await api.createFromSample(s.name, llmMode, clientTexts);
      releaseGuard();
      nav(`/reviews/${review.id}`);
    } catch (e) {
      setSampleError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  const STEPS = ['Proje bilgileri', 'Ön sorular', `Dokümanlar${files.length ? ` (${files.length})` : ''}`];

  return (
    <div className="page-narrow">
      <div className="stack" style={{ gap: 4 }}>
        <h1>Yeni inceleme</h1>
        <span className="muted">Proje bilgilerini girin ve dokümanları yükleyin. Ayrıştırma bitince mimari model taslağı hazırlanır.</span>
      </div>
      <ol className="steps">
        {STEPS.map((label, i) => (
          <li key={i}>
            <button type="button" className={i + 1 < step ? 'done' : undefined} aria-current={step === i + 1 ? 'step' : undefined} onClick={() => setStep(i + 1)}>{i + 1} · {label}</button>
          </li>
        ))}
      </ol>
      {step === 1 && (
        <>
          <section className="card stack">
            <h2>Proje bilgileri</h2>
            <label className="field">Proje adı<input ref={titleInput} aria-invalid={missing === 'title'} value={title} onChange={(e) => { setTitle(e.target.value); if (missing === 'title') { setMissing(null); setError(null); } }} placeholder="Ör. Tedarikçi fatura entegrasyonu" /></label>
            <div className="grid" style={{ gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))' }}>
              <label className="field">Talep eden birim<input value={businessUnit} onChange={(e) => setBusinessUnit(e.target.value)} /></label>
              <label className="field">Proje sahibi<input value={owner} onChange={(e) => setOwner(e.target.value)} /></label>
              <label className="field">Proje türü
                <select value={projectType} onChange={(e) => setProjectType(e.target.value)}>
                  {Object.entries(PROJECT_TYPE_LABEL).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
                </select>
              </label>
              <label className="field">Veri sınıfı
                <select value={dataClassification} onChange={(e) => setDataClassification(e.target.value)}>
                  {Object.entries(DATA_CLASSIFICATION_LABEL).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
                </select>
              </label>
            </div>
          </section>
        </>
      )}
      {step === 2 && (
        <>
          <section className="card stack">
            <h2>Ön sorular</h2>
            <span className="muted small">Cevaplar model çıkarımında bağlam olarak kullanılır; tehdit ve risk kuralları da bu cevaplara bakabilir.</span>
            {([
              ['internetFacing', 'İnternete açık bir bileşen var mı?'],
              ['personalData', 'Müşteri veya kişisel veri işleniyor mu?'],
              ['thirdParty', 'Üçüncü taraf sistemle bağlantı var mı?'],
              ['usesAi', 'Yapay zekâ veya dil modeli kullanılıyor mu?'],
              ['payment', 'Ödeme veya para transferi var mı?'],
            ] as const).map(([k, q]) => (
              <div key={k} className="question">
                <span id={`q-${k}`}>{q}</span>
                <span className="yesno" role="group" aria-labelledby={`q-${k}`}>
                  {([[true, 'Evet'], [false, 'Hayır']] as const).map(([v, text]) => (
                    <button key={text} type="button" className={'btn' + (answers[k] === v ? ' on' : '')} aria-pressed={answers[k] === v} onClick={() => setAnswers({ ...answers, [k]: v })}>{text}</button>
                  ))}
                </span>
              </div>
            ))}
            <label className="field">Kimlik doğrulama yöntemi
              <select value={answers.authMethod} onChange={(e) => setAnswers({ ...answers, authMethod: e.target.value })}>
                {['UNKNOWN', 'OAUTH2', 'JWT', 'MTLS', 'SSO', 'API_KEY'].map((a) => <option key={a} value={a}>{AUTH_LABEL[a]}</option>)}
              </select>
            </label>
          </section>
        </>
      )}
      {step === 3 && (
        <>
          <section className="card stack">
            <div className="row between"><h2 style={{ margin: 0 }}>Dokümanlar</h2><span className="muted small">{files.length} dosya</span></div>
            <div
              className={'drop' + (over ? ' over' : '')}
              onDragOver={(e) => { e.preventDefault(); setOver(true); }}
              onDragLeave={() => setOver(false)}
              onDrop={(e) => { e.preventDefault(); setOver(false); addFiles(e.dataTransfer.files); }}
            >
              <div style={{ fontWeight: 600 }}>Dosyaları buraya sürükleyin</div>
              <div className="muted small" style={{ margin: '6px 0 10px' }}>Word (.docx), PDF, Markdown, metin, draw.io, görsel. Diyagramlar için düzenlenebilir kaynak (draw.io) önerilir.</div>
              <button ref={pickButton} type="button" className="btn" onClick={() => fileInput.current?.click()}>Dosya seç</button>
              {/* Değer sıfırlanır; kaldırılan dosya yeniden seçilebilsin */}
              <input ref={fileInput} type="file" multiple hidden accept={ACCEPT} onChange={(e) => { addFiles(e.target.files); e.target.value = ''; }} />
              <div className="muted small" style={{ marginTop: 8 }}>Dosya başına en fazla {MAX_FILE_MB} MB, toplam {MAX_TOTAL_MB} MB.</div>
            </div>
            {fileMessages.length > 0 && (
              <div className="notice warn small" role="alert">{fileMessages.map((m, i) => <div key={i}>{m}</div>)}</div>
            )}
            {files.map((f, i) => (
              <div key={i} className="row between" style={{ border: '1px solid var(--line)', borderRadius: 10, padding: 10 }}>
                <div className="stack" style={{ gap: 2, minWidth: 0 }}>
                  <strong style={{ fontSize: 14, overflowWrap: 'anywhere' }}>{f.file.name}</strong>
                  <span className="small muted">{(f.file.size / 1024).toFixed(0)} KB {f.message ? `· ${f.message}` : ''}</span>
                </div>
                <div className="row" style={{ gap: 6 }}>
                  {f.text && <button className="btn small" onClick={() => setPreview(f)}>Metin</button>}
                  <button className="btn small danger" onClick={() => setFiles(files.filter((_, idx) => idx !== i))} aria-label="Kaldır">Kaldır</button>
                </div>
              </div>
            ))}
            <div className="notice info small">Dokümanlar banka içinde işlenir. Doküman içeriği LLM'e yalnızca bilgi kaynağı olarak, talimatlardan ayrılmış biçimde verilir.</div>
          </section>
          <details className="card">
            <summary><strong>Gelişmiş: LLM ve metin çıkarımı</strong> <span className="muted small">({llmMode === 'SERVER' ? 'Sunucu LLM' : 'Tarayıcı LLM'})</span></summary>
            <div className="stack" style={{ marginTop: 16 }}>
            <div className="row">
              <label className="row"><input type="radio" checked={llmMode === 'SERVER'} onChange={() => setLlmMode('SERVER')} />
                Sunucu ({meta?.llm.serverProvider ?? '…'} · {meta?.llm.serverModel ?? ''})</label>
              <label className="row"><input type="radio" checked={llmMode === 'BROWSER'} disabled={meta?.llm.browserEnabled === false} onChange={() => setLlmMode('BROWSER')} />
                Tarayıcı (WebLLM, WebGPU gerekir)</label>
            </div>
            {extractionAvailable ? (
              <label className="row"><input type="checkbox" checked={browserExtract} onChange={(e) => setBrowserExtract(e.target.checked)} />
                Metni tarayıcıda çıkar: {extractLabel}</label>
            ) : (
              <span className="small muted">Tarayıcıda metin çıkarımı ve OCR sistem parametrelerinde kapalı; dokümanlar yalnızca sunucuda ayrıştırılır.</span>
            )}
            {imagesEnabled && (
              <>
                <label className="row"><input type="checkbox" checked={useImages} disabled={llmMode !== 'SERVER'} onChange={(e) => setSendImages(e.target.checked)} />
                  Kaynak görselleri de modele gönder (PDF sayfaları ve görseller, en fazla {maxImages})</label>
                <span className="small muted">
                  {llmMode === 'SERVER'
                    ? 'Sayfa görselleri metne ek olarak sunucuya yüklenir, saklanır ve LLM\'e gönderilir. Görseller maskelenmez. Örnek projelerde uygulanmaz.'
                    : 'Tarayıcı LLM görsel desteklemez; yalnızca metin kullanılır.'}
                </span>
              </>
            )}
            </div>
          </details>
        </>
      )}
      <ErrorNotice message={error} />
      <div className="row between step-foot">
        <button type="button" className="btn" disabled={step === 1} onClick={() => setStep(step - 1)}>Geri</button>
        {step < 3
          ? <button type="button" className="btn primary" onClick={() => setStep(step + 1)}>Devam</button>
          : <button type="button" className="btn primary" disabled={busy} onClick={submit}>{busy ? 'Hazırlanıyor…' : 'İncelemeyi başlat'}</button>}
      </div>
          {meta?.ui?.showSampleProjects === true && samples.length > 0 && (
            <section className="card stack">
              <h2 style={{ margin: 0 }}>Örnek projeler</h2>
              <span className="muted small">Hazır örnek projelerle akışı deneyin. Seçili LLM modu kullanılır.</span>
              <ErrorNotice message={sampleError} />
              {samples.map((s) => (
                <div key={s.name} className="row between" style={{ borderTop: '1px solid var(--line-2)', paddingTop: 8 }}>
                  <div className="stack" style={{ gap: 2 }}>
                    <strong style={{ fontSize: 14 }}>{s.intake.title ?? s.name}</strong>
                    <span className="small muted">{s.files.map((f) => f.fileName).join(', ')}</span>
                  </div>
                  <button className="btn small" disabled={busy} onClick={() => startSample(s)}>Başlat</button>
                </div>
              ))}
            </section>
          )}
      {preview && (
        <div className="card stack">
          <div className="row between"><h2 style={{ margin: 0 }}>{preview.file.name} – tarayıcıda çıkarılan metin</h2><button className="btn small" onClick={() => setPreview(null)}>Kapat</button></div>
          <pre className="code">{preview.text}</pre>
        </div>
      )}
    </div>
  );
}
