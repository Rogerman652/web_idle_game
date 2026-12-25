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

it('compares the next hunt and distinguishes a lost battle from a zero-second clear', async () => {
  const { game, view, click, act, query } = setup([sword])
  const win = { outcome: 'WIN', turnCount: 3, periodMs: 25200, costCenti: 380, intent: '岩甲' }
  const loss = { ...win, outcome: 'DEFEAT', turnCount: 5, periodMs: 0, costCenti: 0 }
  game.saved = { ...game.saved!, activity: { type: 'HUNTING', targetCode: '噬铁兽' }, availableActivities: [
    { type: 'HUNTING', targetCode: '噬铁兽', unlocked: true, inputs: {} },
    { type: 'SECRET', targetCode: '玄岩古境·外围', unlocked: true, secret: {}, inputs: {} },
  ] } as Snapshot
  query.mockResolvedValueOnce({ ...preview,
    before: { secretPeriods: { '玄岩古境·外围': 690000 } }, after: { secretPeriods: { '玄岩古境·外围': 0 } },
    huntChanges: { 噬铁兽: { before: win, after: loss } } })
  await click('武器')
  await click('预览卸下')
  expect(view.text()).toContain('当前狩猎将在本轮结算后停止')
  expect(view.text()).toContain('25.2 秒 · 补给 3.8')
  expect(view.text()).toContain('换后 · 5 回合落败')
  expect(view.text()).toContain('00:11:30 → 无法获胜')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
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

it('shows permanent tools without replacement controls', () => {
  const tool = { ...sword, name: '药锄', category: '工具', slot: '采药', equipSlot: '采药', speedPpm: 100000 }
  const { view } = setup([tool])
  const slot = view.findAll('button').find(button => button.text().includes('药锄'))!
  expect(slot.text()).toContain('速度 +10%')
  expect(slot.attributes('disabled')).toBeDefined()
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
