import { mount, flushPromises, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import { useGame } from '../src/store'
import ForgeImprovement from '../src/components/ForgeImprovement.vue'
import ForgeDismantle from '../src/components/ForgeDismantle.vue'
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

async function setup(inventory: Item[] = [sword, spare], enhance?: boolean) {
  const game = useGame()
  game.saved = {
    inventory, availableActivities: [], attributes: {}, skills: { 炼器: { level: 3 } },
    slotEnhancements: { 武器: 1, 护甲: 0, 饰品: 0 },
  } as unknown as Snapshot
  const query = vi.spyOn(game, 'query').mockResolvedValue({ items: inventory, total: 2, size: 20 })
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const view = enhance !== undefined ? mount(ForgeImprovement, {
    props: { enhance }, global: { stubs: { RouterLink: RouterLinkStub } },
  }) : mount(Inventory, {
    props: { now: 0 },
    global: { stubs: { RouterLink: RouterLinkStub, Modal: { template: '<div><slot /></div>' } } },
  })
  await flushPromises()
  const button = (label: string) => view.findAll('button').find((b) => b.text().includes(label))!
  return { view, query, act, button }
}

it('previews the worn slot, explains missing essence and prevents a blocked submit', async () => {
  const { view, query, act, button } = await setup(undefined, true)
  expect(button('护甲 +0').element.disabled).toBe(true)
  query.mockResolvedValueOnce({
    ...preview, available: false, reason: '需要炼器 Lv.3',
    material: { ...preview.material, owned: '8', shortage: '2' },
  })
  await button('武器 +1').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('还需 2 点炼器精华')
  expect(button('确认强化').element.disabled).toBe(true)
  expect(act).not.toHaveBeenCalled()
  query.mockResolvedValueOnce(preview)
  await button('武器 +1').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('攻击 18 → 19')
  await button('确认强化').trigger('click')
  expect(act).toHaveBeenCalledWith('/equipment/enhance', { stackId: 'a', slot: '武器', quality: '优良', level: 1 })
})

it('promotes one spare independently of the dismantle quantity and shows the quality cap', async () => {
  const { view, query, act, button } = await setup(undefined, false)
  expect(button('确认强化')).toBeUndefined()
  expect(view.find('input').exists()).toBe(false)
  query.mockResolvedValueOnce({ ...preview, nextQuality: '稀有' })
  await button('铁剑 × 3').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('仅升品 1 件')
  await button('确认升品').trigger('click')
  expect(act).toHaveBeenCalledWith('/equipment/promote', { stackId: 'b', slot: '武器', quality: '优良', level: 1 })
  query.mockResolvedValueOnce({
    ...preview, available: false, reason: '已达传说品质', material: { ...preview.material, required: '0' },
  })
  await button('铁剑 × 3').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('已达传说品质')
  expect(button('确认升品').element.disabled).toBe(true)
})

it('links the chosen equipment to the forge while preserving equip preview in inventory', async () => {
  const { view, query, act, button } = await setup()
  await button('铁剑 × 3').trigger('click')
  const link = view.findAllComponents(RouterLinkStub).find(l => l.text() === '前往炼器阁')
  expect(link?.props('to')).toEqual({ name: 'forge', query: { tab: 'promote', stackId: 'b' } })
  expect(view.text()).not.toMatch(/预览分解|预览升品|预览强化|分解数量/)
  query.mockResolvedValueOnce(preview)
  await button('预览穿戴').trigger('click')
  await flushPromises()
  await button('确认穿戴').trigger('click')
  expect(act).toHaveBeenCalledWith('/equipment/equip', { stackId: 'b', slot: '武器' })
})

it('keeps filtered selections visible, invalidates old refunds and submits all selected stacks once', async () => {
  const armor = { ...spare, name: '铁甲', itemCode: '铁甲', stackId: 'c', equipSlot: '护甲', quality: '稀有' }
  const tool = { ...spare, category: '工具', stackId: 'd' }
  const { view: inventory, query, act } = await setup([spare, sword, armor, tool])
  inventory.unmount()
  let release!: (n: string) => void
  const data = (n: string) => ({ returns: { 炼器精华: n } })
  query.mockReturnValueOnce(new Promise(resolve => { release = n => resolve(data(n)) }))
    .mockResolvedValueOnce(data('6')).mockResolvedValueOnce(data('36'))
  act.mockResolvedValueOnce({ snapshot: useGame().saved!, ...data('36') })
  const view = mount(ForgeDismantle)
  const button = (text: string) => view.findAll('button').find(b => b.text() === text)!
  expect(view.findAll('input[type=checkbox]')).toHaveLength(2)
  await button('选择优良').trigger('click')
  const input = view.get('input[inputmode=numeric]')
  await input.setValue('4')
  expect(button('确认分解').element.disabled).toBe(true)
  await input.setValue('2')
  await flushPromises()
  release('9')
  await flushPromises()
  expect(view.text()).toContain('精华 +6')
  await view.get('select[aria-label=筛选部位]').setValue('护甲')
  await view.get('select[aria-label=筛选品质]').setValue('稀有')
  await button('选择稀有').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('优良铁剑 × 2')
  expect(view.text()).toContain('含高品质装备')
  expect(view.text()).toContain('精华 +36')
  const body = { items: [{ stackId: 'b', quantity: '2' }, { stackId: 'c', quantity: '3' }] }
  expect(query).toHaveBeenLastCalledWith('/equipment/dismantle-batch/preview', body, 'POST')
  expect(act).not.toHaveBeenCalled()
  await button('确认分解').trigger('click')
  await flushPromises()
  expect(act).toHaveBeenCalledExactlyOnceWith('/equipment/dismantle-batch', body)
  expect(button('确认分解')).toBeUndefined()
  view.unmount()
})

it('opens the exact inventory stack for promotion and refuses a stale target', async () => {
  const { view: inventory, query, act } = await setup()
  inventory.unmount()
  query.mockResolvedValueOnce({ ...preview, nextQuality: '稀有' })
  const view = mount(ForgeImprovement, { props: { enhance: false, stackId: 'b' } })
  await flushPromises()
  expect(query).toHaveBeenLastCalledWith('/equipment/preview', { stackId: 'b', action: 'PROMOTE', quantity: '1' })
  expect(view.text()).toContain('仅升品 1 件')
  const game = useGame()
  game.saved = { ...game.saved!, inventory: [sword] }
  await flushPromises()
  expect(view.text()).toContain('装备已变化')
  expect(view.text()).not.toContain('确认升品')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('blocks stale inventory and discards the selection when the player clears it', async () => {
  const { view: inventory, query, act } = await setup()
  inventory.unmount()
  query.mockResolvedValueOnce({ returns: { 炼器精华: '9' } })
  const view = mount(ForgeDismantle)
  const button = (text: string) => view.findAll('button').find(b => b.text() === text)!
  await button('选择优良').trigger('click')
  await flushPromises()
  expect(button('确认分解').element.disabled).toBe(false)
  const game = useGame()
  game.saved = { ...game.saved!, inventory: [sword] }
  await flushPromises()
  expect(button('确认分解').element.disabled).toBe(true)
  await button('清空选择').trigger('click')
  expect(button('确认分解')).toBeUndefined()
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('shows permanent gains and sends the chosen tempering quantity', async () => {
  const fruit = {
    ...spare, itemCode: '赤焰果', name: '赤焰果', category: '消耗品', tier: 3, quantity: '2',
    stat: null, equipSlot: null, quality: null, value: 1,
  }
  const { view, act, button } = await setup([fruit])
  const game = useGame()
  game.saved = { ...game.saved!, tempering: { 赤焰果: { stat: 'attack', limit: 3, used: 1, value: 1 } } }
  await button('赤焰果 × 2').trigger('click')
  expect(view.text()).toContain('永久增加攻击力 1，已用 1 / 3')
  await view.get('input[inputmode="numeric"]').setValue('2')
  await button('使用').trigger('click')
  expect(act).toHaveBeenCalledWith('/inventory/use', { stackId: fruit.stackId, quantity: '2' })
  view.unmount()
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

it('keeps the best set piece and requires another click before losing the last copy', async () => {
  const item = { ...spare, setName: '三元玄灵', tier: 4, itemCode: '赤焰玄灵剑', name: '赤焰玄灵剑' }
  const better = { ...item, stackId: 'c', quality: '史诗', quantity: '1' }
  const { view: bag, query, act } = await setup([item, better])
  bag.unmount()
  useGame().saved!.attributes.combatPower = 9900
  query.mockResolvedValue({ returns: { 炼器精华: '30' } })
  const view = mount(ForgeDismantle)
  const button = (text: string) => view.findAll('button').find(b => b.text().includes(text))!
  await view.get('[aria-label="筛选套装"]').setValue('三元玄灵')
  await button('选择重复装备').trigger('click')
  await flushPromises()
  expect(query).toHaveBeenLastCalledWith('/equipment/dismantle-batch/preview',
    { items: [{ stackId: 'b', quantity: '3' }] }, 'POST')
  await button('选择史诗').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('将分解最后一件赤焰玄灵剑')
  await button('确认分解').trigger('click')
  expect(act).not.toHaveBeenCalled()
  await button('再次确认分解').trigger('click')
  expect(act).toHaveBeenCalledTimes(1)
  view.unmount()
})
