export type FieldType = 'BOOL' | 'ENUM' | 'LIST' | 'TEXT' | 'NUMBER';
export type Scope = 'COMPONENT' | 'DATA_FLOW' | 'RISK';
export type RuleKind = 'threat' | 'risk';
export type RuleSection = RuleKind | 'methodology';

export interface Option { value: string; label: string }
export interface Field { key: string; label: string; group: string; type: FieldType; options: Option[] | null; scopes: Scope[] }
export interface Operator { name: string; label: string; arity: 'NONE' | 'ONE' | 'MANY'; types: FieldType[] }
export interface Catalog {
  fields: Field[];
  operators: Operator[];
  placeholders: { key: string; label: string; scopes: Scope[] }[];
}

export type Scalar = string | number | boolean;
export type Condition =
  | { all: Condition[] }
  | { any: Condition[] }
  | { not: Condition }
  | { fact: string; op?: string; value?: Scalar | Scalar[] };

export interface ThreatRule {
  id: string; enabled?: boolean; appliesTo: 'COMPONENT' | 'DATA_FLOW'; stride: string; title: string;
  titleTemplate: string; descriptionTemplate?: string; defaultLikelihood: number; defaultImpact: number;
  ragQuery?: string; tags?: string[]; when?: Condition | null;
}

export interface Adjustment { op: string; value: number }
export interface RiskRule {
  id: string; order: number; enabled?: boolean; description: string; rationale?: string; when?: Condition | null;
  then: { likelihood?: Adjustment; impact?: Adjustment };
}

export interface Level { id: string; label: string; min: number; max: number }
export interface Methodology {
  version: string; description: string; levels: Level[];
  strideDefaults: Record<string, { likelihood: number; impact: number }>;
}

export interface RulesData {
  threatRules: { version: string; rules: ThreatRule[] };
  riskRules: { version: string; rules: RiskRule[] };
  methodology: Methodology;
  customized: Record<RuleSection, boolean>;
  catalog: Catalog;
  loaded: { threatRules: number; riskRules: number };
  canEdit: boolean;
}

export interface ImportResult {
  applied: boolean;
  sections: { name: string; added: string[]; updated: string[]; deleted: string[]; unchanged: number }[];
  errors: { sheet: string; row: number | null; message: string }[];
}

export const RISK_OP_LABEL: Record<string, string> = { set: 'Değeri ata', min: 'En az', max: 'En fazla', add: 'Ekle / çıkar' };
export const APPLIES_LABEL = { COMPONENT: 'Bileşen', DATA_FLOW: 'Veri akışı' } as const;

/** "{element.name} …" → "{Öğe adı} …"; sunucu her iki yazımı da kabul eder. */
export const templateText = (catalog: Catalog, template = '') =>
  template.replace(/\{([^{}]+)\}/g, (all, key) => {
    const p = catalog.placeholders.find((x) => x.key === key);
    return p ? `{${p.label}}` : all;
  });
