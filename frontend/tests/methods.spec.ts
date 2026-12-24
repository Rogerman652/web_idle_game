import { mount, flushPromises, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { expect, it, vi } from 'vitest'
import { request } from '../src/api'
import { useGame } from '../src/store'
import MethodLibrary from '../src/components/MethodLibrary.vue'

import { reactive } from 'vue'
const route = reactive({ query: { target: '' } })
vi.mock('vue-router', () => ({ useRoute: () => route }))
vi.mock('../src/api', async (original) => ({
  ...(await original<typeof import('../src/api')>()), request: vi.fn(),
}))

it('previews without spending, confirms learning, compares equipment and studies a non-primary method', async () => {
  route.query.target = ''
  setActivePinia(createPinia())
  const game = useGame()
  const api = vi.mocked(request)
  const attributes = { defense: 6, maxQi: 55, qi: 51, cultivationPerMinute: '66' }
  const level = { level: 1, xp: '0', requiredXp: '10' }
  const skill = { ...level, effectPpm: 1500000, cost: 9, cooldownMs: 6000 }
  const basic = {
    learned: true, available: false, grade: '黄阶低级', style: '基础', element: '无',
    bonuses: { maxQi: 50000 }, nextBonuses: { maxQi: 60000 },
    effectPpm: 100000, nextEffectPpm: 110000, passive: '斗技少耗 1 点斗气',
    skill, after: attributes, materials: [],
  }
  const iron = {
    ...basic, learned: false, available: true, style: '磐石', grade: '黄阶中级', element: '土',
    bonuses: { defense: 150000 }, nextBonuses: { defense: 170000 }, passive: '受伤减少 1',
    stage: '斗之气中期', stageMet: true, skill: { ...skill, cost: 10 },
    materials: [{ itemCode: '铁锭', required: '5', owned: '5', shortage: '0' }],
  }
  const snapshot = {
    characterId: 'test', worldCode: 'default', stateVersion: '1', equippedMethod: '纳气诀',
    equippedSkill: '碎石掌', arts: { 纳气诀: level, 碎石掌: skill }, attributes, availableActivities: [],
    methodCatalog: { 纳气诀: basic, 铁壁诀: iron },
  }
  const learned = {
    ...snapshot, stateVersion: '2', arts: { ...snapshot.arts, 铁壁诀: level },
    methodCatalog: { 纳气诀: basic, 铁壁诀: {
      ...iron, learned: true, available: false, after: { ...attributes, defense: 7, maxQi: 53 },
    } },
  }
  api.mockResolvedValueOnce({ authenticated: true, account: 'test', csrfToken: 'token' })
    .mockResolvedValueOnce({ snapshot }).mockResolvedValueOnce({ snapshot })
  await game.init()
  const wrapper = mount(MethodLibrary, {
    global: { stubs: { RouterLink: RouterLinkStub, Modal: { template: '<div><slot /></div>' } } },
  })
  async function click(text: string) {
    const button = wrapper.findAll('button').find(b => b.text() === text)
    expect(button, text).toBeTruthy()
    await button!.trigger('click')
    await flushPromises()
  }
  const before = api.mock.calls.length
  expect(wrapper.text()).not.toContain('永久感悟')
  await click('功法阁')
  await click('可解锁')
  expect(wrapper.get('.choice h3 .ink-icon + .method-element').text()).toBe('土')
  expect(wrapper.find('.choice h3 .seal').exists()).toBe(false)
  expect(wrapper.text()).not.toContain('学习功法')
  route.query.target = '铁壁诀'
  await flushPromises()
  expect(wrapper.get('.manual h3 .ink-icon + .method-element').text()).toBe('土')
  expect(wrapper.find('.manual h3 .seal').exists()).toBe(false)
  await click('学习功法')
  expect(wrapper.text()).toContain('铁锭 × 5')
  expect(api.mock.calls).toHaveLength(before)
  api.mockResolvedValueOnce({ snapshot: learned })
  await click('确认学习')
  expect(api.mock.calls.at(-1)?.slice(0, 2)).toEqual(['/arts/learn', { targetCode: '铁壁诀' }])
  expect(game.saved?.equippedMethod).toBe('纳气诀')
  api.mockResolvedValueOnce({ snapshot: learned })
  await click('开始参悟')
  expect(api.mock.calls.at(-1)?.slice(0, 2)).toEqual(['/activities/start', { type: 'STUDY', targetCode: '铁壁诀' }])
  await click('装备')
  expect(wrapper.text()).toContain('6 → 7')
  expect(wrapper.text()).toContain('9 → 10')
  expect(game.saved?.equippedMethod).toBe('纳气诀')
  api.mockResolvedValueOnce({ snapshot: { ...learned, stateVersion: '3', equippedMethod: '铁壁诀' } })
  await click('确认装备')
  expect(api.mock.calls.at(-1)?.slice(0, 2)).toEqual(['/arts/equip', { targetCode: '铁壁诀' }])
  expect(wrapper.text()).toContain('主修 · 铁壁诀')
  wrapper.unmount()
})

it('shows active insights, previews inheritance without mutation and renders the learned progress', async () => {
  route.query.target = ''
  setActivePinia(createPinia())
  const game = useGame()
  const api = vi.mocked(request)
  const basic = {
    learned: true, element: '火', style: '烈焰', bonuses: {}, nextBonuses: {}, materials: [],
    effectPpm: 120000, nextEffectPpm: 130000, insight: { stat: 'attack', bonusPpm: 10000, active: false },
  }
  const next = {
    ...basic, learned: false, available: true, prerequisite: '赤炎诀', requiredLevel: 3, ownedLevel: 3,
    insight: { stat: 'attack', bonusPpm: 20000, active: false },
    inheritance: { ratioPpm: 50000, totalXp: '22.5', level: 2, xp: '12.5', requiredXp: '20' },
  }
  const snapshot = {
    characterId: 'test', worldCode: 'default', stateVersion: '1', equippedMethod: '赤炎诀',
    equippedSkill: '碎石掌', attributes: {}, insights: { cultivation: 10000 },
    arts: { 纳气诀: { level: 10, xp: '0', requiredXp: '0' }, 赤炎诀: { level: 3, xp: '0', requiredXp: '30' } },
    methodCatalog: {
      纳气诀: { ...basic, element: '无', insight: { stat: 'cultivation', bonusPpm: 10000, active: true } },
      赤炎诀: basic, 烈焰诀: next,
    },
  }
  api.mockResolvedValueOnce({ authenticated: true, account: 'test', csrfToken: 'token' })
    .mockResolvedValueOnce({ snapshot }).mockResolvedValueOnce({ snapshot })
  await game.init()
  const wrapper = mount(MethodLibrary, {
    global: { stubs: { RouterLink: RouterLinkStub, Modal: { template: '<aside><slot /></aside>' } } },
  })
  expect(wrapper.get('.insights').text()).toContain('修炼效率 +1%')
  expect(wrapper.text()).toContain('感悟已生效')
  const before = api.mock.calls.length
  const click = async (title: string) => {
    await wrapper.findAll('button').find(b => b.text() === title)!.trigger('click')
    await flushPromises()
  }
  await click('功法阁')
  route.query.target = '烈焰诀'
  await flushPromises()
  expect(wrapper.text()).toContain('Lv.1 主修时')
  expect(wrapper.text()).toContain('圆满感悟 · 攻击 +2%')
  expect(wrapper.get('.inheritance').text()).toContain('传承 5%（22.5 经验）')
  await click('学习功法')
  expect(wrapper.get('aside').text()).toContain('学会后 Lv.2，12.5 / 20')
  expect(api.mock.calls.length).toBe(before)
  api.mockResolvedValueOnce({ snapshot: {
    ...snapshot, stateVersion: '2', arts: { ...snapshot.arts, 烈焰诀: next.inheritance },
    methodCatalog: { ...snapshot.methodCatalog, 烈焰诀: { ...next, learned: true, inheritance: undefined } },
  } })
  await click('确认学习')
  expect(wrapper.text()).toContain('熟练度 Lv.2')
  expect(wrapper.text()).toContain('12.5 / 20')
  expect(wrapper.find('.inheritance').exists()).toBe(false)
  wrapper.unmount()
})

it('filters combat slots and confirms an atomic local preset with empty optional slots', async () => {
  route.query.target = ''
  setActivePinia(createPinia())
  const game = useGame()
  const api = vi.mocked(request)
  const level = { level: 1, xp: '0', requiredXp: '10', effectPpm: 1500000 }
  const snapshot = {
    characterId: 'loadout', worldCode: 'default', stateVersion: '1', equippedMethod: '纳气诀',
    equippedSkill: '碎石掌', equippedSkills: { SKILL: '碎石掌' }, skillCaps: { attack: 50000 },
    arts: { 纳气诀: level, 碎石掌: level }, attributes: {}, availableActivities: [],
    methodCatalog: {
      纳气诀: { learned: true, element: '无' },
      碎石掌: { learned: true, slot: 'SKILL', style: '攻击' },
      猛虎拳: { available: true, slot: 'SKILL', style: '攻击', element: '攻', materials: [{ itemCode: '魔兽皮', required: '1' }] },
      铁布衫: { slot: 'DEFENSE', style: '防御' },
    },
  }
  api.mockResolvedValueOnce({ authenticated: true, account: 'test', csrfToken: 'token' })
    .mockResolvedValueOnce({ snapshot }).mockResolvedValueOnce({ snapshot })
  await game.init()
  const wrapper = mount(MethodLibrary, {
    global: { stubs: { RouterLink: RouterLinkStub, Modal: { template: '<div><slot /></div>' } } },
  })
  async function press(text: string) {
    await wrapper.findAll('button').find(b => b.text() === text)!.trigger('click')
    await flushPromises()
  }
  const before = api.mock.calls.length
  await press('我的斗技')
  await press('攻击')
  const tiger = wrapper.findAll('.choice h3').find(title => title.text().includes('猛虎拳'))
  expect(tiger?.get('.ink-icon + .method-element').text()).toBe('攻')
  expect(wrapper.find('.choice h3 .seal').exists()).toBe(false)
  expect(wrapper.text()).toContain('猛虎拳')
  expect(wrapper.text()).not.toContain('铁布衫')
  await press('保存当前搭配')
  await press('切换搭配')
  expect(api.mock.calls.length).toBe(before)
  api.mockResolvedValueOnce({ snapshot: { ...snapshot, stateVersion: '2' } })
  await press('确认切换')
  expect(api.mock.calls.at(-1)?.slice(0,2)).toEqual(['/arts/equip', { targetCode: '搭配|纳气诀|碎石掌|||' }])
  route.query.target = '猛虎拳'
  await flushPromises()
  expect(wrapper.get('.manual h3 .ink-icon + .method-element').text()).toBe('攻')
  expect(wrapper.find('.manual h3 .seal').exists()).toBe(false)
  await press('学习斗技')
  expect(wrapper.text()).toContain('魔兽皮 × 1')
  wrapper.unmount()
  localStorage.removeItem('fishminer.arts.default.loadout.1')
})
