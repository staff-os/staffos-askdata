<script setup lang="ts">
import { ListChecks } from "lucide-vue-next";
import { operations } from "./datasets";
import type { Trial } from "./vocabulary";
defineProps<{ trials: Trial[] }>();
</script>
<template>
  <details class="term-trials" open>
    <summary>
      <ListChecks :size="15" />逐条试问 · {{ trials.length }} 条通过
    </summary>
    <div class="results">
      <article v-for="t in trials" :key="t.name">
        <div>
          <strong>{{ t.name }}</strong
          ><small v-if="t.word !== t.name">命中「{{ t.word }}」</small>
          <p>{{ t.question }}</p>
        </div>
        <div class="amount">
          <strong>{{ t.total ?? "无有效数值" }}</strong
          ><small
            >{{ t.measure }} ·
            {{ t.op === "count" ? "计数" : operations[t.op] }} ·
            {{ t.rows }} 行</small
          ><small v-if="t.group">按{{ t.group }}分组</small>
        </div>
      </article>
    </div>
  </details>
</template>
<style scoped>
.term-trials {
  margin-top: 14px;
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 9px;
  overflow: hidden;
}
summary {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  font-size: 14px;
  font-weight: 600;
  padding: 12px 14px;
}
summary::after {
  content: "展开";
  margin-left: auto;
  color: var(--green);
  font-size: 12px;
}
details[open] summary::after {
  content: "收起";
}
summary svg,
.amount strong {
  color: var(--green);
}
.results {
  max-height: 320px;
  overflow: auto;
}
article {
  border-top: 1px solid var(--edge);
  padding: 12px 14px;
  display: grid;
  grid-template-columns: 1.3fr 1fr;
  gap: 14px;
  font-size: 13px;
  overflow-wrap: anywhere;
}
article p {
  margin: 5px 0 0;
  line-height: 1.6;
}
article small {
  display: block;
  margin-top: 4px;
}
.amount {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.amount strong {
  font-size: 16px;
}
@media (max-width: 540px) {
  article {
    grid-template-columns: 1fr;
    gap: 4px;
  }
  .amount {
    text-align: left;
  }
  .amount small {
    display: inline;
    margin-left: 6px;
  }
}
</style>
