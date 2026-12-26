import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { expect, it, vi } from 'vitest'
import App from '../src/App.vue'
import BattlePlanner from '../src/components/BattlePlanner.vue'
import Activity from '../src/pages/Activity.vue'
import type { BattlePreview, DuelTurn, Rotation } from '../src/duel'
import type { Snapshot, HuntRound } from '../src/types'
import { forecast, huntComparison } from '../src/hunting'
import { useGame } from '../src/store'

const first: DuelTurn = {
  number: 1, intent: '普攻', enemyFirst: false, incoming: 7, gathered: '土风火', pool: '土风火', left: '',
  shield: 0, blocked: 0, taken: 7, restored: 0, enemyRestored: 0, armor: 0, enemyShield: 0, burn: 0,
  sealed: false, hp: 93, enemyHp: 14, steps: [
    { command: 'SKILL', name: '碎石掌', element: '土', spent: '土风', affinity: true, chain: false,
      damage: 16, absorbed: 0, boostPpm: 150000, effect: '破甲 2', skipped: false },
    { command: 'DEFENSE', name: '防御', element: '', spent: '', affinity: false, chain: false,
      damage: 0, absorbed: 0, boostPpm: 0, effect: '未装备', skipped: true },
  ],
}
const templates: Record<string, Rotation> = {
  稳进: [['SKILL', 'DEFENSE', 'FOCUS']], 强攻: [['SKILL', 'SKILL']], 固守: [['BLOCK', 'SKILL']],
}
function battle(template = '稳进', enemy = '灰狼'): BattlePreview {
  return {
    periodMs: 20000, costCenti: template === '固守' ? 380 : 665, templates,
    elements: ['风', '火', '土', '木', '雷'], chainPpm: 250000, custom: template !== '稳进',
    actions: [
      { code: 'SKILL', name: '碎石掌', element: '土', cost: 2, limit: 2, effect: '破甲', available: true },
      { code: 'DEFENSE', name: '防御', element: '', cost: 1, limit: 1, effect: '未装备', available: false },
      { code: 'FOCUS', name: '蓄势', element: '', cost: 1, limit: 1, effect: '增伤', available: true },
      { code: 'BLOCK', name: '格挡', element: '', cost: 1, limit: 1, effect: '护盾', available: true },
    ],
    duel: { targetCode: enemy, enemy, method: '纳气诀', style: '基础', maxHp: 100, attack: 12, defense: 5,
      enemyMaxHp: 30, enemyAttack: 12, armor: 2, draw: 3, capacity: 7, maxTurns: 12,
      rotation: templates[template], outcome: 'WIN', turnCount: 2, hp: 93, enemyHp: 0,
      turns: [first, { ...first, number: 2, intent: '扑击', enemyHp: 0, taken: 0, steps: [
        { ...first.steps[0], damage: 14, absorbed: 4, chain: true, boostPpm: 400000 },
      ] }] },
  }
}
function hunt(plan = battle()): HuntRound {
  return { ...plan, rewardPpm: 2000000, extraHidePpm: 0, drops: { 魔兽皮: 1000000 } }
}
function saved(): Snapshot {
  return {
    characterId: '1', worldCode: 'default', name: '林泉', stateVersion: '1', settledAtMs: 0, attributes: {},
    equippedMethod: '纳气诀', equippedSkill: '碎石掌', arts: { 碎石掌: { level: 1 } }, inventory: [],
    supplyCenti: 10000, pillCenti: 10000, activity: null, masteries: {}, hunt: hunt(), wolfKills: '0',
    availableActivities: ['灰狼', '通灵猿'].map((targetCode, i) => ({
      type: 'HUNTING', targetCode, unlocked: i === 0, minStageIndex: i, inputs: {},
    })),
  } as unknown as Snapshot
}
function setup(plan = battle(), snapshot = saved()) {
  setActivePinia(createPinia())
  const game = useGame()
  game.saved = snapshot
  const query = vi.spyOn(game, 'query').mockResolvedValue({ battle: battle('固守') })
  const act = vi.spyOn(game, 'act').mockResolvedValue({ snapshot })
  const view = mount(BattlePlanner, { props: { snapshot, plan, type: 'HUNTING', targetCode: '灰狼', now: 0 } })
  const click = async (name: string) => {
    const button = view.findAll('button').find(b => b.text() === name)
    if (!button) throw Error('缺少操作 ' + name)
    await button.trigger('click')
    await flushPromises()
  }
  return { view, click, query, act }
}

