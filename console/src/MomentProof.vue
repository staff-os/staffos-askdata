<script setup lang="ts">
import { ops, type Moment } from "./indicators";
defineProps<{ items: Moment[]; group: string }>();
</script>
<template>
  <section class="moments" aria-label="取数时点">
    <div class="point" v-for="(p, i) in items" :key="i">
      <div class="heading">
        <span>{{ p.name }} · {{ ops[p.op] }}</span
        ><span
          >{{ p.field }} <b>{{ p.time || "无可用时间" }}</b></span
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
          <dt>选中时点</dt>
          <dd>{{ p.selected }} 行</dd>
        </div>
        <div>
          <dt>数值非空</dt>
          <dd>{{ p.valid }} 行</dd>
        </div>
      </dl>
      <p v-if="group === p.field">各组逐期展示，合计仅取所选时点。</p>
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
@container (max-width:360px) {
  dl {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
