import { enableAutoUnmount, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, expect, it, vi } from 'vitest'
import DeveloperClock from '../src/components/DeveloperClock.vue'
import { useGame } from '../src/store'

enableAutoUnmount(afterEach)

function setup() {
  setActivePinia(createPinia())
  const game = useGame()
  const act = vi.spyOn(game, 'act').mockResolvedValue(undefined)
  const view = mount(DeveloperClock, {
    attachTo: document.body,
    props: { speed: 1, now: 1000 },
    global: {
      stubs: {
        Modal: { props: ['title'], template: '<dialog open>{{ title }}<slot /><button @click="$emit(\'close\')">关闭</button></dialog>' },
      },
    },
  })
  const button = (label: string) => view.findAll('button').find(b => b.text() === label)!
  return { game, view, act, button }
}

it('shows the current multiplier while collapsed and switches speed without confirmation', async () => {
  const { view, act, button } = setup()
  expect(view.get('#clock-options').isVisible()).toBe(false)
  await button('加速 · 1×').trigger('click')
  expect(view.get('#clock-options').isVisible()).toBe(true)
  expect(button('1×').element.disabled).toBe(true)
  for (const rate of [10, 60, 360, 3600, 1]) {
    await button(rate + '×').trigger('click')
    expect(act).toHaveBeenLastCalledWith('/game/test-clock', { speedPpm: rate * 1_000_000 })
    await view.setProps({ speed: rate })
    expect(button(rate + '×').attributes('aria-pressed')).toBe('true')
    expect(view.get('[aria-expanded]').text()).toContain(rate + '×')
  }
  expect(act).toHaveBeenCalledTimes(5)
  expect(view.find('dialog').exists()).toBe(false)
})

it.each([
  ['1 小时', 3_600_000],
  ['6 小时', 21_600_000],
  ['1 天', 86_400_000],
  ['2 天', 172_800_000],
  ['7 天', 604_800_000],
] as const)('confirms a fixed jump of %s exactly once even at 60×', async (label, advanceMs) => {
  const { view, game, act, button } = setup()
  await view.setProps({ speed: 60 })
  await button('加速 · 60×').trigger('click')
  await button('+' + label).trigger('click')
  expect(view.get('dialog').text()).toContain('无法撤销')
  await button('关闭').trigger('click')
  expect(view.find('dialog').exists()).toBe(false)
  await button('+' + label).trigger('click')
  expect(act).not.toHaveBeenCalled()
  game.busy = true
  await view.vm.$nextTick()
  const confirm = button('确认快进 ' + label)
  expect(confirm.element.disabled).toBe(true)
  expect(button('10×').element.disabled).toBe(true)
  game.busy = false
  await view.vm.$nextTick()
  await Promise.all([confirm.trigger('click'), confirm.trigger('click')])
  expect(act).toHaveBeenCalledExactlyOnceWith('/game/test-clock', { advanceMs })
  expect(view.find('dialog').exists()).toBe(false)
})
