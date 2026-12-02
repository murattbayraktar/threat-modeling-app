import type { StepStatus, StepView } from '../api/types';

/** 12 sistem adımının kullanıcıya gösterilen dört aşaması. */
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

/** Aşamanın durumu: tamamlanmamış ilk adımınki; hepsi bittiyse DONE. */
export function phaseState(steps: StepView[], stages: readonly string[]): { status: StepStatus; step?: StepView } {
  const own = steps.filter((s) => stages.includes(s.stage));
  const step = own.find((s) => s.status === 'FAILED') ?? own.find((s) => s.status !== 'DONE');
  return { status: step ? step.status : own.length ? 'DONE' : 'PENDING', step };
}
