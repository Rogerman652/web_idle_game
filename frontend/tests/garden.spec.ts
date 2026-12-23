import { mount, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import Garden, { type GardenView } from '../src/pages/Garden.vue'
import { estateAction } from '../src/estate'
import { useGame } from '../src/store'
import type { Snapshot } from '../src/types'

vi.mock('../src/estate', () => ({ estateAction: vi.fn() }))

beforeEach(() => {
  setActivePinia(createPinia())
  vi.clearAllMocks()
})

function setup(changes: Partial<GardenView> = {}) {
  const garden: GardenView = {
    coins: '500', herbalLevel: 1, fieldCount: 1, cultivationPpmPerLevel: 20000,
    buildings: [{ name: '修炼室', level: 0, nextPrice: 500 }],
    crops: [
      { item: '凝血草', level: 1, cost: 4, minutes: 30, quantity: 6 },
      { item: '聚灵草', level: 1, cost: 4, minutes: 30, quantity: 6 },
      { item: '赤阳花', level: 5, cost: 4, minutes: 30, quantity: 6 },
    ],
    plots: {}, ...changes,
  }
  useGame().saved = { garden, settledAtMs: 1000 } as Snapshot
  const view = mount(Garden, {
    props: { now: 1000 },
    global: { stubs: { RouterLink: RouterLinkStub, Modal: { template: '<div><slot /></div>' } } },
  })
  const button = (label: string) => view.findAll('button').find(b => b.text().includes(label))!
  return { view, button }
}

it('previews seeds without writing and submits only the chosen crop and slot', async () => {
  const { view, button } = setup()
  expect(view.get('option[value="赤阳花"]').attributes('disabled')).toBeDefined()
  await view.get('select').setValue('聚灵草')
  expect(estateAction).not.toHaveBeenCalled()
  await button('播种聚灵草').trigger('click')
  expect(estateAction).toHaveBeenCalledWith('garden.plant', '1:聚灵草')
})

it('disables purchases with too few coins and explains the shortfall', () => {
  const { view, button } = setup({ coins: '1' })
  expect(button('播种').element.disabled).toBe(true)
  expect(view.text()).toContain('还差 3 金币')
  expect(button('升级').element.disabled).toBe(true)
})

it('waits for game time and a harvest click, without crediting the item locally', async () => {
  const { view, button } = setup({
    plots: { '1': { item: '凝血草', plantedAtMs: 1000, readyAtMs: 1801000, quantity: 6 } },
  })
  expect(button('收获凝血草').element.disabled).toBe(true)
  await view.setProps({ now: 1801000 })
  expect(estateAction).not.toHaveBeenCalled()
  await button('收获凝血草').trigger('click')
  expect(estateAction).toHaveBeenCalledWith('garden.harvest', '1:1000')
  expect(useGame().saved?.garden?.plots[1]?.quantity).toBe(6)
})

it('requires confirmation and sends the expected next level for upgrades', async () => {
  const { view, button } = setup()
  await button('升级').trigger('click')
  expect(view.text()).toContain('基础修炼 +2%')
  expect(estateAction).not.toHaveBeenCalled()
  await button('确认升级').trigger('click')
  expect(estateAction).toHaveBeenCalledWith('garden.upgrade', '修炼室:1')
})

it('unlocks harvest before looping and applies settings only after confirmation', async () => {
  const { view, button } = setup({ buildings: [{ name: '灵植傀儡', level: 1, nextPrice: 800 }] })
  expect(view.find('.reserve').exists()).toBe(false)
  expect(view.findAll('article option')).toHaveLength(2)
  await view.get('article select').setValue('harvest')
  expect(estateAction).not.toHaveBeenCalled()
  await button('保存照料设置').trigger('click')
  expect(estateAction).toHaveBeenCalledWith('garden.auto', '1:harvest')
})

it('keeps independent drafts and submits the selected field and herb', async () => {
  const { view, button } = setup({
    fieldCount: 2, reserve: '0', buildings: [{ name: '灵植傀儡', level: 2, nextPrice: 0 }],
  })
  const selects = view.findAll('article select')
  expect(selects[1].get('option[value="赤阳花"]').attributes('disabled')).toBeDefined()
  await selects[1].setValue('聚灵草')
  expect((selects[0].element as HTMLSelectElement).value).toBe('off')
  expect(estateAction).not.toHaveBeenCalled()
  await button('保存照料设置').trigger('click')
  expect(estateAction).toHaveBeenCalledWith('garden.auto', '2:聚灵草')
})

it('uses exact decimal reserves and requires manual resume after a pause', async () => {
  const { view, button } = setup({
    reserve: '30', buildings: [{ name: '灵植傀儡', level: 2, nextPrice: 0 }],
    auto: { 1: { mode: '凝血草', paused: true } },
  })
  expect(view.text()).toContain('已暂停')
  await view.get('input').setValue('9223372036854775808')
  expect(button('保存保留额').element.disabled).toBe(true)
  await view.get('input').setValue('9007199254740993')
  await button('保存保留额').trigger('click')
  expect(estateAction).toHaveBeenCalledWith('garden.reserve', '9007199254740993')
  expect(estateAction).toHaveBeenCalledTimes(1)
  await button('恢复照料').trigger('click')
  expect(estateAction).toHaveBeenCalledWith('garden.auto', '1:凝血草')
})
