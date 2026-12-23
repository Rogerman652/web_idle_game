import { mount, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import { useGame } from '../src/store'
import Market, { type MarketView } from '../src/pages/Market.vue'
import type { Snapshot } from '../src/types'

beforeEach(() => { setActivePinia(createPinia()) })

function setup(expanded = false) {
  const game = useGame()
  const market: MarketView = {
    coins: '20',
    limit: 9999,
    goods: [{ name: '凝血草', sell: 2, buy: 10, stock: '5', reserved: '3' }],
    upgrades: [{ skill: '采药', price: 500, speedPpm: 50000, acquired: false }],
  }
  if (expanded) {
    market.coins = '1200'
    market.goods[0] = { ...market.goods[0], tier: 1, section: '百草阁', requiredRealm: '斗之气', unlocked: true }
    market.goods.push(
      { name: '血灵芝', tier: 2, section: '百草阁', requiredRealm: '斗者', unlocked: false,
        stock: '0', reserved: '0', sell: 4, buy: 24 },
      { name: '铁锭', tier: 1, section: '杂货铺', requiredRealm: '斗之气', unlocked: true,
        stock: '0', reserved: '0', sell: 8, buy: 40 },
    )
  }
  game.saved = { market } as Snapshot
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const view = mount(Market, {
    global: { stubs: {
      RouterLink: RouterLinkStub,
      Modal: { template: '<section><slot/><button @click="$emit(\'close\')">关闭</button></section>' },
    } },
  })
  const button = (label: string) => view.findAll('button').find(b => b.text() === label)!
  return { act, view, button }
}

it('reserves the active recipe in the quote and sends only the confirmed quantity', async () => {
  const { act, view, button } = setup()
  await view.get('[aria-label="出售凝血草"]').trigger('click')
  await view.get('input').setValue('3')
  expect(button('确认出售').element.disabled).toBe(true)
  await button('最大').trigger('click')
  expect(view.text()).toContain('20 → 24')
  expect(act).not.toHaveBeenCalled()
  await button('确认出售').trigger('click')
  expect(act).toHaveBeenCalledWith('/estate/action', { action: 'market.sell', target: '凝血草', quantity: '2' })
})

it('rejects invalid quantities and keeps cancelled or unaffordable purchases local', async () => {
  const { act, view, button } = setup()
  await button('购买').trigger('click')
  await view.get('[aria-label="购买凝血草"]').trigger('click')
  for (const amount of ['0', '01', '1.5', '3']) {
    await view.get('input').setValue(amount)
    expect(button('确认购买').element.disabled).toBe(true)
  }
  await button('最大').trigger('click')
  expect(view.text()).toContain('20 → 0')
  await button('关闭').trigger('click')
  await button('永久升级').trigger('click')
  await button('升级').trigger('click')
  expect(button('确认永久升级').element.disabled).toBe(true)
  expect(view.text()).toContain('还差 480 金币')
  expect(act).not.toHaveBeenCalled()
})

it('combines purchase filters without hiding sellable stock or submitting a command', async () => {
  const { act, view, button } = setup(true)
  await button('购买').trigger('click')
  await button('百草阁').trigger('click')
  expect(view.text()).not.toContain('铁锭')
  await view.get('select').setValue('2')
  expect(view.text()).not.toContain('凝血草')
  expect(view.text()).toContain('斗者解锁')
  expect(view.find('[aria-label="购买血灵芝"]').exists()).toBe(false)
  await view.get('input[type=checkbox]').setValue(true)
  expect(view.text()).toContain('没有符合条件的商品')
  await view.get('input[type=search]').setValue('铁')
  await button('出售').trigger('click')
  expect(view.text()).toContain('凝血草')
  expect(act).not.toHaveBeenCalled()
})

it('previews exact quantities and sends one confirmed purchase', async () => {
  const { act, view, button } = setup(true)
  await button('购买').trigger('click')
  await view.get('input[type=search]').setValue('凝血')
  expect(view.text()).not.toContain('铁锭')
  await view.get('[aria-label="购买凝血草"]').trigger('click')
  for (const n of [10, 1, 100]) {
    await button('×' + n).trigger('click')
    expect(view.text()).toContain('1200 → ' + (1200 - n * 10))
  }
  await button('最大').trigger('click')
  expect(view.text()).toContain('1200 → 0')
  expect(act).not.toHaveBeenCalled()
  await button('确认购买').trigger('click')
  expect(act).toHaveBeenCalledWith('/estate/action', { action: 'market.buy', target: '凝血草', quantity: '120' })
})
