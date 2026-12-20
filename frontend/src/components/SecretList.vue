<script setup lang="ts">
import { computed } from 'vue'
import type { Option, Secret, Snapshot } from '../types'
import { duration, owned, same } from '../format'
import { elapsed } from '../hunting'
import { link } from '../navigation'
import { status, temperLabels } from '../activities'
import GamePanel from './GamePanel.vue'
import ProgressBar from './ProgressBar.vue'

const props = defineProps<{ snapshot: Snapshot; now: number }>()
const s = computed(() => props.snapshot)
const zones = computed(() => s.value.availableActivities.filter(
  (t): t is Option & { secret: Secret } => t.type === 'SECRET' && !!t.secret))
const areas = computed(() => [...new Set(zones.value.map(t => t.secret.area))])
const goal = computed(() => {
  if (s.value.realm === '斗灵') return null
  return s.value.realm === '大斗师'
    ? { realm: '斗灵', layer: '核心', crystal: '三元灵心' }
    : { realm: '大斗师', layer: '外围', crystal: '凝元斗晶' }
})
const formed = computed(() => goal.value && owned(s.value.inventory, goal.value.crystal) !== '0')
const materials = computed(() => zones.value.filter(t => t.secret.layer === goal.value?.layer).map(t => {
  const z = t.secret
  const count = Number(owned(s.value.inventory, z.material))
  const missing = Math.max(0, z.required - count)
  const progress = same(t, s.value.activity) ? elapsed(s.value, props.now) : 0
  return { t, z, count, missing, ms: Math.max(0, missing * z.periodMs - progress) }
}))
const totals = computed(() => Object.entries(temperLabels).map(([key, label]) => {
  const entries = Object.values(s.value.tempering ?? {}).filter(t => t.stat === key)
  return { label, value: entries.reduce((n, t) => n + t.value * t.used, 0),
    limit: entries.reduce((n, t) => n + t.value * t.limit, 0) }
}))
</script>
<template>
  <GamePanel title="秘境探索">
    <p v-if="!zones.length">当前版本尚未开放秘境。</p>
    <template v-else>
      <p v-if="!zones.some(t => t.unlocked)">斗师后期修为圆满后开启外围，无需积满储备。</p>
      <div class="overview">
        <section v-if="goal">
          <h3>突破{{ goal.realm }} · {{ goal.crystal }}</h3>
          <small v-if="goal.layer === '核心' && materials.some(row => !row.t.unlocked)">大斗师后期修为圆满后开启核心。</small>
          <p v-if="formed" class="accent">已持有{{ goal.crystal }}，无需重新收集。</p>
          <template v-else>
            <RouterLink v-for="row in materials" :key="row.z.material" :to="link(row.t)">
              <ProgressBar :title="row.z.material + (row.missing ? '' : ' · 已集齐')" :value="row.count" :max="row.z.required" />
            </RouterLink>
            <p v-if="materials.some(row => row.missing)">
              预计还需探索 <b>{{ duration(materials.reduce((n, row) => n + row.ms, 0)) }}</b>
              <small>（按当前轮速，补给充足）</small>
            </p>
            <p v-else class="accent">三处材料已集齐，确认突破时自动凝聚。</p>
          </template>
          <RouterLink to="/cultivation">前往修炼与突破 →</RouterLink>
        </section>
        <section>
          <h3>永久淬体</h3>
          <ProgressBar v-for="t in totals" :key="t.label" :title="t.label" tone="qi"
            :value="t.value" :max="t.limit" :caption="'+' + t.value + ' / ' + t.limit" />
          <p>在<RouterLink to="/inventory">背包</RouterLink>中使用天材地宝，永久增加基础属性。</p>
        </section>
      </div>
      <section v-for="area in areas" :key="area" class="area">
        <h3>{{ area }}</h3>
        <div class="choices">
          <RouterLink v-for="t in zones.filter(z => z.secret.area === area)" :key="t.targetCode!"
            :to="link(t)" class="choice" :class="{ running: same(t, s.activity), sealed: !t.unlocked }">
            <div class="split"><strong>{{ t.secret.layer }} · {{ t.secret.enemy }}</strong></div>
            <small>{{ t.secret.requirement }}开启 · {{ duration(t.secret.periodMs) }} / 轮</small>
            <p v-if="t.secret.material">必得 {{ t.secret.material }} ×1</p>
            <p v-if="t.secret.reward">淬体 · {{ t.secret.reward }}</p>
            <div class="split choice-foot"><b>{{ status(s, t) }}</b><span>查看详情 →</span></div>
          </RouterLink>
        </div>
      </section>
    </template>
  </GamePanel>
</template>
<style scoped>
.overview { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 240px), 1fr)); gap: 24px; }
.overview a { color: var(--cinnabar); }
.area { border-top: 1px solid var(--border); margin-top: 20px; }
.choices { grid-template-columns: repeat(auto-fit, minmax(min(100%, 180px), 1fr)); }
.choice strong { font: bold 18px var(--serif); }
</style>
