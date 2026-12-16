<script setup lang="ts">
import { computed } from "vue";
import { ArrowUp, ArrowDown, X, CornerDownRight } from "lucide-vue-next";
import type { Editor } from "./canvas";
import { steps, drillIssue } from "./drill";
const props = defineProps<{ index: number; common: string[] }>();
const widget = defineModel<Editor>({ required: true });
const query = computed(() => widget.value.intent.query);
const all = computed(() => steps(widget.value));
const issue = computed(() => drillIssue(widget.value, props.common));
const unused = computed(() =>
  props.common.filter(
    (field) =>
      field !== query.value.group &&
      field !== query.value.column &&
      !all.value.includes(field),
  ),
);
function update(fields: string[]) {
  widget.value = {
    ...widget.value,
    drill: fields[0] ?? "",
    levels: fields.length > 1 ? fields.slice(1) : undefined,
  };
}
function pick(i: number, event: Event) {
  const key = (event.target as HTMLSelectElement).value;
  const next = [...all.value];
  next[i] = key;
  update(next);
}
function move(i: number, offset: number) {
  const next = [...all.value];
  const [field] = next.splice(i, 1);
  next.splice(i + offset, 0, field);
  update(next);
}
</script>
<template>
  <section class="drill-setup" :aria-label="'组件下钻路径' + index">
    <div class="drill-order">
      <span class="base">{{ query.group }}</span>
      <div v-for="(name, i) in all" :key="name" class="stage">
        <CornerDownRight :size="14" />
        <select
          v-if="i > 0"
          :aria-label="'组件' + index + '第' + (i + 1) + '级下钻'"
          :value="name"
          @change="pick(i, $event)"
        >
          <option :value="name">{{ name }}</option>
          <option v-for="field in unused" :key="field">{{ field }}</option>
        </select>
        <strong v-else>{{ name }}</strong>
        <button
          v-if="i > 0"
          :aria-label="'提前' + name"
          title="提前一级"
          @click="move(i, -1)"
        >
          <ArrowUp :size="13" />
        </button>
        <button
          v-if="i < all.length - 1"
          :aria-label="'后移' + name"
          title="后移一级"
          @click="move(i, 1)"
        >
          <ArrowDown :size="13" />
        </button>
        <button
          :aria-label="'删除层级' + name"
          title="移除此层"
          @click="update(all.filter((f) => f !== name))"
        >
          <X :size="14" />
        </button>
      </div>
      <select
        v-if="all.length < 4 && unused.length"
        :aria-label="'添加下钻层级' + index"
        value=""
        @change="pick(all.length, $event)"
      >
        <option value="" disabled>＋ 添加层级</option>
        <option v-for="field in unused" :key="field">{{ field }}</option>
      </select>
    </div>
    <small v-if="issue" role="alert">{{ issue }}</small>
    <small v-else
      >单选进入下一级，多选或日期区间停在当层。已设 {{ all.length }} / 4
      级。</small
    >
  </section>
</template>
<style scoped>
.drill-setup {
  margin-top: 12px;
  border-block: 1px solid var(--edge);
  padding: 10px 0;
}
.drill-order,
.stage {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
  min-width: 0;
  font-size: 13px;
}
.drill-order {
  gap: 8px;
  margin-bottom: 6px;
}
.stage {
  padding: 3px 6px;
  border: 1px solid var(--edge);
  border-radius: 7px;
  background: var(--panel, white);
}
.stage strong,
.base {
  max-width: 160px;
  overflow-wrap: anywhere;
}
.stage svg {
  color: var(--muted);
}
.stage button {
  border: 0;
  background: transparent;
  min-height: 26px;
  padding: 4px;
}
.stage button:hover {
  background: var(--tint);
}
.drill-order select {
  width: auto;
  min-width: 0;
  max-width: 168px;
  font-size: 13px;
  padding: 5px 8px;
  min-height: 28px;
}
.drill-order > select {
  border-style: dashed;
  color: var(--accent, #3154de);
}
small {
  font-size: 12px;
  color: var(--muted);
}
[role="alert"] {
  color: var(--danger, #b33d32);
}
</style>
