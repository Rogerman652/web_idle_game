<script setup lang="ts">
import SecretComparison from './SecretComparison.vue'
import HuntComparison from './HuntComparison.vue'
import { computed, ref, watch } from 'vue'
import { useGame } from '../store'
import { battleSlots, equipmentChanges } from '../format'
import type { ImprovementPreview, Item } from '../types'
import FillMaterials from './FillMaterials.vue'
import GamePanel from './GamePanel.vue'
import GameButton from './GameButton.vue'
import ProgressBar from './ProgressBar.vue'
import InkIcon from './InkIcon.vue'

const props = defineProps<{ enhance: boolean; stackId?: string }>()
const game = useGame()
const s = computed(() => game.saved!)
const verb = computed(() => props.enhance ? '强化' : '升品')
const gear = computed(() => s.value.inventory.filter(i => i.category === '装备'))
const worn = computed(() => gear.value.filter(i => i.slot))
const spare = computed(() => gear.value.filter(i => !i.slot))
const selected = ref(props.stackId)
const item = computed(() => (props.enhance ? worn : gear).value.find(i => i.stackId === selected.value))
const slots = computed(() => battleSlots(s.value.slotEnhancements).map(slot => ({
  slot, level: s.value.slotEnhancements?.[slot] ?? 0, piece: worn.value.find(i => i.slot === slot),
})))
const preview = ref<ImprovementPreview>()
const retry = ref(0)
const loading = ref(false)

function choose(piece?: Item) {
  if (!piece) return
  selected.value = piece.stackId
  retry.value++
}
watch([item, () => s.value.stateVersion, retry], async ([piece], _, onCleanup) => {
  let stale = false
  onCleanup(() => { stale = true })
  preview.value = undefined
  if (!piece) return
  loading.value = true
  const data = await game.query<ImprovementPreview>('/equipment/preview', {
    stackId: piece.stackId, action: props.enhance ? 'ENHANCE' : 'PROMOTE', quantity: '1',
  })
  if (!stale) {
    preview.value = data
    loading.value = false
  }
}, { immediate: true })

async function confirm() {
  const p = preview.value
  const piece = item.value
  if (!piece || !p?.available || game.locked) return
  const { slot, quality, level } = p
  const result = await game.act(props.enhance ? '/equipment/enhance' : '/equipment/promote',
    { stackId: piece.stackId, slot, quality, level })
  if (result) {
    game.notice = piece.name + verb.value + '成功。'
    if (selected.value === piece.stackId) {
      selected.value = piece.slot ? worn.value.find(i => i.slot === slot)?.stackId : undefined
    }
  } else preview.value = undefined
}
</script>

<template>
  <GamePanel :title="enhance ? '部位强化' : '装备升品'">
    <div class="work-grid forge-grid">
      <div class="work-block">
        <template v-if="enhance">
          <p>更换或卸下装备后，强化等级随部位保留。</p>
          <button v-for="{ slot, piece, level } in slots" :key="slot" class="split"
            :disabled="!piece || game.locked" :aria-pressed="!!piece && piece === item" @click="choose(piece)">
            <strong>{{ slot }} +{{ level }}</strong>
            <span v-if="piece"><InkIcon :code="piece.itemCode" />{{ piece.quality }}{{ piece.name }}</span>
            <span v-else>未穿戴</span>
          </button>
          <RouterLink to="/equipment">前往装备页穿戴 →</RouterLink>
        </template>
        <template v-else>
          <template v-for="(pieces, title) in { 已穿戴: worn, 背包装备: spare }" :key="title">
            <h3>{{ title }}</h3>
            <p v-if="!pieces.length">暂无装备</p>
            <button v-for="piece in pieces" :key="piece.stackId" class="split" :disabled="game.locked"
              :aria-pressed="piece === item" @click="choose(piece)">
              <span><InkIcon :code="piece.itemCode" />{{ piece.quality }}{{ piece.name }} × {{ piece.quantity }}</span>
              <small>{{ piece.equipSlot }}</small>
            </button>
          </template>
        </template>
      </div>
      <div class="work-block" aria-live="polite">
        <h3>{{ verb }}预览</h3>
        <p v-if="!item">{{ selected ? '装备已变化，请重新选择。' : '请选择要' + verb + '的' + (enhance ? '部位' : '装备') + '。' }}</p>
        <template v-else-if="preview">
          <strong>{{ preview.slot }} · {{ item.quality }}{{ item.name }} · {{ item.slot ? '已穿戴' : '背包' }}</strong>
          <template v-if="preview.material.required !== '0'">
            <div class="pace">
              <strong v-if="enhance">+{{ preview.level }} → +{{ preview.nextLevel }}</strong>
              <strong v-else>{{ preview.quality }} → {{ preview.nextQuality }} · 仅升品 1 件</strong>
              <span v-if="enhance">需要炼器 Lv.{{ preview.requiredLevel }}</span>
              <span>计入部位强化后，单件加成 +{{ preview.value }} → +{{ preview.nextValue }}</span>
              <span v-if="item.slot">{{ equipmentChanges(preview) || '取整后角色属性不变' }}</span>
              <HuntComparison v-if="preview.huntChanges" :changes="preview.huntChanges" />
              <SecretComparison :preview="preview" />
            </div>
            <ProgressBar title="炼器精华（持有 / 所需）" :value="preview.material.owned" :max="preview.material.required" />
            <div v-if="preview.material.shortage !== '0'" class="split">
              <span>还需 {{ preview.material.shortage }} 点炼器精华</span>
              <RouterLink to="/forge?tab=dismantle">前往分解 →</RouterLink>
            </div>
          </template>
          <FillMaterials :materials="[preview.material]" :purpose="(enhance ? 'ENHANCE;' : 'PROMOTE;') + item.stackId" />
          <p v-if="preview.reason" class="danger">{{ preview.reason }}</p>
          <GameButton primary :disabled="game.locked || !preview.available" @click="confirm">确认{{ verb }}</GameButton>
        </template>
        <p v-else-if="loading">正在读取预览…</p>
        <button v-else :disabled="game.locked" @click="retry++">重新预览</button>
      </div>
    </div>
  </GamePanel>
</template>
