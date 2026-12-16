<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  ArrowRight,
  ChevronLeft,
  ChevronRight,
  MessagesSquare,
  ArrowDownRight,
} from "lucide-vue-next";
import { steps } from "./drill";
import { ranked, type Result } from "./canvas";
import { ordered, insight, filterText, fixedConditions } from "./dialogue";
import { busy } from "./api";
import { rangeOf, rangeText } from "./metricFilter";
import { operations } from "./datasets";
import CrossResult from "./CrossResult.vue";
import { momentText } from "./indicators";
import DialogueChart from "./DialogueChart.vue";
const props = defineProps<{
  widget: Result;
  linked: boolean;
  targets?: string[];
  preview?: boolean;
  locked?: boolean;
}>();
const emit = defineEmits<{
  select: [field: string, value: string];
  resume: [];
  back: [path: string[], field: string];
}>();
const a = computed(() => props.widget.answer);
const levels = computed(() => [props.widget.origin, ...steps(props.widget)]);
const depth = computed(() => levels.value.indexOf(a.value.group));
const nextLevel = computed(() => levels.value[depth.value + 1]);
function valueOfLevel(field: string) {
  return props.widget.intent.filters.find((f) => f.field === field)?.value;
}
const fixed = computed(() => fixedConditions(props.widget.intent.query));
const scope = computed(
  () => a.value.calculation && rangeOf(a.value.calculation.plan.rule),
);
const unit = computed(() => a.value.calculation?.plan.rule.unit || "");
const label = computed(() =>
  a.value.op === "metric"
    ? "指标 v" + a.value.calculation?.plan.version
    : a.value.op === "count"
      ? "计数"
      : operations[a.value.op],
);
const split = computed(() =>
  ordered(props.widget.detail?.groups || [], "desc"),
);
const max = computed(() =>
  split.value.reduce((v, r) => Math.max(v, Math.abs(Number(r.value))), 0),
);
const note = computed(() => insight(split.value, unit.value));
const page = ref(0);
const expanded = ref(false);
const limit = computed(() => props.widget.display?.limit);
const visible = computed(() =>
  ranked(a.value.groups, props.widget.display, expanded.value),
);
watch(a, () => {
  page.value = 0;
  expanded.value = false;
});
function toggleRange() {
  page.value = 0;
  expanded.value = !expanded.value;
}
const size = computed(() => (props.widget.chart === "table" ? 10 : 6));
const rows = computed(() =>
  visible.value.slice(page.value * size.value, (page.value + 1) * size.value),
);
const canLink = computed(() => !props.preview && props.linked && !busy.value);
function select(v: string) {
  if (canLink.value && props.targets?.includes(v))
    emit("select", a.value.group, v);
}
</script>
<template>
  <article
    class="board-widget"
    :class="{ score: widget.chart === 'card' }"
    :style="{ '--span': widget.width }"
  >
    <div class="w-top">
      <h3>{{ widget.title }}</h3>
      <small v-if="locked">历史指标</small>
      <button
        v-if="!preview && !locked"
        class="link"
        :disabled="busy"
        @click="emit('resume')"
      >
        <MessagesSquare :size="15" />继续问数
      </button>
    </div>
    <div class="w-caption">
      {{ a.measure }} · {{ label }} · {{ a.rows }} 行<span
        v-if="a.group && widget.chart !== 'card'"
      >
        · 按{{ a.group }}</span
      >
    </div>
    <div
      class="w-caption"
      v-for="(p, i) in a.calculation?.report.total.moments"
      :key="i"
    >
      {{ p.name }} · {{ p.field }} {{ momentText(p) }}
    </div>
    <div
      v-if="widget.drill"
      class="drill-trail"
      role="group"
      aria-label="下钻路径"
    >
      <template v-for="(field, i) in levels" :key="field">
        <ChevronRight v-if="i" :size="13" aria-hidden="true" />
        <button
          v-if="i < depth && !preview"
          :disabled="busy"
          :aria-label="'返回到' + field"
          :title="'返回到' + field + '，移除此级及后续层级的联动条件'"
          @click="emit('back', levels, field)"
        >
          {{ field }} · {{ valueOfLevel(field) }}
        </button>
        <span v-else :aria-current="i === depth ? 'step' : undefined">{{
          field
        }}</span>
      </template>
    </div>
    <div class="w-value">
      <b>{{ a.total ?? "—" }}</b
      >{{ unit
      }}<small
        v-if="limit && a.groups.length && !a.calculation?.report.total.moments"
        >按全部 {{ a.groups.length }} 组汇总</small
      >
    </div>
    <p class="w-empty" v-if="!a.rows">没有符合条件的记录</p>
    <p v-else-if="a.total === null">
      {{ a.calculation?.report.total.note || "没有有效数值" }}
    </p>
    <div v-if="widget.detail && split.length" class="breakdown">
      <div class="w-top">
        <h3>按{{ widget.detail.group }}拆解</h3>
        <small>{{ split.length }} 组</small>
      </div>
      <div class="distribution">
        <div v-for="r in split" :key="JSON.stringify(r.label)" class="segment">
          <div class="w-top">
            <span>{{ r.label ?? "空值" }}</span
            ><b>{{ r.value ?? "—" }} {{ unit }}</b>
          </div>
          <div class="track">
            <div
              :style="{
                width:
                  (max ? (Math.abs(Number(r.value)) / max) * 100 : 0) + '%',
              }"
              :class="{ negative: Number(r.value) < 0 }"
            ></div>
          </div>
        </div>
      </div>
      <p>{{ note }}</p>
    </div>
    <div v-if="widget.chart === 'card' && a.calculation" class="basis">
      <small
        >{{ a.calculation.plan.rule.domain }} ·
        {{ a.calculation.plan.rule.owner }}</small
      >
      <div>{{ a.calculation.plan.rule.description }}</div>
    </div>
    <template v-if="a.group && rows.length && widget.chart !== 'card'">
      <div class="w-top w-order" v-if="widget.display">
        <small aria-live="polite"
          >{{ widget.display.order === "desc" ? "数值降序" : "数值升序" }} ·
          {{ limit && !expanded ? "前 " + limit + " 组" : "全部分组" }} · 展示
          {{ visible.length }} / {{ a.groups.length }} 组</small
        >
        <button
          class="link"
          v-if="limit && limit < a.groups.length"
          @click="toggleRange"
          :aria-expanded="expanded"
        >
          {{ expanded ? "恢复前 " + limit + " 组" : "展开全部分组" }}
        </button>
      </div>
      <CrossResult
        v-if="a.cross"
        :cross="a.cross"
        :answer="a"
        :rows="rows"
        :unit="unit"
        :view="widget.chart"
        :can-focus="canLink"
        :targets="targets"
        @focus="select"
      />
      <DialogueChart
        v-else-if="widget.chart !== 'table'"
        :kind="widget.chart"
        :groups="rows"
        :metric="a.measure"
        :unit="unit"
        :can-focus="canLink"
        :targets="targets"
        @focus="select"
      />
      <div
        v-if="!a.cross"
        class="w-rows"
        :class="{ short: widget.chart !== 'table' }"
      >
        <div class="w-row">
          <small>{{ a.group }}</small
          ><small>{{ a.measure }}{{ unit ? "（" + unit + "）" : "" }}</small
          ><small>行数</small>
        </div>
        <div class="w-row" v-for="r in rows" :key="JSON.stringify(r.label)">
          <button
            v-if="linked && !preview && r.label && targets?.includes(r.label)"
            class="link"
            :disabled="busy"
            :aria-label="'联动' + r.label"
            @click="select(r.label)"
          >
            {{ r.label }}<ArrowRight :size="13" />
          </button>
          <span
            v-else
            :title="
              linked && !preview && r.label
                ? '其他组件或当前筛选限制了联动'
                : undefined
            "
            >{{ r.label ?? "空值" }}</span
          ><b>{{ r.value ?? "—" }}</b
          ><span>{{ r.rows }}</span>
        </div>
      </div>
      <div class="w-top w-pager" v-if="visible.length > size">
        <button aria-label="上一页分组" :disabled="!page" @click="page--">
          <ChevronLeft :size="15" /></button
        ><small>{{ page + 1 }} / {{ Math.ceil(visible.length / size) }}</small
        ><button
          aria-label="下一页分组"
          :disabled="(page + 1) * size >= visible.length"
          @click="page++"
        >
          <ChevronRight :size="15" />
        </button>
      </div>
      <small v-if="nextLevel && (preview || targets?.length)" class="w-hint"
        ><ArrowDownRight :size="14" />选择{{ a.group }}后下钻至{{
          nextLevel
        }}</small
      >
      <small v-else-if="nextLevel && linked" class="w-hint"
        >当前没有可联动值，请调整筛选。</small
      ><small v-else-if="linked && !preview && targets?.length" class="w-hint"
        >点击分组可联动其他组件</small
      >
    </template>
    <div
      class="w-bottom"
      v-if="fixed.length || widget.intent.filters.length || scope"
    >
      <small v-for="c in fixed" :key="c.field">{{ filterText(c) }}</small>
      <small v-if="scope">{{ rangeText(scope) }}</small>
      <small v-for="f in widget.intent.filters" :key="f.field">{{
        filterText(f)
      }}</small>
    </div>
  </article>
