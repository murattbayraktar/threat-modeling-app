import { useState } from 'react';
import type { Catalog, Condition, Field, Operator, Scalar, Scope } from './types';

/* ---- Okunur gösterim ---- */

const valueLabel = (field: Field | undefined, v: Scalar) => field?.options?.find((o) => o.value === String(v))?.label ?? String(v);

export function ConditionView({ catalog, when }: { catalog: Catalog; when?: Condition | null }) {
  if (!when) return <span className="muted">Her zaman uygulanır</span>;
  return <ConditionNode catalog={catalog} node={when} />;
}

function ConditionNode({ catalog, node, negated }: { catalog: Catalog; node: Condition; negated?: boolean }) {
  if ('not' in node) return <ConditionNode catalog={catalog} node={node.not} negated={!negated} />;
  const not = negated && <span className="cond-not">DEĞİL</span>;
  if ('all' in node || 'any' in node) {
    const all = 'all' in node;
    const items = all ? node.all : (node as { any: Condition[] }).any;
    if (items.length === 1) return <ConditionNode catalog={catalog} node={items[0]} negated={negated} />;
    return (
      <div className="cond-group">
        <span className="cond-head">{not}{all ? 'Tümü sağlanmalı' : 'En az biri sağlanmalı'}</span>
        <ul>{items.map((c, i) => <li key={i}><ConditionNode catalog={catalog} node={c} /></li>)}</ul>
      </div>
    );
  }
  const field = catalog.fields.find((f) => f.key === node.fact);
  const opName = node.op ?? 'eq';
  const op = catalog.operators.find((o) => o.name === opName);
  const values = node.value === undefined || op?.arity === 'NONE' ? [] : Array.isArray(node.value) ? node.value : [node.value];
  return (
    <span className="cond-line">
      {not}<b>{field?.label ?? node.fact}</b> <span className="muted">{op?.label ?? opName}</span>
      {values.map((v, i) => <span key={i} className="dtag">{valueLabel(field, v)}</span>)}
    </span>
  );
}

/* ---- Düzenleyici ---- */

export type Draft =
  | { type: 'group'; mode: 'all' | 'any'; negated: boolean; items: Draft[] }
  | { type: 'cond'; negated: boolean; fact: string; op: string; value?: Scalar | Scalar[] };

type Group = Extract<Draft, { type: 'group' }>;
type Cond = Extract<Draft, { type: 'cond' }>;

function fromNode(node: Condition, negated = false): Draft {
  if ('not' in node) return fromNode(node.not, !negated);
  if ('all' in node) return { type: 'group', mode: 'all', negated, items: node.all.map((c) => fromNode(c)) };
  if ('any' in node) return { type: 'group', mode: 'any', negated, items: node.any.map((c) => fromNode(c)) };
  return { type: 'cond', negated, fact: node.fact, op: node.op ?? 'eq', value: node.value };
}

export function toDraft(when?: Condition | null): Group {
  if (!when) return { type: 'group', mode: 'all', negated: false, items: [] };
  const d = fromNode(when);
  return d.type === 'group' && !d.negated ? d : { type: 'group', mode: 'all', negated: false, items: [d] };
}

function toNode(d: Draft): Condition {
  let node: Condition;
  if (d.type === 'cond') {
    node = d.value === undefined ? { fact: d.fact, op: d.op } : { fact: d.fact, op: d.op, value: d.value };
  } else {
    const items = d.items.map(toNode);
    node = items.length === 1 ? items[0] : d.mode === 'all' ? { all: items } : { any: items };
    if (items.length === 0) node = d.mode === 'all' ? { all: [] } : { any: [] };
  }
  return d.negated ? { not: node } : node;
}

export const fromDraft = (root: Group): Condition | null => (root.items.length === 0 ? null : toNode(root));

const operatorsFor = (catalog: Catalog, field?: Field) => catalog.operators.filter((o) => !field || o.types.includes(field.type));

