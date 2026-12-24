import { mount, flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { expect, it, vi } from 'vitest'
import Forge from '../src/pages/Forge.vue'
import Activity from '../src/pages/Activity.vue'
import { useGame } from '../src/store'
import type { Snapshot } from '../src/types'

async function setup(path = '/crafting') {
  setActivePinia(createPinia())
  const game = useGame()
  const sword = { type: 'CRAFTING', targetCode: '铁剑', skill: '炼器', periodMs: 60000, actualPeriodMs: 57143,
    level: 1, category: '装备', slot: '武器', inputs: { 铁锭: 2 }, unlocked: true, maxRounds: '4', successPpm: 1000000 }
  const level = { level: 25, xp: '3', requiredXp: '630' }
  game.saved = {
    availableActivities: [sword, { ...sword, targetCode: '铁甲', slot: '护甲', unlocked: false },
      { ...sword, targetCode: '铁锭', skill: '材料加工', inputs: { 铁矿石: 3 }, category: '材料' }],
    skills: { 炼器: level }, masteries: { 铁剑: level }, arts: {}, attributes: {}, settledAtMs: 1000,
    inventory: [
      { itemCode: '铁剑', quantity: '1', quality: '普通', slot: '武器' },
      { itemCode: '铁剑', quantity: '3', quality: '普通' },
      { itemCode: '铁锭', quantity: '8' },
      { itemCode: '炼器炉', name: '炼器炉', category: '工具', slot: '炼器', speedPpm: 0 },
    ],
    activity: { ...sword, activityId: 'original', roundNo: '4', progressPpm: 500000, periodMs: 57143, gains: { 铁剑熟练度: '20', 节省轮次: '2' } },
  } as unknown as Snapshot
  const query = vi.spyOn(game, 'query').mockResolvedValue({
    periodMs: 57143, successPpm: 1000000, available: true, maxRounds: '4', baseQuantity: 1,
    savingPpm: 50000, qualityPpm: { 普通: 650000 }, qualityDetails: { 普通: { value: 5, essence: 1 } },
    masteryRewards: [{ level: 25, effect: '节省率提高' }, { level: 50, effect: '稀有品质概率提高' }],
  })
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const router = createRouter({ history: createMemoryHistory(), routes: [
    { path: '/crafting', name: 'crafting', component: Activity, props: { type: 'CRAFTING' } },
    { path: '/forge', name: 'forge', component: Forge }, { path: '/inventory', component: Activity },
  ] })
  await router.push(path)
  const view = mount({ components: { RouterView }, props: ['now'], template: '<RouterView :now="now" />' },
    { props: { now: 2000 }, global: { plugins: [router] } })
  return { game, query, act, view, router }
}

it('only navigates on selection, separates worn stock, displays real progress and stops the right instance', async () => {
  const { view, query, act, game, router } = await setup('/forge')
  expect(query).not.toHaveBeenCalled()
  expect(view.find('.work-actions').exists()).toBe(false)
  await view.get('.choice').trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.query.target).toBe('铁剑')
  expect(view.find('.choices').exists()).toBe(false)
  expect(view.text()).toContain('背包持有 3 件')
  expect(view.text()).toContain('已穿戴 1 件')
  expect(view.get('.next').text()).toContain('稀有品质概率提高')
  expect(view.text()).toContain('57.143 秒')
  expect(view.text()).toContain('预计剩余 27.6 秒')
  expect(view.text()).toContain('本次已结算 4 轮')
  expect(view.text()).toContain('已节省铁锭4')
  await view.setProps({ now: 62000 })
  expect(view.text()).toContain('等待结算')
  await view.get('.back-link').trigger('click')
  await flushPromises()
  expect(view.find('.choices').exists()).toBe(true)
  expect(game.saved?.activity?.activityId).toBe('original')
  expect(act).not.toHaveBeenCalled()
  await router.push('/crafting?target=铁剑')
  await flushPromises()
  expect(router.currentRoute.value.name).toBe('forge')
  await view.get('.work-actions button').trigger('click')
  expect(act).toHaveBeenCalledWith('/activities/stop', { activityId: 'original' })
  view.unmount()
})

it('keeps browsing read-only for locked, invalid and material targets and retains the original on failed switch', async () => {
  const { view, query, act, game, router } = await setup()
  expect(view.text()).not.toContain('铁剑')
  query.mockResolvedValueOnce({ available: false, reason: '未解锁', missing: [{ itemCode: '铁锭', shortage: '2' }] })
  await router.push('/crafting?target=铁甲')
  await flushPromises()
  expect(view.get('.work-actions button').attributes('disabled')).toBeDefined()
  expect(view.text()).toContain('铁锭 还缺 2')
  expect(view.text()).not.toContain('本次已结算')
  await view.get('.work-block a[href*="target"]').trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.query.target).toBe('铁锭')
  expect(act).not.toHaveBeenCalled()
  await view.get('.work-actions button').trigger('click')
  expect(act).toHaveBeenCalledWith('/activities/start', { type: 'CRAFTING', targetCode: '铁锭' })
  expect(game.saved?.activity?.activityId).toBe('original')
  await router.push('/crafting?target=失效目标')
  expect(view.text()).toContain('已不可用')
  expect(view.find('.work-actions').exists()).toBe(false)
  view.unmount()
})

