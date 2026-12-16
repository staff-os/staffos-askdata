<script setup lang="ts">
import { computed, ref } from "vue";
import { ChevronDown, ShieldCheck } from "lucide-vue-next";
import type { ModelField } from "./datasets";
import {
  type Quality,
  ruleCount,
  ruleText,
  temporalFields,
  qualityError,
  qualityDraft,
} from "./quality";
const props = defineProps<{ fields: ModelField[] }>();
const rules = defineModel<Quality>({ required: true });
const expanded = ref(!!ruleCount(rules.value));
const dimensions = computed(() =>
  props.fields.filter((f) => f.role !== "number"),
);
const dates = computed(() => temporalFields(props.fields));
const month = computed(() =>
  dates.value.some(
    (f) => f.label === rules.value.window?.field && f.role === "month",
  ),
);
const issue = computed(() => qualityError(rules.value, props.fields));
const choices = computed(() =>
  [
    {
      key: "unique" as const,
      title: "业务唯一键",
      help: "选择 1 至 4 个维度。组合不能重复，任一项都不能为空。",
      fields: dimensions.value,
    },
    {
      key: "required" as const,
      title: "必填字段",
      help: "所选字段每行都要有值，数字 0 也算有效。",
      fields: props.fields,
    },
  ].map((c) => ({
    ...c,
    missing: rules.value[c.key].filter(
      (k) => !c.fields.some((f) => f.label === k),
    ),
  })),
);
function setDate(event: Event) {
  const field = (event.target as HTMLSelectElement).value;
  rules.value.window = field ? { field, from: "", through: "" } : undefined;
}
</script>
<template>
  <section class="rules">
    <button
      class="toggle link"
      aria-label="发布质量规则"
      :aria-expanded="expanded"
      @click="expanded = !expanded"
    >
      <ShieldCheck :size="18" />发布质量规则
      <small>{{ ruleCount(rules) ? ruleCount(rules) + " 条" : "可选" }}</small
      ><ChevronDown :size="16" />
    </button>
    <p v-if="!expanded">
      {{
        ruleCount(rules)
          ? ruleText(rules)
          : "检查唯一键、必填字段与日期范围，未通过时保留上版数据。"
      }}
    </p>
    <template v-else>
      <p>在发布前检查全部数据，追加时包括历史记录。规则随版本保存。</p>
      <div v-for="c in choices" :key="c.key" class="rule">
        <div>
          <b>{{ c.title }}</b
          ><small>{{ c.help }}</small>
        </div>
        <div class="options">
          <label v-for="v in c.missing" :key="v" class="invalid"
            ><input type="checkbox" v-model="rules[c.key]" :value="v" />{{
              v
            }}
            · 已失效</label
          >
          <label
            v-for="f in c.fields"
            :key="f.label"
            :class="{ picked: rules[c.key].includes(f.label) }"
          >
            <input
              type="checkbox"
              v-model="rules[c.key]"
              :value="f.label"
              :aria-label="c.title + f.label"
              :disabled="
                c.key === 'unique' &&
                rules.unique.length >= 4 &&
                !rules.unique.includes(f.label)
              "
            />{{ f.label }}
          </label>
          <small v-if="!c.fields.length"
            >请先启用{{ c.key === "unique" ? "维度" : "分析字段" }}</small
          >
        </div>
      </div>
      <div class="rule">
        <div>
          <b>日期范围</b
          ><small>包含起止两端。空日期和范围外的记录都会阻止发布。</small>
        </div>
        <div class="dates">
          <label
            >检查字段<select
              aria-label="质量日期字段"
              :value="rules.window?.field || ''"
              @change="setDate"
            >
              <option value="">不限制日期</option>
              <option
                v-if="
                  rules.window &&
                  !dates.some((f) => f.label === rules.window?.field)
                "
                :value="rules.window.field"
                disabled
              >
                {{ rules.window.field }} · 已失效
              </option>
              <option v-for="f in dates" :key="f.label" :value="f.label">
                {{ f.label }} · 按{{ f.role === "month" ? "月" : "日" }}
              </option>
            </select></label
          >
          <template v-if="rules.window">
            <label
              >开始{{ month ? "月份" : "日期"
              }}<input
                v-model="rules.window.from"
                :type="month ? 'month' : 'date'"
                aria-label="质量开始时间"
            /></label>
            <label
              >结束{{ month ? "月份" : "日期"
              }}<input
                v-model="rules.window.through"
                :type="month ? 'month' : 'date'"
                aria-label="质量结束时间"
            /></label>
          </template>
          <small v-else-if="!dates.length">启用按日或按月的维度后可选</small>
        </div>
      </div>
      <button
        class="link"
        v-if="ruleCount(rules)"
        @click="rules = qualityDraft()"
      >
        清空规则
      </button>
    </template>
    <p class="warning" v-if="issue">{{ issue }}</p>
  </section>
</template>
<style scoped>
.rules .toggle {
  padding: 0;
  width: 100%;
  justify-content: flex-start;
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
}
.toggle svg {
  color: var(--green);
  flex-shrink: 0;
}
.toggle svg:last-child {
  margin-left: auto;
}
.toggle[aria-expanded="true"] svg:last-child {
  transform: rotate(180deg);
}
.rules p {
  font-size: 13px;
  margin: 6px 0 0;
}
.rule {
  display: grid;
  grid-template-columns: minmax(155px, 24%) minmax(0, 1fr);
  gap: 18px;
  border-top: 1px solid var(--edge);
  padding: 16px 0;
  margin-top: 8px;
}
.rule small {
  display: block;
  line-height: 1.6;
  margin-top: 4px;
}
.options,
.dates {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  align-items: center;
}
.rule label {
  margin: 0;
  font-size: 14px;
}
.options label {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 10px;
  border: 1px solid var(--edge);
  border-radius: 7px;
  cursor: pointer;
}
.options input {
  margin: 0;
  flex: none;
}
.options .picked {
  background: var(--tint);
  color: var(--green);
  border-color: var(--green);
}
.invalid {
  color: #af3524;
}
.dates label {
  flex: 1 1 144px;
  min-width: 0;
}
.dates input,
.dates select {
  width: 100%;
  min-width: 0;
  margin: 6px 0 0;
}
@media (max-width: 760px) {
  .rule {
    grid-template-columns: minmax(0, 1fr);
    gap: 10px;
  }
  .rules {
    padding: 14px;
  }
}
</style>
