export interface Session {
  authenticated: boolean
  account: string | null
  csrfToken: string
  expiresAtMs: number
}
export interface Recovery {
  recoveryCode: string
  account?: string
}
export interface Attributes {
  combatPower?: number
  gearPower?: number
  exploreSpeed?: number
  sets?: Record<string, number>
  secretPeriods?: Record<string, number>
  hp: number
  maxHp: number
  qi: number
  maxQi: number
  attack: number
  defense: number
  attackIntervalMs: number
  critChancePpm: number
  critMultiplierPpm: number
  dodgePpm: number
  cultivation: string
  requiredCultivation: string
  reserve: string
  cultivationPerMinute: string
  growth?: Growth
}
export interface Growth {
  power: string
  toxicity: string
  powerCap: number
  powerPerPill: number
  toxicityPerPill: number
  toxicityLimit: number
  meridianPpm: number
  methodBonusPpm: number
  powerBonusPpm: number
  factorPpm: number
  refinePerMinute: string
  plateau: boolean
  storing: boolean
}
export type ActivityType = 'CULTIVATION' | 'GATHERING' | 'CRAFTING' | 'STUDY' | 'HUNTING' | 'SECRET' | 'TRADE'
export interface Secret {
  pages?: HuntRound['pages']
  area: string
  layer: string
  setName?: string
  targetRealm?: string
  recommendedPower?: number
  effectivePower?: number
  efficiencyPpm?: number
  minimumPower?: number
  gear?: string
  gearChancePpm?: number
  gearPity?: number
  gearMisses?: number
  essence?: number
  lockReason?: string
  enemy: string
  requirement: string
  periodMs: number
  costCenti: number
  material: string
  required: number
  reward: string
  chancePpm: number
  misses: number
  pity: number
}
export interface Tempering {
  stat: 'attack' | 'defense' | 'maxHp' | 'maxQi'
  value: number
  limit: number
  used: number
}
export interface Target {
  type: ActivityType
  targetCode: string | null
  formula?: import('./alchemy').Formula
}
interface ProductionFields {
  itemCode?: string
  remainingPills?: number
  difficultyTier?: number
  skillTier?: number
  tierSpeedPpm?: number
  skillXpPpm?: number
}
export interface Option extends Target, ProductionFields {
  duelSummary?: import('./duel').DuelSummary
  toolUpgrade?: {
    current: string
    currentTier: number
    maxTier: number
    requiredLevel: number
    speedPpm: number
    successPpm: number
  }
  secret?: Secret
  actualPeriodMs?: number
  successPpm?: number
  maxRounds?: string | null
  effect?: string
  category?: string
  slot?: string
  tier?: number
  minStageIndex?: number
  skill: string
  level: number
  periodMs: number
  inputs: Record<string, number>
  quantity: number
  rareItem: string | null
  unlocked: boolean
}
export interface HuntRound {
  afterGuard?: { guardedRounds: number; periodMs: number; costCenti: number }
  duel?: import('./duel').DuelReport | null
  methodCode?: string
  skillCode?: string
  extraSkills?: string[]
  practicePpm?: number
  pages?: Record<string, { interval: number; chancePpm: number }>
  periodMs: number
  costCenti: number
  rewardPpm: number
  drops: Record<string, number>
  extraHidePpm: number
}
export interface Combat {
  enemyHp: number
  enemyQi: number
  playerNextAtMs: number
  enemyNextAtMs: number
  respawnAtMs: number | null
  kills: string
}
export interface Settings {
  hpThresholdPct: number
  qiThresholdPct: number
  stopOnMissing: boolean
  skillReadyAtMs: number | null
  medicineReadyAtMs: number | null
}
export interface BattleEvent {
  seq: string
  atMs: number
  text: string
}
export type Gains = Record<string, string>
export interface Activity extends Target {
  inputs?: Record<string, number>
  maxRounds?: string
  activityId: string
  startedAtMs: number
  progressPpm: number
  periodMs: number
  roundNo: string
  gains: Gains
  huntRound?: HuntRound | null
  combat: Combat | null
}
export interface Level {
  level: number
  xp: string
  requiredXp: string
}
export interface Art extends Level {
  effectPpm: number
  nextEffectPpm: number
  cost: number
  cooldownMs: number
}
export interface Item {
  setName?: string | null
  stackId: string
  itemCode: string
  name: string
  category: string
  quantity: string
  slot: string | null
  equipSlot: string | null
  quality: string | null
  stat: string | null
  value: number
  tier: number
  speedPpm: number
  successPpm: number
}
export type InsightStat = 'cultivation' | 'attack' | 'defense' | 'maxHp' | 'speedPpm' | 'coreBonusPpm' | 'practicePpm'
export interface Method {
  combatArt?: import('./duel').CombatArt
  slot?: string
  effects?: Record<string, number>
  source?: string
  kills?: number
  insight?: { stat: InsightStat; bonusPpm: number; active: boolean }
  inheritance?: { ratioPpm: number; totalXp: string; level: number; xp: string; requiredXp: string }
  hunt?: HuntRound | null
  grade: string
  element: string
  style: string
  passive: string
  learned: boolean
  available: boolean
  stage: string
  stageMet: boolean
  prerequisite: string
  requiredLevel: number
  ownedLevel: number
  requiredKills: number
  materials: Material[]
  effectPpm: number
  nextEffectPpm: number
  bonuses: Record<string, number>
  nextBonuses: Record<string, number>
  after: Attributes | null
  skill: Pick<Art, 'effectPpm' | 'cost' | 'cooldownMs'>
}
export interface Snapshot {
  alchemy?: import('./alchemy').Alchemy
  lastBattle?: import('./duel').CompletedBattle
  book?: import('./pages/CollectionBook.vue').BookView
  commerce?: import('./pages/Commerce.vue').CommerceView
  market?: import('./pages/Market.vue').MarketView
  garden?: import('./pages/Garden.vue').GardenView
  tempering?: Record<string, Tempering>
  studyBoostMs?: string
  studyXpPerMinute?: string
  insights?: Partial<Record<InsightStat, number>>
  slotEnhancements?: Record<string, number>
  hunt?: HuntRound | null
  supplyCenti?: number
  pillCenti?: number
  methodCatalog?: Record<string, Method>
  wolfKills?: string
  characterId: string
  worldCode: string
  name: string
  stateVersion: string
  settledAtMs: number
  testSpeedPpm?: number
  realm: string
  stage: string
  attributes: Attributes
  talents: Record<string, number>
  equippedMethod: string
  equippedSkill: string
  equippedSkills?: Record<string, string>
  skillCaps?: Record<string, number>
  tools: string[]
  activity: Activity | null
  defaultActivity: Target | null
  availableActivities: Option[]
  skills: Record<string, Level>
  masteries: Record<string, Level>
  arts: Record<string, Art>
  inventory: Item[]
  reserveCap: string
  failures: number
  buffUntilMs: number | null
  stopReason: string | null
  combatSettings: Settings
  monster: {
    name: string
    map: string
    hp: number
    qi: number
    attack: number
    defense: number
    attackIntervalMs: number
    drops: Record<string, number>
  }
}
export type Scope = 'offline' | 'current' | 'today'
export interface Report {
  scope: Scope
  fromMs: number
  toMs: number
  totals: Gains
  segments: Array<
    Target & { activityId: string; fromMs: number; toMs: number; stopReason: string | null; gains: Gains }
  >
}
export interface Material {
  itemCode: string
  required: string
  owned: string
  shortage: string
}
export interface Inventory {
  items: Item[]
  total: number
  page: number
  size: number
}
export interface DismantleItem {
  stackId: string
  quantity: string
}
export interface EquipmentPreview {
  huntChanges?: Record<string, { before: import('./duel').DuelSummary; after: import('./duel').DuelSummary }>
  stackId: string
  slot: string
  before: Attributes
  after: Attributes
  returns: Gains
}
export interface ImprovementPreview extends EquipmentPreview {
  quality: string
  nextQuality: string
  level: number
  nextLevel: number
  requiredLevel: number
  value: number
  nextValue: number
  available: boolean
  reason: string
  material: Material
}
export interface Preview extends Target, ProductionFields {
  battle?: import('./duel').BattlePreview
  secret?: Secret
  masteryRewards?: { level: number; effect: string }[]
  masterySpeedPpm?: number
  baseQuantity?: number
  maxOutput?: number
  qualityDetails?: Record<string, { value: number; essence?: number }>
  monster?: Pick<Snapshot['monster'], 'name' | 'map' | 'attack' | 'drops'>
  hunt?: HuntRound
  methodHunts?: Record<string, HuntRound>
  available: boolean
  reason: string
  periodMs: number
  missing: Material[]
  maxRounds: string | null
  successPpm: number
  extraPpm: number
  rarePpm: number
  savingPpm: number
  qualityPpm: Record<string, number>
  nextReward: string
  effect: string
}
export interface Updated {
  snapshot: Snapshot
}
export interface Breakthrough extends Updated {
  crystal?: string
  attemptId: string | null
  targetRealm: string
  pillCode: string | null
  successPpm: number
  loss: string
  requiredCultivation: string
  missing: Material[]
  available: boolean
  reason: string
  basePpm: number
  pillPpm: number
  pityPpm: number
  materials: Material[]
}
export interface Result extends Updated {
  crystal?: string
  success: boolean
  loss: string
  restored: string
  nextSuccessPpm: number
}
export interface Sync extends Updated {
  events: BattleEvent[]
  resetEvents: boolean
  eventSeq: string
  offline: Report | null
  gains: Gains
  stopReason: string | null
}
export interface Failure {
  fields?: Record<string, string>
  missing?: Material[]
  maxUsable?: string
  snapshot?: Snapshot
}
export interface Settling {
  settledAtMs: number
  targetAtMs: number
  stateVersion: string
}
export interface Envelope<T> {
  code: string
  message: string
  data: T
  serverTimeMs: number
  traceId: string
}
