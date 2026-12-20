<script setup lang="ts">
import { computed, watch } from 'vue'
import type { ActivityType } from '../types'
import { useGame } from '../store'
import { link } from '../navigation'
import { names, owned, percent, same } from '../format'
import ProductionDifficulty from '../components/ProductionDifficulty.vue'
import { introduction, outputOf, requirement, seconds, status } from '../activities'
import GamePanel from '../components/GamePanel.vue'
import InkIcon from '../components/InkIcon.vue'
import ProgressBar from '../components/ProgressBar.vue'

const props = defineProps<{ type: ActivityType }>()
const s = computed(() => useGame().saved!)
const items = computed(() => s.value.availableActivities.filter(t => t.type === props.type))
const groups = computed(() => [...new Set(items.value.map(t => t.skill).filter(Boolean))])
const group = defineModel<string>('group', { required: true })
const category = defineModel<string>('category', { required: true })
watch(group, () => { category.value = '全部' })
const visible = computed(() => (group.value ? [group.value] : groups.value.length ? groups.value : [''])
  .map(name => ({
    name, level: s.value.skills[name], tool: s.value.inventory.find(i => i.slot === name),
    cards: items.value.filter(t => (t.skill || '') === name &&
      (category.value === '全部' || (t.category === '工具' ? '生产工具' : t.slot) === category.value)),
  })))
const intros: Partial<Record<ActivityType, string>> = {
  GATHERING: '选择要采集的资源。每种资源单独积累熟练度，逐步提高采集速度和产量。',
  CRAFTING: '选择配方，查看所需材料与成品效果。提高炼器等级可改善装备品质，解锁更高的强化等级。',
  HUNTING: '选择魔兽，查看战利品、补给消耗与预计续航。',
}
</script>
<template>
  <GamePanel :title="type === 'HUNTING' ? '魔兽山脉' : names[type]">
    <p>{{ intros[type] }}</p>
    <div v-if="groups.length" class="chips filters">
      <button v-for="name in ['', ...groups]" :key="name" :aria-pressed="group === name"
        @click="group = name">{{ name || '全部' }}</button>
    </div>
    <section v-for="section in visible" :key="section.name">
      <template v-if="section.level">
        <div class="split group-title">
          <strong>{{ section.name }} · Lv.{{ section.level.level }}</strong>
          <span v-if="section.tool"><InkIcon :code="section.tool.itemCode" />{{ section.tool.name }}
            · 速度 +{{ percent(section.tool.speedPpm) }}</span>
        </div>
        <ProgressBar v-if="section.level.requiredXp !== '0'" title="技能经验"
          :value="section.level.xp" :max="section.level.requiredXp" />
      </template>
      <div v-if="group === '炼器' && items.some(t => t.category)" class="chips filters">
        <button v-for="name in ['全部', '武器', '护甲', '饰品', '生产工具']" :key="name"
          :aria-pressed="category === name" @click="category = name">{{ name }}</button>
      </div>
      <div class="choices">
        <RouterLink v-for="t in section.cards" :key="t.targetCode!" :to="link(t)" class="choice"
          :class="{ running: same(t, s.activity), sealed: !t.unlocked }">
          <div class="choice-title">
            <InkIcon :code="outputOf(t)" />
            <div><h3>{{ t.targetCode }}</h3>
              <small><template v-if="t.tier">{{ t.tier }} 阶 · </template>{{ t.category === '装备' ? t.slot : t.category || requirement(t) }}</small>
            </div>
          </div>
          <ProductionDifficulty v-if="t.skillTier && t.difficultyTier" :skill="t.skill" :rank="t.skillTier"
            :difficulty="t.difficultyTier" :unlocked="t.unlocked" />
          <p>{{ introduction(t, s) }}</p>
          <template v-if="t.skill">
            <div class="split"><span>持有 {{ owned(s.inventory, outputOf(t)) }}</span>
              <span>{{ t.actualPeriodMs ? '' : '基础 ' }}{{ seconds(t.actualPeriodMs ?? t.periodMs) }} / 轮</span>
            </div>
            <small v-if="t.maxRounds != null && t.successPpm != null">成功率 {{ percent(t.successPpm) }} · 不计节省 {{ t.maxRounds }} 轮</small>
            <ProgressBar v-if="s.masteries[t.targetCode!]?.requiredXp !== '0'" tone="qi"
              :title="'熟练度 Lv.' + (s.masteries[t.targetCode!]?.level ?? 1)"
              :value="s.masteries[t.targetCode!]?.xp ?? 0" :max="s.masteries[t.targetCode!]?.requiredXp ?? 1"
              :caption="s.masteries[t.targetCode!] ? undefined : '尚未练习'" />
            <small v-else>熟练度已满</small>
            <small>{{ requirement(t) }}</small>
          </template>
          <div class="split choice-foot">
            <b :class="t.maxRounds === '0' && !same(t,s.activity) ? 'danger' : 'accent'">{{ status(s,t) }}</b>
            <span>查看详情 →</span>
          </div>
        </RouterLink>
      </div>
    </section>
  </GamePanel>
</template>
<style scoped>
.filters { margin-top: 16px; }
.group-title { border-top: 1px solid var(--border); padding-top: 16px; margin-top: 20px; }
.group-title strong { font: bold 20px var(--serif); }
</style>
