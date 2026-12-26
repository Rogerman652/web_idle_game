import { mount, flushPromises, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { beforeEach, expect, it, vi } from 'vitest'
import { useGame } from '../src/store'
import Activity from '../src/pages/Activity.vue'
import Inventory from '../src/pages/Inventory.vue'
import Sidebar from '../src/components/Sidebar.vue'
import { copyFormula, formulaKey, type Alchemy, type Formula } from '../src/alchemy'
import { forecast } from '../src/hunting'
import type { HuntRound, Snapshot } from '../src/types'
import { alchemy } from '../../game-config/test-v25/alchemy.json'

const base = alchemy.formulas.回血丹.standard
const alt = { ...base, guide: { itemCode: '聚灵草', quantity: 1 } }
const level = { level: 10, xp: '11', requiredXp: '210' }
const pill = { itemCode: '澄脉丹', name: '澄脉丹', stackId: 'pill', category: '消耗品', quantity: '6', value: 20 }
const card = { type: 'CRAFTING', targetCode: '回血丹', itemCode: '回血丹', skill: '炼丹',
  periodMs: 60000, actualPeriodMs: 30000, successPpm: 1000000, level: 1, category: '消耗品',
  tier: 1, inputs: { 凝血草: 3 }, effect: '恢复 100 点生命', unlocked: true, maxRounds: '0' }

function snapshot() {
  return {
    characterId: 'one', worldCode: 'default', stateVersion: '1',
    skills: { 炼丹: level }, masteries: { 回血丹: level }, attributes: {}, arts: {},
    availableActivities: [card, { ...card, targetCode: '澄脉丹', itemCode: '澄脉丹', effect: '消退 20 点丹毒' },
      { ...card, targetCode: '回春丹·进阶', itemCode: '回春丹', inputs: { 回血丹: 1 } }],
    inventory: [pill, { itemCode: '凝血草', quantity: '2' }, { itemCode: '聚灵草', quantity: '1' },
      { itemCode: '丹炉', slot: '炼丹', speedPpm: 0, successPpm: 0 }],
    alchemy: { herbs: alchemy.herbs, formulas: alchemy.formulas, guardRounds: 0, guardShield: 6, guardLimit: 120,
      furnace: { name: '丹炉', ...alchemy.furnaces.丹炉 } },
    activity: { activityId: 'gathering', type: 'GATHERING', targetCode: '凝血草', gains: {} },
    defaultActivity: { type: 'CULTIVATION' }, settledAtMs: 0,
  } as unknown as Snapshot
}

function quote(formula = base, available = true, issues: string[] = []) {
  return { type: 'CRAFTING', targetCode: '回血丹', inputs: { 凝血草: 2, 聚灵草: 1 },
    available, reason: available ? '' : '材料不足', periodMs: 30000, successPpm: 1000000,
    savingPpm: 0, extraPpm: 0, missing: available ? [] : [{ itemCode: '凝血草', shortage: '1' }],
    baseQuantity: 1, maxRounds: available ? '1' : '0', alchemy: {
      formula, valid: !issues.length, issues, excess: 0, units: 3, heat: 0, fixed: {}, lockedGuide: false,
      main: { required: 1, actual: 1, effect: '活血' },
      assistant: { required: 1, actual: 1, effect: '固本' },
      guide: { required: 1, actual: 1, effect: '平' },
    } }
}

beforeEach(() => { setActivePinia(createPinia()) })

async function setup(path = '/crafting?target=回血丹', state = snapshot(), firstQuote: unknown = quote(base, false)) {
  const game = useGame()
  game.saved = state
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/crafting', name: 'crafting', component: Activity },
    { path: '/inventory', name: 'inventory', component: Inventory },
    { path: '/gathering', name: 'gathering', component: Activity },
  ] })
  await router.push(path)
  const query = vi.spyOn(game, 'query').mockResolvedValue(firstQuote)
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const view = mount(Activity, { props: { type: 'CRAFTING', now: 0 }, global: { plugins: [router] } })
  const button = (name: string) => view.findAll('button').find(b => b.text() === name)!
  await flushPromises()
  return { view, game, router, query, act, button }
}

