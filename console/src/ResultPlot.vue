<script setup lang="ts">
import {
  computed,
  ref,
  watch,
  nextTick,
  onMounted,
  onBeforeUnmount,
} from "vue";
import { ArrowDownRight, MousePointerClick } from "lucide-vue-next";
import { money, growth } from "./format";
import type { Link } from "./boards";
import type { Result } from "./result";
import { init, type ECharts, use } from "echarts/core";
import { BarChart, LineChart } from "echarts/charts";
import {
  TooltipComponent,
  LegendComponent,
  GridComponent,
} from "echarts/components";
import { SVGRenderer } from "echarts/renderers";
use([
  BarChart,
  LineChart,
  TooltipComponent,
  LegendComponent,
  GridComponent,
  SVGRenderer,
]);
const props = defineProps<{
  result: Result;
  chart: string;
  layout: string;
  interactive: boolean;
  explore?: boolean;
  axes?: string[];
}>();
const drillHint = computed(() => {
  if (!props.explore || !props.result.drillGroup || props.chart === "card")
    return "";
  return { channel: "按渠道拆分", region: "按区域拆分", total: "查看该组汇总" }[
    props.result.drillGroup
  ];
});
function canDrill(label: string) {
  if (props.explore)
    return (
      Boolean(drillHint.value) &&
      props.result.rows.some((r) => r.label === label)
    );
  const item = props.result.links?.[label];
  return (
    props.interactive &&
    !!item &&
    Object.keys(item).every((k) => props.axes?.includes(k))
  );
}
const emit = defineEmits<{ drill: [label: string]; link: [item: Link] }>();
function select(label: string) {
  if (!canDrill(label)) return;
  if (props.explore) emit("drill", label);
  else {
    const item = props.result.links?.[label];
    if (item) emit("link", item);
  }
}
const linked = computed(
  () =>
    props.interactive &&
    props.chart !== "card" &&
    props.result.rows.some((r) => canDrill(r.label)),
);
const el = ref<HTMLElement>();
let plot: ECharts | undefined;
const resize = () => plot?.resize();
const observer = new ResizeObserver(resize);
onMounted(() => {
  window.addEventListener("resize", resize);
  draw();
});
onBeforeUnmount(() => {
  observer.disconnect();
  plot?.dispose();
  window.removeEventListener("resize", resize);
});
watch(() => [props.result, props.chart, props.layout, props.interactive], draw);
async function draw() {
  observer.disconnect();
  plot?.dispose();
  plot = undefined;
  await nextTick();
  const v = props.result;
  if (!el.value || !v || !["line", "bar"].includes(props.chart)) return;
  observer.observe(el.value);
  plot = init(el.value, undefined, { renderer: "svg" });
  if (props.interactive || drillHint.value)
    plot.on("click", "series", ({ name }) => {
      select(name);
    });
  plot.setOption({
    tooltip: { trigger: "axis", renderMode: "richText" },
    legend: { right: 0, textStyle: { color: "#718298" } },
    grid: { left: 62, right: 18, bottom: 32, top: 46 },
    xAxis: { type: "category", data: v.rows.map((r) => r.label) },
    yAxis: {
      type: "value",
      name: v.unit === "分" ? "万元" : "%",
      splitLine: { lineStyle: { color: "#dfe6ed" } },
    },
    series: (["previous", "current"] as const).map((k, i) => ({
      name: i ? "本期" : "前期",
      type: props.chart,
      barMaxWidth: 56,
      cursor: v.rows.some((r) => canDrill(r.label)) ? "pointer" : "default",
      itemStyle: { color: i ? "#3266dc" : "#9eb6d2", borderRadius: 4 },
      data: v.rows.map((r) =>
        r[k] == null ? null : r[k] / (v.unit === "分" ? 1000000 : 1),
      ),
    })),
  });
}
</script>
<template>
  <div v-if="drillHint" class="drill-hint">
    <MousePointerClick :size="16" />
    <span
      >{{ chart === "table" ? "选择表格分组" : "选择图中数据点或表格分组" }}，{{
        drillHint
      }}</span
    >
  </div>
  <div v-else-if="linked" class="drill-hint">
    <MousePointerClick :size="16" />
    <span
      >选择{{ chart === "table" ? "表格分组" : "数据点或表格分组" }}，{{
        result.plan.group === "both" ? "按区域和渠道同时联动" : "联动整张看板"
      }}</span
    >
  </div>
  <div style="overflow: auto" class="widgets" :class="layout">
    <div
      v-if="['bar', 'line'].includes(chart)"
      ref="el"
      class="chart"
      aria-hidden="true"
    ></div>
    <table v-if="chart !== 'card'">
      <thead>
        <tr>
          <th>分组</th>
          <th>前期</th>
          <th>本期</th>
          <th>环比</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="r in result.rows" :key="r.label">
          <td>
            <button
              v-if="canDrill(r.label)"
              class="link drill-link"
              :aria-label="explore ? '下钻 ' + r.label : undefined"
              :title="
                explore ? r.label + ' · ' + drillHint : '联动看板 · ' + r.label
              "
              @click="select(r.label)"
            >
              {{ r.label
              }}<ArrowDownRight :size="14" aria-hidden="true" /></button
            ><span v-else>{{ r.label }}</span>
          </td>
          <td>{{ money(r.previous, result.unit) }}</td>
          <td>{{ money(r.current, result.unit) }}</td>
          <td>{{ growth(r.growth) }}</td>
        </tr>
      </tbody>
    </table>
  </div>
  <p>
    {{ result.version }} · {{ result.batch }} · {{ result.middle }} 至
    {{ result.end }}（不含）
  </p>
</template>
<style scoped>
.drill-hint {
  display: flex;
  gap: 7px;
  align-items: center;
  color: var(--muted);
  margin: 8px 0 12px;
  font-size: 13px;
}
.drill-hint svg {
  color: var(--green);
  flex: none;
}
.drill-link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 34px;
  padding: 4px 8px;
  background: var(--tint);
  white-space: nowrap;
}
.drill-link:hover {
  text-decoration: underline;
}

.widgets {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.tableFirst {
  flex-direction: column-reverse;
}
@container (min-width: 700px) {
  .side:has(.chart) {
    display: grid;
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
    align-items: center;
  }
  .side .chart {
    min-width: 0;
  }
}
</style>
