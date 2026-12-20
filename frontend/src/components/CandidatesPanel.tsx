import { useEffect, useMemo, useState } from 'react';
import { api } from '../api/client';
import type { Component, DataFlow, DocPassage, KnowledgeChunk, SystemModel, ThreatCandidate } from '../api/types';
import { AUTH_LABEL, COMPONENT_TYPE_LABEL, SOURCE_LABEL, STRIDE_LABEL } from '../lib/labels';

type Hit = { id: string; score: number; lexical: number; vector: number };
type Retrieval = { mode?: string; perCandidate?: Record<string, Hit[]>; chunks?: Record<string, KnowledgeChunk> };
type Group = { targetId: string; name: string; candidates: ThreatCandidate[]; sources: Set<string> };

const yesNo = (v: boolean | null | undefined) => (v === true ? 'Evet' : v === false ? 'Hayır' : '–');

/** Eşleşmeyi hangi aramanın bulduğu: anahtar kelime (BM25) ve/veya anlamsal (vektör). */
function matchedBy(h: Hit): string {
  const parts = [];
  if (h.lexical > 0) parts.push('Anahtar kelime');
  if (h.vector > 0) parts.push('Anlamsal');
  return parts.join(' · ');
}

/** Seçili model öğesinin (bileşen veya akış) kısa özeti. */
function ElementSummary({ group, model }: { group: Group; model: SystemModel | null }) {
  const comp: Component | undefined = model?.components.find((c) => c.id === group.targetId);
  const flow: DataFlow | undefined = comp ? undefined : model?.dataFlows.find((f) => f.id === group.targetId);
  const name = (id: string) => model?.components.find((c) => c.id === id)?.name ?? id;
  const facts: [string, string][] = comp
    ? [
        ['Tür', COMPONENT_TYPE_LABEL[comp.type] ?? comp.type],
        ['Teknoloji', comp.technology || '–'],
        ['İnternete açık', yesNo(comp.internetFacing)],
        ['Kimlik doğrulama', AUTH_LABEL[comp.authentication] ?? (comp.authentication || '–')],
      ]
    : flow
      ? [
          ['Akış', `${name(flow.source)} → ${name(flow.target)}`],
          ['Protokol', flow.protocol || '–'],
          ['Şifreli', yesNo(flow.encrypted)],
          ['Kimlik doğrulama', AUTH_LABEL[flow.authentication] ?? (flow.authentication || '–')],
        ]
      : [];
  if (facts.length === 0) return null;
  return (
    <dl className="el-facts small">
      {facts.map(([k, v]) => (
        <div key={k}><dt className="muted">{k}</dt><dd>{v}</dd></div>
      ))}
    </dl>
  );
}

/** Seçili öğe için dokümanın kendisinden getirilen bölümler. Yalnızca gösterim; LLM'e verilmez. */
function DocPassages({ items }: { items?: DocPassage[] }) {
  return (
    <div className="doc-passages stack" style={{ gap: 6 }}>
      <h3 style={{ margin: 0 }}>Dokümandan getirilen bölümler</h3>
      {!items || items.length === 0 ? (
        <span className="muted small">Bu öğeyle eşleşen doküman bölümü bulunamadı.</span>
      ) : (
        items.map((p) => (
          <div key={`${p.documentKey}#${p.sectionId}`} className="doc-passage">
            <div className="small muted">{p.fileName}{p.heading ? ` · ${p.heading}` : ''} · skor {p.score}</div>
            <p className="small" style={{ margin: '2px 0 0' }}>{p.text}</p>
          </div>
        ))
      )}
      <span className="muted small">Bu bölümler yalnızca bilgi içindir; tehdit üretiminde LLM'e gönderilmez.</span>
    </div>
  );
}

