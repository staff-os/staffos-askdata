<script setup lang="ts">
import { computed, ref, watch } from "vue";
import DialogueChart from "./DialogueChart.vue";
import type { Group, View } from "./dialogue";
import type { Answer, Cross } from "./vocabulary";
import { busy } from "./api";
import { project, explainCell, palette } from "./cross";

const props = defineProps<{
  answer: Answer;
  cross: Cross;
  rows: Group[];
  view: View;
  unit: string;
  canFocus: boolean;
  targets?: string[];
}>();
defineEmits<{ focus: [key: string] }>();
const first = ref(0);
const detail = ref("");
const width = palette.length;
const series = computed(() =>
  project(
    props.cross.columns.slice(first.value, first.value + width),
    props.rows,
  ),
);
watch(
  () => props.cross,
  () => (first.value = 0),
);
watch(series, () => (detail.value = ""));
function selectable(key: string | null) {
  return (
    !!key && props.canFocus && (!props.targets || props.targets.includes(key))
  );
}
</script>
<template>
  <div class="matrix">
    <div class="matrix-head">
      <strong>{{ answer.group }} × {{ cross.field }}</strong>
      <small
        >{{ answer.measure }}{{ unit ? "（" + unit + "）" : "" }} ·
        {{ answer.groups.length }} 行 × {{ cross.columns.length }} 列</small
      >
      <div v-if="cross.columns.length > width" class="turn">
        <button :disabled="first === 0" @click="first -= width">
          上一组列
        </button>
        <span
          >{{ first + 1 }}–{{ first + series.length }} /
          {{ cross.columns.length }}</span
        >
        <button
          :disabled="first + width >= cross.columns.length"
          @click="first += width"
        >
          下一组列
        </button>
      </div>
    </div>
    <template v-if="view !== 'table'">
      <div class="matrix-legend">
        <span v-for="(item, index) in series" :key="index"
          ><i :style="{ background: item.color }"></i>{{ item.name }}</span
        >
      </div>
      <DialogueChart
        :kind="view"
        :groups="rows"
        :metric="answer.measure"
        :unit="unit"
        :can-focus="canFocus"
        :targets="targets"
        :split="series"
        @focus="$emit('focus', $event)"
      />
    </template>
    <div
      class="matrix-scroll"
      tabindex="0"
      role="region"
      aria-label="交叉表数据"
    >
      <table>
        <thead>
          <tr>
            <th scope="col">{{ answer.group }} / {{ cross.field }}</th>
            <th scope="col" v-for="(s, i) in series" :key="i">{{ s.name }}</th>
            <th scope="col">行合计</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(row, k) in rows" :key="JSON.stringify(row.label)">
            <th scope="row">
              <button
                v-if="selectable(row.label)"
                class="link"
                :disabled="busy"
                :aria-label="'只看' + row.label"
                @click="$emit('focus', row.label!)"
              >
                {{ row.label }}
              </button>
              <template v-else>{{ row.label ?? "（空值）" }}</template>
            </th>
            <td v-for="(s, i) in series" :key="i">
              <button
                class="cell"
                :aria-label="
                  explainCell(row.label, s.column.label, s.cells[k], unit)
                "
                @click="
                  detail = explainCell(
                    row.label,
                    s.column.label,
                    s.cells[k],
                    unit,
                  )
                "
                @focus="
                  detail = explainCell(
                    row.label,
                    s.column.label,
                    s.cells[k],
                    unit,
                  )
                "
              >
                {{ s.cells[k] ? (s.cells[k]?.value ?? "—") : "无记录" }}
              </button>
            </td>
            <td>{{ row.value ?? "—" }}</td>
          </tr>
        </tbody>
        <tfoot>
          <tr>
            <th scope="row">列合计</th>
            <td v-for="(s, i) in series" :key="i">
              {{ s.column.value ?? "—" }}
            </td>
            <td aria-label="总计">{{ answer.total ?? "—" }}</td>
          </tr>
        </tfoot>
      </table>
    </div>
    <small class="cell-detail" aria-live="polite">{{
      detail || "选择单元格查看取值和行数。「—」表示无有效值。"
    }}</small>
    <small>行列合计与总计按完整范围独立计算，翻页和排名不改变合计。</small>
  </div>
</template>
<style scoped>
.matrix {
  min-width: 0;
  max-width: 100%;
  font-variant-numeric: tabular-nums;
  margin: 12px 0;
}
.matrix-head,
.matrix-legend,
.turn {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
  font-size: 13px;
  margin: 10px 0;
}
.matrix-head strong {
  color: var(--ink);
  font-size: 14px;
}
.turn {
  margin: 0 0 0 auto;
}
.turn button {
  font-size: 12px;
  padding: 5px 8px;
}
.matrix-legend {
  justify-content: center;
  gap: 8px 20px;
}
.matrix-legend i {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 3px;
  margin-right: 6px;
}
.matrix-scroll {
  overflow: auto;
  max-height: 460px;
  border: 1px solid var(--edge);
  border-radius: 8px;
}
.matrix table {
  border-collapse: separate;
  border-spacing: 0;
  width: 100%;
  font-size: 13px;
  line-height: 1.5;
}
.matrix th,
.matrix td {
  padding: 11px 13px;
  min-width: 102px;
  max-width: 216px;
  text-align: right;
  border-bottom: 1px solid var(--edge);
  background: white;
  overflow-wrap: anywhere;
}
.matrix th:first-child {
  position: sticky;
  left: 0;
  text-align: left;
  z-index: 1;
  min-width: 125px;
  max-width: 180px;
  border-right: 1px solid var(--edge);
}
.matrix thead th {
  position: sticky;
  top: 0;
  z-index: 2;
  background: #f2f6fd;
}
.matrix thead th:first-child {
  z-index: 3;
}
.matrix tfoot td,
.matrix tfoot th,
.matrix td:last-child {
  font-weight: 600;
  background: #eff4ff;
  color: #234699;
}
.matrix tfoot td,
.matrix tfoot th {
  border: 0;
}
.matrix tbody tr:hover td,
.matrix tbody tr:hover th {
  background: #f5f9ff;
}
.matrix td:not(:last-child) {
  padding: 3px;
}
.matrix .cell {
  display: block;
  background: transparent;
  text-align: right;
  font: inherit;
  color: inherit;
  border: 0;
  width: 100%;
  padding: 9px 10px;
  white-space: normal;
  overflow-wrap: anywhere;
}
.matrix .cell:hover,
.matrix .cell:focus {
  background: #e1eaff;
  color: #2044a0;
}
.matrix .link {
  padding: 0;
  text-align: left;
  white-space: normal;
  overflow-wrap: anywhere;
}
.matrix small {
  display: block;
  font-weight: 400;
  line-height: 1.65;
}
.cell-detail {
  margin-top: 9px;
  color: var(--ink);
}
@media (max-width: 550px) {
  .matrix th:first-child {
    min-width: 74px;
    max-width: 92px;
  }
  .matrix th,
  .matrix td {
    min-width: 64px;
    padding: 9px 6px;
  }
  .matrix .cell {
    padding: 9px 3px;
  }
  .turn {
    margin-left: 0;
  }
}
</style>
