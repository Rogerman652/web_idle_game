<script setup lang="ts">
import { ref } from 'vue'
import { time } from '../format'
import { useGame } from '../store'
import GameButton from './GameButton.vue'
import Modal from './Modal.vue'

defineProps<{ speed: number; now: number }>()
const game = useGame()
const expanded = ref(false)
const speeds = [1, 10, 60, 360, 3600]
const jumps = [
  { hours: 1, label: '1 小时' },
  { hours: 6, label: '6 小时' },
  { hours: 24, label: '1 天' },
  { hours: 48, label: '2 天' },
  { hours: 168, label: '7 天' },
]
const selected = ref<(typeof jumps)[number]>()

async function advance() {
  const jump = selected.value
  if (!jump || game.locked) return
  selected.value = undefined
  const data = await game.act('/game/test-clock', { advanceMs: jump.hours * 3_600_000 })
  if (data) game.notice = '已快进 ' + jump.label + '，结算至 ' + time(data.snapshot.settledAtMs)
}
</script>

<template>
  <section class="panel developer-clock" aria-label="游戏时间">
    <div class="split">
      <GameButton primary :aria-expanded="expanded" aria-controls="clock-options" @click="expanded = !expanded">
        <svg aria-hidden="true" width="18" height="18" viewBox="0 0 18 18" fill="currentColor">
          <path d="M1 3v12l8-6zm8 0v12l8-6z" />
        </svg>
        加速 · {{ speed }}×
        <span aria-hidden="true" class="arrow"></span>
      </GameButton>
      <span :class="speed > 1 ? 'accent' : 'muted'">{{ speed > 1 ? '离线也会加速' : '倍速与快进' }}</span>
    </div>
    <div id="clock-options" v-show="expanded">
      <div class="split">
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
        <GameButton v-for="jump in jumps" :key="jump.hours" :disabled="game.locked" @click="selected = jump">
          +{{ jump.label }}
        </GameButton>
      </div>
      <p class="muted">离线仍按当前倍速运行。快进会消耗材料和补给，切回 1× 无法撤销。</p>
    </div>
    <Modal v-if="selected" :title="'快进 ' + selected.label + '？'" @close="selected = undefined">
      <p>当前角色将推进 {{ selected.label }} 游戏时间，之后继续以 {{ speed }}× 运行。</p>
      <p>期间会按挂机规则消耗材料和补给，结果写入存档后无法撤销。</p>
      <GameButton class="wide" primary :disabled="game.locked" @click="advance">确认快进 {{ selected.label }}</GameButton>
    </Modal>
  </section>
</template>

<style scoped>
.developer-clock {
  margin: 0 0 16px;
  padding: 4px 12px;
  border-left: 3px solid var(--accent);
}
.arrow {
  width: 8px;
  height: 8px;
  border: solid currentColor;
  border-width: 0 2px 2px 0;
  transform: translateY(-2px) rotate(45deg);
}
[aria-expanded='true'] .arrow {
  transform: translateY(2px) rotate(225deg);
}
#clock-options {
  border-top: 1px solid var(--border);
  margin-top: 8px;
  padding: 8px 0;
}
.chips button {
  flex: 1 0 auto;
  padding-inline: 8px;
}
@container (max-width: 480px) {
  .chips b {
    width: 100%;
  }
}
button[aria-pressed='true'] {
  opacity: 1;
  cursor: default;
}
</style>
