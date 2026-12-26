<script setup lang="ts">
import type { Growth } from '../types'
import { percent } from '../format'
import ProgressBar from './ProgressBar.vue'
defineProps<{ growth: Growth; active: boolean; alchemy?: boolean }>()
</script>

<template>
  <section aria-label="经脉与药力">
    <div class="split">
      <strong>{{ growth.storing ? '积累储备' : growth.plateau ? '经脉平台期' : '开拓经脉' }}</strong>
      <span class="accent">经脉 +{{ percent(growth.meridianPpm) }}</span>
    </div>
    <template v-if="growth.plateau">
      <p>平台额外加成 · 主修 +{{ percent(growth.methodBonusPpm) }} · 药力 +{{ percent(growth.powerBonusPpm) }}</p>
      <p>继续修炼就能达到本阶段门槛。<RouterLink to="/study">参悟主修</RouterLink>至 Lv.3、5、7、10 或使用聚灵丹可加速。</p>
      <p>进度达到 70%、80%、90% 时，额外加成分别发挥三分之一、三分之二和全部效果。</p>
    </template>
    <p v-else-if="!growth.storing">修为达到本阶段的 20%、40%、55%、70% 时，经脉逐步提速。</p>
    <ProgressBar title="药力" :value="growth.power" :max="growth.powerCap" tone="qi" />
    <div class="split">
      <span>丹毒 {{ growth.toxicity }}</span>
      <span>药力利用率 {{ percent(growth.factorPpm) }}</span>
    </div>
    <p v-if="!active">开始修炼后自动排毒。其他活动期间药力与丹毒保留。</p>
    <p v-else-if="growth.storing">储备期间只排毒，剩余药力留到突破后炼化。</p>
    <p v-else-if="Number(growth.power) > 0">每分钟炼化 {{ growth.refinePerMinute }} 点药力，已计入修炼效率。</p>
    <p v-else>服用聚灵丹补充药力，修炼时逐步转为修为。</p>
    <p v-if="Number(growth.toxicity) > growth.toxicityLimit" class="danger">
      暂停服丹补充药力，丹毒降到 {{ growth.toxicityLimit }} 后可再服用。
    </p>
    <div class="chips">
      <RouterLink :to="{ name: 'crafting', query: { target: '聚灵丹' } }">炼制聚灵丹 ↗</RouterLink>
      <RouterLink v-if="alchemy" :to="{ name: 'crafting', query: { target: '澄脉丹' } }">澄脉丹解毒 ↗</RouterLink>
      <RouterLink to="/inventory">前往背包 ↗</RouterLink>
    </div>
  </section>
</template>
