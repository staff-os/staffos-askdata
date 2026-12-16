<script setup lang="ts">
import type { Trial } from "./scopes";
defineProps<{ items: Trial["decision"]["restrictions"] }>();
</script>
<template>
  <details v-if="items?.length" class="restrictions" open>
    <summary>不可用指标 · {{ items.length }}</summary>
    <ul>
      <li v-for="item in items" :key="item.code">
        <b>{{ item.name }}</b
        ><span>{{ item.reason }}</span>
      </li>
    </ul>
  </details>
</template>
<style scoped>
.restrictions {
  background: var(--bg);
  padding: 12px;
  border-radius: 8px;
  margin: 12px 0;
  font-size: 13px;
  overflow-wrap: anywhere;
}
summary {
  font-weight: 600;
  cursor: pointer;
}
ul {
  padding: 0;
  list-style: none;
  max-height: 172px;
  overflow: auto;
  margin: 8px 0 0;
}
li {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px 12px;
  flex-wrap: wrap;
  padding: 7px 0;
}
li + li {
  border-top: 1px solid var(--edge);
}
li span {
  color: var(--muted);
}
</style>
