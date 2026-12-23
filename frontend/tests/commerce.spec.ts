import { mount, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import { useGame } from '../src/store'
import type { Snapshot } from '../src/types'
import Commerce from '../src/pages/Commerce.vue'
import FillMaterials from '../src/components/FillMaterials.vue'

const stubs = {
  RouterLink: RouterLinkStub,
  Modal: { template: '<section><slot/><button @click="$emit(\'close\')">关闭</button></section>' },
}
const road = '乌坦城 → 青山镇'
const order = { id: 'batch:slot', client: '药铺', grade: '普通', item: '凝血草', quantity: 20, reward: 60, reputation: 20 }

beforeEach(() => {
  setActivePinia(createPinia())
  const game = useGame()
  const initial: Pick<Snapshot, 'availableActivities' | 'market' | 'commerce'> = {
    availableActivities: [],
    market: { coins: '1200', limit: 9999, upgrades: [], goods: [
      { name: '凝血草', buy: 10, sell: 2, stock: '20', reserved: '3', unlocked: true },
    ] },
    commerce: {
      routes: [{ name: road, unlocked: true, realm: '斗之气',
        quote: { principal: 100, profit: 150, periodMs: 1800000, reputation: 5 } }],
      voyage: null, offers: [order], accepted: [{ ...order, id: 'old' }], level: 1, capacity: 3,
      refreshAtMs: 3600000, title: '见习商人', income: '150', expense: '0',
      projects: [{ name: '商队规模', level: 1, description: '利润 +%', current: 0, next: 5, cost: 1000 }],
      ledger: [{ atMs: 1000, label: '贸易', amount: '150', balance: '1200' }],
    },
  }
  game.saved = initial as Snapshot
})

function setup() {
  const act = vi.spyOn(useGame(), 'act').mockResolvedValue(undefined)
  const view = mount(Commerce, { props: { now: 0 }, global: { stubs } })
  const button = (label: string) => view.findAll('button').find(b => b.text() === label)!
  return { view, act, button }
}

it('previews a caravan without switching and submits only the route', async () => {
  const { act, button } = setup()
  await button('开始贸易').trigger('click')
  await button('关闭').trigger('click')
  expect(act).not.toHaveBeenCalled()
  await button('开始贸易').trigger('click')
  await button('确认开始贸易').trigger('click')
  expect(act).toHaveBeenCalledWith('/activities/start', { type: 'TRADE', targetCode: road })
})

it('protects reserved inventory, confirms the next level and displays cash flow', async () => {
  const { view, act, button } = setup()
  await button('商会订单').trigger('click')
  expect(button('交付').element.disabled).toBe(true)
  await button('接取').trigger('click')
  expect(act).toHaveBeenCalledWith('/estate/action', { action: 'guild.accept', target: order.id, quantity: '1' })
  await button('商业建设').trigger('click')
  await button('升级 · 1000 金币').trigger('click')
  expect(view.text()).toContain('1200 → 200')
  await button('确认升级商队规模').trigger('click')
  expect(act).toHaveBeenCalledWith('/estate/action', { action: 'guild.build', target: '商队规模:2', quantity: '1' })
  await button('收支记录').trigger('click')
  expect(view.text()).toContain('余额 1200')
})

it('buys only the quoted shortage without confirming breakthrough', async () => {
  const act = vi.spyOn(useGame(), 'act').mockResolvedValue(undefined)
  const view = mount(FillMaterials, { global: { stubs }, props: {
    purpose: 'BREAK;', materials: [{ itemCode: '凝血草', required: '20', owned: '18', shortage: '2' }],
  } })
  await view.get('button').trigger('click')
  expect(view.text()).toContain('1200 → 1180')
  expect(act).not.toHaveBeenCalled()
  await view.get('.primary').trigger('click')
  expect(act).toHaveBeenCalledTimes(1)
  expect(act).toHaveBeenCalledWith('/estate/action', { action: 'market.fill', target: 'BREAK;;凝血草:2:10;20', quantity: '1' })
})