it('compares a preset with the saved plan, preserves the draft over sync and saves only the slot order', async () => {
  const { view, query, act, click } = setup()
  expect(view.text()).toContain('合气')
  expect(view.text()).toContain('跳过 · 未装备')
  await click('编排战术')
  expect(query).not.toHaveBeenCalled()
  await click('固守')
  const body = { type: 'HUNTING', targetCode: '灰狼', rotation: templates.固守 }
  expect(query).toHaveBeenCalledWith('/combat/preview', body, 'POST')
  expect(view.text()).toContain('补给 6.65')
  expect(view.text()).toContain('补给 3.8')
  expect(view.text()).toContain('少用 2.85 点补给')
  await view.setProps({ plan: battle(), snapshot: { ...saved(), stateVersion: '2' } })
  expect(query).toHaveBeenCalledTimes(1)
  expect(act).not.toHaveBeenCalled()
  await click('保存战术')
  expect(act).toHaveBeenCalledExactlyOnceWith('/combat/tactics', body)
  expect(view.emitted('saved')).toHaveLength(1)
  view.unmount()
})

it('removes actions and rows, keeps empty lines, enforces limits and resets only the chosen target', async () => {
  const { view, query, act, click } = setup(battle('强攻'))
  await click('编排战术')
  expect(view.get('[aria-label^="添加碎石掌"]').attributes('disabled')).toBeDefined()
  expect(view.get('[aria-label^="添加防御"]').attributes('disabled')).toBeDefined()
  await view.get('[aria-label^="撤下第 1 招"]').trigger('click')
  await click('＋ 添一行')
  expect(query).toHaveBeenLastCalledWith('/combat/preview', expect.objectContaining({ rotation: [['SKILL'], []] }), 'POST')
  await view.get('[aria-label^="添加格挡"]').trigger('click')
  expect(query).toHaveBeenLastCalledWith('/combat/preview', expect.objectContaining({ rotation: [['SKILL'], ['BLOCK']] }), 'POST')
  await click('删本行')
  await click('清空本行')
  expect(query).toHaveBeenLastCalledWith('/combat/preview', expect.objectContaining({ rotation: [[]] }), 'POST')
  expect(templates.强攻).toEqual([['SKILL', 'SKILL']])
  query.mockResolvedValueOnce({ battle: battle() })
  await click('稳进')
  await click('恢复稳进')
  expect(act).toHaveBeenCalledExactlyOnceWith('/combat/tactics', { type: 'HUNTING', targetCode: '灰狼', rotation: [] })
  view.unmount()
})

