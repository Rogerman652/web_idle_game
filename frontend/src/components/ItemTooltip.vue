<script setup lang="ts">
import { computed } from 'vue'
import { useGame } from '../store'
import type { Item } from '../types'
import { isBreakthroughPill, isPowerPill, isSupplyPill, outputOf, sourceOf } from '../activities'
import { link } from '../navigation'
import { duration, percent } from '../format'
import InkIcon from './InkIcon.vue'
const stats: Record<string, string> = {
  exploreSpeed: '探索提速（%）',
  attack: '攻击力',
  defense: '防御力',
  maxHp: '生命上限',
  maxQi: '斗气上限',
}
const props = defineProps<{ item: Item }>()
const s = computed(() => useGame().saved!)
const temper = computed(() => s.value.tempering?.[props.item.itemCode])
const growth = computed(() => s.value.attributes.growth)
const herb = computed(() => s.value.alchemy?.herbs[props.item.itemCode])
const source = computed(() => sourceOf(s.value, props.item.itemCode))
const routes = computed(() => s.value.availableActivities.filter(t => outputOf(t) === props.item.itemCode))
const purposes = computed(() => s.value.availableActivities.filter((t) => t.inputs[props.item.itemCode]))
</script>
<template>
  <p class="item-detail">
    <InkIcon :code="item.itemCode" />
    {{ item.category }} · <template v-if="item.quality || item.tier">{{ item.quality || '第 ' + item.tier + ' 阶' }} · </template>持有 {{ item.quantity }} 件
  </p>
  <p v-if="temper">每件永久增加{{ stats[temper.stat] }} {{ temper.value }}，已用 {{ temper.used }} / {{ temper.limit }} 件。</p>
  <p v-if="herb" class="accent">主药 {{ herb.main }} · 辅药 {{ herb.assistant }} · 性{{ herb.nature }} · 每份 {{ herb.power }} 药力</p>
  <p v-if="s.alchemy?.formulas[item.itemCode] && ['解毒','战前'].includes(s.alchemy.formulas[item.itemCode].kind)">
    每颗{{ routes[0]?.effect }}。
  </p>
  <p v-if="source?.secret?.material === item.itemCode || ['凝元斗晶', '三元灵心', '凝元丹', '融灵丹'].includes(item.itemCode)">
    <RouterLink to="/cultivation">查看破境需求 →</RouterLink>
  </p>
  <p v-if="item.setName">{{ item.tier }} 阶 · {{ item.setName }}套装 · 已穿 {{ s.attributes.sets?.[item.setName] ?? 0 }}/6</p>
  <p v-if="item.stat">
    基础{{ stats[item.stat] ?? item.stat }} +{{ item.value }} · {{ item.equipSlot }}
    <template v-if="s.slotEnhancements && item.equipSlot">+{{ s.slotEnhancements[item.equipSlot] }}</template>
  </p>
  <small v-if="s.attributes.combatPower && item.stat">
    <template v-if="item.equipSlot === '头盔'">每点装备防御额外增加 4 点生命上限。</template>
    <template v-if="item.equipSlot === '戒指'">每点装备攻击额外提升秘境斗技倍率 0.5 个百分点。</template>
    <template v-if="item.equipSlot === '项链'">每点装备生命额外提升秘境补给利用率 0.1 个百分点。</template>
  </small>
  <p v-if="item.itemCode === '炼器精华'">分解未穿戴的战斗装备获得，用于装备升品和部位强化。</p>
  <p v-if="item.category === '工具'">
    {{ item.equipSlot }} · 速度 +{{ percent(item.speedPpm) }}，成功率 +{{ percent(item.successPpm) }}
  </p>
  <div class="chips" v-if="routes.length > 1">
    来源 <RouterLink v-for="t in routes" :key="t.targetCode!" :to="link(t)">{{ t.targetCode }} ↗</RouterLink>
  </div>
  <p v-else-if="source">
    来源 · <RouterLink :to="link(source)">{{ source.skill }} {{ source.targetCode }} ↗</RouterLink>
  </p>
  <div class="chips" v-if="purposes.length">
    用途 <RouterLink v-for="t in purposes" :key="t.targetCode!" :to="link(t)">{{ t.targetCode }}</RouterLink>
  </div>
  <p v-if="item.itemCode === '聚气散' || item.itemCode === '凝血草'">
    <RouterLink to="/cultivation">突破斗者 →</RouterLink>
  </p>
  <p v-if="['聚灵草', '铁锭', '筑基丹'].includes(item.itemCode) && s.availableActivities.some((t) => t.targetCode === '筑基丹')">
    <RouterLink to="/cultivation">突破斗师 →</RouterLink>
  </p>
  <p v-if="['回血丹', '回气丹'].includes(item.itemCode)">
    每次可手动使用 1 颗。
    <RouterLink v-if="!s.hunt" to="/hunting">设置自动用药 →</RouterLink>
    <RouterLink v-else-if="item.itemCode === '回血丹'" to="/hunting">每颗可提供 {{ item.value }} 点狩猎补给 →</RouterLink>
  </p>
  <p v-if="item.category === '消耗品' && routes.length > 1">
    每颗{{ routes[0].effect }}。
    <template v-if="growth && isPowerPill(item.itemCode)">
      当前药力 {{ growth.power }} / {{ growth.powerCap }}，丹毒 {{ growth.toxicity }}。超过容量时整批不扣。
    </template>
    <RouterLink v-if="isSupplyPill(item.itemCode)" to="/hunting">当前补给 {{ (s.supplyCenti ?? 0) / 100 }} 点 ↗</RouterLink>
  </p>
  <p v-if="item.itemCode === '聚灵丹'">
    <template v-if="growth">
      每颗增加 {{ growth.powerPerPill }} 药力、{{ growth.toxicityPerPill }} 丹毒，修炼时逐步转为修为。
      当前药力 {{ growth.power }} / {{ growth.powerCap }}，丹毒 {{ growth.toxicity }}。
      服前丹毒超过 {{ growth.toxicityLimit }} 或药力容量不足时整批不扣。
    </template>
    <template v-else>获得 {{ item.value }} 点基础修为，境界提高后收益衰减。若会溢出，整批不会使用。</template>
  </p>
  <p v-if="item.itemCode === '悟道果'">
    每颗增加 15 分钟有效参悟时间，速度为平时的 {{ item.value / 1e6 }} 倍。只累加时间，狩猎时暂停。
    当前 {{ s.studyXpPerMinute }} 经验 / 分钟，剩余 {{ duration(Number(s.studyBoostMs)) }}。
  </p>
  <p v-if="item.itemCode === '凝神丹'">修炼效率提高 {{ percent(item.value) }}，重复使用延长持续时间。</p>
  <p v-if="isBreakthroughPill(item.itemCode)">突破成功率增加 {{ item.value / 10000 }} 个百分点，突破时选用。</p>
  <p v-if="item.itemCode === '回血丹' || item.itemCode === '回气丹'">
    恢复 {{ item.value }} 点{{ item.itemCode === '回血丹' ? '生命' : '斗气' }}。
  </p>
</template>
