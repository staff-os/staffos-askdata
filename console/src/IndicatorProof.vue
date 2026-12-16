<script setup lang="ts">
import MomentProof from "./MomentProof.vue";
import DimensionTally from "./DimensionTally.vue";
import { computed, ref, watch } from "vue";
import { explain, label, type Plan, type Report } from "./indicators";
const props = defineProps<{ plan: Plan; report: Report }>();
const limit = ref(10);
watch(
  () => props.report,
  () => {
    limit.value = 10;
  },
);
const entries = computed(() => [
  props.report.total,
  ...props.report.groups.slice(0, limit.value),
]);
</script>
<template>
  <div class="parts">
    <div class="formula-text">
      <b>{{ plan.rule.name }} · v{{ plan.version }}</b> {{ explain(plan) }}
    </div>
    <p>{{ plan.rule.description }}</p>
    <div class="value">
      <b>{{ report.total.value ?? "—" }}</b> {{ plan.rule.unit }}
      <small>{{
        report.total.note || "共 " + report.total.rows + " 行"
      }}</small>
    </div>
    <MomentProof
      v-if="report.total.moments"
      :items="report.total.moments"
      :group="report.group"
    />
    <DimensionTally v-if="report.total.tally" :plan="plan" :report="report" />
    <div class="scroll">
      <table>
        <thead>
          <tr>
            <th>{{ report.group || "范围" }}</th>
            <template v-if="plan.right"
              ><th>{{ label(plan.left) }}</th>
              <th>{{ label(plan.right) }}</th></template
            >
            <th>{{ plan.rule.name }}（{{ plan.rule.unit }}）</th>
            <th>行数</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(line, i) in entries" :key="i">
            <td>{{ i === 0 ? "总计" : (line.label ?? "空值") }}</td>
            <template v-if="plan.right"
              ><td>{{ line.left ?? "—" }}</td>
              <td>{{ line.right ?? "—" }}</td></template
            >
            <td>
              {{ line.value ?? "—"
              }}<small v-if="line.note">{{ line.note }}</small>
            </td>
            <td>{{ line.rows }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <button
      v-if="report.groups.length > limit"
      type="button"
      @click="limit += 20"
    >
      再看 20 组
    </button>
    <small v-if="plan.right"
      >各组和总计分别汇总后计算。行数为手工筛选后的来源行数。分项按计算精度展示。</small
    >
  </div>
</template>
<style scoped>
.parts {
  font-variant-numeric: tabular-nums;
  min-width: 0;
  overflow-wrap: anywhere;
}
.formula-text {
  color: var(--green);
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
}
.value {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  align-items: baseline;
  margin-bottom: 16px;
}
.value b {
  font-size: 28px;
  color: var(--green);
}
.scroll {
  overflow: auto;
  max-height: 370px;
  margin: 12px 0;
}
.parts table {
  width: 100%;
  border-collapse: collapse;
  white-space: nowrap;
}
.parts th,
.parts td {
  text-align: right;
  border-bottom: 1px solid var(--edge);
  padding: 10px 12px;
}
.parts th:first-child,
.parts td:first-child {
  text-align: left;
}
.parts td small {
  display: block;
}
.parts th {
  color: var(--muted);
  background: var(--bg);
  position: sticky;
  top: 0;
}
.parts tr:first-child td {
  background: var(--tint);
  color: var(--green);
  font-weight: 600;
}
</style>