it('ignores a late preview, allows retry and warns before saving a loss', async () => {
  const { view, query, act, click } = setup()
  let finish!: (data: unknown) => void
  query.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
  await click('编排战术')
  await click('强攻')
  expect(view.get('.decisions button').attributes('disabled')).toBeDefined()
  query.mockResolvedValueOnce(undefined)
  await click('固守')
  finish({ battle: battle('强攻') })
  await flushPromises()
  expect(view.text()).toContain('试招失败')
  expect(view.find('.result').exists()).toBe(false)
  const loss = battle('固守')
  loss.periodMs = loss.costCenti = 0
  loss.duel.outcome = 'LIMIT'
  query.mockResolvedValueOnce({ battle: loss })
  await click('重新试招')
  expect(view.text()).toContain('超时')
  expect(view.text()).toContain('保存后此目标将无法开新轮')
  expect(view.get('.result').text()).not.toContain('补给 0')
  await click('取消编辑')
  expect(view.text()).not.toContain('超时')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('keeps live, next and completed rounds separate and lets the player inspect any turn without mutations', async () => {
  const snapshot = saved()
  snapshot.activity = { activityId: '1', type: 'HUNTING', targetCode: '灰狼', periodMs: 20000, startedAtMs: 0,
    progressPpm: 550000, huntRound: hunt(battle('强攻')), roundNo: '1', combat: null, gains: {} }
  snapshot.lastBattle = { ...battle('固守'), atMs: 100 }
  const { view, query, act, click } = setup(battle(), snapshot)
  expect(view.text()).toContain('本轮 · 强攻')
  expect(view.text()).toContain('第 2 回合')
  expect(view.get('.opponent').text()).toContain('生命 14 / 30')
  expect(view.text()).not.toContain('交锋结束')
  await view.get('[aria-label^="查看第 2 回合"]').trigger('click')
  expect(view.text()).toContain('回合推演')
  expect(view.text()).toContain('连招')
  expect(view.text()).toContain('敌盾抵消 4')
  await view.get('[aria-label^="查看第 1 回合"]').trigger('click')
  expect(view.text()).toContain('受伤 7')
  await click('跟随进度')
  expect(view.text()).toContain('第 2 回合')
  expect(view.text()).not.toContain('交锋结束')
  await click('下轮试算')
  expect(view.text()).toContain('下轮 · 稳进')
  await click('上一场')
  expect(view.text()).toContain('上场 · 固守')
  expect(view.text()).toContain('上一场已于')
  await view.get('[aria-label^="查看第 2 回合"]').trigger('click')
  expect(view.text()).toContain('交锋结束')
  expect(query).not.toHaveBeenCalled()
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('does not show a one-shot kill before settlement and follows the next wolf on sync', async () => {
  const snapshot = saved()
  const plan = battle()
  plan.periodMs = 1000
  plan.duel.turnCount = 1
  plan.duel.turns = [{ ...plan.duel.turns[1], number: 1 }]
  const activity = { activityId: '1', type: 'HUNTING' as const, targetCode: '灰狼', periodMs: 1000,
    startedAtMs: 0, progressPpm: 0, huntRound: hunt(plan), roundNo: '0', combat: null, gains: {} }
  snapshot.activity = activity
  const { view, act, click } = setup(plan, snapshot)
  await view.setProps({ now: 999 })
  expect(view.text()).toContain('预计 1 回合获胜')
  expect(view.get('.opponent').text()).toContain('生命 30 / 30')
  expect(view.text()).not.toContain('交锋结束')
  expect(view.text()).not.toContain('造成')
  await view.setProps({ now: 1000 })
  expect(view.text()).toContain('等待结算')
  await view.setProps({ snapshot: { ...snapshot, settledAtMs: 1000, activity: { ...activity, roundNo: '1' },
    lastBattle: { ...plan, atMs: 1000 } } })
  expect(view.text()).toContain('交锋中')
  expect(view.get('.opponent').text()).toContain('生命 30 / 30')
  await click('上一场')
  expect(view.get('.opponent').text()).toContain('生命 0 / 30')
  expect(view.text()).toContain('交锋结束')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('polls every second only while viewing the active hunt and restores normal polling on exit', async () => {
  setActivePinia(createPinia())
  const game = useGame()
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { name: 'hunting', path: '/hunting', component: Activity },
  ] })
  await router.push({ name: 'hunting', query: { target: '灰狼' } })
  vi.spyOn(game, 'init').mockResolvedValue()
  const sync = vi.spyOn(game, 'synchronize').mockResolvedValue(true)
  vi.useFakeTimers()
  const view = mount(App, { shallow: true, global: { plugins: [router] } })
  try {
    game.saved = { ...saved(), activity: { activityId: '1', type: 'HUNTING', targetCode: '灰狼',
      periodMs: 2000, startedAtMs: 0, progressPpm: 0, huntRound: hunt(), roundNo: '0', combat: null, gains: {} } }
    game.phase = 'playing'
    await view.vm.$nextTick()
    await vi.advanceTimersByTimeAsync(2000)
    expect(sync).toHaveBeenCalledTimes(2)
    await router.push({ name: 'hunting', query: { target: '通灵猿' } })
    await vi.advanceTimersByTimeAsync(14999)
    expect(sync).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(1)
    expect(sync).toHaveBeenCalledTimes(3)
  } finally {
    view.unmount()
    vi.useRealTimers()
  }
})

it('follows the draft line independently of a live hunting round and identifies unused lines', async () => {
  const snapshot = saved()
  snapshot.activity = { activityId: '1', type: 'HUNTING', targetCode: '灰狼', periodMs: 20000, startedAtMs: 0,
    progressPpm: 550000, huntRound: hunt(battle('强攻')), roundNo: '1', combat: null, gains: {} }
  const { view, act, click } = setup(battle(), snapshot)
  const selectedTurn = () => view.get('.rounds strong').text()
  expect(selectedTurn()).toBe('第 2 回合')
  await click('编排战术')
  expect(selectedTurn()).toBe('第 1 回合')
  await click('＋ 添一行')
  expect(selectedTurn()).toBe('第 2 回合')
  await click('第 1 行')
  expect(selectedTurn()).toBe('第 1 回合')
  await view.get('[aria-label^="查看第 2 回合"]').trigger('click')
  expect(view.text()).not.toContain('跟随进度')
  await click('＋ 添一行')
  expect(view.text()).toContain('第 3 行未执行')
  expect(selectedTurn()).toBe('第 2 回合')
  await click('取消编辑')
  expect(view.text()).not.toContain('第 3 行未执行')
  expect(selectedTurn()).toBe('第 2 回合')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('counts only the current locked kill if the next round cannot be won', () => {
  const snapshot = saved()
  snapshot.activity = { activityId: '1', type: 'HUNTING', targetCode: '灰狼', periodMs: 20000, startedAtMs: 0,
    progressPpm: 500000, huntRound: hunt(), roundNo: '1', combat: null, gains: {} }
  const loss = hunt()
  loss.periodMs = loss.costCenti = 0
  loss.duel!.outcome = 'DEFEAT'
  expect(forecast(snapshot, loss, 0, '灰狼')).toMatchObject({ rounds: '1', time: '00:00:10', kills: 0, doses: 0 })
  expect(forecast(snapshot, loss, 0, '通灵猿').rounds).toBe('0')
  expect(huntComparison(snapshot, hunt(), loss)).toContainEqual({ key: '单轮耗时', before: '20 秒', after: '无法获胜' })
})

it('drops a stale target preview and clears the editor when changing role even at the same state version', async () => {
  setActivePinia(createPinia())
  const game = useGame()
  game.saved = saved()
  const response = (enemy: string) => ({ available: false, missing: [], monster: { name: enemy, map: '魔兽山脉' },
    hunt: hunt(battle('稳进', enemy)), battle: battle('稳进', enemy) })
  let finish!: (data: unknown) => void
  const query = vi.spyOn(game, 'query').mockResolvedValue(response('通灵猿'))
    .mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
  const router = createRouter({ history: createMemoryHistory(), routes: ['hunting', 'crafting', 'study']
    .map(name => ({ path: '/' + name, name, component: Activity })) })
  await router.push({ name: 'hunting', query: { target: '灰狼' } })
  const view = mount(Activity, { props: { type: 'HUNTING', now: 0 }, global: { plugins: [router] } })
  await router.push({ name: 'hunting', query: { target: '通灵猿' } })
  await flushPromises()
  finish(response('灰狼'))
  await flushPromises()
  expect(view.get('.opponent').text()).toContain('通灵猿')
  await view.get('.edit').trigger('click')
  expect(view.find('.decisions').exists()).toBe(true)
  expect(view.find('.hunt').exists()).toBe(false)
  expect(view.find('.work-actions').exists()).toBe(false)
  game.saved = { ...saved(), characterId: '2' }
  await flushPromises()
  expect(query).toHaveBeenCalledTimes(3)
  expect(view.find('.decisions').exists()).toBe(false)
  expect(view.get('.work-actions button').attributes('disabled')).toBeDefined()
  view.unmount()
})
