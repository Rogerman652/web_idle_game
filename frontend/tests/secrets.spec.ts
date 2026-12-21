import { mount, flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { expect, it, vi } from 'vitest'
import Activity from '../src/pages/Activity.vue'
import Breakthrough from '../src/components/Breakthrough.vue'
import { useGame } from '../src/store'
import type { Snapshot } from '../src/types'

async function setup() {
  setActivePinia(createPinia())
  const game = useGame()
  const zone = { area: '赤焰地窟', layer: '核心', requirement: '大斗师圆满', enemy: '地火炎蟒',
    material: '地火灵晶', required: 40, reward: '地火淬体果', chancePpm: 14750, misses: 59,
    pity: 60, periodMs: 1440000, costCenti: 1000 }
  const option = { type: 'SECRET', targetCode: '赤焰地窟·核心', secret: zone, unlocked: false, inputs: {} }
  game.saved = {
    realm: '大斗师', failures: 0, availableActivities: [option], inventory: [], activity: null,
    tempering: { 地火淬体果: { stat: 'attack', limit: 1, used: 0, value: 2 } },
    skills: {}, arts: {}, attributes: {}, settledAtMs: 0,
  } as unknown as Snapshot
  const query = vi.spyOn(game, 'query').mockResolvedValue({
    available: false, reason: '需达到大斗师圆满', secret: zone, maxRounds: '4', missing: [],
  })
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/secret', name: 'secret', component: Activity }, { path: '/inventory', component: Activity },
    { path: '/cultivation', component: Activity },
  ] })
  await router.push('/secret')
  return { game, query, act, router }
}

it('browses locked areas without switching, then starts the selected layer only after confirmation', async () => {
  const { game, query, act, router } = await setup()
  const view = mount(Activity, { props: { now: 0, type: 'SECRET' }, global: { plugins: [router] } })
  expect(view.text()).toContain('16:00:00')
  expect(view.text()).toContain('未解锁')
  expect(query).not.toHaveBeenCalled()
  await view.get('.choice').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('最多再探索 1 轮必得')
  expect(view.text()).toContain('1.475%')
  expect(view.get('.work-actions button').attributes('disabled')).toBeDefined()
  expect(act).not.toHaveBeenCalled()
  query.mockResolvedValueOnce({ available: true, maxRounds: '4', missing: [] })
  game.saved = { ...game.saved!, stateVersion: '2',
    availableActivities: game.saved!.availableActivities.map(t => ({ ...t, unlocked: true })) }
  await flushPromises()
  await view.get('.work-actions button').trigger('click')
  expect(act).toHaveBeenCalledWith('/activities/start', { type: 'SECRET', targetCode: '赤焰地窟·核心' })
  view.unmount()
})

it('shows the new pill, retained crystal and terminal realm', async () => {
  const { game, act, router } = await setup()
  const view = mount(Breakthrough, { global: { plugins: [router] } })
  expect(view.text()).toContain('使用融灵丹')
  const plan = { attemptId: '1', targetRealm: '斗灵', crystal: '三元灵心', materials: [],
    available: true, successPpm: 850000, basePpm: 650000, pillPpm: 200000, pityPpm: 0 }
  act.mockResolvedValueOnce({ ...plan, snapshot: game.saved! })
  await view.get('input').setValue(true)
  await flushPromises()
  expect(act).toHaveBeenCalledWith('/breakthrough/preview', { pillCode: '融灵丹' })
  expect(view.text()).toContain('失败保留三元灵心')
  const result = { success: false, crystal: '三元灵心', nextSuccessPpm: 750000 }
  act.mockResolvedValueOnce({ ...result, snapshot: game.saved! })
  await view.get('.chips button:last-child').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('三元灵心已保留')
  game.saved = { ...game.saved!, realm: '斗灵' }
  await flushPromises()
  expect(view.text()).toContain('开放至斗灵后期')
  view.unmount()
})

it('shows a missing piece and keeps trial seals visible for a legacy crystal', async () => {
  const { game, act, router } = await setup()
  const s = game.saved!
  s.attributes.combatPower = 8800
  const core = s.availableActivities[0]
  s.availableActivities.push(
    { ...core, targetCode: '赤焰地窟·熔岩深谷', unlocked: true, secret: {
      ...core.secret!, layer: '熔岩深谷', material: '', gear: '赤焰玄灵剑', gearChancePpm: 80000,
    } },
    { ...core, targetCode: '三元试炼塔·三元守护者', secret: {
      ...core.secret!, area: '三元试炼塔', layer: '三元守护者', material: '三元试炼印记', required: 10,
      setName: '三元玄灵', minimumPower: 12000, targetRealm: '斗灵', lockReason: '需穿齐三元玄灵套装',
    } },
  )
  s.inventory = [{ itemCode: '三元灵心', quantity: '1' }] as Snapshot['inventory']
  const view = mount(Activity, { props: { now: 0, type: 'SECRET' }, global: { plugins: [router] } })
  expect(view.get('.pieces').text()).toContain('赤焰玄灵剑')
  expect(view.get('.overview').text()).toContain('三元试炼印记')
  expect(view.get('.overview').text()).not.toContain('地火灵晶')
  expect(view.text()).toContain('需穿齐三元玄灵套装')
  game.saved = { ...s, realm: '斗师' }
  await flushPromises()
  expect(view.find('.pieces').exists()).toBe(false)
  expect(view.get('.overview').text()).not.toContain('三元试炼印记')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})
