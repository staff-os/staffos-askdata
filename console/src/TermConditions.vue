<script setup lang="ts">
import { computed } from "vue";
import { ListFilter, Plus, X, Check } from "lucide-vue-next";
import { conditions, groupValues, type Term, type Fixed } from "./vocabulary";
const props = defineProps<{
  term: Term;
  dims: { label: string }[];
  options?: Record<string, string[]>;
}>();
const emit = defineEmits<{ update: [items: Fixed[]] }>();
const fixed = computed(() => conditions(props.term));
const rows = computed<Fixed[]>(() =>
  fixed.value.length ? fixed.value : [{ field: "", value: "" }],
);
const available = computed(() =>
  props.dims.filter((d) => !fixed.value.some((c) => c.field === d.label)),
);
function choices(field: string) {
  const list = props.options?.[field];
  return Array.isArray(list) ? list : [];
}
function set(i: number, field: string, values = [""]) {
  const next = [...fixed.value];
  if (field) {
    const [value, ...also] = values;
    next[i] = also.length ? { field, value, also } : { field, value };
  } else next.splice(i, 1);
  emit("update", next);
}
function change(i: number, c: Fixed, j: number, value?: string) {
  const values = groupValues(c);
  if (value === undefined) values.splice(j, 1);
  else values[j] = value;
  set(i, c.field, values.length ? values : [""]);
}
function toggle(i: number, c: Fixed, value: string) {
  const values = groupValues(c),
    current = values.indexOf(value);
  const blank = values.indexOf("");
  if (current >= 0) change(i, c, current);
  else if (blank >= 0 || values.length < 20)
    change(i, c, blank >= 0 ? blank : values.length, value);
}
function issue(c: Fixed) {
  const values = groupValues(c);
  if (values.some((v) => !v.trim() || v !== v.trim()))
    return "请填入完整值，移除空行或首尾空格。";
  if (new Set(values).size !== values.length)
    return "同一组有重复值，请移除重复项。";
  return "";
}
function add() {
  const next = available.value[0];
  if (next && fixed.value.length < 4) set(fixed.value.length, next.label);
}
</script>
<template>
  <section class="criteria">
    <div class="bar">
      <strong><ListFilter :size="15" />固定条件</strong>
      <small>{{
        fixed.length
          ? "同组满足任一值，各组同时满足"
          : "当前口径包含全部授权记录"
      }}</small>
    </div>
    <div class="criterion" v-for="(c, i) in rows" :key="i">
      <div class="head">
        <b>{{ i ? "且" : "当" }}</b>
        <select
          :aria-label="i ? '固定条件 ' + (i + 1) : '固定条件'"
          :value="c.field"
          @change="set(i, ($event.target as HTMLSelectElement).value)"
        >
          <option value="">
            {{ fixed.length > 1 ? "移除此条件" : "全部记录" }}
          </option>
          <option
            v-if="c.field && !dims.some((d) => d.label === c.field)"
            :value="c.field"
          >
            {{ c.field }}（需重选）
          </option>
          <option
            v-for="d in dims"
            :key="d.label"
            :disabled="
              d.label !== c.field &&
              fixed.some((other) => other.field === d.label)
            "
            :value="d.label"
          >
            {{ d.label }}
          </option>
        </select>
        <template v-if="c.field">
          <small>{{ c.also?.length ? "满足任一值" : "等于" }}</small>
          <button
            class="link"
            :aria-label="'移除条件 ' + (i + 1)"
            @click="set(i, '')"
          >
            <X :size="16" />
          </button>
        </template>
      </div>
      <template v-if="c.field">
        <div class="values">
          <div class="val" v-for="(value, j) in groupValues(c)" :key="j">
            <span>{{ j ? "或" : "值" }}</span>
            <input
              :aria-label="
                j
                  ? c.field + ' 可选值 ' + (j + 1)
                  : i
                    ? '固定条件值 ' + (i + 1)
                    : '固定条件值'
              "
              :list="'term-options-' + i"
              :value="value"
              @input="
                change(i, c, j, ($event.target as HTMLInputElement).value)
              "
              maxlength="120"
              placeholder="选择或输入完整值"
            />
            <button
              v-if="c.also?.length"
              class="link"
              :aria-label="'移除' + c.field + '值 ' + (j + 1)"
              @click="change(i, c, j)"
            >
              <X :size="15" />
            </button>
          </div>
        </div>
        <datalist :id="'term-options-' + i">
          <option v-for="v in choices(c.field)" :key="v" :value="v" />
        </datalist>
        <div class="picks" v-if="choices(c.field).length">
          <button
            v-for="v in choices(c.field).slice(0, 8)"
            :key="v"
            :aria-pressed="groupValues(c).includes(v)"
            :aria-label="c.field + ' 选择 ' + v"
            :disabled="
              groupValues(c).length >= 20 &&
              !groupValues(c).includes(v) &&
              !groupValues(c).includes('')
            "
            @click="toggle(i, c, v)"
          >
            <Check v-if="groupValues(c).includes(v)" :size="13" />{{ v }}
          </button>
        </div>
        <div class="bar">
          <button
            class="link"
            :disabled="groupValues(c).length >= 20 || !!issue(c)"
            :aria-label="c.field + ' 添加同组值'"
            @click="change(i, c, groupValues(c).length, '')"
          >
            <Plus :size="14" />添加同组值
          </button>
          <small v-if="issue(c)" class="warning" role="status">{{
            issue(c)
          }}</small>
          <small v-else>{{ groupValues(c).length }} / 20 个值</small>
        </div>
      </template>
    </div>
    <div class="bar foot" v-if="fixed.length">
      <button
        class="link"
        v-if="available.length && fixed.length < 4"
        @click="add"
      >
        <Plus :size="15" />添加条件
      </button>
      <small>输入框可查本版前 100 个候选值。</small>
    </div>
  </section>