</template>
<style scoped>
.drill-trail {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
  margin: 10px 0;
  font-size: 13px;
  color: var(--muted);
}
.drill-trail button,
.drill-trail span {
  font-size: inherit;
  min-height: 0;
  white-space: normal;
  overflow-wrap: anywhere;
  padding: 3px 5px;
  border-radius: 5px;
  max-width: 100%;
}
.drill-trail button {
  border: 0;
  color: var(--accent, #3154de);
  background: transparent;
  text-decoration: underline;
  text-underline-offset: 3px;
}
.drill-trail button:hover,
.drill-trail [aria-current] {
  background: var(--tint);
  color: var(--ink);
}
.drill-trail [aria-current] {
  font-weight: 600;
}

.board-widget {
  grid-column: span var(--span);
  min-width: 0;
  overflow-wrap: anywhere;
  background: var(--panel, #fff);
  border: 1px solid var(--edge);
  border-radius: 12px;
  padding: 18px;
  display: flex;
  flex-direction: column;
  box-shadow: 0 2px 5px #142f5e03;
}
.w-top,
.w-bottom,
.w-hint,
.w-value {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}
.w-top {
  justify-content: space-between;
}
.w-top h3 {
  font-size: 16px;
  flex: 1;
  min-width: 80px;
}
.w-top button.link,
.w-row button.link {
  padding: 0;
  min-height: 24px;
  font-size: 13px;
  white-space: normal;
}
.w-caption {
  color: var(--muted);
  font-size: 13px;
  margin: 8px 0;
}
.w-value {
  align-items: baseline;
  line-height: 1.25;
  margin: 0 0 12px;
  color: var(--green);
}
.w-value b {
  font-size: 30px;
  font-weight: 650;
  letter-spacing: -0.6px;
}
.score .w-value {
  margin: 0 0 20px;
  font-size: 18px;
  padding: 14px 0 18px;
  border-bottom: 1px solid var(--edge);
}
.breakdown h3 {
  font-size: 14px;
}
.distribution {
  max-height: 215px;
  overflow: auto;
  padding: 0 3px;
}
.segment {
  margin: 15px 0;
  font-size: 14px;
}
.track {
  height: 7px;
  overflow: hidden;
  border-radius: 4px;
  background: var(--bg);
  margin-top: 7px;
}
.track div {
  background: var(--green);
  height: 100%;
  border-radius: 4px;
}
.track div.negative {
  background: #c46742;
}
.breakdown p,
.basis {
  font-size: 14px;
  line-height: 1.6;
  padding: 12px;
  margin: 4px 0 12px;
  border-radius: 8px;
  background: var(--tint);
  color: var(--ink);
}
.basis {
  background: var(--bg);
  margin-top: auto;
}
.basis div {
  margin-top: 5px;
}
.score .w-value b {
  font-size: clamp(34px, 3vw, 52px);
}
.w-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(70px, 1fr) 48px;
  align-items: center;
  gap: 8px;
  padding: 7px 8px;
  border-bottom: 1px solid var(--edge);
  text-align: right;
  font-size: 14px;
}
.w-row > :first-child {
  text-align: left;
  justify-self: start;
}
.w-row:first-child {
  background: var(--bg);
  position: sticky;
  top: 0;
}
.short {
  max-height: 155px;
  overflow: auto;
}
.w-order {
  padding: 8px 10px;
  background: var(--tint);
  border-radius: 6px;
  margin-bottom: 10px;
}
.w-order small {
  color: var(--green);
  font-weight: 550;
}
.w-value small {
  font-size: 12px;
  color: var(--muted);
}
.w-pager {
  margin-top: 10px;
  justify-content: flex-end;
}
.w-hint {
  margin-top: 12px;
}
.w-bottom {
  margin-top: auto;
  padding-top: 14px;
}
.w-bottom small {
  padding: 4px 7px;
  border-radius: 5px;
  background: var(--tint);
  color: var(--green);
}
.w-empty {
  margin: auto;
  text-align: center;
  color: var(--muted);
  padding: 28px 0;
}
@media (max-width: 1150px) {
  .board-widget {
    grid-column: span 6;
  }
}
@media (max-width: 820px) {
  .board-widget {
    grid-column: 1/-1;
    padding: 14px;
  }
}
</style>
