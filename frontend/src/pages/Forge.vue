<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useGame } from '../store'
import { owned, percent } from '../format'
import Activity from './Activity.vue'
import GamePanel from '../components/GamePanel.vue'
import ProgressBar from '../components/ProgressBar.vue'
import InkIcon from '../components/InkIcon.vue'
import ForgeImprovement from '../components/ForgeImprovement.vue'
import ForgeDismantle from '../components/ForgeDismantle.vue'

defineProps<{ now: number }>()
const route = useRoute()
const s = computed(() => useGame().saved!)
const skill = computed(() => s.value.skills['炼器'])
const rank = computed(() => {
  const level = skill.value?.level ?? 1
  if (level >= 100) return '炼器宗师'
  return '一二三四五六七八九帝'[Math.floor(level / 10)] + '品炼器师'
})
const furnace = computed(() => s.value.inventory.find(i => i.slot === '炼器'))
const tabs = { gear: '装备打造', tools: '工具打造', dismantle: '装备分解', promote: '装备升品', enhance: '部位强化' }
const tab = computed(() => typeof route.query.tab === 'string' ? route.query.tab : 'gear')
const stackId = computed(() => typeof route.query.stackId === 'string' ? route.query.stackId : undefined)
</script>

<template>
  <GamePanel title="炼器阁">
    <div class="split">
      <strong>{{ rank }} · Lv.{{ skill?.level ?? 1 }}</strong>
      <span v-if="furnace"><InkIcon :code="furnace.itemCode" />{{ furnace.name }} · 速度 +{{ percent(furnace.speedPpm) }}</span>
      <span v-else>未装备炼器炉</span>
      <span v-if="s.slotEnhancements">炼器精华 <b class="accent">{{ owned(s.inventory, '炼器精华') }}</b></span>
    </div>
    <ProgressBar v-if="skill && skill.requiredXp !== '0'" title="炼器经验" :value="skill.xp" :max="skill.requiredXp" />
    <p v-else-if="skill">炼器已满级</p>
    <div class="chips forge-tabs">
      <template v-for="(title, id) in tabs" :key="id">
        <RouterLink v-if="s.slotEnhancements || id === 'gear' || id === 'tools'"
          :class="{ chosen: tab === id }" :aria-current="tab === id ? 'page' : undefined"
          :to="{ name: 'forge', query: { tab: id } }">{{ title }}</RouterLink>
      </template>
    </div>
  </GamePanel>
  <Activity v-if="tab === 'gear' || tab === 'tools'" :key="tab" type="CRAFTING"
    :forge="tab === 'tools' ? '工具' : '装备'" :now="now" />
  <ForgeDismantle v-else-if="tab === 'dismantle' && s.slotEnhancements" />
  <ForgeImprovement v-else-if="(tab === 'promote' || tab === 'enhance') && s.slotEnhancements"
    :key="tab + (stackId ?? '')" :enhance="tab === 'enhance'" :stack-id="stackId" />
  <GamePanel v-else>此操作暂不可用，请重新选择。</GamePanel>
</template>

<style scoped>
.forge-tabs { margin: 16px 0 0; }
.forge-tabs a { flex: 1 0 auto; }
.forge-tabs a.chosen { color: var(--panel); background: var(--ink); border-color: var(--ink); }
</style>
