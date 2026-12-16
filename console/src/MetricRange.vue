<script setup lang="ts">
import { computed } from "vue";
import { Plus, ListTree, X } from "lucide-vue-next";
import { type FilterGroup, type Criterion, rangeSize } from "./metricFilter";

const props = defineProps<{
  group: FilterGroup;
  axes: string[];
  options?: Record<string, string[]>;
  path: string;
  depth: number;
  total: number;
}>();
const emit = defineEmits<{ change: [value: FilterGroup]; remove: [] }>();
const size = computed(() => rangeSize(props.group));
const sole = computed(
  () => props.group.groups.length + props.group.values.length === 1,
);
const name = computed(() =>
  props.depth === 1 ? "业务范围" : "条件组 " + props.path,
);
const entry = (i: number) =>
  props.depth === 1 && i === 0
    ? ""
    : " " + (props.depth === 1 ? "" : props.path + ".") + (i + 1);
function patch(changes: Partial<FilterGroup>) {
  emit("change", { ...props.group, ...changes });
}
function update(i: number, value: Criterion) {
  patch({ values: props.group.values.map((c, k) => (k === i ? value : c)) });
}
function add(nested: boolean) {
  const used = props.group.values.map((v) => v.field);
  const field =
    props.axes.find((axis) => !used.includes(axis)) || props.axes[0] || "";
  const row = { field, value: "" };
  if (nested)
    patch({
      groups: [
        ...props.group.groups,
        {
          mode: props.group.mode === "and" ? "or" : "and",
          values: [row],
          groups: [],
        },
      ],
    });
  else patch({ values: [...props.group.values, row] });
}
function replace(i: number, next?: FilterGroup) {
  if (!next && sole.value) {
    patch({ values: [{ field: props.axes[0] || "", value: "" }], groups: [] });
    return;
  }
  patch({
    groups: props.group.groups.flatMap((g, k) =>
      k !== i ? [g] : next ? [next] : [],
    ),
  });
}
</script>
<template>
  <div
    class="range"
    :class="{ inner: depth > 1 }"
    role="group"
    :aria-label="name"
  >
    <div class="range-head">
      <b>{{ name }}</b
      ><small>{{ size }}{{ depth === 1 ? " / 12" : "" }} 条</small>
      <div class="switch">
        <button
          type="button"
          v-for="m in ['and', 'or'] as const"
          :key="m"
          :aria-label="name + ' · ' + (m === 'and' ? '且' : '或')"
          :aria-pressed="group.mode === m"
          @click="patch({ mode: m })"
        >
          {{ m === "and" ? "且" : "或" }}
        </button>
      </div>
      <button
        v-if="depth > 1"
        type="button"
        class="remove"
        :aria-label="'移除' + name"
        @click="emit('remove')"
      >
        <X :size="15" />
      </button>
    </div>
    <small>{{
      group.mode === "and"
        ? "本组所有条件都要满足"
        : "本组满足任一条件即可，重叠记录只算一次"
    }}</small>
    <div v-for="(row, i) in group.values" :key="i" class="criterion">
      <select
        :aria-label="'条件维度' + entry(i)"
        :value="row.field"
        @change="
          update(i, {
            field: ($event.target as HTMLSelectElement).value,
            value: '',
          })
        "
      >
        <option v-if="!axes.includes(row.field)" :value="row.field" disabled>
          {{ row.field ? row.field + "（已失效）" : "请先选择基础指标" }}
        </option>
        <option v-for="d in axes" :key="d">{{ d }}</option>
      </select>
      <span>等于</span>
      <input
        :aria-label="'条件值' + entry(i)"
        :value="row.value"
        :list="'metric-' + path + '-' + i"
        maxlength="120"
        placeholder="选择或输入完整值"
        @input="
          update(i, {
            field: row.field,
            value: ($event.target as HTMLInputElement).value,
          })
        "
      />
      <datalist :id="'metric-' + path + '-' + i">
        <option v-for="v in options?.[row.field]" :key="v" :value="v" />
      </datalist>
      <button
        v-if="!sole"
        type="button"
        class="remove"
        :aria-label="'移除条件' + entry(i)"
        @click="patch({ values: group.values.filter((_, k) => k !== i) })"
      >
        <X :size="15" />
      </button>
    </div>
    <MetricRange
      v-for="(child, i) in group.groups"
      :key="i"
      :path="depth === 1 ? String(i + 1) : path + '.' + (i + 1)"
      :group="child"
      :axes="axes"
      :total="total"
      :depth="depth + 1"
      :options="options"
      @change="replace(i, $event)"
      @remove="replace(i)"
    />
    <div class="tools">
      <button
        type="button"
        :aria-label="name + '添加条件'"
        :disabled="total >= 12 || !axes.length"
        @click="add(false)"
      >
        <Plus :size="14" />添加条件
      </button>
      <button
        v-if="depth < 3"
        type="button"
        :aria-label="name + '添加条件组'"
        :disabled="total >= 12 || !axes.length"
        @click="add(true)"
      >
        <ListTree :size="15" />添加条件组
      </button>
    </div>
    <small v-if="depth === 1 && !axes.length"
      >请先选择含适用维度的基础指标。</small
    >
    <small v-else-if="depth === 1 && total >= 12"
      >已达 12 条上限，移除条件后可继续添加。</small
    >
  </div>
</template>
<style scoped>
.range {
  margin: 14px 0;
  border: 1px solid var(--edge);
  border-radius: 10px;
  min-width: 0;
  padding: 14px;
  container-type: inline-size;
}
.inner {
  margin: 12px 0;
  padding: 10px;
  border-left: 3px solid var(--green);
  background: var(--tint);
}
.inner .inner {
  background: white;
}
.range-head,
.switch,
.tools {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.range-head {
  margin-bottom: 4px;
  font-size: 14px;
}
.switch {
  gap: 0;
  margin-left: auto;
  padding: 3px;
  border-radius: 8px;
  background: #e9eef7;
}
.switch button {
  padding: 4px 12px;
  font-size: 13px;
  border: 0;
  background: transparent;
  min-height: 0;
}
.switch button[aria-pressed="true"] {
  color: var(--green);
  background: white;
  box-shadow: 0 1px 3px #10225322;
  font-weight: 600;
}
.criterion {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1.5fr) auto;
  align-items: center;
  gap: 7px;
  margin: 10px 0;
  font-size: 13px;
}
.criterion select,
.criterion input {
  min-width: 0;
  width: 100%;
  padding: 8px;
  font-size: 13px;
}
.remove,
.tools button {
  display: inline-flex;
  gap: 4px;
  align-items: center;
  padding: 5px 6px;
  border: none;
  min-height: 28px;
  background: transparent;
  font-size: 13px;
  color: var(--green);
}
.remove {
  color: var(--muted);
}
.remove:hover {
  color: #b42318;
}
@container (max-width:370px) {
  .criterion {
    grid-template-columns: minmax(0, 1fr) auto auto;
  }
  .criterion input {
    grid-row: 2;
    grid-column: 1/-1;
  }
  .switch button {
    padding: 4px 7px;
  }
}
@media (max-width: 560px) {
  .range {
    padding: 8px;
  }
}
</style>
