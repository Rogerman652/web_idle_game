import { mount } from '@vue/test-utils'
import { expect, it } from 'vitest'
import ProductionDifficulty from '../src/components/ProductionDifficulty.vue'

it('labels each difficulty band, prioritizing the actual unlock condition', async () => {
  const view = mount(ProductionDifficulty, { props: { skill: '挖矿', rank: 1, difficulty: 1, unlocked: false } })
  expect(view.text()).toContain('一阶难度 · 未解锁')
  for (const [i, label] of ['适宜', '熟练', '简单', '轻松', '精通', '完全掌握'].entries()) {
    await view.setProps({ rank: i + 1, unlocked: true })
    expect(view.text()).toContain('一阶难度 · ' + label)
  }
  view.unmount()
})

it('shows the supplied speed and experience separately from mastery, and handles caps', async () => {
  const detail = { speedPpm: 7000000, xpPpm: 20000, periodMs: 7500, masteryMaxed: false }
  const view = mount(ProductionDifficulty, { props: {
    skill: '炼丹', rank: 4, difficulty: 1, unlocked: true, detail,
  } })
  expect(view.text()).toContain('一品难度 · 轻松')
  expect(view.text()).toContain('炼丹 · 四品')
  expect(view.text()).toContain('跨阶提速 +700%')
  expect(view.text()).toContain('480 轮/小时')
  expect(view.text()).toContain('技能经验 2% · 熟练度经验 100%')
  expect(view.text()).toContain('再减半')
  await view.setProps({ rank: 11, detail: { ...detail, masteryMaxed: true } })
  expect(view.text()).toContain('宗师')
  expect(view.text()).toContain('技能经验 已满级 · 熟练度经验 已满级')
  await view.setProps({ unlocked: false })
  expect(view.text()).not.toContain('轮/小时')
  view.unmount()
})
