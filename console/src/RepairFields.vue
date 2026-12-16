<script setup lang="ts">
import { computed } from "vue";
import { ArrowRight, ListRestart, Undo2 } from "lucide-vue-next";
import { operations, type Field } from "./datasets";
import { references, type Calculation } from "./calculations";
import { assignColumn, freeTarget, type Repair } from "./repairs";
const props = defineProps<{
  items: Repair[];
  fields: Field[];
  calculations: Calculation[];
  sourceName: (id: string) => string;
}>();
const done = computed(
  () => props.items.filter((r) => r.chosen || r.removed).length,
);
function usage(f: Field) {
  const names = props.calculations
    .filter((c) => references(c.formula, f.label))
    .map((c) => c.label);
  if (names.length) return "公式引用 · " + names.join("、");
  return "";
}
function role(f: Field) {
  if (f.role === "number") return "度量 · " + operations[f.op];
  return (
    {
      input: "计算输入",
      day: "日期维度",
      month: "月份维度",
      text: "文本维度",
    } as Record<string, string>
  )[f.role];
}
function choose(r: Repair, event: Event) {
  const value = (event.target as HTMLSelectElement).value;
  assignColumn(r, props.fields, value === "remove" ? null : value.slice(4));
}
</script>
<template>
  <section class="repairs" aria-label="修复缺失字段">
    <div class="dsbar">
      <h2>
        <ListRestart :size="18" />{{
          items.some((r) => r.previousSource) ? "匹配迁移字段" : "修复缺失字段"
        }}
      </h2>
      <small aria-live="polite">已处理 {{ done }} / {{ items.length }}</small>
    </div>
    <p>
      以下字段需要重新指定来源。请选择目标表中的列，沿用原显示名、角色和汇总方式，或明确移除。已发布数据暂不受影响。
    </p>
    <div class="repair-row" v-for="r in items" :key="r.original.label">
      <div>
        <b>{{ r.original.label }}</b> · {{ role(r.original)
        }}<small
          ><template v-if="r.previousSource"
            >{{ sourceName(r.previousSource) }} → </template
          >{{ sourceName(r.original.source!) }} ·
          <code>{{ r.original.column }}</code> {{ r.previous }}</small
        >
        <small v-if="usage(r.original)" class="warning"
          >{{ usage(r.original)
          }}{{ r.removed ? "，请同步调整公式" : "" }}</small
        >
      </div>
      <ArrowRight :size="16" />
      <div v-if="r.chosen || r.removed" class="repair-action">
        <span v-if="r.chosen"
          >已匹配 <b>{{ r.chosen.column }}</b></span
        ><span v-else class="warning">移除原字段</span>
        <button
          class="link"
          :aria-label="'撤销处理' + r.original.label"
          @click="assignColumn(r, fields, '')"
        >
          <Undo2 :size="14" />撤销
        </button>
      </div>
      <select
        v-else
        :aria-label="'匹配新列' + r.original.label"
        value=""
        @change="choose(r, $event)"
      >
        <option disabled value="">选择目标列或移除</option>
        <template v-for="o in r.options" :key="o.name">
          <option v-if="freeTarget(r, fields, o.name)" :value="'col:' + o.name">
            {{ o.name }} · {{ o.type }}
          </option>
        </template>
        <option value="remove">移除原字段</option>
      </select>
    </div>
  </section>
</template>
<style scoped>
.ds .repairs {
  border-left: 3px solid #d88518;
  margin-bottom: 16px;
}
.repairs p {
  font-size: 13px;
  color: var(--muted);
  margin: 8px 0 14px;
}
.repair-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 24px minmax(0, 1fr);
  align-items: center;
  gap: 14px;
  padding: 14px 0;
  border-top: 1px solid var(--edge);
  font-size: 14px;
  overflow-wrap: anywhere;
}
.repair-row:last-child {
  padding-bottom: 0;
}
.repair-row small {
  display: block;
  margin-top: 4px;
}
.repair-row > svg {
  color: var(--muted);
}
.repair-row select {
  width: 100%;
  min-width: 0;
}
.repair-action {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  color: var(--green);
}
@media (max-width: 740px) {
  .repair-row {
    grid-template-columns: minmax(0, 1fr);
    gap: 9px;
  }
  .repair-row > svg {
    display: none;
  }
}
</style>