it('filters by purpose, looks up herb properties, and navigates without changing gathering', async () => {
  const { view, button, act, query } = await setup('/crafting')
  await button('解毒').trigger('click')
  await flushPromises()
  expect(view.findAll('.choice')).toHaveLength(1)
  expect(view.get('.choice').text()).toContain('澄脉丹')
  await view.get('[aria-label="查找药材"]').setValue('涤脉')
  expect(view.get('.herb-table').text()).toContain('清心莲')
  expect(view.get('.herb-table').text()).not.toContain('凝血草')
  expect(query).not.toHaveBeenCalled()
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('switches only with an explicit action, preserves drafts across sync and sends immutable ingredients', async () => {
  const { view, button, query, act, game } = await setup()
  expect(view.text()).toContain('凝血草 还缺 1')
  expect(button('切换炼制回血丹').element.disabled).toBe(true)
  query.mockResolvedValue(quote(alt))
  await view.get('[aria-label="药引药材"]').setValue('聚灵草')
  await flushPromises()
  expect(act).not.toHaveBeenCalled()
  expect(query).toHaveBeenLastCalledWith('/alchemy/preview', { targetCode: '回血丹', formula: alt }, 'POST')
  game.saved = { ...game.saved!, stateVersion: '2' }
  await flushPromises()
  expect((view.get('[aria-label="药引药材"]').element as HTMLSelectElement).value).toBe('聚灵草')
  expect(view.text()).toContain('不计节省可炼 1 轮')
  await button('记下此方').trigger('click')
  expect(act).toHaveBeenLastCalledWith('/alchemy/save', { targetCode: '回血丹', formula: alt })
  await button('此方设为默认').trigger('click')
  const target = { type: 'CRAFTING', targetCode: '回血丹', formula: alt }
  expect(act).toHaveBeenLastCalledWith('/activities/default', { defaultActivity: target })
  await button('切换炼制回血丹').trigger('click')
  await view.get('[aria-label="主药份数"]').setValue('4')
  expect(act).toHaveBeenLastCalledWith('/activities/start', target)
  expect(game.saved?.activity?.activityId).toBe('gathering')
  expect(base.main.quantity).toBe(1)
  view.unmount()
})

it('ignores stale quotes and recommendations when editing or reloading another character', async () => {
  const { view, button, query, act, game } = await setup()
  let late!: (v: unknown) => void
  query.mockReturnValueOnce(new Promise(resolve => { late = resolve }))
  await view.get('[aria-label="药引药材"]').setValue('聚灵草')
  expect(button('切换炼制回血丹').element.disabled).toBe(true)
  const hot = { ...alt, guide: { itemCode: '赤阳花', quantity: 1 } }
  query.mockResolvedValue(quote(hot, false, ['主辅相平，需性平药引']))
  await view.get('[aria-label="药引药材"]').setValue('赤阳花')
  await flushPromises()
  late(quote(alt))
  await flushPromises()
  expect(view.text()).toContain('需性平药引')
  expect(button('记下此方').element.disabled).toBe(true)
  expect(button('切换炼制回血丹').element.disabled).toBe(true)
  query.mockReturnValueOnce(new Promise(resolve => { late = resolve }))
  await button('按库存配方').trigger('click')
  query.mockResolvedValue(quote(base, false))
  game.saved = { ...snapshot(), characterId: 'two' }
  await flushPromises()
  late({ ...quote(alt), recommended: true })
  await flushPromises()
  expect((view.get('[aria-label="药引药材"]').element as HTMLSelectElement).value).toBe('凝血草')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('recommends a usable mix, keeps an unsuccessful search local and retries a failed quote', async () => {
  const { view, button, query, act } = await setup()
  query.mockResolvedValueOnce({ ...quote(base, false), recommended: false })
  await button('按库存配方').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('已保留试配')
  query.mockResolvedValueOnce({ ...quote(alt), recommended: true }).mockResolvedValueOnce(undefined)
  await button('按库存配方').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('验方失败')
  query.mockResolvedValueOnce(quote(alt))
  await button('重新验方').trigger('click')
  await flushPromises()
  expect(button('切换炼制回血丹').element.disabled).toBe(false)
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('separates a running formula from alternatives, preserves slot meaning across key order and stops by ID', async () => {
  const state = snapshot()
  state.activity = { ...state.activity!, type: 'CRAFTING', targetCode: '回血丹', formula: alt, periodMs: 30000,
    progressPpm: 500000, activityId: 'furnace', roundNo: '3', gains: { 回血丹: '3', 节省轮次: '2' },
    inputs: { 凝血草: 2, 聚灵草: 1 }, maxRounds: '1' }
  state.alchemy!.furnace = { name: '四阶丹炉', ...alchemy.furnaces.四阶丹炉 }
  expect(formulaKey(alt)).toBe(formulaKey({ guide: alt.guide, assistant: alt.assistant, main: alt.main }))
  const { view, button, query, act } = await setup(undefined, state)
  expect(view.text()).toContain('正在炼制 · 自配方')
  expect(view.text()).toContain('已节省 凝血草 ×4、聚灵草 ×2')
  expect(button('换方重开回血丹')).toBeUndefined()
  query.mockResolvedValueOnce(quote(base))
  await button('标准方').trigger('click')
  await flushPromises()
  expect(button('换方重开回血丹').element.disabled).toBe(false)
  expect(view.get('[aria-label="当前炉"]').text()).toContain('每轮消耗 凝血草 ×2、聚灵草 ×1')
  await button('+ 分格').trigger('click')
  expect(view.find('[aria-label="主药二药材"]').exists()).toBe(true)
  expect(button('换方重开回血丹').element.disabled).toBe(true)
  await view.get('[aria-label="移除主药二"]').trigger('click')
  await button('停止炼制').trigger('click')
  expect(act).toHaveBeenCalledWith('/activities/stop', { activityId: 'furnace' })
  view.unmount()
})

it('prevents further crafting and default selection when a lifetime pill is fully stocked', async () => {
  const state = snapshot()
  state.availableActivities.push({ ...state.availableActivities[0], targetCode: '玉髓丹', itemCode: '玉髓丹',
    remainingPills: 0, effect: '永久增加 6 生命上限' })
  const result = quote(alchemy.formulas.玉髓丹.standard)
  const { view, act, button } = await setup('/crafting?target=玉髓丹', state, {
    ...result, targetCode: '玉髓丹', available: false, reason: '已备足终身用量', remainingPills: 0, maxRounds: '9', maxOutput: 0,
  })
  expect(view.text()).toContain('已备足终身用量')
  expect(view.text()).toContain('材料可支撑 9 轮，还需成丹 0 颗')
  expect(view.text()).toContain('本轮最多入账 0 颗')
  expect(button('此方设为默认').element.disabled).toBe(true)
  expect(button('切换炼制玉髓丹').element.disabled).toBe(true)
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('keeps a custom default until the player explicitly chooses the standard route in the sidebar', async () => {
  const game = useGame()
  const state = snapshot()
  state.defaultActivity = { type: 'CRAFTING', targetCode: '回血丹', formula: alt }
  state.availableActivities.push({ ...state.availableActivities[0], targetCode: '开窍丹', remainingPills: 0 })
  game.saved = state
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const view = mount(Sidebar, { props: { now: 0 }, global: { stubs: { RouterLink: RouterLinkStub } } })
  const setting = view.get('select')
  const save = view.get('button')
  expect((setting.element as HTMLSelectElement).selectedOptions[0].text).toContain('保留当前 · 制造 · 回血丹 · 自配')
  expect(setting.text()).not.toContain('开窍丹')
  expect(save.element.disabled).toBe(true)
  await setting.setValue('0')
  expect(save.element.disabled).toBe(false)
  await save.trigger('click')
  expect(act).toHaveBeenCalledWith('/activities/default', { defaultActivity: { type: 'CRAFTING', targetCode: '回血丹' } })
  view.unmount()
})

it('locks the previous pill on an advanced recipe and keeps a saved formula isolated from the snapshot', async () => {
  const state = snapshot()
  const formula: Formula = alchemy.formulas['回春丹·进阶'].standard
  const other = copyFormula(formula)
  other.main.quantity = 2
  const saved: Alchemy = { ...state.alchemy!, formulas: {
    ...state.alchemy!.formulas, '回春丹·进阶': { ...state.alchemy!.formulas['回春丹·进阶'], saved: other },
  } }
  state.alchemy = saved
  const { view, button, act } = await setup('/crafting?target=回春丹·进阶', state)
  expect(view.text()).toContain('指定丹引')
  expect(view.find('[aria-label="药引药材"]').exists()).toBe(false)
  await button('我的丹方').trigger('click')
  await view.get('[aria-label="主药份数"]').setValue('3')
  expect(other.main.quantity).toBe(2)
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('previews whole batches in the inventory and disallows invalid or outdated quantities', async () => {
  const game = useGame()
  game.saved = snapshot()
  const inventory = { items: [pill], total: 1 }
  const quote = { available: true, reason: '', changes: [{ label: '丹毒', before: '35', after: '15' }], maxUsable: '2' }
  const query = vi.spyOn(game, 'query').mockResolvedValueOnce(inventory).mockResolvedValue(quote)
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const view = mount(Inventory, { props: { now: 0 }, global: { stubs: {
    RouterLink: RouterLinkStub, Modal: { template: '<div><slot /></div>' },
  } } })
  const button = (name: string) => view.findAll('button').find(b => b.text() === name)!
  await flushPromises()
  await view.get('.slot').trigger('click')
  await flushPromises()
  expect(view.text()).toContain('35 → 15')
  await view.get('input[inputmode="numeric"]').setValue('01')
  expect(button('使用').element.disabled).toBe(true)
  let late!: (v: unknown) => void
  query.mockReturnValueOnce(new Promise(resolve => { late = resolve }))
  await view.get('input[inputmode="numeric"]').setValue('1')
  query.mockResolvedValueOnce({ ...quote, available: false, reason: '丹毒不足', changes: [] })
  await view.get('input[inputmode="numeric"]').setValue('6')
  await flushPromises()
  late(quote)
  await flushPromises()
  expect(view.text()).toContain('本批不会扣药')
  expect(button('使用').element.disabled).toBe(true)
  await button('填入最大数量').trigger('click')
  await flushPromises()
  expect(query).toHaveBeenLastCalledWith('/inventory/use-preview', { stackId: 'pill', quantity: '2' }, 'POST')
  await button('使用').trigger('click')
  expect(act).toHaveBeenCalledWith('/inventory/use', { stackId: 'pill', quantity: '2' })
  view.unmount()
})

it('switches to the unprotected battle quote after the last shield, including a potential loss', () => {
  const plan = { periodMs: 20000, costCenti: 100, drops: {}, extraHidePpm: 0,
    afterGuard: { guardedRounds: 1, periodMs: 20000, costCenti: 665 } } as HuntRound
  const s = { ...snapshot(), activity: null, supplyCenti: 1430, pillCenti: 10000 }
  expect(forecast(s, plan)).toMatchObject({ rounds: '3', time: '00:01:00' })
  plan.afterGuard = { guardedRounds: 1, periodMs: 0, costCenti: 0 }
  expect(forecast(s, plan)).toMatchObject({ rounds: '1', time: '00:00:20' })
})
