<script setup lang="ts">
import type { Item } from '../types'
import InkIcon from './InkIcon.vue'
defineProps<{ item: Item }>()
</script>
<template>
  <button class="slot" :data-quality="item.quality">
    <InkIcon :code="item.itemCode" />
    <span v-if="item.category === '工具'">{{ item.name }}<small>{{ item.tier }} 阶 · {{ item.equipSlot }}</small></span>
    <span v-else
      >{{ item.name }} × {{ item.quantity
      }}<small>{{ item.quality }} {{ item.slot ? '已装备 · ' + item.slot : item.category }}</small></span
    >
  </button>
</template>