/** Bilgi adımı: model öğesi (bileşen / akış) bazında gruplanmış kural adayları ve her aday için RAG ile getirilen kaynaklar. */
export default function CandidatesPanel({ reviewId, version }: { reviewId: string; version: number }) {
  const [candidates, setCandidates] = useState<ThreatCandidate[]>([]);
  const [retrieval, setRetrieval] = useState<Retrieval>({});
  const [model, setModel] = useState<SystemModel | null>(null);
  const [passages, setPassages] = useState<Record<string, DocPassage[]>>({});
  const [groupId, setGroupId] = useState<string | null>(null);
  const [candId, setCandId] = useState<string | null>(null);

  useEffect(() => {
    api.candidates(reviewId).then(setCandidates);
    api.retrieval(reviewId).then((r) => setRetrieval(r as Retrieval));
    api.passages(reviewId).then(setPassages).catch(() => setPassages({}));
    api.model(reviewId).then((m) => setModel(m.current?.model ?? null)).catch(() => setModel(null));
  }, [reviewId, version]);

  const per = retrieval.perCandidate ?? {};

  // Model sırası: önce bileşenler, sonra akışlar; modelde olmayan hedefler sona
  const groups = useMemo<Group[]>(() => {
    const by = new Map<string, Group>();
    for (const c of candidates) {
      let g = by.get(c.targetId);
      if (!g) by.set(c.targetId, (g = { targetId: c.targetId, name: c.targetName, candidates: [], sources: new Set() }));
      g.candidates.push(c);
      (per[c.id] ?? []).forEach((h) => g!.sources.add(h.id));
    }
    const order = [...(model?.components ?? []).map((c) => c.id), ...(model?.dataFlows ?? []).map((f) => f.id)];
    const rank = (id: string) => { const i = order.indexOf(id); return i < 0 ? order.length : i; };
    return [...by.values()].sort((a, b) => rank(a.targetId) - rank(b.targetId));
  }, [candidates, per, model]);

  const unique = useMemo(() => new Set(Object.values(per).flatMap((hs) => hs.map((h) => h.id))), [per]);

  if (candidates.length === 0) {
    return <div className="card muted">Adaylar, model onaylandıktan sonra kural motoru tarafından üretilir.</div>;
  }
  const group = groups.find((g) => g.targetId === groupId) ?? groups[0];
  const cand = group.candidates.find((c) => c.id === candId) ?? group.candidates[0];
  const hits = per[cand.id] ?? [];

  return (
    <div className="stack">
      <div className="notice info small">
        {candidates.length} aday tehdit, {groups.length} model öğesine dağılıyor · {unique.size} farklı kaynak getirildi (arama: {retrieval.mode ?? '–'}).
        Tehdit üretiminde LLM'e yalnızca bu kaynaklar verilir.
      </div>
      <div className="split">
        <div className="card flush grp-list" role="list" aria-label="Model öğeleri">
          {groups.map((g) => (
            <button
              key={g.targetId}
              type="button"
              role="listitem"
              className="grp-item"
              aria-current={g === group ? 'true' : undefined}
              onClick={() => { setGroupId(g.targetId); setCandId(null); }}
              title={`${g.name}: ${g.candidates.length} aday, ${g.sources.size} kaynak`}
            >
              <span className="grp-name">{g.name}</span>
              <span className="grp-counts"><span className="pill gray" title="Aday sayısı">{g.candidates.length}</span><span className="pill blue" title="Farklı kaynak sayısı">{g.sources.size}</span></span>
            </button>
          ))}
          <div className="grp-legend muted small"><span className="pill gray">aday</span> <span className="pill blue">kaynak</span></div>
        </div>

        <div className="grow stack">
          <div className="card stack">
            <h2 style={{ margin: 0 }}>{group.name}</h2>
            <ElementSummary group={group} model={model} />
            <DocPassages items={passages[group.targetId]} />
            <table className="tbl">
              <thead><tr><th>Kural</th><th>STRIDE</th><th>Aday başlık</th><th>Kaynak</th></tr></thead>
              <tbody>
                {group.candidates.map((c) => (
                  <tr key={c.id} className={'clickable' + (c.id === cand.id ? ' selected' : '')} onClick={() => setCandId(c.id)}>
                    <td className="mono">{c.ruleId}</td>
                    <td>{STRIDE_LABEL[c.stride]}</td>
                    <td>{c.title}</td>
                    <td>{per[c.id]?.length ?? 0}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="card stack">
            <h2 style={{ margin: 0 }}>{cand.title}</h2>
            <p className="small" style={{ margin: 0 }}>{cand.description}</p>
            <div className="small muted">Kural {cand.ruleId} · varsayılan olasılık {cand.defaultLikelihood}, etki {cand.defaultImpact}</div>
            <div className="small"><strong>RAG sorgusu:</strong> {cand.ragQuery}</div>
            <h3>Getirilen kaynaklar ({hits.length})</h3>
            {hits.length === 0 && <span className="muted small">Kaynak yok.</span>}
            {hits.map((h) => {
              const k = retrieval.chunks?.[h.id];
              return (
                <div key={h.id} className="stack" style={{ gap: 2, borderTop: '1px solid var(--line-2)', paddingTop: 8 }}>
                  <div className="row between"><strong className="small">{h.id}</strong><span className="pill gray">skor {h.score}</span></div>
                  <span className="small">{k?.title}</span>
                  <span className="small muted">{SOURCE_LABEL[k?.source ?? ''] ?? k?.source}{matchedBy(h) ? ` · ${matchedBy(h)}` : ''}</span>
                  {k?.mitigation && <span className="small">Önlem: {k.mitigation}</span>}
                </div>
              );
            })}
          </div>
        </div>
      </div>
    </div>
  );
}
