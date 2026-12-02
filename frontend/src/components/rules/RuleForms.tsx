import { FormEvent, ReactNode, useRef, useState } from 'react';
import ErrorNotice from '../ErrorNotice';
import { STRIDE_LABEL } from '../../lib/labels';
import { confirmDiscard, useUnsaved } from '../../lib/unsaved';
import { ConditionBuilder, fromDraft, toDraft } from './Conditions';
import { APPLIES_LABEL, RISK_OP_LABEL, templateText } from './types';
import type { Catalog, RiskRule, ThreatRule } from './types';

interface FormProps<T> {
  catalog: Catalog;
  rule: T;
  isNew: boolean;
  onSave: (rule: T) => Promise<void>;
  onCancel: () => void;
}

const SCORES = [1, 2, 3, 4, 5];

export function Switch({ checked, onChange, label }: { checked: boolean; onChange: (v: boolean) => void; label: string }) {
  return (
    <label className="switch">
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} />
      <span className="track" aria-hidden="true"><span className="thumb" /></span>{label}
    </label>
  );
}

export function ScoreSelect({ label, value, onChange }: { label: string; value: number; onChange: (v: number) => void }) {
  return (
    <label className="field">{label}
      <select value={value} onChange={(e) => onChange(Number(e.target.value))}>{SCORES.map((n) => <option key={n} value={n}>{n}</option>)}</select>
    </label>
  );
}

function FormShell({ title, dirty, onSubmit, onCancel, children }: {
  title: string; dirty: boolean; onSubmit: () => Promise<void>; onCancel: () => void; children: ReactNode;
}) {
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const release = useUnsaved(dirty);

  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await onSubmit();
      release();
    } catch (err) {
      setError((err as Error).message);
      setBusy(false);
    }
  }

  return (
    <form className="card stack rule-form" onSubmit={submit}>
      <h2 style={{ margin: 0 }}>{title}</h2>
      {children}
      <ErrorNotice message={error} />
      <div className="row step-foot">
        <button className="btn primary" type="submit" disabled={busy}>{busy ? 'Kaydediliyor…' : 'Kaydet'}</button>
        <button className="btn" type="button" disabled={busy} onClick={() => { if (confirmDiscard()) onCancel(); }}>Vazgeç</button>
      </div>
    </form>
  );
}

function TemplateField({ label, hint, value, onChange, catalog, scope, multiline }: {
  label: string; hint: string; value: string; onChange: (v: string) => void; catalog: Catalog; scope: 'COMPONENT' | 'DATA_FLOW'; multiline?: boolean;
}) {
  const ref = useRef<HTMLInputElement & HTMLTextAreaElement>(null);
  function insert(text: string) {
    const el = ref.current;
    const start = el?.selectionStart ?? value.length;
    const end = el?.selectionEnd ?? value.length;
    onChange(value.slice(0, start) + text + value.slice(end));
    requestAnimationFrame(() => { el?.focus(); el?.setSelectionRange(start + text.length, start + text.length); });
  }
  const props = { ref, value, onChange: (e: { target: { value: string } }) => onChange(e.target.value), 'aria-label': label };
  return (
    <div className="stack full" style={{ gap: 6 }}>
      <span className="field-label" style={{ margin: 0 }}>{label}</span>
      {multiline ? <textarea rows={3} {...props} /> : <input {...props} />}
      <div className="row" style={{ gap: 6 }}>
        <span className="field-hint">{hint} Ekle:</span>
        {catalog.placeholders.filter((p) => p.scopes.includes(scope)).map((p) => <button key={p.key} type="button" className="chip-toggle" onClick={() => insert(`{${p.label}}`)}>+ {p.label}</button>)}
      </div>
    </div>
  );
}

