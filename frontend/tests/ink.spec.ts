import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import { inkIcon } from '../src/ink'
import { items } from '../../game-config/test-v20/items.json'
import { items as currentItems } from '../../game-config/test-v25/items.json'
import { monsters } from '../../game-config/test-v20/combat.json'
import { secrets } from '../../game-config/test-v20/secrets.json'
import { arts } from '../../game-config/test-v20/arts.json'
import { pages } from '../src/navigation'
import type { Item } from '../src/types'
import ItemSlot from '../src/components/ItemSlot.vue'
import InkIcon from '../src/components/InkIcon.vue'

it('resolves navigation artwork and keeps new page labels on image failure', async () => {
  const labels: Record<string, string> = { secret: '秘', forge: '器', equipment: '装', book: '鉴', market: '市', commerce: '商', garden: '府' }
  expect(pages.filter(p => !labels[p.id])).toHaveLength(8)
  expect(pages.map(p => p.id)).toEqual(expect.arrayContaining(Object.keys(labels)))
  expect(pages.find(p => p.id === 'secret')?.title).toBe('秘境')
  for (const page of pages) {
    if (labels[page.id]) {
      const icon = mount(InkIcon, { props: { group: 'navigation', code: page.id } })
      await icon.get('img').trigger('error')
      expect(icon.text()).toBe(labels[page.id])
    }
    expect(inkIcon('navigation', page.id)).toContain('/navigation/' + page.id + '.png')
  }
})

it('resolves every test-v1 talent and item to a distinct PNG', () => {
  const talents = ['根骨', '悟性', '资质', '福缘', '灵魂力']
  const items = [
    '凝血草', '聚灵草', '百年凝血草', '铁矿石', '铁锭', '魔兽皮', '精制兽皮', '一阶魔核',
    '回血丹', '回气丹', '聚灵丹', '聚气散', '凝神丹', '铁剑', '铁甲', '狼牙坠',
    '药锄', '二阶药锄', '矿镐', '二阶矿镐', '丹炉', '二阶丹炉', '加工台', '二阶加工台', '炼器炉', '二阶炼器炉',
  ]
  const images = [
    ...talents.map((code) => inkIcon('talents', code)),
    ...items.map((code) => inkIcon('items', code)),
  ]
  expect(images).not.toContain(undefined)
  expect(new Set(images).size).toBe(images.length)
  expect(inkIcon('items', '二阶矿镐')).toContain('/items/pickaxe-ii.png')
})

it('keeps item text and click behavior on missing or failed artwork and updates a reused slot', async () => {
  const item: Item = {
    stackId: '1', itemCode: '铁剑', name: '铁剑', category: '装备', quality: '优良', quantity: '2',
    slot: null, equipSlot: '武器', stat: 'attack', value: 1, tier: 1, speedPpm: 0, successPpm: 0,
  }
  const slot = mount(ItemSlot, { props: { item } })
  expect(slot.get('img').attributes('alt')).toBe('')
  await slot.get('img').trigger('error')
  expect(slot.find('img').exists()).toBe(false)
  expect(slot.get('.ink-icon').text()).toBe('铁')
  expect(slot.text()).toContain('铁剑 × 2')
  expect(slot.text()).toContain('优良')
  await slot.trigger('click')
  expect(slot.emitted('click')).toHaveLength(1)
  await slot.setProps({ item: { ...item, itemCode: '测试物品', name: '测试物品' } })
  expect(slot.find('img').exists()).toBe(false)
  expect(slot.get('.ink-icon').text()).toBe('测')
  expect(slot.text()).toContain('测试物品 × 2')
  await slot.setProps({ item: { ...item, itemCode: '铁甲', name: '铁甲' } })
  expect(slot.get('img').attributes('src')).toContain('/items/iron-armor.png')
})

it('maps every test-v20 item, monster, art and secret to its own image', () => {
  const codes = [items, monsters, arts, secrets].flatMap(group => Object.keys(group))
  const images = codes.map(code => inkIcon('items', code))
  expect(images).toHaveLength(225)
  expect(images).not.toContain(undefined)
  expect(new Set(images).size).toBe(codes.length)
})

it('maps all four new pills to distinct images without reusing an existing item', () => {
  const current = Object.keys(currentItems).map(name => inkIcon('items', name))
  expect(current).toHaveLength(142)
  expect(current).not.toContain(undefined)
  expect(new Set(current).size).toBe(current.length)
})
