import { useState } from 'react';
import ErrorNotice from '../ErrorNotice';
import { LEVEL_LABEL, STRIDE_LABEL, levelClass } from '../../lib/labels';
import { useUnsaved } from '../../lib/unsaved';
import type { Methodology } from './types';

const LEVELS = ['LOW', 'MEDIUM', 'HIGH', 'CRITICAL'];
const SCORES = [1, 2, 3, 4, 5];

type Draft = Pick<Methodology, 'description' | 'levels' | 'strideDefaults'>;

const pick = (m: Methodology): Draft => ({
  description: m.description,
  levels: LEVELS.map((id) => m.levels.find((l) => l.id === id)!),
  strideDefaults: m.strideDefaults,
});

export default function MethodologyEditor({ methodology, canEdit, onSave }: {
  methodology: Methodology; canEdit: boolean; onSave: (d: Draft) => Promise<void>;
}) {
  const [saved] = useState(() => pick(methodology));
  const [d, setD] = useState(saved);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const dirty = JSON.stringify(d) !== JSON.stringify(saved);
  const release = useUnsaved(dirty);

  /** Üst sınır değişince bir sonraki seviyenin alt sınırı kendiliğinden kayar; aralıkta boşluk kalmaz. */
  function setMax(index: number, max: number) {
    setD({ ...d, levels: d.levels.map((l, i) => (i === index ? { ...l, max } : i === index + 1 ? { ...l, min: max + 1 } : l)) });
  }

  const setDefault = (stride: string, key: 'likelihood' | 'impact', v: number) =>
    setD({ ...d, strideDefaults: { ...d.strideDefaults, [stride]: { ...d.strideDefaults[stride], [key]: v } } });

  const levelOf = (score: number) => d.levels.find((l) => score >= l.min && score <= l.max)?.id;

  async function save() {
    setBusy(true);
    setError(null);
    try {
      await onSave(d);
      release();
    } catch (e) {
      setError((e as Error).message);
      setBusy(false);
    }
  }

  return (
    <>
      <section className="card stack">
        <h2 style={{ margin: 0 }}>Risk seviyeleri</h2>
        <span className="small muted">Skor = olasılık × etki (1–25). Her seviyenin üst sınırını belirleyin; alt sınırlar buna göre ayarlanır.</span>
        <div className="split">
          <div className="grow stack">
            {d.levels.map((l, i) => (
              <div key={l.id} className="level-row">
                <span><span className={levelClass(l.id)}>{LEVEL_LABEL[l.id]}</span></span>
                <span className="muted">{l.min} –</span>
                <input type="number" aria-label={`${LEVEL_LABEL[l.id]} en yüksek skor`} min={1} max={25}
                  value={Number.isNaN(l.max) ? '' : l.max} disabled={!canEdit || l.id === 'CRITICAL'} onChange={(e) => setMax(i, e.target.valueAsNumber)} />
              </div>
            ))}
          </div>
          <div className="side-panel">
            <div className="matrix" role="img" aria-label="Olasılık ve etkiye göre risk seviyesi matrisi">
              {[5, 4, 3, 2, 1].map((p) => [
                <div key={`a${p}`} className="ax">Olas. {p}</div>,
                ...SCORES.map((e) => <div key={`${p}-${e}`} className={`cell level ${levelOf(p * e) ?? ''}`} title={LEVEL_LABEL[levelOf(p * e) ?? ''] ?? 'Tanımsız'}>{p * e}</div>),
              ])}
              <div />{SCORES.map((e) => <div key={e} className="ax">Etki {e}</div>)}
            </div>
          </div>
        </div>
      </section>
      <section className="card flush">
        <div className="card-head"><div><h2 style={{ margin: 0 }}>STRIDE varsayılanları</h2><span className="small muted">Bir kuraldan gelmeyen (manuel veya yapay zekâ ek önerisi) tehditlerde başlangıç değeri.</span></div></div>
        <div className="scroll-x">
          <table className="tbl">
            <thead><tr><th>STRIDE kategorisi</th><th>Olasılık</th><th>Etki</th></tr></thead>
            <tbody>
              {Object.keys(STRIDE_LABEL).map((s) => (
                <tr key={s}><td>{STRIDE_LABEL[s]}</td>
                  {(['likelihood', 'impact'] as const).map((k) => (
                    <td key={k}><select aria-label={`${STRIDE_LABEL[s]} ${k === 'likelihood' ? 'olasılık' : 'etki'}`} disabled={!canEdit} value={d.strideDefaults[s][k]} onChange={(e) => setDefault(s, k, Number(e.target.value))}>
                      {SCORES.map((n) => <option key={n} value={n}>{n}</option>)}
                    </select></td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
      <section className="card stack">
        <label className="field">Metodoloji açıklaması
          <textarea rows={3} disabled={!canEdit} value={d.description} onChange={(e) => setD({ ...d, description: e.target.value })} />
        </label>
        <ErrorNotice message={error} />
        {canEdit && (
          <div className="row">
            <button className="btn primary" onClick={save} disabled={!dirty || busy}>{busy ? 'Kaydediliyor…' : 'Metodolojiyi kaydet'}</button>
            {dirty && <button className="btn" onClick={() => setD(saved)} disabled={busy}>Değişiklikleri geri al</button>}
          </div>
        )}
      </section>
    </>
  );
}
