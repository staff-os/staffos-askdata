<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { CalendarDays } from "lucide-vue-next";
import { recentPeriod, type Calendar, type Filter } from "./dialogue";
const props = defineProps<{
  calendar: Calendar;
  current?: Filter;
  disabled: boolean;
  checked?: boolean;
}>();
const emit = defineEmits<{
  dirty: [value: boolean];
  edit: [];
  check: [from: string, through: string];
}>();
const month = computed(() => props.calendar.role === "month");
const type = computed(() => (month.value ? "month" : "date"));
const from = ref("");
const through = ref("");
function reset() {
  from.value = props.current?.through ? props.current.value : "";
  through.value = props.current?.through ?? "";
}
watch(() => props.current, reset, { immediate: true });
const changed = computed(
  () =>
    from.value !== (props.current?.through ? props.current.value : "") ||
    through.value !== (props.current?.through ?? ""),
);
watch([from, through], () => emit("edit"), { flush: "sync" });
watch(changed, (v) => emit("dirty", v), { flush: "sync" });
// 整月取日历上的实际首尾，手动改动端点后同步取消月份标记。
function lastDay(value: string) {
  const [y, m] = value.split("-").map(Number);
  return new Date(Date.UTC(y, m, 0)).toISOString().slice(0, 10);
}
const wholeMonth = computed(() => {
  const value = from.value.slice(0, 7);
  return from.value.endsWith("-01") &&
    from.value.length === 10 &&
    through.value === lastDay(value)
    ? value
    : "";
});
function fillMonth(event: Event) {
  const value = (event.target as HTMLInputElement).value;
  if (!value) {
    from.value = "";
    through.value = "";
    return;
  }
  if (!/^[1-9]\d{3}-\d{2}$/.test(value)) return;
  from.value = value + "-01";
  through.value = lastDay(value);
}
function recent(n: number) {
  if (!props.calendar.latest) return;
  from.value = recentPeriod(props.calendar.latest, n);
  through.value = props.calendar.latest;
}
const error = computed(() => {
  if (!from.value || !through.value) return "请选择起点和终点，包含两端";
  if (
    ![from.value, through.value].every(
      (v) => v.length === (month.value ? 7 : 10) && v >= "1000",
    )
  )
    return "年份范围为 1000 至 9999";
  if (from.value > through.value) return "开始时间不能晚于结束时间";
  return "";
});
</script>
<template>
  <div class="period">
    <div class="bounds">
      <CalendarDays :size="16" /><span v-if="calendar.latest"
        >可见{{ month ? "月份" : "日期" }} · {{ calendar.earliest }} 至
        {{ calendar.latest }}</span
      ><span v-else>当前条件下暂无可见日期</span>
    </div>
    <div class="quick" v-if="calendar.latest">
      <button
        v-for="n in month ? [3, 12] : [7, 30]"
        :key="n"
        :disabled="disabled"
        @click="recent(n)"
      >
        最近 {{ n }} {{ month ? "个月" : "天" }}
      </button>
      <small>截至最新可见{{ month ? "月份" : "日期" }}</small>
    </div>
    <label class="whole" v-if="!month"
      >选择整月<input
        type="month"
        aria-label="选择整月"
        min="1000-01"
        max="9999-12"
        :disabled="disabled"
        :value="wholeMonth"
        @change="fillMonth"
    /></label>
    <div class="dates">
      <label
        >开始{{ month ? "月份" : "日期"
        }}<input
          v-model="from"
          :type="type"
          :min="month ? '1000-01' : '1000-01-01'"
          :max="month ? '9999-12' : '9999-12-31'"
          :disabled="disabled"
      /></label>
      <label
        >结束{{ month ? "月份" : "日期"
        }}<input
          v-model="through"
          :type="type"
          :min="month ? '1000-01' : '1000-01-01'"
          :max="month ? '9999-12' : '9999-12-31'"
          :disabled="disabled"
      /></label>
    </div>
    <small v-if="!checked" aria-live="polite">{{
      error ||
      (changed
        ? "核对后替换此维度的原条件，包含两端"
        : "已核对，查询将保留具体起止时间")
    }}</small>
    <div class="actions" v-if="!checked">
      <button v-if="changed" :disabled="disabled" @click="reset">
        放弃修改
      </button>
      <button
        :disabled="disabled || !!error || !changed"
        @click="emit('check', from, through)"
      >
        核对区间
      </button>
    </div>
  </div>
</template>
<style scoped>
.period {
  display: grid;
  gap: 16px;
  padding-block: 4px;
}
.bounds,
.quick,
.actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.bounds {
  color: var(--ink);
  font-size: 13px;
}
.bounds svg {
  color: var(--green);
}
.quick button,
.actions button {
  padding: 6px 10px;
  font-size: 13px;
  min-height: 32px;
}
.whole {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.whole input {
  flex: 1;
  min-width: 150px;
  max-width: 215px;
}
.dates {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 150px), 1fr));
  gap: 12px;
}
label {
  display: grid;
  gap: 6px;
  font-size: 13px;
}
input {
  margin: 0;
  min-width: 0;
  width: 100%;
  font-variant-numeric: tabular-nums;
}
.actions {
  justify-content: flex-end;
}
.actions button:last-child {
  border-color: var(--green);
  color: var(--green);
}
</style>
