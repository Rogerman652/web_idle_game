import { mount, RouterLinkStub } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, expect, it, vi } from 'vitest'
import { useGame } from '../src/store'
import CollectionBook, { type BookView } from '../src/pages/CollectionBook.vue'
import type { Snapshot } from '../src/types'

beforeEach(() => setActivePinia(createPinia()))

function setup(title = '') {
  const game = useGame()
  const book: BookView = {
    entries: [
      { name: '凝血草', category: '材料', count: '0' },
      { name: '铁矿石', category: '材料', count: '9007199254740993' },
      { name: '灰狼', category: '魔兽', count: '2' },
    ],
    achievements: [
      { name: '初探山野', metric: '材料种数', goal: 1, progress: '1', unlocked: true },
      { name: '山中猎手', metric: '击败魔兽次数', goal: 10, progress: '2', unlocked: false },
    ],
    title, drops: { 灰狼: ['魔兽皮'] },
  }
  const option = { level: 1, periodMs: 30000, quantity: 1, rareItem: null, unlocked: true }
  game.saved = {
    book, availableActivities: [
      { ...option, type: 'GATHERING', skill: '采药', targetCode: '凝血草', inputs: {} },
      { ...option, type: 'CRAFTING', skill: '炼丹', targetCode: '回血丹', inputs: { 凝血草: 3 } },
    ],
  } as Snapshot
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const view = mount(CollectionBook, {
    global: { stubs: { RouterLink: RouterLinkStub, Modal: { template: '<section><slot /></section>' } } },
  })
  const button = (name: string) => view.findAll('button').find(b => b.text().includes(name))!
  return { act, view, button }
}

it('filters discoveries without changing the denominator and links to both source and recipe', async () => {
  const { act, view, button } = setup()
  expect(view.text()).toContain('66.7%')
  expect(view.text()).toContain(9007199254740993n.toLocaleString())
  await button('材料').trigger('click')
  await view.get('input[type=checkbox]').setValue(true)
  await view.get('input[type=search]').setValue('凝')
  expect(view.findAll('.entries button')).toHaveLength(1)
  await button('凝血草').trigger('click')
  expect(view.text()).toContain('66.7%')
  expect(view.findAllComponents(RouterLinkStub).map(l => l.props('to'))).toEqual([
    { name: 'gathering', query: { target: '凝血草' } },
    { name: 'crafting', query: { target: '回血丹' } },
  ])
  expect(act).not.toHaveBeenCalled()
})

it('only offers unlocked titles and sends the server target for both actions', async () => {
  for (const [title, label, action] of [['', '佩戴', 'book.wear'], ['初探山野', '摘下', 'book.clear']]) {
    const { act, view, button } = setup(title)
    await button('成就与称号').trigger('click')
    expect(view.findAll('article button')).toHaveLength(1)
    await button(label).trigger('click')
    expect(act).toHaveBeenCalledWith('/estate/action', { action, target: '初探山野', quantity: '1' })
    vi.restoreAllMocks()
  }
})
