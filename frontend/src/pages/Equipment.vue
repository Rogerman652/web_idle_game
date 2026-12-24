<script setup lang="ts">
import { computed, ref } from 'vue'
import { useGame } from '../store'
import { battleSlots, percent } from '../format'
import EquipmentChange from '../components/EquipmentChange.vue'
import GamePanel from '../components/GamePanel.vue'
import GameButton from '../components/GameButton.vue'
import InkIcon from '../components/InkIcon.vue'
import ItemSlot from '../components/ItemSlot.vue'
import ItemTooltip from '../components/ItemTooltip.vue'
import Modal from '../components/Modal.vue'

defineProps<{ now: number }>()
const game = useGame()
const s = computed(() => game.saved!)
const active = ref('')
const worn = computed(() => new Map(s.value.inventory.filter(i => i.slot).map(i => [i.slot, i])))
function entry(slot: string) {
  return { slot, piece: worn.value.get(slot), level: s.value.slotEnhancements?.[slot] }
}
const groups = computed(() => [
  { title: '战斗装备', slots: battleSlots(s.value.slotEnhancements).map(entry) },
  { title: '生活与生产工具', readOnly: true, slots: ['采药', '挖矿', '炼丹', '材料加工', '炼器'].map(entry) },
])
const current = computed(() => worn.value.get(active.value))
const candidates = computed(() => s.value.inventory.filter(i => !i.slot && i.equipSlot === active.value))

function open(slot: string) {
  game.error = ''
  active.value = slot
}
</script>
<template>
  <GamePanel title="装备">
    <div v-if="s.attributes.combatPower" class="pace">
      <strong>综合战力 {{ s.attributes.combatPower }}</strong>
      <span>装备贡献 +{{ s.attributes.gearPower }}</span>
      <span v-for="(count, set) in s.attributes.sets" :key="set">{{ set }} · {{ count }}/6</span>
    </div>
    <p>点击战斗装备栏位更换装备。工具在炼器阁升阶后永久生效。</p>
    <section v-for="group in groups" :key="group.title">
      <h3>{{ group.title }}</h3>
      <div class="items equipment-grid">
        <button v-for="{ slot, piece, level } in group.slots" :key="slot" class="slot"
          :disabled="group.readOnly" :class="{ vacant: !piece }" @click="open(slot)">
          <InkIcon v-if="piece" :code="piece.itemCode" />
          <span v-else class="ink-icon" aria-hidden="true">＋</span>
          <span>
            <small>{{ slot }}<template v-if="level != null"> +{{ level }}</template></small>
            <template v-if="piece">
              <strong :data-quality="piece.quality">{{ piece.name }}</strong>
              <small v-if="piece.category === '工具'">{{ piece.tier }} 阶 · 速度 +{{ percent(piece.speedPpm) }}
                <template v-if="piece.successPpm"> · 成功率 +{{ percent(piece.successPpm) }}</template>
              </small>
              <small v-else>{{ piece.quality || '速度 +' + percent(piece.speedPpm) }}</small>
            </template>
            <span v-else>未穿戴</span>
          </span>
        </button>
      </div>
    </section>
  </GamePanel>
  <Modal v-if="active" :title="active + ' · 更换装备'" @close="active = ''">
    <EquipmentChange v-slot="{ inspect, selected }" @changed="active = ''">
      <template v-if="current">
        <h3>当前穿戴 · {{ current.name }}</h3>
        <ItemTooltip :item="current" />
        <div v-if="current.category === '装备'" class="chips">
          <GameButton :disabled="game.locked" @click="inspect(current)">预览卸下</GameButton>
          <RouterLink v-if="s.slotEnhancements"
            :to="{ name: 'forge', query: { tab: 'promote', stackId: current.stackId } }">前往炼器阁</RouterLink>
        </div>
      </template>
      <p v-else>当前未穿戴</p>
      <h3>可替换物品</h3>
      <div v-if="candidates.length" class="items">
        <ItemSlot v-for="item in candidates" :key="item.stackId" :item="item"
          :aria-pressed="selected?.stackId === item.stackId" :disabled="game.locked" @click="inspect(item)" />
      </div>
      <p v-else>背包中暂无适用于此栏位的物品。</p>
      <ItemTooltip v-if="selected && !selected.slot" :item="selected" />
    </EquipmentChange>
  </Modal>
</template>
<style scoped>
.equipment-grid {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.vacant { border-style: dashed; }
.vacant .ink-icon { border: 0; color: var(--accent); }
@media (max-width: 680px) {
  .equipment-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .slot { padding: 8px; gap: 4px; }
  .slot .ink-icon { --size: 30px; }
}
</style>
