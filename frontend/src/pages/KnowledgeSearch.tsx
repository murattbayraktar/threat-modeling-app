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

  useEffect(() => {
    api.knowledgeSources().then(setInfo);
    api.globalSeedStatus().then(setSeed).catch(() => undefined);
  }, []);

  // Arka plan yüklemesi sürerken durumu ve sayıları tazele.
  useEffect(() => {
    if (!seed?.running) return;
    const t = setInterval(() => {
      api.globalSeedStatus().then(setSeed).catch(() => undefined);
      api.knowledgeSources().then(setInfo).catch(() => undefined);
    }, 3000);
    return () => clearInterval(t);
  }, [seed?.running]);

  async function startSeed() {
    setError(null);
    try {
      setSeed(await api.globalSeedStart(true));
    } catch (e) {
      setError((e as Error).message);
    }
  }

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
        <div className="card row between">
          <div className="row">
            {Object.entries(info.counts).map(([s, n]) => <span key={s} className="pill gray">{SOURCE_LABEL[s] ?? s}: {n}</span>)}
          </div>
          <div className="row">
            <span className="small muted">Arama modu: {info.mode} · {info.total} kayıt</span>
            <button className="btn small" onClick={() => api.reloadKnowledge().then(() => api.knowledgeSources().then(setInfo))}>Yeniden yükle</button>
          </div>
        </div>
      )}
      {seed?.enabled && (
        <div className="card row between">
          <div className="stack" style={{ gap: 2 }}>
            <strong>Global açık kaynaklar</strong>
            <span className="small muted">
              {seed.running
                ? `${seed.phase === 'ENRICH' ? 'Zenginleştiriliyor' : 'Yükleniyor'}: ${seed.message ?? ''} (${seed.done ?? 0}/${seed.total ?? 0})`
                : seed.message || (seed.finishedAt ? 'Son çalıştırma tamamlandı.' : 'Henüz çalıştırılmadı.')}
              {info?.scopes && ` · Global: ${info.scopes.GLOBAL ?? 0}, Banka: ${info.scopes.BANK ?? 0}`}
            </span>
            {seed.errors?.map((m, i) => <span key={i} className="small" style={{ color: 'var(--crit)' }}>{m}</span>)}
          </div>
          <button className="btn small" disabled={seed.running} onClick={startSeed}>Yeniden tara / zenginleştir</button>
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
              {SOURCE_LABEL[s]}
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
