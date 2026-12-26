import type { Option, Snapshot } from './types'
import { same } from './format'

export const isBreakthroughPill = (code: string) => ['聚气散', '筑基丹', '凝元丹', '融灵丹'].includes(code)
export const temperLabels = { attack: '攻击力', defense: '防御力', maxHp: '生命上限', maxQi: '斗气上限' }
export const isSupplyPill = (code: string) => ['回春丹', '生肌丹', '龙血丹', '血玉丹'].includes(code)
export const isPowerPill = (code: string) => ['聚灵丹', '凝灵丹', '培元丹', '玄灵丹', '天元丹'].includes(code)

const descriptions: Record<string, string> = {
  凝血草: '炼制回血丹等丹药，也是突破斗者的必备药材。',
  聚灵草: '用于炼丹和突破斗师。',
  铁矿石: '在加工台熔炼成铁锭，供炼器使用。',
  铁锭: '用于打造战斗装备与二阶工具，也用于突破斗师。',
  精制兽皮: '由魔兽皮加工而成，可用于学习功法。',
  铁剑: '穿戴后提高攻击，缩短狩猎耗时。',
  铁甲: '穿戴后提高防御，降低狩猎补给消耗。',
  狼牙坠: '穿戴后提高生命上限。',
  灰狼: '狩猎获取魔兽皮和魔核，累计战绩可解锁功法。',
  通灵猿: '狩猎获取药草和悟道果，使用悟道果可加快参悟。',
  噬铁兽: '狩猎获取铁矿石、铁锭和装备，为炼器备料。',
}
export function outputOf(item: Option) {
  return item.itemCode ?? item.targetCode ?? ''
}
export function introduction(item: Option, s?: Snapshot) {
  if (item.secret) return item.secret.enemy + '守卫此地。' + ({
    赤焰地窟: '深入地火，提升攻击可加快探索。',
    玄岩古境: '穿过傀儡守卫，提高防御可节省补给。',
    青木灵谷: '林间毒雾弥漫，提高生命上限可节省补给。',
  }[item.secret.area] ?? '')
  const output = outputOf(item)
  const description = descriptions[output] || item.effect
  if (description) return description
  const uses = s?.availableActivities.filter(t => t.inputs?.[output]).map(outputOf)
  if (!uses?.length) return '查看条件与收益'
  const names = [...new Set(uses)]
  return '用于制作' + names.slice(0, 3).join('、') + (names.length > 3 ? '等。' : '。')
}
export function requirement(item: Option) {
  if (item.secret) return item.secret.lockReason || item.secret.requirement
  if (item.type === 'HUNTING') return item.minStageIndex ? '斗师前期' : '建角开放'
  return item.skill ? item.skill + ' Lv.' + item.level : '已学习'
}
export function status(s: Snapshot, item: Option) {
  if (same(item, s.activity)) return '进行中'
  if (!item.unlocked) return '未解锁'
  if (item.remainingPills === 0) return '已备足终身用量'
  if (item.skill === '炼丹' && s.alchemy && item.maxRounds === '0') return '标准方缺料'
  if (item.maxRounds === '0') return '材料不足'
  if (item.skill && !s.inventory.some(i => i.slot === item.skill)) return '缺少工具'
  return item.type === 'CRAFTING' ? '可制作' : '已解锁'
}
export function sourceOf(s: Snapshot, code: string) {
  return s.availableActivities.find(t => t.targetCode === code || t.rareItem === code || s.book?.drops[t.targetCode ?? ""]?.includes(code))
    ?? s.availableActivities.find(t => t.secret?.material === code || t.secret?.reward === code || t.secret?.gear === code)
    ?? s.availableActivities.find(t => t.type === 'HUNTING' &&
      (code === '悟道果' ? t.targetCode === '通灵猿' : t.targetCode === '灰狼' && code in s.monster.drops))
}
export const seconds = (ms: number) => Number((ms / 1000).toFixed(3)) + ' 秒'
