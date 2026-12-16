<script setup lang="ts">
import { ops, momentText, type Moment } from "./indicators";
defineProps<{ items: Moment[]; group: string }>();
</script>
<template>
  <section class="moments" aria-label="取数时点">
    <div class="point" v-for="(p, i) in items" :key="i">
      <div class="heading">
        <span>{{ p.name }} · {{ ops[p.op] }}</span
        ><span
          >{{ p.field }} <b>{{ momentText(p) }}</b></span
        >
      </div>
      <dl>
        <div>
          <dt>范围内</dt>
          <dd>{{ p.eligible }} 行</dd>
        </div>
        <div>
          <dt>缺少时间</dt>
          <dd>{{ p.undated }} 行</dd>
        </div>
        <div>
          <dt>{{ p.periods ? "时间有效" : "选中时点" }}</dt>
          <dd>{{ p.selected }} 行</dd>
        </div>
        <div>
          <dt>数值非空</dt>
          <dd>{{ p.valid }} 行</dd>
        </div>
      </dl>
      <template v-if="p.periods">
        <div class="mean">
          <span
            >各期合计之和 <b>{{ p.periods.sum ?? "—" }}</b></span
          ><span
            >有效期数 <b>{{ p.periods.used }}</b></span
          ><span
            >排除全空期 <b>{{ p.periods.observed - p.periods.used }}</b></span
          >
        </div>
        <p>
          零值参与，缺报不补零。{{
            group === p.field
              ? "每组显示当期合计，总计取有效期的平均值。"
              : group
                ? "每组独立计算有效期数，总计按全体逐期重算。"
                : ""
          }}
        </p>
        <details
          v-if="p.periods.samples.length"
          :key="JSON.stringify(p.periods)"
        >
          <summary>核对逐期合计（{{ p.periods.observed }} 期）</summary>
          <p v-if="p.periods.observed > 12">
            仅列最早和最晚各 6 期。按「{{ p.field }}」分组可查看全部。
          </p>
          <div
            class="period-list"
            role="region"
            tabindex="0"
            :aria-label="p.name + '逐期合计'"
          >
            <table>
              <thead>
                <tr>
                  <th>{{ p.field }}</th>
                  <th>非空行</th>
                  <th>当期合计</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="s in p.periods.samples" :key="s.time">
                  <td>{{ s.time }}</td>
                  <td>{{ s.valid }}</td>
                  <td>{{ s.sum ?? "全空 · 排除" }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </details>
      </template>
      <p v-else-if="group === p.field">各组逐期展示，合计仅取所选时点。</p>
      <p v-else-if="group">
        各{{ group }}共用此时点，当期无记录显示「—」，不沿用历史值。
      </p>
    </div>
  </section>
</template>
<style scoped>
.moments {
  container-type: inline-size;
  font-variant-numeric: tabular-nums;
}
.point {
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 12px;
  margin: 10px 0;
  overflow-wrap: anywhere;
  background: #f7f9ff;
}
.heading {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 6px;
  font-weight: 600;
  font-size: 13px;
}
.heading b {
  color: #304cb5;
  font-size: 15px;
  white-space: nowrap;
}
dl {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  margin: 12px 0 0;
}
dt,
.point p {
  font-size: 12px;
  color: #526380;
  line-height: 1.6;
}
dd {
  margin: 2px 0 0;
  font-weight: 600;
  font-size: 14px;
}
.point p {
  margin: 10px 0 0;
}
.mean {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 18px;
  padding-top: 10px;
  margin-top: 10px;
  border-top: 1px solid #dbe3f5;
  font-size: 12px;
  color: #475979;
}
.mean b {
  font-weight: 650;
  color: #1e3b80;
  font-size: 14px;
  display: inline;
}
summary {
  color: #2849b6;
  cursor: pointer;
  padding: 10px 0 2px;
  font-size: 13px;
  font-weight: 600;
}
.period-list {
  max-height: 235px;
  overflow: auto;
  margin-top: 8px;
  background: white;
  border: 1px solid var(--line);
  border-radius: 6px;
}
.period-list table {
  width: 100%;
  min-width: 0;
  font-size: 12px;
  border-spacing: 0;
}
.period-list :is(th, td) {
  padding: 7px;
  text-align: right;
  white-space: normal;
}
.period-list th {
  position: sticky;
  top: 0;
  background: #ecf1fb;
}
.period-list :is(th, td):first-child {
  text-align: left;
  white-space: nowrap;
}
@container (max-width:360px) {
  dl {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