/** Operatör veya alan değişince değeri yeni biçime uyarlar. */
function adapt(field: Field | undefined, op: Operator | undefined, value?: Scalar | Scalar[]): Scalar | Scalar[] | undefined {
  if (!op || op.arity === 'NONE') return undefined;
  const list = value === undefined ? [] : Array.isArray(value) ? value : [value];
  if (op.arity === 'MANY') return list;
  if (list.length) return list[0];
  if (field?.type === 'BOOL') return true;
  return field?.options?.[0]?.value ?? '';
}

function newCondition(catalog: Catalog, scope: Scope): Cond {
  const field = catalog.fields.find((f) => f.scopes.includes(scope))!;
  const op = operatorsFor(catalog, field)[0];
  return { type: 'cond', negated: false, fact: field.key, op: op.name, value: adapt(field, op) };
}

export function ConditionBuilder({ catalog, scope, value, onChange }: { catalog: Catalog; scope: Scope; value: Group; onChange: (g: Group) => void }) {
  return (
    <div className="stack">
      <GroupEditor catalog={catalog} scope={scope} group={value} onChange={onChange} root />
      {value.items.length === 0 && <span className="small muted">Koşul eklenmezse kural her zaman uygulanır.</span>}
    </div>
  );
}

function GroupEditor({ catalog, scope, group, onChange, onRemove, root }: {
  catalog: Catalog; scope: Scope; group: Group; onChange: (g: Group) => void; onRemove?: () => void; root?: boolean;
}) {
  const set = (i: number, d: Draft) => onChange({ ...group, items: group.items.map((x, j) => (j === i ? d : x)) });
  const remove = (i: number) => onChange({ ...group, items: group.items.filter((_, j) => j !== i) });
  const add = (d: Draft) => onChange({ ...group, items: [...group.items, d] });
  return (
    <fieldset className="cond-edit">
      <legend className="sr-only">{root ? 'Koşullar' : 'Koşul grubu'}</legend>
      <div className="row between">
        <div className="row" style={{ gap: 8 }}>
          {!root && <NotToggle on={group.negated} onChange={(negated) => onChange({ ...group, negated })} />}
          <select aria-label="Grup bağlacı" value={group.mode} onChange={(e) => onChange({ ...group, mode: e.target.value as 'all' | 'any' })}>
            <option value="all">Aşağıdakilerin tümü sağlanmalı (VE)</option>
            <option value="any">Aşağıdakilerden en az biri sağlanmalı (VEYA)</option>
          </select>
        </div>
        {onRemove && <button type="button" className="btn small ghost" onClick={onRemove}>Grubu kaldır</button>}
      </div>
      {group.items.map((item, i) => item.type === 'group'
        ? <GroupEditor key={i} catalog={catalog} scope={scope} group={item} onChange={(g) => set(i, g)} onRemove={() => remove(i)} />
        : <ConditionRow key={i} catalog={catalog} scope={scope} cond={item} onChange={(c) => set(i, c)} onRemove={() => remove(i)} />)}
      <div className="row" style={{ gap: 8 }}>
        <button type="button" className="btn small" onClick={() => add(newCondition(catalog, scope))}>+ Koşul ekle</button>
        <button type="button" className="btn small ghost" onClick={() => add({ type: 'group', mode: group.mode === 'all' ? 'any' : 'all', negated: false, items: [newCondition(catalog, scope)] })}>+ Alt grup ekle</button>
      </div>
    </fieldset>
  );
}

function NotToggle({ on, onChange }: { on: boolean; onChange: (v: boolean) => void }) {
  return <button type="button" className={'chip-toggle' + (on ? ' on' : '')} aria-pressed={on} title="Koşulu tersine çevirir" onClick={() => onChange(!on)}>DEĞİL</button>;
}

