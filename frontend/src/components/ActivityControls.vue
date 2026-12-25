<script setup lang="ts">
import { computed } from 'vue'
import type { RouteLocationRaw } from 'vue-router'
import { label, target } from '../format'
import { useGame } from '../store'
import type { Activity, Option, Preview } from '../types'
import GameButton from './GameButton.vue'

const props = defineProps<{
  active: Activity | null; selected: Option; preview?: Preview; verb: string; back: RouteLocationRaw; failed: boolean
}>()
defineEmits<{ retry: [] }>()
const game = useGame()
const fallback = computed(() => {
  const next = game.saved?.defaultActivity
  if (!next || (props.preview?.battle && (next.type === 'HUNTING' || next.type === 'SECRET'))) return '空闲'
  return label(next)
})
async function start() {
  if (!props.preview?.available || props.failed) return
  const choice = target(props.selected)
  if (await game.act('/activities/start', choice)) game.notice = '已开始' + label(choice)
}
</script>

<template>
  <div class="controls">
    <button v-if="failed" @click="$emit('retry')">重新读取详情</button>
    <template v-else-if="preview && !(selected.toolUpgrade && active)">
      <p v-if="!preview.available" class="danger">{{ preview.reason }}</p>
      <p v-for="m in preview.missing" :key="m.itemCode" class="danger">{{ m.itemCode }} 还缺 {{ m.shortage }}</p>
      <p v-if="!active && game.saved?.activity">切换后会放弃{{ label(game.saved.activity) }}未完成的轮次，已入账收益保留。</p>
      <small>自然结束后 · {{ fallback }}。同目标或条件不足时空闲。</small>
    </template>
    <p v-else-if="!active">等待读取目标详情…</p>
    <div v-if="active || preview" class="work-actions">
      <GameButton v-if="active" danger :busy="game.busy" :disabled="game.locked"
        @click="game.act('/activities/stop', { activityId: active.activityId })">停止{{ verb }}</GameButton>
      <GameButton v-else primary :busy="game.busy" :disabled="game.locked || failed || !preview?.available" @click="start">
        {{ selected.toolUpgrade ? '开始升阶' : (game.saved?.activity ? '切换到' : '开始') + verb + (selected.targetCode ?? '') }}
      </GameButton>
      <RouterLink v-if="selected.type !== 'CULTIVATION'" :to="back">返回列表</RouterLink>
    </div>
  </div>
</template>

<style scoped>
.controls { display: grid; gap: 8px; margin-top: 8px; }
.controls p { margin: 0; }
</style>
