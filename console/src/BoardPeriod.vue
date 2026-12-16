<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount } from "vue";
import { CalendarRange, X } from "lucide-vue-next";
import DateRange from "./DateRange.vue";
import type { Calendar, Filter } from "./dialogue";
import type { Result } from "./canvas";

const props = defineProps<{
  field: string;
  current?: Filter;
  calendar: Calendar;
  reset: string[];
  preview: (period: Filter) => Promise<Result[]>;
}>();
const emit = defineEmits<{ close: []; apply: [period: Filter] }>();
const dialog = ref<HTMLDialogElement>();
const checking = ref(false);
const failure = ref("");
const checked = ref<{ period: Filter; widgets: Result[] }>();
let revision = 0;
function clear() {
  revision++;
  checked.value = undefined;
  failure.value = "";
  checking.value = false;
}
async function check(value: string, through: string) {
  clear();
  const request = revision;
  checking.value = true;
  const period = { field: props.field, value, through };
  try {
    const widgets = await props.preview(period);
    if (request === revision) checked.value = { period, widgets };
  } catch (e) {
    if (request === revision)
      failure.value = e instanceof Error ? e.message : "核对失败，请重试";
  } finally {
    if (request === revision) checking.value = false;
  }
}
onMounted(() => dialog.value?.showModal());
onBeforeUnmount(() => {
  clear();
  dialog.value?.close();
});
</script>
<template>
  <dialog
    ref="dialog"
    class="board-period"
    aria-labelledby="period-title"
    @cancel.prevent="emit('close')"
  >
    <header>
      <h2 id="period-title"><CalendarRange :size="19" />{{ field }}区间</h2>
      <button class="link" aria-label="关闭日期筛选" @click="emit('close')">
        <X :size="18" />
      </button>
    </header>
    <div class="body">
      <p>日期范围由所有组件的共同可选值确定。区间筛选保留原分组。</p>
      <DateRange
        :current="current"
        :calendar="calendar"
        :disabled="checking"
        :checked="!!checked"
        @edit="clear"
        @check="check"
      />
      <p v-if="reset.length" class="reset">
        应用后清除下级条件 · {{ reset.join("、") }}
      </p>
      <div aria-live="polite">
        <p v-if="checking">正在核对各组件…</p>
        <p role="alert" v-else-if="failure">{{ failure }}</p>
        <div v-else-if="checked" class="preview">
          <div class="row head">
            <span>组件预览</span><span>命中行数</span><span>查询结果</span>
          </div>
          <div class="row" v-for="(widget, i) in checked.widgets" :key="i">
            <span
              >{{ widget.title
              }}<small>{{ widget.answer.measure }}</small></span
            >
            <span>{{ widget.answer.rows }}</span>
            <strong
              >{{ widget.answer.total ?? "—"
              }}{{ widget.answer.calculation?.plan.rule.unit }}</strong
            >
          </div>
        </div>
      </div>
    </div>
    <footer>
      <button @click="emit('close')">取消</button>
      <button
        class="primary"
        :disabled="!checked"
        @click="checked && emit('apply', checked.period)"
      >
        应用到看板
      </button>
    </footer>
  </dialog>
</template>
<style scoped>
.board-period {
  padding: 0;
  width: min(560px, calc(100vw - 24px));
  max-width: none;
  max-height: calc(100dvh - 32px);
  background: var(--panel);
  color: var(--ink);
  border: 1px solid var(--edge);
  border-radius: 14px;
  box-shadow: 0 18px 65px #15284929;
  overflow: auto;
  font-variant-numeric: tabular-nums;
}
.board-period::backdrop {
  background: #11274b66;
}
header,
footer,
h2 {
  display: flex;
  align-items: center;
  gap: 10px;
}
header,
footer {
  padding: 14px 20px;
}
header {
  justify-content: space-between;
  border-bottom: 1px solid var(--edge);
}
footer {
  justify-content: flex-end;
  position: sticky;
  bottom: 0;
  background: var(--panel);
  border-top: 1px solid var(--edge);
}
h2 {
  margin: 0;
  font-size: 18px;
  overflow-wrap: anywhere;
}
h2 svg {
  color: var(--green);
  flex-shrink: 0;
}
.body {
  padding: 16px 20px;
  display: grid;
  gap: 12px;
  grid-template-columns: minmax(0, 1fr);
}
p {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--muted);
}
.reset,
[role="alert"] {
  background: var(--bg);
  color: var(--ink);
  padding: 10px;
  border-radius: 8px;
  overflow-wrap: anywhere;
}
[role="alert"] {
  color: #b42318;
}
.preview {
  border: 1px solid var(--edge);
  border-radius: 8px;
  overflow: hidden;
}
.row {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(60px, 0.8fr) minmax(0, 1fr);
  align-items: center;
  gap: 8px;
  padding: 9px 12px;
  font-size: 14px;
  text-align: right;
  overflow-wrap: anywhere;
  column-gap: 16px;
}
.row + .row {
  border-top: 1px solid var(--edge);
}
.row > :first-child {
  text-align: left;
}
.row small {
  display: block;
  margin-top: 3px;
}
.head {
  background: var(--bg);
  font-size: 13px;
  color: var(--muted);
}
.row strong {
  display: block;
  text-align: right;
  color: var(--green);
}
@media (max-width: 480px) {
  .body,
  header,
  footer {
    padding: 12px 14px;
  }
}
</style>
