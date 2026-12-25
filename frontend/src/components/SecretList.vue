<script setup lang="ts">
import { computed } from 'vue'
import type { Option, Secret, Snapshot } from '../types'
import { duration, owned, same, percent } from '../format'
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
const drops = computed(() => zones.value.filter(t => t.secret.gear).map(t => {
  const items = s.value.inventory.filter(i => i.itemCode === t.secret.gear)
  return { t, worn: items.find(i => i.slot), collected: items.length > 0 }
}))
const trial = computed(() => zones.value.find(t => t.secret.minimumPower))
const pieces = computed(() => drops.value.filter(row => row.worn).length)
const materials = computed(() => zones.value.filter(t =>
  (t.secret.targetRealm ? t.secret.targetRealm === goal.value?.realm : t.secret.layer === goal.value?.layer)
  && (!formed.value || t.secret.minimumPower)).map(t => {
  const z = t.secret
  const count = Number(owned(s.value.inventory, z.material))
  const missing = Math.max(0, z.required - count)
  const progress = same(t, s.value.activity) ? elapsed(s.value, props.now) : 0
  const next = s.value.attributes.secretPeriods?.[t.targetCode!] ?? z.periodMs
  const blocked = !next && missing > (same(t, s.value.activity) ? 1 : 0)
  return { t, z, count, missing, blocked, ms: missing ? Math.max(0, z.periodMs - progress) + (missing - 1) * next : 0 }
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
      <div v-if="s.attributes.combatPower" class="pace">
        <strong>综合战力 {{ s.attributes.combatPower }}</strong>
        <span>装备贡献 +{{ s.attributes.gearPower }}</span>
        <small v-if="goal?.realm === '大斗师'">此次突破无需套装与试炼印记。大斗师前期开放三元玄灵套装。</small>
      </div>
      <section v-if="trial && goal?.realm !== '大斗师'" class="outfit">
        <div class="split">
          <h3>{{ trial.secret.setName }}套装 · {{ pieces }}/6</h3>
          <RouterLink to="/inventory">前往穿戴 →</RouterLink>
        </div>
        <div class="pieces">
          <RouterLink v-for="row in drops" :key="row.t.targetCode!" :to="link(row.t)">
            <b>{{ row.t.secret.gear }}</b>
            <span v-if="row.worn" class="accent">{{ row.worn.quality }} +{{ s.slotEnhancements?.[row.worn.slot!] ?? 0 }} · 已穿戴</span>
            <span v-else-if="row.collected">已有 · 未穿戴</span>
            <span v-else>{{ row.t.targetCode }} →</span>
          </RouterLink>
        </div>
        <div class="chips perks">
          <span :class="{ accent: pieces >= 2 }">2 件 · 攻击 +10%</span>
          <span :class="{ accent: pieces >= 4 }">4 件 · 防御、生命 +15%</span>
          <span :class="{ accent: pieces >= 6 }">6 件 · 战力 +25%</span>
        </div>
        <RouterLink :to="link(trial)">三元试炼塔 · 最低战力 {{ trial.secret.minimumPower }} · {{ trial.secret.lockReason || (trial.secret.periodMs ? '可挑战' : '调整战术') }} →</RouterLink>
      </section>
      <div class="overview">
        <section v-if="goal">
          <h3>突破{{ goal.realm }} · {{ goal.crystal }}</h3>
          <small v-if="goal.layer === '核心' && materials.some(row => row.z.layer === '核心' && !row.t.unlocked)">大斗师后期修为圆满后开启核心。</small>
          <p v-if="formed" class="accent">已持有{{ goal.crystal }}，无需重收三种原料。</p>
          <template v-if="materials.length">
            <RouterLink v-for="row in materials" :key="row.z.material" :to="link(row.t)">
              <ProgressBar :title="row.z.material + (row.missing ? '' : ' · 已集齐')" :value="row.count" :max="row.z.required" />
            </RouterLink>
            <p v-if="materials.some(row => row.blocked)" class="danger">部分关卡当前无法获胜，调整战术后再估算剩余时间。</p>
            <p v-else-if="materials.some(row => row.missing)">
              剩余材料预计需探索 <b>{{ duration(materials.reduce((n, row) => n + row.ms, 0)) }}</b>
              <small>（按当前装备及充足补给估算，不含解锁和收集装备）</small>
            </p>
            <p v-else class="accent">破境材料已集齐，可查看突破条件。</p>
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
            <div class="split"><strong>{{ t.secret.layer === t.secret.enemy ? t.secret.enemy : t.secret.layer + ' · ' + t.secret.enemy }}</strong></div>
            <small v-if="t.secret.recommendedPower">有效战力 {{ t.secret.effectivePower }} / 推荐 {{ t.secret.recommendedPower }} · 效率 {{ percent(t.secret.efficiencyPpm!) }}</small>
            <small>{{ t.secret.lockReason || t.secret.requirement + '开启' }} · {{ t.secret.periodMs ? duration(t.secret.periodMs) + ' / 轮' : '无法获胜' }}</small>
            <small v-if="same(t,s.activity) && s.attributes.secretPeriods?.[t.targetCode!] === 0" class="danger">本轮结束后无法续轮</small>
            <p v-if="t.secret.material">必得 {{ t.secret.material }} ×1</p>
            <p v-if="t.secret.gearChancePpm">{{ t.secret.gear || '随机套装部位' }} · {{ percent(t.secret.gearChancePpm) }}</p>
            <p v-if="t.secret.reward">淬体 · {{ t.secret.reward }}</p>
            <div class="split choice-foot"><b>{{ status(s, t) }}</b><span>查看详情 →</span></div>
          </RouterLink>
        </div>
      </section>
    </template>
  </GamePanel>
</template>
<style scoped>
.outfit { margin: 18px 0; }
.outfit a { color: var(--cinnabar); }
.pieces { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 210px), 1fr)); gap: 8px; }
.pieces a { display: grid; padding: 10px; border: 1px solid var(--border); }
.pieces span, .perks { font-size: .88rem; }
.perks { margin: 12px 0; }
.overview { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 240px), 1fr)); gap: 24px; }
.overview a { color: var(--cinnabar); }
.area { border-top: 1px solid var(--border); margin-top: 20px; }
.choices { grid-template-columns: repeat(auto-fit, minmax(min(100%, 180px), 1fr)); }
.choice strong { font: bold 18px var(--serif); }
</style>
