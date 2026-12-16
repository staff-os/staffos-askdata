<script setup lang="ts">
import { Database, FileSpreadsheet, Server, Unplug } from "lucide-vue-next";
defineProps<{ kind: string }>();
</script>
<template>
  <span class="source-icon" :class="kind"
    ><component
      :is="
        kind === 'postgres'
          ? Database
          : kind === 'mysql'
            ? Server
            : kind === 'csv'
              ? FileSpreadsheet
              : Unplug
      "
      :size="20"
      :stroke-width="1.8"
  /></span>
</template>
<style scoped>
.source-icon {
  display: inline-grid;
  flex: none;
  place-items: center;
  width: 36px;
  height: 36px;
  border-radius: 9px;
  background: var(--bg);
  color: var(--muted);
}
.postgres {
  background: #e7efff;
  color: #325dd3;
}
.mysql {
  background: #e0f4fc;
  color: #01799a;
}
.csv {
  background: #ddf5e9;
  color: #0a8055;
}
</style>
