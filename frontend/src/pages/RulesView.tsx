import { useEffect, useState } from 'react';
import { api } from '../api/client';
import BulkImport from '../components/rules/BulkImport';
import { ConditionView } from '../components/rules/Conditions';
import MethodologyEditor from '../components/rules/MethodologyEditor';
import { RiskRuleForm, ThreatRuleForm } from '../components/rules/RuleForms';
import { APPLIES_LABEL, RISK_OP_LABEL, templateText } from '../components/rules/types';
import type { RiskRule, RuleKind, RuleSection, RulesData, ThreatRule } from '../components/rules/types';
import ErrorNotice from '../components/ErrorNotice';
import { STRIDE_LABEL } from '../lib/labels';
import { confirmDiscard } from '../lib/unsaved';

const TABS = [
  { id: 'threat', label: 'Aday tehdit kuralları' },
  { id: 'risk', label: 'Risk kuralları' },
  { id: 'methodology', label: 'Risk metodolojisi' },
  { id: 'bulk', label: 'Toplu yükleme' },
] as const;

type Tab = (typeof TABS)[number]['id'];
type Editing = { isNew: boolean; rule: ThreatRule | RiskRule } | null;

/** Kurallar ve risk metodolojisinin yönetimi: kayıt ekleme, güncelleme, silme ve Excel ile toplu yükleme. */
export default function RulesView() {
  const [data, setData] = useState<RulesData | null>(null);
  const [tab, setTab] = useState<Tab>('threat');
  const [editing, setEditing] = useState<Editing>(null);
  const [query, setQuery] = useState('');
  const [msg, setMsg] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  // Sunucudan yeni veri gelince metodoloji formu baştan kurulur
  const [revision, setRevision] = useState(0);

  useEffect(() => {
    api.rules().then(setData).catch((e) => setError((e as Error).message));
  }, []);

  function accept(next: RulesData, message: string) {
    setData(next);
    setRevision((r) => r + 1);
    setEditing(null);
    setError(null);
    setMsg(message);
    window.dispatchEvent(new Event('tm-meta-refresh'));
  }

  async function act(action: () => Promise<RulesData>, message: string) {
    setMsg(null);
    setError(null);
    try {
      accept(await action(), message);
    } catch (e) {
      setError((e as Error).message);
    }
  }

  function open(next: Tab) {
    if (next === tab && !editing) return;
    if (!confirmDiscard()) return;
    setTab(next);
    setEditing(null);
    setQuery('');
    setMsg(null);
    setError(null);
  }

  if (!data) return error ? <ErrorNotice message={error} /> : <div className="muted">Yükleniyor…</div>;
  const { catalog, canEdit } = data;

  function edit(rule: ThreatRule | RiskRule, isNew = false) {
    setMsg(null);
    setError(null);
    setEditing({ rule, isNew });
  }

  async function save(kind: RuleKind, rule: ThreatRule | RiskRule) {
    const isNew = editing!.isNew;
    const next = isNew ? await api.createRule(kind, rule) : await api.updateRule(kind, editing!.rule.id, rule);
    accept(next, `${rule.id} ${isNew ? 'eklendi' : 'güncellendi'}. Yeni incelemeler güncel kuralları kullanır.`);
  }

  function remove(kind: RuleKind, id: string) {
    if (!window.confirm(`${id} kuralı silinsin mi?`)) return;
    act(() => api.deleteRule(kind, id), `${id} silindi.`);
  }

  function reset(section: RuleSection) {
    if (!window.confirm('Ekrandan yapılan tüm değişiklikler kaldırılıp uygulamayla gelen varsayılanlara dönülecek. Devam edilsin mi?')) return;
    act(() => api.resetRules(section), 'Varsayılanlara dönüldü.');
  }

  const actions = (kind: RuleKind, rule: ThreatRule | RiskRule) => canEdit && (
    <td>
      <div className="stack" style={{ gap: 6 }}>
        <button className="btn small" onClick={() => edit(rule)} aria-label={`${rule.id} düzenle`}>Düzenle</button>
        <button className="btn small danger" onClick={() => remove(kind, rule.id)} aria-label={`${rule.id} sil`}>Sil</button>
      </div>
    </td>
  );

  const needle = query.trim().toLocaleLowerCase('tr');
  const matches = (...texts: string[]) => !needle || texts.join(' ').toLocaleLowerCase('tr').includes(needle);
  const threats = data.threatRules.rules.filter((r) => matches(r.id, r.title, r.titleTemplate, STRIDE_LABEL[r.stride]));
  const risks = data.riskRules.rules.filter((r) => matches(r.id, r.description, r.rationale ?? '')).sort((a, b) => a.order - b.order);

  const listHead = (title: string, version: string, section: RuleKind, onAdd: () => void) => (
    <div className="card-head">
      <div>
        <h2 style={{ margin: 0 }}>{title}</h2>
        <span className="small muted">Sürüm {version}</span>
      </div>
      <div className="row">
        <input type="search" placeholder="ID veya metin ara" aria-label="Kurallarda ara" value={query} onChange={(e) => setQuery(e.target.value)} />
        {canEdit && data.customized[section] && <button className="btn" onClick={() => reset(section)}>Varsayılanlara dön</button>}
        {canEdit && <button className="btn primary" onClick={onAdd}>+ Yeni kural</button>}
      </div>
    </div>
  );

  return (
    <>
      <div className="stack" style={{ gap: 4 }}>
        <h1>Kurallar ve risk metodolojisi</h1>
        <span className="muted">Aday tehditleri üreten ve risk skorunu belirleyen kurallar. Değişiklikler kaydedildiği anda yeni değerlendirmelerde kullanılır.</span>
      </div>
      <div className="tabs" role="tablist">
        {TABS.map((t) => (
          <button key={t.id} role="tab" aria-selected={tab === t.id} className={'tab' + (tab === t.id ? ' active' : '')} onClick={() => open(t.id)}>
            {t.label}{t.id === 'threat' ? ` (${data.threatRules.rules.length})` : t.id === 'risk' ? ` (${data.riskRules.rules.length})` : ''}
          </button>
        ))}
      </div>
      <div className="tabpanel" role="tabpanel">
        {!canEdit && <div className="notice info">Kayıtları görüntüleyebilirsiniz; değiştirme yetkiniz yok.</div>}
        {msg && <div className="notice ok" role="status">{msg}</div>}
        <ErrorNotice message={error} />

        {tab === 'threat' && (editing
          ? <ThreatRuleForm key={editing.rule.id} catalog={catalog} rule={editing.rule as ThreatRule} isNew={editing.isNew} onSave={(r) => save('threat', r)} onCancel={() => setEditing(null)} />
          : (
            <section className="card flush">
              {listHead(`Aday tehdit kuralları · ${data.loaded.threatRules} kural`, data.threatRules.version, 'threat', () => edit({
                id: nextId(data.threatRules.rules, 'TR-OZEL-'), enabled: true, appliesTo: 'COMPONENT', stride: 'SPOOFING', title: '', titleTemplate: '',
                descriptionTemplate: '', defaultLikelihood: 3, defaultImpact: 3, tags: [],
              }, true))}
              <div className="scroll-x">
                <table className="tbl rules">
                  <thead><tr><th>ID</th><th>Kural</th><th>STRIDE</th><th>Koşul</th><th title="Olasılık / etki">O / E</th>{canEdit && <th>İşlem</th>}</tr></thead>
                  <tbody>
                    {threats.map((r) => (
                      <tr key={r.id}>
                        <td className="mono nowrap">{r.id}{r.enabled === false && <div><span className="pill gray">Pasif</span></div>}</td>
                        <td className="rule-text"><strong>{r.title}</strong><div className="small muted">{templateText(catalog, r.titleTemplate)}</div></td>
                        <td>{STRIDE_LABEL[r.stride]}<div className="small muted">{APPLIES_LABEL[r.appliesTo]}</div></td>
                        <td className="rule-cond"><ConditionView catalog={catalog} when={r.when} /></td>
                        <td className="nowrap">{r.defaultLikelihood} / {r.defaultImpact}</td>
                        {actions('threat', r)}
                      </tr>
                    ))}
                    {threats.length === 0 && <tr><td colSpan={6} className="muted">Kayıt bulunamadı.</td></tr>}
                  </tbody>
                </table>
              </div>
            </section>
          ))}

        {tab === 'risk' && (editing
          ? <RiskRuleForm key={editing.rule.id} catalog={catalog} rule={editing.rule as RiskRule} isNew={editing.isNew} onSave={(r) => save('risk', r)} onCancel={() => setEditing(null)} />
          : (
            <section className="card flush">
              {listHead('Risk kuralları', data.riskRules.version, 'risk', () => edit({
                id: nextId(data.riskRules.rules, 'RR-'), order: Math.max(0, ...data.riskRules.rules.map((r) => r.order)) + 10, enabled: true,
                description: '', rationale: '', then: { likelihood: { op: 'min', value: 3 } },
              }, true))}
              <div className="scroll-x">
                <table className="tbl rules">
                  <thead><tr><th>ID</th><th>Sıra</th><th>Kural</th><th>Koşul</th><th>Riske etkisi</th>{canEdit && <th>İşlem</th>}</tr></thead>
                  <tbody>
                    {risks.map((r) => (
                      <tr key={r.id}>
                        <td className="mono nowrap">{r.id}{r.enabled === false && <div><span className="pill gray">Pasif</span></div>}</td>
                        <td>{r.order}</td>
                        <td className="rule-text"><strong>{r.description}</strong><div className="small muted">{r.rationale}</div></td>
                        <td className="rule-cond"><ConditionView catalog={catalog} when={r.when} /></td>
                        <td className="nowrap"><Effect rule={r} /></td>
                        {actions('risk', r)}
                      </tr>
                    ))}
                    {risks.length === 0 && <tr><td colSpan={6} className="muted">Kayıt bulunamadı.</td></tr>}
                  </tbody>
                </table>
              </div>
            </section>
          ))}

        {tab === 'methodology' && (
          <>
            <div className="row between">
              <span className="small muted">Sürüm {data.methodology.version}</span>
              {canEdit && data.customized.methodology && <button className="btn" onClick={() => { if (confirmDiscard()) reset('methodology'); }}>Varsayılanlara dön</button>}
            </div>
            <MethodologyEditor key={revision} methodology={data.methodology} canEdit={canEdit}
              onSave={async (d) => accept(await api.saveMethodology(d), 'Risk metodolojisi kaydedildi.')} />
          </>
        )}

        {tab === 'bulk' && <BulkImport canEdit={canEdit} onApplied={async () => accept(await api.rules(), 'Toplu yükleme uygulandı.')} />}
      </div>
    </>
  );
}

function Effect({ rule }: { rule: RiskRule }) {
  return (
    <div className="stack" style={{ gap: 4 }}>
      {(['likelihood', 'impact'] as const).map((side) => {
        const a = rule.then[side];
        if (!a) return null;
        const value = a.op === 'add' && a.value > 0 ? `+${a.value}` : a.value;
        return <span key={side}>{side === 'likelihood' ? 'Olasılık' : 'Etki'}: <span className="muted">{RISK_OP_LABEL[a.op].toLocaleLowerCase('tr')}</span> <b>{value}</b></span>;
      })}
    </div>
  );
}

function nextId(rules: { id: string }[], prefix: string): string {
  const used = rules.filter((r) => r.id.startsWith(prefix)).map((r) => Number(r.id.slice(prefix.length)) || 0);
  return prefix + String(Math.max(0, ...used) + 1).padStart(2, '0');
}
