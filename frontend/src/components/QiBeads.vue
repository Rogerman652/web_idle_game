<script setup lang="ts">
defineProps<{ values: string; compact?: boolean; carried?: number }>()
</script>
<template>
  <span class="beads" :class="{ compact }">
    <span v-for="(element, i) in values" :key="i" :data-qi="element"
      :title="element + '气' + (carried == null ? '' : i < carried ? ' · 上回合留存' : ' · 本回合吸入')"
      :class="{ reserve: carried && i < carried }">{{ element }}</span>
  </span>
</template>
<style scoped>
.beads { display: inline-flex; gap: 4px; align-items: center; flex-wrap: wrap; }
.beads span {
  --hue: var(--ink);
  position: relative;
  display: grid;
  place-items: center;
  border-radius: 50%;
  width: 30px;
  height: 30px;
  font: bold 16px var(--serif);
  color: white;
  background: radial-gradient(ellipse at 36% 10%, #ffffff28, transparent 68%), var(--hue);
  box-shadow: inset 0 0 0 2px #fffcf4, inset 0 0 0 3px var(--hue), 0 0 0 1px var(--hue);
}
.beads.compact span { width: 23px; height: 23px; box-shadow: none; font-size: 14px; }
.beads .reserve::after { content: ''; position: absolute; bottom: -5px; width: 12px; border-bottom: 2px solid var(--hue); }
.beads [data-qi="风"] { --hue: #275672; }
.beads [data-qi="火"] { --hue: #a83220; }
.beads [data-qi="土"] { --hue: #80511b; }
.beads [data-qi="木"] { --hue: #18634b; }
.beads [data-qi="雷"] { --hue: #634576; }
</style>
