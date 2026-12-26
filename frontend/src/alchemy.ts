import type { Preview } from './types'

export type Nature = '寒' | '平' | '热'
export interface Herb {
  main: string
  assistant: string
  nature: Nature
  power: number
}
export interface Dose {
  itemCode: string
  quantity: number
}
export type Role = 'main' | 'assistant' | 'guide'
export type Extra = 'main2' | 'assistant2'
export type Formula = Record<Role, Dose> & Partial<Record<Extra, Dose>>
export interface FormulaCard {
  kind: string
  standard: Formula
  saved?: Formula
}
export interface Alchemy {
  herbs: Record<string, Herb>
  furnace: { name: string; capacity: number; mainSlots: number; assistantSlots: number }
  formulas: Record<string, FormulaCard>
  guardRounds: number
  guardLimit: number
  guardShield: number
}
export interface Strength {
  effect: string
  required: number
  actual: number
}
export interface Analysis extends Record<Role, Strength> {
  formula: Formula
  fixed: Record<string, number>
  heat: number
  units: number
  excess: number
  valid: boolean
  issues: string[]
  lockedGuide: boolean
}
export interface FormulaPreview extends Preview {
  inputs: Record<string, number>
  alchemy: Analysis
  recommended?: boolean
}
export interface PillPreview {
  available: boolean
  reason: string
  maxUsable: string
  effect: string
  changes: { label: string; before: string; after: string }[]
}

export const roles = ['main', 'assistant', 'guide'] as const
export const positions = ['main', 'main2', 'assistant', 'assistant2', 'guide'] as const
export const roleLabel = { main: '主药', main2: '主药二', assistant: '辅药', assistant2: '辅药二', guide: '药引' }
export const roleFor = (slot: keyof Formula): Role => slot === 'main2' ? 'main' : slot === 'assistant2' ? 'assistant' : slot

// PostgreSQL 的 JSONB 不保留属性顺序，配方的比较只看对应药格。
export function formulaKey(formula?: Formula) {
  return formula && JSON.stringify(positions.map(slot => {
    const dose = formula[slot]
    return dose && [dose.itemCode, dose.quantity]
  }))
}

export function describeFormula(formula: Formula) {
  return positions.flatMap(slot => {
    const dose = formula[slot]
    return dose ? [roleLabel[slot] + ' ' + dose.itemCode + ' ×' + dose.quantity] : []
  }).join(' · ')
}

export function copyFormula(formula: Formula): Formula {
  const copy = { ...formula }
  for (const slot of positions) {
    const dose = formula[slot]
    if (dose) copy[slot] = { ...dose }
  }
  return copy
}
