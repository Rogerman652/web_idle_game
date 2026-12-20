import { mount, flushPromises, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import { useGame } from '../src/store'
import Inventory from '../src/pages/Inventory.vue'
import type { Item, Snapshot } from '../src/types'

const sword: Item = {
  stackId: 'a', itemCode: '铁剑', name: '铁剑', category: '装备', quality: '优良', quantity: '1',
  slot: '武器', equipSlot: '武器', stat: 'attack', value: 6, tier: 1, speedPpm: 0, successPpm: 0,
}
const spare = { ...sword, slot: null, stackId: 'b', quantity: '3' }
const preview = {
  slot: '武器', level: 1, nextLevel: 2, quality: '优良', nextQuality: '优良',
  value: 6, nextValue: 7, before: { attack: 18 }, after: { attack: 19 },
  available: true, requiredLevel: 3, reason: '',
  material: { itemCode: '炼器精华', owned: '10', required: '10', shortage: '0' },
}

beforeEach(() => { setActivePinia(createPinia()) })

async function setup(inventory: Item[] = [sword, spare]) {
  const game = useGame()
  game.saved = {
    inventory, availableActivities: [], attributes: {}, skills: { 炼器: { level: 3 } },
    slotEnhancements: { 武器: 1, 护甲: 0, 饰品: 0 },
  } as unknown as Snapshot
  const query = vi.spyOn(game, 'query').mockResolvedValue({ items: inventory, total: 2, size: 20 })
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const view = mount(Inventory, {
    props: { now: 0 },
    global: { stubs: { RouterLink: RouterLinkStub, Modal: { template: '<div><slot /></div>' } } },
  })
  await flushPromises()
  const button = (label: string) => view.findAll('button').find((b) => b.text().includes(label))!
  return { view, query, act, button }
}

it('previews the worn slot, explains missing essence and prevents a blocked submit', async () => {
  const { view, query, act, button } = await setup()
  await button('武器 +1').trigger('click')
  query.mockResolvedValueOnce({
    ...preview, available: false, reason: '需要炼器 Lv.3',
    material: { ...preview.material, owned: '8', shortage: '2' },
  })
  await button('预览强化').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('还需 2 点炼器精华')
  expect(button('确认强化').element.disabled).toBe(true)
  expect(act).not.toHaveBeenCalled()
  query.mockResolvedValueOnce(preview)
  await button('预览强化').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('攻击 18 → 19')
  await button('确认强化').trigger('click')
  expect(act).toHaveBeenCalledWith('/equipment/enhance', { stackId: 'a', slot: '武器', quality: '优良', level: 1 })
})

it('promotes one spare independently of the dismantle quantity and shows the quality cap', async () => {
  const { view, query, act, button } = await setup()
  await button('铁剑 × 3').trigger('click')
  expect(button('预览强化')).toBeUndefined()
  await view.get('input[inputmode="numeric"]').setValue('3')
  query.mockResolvedValueOnce({ ...preview, nextQuality: '稀有' })
  await button('预览升品').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('仅升品 1 件')
  await button('确认升品').trigger('click')
  expect(act).toHaveBeenCalledWith('/equipment/promote', { stackId: 'b', slot: '武器', quality: '优良', level: 1 })
  query.mockResolvedValueOnce({
    ...preview, available: false, reason: '已达传说品质', material: { ...preview.material, required: '0' },
  })
  await button('预览升品').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('已达传说品质')
  expect(button('确认升品').element.disabled).toBe(true)
})

it('discards the batch refund preview when the quantity changes', async () => {
  const { view, query, act, button } = await setup()
  await button('铁剑 × 3').trigger('click')
  const input = view.get('input[inputmode="numeric"]')
  await input.setValue('2')
  query.mockResolvedValueOnce({ slot: '武器', returns: { 炼器精华: '6' } })
  await button('预览分解').trigger('click')
  await flushPromises()
  expect(query).toHaveBeenLastCalledWith('/equipment/preview', { stackId: 'b', quantity: '2', action: 'DISMANTLE' })
  expect(button('确认分解')).toBeDefined()
  await input.setValue('3')
  expect(button('确认分解')).toBeUndefined()
  expect(act).not.toHaveBeenCalled()
})

it('preserves the batch after a rejected fruit use and shows effective study time', async () => {
  const fruit = {
    ...spare, itemCode: '悟道果', name: '悟道果', category: '消耗品', tier: 2,
    stat: null, equipSlot: null, quality: null, value: 1500000,
  }
  const { view, act, button } = await setup([fruit])
  const game = useGame()
  Object.assign(game.saved!, { studyBoostMs: '900000', studyXpPerMinute: '1.5' })
  await button('悟道果 × 3').trigger('click')
  expect(view.text()).toContain('00:15:00')
  await view.get('input[inputmode="numeric"]').setValue('4')
  await view.findAll('button').find(b => b.text() === '使用')!.trigger('click')
  expect(act).toHaveBeenCalledWith('/inventory/use', { stackId: 'b', quantity: '4' })
  game.error = '库存不足'
  await flushPromises()
  expect(view.text()).toContain('库存不足')
  expect(view.get<HTMLInputElement>('input[inputmode="numeric"]').element.value).toBe('4')
})

it('keeps supply pills in storage until the player explicitly transfers a batch', async () => {
  const pill = { ...spare, name: '回春丹', itemCode: '回春丹', category: '消耗品', quality: null,
    tier: 2, value: 400, equipSlot: null, stat: null }
  const { view, act, button } = await setup([pill])
  const game = useGame()
  const option = { type: 'CRAFTING' as const, skill: '炼丹', itemCode: '回春丹', targetCode: '回春丹',
    effect: '背包主动转入 400 点狩猎补给，不自动消耗', unlocked: true, level: 10, periodMs: 90000,
    inputs: {}, quantity: 1, rareItem: null }
  game.saved = { ...game.saved!, supplyCenti: 123, availableActivities: [
    option, { ...option, targetCode: '回春丹·进阶' },
  ] }
  await button('回春丹').trigger('click')
  expect(view.text()).toContain('400 点狩猎补给')
  expect(view.text()).toContain('当前补给 1.23 点')
  expect(view.text()).toContain('回春丹·进阶')
  expect(act).not.toHaveBeenCalled()
  await view.get('input[inputmode="numeric"]').setValue('2')
  await button('转为狩猎补给').trigger('click')
  expect(act).toHaveBeenCalledWith('/inventory/use', { stackId: pill.stackId, quantity: '2' })
  view.unmount()
})
