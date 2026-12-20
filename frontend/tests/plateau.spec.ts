import { mount, flushPromises, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { expect, it, vi } from 'vitest'
import { reactive } from 'vue'
import Activity from '../src/pages/Activity.vue'
import Reports from '../src/pages/Reports.vue'
import MethodLibrary from '../src/components/MethodLibrary.vue'
import { useGame } from '../src/store'
import type { Snapshot } from '../src/types'

const route = reactive({ query: { target: '通灵猿', hunt: '噬铁兽', scope: 'offline' } })
vi.mock('vue-router', () => ({ useRoute: () => route, useRouter: () => ({ replace: vi.fn() }) }))
const global = { stubs: { RouterLink: RouterLinkStub, Modal: { template: '<div><slot /></div>' } } }
const hunt = { periodMs: 45000, costCenti: 855, drops: { 铁矿石: 420000 }, rewardPpm: 200000000, extraHidePpm: 0 }
function setup() {
  setActivePinia(createPinia())
  const game = useGame()
  const skill = { level: 1, xp: '0', requiredXp: '10', effectPpm: 1500000 }
  const method = { learned: true, bonuses: {}, nextBonuses: {}, materials: [], skill, after: {} }
  game.saved = {
    equippedMethod: '纳气诀', equippedSkill: '碎石掌', arts: { 碎石掌: skill, 纳气诀: skill, 御风诀: skill },
    methodCatalog: { 纳气诀: method, 御风诀: method }, studyBoostMs: '600000', studyXpPerMinute: '1.5',
    attributes: {}, inventory: [], skills: {}, masteries: {}, pillCenti: 10000, supplyCenti: 0,
    activity: { type: 'HUNTING', targetCode: '灰狼', huntRound: { ...hunt, methodCode: '纳气诀', skillCode: '碎石掌' } },
    hunt, availableActivities: ['灰狼', '通灵猿', '噬铁兽'].map((targetCode, i) => ({
      type: 'HUNTING', targetCode, minStageIndex: i ? 6 : 0, skill: '', inputs: {}, unlocked: !i,
    })),
  } as unknown as Snapshot
  const query = vi.spyOn(game, 'query')
  const act = vi.spyOn(game, 'act')
  return { query, act }
}

it('ignores an older target response and keeps the active wolf separate', async () => {
  const { query, act } = setup()
  let finish!: (value: object) => void
  query.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    .mockResolvedValueOnce({ hunt, monster: { name: '噬铁兽', map: '魔兽山脉' }, available: false, reason: '需达到斗师前期' })
  const view = mount(Activity, { props: { now: 0, type: 'HUNTING' }, global })
  route.query.target = '噬铁兽'
  await flushPromises()
  finish({ monster: { name: '通灵猿' }, hunt: { ...hunt, drops: { 悟道果: 60000 } } })
  await flushPromises()
  expect(view.text()).toContain('铁矿石')
  expect(view.text()).toContain('需达到斗师前期')
  expect(view.text()).not.toContain('悟道果')
  expect(view.text()).not.toContain('本轮狩猎')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('compares both methods on the requested monster', async () => {
  const { query, act } = setup()
  query.mockResolvedValue({ hunt, targetCode: '噬铁兽', available: true, methodHunts: {
    御风诀: { ...hunt, periodMs: 36000, extraHidePpm: 500000 },
  } })
  route.query.target = '御风诀'
  const view = mount(MethodLibrary, { global })
  await view.findAll('button').find(b => b.text() === '装备')!.trigger('click')
  await flushPromises()
  expect(query).toHaveBeenCalledWith('/activities/preview', { type: 'HUNTING', targetCode: '噬铁兽' })
  expect(view.text()).toContain('80 → 100')
  expect(view.text()).toContain('00:10:00')
  expect(view.text()).toContain('本轮实战经验归 纳气诀、碎石掌')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('renders credited experience separately in each report', async () => {
  const { query, act } = setup()
  query.mockResolvedValue({ totals: { '实战经验-纳气诀': '0.09', '实战经验-碎石掌': '0.06' }, segments: [] })
  const view = mount(Reports, { props: { now: 0 }, global })
  for (const scope of ['offline', 'current', 'today']) {
    route.query.scope = scope
    await flushPromises()
    expect(query).toHaveBeenLastCalledWith('/reports', { scope })
    expect(view.findAll('dd').map(x => x.text())).toEqual(['0.09', '0.06'])
  }
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})
