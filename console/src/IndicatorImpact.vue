<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { ArrowRight, GitBranch } from "lucide-vue-next";
import {
  ops,
  differenceText,
  effectState,
  type Impact,
  type Plan,
  type Line,
} from "./indicators";
const props = defineProps<{
  impact: Impact;
  plan: Plan;
  total: Line;
  archived?: boolean;
}>();
const filter = ref("全部");
const old = computed(() => props.impact.baseline);
const choices = computed(() =>
  ["全部", "数值变化", "无变化", "需调整", "缺值"]
    .map((name) => ({
      name,
      count: props.impact.effects.filter(
        (r) => name === "全部" || effectState(r) === name,
      ).length,
    }))
    .filter((item) => item.count),
);
const selected = computed(() =>
  props.impact.effects.filter(
    (row) => filter.value === "全部" || filter.value === effectState(row),
  ),
);
watch(
  () => props.impact,
  () => {
    filter.value = "全部";
  },
);
function display(line: Line, unit: string) {
  return line.value == null ? line.note || "无有效值" : line.value + " " + unit;
}
</script>
<template>
  <div class="impact">
    <h3>
      <GitBranch :size="16" />变更影响试算
      <small v-if="archived">送审快照</small>
    </h3>
    <div class="baseline">
      <div v-if="old">
        <small
          >{{ archived ? "送审时" : "当前" }}供数 · v{{ old.version }} ·
          {{ ops[old.op] }}</small
        >
        <strong>{{ display(old.total, old.unit) }}</strong>
      </div>
      <div v-else><small>供数基线</small><span>暂无生效版本</span></div>
      <ArrowRight :size="17" />
      <div>
        <small>候选 · v{{ plan.version }} · {{ ops[plan.rule.op] }}</small>
        <strong>{{ display(total, plan.rule.unit) }}</strong>
      </div>
    </div>
    <template v-if="impact.effects.length">
      <b>下游引用 · {{ impact.effects.length }} 个版本</b>
      <p>
        本次发布不会改写下游。模拟值按所有相关引用都改用候选版后的总计计算。
      </p>
      <div class="choices" role="group" aria-label="按影响筛选">
        <button
          v-for="c in choices"
          :key="c.name"
          :aria-pressed="filter === c.name"
          @click="filter = c.name"
        >
          {{ c.name }} {{ c.count }}
        </button>
      </div>
      <div class="effects">
        <article v-for="r in selected" :key="r.code + ':' + r.version">
          <div class="heading">
            <b>{{ r.name }} · v{{ r.version }}</b
            ><small v-if="r.scheduled">待生效</small
            ><span :class="{ issue: !r.after }">{{ effectState(r) }}</span>
          </div>
          <div class="figures">
            <div>
              <small>锁定值</small
              ><strong>{{ display(r.before, r.unit) }}</strong>
            </div>
            <div v-if="r.after">
              <small>模拟值</small
              ><strong>{{ display(r.after, r.unit) }}</strong>
            </div>
            <div v-if="r.after">
              <small>差额</small><strong>{{ differenceText(r) }}</strong>
            </div>
            <div v-else class="issue">{{ r.reason }}</div>
          </div>
          <details>
            <summary>引用路径 · {{ r.paths.length }} 条</summary>
            <div v-for="path in r.paths" :key="path">{{ path }}</div>
          </details>
        </article>
      </div>
    </template>
    <p v-else>暂无已发布或已排期的下游指标引用此编码。</p>
  </div>
</template>
<style scoped>
.impact {
  border-top: 1px solid var(--edge);
  margin-top: 20px;
  padding-top: 18px;
  overflow-wrap: anywhere;
  min-width: 0;
  font-variant-numeric: tabular-nums;
  container-type: inline-size;
}
.impact h3 {
  margin-bottom: 12px;
}
.baseline {
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  align-items: center;
  gap: 12px;
  background: var(--tint);
  padding: 14px;
  border-radius: 9px;
  margin-bottom: 18px;
}
.impact small {
  display: block;
  font-size: 12px;
  line-height: 1.7;
}
.baseline strong {
  font-size: 19px;
}
.baseline div:last-child,
.heading span,
summary {
  color: var(--green);
}
.choices,
.heading {
  display: flex;
  gap: 6px;
  align-items: center;
  flex-wrap: wrap;
}
.choices button {
  font-size: 13px;
  padding: 6px 10px;
  border: 1px solid var(--edge);
}
.choices button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
  border-color: currentColor;
}
.effects {
  max-height: 460px;
  overflow: auto;
  margin-top: 10px;
}
article {
  border-top: 1px solid var(--edge);
  padding: 15px 0;
}
.heading span {
  margin-left: auto;
  font-size: 13px;
}
.figures {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin: 10px 0;
}
.impact .issue {
  color: #a04a12;
  grid-column: span 2;
  align-self: center;
}
details {
  font-size: 13px;
  line-height: 1.8;
}
summary {
  cursor: pointer;
  width: fit-content;
}
@container (max-width:370px) {
  .figures {
    grid-template-columns: 1fr;
  }
  .figures div {
    display: flex;
    justify-content: space-between;
    gap: 6px;
  }
  .impact .issue {
    grid-column: auto;
  }
  .baseline strong {
    font-size: 16px;
  }
  .baseline {
    gap: 6px;
    padding: 10px;
  }
  .figures small {
    flex-shrink: 0;
  }
}
</style>