it('keeps tools in their own forge tab and returns to that tab from the recipe', async () => {
  const { game, view, router, act } = await setup()
  const s = game.saved!
  const tool = { ...s.availableActivities[0], targetCode: '二阶矿镐', category: '工具', slot: '挖矿',
    itemCode: '二阶矿镐', tier: 2, toolUpgrade: { current: '矿镐', currentTier: 1, maxTier: 5,
      requiredLevel: 10, speedPpm: 100000, successPpm: 0 } }
  game.saved = { ...s, availableActivities: [...s.availableActivities, tool] }
  await flushPromises()
  expect(view.findAll('.choice')).toHaveLength(1)
  expect(view.text()).toContain('铁锭')
  await router.push('/forge?tab=tools')
  await flushPromises()
  expect(view.findAll('.choice')).toHaveLength(1)
  expect(view.text()).toContain('二阶矿镐')
  expect(view.text()).not.toContain('不计节省')
  await view.get('.choice').trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.query).toEqual({ tab: 'tools', target: '二阶矿镐' })
  expect(view.text()).toContain('矿镐 → 二阶矿镐')
  expect(view.text()).toContain('开始升阶')
  expect(view.text()).not.toMatch(/每轮|可尝试|双倍|节省率|背包持有/)
  game.saved = { ...game.saved!, activity: { ...s.activity!, targetCode: tool.targetCode } }
  await flushPromises()
  expect(view.text()).toContain('停止升阶')
  expect(view.text()).not.toMatch(/已结算|已节省|每轮|解锁条件/)
  expect(view.text()).toContain('预计剩余')
  const maxed = { ...tool, toolUpgrade: { ...tool.toolUpgrade, current: '二阶矿镐', currentTier: 2, maxTier: 2 } }
  game.saved = { ...s, availableActivities: [maxed] }
  await flushPromises()
  expect(view.text()).toContain('已满阶')
  expect(view.find('.work-actions').exists()).toBe(false)
  await view.get('.back-link').trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.query).toEqual({ tab: 'tools' })
  expect(view.get('.choice').text()).toContain('已满阶')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})

it('links different recipes for one product and keeps mastery separate without switching', async () => {
  const { view, game, router, query, act } = await setup()
  const s = game.saved!
  const fields = { skillTier: 5, difficultyTier: 3, tierSpeedPpm: 3000000, skillXpPpm: 100000 }
  const recipe = { ...s.availableActivities[0], ...fields, category: '消耗品', skill: '炼丹', slot: '',
    itemCode: '生肌丹', targetCode: '生肌丹', inputs: { 凝血精华: 1 }, level: 20, actualPeriodMs: 30000 }
  s.availableActivities = [recipe, { ...recipe, targetCode: '生肌丹·进阶', inputs: { 回春丹: 1 }, actualPeriodMs: 30000 }]
  s.inventory.push({ ...s.inventory[1], itemCode: '生肌丹', quantity: '9' })
  s.masteries['生肌丹·进阶'] = { level: 12, xp: '4', requiredXp: '149' }
  game.saved = { ...s, stateVersion: '2' }
  query.mockResolvedValue({ ...fields, periodMs: 30000, successPpm: 900000, available: true,
    maxRounds: '1', baseQuantity: 1, extraPpm: 0, savingPpm: 0 })
  await flushPromises()
  const choices = view.findAll('.choice')
  expect(choices).toHaveLength(2)
  expect(choices[1].text()).toContain('三品难度 · 简单')
  expect(choices[1].text()).toContain('持有 9')
  await choices[1].trigger('click')
  await flushPromises()
  expect(view.text()).toContain('背包持有 9 件')
  expect(view.text()).toContain('熟练度 Lv.12')
  expect(view.text()).toContain('跨阶提速 +300%')
  expect(view.text()).toContain('技能经验 10%')
  expect(view.text()).toContain('30 秒 / 轮')
  await view.get('.work-block .chips a').trigger('click')
  await flushPromises()
  expect(router.currentRoute.value.query.target).toBe('生肌丹')
  expect(view.text()).toContain('尚未练习')
  expect(act).not.toHaveBeenCalled()
  view.unmount()
})
