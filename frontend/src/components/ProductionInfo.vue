<script setup lang="ts">
import { computed } from 'vue'
import type { Option, Preview } from '../types'
import { useGame } from '../store'
import { owned, percent } from '../format'
import { isBreakthroughPill, isPowerPill, isSupplyPill, outputOf } from '../activities'
import { link } from '../navigation'
import ProgressBar from './ProgressBar.vue'

const props = defineProps<{ item: Option; preview: Preview }>()
const s = computed(() => useGame().saved!)
const code = computed(() => outputOf(props.item))
const mastery = computed(() => s.value.masteries[props.item.targetCode!])
const level = computed(() => mastery.value?.level ?? 1)
const next = computed(() => props.preview.masteryRewards?.find(r => r.level > level.value))
const stock = computed(() => s.value.inventory.filter(i => i.itemCode === code.value))
const worn = computed(() => stock.value.find(i => i.slot))
const alternatives = computed(() => s.value.availableActivities.filter(t =>
  t.targetCode !== props.item.targetCode && outputOf(t) === code.value))
const uses = computed(() => s.value.availableActivities.filter(t => t.inputs?.[code.value]))
const growth = computed(() => s.value.attributes.growth)
const herb = computed(() => s.value.alchemy?.herbs[code.value])
const stats: Record<string, string> = { 武器: '攻击', 护甲: '防御', 饰品: '生命', 项链: '生命', 戒指: '攻击', 头盔: '防御', 战靴: '探索提速（%）' }
</script>
<template>
  <div class="work-block">
    <div class="split">
      <strong>背包持有 {{ owned(stock, code) }} 件</strong>
      <RouterLink to="/inventory">查看背包 →</RouterLink>
      <RouterLink v-if="item.slot" to="/equipment">查看装备 →</RouterLink>
    </div>
    <div v-if="alternatives.length" class="chips">
      同一成品 · {{ code }}
      <RouterLink v-for="t in alternatives" :key="t.targetCode!" :to="link(t)">
        {{ t.targetCode === code ? '查看基础配方' : t.targetCode }} ↗
      </RouterLink>
    </div>
    <p v-if="isSupplyPill(code)">狩猎补给余额 {{ (s.supplyCenti ?? 0) / 100 }} 点。从背包使用后转为补给。</p>
    <p v-if="herb">主药 {{ herb.main }} · 辅药 {{ herb.assistant }} · 性{{ herb.nature }} · 每份 {{ herb.power }} 药力</p>
    <p v-if="item.slot">已穿戴 {{ worn?.quantity ?? 0 }} 件 {{ worn?.quality }}</p>
    <template v-if="Object.keys(preview.qualityPpm ?? {}).length">
      <p v-if="s.slotEnhancements">多余装备可分解为炼器精华，用于装备升品和部位强化。</p>
      <table>
        <caption>成品品质与未强化属性</caption>
        <thead><tr><th>品质</th><th>持有</th><th>概率</th>
          <th v-if="preview.qualityDetails">{{ stats[item.slot!] ?? '属性' }}</th>
          <th v-if="s.slotEnhancements && preview.qualityDetails">精华</th>
        </tr></thead>
        <tbody><tr v-for="(chance, quality) in preview.qualityPpm" :key="quality">
          <th>{{ quality }}</th><td>{{ owned(stock.filter(i => i.quality === quality), code) }}</td>
          <td>{{ percent(chance) }}</td>
          <td v-if="preview.qualityDetails">+{{ preview.qualityDetails[quality].value }}</td>
          <td v-if="s.slotEnhancements && preview.qualityDetails">{{ preview.qualityDetails[quality].essence }}</td>
        </tr></tbody>
      </table>
    </template>
    <p v-if="isPowerPill(code) && growth">药力 {{ growth.power }} / {{ growth.powerCap }} · 丹毒 {{ growth.toxicity }}。服前丹毒超过 {{ growth.toxicityLimit }} 或容量不足时无法服用。</p>
    <p v-if="['回血丹','回气丹'].includes(code)">每次可手动使用一颗。<template v-if="code === '回血丹' && s.hunt">也可作为狩猎补给。</template></p>
    <RouterLink v-if="isBreakthroughPill(code)" to="/cultivation">突破时选用，前往修炼 →</RouterLink>
    <div v-if="uses.length" class="chips">用于
      <RouterLink v-for="t in uses" :key="t.targetCode!" :to="link(t)">{{ t.targetCode }} ↗</RouterLink>
    </div>
    <h3>熟练度与成长</h3>
    <ProgressBar v-if="mastery && mastery.requiredXp !== '0'" :title="'熟练度 Lv.' + level"
      :value="mastery.xp" :max="mastery.requiredXp" tone="qi" />
    <strong v-else>熟练度 Lv.{{ level }} · {{ mastery ? '已满级' : '尚未练习' }}</strong>
    <p>每轮积累经验。奖励逐档累加，仅对{{ item.targetCode }}生效，从下一轮开始计算。</p>
    <ol v-if="preview.masteryRewards" class="rewards">
      <li v-for="r in preview.masteryRewards" :key="r.level" :class="{ earned: level >= r.level, next: next === r }">
        <b>Lv.{{ r.level }}</b><span>{{ r.effect }}</span>
        <small>{{ level >= r.level ? '已获得' : next === r ? '下一目标' : '未达到' }}</small>
      </li>
    </ol>
    <p v-else>{{ preview.nextReward }}</p>
  </div>
</template>
<style scoped>
table { width: 100%; font-size: 14px; text-align: right; table-layout: auto; }
caption { text-align: left; color: var(--muted); }
th:first-child { text-align: left; }
th, td { padding: 7px 2px; border-bottom: 1px solid var(--border); }
.rewards { margin: 0; padding: 0 0 0 6px; }
.rewards li { position: relative; display: grid; align-items: center; grid-template-columns: 48px 1fr auto;
  gap: 8px; padding: 9px 0 9px 16px; font-size: 14px; border-left: 1px solid var(--border); color: var(--muted); }
.rewards li::before { content: ''; position: absolute; left: -5px; width: 9px; height: 9px; transform: rotate(45deg); background: var(--border); }
.rewards .earned { border-color: #a27637; color: #80561a; }
.rewards .earned::before { background: #a27637; }
.rewards .next { color: var(--accent); background: #1462510c; font-weight: 700; }
.rewards .next::before { background: var(--accent); }
.rewards small { color: inherit; }
</style>
