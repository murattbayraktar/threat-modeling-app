import type { StepStatus, StepView } from '../api/types';

export type Tab = 'documents' | 'model' | 'candidates' | 'threats' | 'report';

/**
 * 12 sistem adımının kullanıcıya gösterilen dokuz kutusu. Her kutu bir ekranı açar.
 * "Önlemler" için ayrı sistem adımı yoktur; önlemler tehdit üretiminde gelir ve risk değerlendirmesiyle birlikte
 * tamamlanır, bu yüzden kutu RISK_ASSESSMENT durumunu izler.
 */
export const STEPS = [
  { no: 1, label: 'Doküman', stages: ['UPLOAD', 'PARSING'], tab: 'documents', hint: 'Yüklenen dokümanların okunması ve metne çevrilmesi.' },
  { no: 2, label: 'Sistem modeli', stages: ['MODEL_EXTRACTION', 'MODEL_VALIDATION', 'MODEL_REVIEW'], tab: 'model', hint: 'Dokümandan mimari modelin çıkarılması, doğrulanması ve analist onayı.' },
  { no: 3, label: 'Bilgi', stages: ['THREAT_CANDIDATES', 'KNOWLEDGE_RETRIEVAL'], tab: 'candidates', hint: 'Kural motoruyla aday tehditler ve her aday için ilgili bilgi kaynaklarının getirilmesi.' },
  { no: 4, label: 'Tehditler', stages: ['THREAT_GENERATION'], tab: 'threats', hint: 'Projeye uyarlanmış tehditlerin ve önlem önerilerinin LLM ile üretilmesi.' },
  { no: 5, label: 'Doğrulama', stages: ['THREAT_VALIDATION'], tab: 'threats', hint: 'Üretilen tehditlerin hedef, kaynak ve tekrar kontrolü.' },
  { no: 6, label: 'Risk', stages: ['RISK_ASSESSMENT'], tab: 'threats', hint: 'Olasılık × etki ile risk puanı ve seviyesi.' },
  { no: 7, label: 'Önlemler', stages: ['RISK_ASSESSMENT'], tab: 'threats', hint: 'Her tehdit için önerilen kontroller (tehdit detayındaki Kontroller sekmesi).' },
  { no: 8, label: 'İnceleme', stages: ['EXPERT_REVIEW'], tab: 'threats', hint: 'Analistin tehditleri kabul / reddetmesi, risk ve önlemleri düzenlemesi.' },
  { no: 9, label: 'Rapor', stages: ['REPORT'], tab: 'report', hint: 'Özet, risk matrisi, tehdit listesi ve aksiyon planı.' },
] as const satisfies readonly { no: number; label: string; stages: readonly string[]; tab: Tab; hint: string }[];

export type StepDef = (typeof STEPS)[number];

/** Kutunun durumu: tamamlanmamış ilk adımınki; hepsi bittiyse DONE. */
export function phaseState(steps: StepView[], stages: readonly string[]): { status: StepStatus; step?: StepView } {
  const own = steps.filter((s) => stages.includes(s.stage));
  const step = own.find((s) => s.status === 'FAILED') ?? own.find((s) => s.status !== 'DONE');
  return { status: step ? step.status : own.length ? 'DONE' : 'PENDING', step };
}

/** Kutu bir önceki kutuların bitmesini bekliyorsa PENDING görünür (aynı aşamayı paylaşan Önlemler kutusu için). */
export function boxStates(steps: StepView[]): { def: StepDef; status: StepStatus; step?: StepView }[] {
  return STEPS.map((def) => ({ def, ...phaseState(steps, def.stages) }));
}

/** Canlı akışın gösterdiği kutu: çalışan > kullanıcı bekleyen > başarısız > son biten. */
export function liveStepNo(states: { def: StepDef; status: StepStatus }[]): number {
  const pick = (f: (s: StepStatus) => boolean) => states.find((x) => f(x.status));
  const hit = pick((s) => s === 'RUNNING' || s === 'WAITING_LLM') ?? pick((s) => s === 'WAITING_USER') ?? pick((s) => s === 'FAILED');
  if (hit) return hit.def.no;
  const done = states.filter((x) => x.status === 'DONE');
  return done.length ? done[done.length - 1].def.no : 1;
}

export function elapsed(steps: StepView[], now: number): string {
  const starts = steps.map((s) => s.startedAt && Date.parse(s.startedAt)).filter((n): n is number => !!n);
  if (!starts.length) return '—';
  const done = steps.every((s) => s.status === 'DONE');
  const ends = steps.map((s) => s.finishedAt && Date.parse(s.finishedAt)).filter((n): n is number => !!n);
  const end = done && ends.length ? Math.max(...ends) : now;
  const sec = Math.max(0, Math.round((end - Math.min(...starts)) / 1000));
  const m = Math.floor(sec / 60);
  return m ? `${m} dk ${String(sec % 60).padStart(2, '0')} sn` : `${sec} sn`;
}

/** İnceleme listesinde gösterilen dört kaba aşama. */
export const PHASES = [
  { id: 'documents', label: 'Doküman', stages: ['UPLOAD', 'PARSING'] },
  { id: 'model', label: 'Mimari model', stages: ['MODEL_EXTRACTION', 'MODEL_VALIDATION', 'MODEL_REVIEW'] },
  { id: 'analysis', label: 'Tehdit analizi', stages: ['THREAT_CANDIDATES', 'KNOWLEDGE_RETRIEVAL', 'THREAT_GENERATION', 'THREAT_VALIDATION', 'RISK_ASSESSMENT'] },
  { id: 'review', label: 'İnceleme ve rapor', stages: ['EXPERT_REVIEW', 'REPORT'] },
] as const;

export function phaseIndex(stage: string): number {
  const i = PHASES.findIndex((p) => (p.stages as readonly string[]).includes(stage));
  return i < 0 ? 0 : i;
}
