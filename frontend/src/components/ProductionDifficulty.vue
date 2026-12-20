<script setup lang="ts">
import { computed } from 'vue'
import { percent } from '../format'

const props = defineProps<{
  skill: string
  unlocked: boolean
  rank: number
  difficulty: number
  detail?: {
    speedPpm: number
    xpPpm: number
    periodMs: number
    masteryMaxed: boolean
  }
}>()

const gap = computed(() => Math.max(0, props.rank - props.difficulty))
const band = computed(() => props.unlocked ? Math.min(5, gap.value) : 6)
const labels = ['适宜', '熟练', '简单', '轻松', '精通', '完全掌握', '未解锁']
const numerals = '一二三四五六七八九帝'
function tierName(tier: number) {
  if (tier === 11) return '宗师'
  return numerals[tier - 1] + (props.skill === '炼丹' ? '品' : '阶')
}
</script>

<template>
  <span class="difficulty" :data-band="band">
    {{ tierName(difficulty) }}难度 · {{ labels[band] }}
  </span>
  <div v-if="detail" class="efficiency">
    <div class="split">
      <b>{{ skill }} · {{ tierName(rank) }}</b>
      <span v-if="unlocked">跨阶提速 +{{ percent(detail.speedPpm) }}</span>
    </div>
    <template v-if="unlocked">
      <span v-if="detail.periodMs > 0">当前效率约 {{ Number((3600000 / detail.periodMs).toFixed(1)) }} 轮/小时</span>
      <div>技能经验 {{ rank === 11 ? '已满级' : percent(detail.xpPpm) }} · 熟练度经验 {{ detail.masteryMaxed ? '已满级' : '100%' }}</div>
      <small v-if="rank < 11 && detail.xpPpm === 0">本项只练熟练度，提升技能请选更高阶事项。</small>
      <small v-else-if="rank < 11 && gap >= 5">暂无更高阶可自给事项，保留技能经验。</small>
      <small v-if="skill === '炼丹'">炼制失败时，两项经验再减半。</small>
    </template>
  </div>
</template>

<style scoped>
.difficulty {
  font-size: 13px;
  font-weight: 700;
  width: fit-content;
  padding: 2px 8px;
  border: 1px solid currentColor;
  border-radius: 4px;
  line-height: 1.4;
  color: #805712;
}
.difficulty[data-band="1"] { color: #275a8a; }
.difficulty[data-band="2"] { color: #146251; }
.difficulty:is([data-band="3"], [data-band="4"], [data-band="5"]) { color: #57605e; }
.difficulty[data-band="6"] { color: #9f332b; }
.efficiency { display: grid; gap: 3px; font-size: 14px; margin-top: 6px; }
.efficiency .split { flex-wrap: wrap; }
</style>
