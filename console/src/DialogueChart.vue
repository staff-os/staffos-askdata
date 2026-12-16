<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, watch } from "vue";
import { init, use, type ECharts } from "echarts/core";
import { GridComponent, TooltipComponent } from "echarts/components";
import { BarChart, LineChart } from "echarts/charts";
import { SVGRenderer } from "echarts/renderers";
import type { Group } from "./dialogue";
use([GridComponent, TooltipComponent, BarChart, LineChart, SVGRenderer]);
const props = defineProps<{
  groups: Group[];
  split?: { name: string; color: string; groups: Group[] }[];
  kind: "bar" | "line";
  metric: string;
  unit: string;
  canFocus: boolean;
  targets?: string[];
}>();
const emit = defineEmits<{ focus: [key: string] }>();
const node = ref<HTMLElement>();
let chart: ECharts | undefined;
const resize = new ResizeObserver(() => chart?.resize());
const theme = new MutationObserver(() => draw());
function canSelect(value: string | null) {
  return (
    props.canFocus &&
    !!value &&
    (!props.targets || props.targets.includes(value))
  );
}
function draw() {
  if (!node.value || !chart) return;
  const style = getComputedStyle(node.value);
  const color = (name: string) => style.getPropertyValue(name).trim();
  const rows = props.groups;
  const lines = props.split ?? [
    { name: props.metric, color: color("--green"), groups: rows },
  ];
  const labels = rows.map((g) => g.label ?? "空值");
  const line = props.kind === "line";
  chart.setOption(
    {
      animation: false,
      grid: { left: 12, right: 22, top: 36, bottom: 12, containLabel: true },
      textStyle: { color: color("--muted"), fontFamily: style.fontFamily },
      tooltip: {
        renderMode: "richText",
        trigger: "item",
        confine: true,
        formatter: (p: { dataIndex: number; seriesIndex: number }) => {
          const series = lines[p.seriesIndex];
          const g = series.groups[p.dataIndex];
          return (
            (g.label ?? "空值") +
            (props.split ? " / " + series.name : "") +
            "\n" +
            props.metric +
            "  " +
            (g.value ?? "—") +
            props.unit +
            "\n命中 " +
            g.rows +
            " 行" +
            (props.targets && g.label && !props.targets.includes(g.label)
              ? "\n当前条件下不可联动"
              : "")
          );
        },
      },
      xAxis: {
        type: "category",
        data: labels,
        axisLine: { lineStyle: { color: color("--edge") } },
        axisTick: { show: false },
        axisLabel: {
          hideOverlap: true,
          color: color("--muted"),
          width: 90,
          overflow: "truncate",
        },
      },
      yAxis: {
        type: "value",
        splitLine: { lineStyle: { color: color("--edge"), type: "dashed" } },
      },
      series: lines.map((series) => ({
        name: series.name,
        type: props.kind,
        barMaxWidth: 60,
        symbolSize: 9,
        symbol: "circle",
        connectNulls: false,
        cursor: props.canFocus ? "pointer" : "default",
        lineStyle: { width: 3, color: series.color },
        areaStyle:
          line && !props.split
            ? { color: color("--green"), opacity: 0.06 }
            : undefined,
        label: {
          show: rows.length * lines.length <= 8,
          position: "top",
          color: color("--ink"),
          formatter: (p: { dataIndex: number }) =>
            series.groups[p.dataIndex].value ?? "—",
        },
        data: series.groups.map((g) => ({
          value: g.value === null ? null : Number(g.value),
          cursor: canSelect(g.label) ? "pointer" : "default",
          itemStyle: {
            color:
              !props.split && g.value?.startsWith("-")
                ? "#c46742"
                : series.color,
            borderRadius: [4, 4, 0, 0],
          },
        })),
      })),
    },
    true,
  );
}
onMounted(() => {
  chart = init(node.value!, undefined, { renderer: "svg" });
  chart.on("click", (p) => {
    const g = props.groups[p.dataIndex];
    if (g?.label && canSelect(g.label)) emit("focus", g.label);
  });
  resize.observe(node.value!);
  theme.observe(document.documentElement, {
    attributes: true,
    attributeFilter: ["data-theme"],
  });
  draw();
});
watch(
  () => [
    props.groups,
    props.split,
    props.kind,
    props.metric,
    props.unit,
    props.canFocus,
    props.targets,
  ],
  draw,
  {
    flush: "post",
  },
);
onBeforeUnmount(() => {
  theme.disconnect();
  resize.disconnect();
  chart?.dispose();
});
</script>
<template>
  <div
    ref="node"
    class="dialogue-chart"
    role="img"
    :aria-label="
      metric +
      (kind === 'line' ? '折线图' : '柱形图') +
      '，共' +
      groups.length +
      '组，可切换表格查看原值'
    "
  ></div>
</template>
<style scoped>
.dialogue-chart {
  height: 260px;
  width: 100%;
  min-width: 0;
}
</style>
