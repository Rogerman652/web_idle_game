<script setup lang="ts">
import { computed, ref } from 'vue'
import { inkIcon, type IconGroup } from '../ink'

const props = withDefaults(defineProps<{ code: string; group?: IconGroup }>(), { group: 'items' })
const src = computed(() => inkIcon(props.group, props.code))
const failed = ref<string>()
</script>
<template>
  <span class="ink-icon" aria-hidden="true">
    <img v-if="src && src !== failed" :key="src" :src="src" alt="" @error="failed = src" />
    <template v-else-if="group === 'navigation' && code === 'secret'">秘</template>
    <template v-else-if="group === 'navigation' && code === 'forge'">器</template>
    <template v-else-if="group === 'navigation' && code === 'equipment'">装</template>
    <template v-else-if="group === 'navigation' && code === 'book'">鉴</template>
    <template v-else-if="group === 'navigation' && code === 'market'">市</template>
    <template v-else-if="group === 'navigation' && code === 'commerce'">商</template>
    <template v-else-if="group === 'navigation' && code === 'garden'">府</template>
    <template v-else-if="group !== 'navigation'">{{ code.slice(0, 1) }}</template>
  </span>
</template>
