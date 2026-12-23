import type { Target, ActivityType, Option } from './types'
export const pages: { id: string; title: string; type?: ActivityType }[] = [
  { id: 'character', title: '角色' },
  { id: 'cultivation', title: '修炼', type: 'CULTIVATION' },
  { id: 'study', title: '功法与斗技', type: 'STUDY' },
  { id: 'gathering', title: '采集', type: 'GATHERING' },
  { id: 'crafting', title: '制造', type: 'CRAFTING' },
  { id: 'forge', title: '炼器阁' },
  { id: 'hunting', title: '狩猎', type: 'HUNTING' },
  { id: 'secret', title: '秘境', type: 'SECRET' },
  { id: 'inventory', title: '背包' },
  { id: 'equipment', title: '装备' },
  { id: 'book', title: '万物图鉴' },
  { id: 'market', title: '坊市' },
  { id: 'commerce', title: '商会', type: 'TRADE' },
  { id: 'garden', title: '洞府' },
  { id: 'reports', title: '挂机记录' },
]
export function link(t: Target & Partial<Pick<Option, 'skill' | 'category'>>) {
  if (t.type === 'CRAFTING' && t.skill === '炼器') {
    return { name: 'forge', query: { tab: t.category === '工具' ? 'tools' : 'gear', target: t.targetCode } }
  }
  return {
    name: pages.find((p) => p.type === t.type)?.id ?? 'character',
    query: t.targetCode ? { target: t.targetCode } : {},
  }
}