</template>
<style scoped>
.criteria {
  margin: 16px 0;
  border: 1px solid var(--edge);
  background: var(--bg);
  border-radius: 10px;
  padding: 14px;
  font-size: 13px;
  min-width: 0;
}
.bar,
.bar strong,
.picks,
.head,
.val {
  display: flex;
  align-items: center;
  gap: 8px;
}
.bar,
.picks {
  flex-wrap: wrap;
}
.bar {
  justify-content: space-between;
}
small,
.val span {
  color: var(--muted);
  font-size: 12px;
}
.criterion {
  background: var(--panel);
  padding: 10px 12px;
  margin-top: 10px;
  border: 1px solid var(--edge);
  border-radius: 8px;
  min-width: 0;
}
.head b {
  color: var(--accent);
}
.head small,
.val span {
  flex: none;
}
.head select,
.val input {
  flex: 1;
  min-width: 0;
  width: 100%;
  font-weight: 400;
  background: var(--panel);
}
.criteria .link {
  justify-content: center;
  min-height: 30px;
  padding: 4px;
}
.values {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(200px, 100%), 1fr));
  margin: 10px 0;
  gap: 8px 12px;
}
.val {
  min-width: 0;
}
.picks {
  gap: 6px;
  margin-bottom: 8px;
}
.picks button {
  padding: 4px 9px;
  min-height: 28px;
  font-size: 12px;
  max-width: 100%;
  white-space: normal;
  overflow-wrap: anywhere;
}
.picks button[aria-pressed="true"] {
  border-color: var(--accent);
  color: var(--accent);
  background: var(--tint);
}
.foot {
  margin-top: 10px;
}
.warning {
  color: var(--danger, #b24016);
}
@media (max-width: 600px) {
  .criteria {
    padding: 10px;
  }
  .criterion {
    padding: 8px;
  }
  .head {
    gap: 5px;
  }
  .picks button {
    min-height: 34px;
  }
}
</style>
