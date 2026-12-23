import type { Frame, Metric } from './imbalance'
type SquatRep = { timeMs: number; depth: number; adjusted: Partial<Record<Metric, number>> }
export function analyzeSquat(frames: Frame[], options: { width: number; height: number; mirrored?: boolean; minReps?: number }): { ok: boolean; problems: string[]; warnings: string[]; reps: SquatRep[] }
