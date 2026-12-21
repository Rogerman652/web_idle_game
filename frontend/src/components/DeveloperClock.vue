<script setup lang="ts">
import { time } from '../format'
import { useGame } from '../store'
import GameButton from './GameButton.vue'

defineProps<{ speed: number; now: number }>()
const game = useGame()
const speeds = [1, 10, 60, 360, 3600]
const jumps = [
  { hours: 1, label: '1 小时' },
  { hours: 6, label: '6 小时' },
  { hours: 24, label: '1 天' },
  { hours: 168, label: '7 天' },
]

async function advance(jump: (typeof jumps)[number]) {
  const data = await game.act('/game/test-clock', { advanceMs: jump.hours * 3_600_000 })
  if (data) game.notice = '已快进 ' + jump.label + '，结算至 ' + time(data.snapshot.settledAtMs)
}
</script>

<template>
  <details class="panel developer-clock">
    <summary>
      开发者测试 · <strong class="accent">{{ speed }}×</strong>
      <span v-if="speed > 1"> · 离线加速中</span>
    </summary>
    <div class="split muted">
      <span>游戏时间（上海）</span>
      <b>{{ time(game.progress?.settledAtMs ?? now) }}</b>
    </div>
    <div class="chips" role="group" aria-label="游戏倍速">
      <b>倍速</b>
      <GameButton
        v-for="rate in speeds"
        :key="rate"
        :aria-pressed="speed === rate"
        :primary="speed === rate"
        :disabled="game.locked || speed === rate"
        @click="game.act('/game/test-clock', { speedPpm: rate * 1_000_000 })"
        >{{ rate }}×</GameButton
      >
    </div>
    <div class="chips" role="group" aria-label="时间快进">
      <b>快进</b>
      <GameButton v-for="jump in jumps" :key="jump.hours" :disabled="game.locked" @click="advance(jump)">
        +{{ jump.label }}
      </GameButton>
    </div>
    <p>退出后仍保留倍速。快进会消耗材料和补给并写入存档，切回 1× 只恢复正常速度。</p>
  </details>
</template>

<style scoped>
.developer-clock {
  margin: 0 0 16px;
  padding: 0 16px;
  border-left: 3px solid var(--accent);
}
summary {
  font-weight: 600;
}
button[aria-pressed='true'] {
  opacity: 1;
  cursor: default;
}
</style>