export function ThreatRuleForm({ catalog, rule, isNew, onSave, onCancel }: FormProps<ThreatRule>) {
  const initial = () => ({
    ...rule,
    enabled: rule.enabled ?? true,
    titleTemplate: templateText(catalog, rule.titleTemplate),
    descriptionTemplate: templateText(catalog, rule.descriptionTemplate),
    ragQuery: rule.ragQuery ?? '',
    tagText: (rule.tags ?? []).join(', '),
    draft: toDraft(rule.when),
  });
  const [start] = useState(initial);
  const [f, setF] = useState(start);
  const set = (patch: Partial<typeof f>) => setF((prev) => ({ ...prev, ...patch }));

  function submit() {
    const { draft, tagText, ...rest } = f;
    return onSave({ ...rest, tags: tagText.split(',').map((t) => t.trim()).filter(Boolean), when: fromDraft(draft) });
  }

  return (
    <FormShell title={isNew ? 'Yeni aday tehdit kuralı' : `Kuralı düzenle · ${rule.id}`} dirty={JSON.stringify(f) !== JSON.stringify(start)} onSubmit={submit} onCancel={onCancel}>
      <Switch checked={f.enabled} onChange={(enabled) => set({ enabled })} label="Kural etkin" />
      <div className="form-grid three">
        <label className="field">Kural ID
          <input required maxLength={40} value={f.id} disabled={!isNew} onChange={(e) => set({ id: e.target.value })} />
        </label>
        <label className="field">Uygulandığı
          <select value={f.appliesTo} onChange={(e) => set({ appliesTo: e.target.value as ThreatRule['appliesTo'] })}>
            {Object.entries(APPLIES_LABEL).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </select>
        </label>
        <label className="field">STRIDE kategorisi
          <select value={f.stride} onChange={(e) => set({ stride: e.target.value })}>
            {Object.entries(STRIDE_LABEL).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
          </select>
        </label>
      </div>
      <label className="field">Kural başlığı
        <input required value={f.title} onChange={(e) => set({ title: e.target.value })} />
      </label>
      <TemplateField catalog={catalog} scope={f.appliesTo} label="Tehdit başlığı" hint="Süslü parantezli alanlar modeldeki adlarla doldurulur." value={f.titleTemplate} onChange={(titleTemplate) => set({ titleTemplate })} />
      <TemplateField catalog={catalog} scope={f.appliesTo} multiline label="Tehdit açıklaması" hint="İncelemede tehdidin açıklaması olur." value={f.descriptionTemplate} onChange={(descriptionTemplate) => set({ descriptionTemplate })} />
      <div className="stack" style={{ gap: 6 }}>
        <h3 style={{ margin: 0 }}>Hangi durumda uygulansın?</h3>
        <ConditionBuilder catalog={catalog} scope={f.appliesTo} value={f.draft} onChange={(draft) => set({ draft })} />
      </div>
      <div className="form-grid two">
        <ScoreSelect label="Varsayılan olasılık (1–5)" value={f.defaultLikelihood} onChange={(defaultLikelihood) => set({ defaultLikelihood })} />
        <ScoreSelect label="Varsayılan etki (1–5)" value={f.defaultImpact} onChange={(defaultImpact) => set({ defaultImpact })} />
        <label className="field">Bilgi tabanı arama ifadesi
          <input value={f.ragQuery} onChange={(e) => set({ ragQuery: e.target.value })} />
          <span className="field-hint">Bu tehdit için kaynak ararken kullanılan anahtar kelimeler.</span>
        </label>
        <label className="field">Etiketler
          <input value={f.tagText} onChange={(e) => set({ tagText: e.target.value })} />
          <span className="field-hint">Virgülle ayırın, ör. owasp:A03, cwe:89</span>
        </label>
      </div>
    </FormShell>
  );
}

export function RiskRuleForm({ catalog, rule, isNew, onSave, onCancel }: FormProps<RiskRule>) {
  const [start] = useState(() => ({ ...rule, enabled: rule.enabled ?? true, rationale: rule.rationale ?? '', draft: toDraft(rule.when) }));
  const [f, setF] = useState(start);
  const set = (patch: Partial<typeof f>) => setF((prev) => ({ ...prev, ...patch }));

  function setEffect(side: 'likelihood' | 'impact', op: string, value?: number) {
    const then = { ...f.then };
    if (!op) delete then[side];
    else {
      let v = value ?? then[side]?.value ?? 3;
      if (op === 'add') v = then[side]?.op === 'add' || value !== undefined ? v : 1;
      else v = Math.min(5, Math.max(1, v));
      then[side] = { op, value: v };
    }
    set({ then });
  }

  function submit() {
    const { draft, ...rest } = f;
    return onSave({ ...rest, when: fromDraft(draft) });
  }

  return (
    <FormShell title={isNew ? 'Yeni risk kuralı' : `Risk kuralını düzenle · ${rule.id}`} dirty={JSON.stringify(f) !== JSON.stringify(start)} onSubmit={submit} onCancel={onCancel}>
      <Switch checked={f.enabled} onChange={(enabled) => set({ enabled })} label="Kural etkin" />
      <div className="form-grid two">
        <label className="field">Kural ID
          <input required maxLength={40} value={f.id} disabled={!isNew} onChange={(e) => set({ id: e.target.value })} />
        </label>
        <label className="field">Uygulanma sırası
          <input required type="number" min={0} value={Number.isNaN(f.order) ? '' : f.order} onChange={(e) => set({ order: e.target.valueAsNumber })} />
          <span className="field-hint">Küçük numaralı kural önce uygulanır.</span>
        </label>
      </div>
      <label className="field">Açıklama
        <input required value={f.description} onChange={(e) => set({ description: e.target.value })} />
      </label>
      <label className="field">Gerekçe
        <textarea rows={2} value={f.rationale} onChange={(e) => set({ rationale: e.target.value })} />
        <span className="field-hint">Tehdit detayındaki risk hesabı izinde gösterilir.</span>
      </label>
      <div className="stack" style={{ gap: 6 }}>
        <h3 style={{ margin: 0 }}>Hangi durumda uygulansın?</h3>
        <ConditionBuilder catalog={catalog} scope="RISK" value={f.draft} onChange={(draft) => set({ draft })} />
      </div>
      <div className="stack" style={{ gap: 6 }}>
        <h3 style={{ margin: 0 }}>Riske etkisi</h3>
        {(['likelihood', 'impact'] as const).map((side) => {
          const a = f.then[side];
          const name = side === 'likelihood' ? 'Olasılık' : 'Etki';
          return (
            <div key={side} className="effect-row">
              <span>{name}</span>
              <select aria-label={`${name} işlemi`} value={a?.op ?? ''} onChange={(e) => setEffect(side, e.target.value)}>
                <option value="">Değiştirme</option>
                {Object.entries(RISK_OP_LABEL).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
              </select>
              {a && (
                <select aria-label={`${name} değeri`} value={a.value} onChange={(e) => setEffect(side, a.op, Number(e.target.value))}>
                  {(a.op === 'add' ? [-4, -3, -2, -1, 1, 2, 3, 4] : SCORES).map((n) => <option key={n} value={n}>{n > 0 && a.op === 'add' ? `+${n}` : n}</option>)}
                </select>
              )}
            </div>
          );
        })}
      </div>
    </FormShell>
  );
}
