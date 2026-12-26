import type { ActivityType, Target, Item, Attributes, EquipmentPreview } from './types'

export function battleSlots(levels?: Record<string, number>) {
  return levels && '项链' in levels
    ? ['武器', '头盔', '护甲', '战靴', '戒指', '项链'] : ['武器', '护甲', '饰品']
}

export function equipmentChanges(p: EquipmentPreview) {
  const labels: Partial<Record<keyof Attributes, string>> = {
    combatPower: '综合战力',
    exploreSpeed: '探索提速（%）',
    maxHp: '生命上限',
    maxQi: '斗气上限',
    attack: '攻击',
    defense: '防御',
  }
  return (Object.keys(labels) as (keyof Attributes)[])
    .filter((k) => p.before[k] !== p.after[k])
    .map((k) => labels[k] + ' ' + p.before[k] + ' → ' + p.after[k]).join('，')
}

export const names: Record<ActivityType, string> = {
  CULTIVATION: '修炼',
  GATHERING: '采集',
  CRAFTING: '制造',
  STUDY: '参悟',
  HUNTING: '狩猎',
  SECRET: '探索',
  TRADE: '商队贸易',
}
export const same = (a: Target | null, b: Target | null) =>
  a?.type === b?.type && a?.targetCode === b?.targetCode
export const label = (t: Target | null) =>
  t ? [names[t.type], t.targetCode, t.formula && '自配'].filter(Boolean).join(' · ') : '空闲'
export const target = (t: Target): Target => ({ type: t.type, targetCode: t.targetCode })
export const percent = (ppm: number) => Number((ppm / 10000).toFixed(4)) + '%'
export const time = (ms: number) =>
  new Date(ms).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false })
export function duration(ms: number) {
  const seconds = Math.max(0, Math.floor(ms / 1000))
  return [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
    .map((n) => String(n).padStart(2, '0'))
    .join(':')
}
export function owned(items: Item[], code: string) {
  return items
    .filter((i) => i.itemCode === code && !i.slot)
    .reduce((n, i) => n + BigInt(i.quantity), 0n)
    .toString()
}
export function validate(key: string, value: string) {
  const len = [...value].length
  if (key === 'account' && !/^[A-Za-z0-9_]{4,24}$/.test(value)) return '请输入 4～24 位英文字母、数字或下划线'
  if ((key === 'password' || key === 'newPassword') && (len < 12 || len > 64))
    return '密码为 12～64 个字符，保留空格和大小写'
  if (key === 'name' && (len < 2 || len > 12 || !/^[\p{Script=Han}A-Za-z0-9]+$/u.test(value)))
    return '请使用 2～12 个汉字、英文字母或数字'
  if (!value) return '请填写此项'
}
