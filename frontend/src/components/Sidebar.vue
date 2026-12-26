<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useGame } from '../store'
import { link } from '../navigation'
import { elapsed } from '../hunting'
import { duration, label, same, target } from '../format'
import { describeFormula, formulaKey } from '../alchemy'
import ProgressBar from './ProgressBar.vue'
import GainList from './GainList.vue'
import GameButton from './GameButton.vue'
import GamePanel from './GamePanel.vue'
const props = defineProps<{ now: number }>()
const game = useGame()
const s = computed(() => game.saved!)
const current = computed(() => s.value.activity)
const currentOption = computed(() => s.value.availableActivities.find(t => same(t, current.value)))
const options = computed(() => s.value.availableActivities.filter((a) => a.unlocked && a.remainingPills !== 0))
// 普通选项只表示标准方。已有自配方或已炼足的默认目标必须由玩家主动替换。
const keepCurrent = computed(() => {
  const current = s.value.defaultActivity
  return current && (current.formula || !options.value.some(t => same(t, current))) ? current : null
})
const KEEP_CURRENT = -2
const choice = ref(-1)
watch(
  () => [s.value.defaultActivity?.type, s.value.defaultActivity?.targetCode,
    formulaKey(s.value.defaultActivity?.formula), options.value.length].join(':'),
  () => {
    choice.value = keepCurrent.value ? KEEP_CURRENT : options.value.findIndex((t) => same(t, s.value.defaultActivity))
  },
  { immediate: true },
)
const round = computed(() => elapsed(s.value, props.now))
async function setDefault() {
  if (choice.value === KEEP_CURRENT) return
  const item = options.value[choice.value]
  if (await game.act('/activities/default', { defaultActivity: item ? target(item) : null }))
    game.notice = '默认活动已保存。'
}
</script>
<template>
  <GamePanel title="挂机详情">
    <template v-if="current">
      <RouterLink :to="link(currentOption ?? current)" class="accent">{{ label(current) }}</RouterLink>
      <small v-if="current.formula">{{ describeFormula(current.formula) }}</small>
      <div class="split">
        <span>已用时间</span><b>{{ duration(now - current.startedAtMs) }}</b>
      </div>
      <ProgressBar
        v-if="current.periodMs > 0"
        :title="currentOption?.toolUpgrade ? '预计升阶剩余' : '预计本轮剩余'"
        :caption="round >= current.periodMs ? '等待结算' : duration(current.periodMs - round)"
        :value="round"
        :max="current.periodMs"
      />
      <p v-if="current.periodMs > 0 && !currentOption?.toolUpgrade">
        已结算 {{ current.roundNo }} 轮 · {{ (current.periodMs / 1000).toFixed(2) }} 秒 / 轮
      </p>
      <template v-if="current.type === 'CULTIVATION'">
        <p v-if="s.attributes.growth?.storing">储备增长 {{ Number(s.attributes.cultivationPerMinute) / 2 }} / 分钟</p>
        <p v-else>修炼效率 {{ s.attributes.cultivationPerMinute }} / 分钟</p>
      </template>
    </template>
    <div v-else class="idle">
      <span>空闲</span>
      <p>当前未挂机，修为不会自动增长。</p>
      <RouterLink to="/cultivation">前往修炼 →</RouterLink>
    </div>
    <p v-if="s.stopReason">上次停止 · {{ s.stopReason }}</p>
    <p v-if="s.buffUntilMs && s.buffUntilMs > now">凝神丹剩余 {{ duration(s.buffUntilMs - now) }}</p>
    <details>
      <summary>默认活动 · {{ s.defaultActivity ? label(s.defaultActivity) : '关闭' }}</summary>
      <small v-if="s.defaultActivity?.formula">{{ describeFormula(s.defaultActivity.formula) }}</small>
      <select v-model="choice" aria-label="默认活动">
        <option v-if="keepCurrent" :value="KEEP_CURRENT">保留当前 · {{ label(keepCurrent) }}</option>
        <option :value="-1">关闭</option>
        <option v-for="(t, i) in options" :key="label(t)" :value="i">{{ label(t) }}</option>
      </select>
      <small v-if="s.alchemy && options[choice]?.skill === '炼丹'">这里保存标准方。请在丹方详情设置自配方。</small>
      <p>
        仅在自然结束时尝试。相同目标或条件不足时保持空闲，手动停止不会自动开始。缺药停战后不会自动重返狩猎。
      </p>
      <GameButton :disabled="game.locked || choice === KEEP_CURRENT" @click="setDefault">保存设置</GameButton>
    </details>
  </GamePanel>
  <GamePanel title="当前累计">
    <GainList v-if="current" :gains="current.gains" />
    <p v-else>暂无进行中的活动</p>
    <RouterLink to="/reports?scope=current">查看挂机记录 →</RouterLink>
  </GamePanel>
</template>
