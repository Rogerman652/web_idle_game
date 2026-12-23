import { mount, flushPromises, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { expect, it, vi } from 'vitest'
import Equipment from '../src/pages/Equipment.vue'
import { useGame } from '../src/store'
import type { Item, Snapshot } from '../src/types'
import { pages } from '../src/navigation'

const sword: Item = {
  stackId: 'a', itemCode: '铁剑', name: '铁剑', category: '装备', quality: '优良', quantity: '1',
  slot: '武器', equipSlot: '武器', stat: 'attack', value: 6, tier: 1, speedPpm: 0, successPpm: 0,
}
const spare = { ...sword, slot: null, stackId: 'b', quantity: '3' }
const preview = { slot: '武器', before: { attack: 18 }, after: { attack: 20 } }

function setup(inventory: Item[], legacy = false) {
  setActivePinia(createPinia())
  const game = useGame()
  game.saved = {
    inventory, availableActivities: [], attributes: {},
    slotEnhancements: legacy ? { 武器: 1, 护甲: 0, 饰品: 0 } : { 武器: 1, 项链: 0, 头盔: 2 },
  } as unknown as Snapshot
  const query = vi.spyOn(game, 'query').mockResolvedValue(preview)
  const act = vi.spyOn(game, 'act').mockResolvedValue({ snapshot: game.saved })
  const view = mount(Equipment, {
    props: { now: 0 },
    global: { stubs: { RouterLink: RouterLinkStub, Modal: { template: '<dialog><slot /></dialog>' } } },
  })
  const click = async (label: string) => {
    await view.findAll('button').find(b => b.text().includes(label))!.trigger('click')
    await flushPromises()
  }
  return { view, click, query, act, game }
}

it('opens empty slots and filters candidates before equipping a single item', async () => {
  expect(pages.filter(p => ['inventory', 'equipment'].includes(p.id)).map(p => p.title)).toEqual(['背包', '装备'])
  const { view, click, query, act } = setup([spare, { ...spare, stackId: 'c', name: '铁甲', equipSlot: '护甲' }])
  expect(view.findAll('.equipment-grid button')).toHaveLength(11)
  expect(view.text()).toContain('头盔 +2')
  await click('武器 +1')
  expect(view.get('dialog').text()).not.toContain('铁甲')
  expect(query).not.toHaveBeenCalled()
  await click('铁剑 × 3')
  expect(query).toHaveBeenCalledWith('/equipment/preview', { stackId: 'b', action: 'EQUIP', quantity: '1' })
  expect(view.text()).toContain('攻击 18 → 20')
  expect(act).not.toHaveBeenCalled()
  await click('确认穿戴')
  expect(act).toHaveBeenCalledWith('/equipment/equip', { stackId: 'b', slot: '武器' })
  expect(view.find('dialog').exists()).toBe(false)
})

it('can remove worn gear without a spare in the legacy layout', async () => {
  const { view, click, act } = setup([sword], true)
  expect(view.findAll('.equipment-grid button')).toHaveLength(8)
  await click('武器')
  expect(view.text()).toContain('暂无适用于此栏位的物品')
  await click('预览卸下')
  await click('确认卸下')
  expect(act).toHaveBeenCalledWith('/equipment/unequip', { stackId: 'a', slot: '武器' })
})

it('compares tool bonuses and only allows replacement', async () => {
  const tool = { ...sword, name: '药锄', category: '工具', slot: '采药', equipSlot: '采药', speedPpm: 100000 }
  const { view, click, query, act } = setup([tool, { ...tool, slot: null, stackId: 'b', name: '新药锄', speedPpm: 200000 }])
  query.mockResolvedValueOnce({ ...preview, slot: '采药' })
  await click('采药')
  expect(view.text()).not.toContain('卸下')
  await click('新药锄 × 1')
  expect(view.text()).toContain('速度加成 10% → 20%')
  await click('确认穿戴')
  expect(act).toHaveBeenCalledWith('/equipment/equip', { stackId: 'b', slot: '采药' })
})

it('ignores a late preview and invalidates the selection when the worn item disappears', async () => {
  const { view, click, query, game } = setup([sword, spare, { ...spare, stackId: 'c', name: '玄灵剑' }])
  let finish!: () => void
  query.mockReturnValueOnce(new Promise(resolve => {
    finish = () => resolve({ ...preview, after: { attack: 19 } })
  }))
  await click('武器')
  await click('铁剑 × 3')
  await click('玄灵剑 × 3')
  finish()
  await flushPromises()
  expect(view.text()).toContain('攻击 18 → 20')
  game.saved = { ...game.saved!, inventory: game.saved!.inventory.slice(1) }
  await flushPromises()
  expect(view.text()).not.toContain('确认穿戴')
})