function ConditionRow({ catalog, scope, cond, onChange, onRemove }: {
  catalog: Catalog; scope: Scope; cond: Cond; onChange: (c: Cond) => void; onRemove: () => void;
}) {
  const field = catalog.fields.find((f) => f.key === cond.fact);
  const available = catalog.fields.filter((f) => f.scopes.includes(scope));
  const groups = [...new Set(available.map((f) => f.group))];
  const ops = operatorsFor(catalog, field);
  const op = catalog.operators.find((o) => o.name === cond.op);

  function changeField(key: string) {
    const next = catalog.fields.find((f) => f.key === key)!;
    const nextOps = operatorsFor(catalog, next);
    const nextOp = nextOps.find((o) => o.name === cond.op) ?? nextOps[0];
    onChange({ ...cond, fact: key, op: nextOp.name, value: adapt(next, nextOp) });
  }

  return (
    <div className="cond-row">
      <NotToggle on={cond.negated} onChange={(negated) => onChange({ ...cond, negated })} />
      <select aria-label="Alan" value={cond.fact} onChange={(e) => changeField(e.target.value)}>
        {!available.some((f) => f.key === cond.fact) && <option value={cond.fact}>{field ? `${field.label} (bu kural türünde kullanılamaz)` : cond.fact}</option>}
        {groups.map((g) => <optgroup key={g} label={g}>{available.filter((f) => f.group === g).map((f) => <option key={f.key} value={f.key}>{f.label}</option>)}</optgroup>)}
      </select>
      <select aria-label="Karşılaştırma" value={cond.op} onChange={(e) => onChange({ ...cond, op: e.target.value, value: adapt(field, catalog.operators.find((o) => o.name === e.target.value), cond.value) })}>
        {ops.map((o) => <option key={o.name} value={o.name}>{o.label}</option>)}
      </select>
      <ValueEditor key={`${cond.fact}-${cond.op}`} field={field} op={op} value={cond.value} onChange={(value) => onChange({ ...cond, value })} />
      <button type="button" className="btn small ghost cond-remove" aria-label="Koşulu kaldır" title="Koşulu kaldır" onClick={onRemove}>✕</button>
    </div>
  );
}

function ValueEditor({ field, op, value, onChange }: { field?: Field; op?: Operator; value?: Scalar | Scalar[]; onChange: (v: Scalar | Scalar[]) => void }) {
  const list = Array.isArray(value) ? value : value === undefined ? [] : [value];
  const [text, setText] = useState(() => list.join(', '));
  if (!op || op.arity === 'NONE') return <span />;
  const parse = (v: string): Scalar => (field?.type === 'BOOL' ? v === 'true' : v);
  if (field?.options && op.arity === 'MANY') {
    return (
      <div className="row" style={{ gap: 6 }} role="group" aria-label="Değerler">
        {field.options.map((o) => {
          const on = list.includes(o.value);
          return <button key={o.value} type="button" className={'chip-toggle' + (on ? ' on' : '')} aria-pressed={on} onClick={() => onChange(on ? list.filter((x) => x !== o.value) : [...list, o.value])}>{o.label}</button>;
        })}
      </div>
    );
  }
  if (field?.options) {
    return <select aria-label="Değer" value={String(value)} onChange={(e) => onChange(parse(e.target.value))}>{field.options.map((o) => <option key={o.value} value={o.value}>{o.label}</option>)}</select>;
  }
  if (op.arity === 'MANY') {
    return <input aria-label="Değerler" placeholder="Virgülle ayırın" value={text} onChange={(e) => { setText(e.target.value); onChange(e.target.value.split(',').map((s) => s.trim()).filter(Boolean)); }} />;
  }
  return (
    <input aria-label="Değer" type={field?.type === 'NUMBER' ? 'number' : 'text'} value={String(value ?? '')}
      placeholder={op.name === 'matches' ? 'ör. ödeme|havale' : 'Değer'}
      onChange={(e) => onChange(field?.type === 'NUMBER' && e.target.value !== '' ? Number(e.target.value) : e.target.value)} />
  );
}
