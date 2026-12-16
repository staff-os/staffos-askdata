<script setup lang="ts">
import { computed } from "vue";
import { ScanLine } from "lucide-vue-next";
import { countBreakdown, type Plan, type Report } from "./indicators";
const props = defineProps<{ plan: Plan; report: Report }>();
const source = computed(() =>
  props.plan.rule.op === "filter" ? props.plan.left?.rule : props.plan.rule,
);
const result = computed(() => countBreakdown(props.report));
</script>
<template>
  <section class="tally" aria-label="维度计数核对" v-if="result && source">
    <header><ScanLine :size="15" />计数核对 · {{ source.left }}</header>
    <dl>
      <div>
        <dt>来源行</dt>
        <dd>{{ report.total.rows }}</dd>
      </div>
      <div>
        <dt>空值</dt>
        <dd>{{ result.missing }}</dd>
      </div>
      <div :class="{ selected: source.op === 'nonempty' }">
        <dt>非空</dt>
        <dd>{{ result.present }}</dd>
      </div>
      <div>
        <dt>重复次数</dt>
        <dd>{{ result.repeated }}</dd>
      </div>
      <div :class="{ selected: source.op === 'distinct' }">
        <dt>去重后</dt>
        <dd>{{ result.distinct }}</dd>
      </div>
    </dl>
    <p v-if="source.op === 'distinct' && report.group">
      各组去重数相加为 <strong>{{ result.groupSum }}</strong
      >，合计按全部记录重新去重，结果为 <strong>{{ result.distinct }}</strong
      >。<template v-if="result.groupSum > result.distinct"
        >同一{{ source.left }}跨组出现时，合计只计一次。</template
      >
    </p>
    <p v-else-if="source.op === 'distinct'">
      非空记录扣除重复次数，每个不同的{{ source.left }}只计一次。
    </p>
    <p v-else>只排除空值，同一{{ source.left }}出现多次按实际行数计算。</p>
  </section>
</template>
<style scoped>
.tally {
  padding: 14px 16px;
  border-radius: 9px;
  background: var(--panel);
  border: 1px solid var(--edge);
  margin: 0 0 16px;
  container-type: inline-size;
}
header {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 14px;
  font-weight: 600;
}
header svg,
.selected {
  color: var(--green);
}
dl {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
  margin: 14px 0;
}
dl div {
  padding: 6px 8px;
  border-radius: 6px;
  background: var(--bg);
}
dl .selected {
  background: var(--panel);
  box-shadow: inset 0 0 0 1px var(--green);
}
dt {
  font-size: 12px;
}
dd {
  margin: 3px 0 0;
  font-size: 17px;
  font-weight: 600;
}
.tally p strong {
  display: inline;
  color: var(--green);
}
.tally p {
  margin: 0;
  line-height: 1.65;
  font-size: 13px;
}
@container (max-width:460px) {
  dl {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  dd {
    font-size: 15px;
  }
  dl div {
    padding: 5px;
  }
}
</style>
