<script setup lang="ts">
import type { Result } from "./result";
import { busy } from "./api";
import { computed } from "vue";
import { SlidersHorizontal } from "lucide-vue-next";
const props = defineProps<{ result: Result; regions: string[] }>();
const emit = defineEmits<{
  adjust: [text: string, change: { field: string; value: string }];
}>();
const axes = computed(() => props.result.dimensions || []);
const groups = computed(() =>
  Object.entries({
    total: "合计",
    region: "按区域",
    channel: "按渠道",
    both: "区域 × 渠道",
    month: "按月",
  }).filter(
    ([k]) =>
      k === "total" ||
      axes.value.includes(k) ||
      (k === "both" &&
        ["region", "channel"].every((v) => axes.value.includes(v))),
  ),
);
function change(field: string, event: Event) {
  const el = event.target as HTMLSelectElement;
  emit("adjust", el.selectedOptions[0].text, { field, value: el.value });
}
</script>
<template>
  <div class="criteria">
    <SlidersHorizontal :size="16" />
    <label class="inline"
      >分组<select
        aria-label="修改分组"
        :disabled="busy"
        :value="result.plan.group"
        @change="change('group', $event)"
      >
        <option v-for="[key, title] in groups" :key="key" :value="key">
          {{ title }}
        </option>
      </select></label
    >
    <label v-if="axes.includes('region')" class="inline"
      >区域<select
        aria-label="修改区域"
        :disabled="busy"
        :value="result.plan.region || ''"
        @change="change('region', $event)"
      >
        <option value="">全部授权区域</option>
        <option v-for="v in regions" :key="v">{{ v }}</option>
      </select></label
    >
    <label v-if="axes.includes('channel')" class="inline"
      >渠道<select
        aria-label="修改渠道"
        :disabled="busy"
        :value="result.plan.channel || ''"
        @change="change('channel', $event)"
      >
        <option value="">全部渠道</option>
        <option>线上</option>
        <option>线下</option>
      </select></label
    >
  </div>
</template>
<style scoped>
.criteria {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  align-items: center;
  padding-bottom: 14px;
  margin-bottom: 16px;
  border-bottom: 1px solid var(--edge);
  color: var(--muted);
  font-size: 13px;
}
.criteria select {
  margin: 0;
  padding: 7px 10px;
  width: auto;
  color: var(--ink);
}
@container (max-width:520px) {
  svg {
    display: none;
  }
  .criteria {
    gap: 8px;
  }
  .criteria label {
    width: 100%;
    justify-content: space-between;
  }
  .criteria select {
    width: 75%;
  }
}
</style>
