import { useEffect, useState } from 'react';
import { api } from '../api/client';
import type { GlobalSeedStatus, KnowledgeInfo, RetrievedChunk } from '../api/types';
import { SOURCE_LABEL } from '../lib/labels';
import KnowledgeTabs from '../components/KnowledgeTabs';

/** Bilgi tabanında arama: RAG'in getirme katmanı LLM'e gitmeden doğrudan kullanılabilir. */
export default function KnowledgeSearch() {
  const [info, setInfo] = useState<KnowledgeInfo | null>(null);
  const [seed, setSeed] = useState<GlobalSeedStatus | null>(null);
  const [q, setQ] = useState('servisler arası kimlik doğrulama');
  const [sources, setSources] = useState<string[]>([]);
  const [tags, setTags] = useState('');
  const [results, setResults] = useState<RetrievedChunk[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [updating, setUpdating] = useState(false);
  // Güncellemenin sonucu yalnızca bu oturumda butona basıldıktan sonra gösterilir
  const [updated, setUpdated] = useState<{ note?: string } | null>(null);

  useEffect(() => {
    api.knowledgeSources().then(setInfo);
    api.globalSeedStatus().then(setSeed).catch(() => undefined);
  }, []);

  useEffect(() => {
    if (seed && !seed.running) api.knowledgeSources().then(setInfo).catch(() => undefined);
  }, [seed?.running]);

  // Arka plan yüklemesi sürerken durumu ve sayıları tazele.
  useEffect(() => {
    if (!seed?.running) return;
    const t = setInterval(() => {
      api.globalSeedStatus().then(setSeed).catch(() => undefined);
      api.knowledgeSources().then(setInfo).catch(() => undefined);
    }, 3000);
    return () => clearInterval(t);
  }, [seed?.running]);

  /** Tek güncelleme: hazır bilgi dosyaları yeniden okunur, ardından ham açık kaynaklar arka planda taranır. */
  async function update() {
    setError(null);
    setUpdated(null);
    setUpdating(true);
    try {
      await api.reloadKnowledge();
      let note: string | undefined;
      if (seed?.enabled) {
        try {
          setSeed(await api.globalSeedStart(true));
        } catch (e) {
          // Tarama yetki ister; dosyaların yeniden okunması yine de tamamlanmıştır
          note = `Açık kaynak taraması başlatılamadı: ${(e as Error).message}`;
        }
      }
      setInfo(await api.knowledgeSources());
      setUpdated({ note });
    } catch (e) {
      setError(`Bilgi tabanı güncellenemedi: ${(e as Error).message}`);
    } finally {
      setUpdating(false);
    }
  }

  const busy = updating || !!seed?.running;
  const status = seed?.running
    ? `${seed.phase === 'ENRICH' ? 'Zenginleştiriliyor' : 'Açık kaynaklar taranıyor'}: ${seed.message ?? ''} (${seed.done ?? 0}/${seed.total ?? 0})`
    : updated
      ? updated.note ?? ['Bilgi tabanı güncel.', seed?.message?.startsWith('Zenginleştirme atlandı') ? seed.message : ''].filter(Boolean).join(' ')
      : '';

  async function search() {
    setError(null);
    try {
      setResults(await api.knowledgeSearch(q, sources, tags.split(',').map((t) => t.trim()).filter(Boolean), 10));
    } catch (e) {
      setError((e as Error).message);
    }
  }

  return (
    <>
      <div className="stack" style={{ gap: 4 }}>
        <h1>Bilgi tabanı</h1>
        <span className="muted">OWASP, STRIDE, MITRE ATT&CK, CWE, banka kontrol kataloğu ve geçmiş incelemelerde arama. Kaynaklar datasets/knowledge-base altındadır.</span>
      </div>
      <KnowledgeTabs />
      {info && (
        <div className="stack" style={{ gap: 8 }}>
          <div className="row between">
            <span className="muted">
              <strong>{info.total} kayıt</strong>
              {info.scopes ? ` · Global ${info.scopes.GLOBAL ?? 0}, Banka ${info.scopes.BANK ?? 0}` : ''} · Arama: {info.mode}
            </span>
            <button type="button" className="btn small" disabled={busy} onClick={update} title="Bilgi dosyalarını yeniden okur ve açık kaynaklardaki değişiklikleri işler">
              {busy ? 'Güncelleniyor…' : 'Güncelle'}
            </button>
          </div>
          <div className="small muted" role="status">{status}</div>
          {seed?.errors?.map((m, i) => <div key={i} className="notice error small">{m}</div>)}
        </div>
      )}
      <div className="row">
        <input type="search" style={{ flex: '2 1 320px' }} value={q} onChange={(e) => setQ(e.target.value)} onKeyDown={(e) => e.key === 'Enter' && search()} aria-label="Sorgu" />
        <input style={{ flex: '1 1 220px' }} placeholder="Etiket önceliği (ör. SPOOFING, API)" aria-label="Etiket önceliği" value={tags} onChange={(e) => setTags(e.target.value)} />
        <button className="btn primary" onClick={search}>Ara</button>
      </div>
      {error && <div className="notice error">{error}</div>}
      <div className="side-layout">
        <fieldset className="facets card">
          <legend>Kaynak</legend>
          {Object.keys(SOURCE_LABEL).map((s) => (
            <label key={s}>
              <input type="checkbox" checked={sources.includes(s)} onChange={(e) => setSources(e.target.checked ? [...sources, s] : sources.filter((x) => x !== s))} />
              <span>{SOURCE_LABEL[s]}{info ? <span className="muted"> · {(info.counts as Record<string, number>)[s] ?? 0}</span> : null}</span>
            </label>
          ))}
        </fieldset>
        <div className="content" style={{ gap: 16 }}>
          {results.length === 0 && <div className="card muted">Bir sorgu yazıp Ara'ya basın. Kaynak seçilmezse tümünde aranır.</div>}
      {results.map((r) => (
        <div key={r.chunk.id} className="card stack" style={{ gap: 6 }}>
          <div className="row between">
            <div className="row"><span className="mono">{r.chunk.id}</span><strong>{r.chunk.title}</strong></div>
            <span className="small muted">skor {r.score} (BM25 {r.lexicalScore}{r.vectorScore ? `, vektör ${r.vectorScore}` : ''})</span>
          </div>
          <span className="small">{r.chunk.text}</span>
          {r.chunk.mitigation && <span className="small"><strong>Önlem:</strong> {r.chunk.mitigation}</span>}
          <div className="row small" style={{ gap: 4 }}>
            <span className="pill blue">{SOURCE_LABEL[r.chunk.source] ?? r.chunk.source}</span>
            {r.chunk.tags.map((t) => <span key={t} className="pill gray">{t}</span>)}
            {r.chunk.reference?.startsWith('http') && <a href={r.chunk.reference} target="_blank" rel="noreferrer">kaynak</a>}
          </div>
        </div>
      ))}
        </div>
      </div>
    </>
  );
}
