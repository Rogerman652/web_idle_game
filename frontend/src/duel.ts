import { duration } from './format'

export type BattleCommand = 'SKILL' | 'DEFENSE' | 'MOVE' | 'SECRET' | 'FOCUS' | 'BLOCK'
export type Rotation = BattleCommand[][]
export type Outcome = 'WIN' | 'DEFEAT' | 'LIMIT'
export interface CombatArt {
  element: string
  cost: number
  effect: string
}
export interface BattleAction extends CombatArt {
  code: BattleCommand
  name: string
  limit: number
  available: boolean
}
export interface DuelStep {
  command: BattleCommand | 'NORMAL'
  name: string
  element: string
  spent: string
  affinity: boolean
  chain: boolean
  damage: number
  absorbed: number
  boostPpm: number
  effect: string
  skipped: boolean
}
export interface DuelTurn {
  number: number
  intent: string
  enemyFirst: boolean
  incoming: number
  gathered: string
  pool: string
  left: string
  steps: DuelStep[]
  shield: number
  blocked: number
  taken: number
  restored: number
  enemyRestored: number
  armor: number
  enemyShield: number
  burn: number
  sealed: boolean
  hp: number
  enemyHp: number
}
export interface DuelReport {
  openingShield?: number
  targetCode: string
  enemy: string
  method: string
  style: string
  maxHp: number
  attack: number
  defense: number
  enemyMaxHp: number
  enemyAttack: number
  armor: number
  draw: number
  capacity: number
  maxTurns: number
  rotation: Rotation
  outcome: Outcome
  turnCount: number
  hp: number
  enemyHp: number
  turns: DuelTurn[]
}
export interface DuelSummary {
  intent: string
  outcome: Outcome
  turnCount: number
  periodMs: number
  costCenti: number
}
export interface Battle {
  periodMs: number
  costCenti: number
  duel: DuelReport
}
export interface BattlePreview extends Battle {
  actions: BattleAction[]
  templates: Record<string, Rotation>
  elements: string[]
  chainPpm: number
  custom: boolean
}
export interface CompletedBattle extends Battle {
  atMs: number
}

export const outcomeLabel: Record<Outcome, string> = { WIN: '获胜', DEFEAT: '落败', LIMIT: '超时' }
export const slotLabel: Record<BattleCommand, string> = {
  SKILL: '攻击', DEFENSE: '防御', MOVE: '身法', SECRET: '秘法', FOCUS: '蓄势', BLOCK: '格挡',
}

export function battleTime(ms: number) {
  if (ms <= 0) return '无法获胜'
  return ms < 60000 ? ms / 1000 + ' 秒' : duration(ms)
}

export function tacticName(templates: BattlePreview['templates'], rotation: Rotation) {
  return Object.keys(templates).find(key => JSON.stringify(templates[key]) === JSON.stringify(rotation)) ?? '自排'
}

export function compareQuotes(original: Battle, draft: Battle) {
  if (!original.periodMs || !draft.periodMs) return ''
  const ms = draft.periodMs - original.periodMs
  const cost = draft.costCenti - original.costCenti
  const pace = ms ? (ms < 0 ? '快 ' : '慢 ') + Math.abs(ms) / 1000 + ' 秒' : '耗时相同'
  const supply = cost ? (cost < 0 ? '少用 ' : '多用 ') + Math.abs(cost) / 100 + ' 点补给' : '补给相同'
  return '每轮' + pace + '，' + supply
}
