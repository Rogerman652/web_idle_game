<script setup lang="ts">
import { computed } from 'vue'
import type { Secret, Snapshot } from '../types'
import { duration, owned, percent } from '../format'
import { temperLabels } from '../activities'
import ProgressBar from './ProgressBar.vue'
const props = defineProps<{ snapshot: Snapshot; zone: Secret; rounds?: string | null }>()
const temper = computed(() => props.snapshot.tempering?.[props.zone.reward])
const amount = (item: string) => Number(owned(props.snapshot.inventory, item))
</script>
<template>
  <section class="work-block">
    <div class="pace">
      <strong>{{ duration(zone.periodMs) }} / 轮</strong>
      <span>每轮消耗 {{ zone.costCenti / 100 }} 点补给
        <template v-if="rounds != null"> · 预计可探索 {{ rounds }} 轮</template>
      </span>
      <small>与狩猎共用补给，余额不足时自动使用回血丹。切换放弃未完成的轮次，保底保留。</small>
    </div>
    <template v-if="zone.material">
      <h3>每轮必得 {{ zone.material }} ×1</h3>
      <ProgressBar title="破境材料" :value="amount(zone.material)" :max="zone.required" />
      <RouterLink v-if="amount(zone.material) >= zone.required" to="/secret">已集齐，查看其他秘境 →</RouterLink>
    </template>
    <template v-if="temper">
      <h3>{{ zone.reward }} · 永久{{ temperLabels[temper.stat] }} +{{ temper.value }}</h3>
      <p>已用 {{ temper.used }} / {{ temper.limit }} · 背包持有 {{ amount(zone.reward) }}</p>
      <p v-if="amount(zone.reward) + temper.used >= temper.limit">已达终身限量，不再掉落{{ zone.reward }}。</p>
      <template v-else>
        <p>每轮掉落率 {{ percent(zone.chancePpm) }}，最多再探索 {{ zone.pity - zone.misses }} 轮必得。</p>
        <ProgressBar title="保底进度" :value="zone.misses" :max="zone.pity" tone="qi" />
      </template>
      <RouterLink v-if="amount(zone.reward)" to="/inventory">前往背包淬体 →</RouterLink>
    </template>
  </section>
</template>
