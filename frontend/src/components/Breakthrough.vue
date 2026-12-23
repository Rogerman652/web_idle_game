<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useGame } from '../store'
import { percent, owned } from '../format'
import type { Breakthrough, Result } from '../types'
import FillMaterials from './FillMaterials.vue'
import GamePanel from './GamePanel.vue'
import GameButton from './GameButton.vue'
import InkIcon from './InkIcon.vue'
const game = useGame()
const s = computed(() => game.saved!)
const masterOpen = computed(() => s.value.availableActivities.some((t) => t.targetCode === '筑基丹'))
const target = computed(() => {
  if (s.value.realm === '斗之气') return { realm: '斗者', pill: '聚气散' }
  if (s.value.realm === '斗者' && masterOpen.value) return { realm: '斗师', pill: '筑基丹' }
  if (s.value.tempering && s.value.realm === '斗师') return { realm: '大斗师', pill: '凝元丹' }
  if (s.value.tempering && s.value.realm === '大斗师') return { realm: '斗灵', pill: '融灵丹' }
  return null
})
const pill = ref(false)
const plan = ref<Breakthrough>()
const result = ref<Result>()
watch(() => target.value?.realm, () => {
  plan.value = undefined
  pill.value = false
})
async function preview() {
  const selected = target.value
  if (!selected) return
  plan.value = undefined
  result.value = undefined
  const response = await game.act<Breakthrough>('/breakthrough/preview', {
    pillCode: pill.value ? selected.pill : null,
  })
  if (response?.targetRealm === target.value?.realm) plan.value = response
}
async function submit(confirm: boolean) {
  const attemptId = plan.value?.attemptId
  if (!attemptId) return
  if (confirm) result.value = await game.act<Result>('/breakthrough/confirm', { attemptId })
  else if (await game.act('/breakthrough/cancel', { attemptId })) game.notice = '已取消，不扣除材料。'
  plan.value = undefined
}
</script>
<template>
  <GamePanel title="大境界突破">
    <div v-if="result" role="status">
      <h3>{{ result.success ? '突破成功' : '突破失败' }}</h3>
      <p v-if="!result.success">
        损失修为 {{ result.loss }}，储备补入 {{ result.restored }}，下次不使用丹药的成功率
        {{ percent(result.nextSuccessPpm) }}。
        <template v-if="result.crystal">{{ result.crystal }}已保留，重试无需重新收集材料。</template>
      </p>
    </div>
    <p v-if="!target">当前版本开放至{{ s.realm }}后期。修为和储备满后修炼自动结束。</p>
    <template v-else>
      <p>小境界自动晋升。突破{{ target.realm }}需手动确认。已连续失败 {{ s.failures }} 次。</p>
      <p v-if="s.tempering && ['斗师', '大斗师'].includes(s.realm)">
        <RouterLink to="/secret">查看秘境材料进度 →</RouterLink>
      </p>
      <label class="check"
        ><input type="checkbox" v-model="pill" :disabled="game.locked" @change="preview" />使用{{ target.pill }}（持有
        {{ owned(s.inventory, target.pill) }}）</label
      >
      <GameButton :busy="game.busy" :disabled="game.locked" @click="preview">{{
        plan ? '重新预览' : '预览突破'
      }}</GameButton>
      <div v-if="plan">
        <h3>{{ plan.targetRealm }} · 成功率 {{ percent(plan.successPpm) }}</h3>
        <p>
          基础 {{ percent(plan.basePpm) }} ＋ 丹药 {{ percent(plan.pillPpm) }} ＋ 保底
          {{ percent(plan.pityPpm) }}
        </p>
        <p>所需修为 {{ plan.requiredCultivation }} · 失败损失 {{ plan.loss }}</p>
        <p v-if="plan.materials.some(row => row.itemCode === '三元试炼印记')">印记另行校验，成功才扣除。突破时无需穿戴套装。</p>
        <p v-if="plan.crystal">确认时优先使用已有{{ plan.crystal }}，否则自动用三种材料凝聚。失败保留{{ plan.crystal }}，所选丹药照常消耗。</p>
        <p v-for="m in plan.materials" :key="m.itemCode">
          <InkIcon :code="m.itemCode" />{{ m.itemCode }} {{ m.owned }} / {{ m.required }}
          <span class="danger" v-if="Number(m.shortage)">缺少 {{ m.shortage }}</span>
        </p>
        <FillMaterials :materials="plan.materials" :purpose="'BREAK;' + (plan.pillCode ?? '')" @bought="preview" />
        <p v-if="plan.reason">{{ plan.reason }}</p>
        <div class="chips" v-if="plan.attemptId">
          <GameButton :disabled="game.locked" @click="submit(false)">取消突破</GameButton>
          <GameButton primary :disabled="game.locked || !plan.available" @click="submit(true)"
            >确认突破</GameButton
          >
        </div>
      </div>
    </template>
  </GamePanel>
</template>
