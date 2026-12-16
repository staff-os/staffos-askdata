<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { ArrowLeftRight, ChevronLeft, ChevronRight } from "lucide-vue-next";
import {
  labels,
  caption,
  delta,
  display,
  filterChanges,
  position,
  verdict,
} from "./termImpact";
import type { Impact, Answer } from "./vocabulary";

const props = defineProps<{
  impact: Impact;
  answer: Answer;
  review: boolean;
}>();
const kind = ref(""),
  query = ref(""),
  page = ref(1);
const matched = computed(() =>
  filterChanges(props.impact.changes, kind.value, query.value),
);
const size = 6;
const rows = computed(() =>
  matched.value.slice((page.value - 1) * size, page.value * size),
);
watch([kind, query], () => (page.value = 1));
watch(
  () => props.impact,
  () => {
    kind.value = "";
    query.value = "";
    page.value = 1;
  },
);
</script>
<template>
  <section class="impact" aria-label="同题对比">
    <header>
      <h3><ArrowLeftRight :size="16" />同题对比</h3>
      <small>数据集 v{{ answer.version }}</small>
    </header>
    <p
      class="result"
      :class="{
        attention:
          impact.changes.length || !impact.sameMeasure || !impact.sameAxes,
      }"
    >
      {{ verdict(impact, answer) }}
    </p>
    <div class="pair">
      <div>
        <small>{{
          impact.version ? "生效词典 v" + impact.version : "未配置词典"
        }}</small>
        <template v-if="impact.before">
          <b>{{ impact.before.total ?? "无有效数值" }}</b>
          <small
            >{{ caption(impact.before, impact.before.column) }} ·
            {{ impact.before.rows }} 行</small
          >
        </template>
        <p v-else>{{ impact.error || "请核对原有问法和同义词" }}</p>
      </div>
      <div>
        <small>{{ review ? "待复核" : "本次试问" }}</small>
        <b>{{ answer.total ?? "无有效数值" }}</b>
        <small
          >{{ caption(answer, answer.cross?.field) }} ·
          {{ answer.rows }} 行</small
        >
      </div>
    </div>
    <template v-if="impact.changes.length">
      <div class="tools">
        <strong
          >变化明细 {{ matched.length }} / {{ impact.changes.length }}</strong
        >
        <select v-if="answer.cross" v-model="kind" aria-label="对比范围">
          <option value="">所有分组</option>
          <option v-for="(label, key) in labels" :key="key" :value="key">
            {{ label }}
          </option>
        </select>
        <input
          type="search"
          v-model="query"
          aria-label="搜索变化分组"
          placeholder="搜索分组"
        />
      </div>
      <div class="line headings" aria-hidden="true">
        <span>分组</span><span>生效</span><span>本次</span><span>差额</span>
      </div>
      <div class="line item" v-for="c in rows" :key="JSON.stringify(c.axis)">
        <div>
          <small v-if="answer.cross">{{ labels[c.axis.kind] }}</small
          ><b>{{ position(c) }}</b>
        </div>
        <div v-for="(point, i) in [c.before, c.after]" :key="i">
          <span class="compact">{{ i ? "本次" : "生效" }}</span
          >{{ display(point) }}<small v-if="point">{{ point.rows }} 行</small>
        </div>
        <div>
          <span class="compact">差额</span
          ><b>{{ !c.before ? "新增" : !c.after ? "移除" : delta(c.delta) }}</b>
        </div>
      </div>
      <div v-if="!matched.length" class="tools">
        未找到变化分组<button
          @click="
            kind = '';
            query = '';
          "
        >
          重置筛选
        </button>
      </div>
      <div v-if="matched.length > size" class="pager">
        <button aria-label="上一页变化" :disabled="page === 1" @click="page--">
          <ChevronLeft :size="14" />
        </button>
        {{ page }} / {{ Math.ceil(matched.length / size) }}
        <button
          aria-label="下一页变化"
          :disabled="page * size >= matched.length"
          @click="page++"
        >
          <ChevronRight :size="14" />
        </button>
      </div>
    </template>
    <footer>
      仅核对本题。未命中表示该组不在对应结果中，差额按本次减生效计算。
    </footer>
  </section>
</template>
<style scoped>
.impact {
  margin-top: 14px;
  border: 1px solid var(--edge);
  border-radius: 10px;
  background: var(--panel);
  overflow: hidden;
  overflow-wrap: anywhere;
  container-type: inline-size;
  font-variant-numeric: tabular-nums;
}
header,
.tools,
.pager,
h3 {
  display: flex;
  align-items: center;
  gap: 9px;
  flex-wrap: wrap;
}
header,
.tools,
.pager,
footer {
  padding: 12px 16px;
}
header {
  justify-content: space-between;
}
h3 {
  margin: 0;
  font-size: 14px;
}
h3 svg,
.result {
  color: var(--green);
}
.result {
  padding: 0 16px 10px;
  margin: 0;
  font-weight: 600;
}
.attention {
  color: var(--ink);
}
.pair {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 1px;
  background: var(--edge);
  border-block: 1px solid var(--edge);
}
.pair > div {
  min-width: 0;
  background: var(--panel);
  padding: 12px 16px;
}
.pair b {
  display: block;
  font-size: 22px;
  margin-block: 4px;
}
.pair p {
  margin: 5px 0;
  font-size: 13px;
}
small,
footer,
.compact {
  font-size: 12px;
  color: var(--muted);
}
.tools {
  font-size: 13px;
}
.tools strong {
  margin-right: auto;
}
.tools input,
.tools select {
  width: 140px;
  max-width: 100%;
  margin: 0;
  min-width: 0;
  padding: 7px 9px;
  font-size: 13px;
  flex: 0 1 auto;
}
.line {
  display: grid;
  grid-template-columns: 1.4fr repeat(3, 1fr);
  align-items: center;
  text-align: right;
  gap: 10px;
  padding: 10px 16px;
  border-top: 1px solid var(--edge);
  font-size: 13px;
}
.line > :first-child {
  text-align: left;
}
.line small {
  display: block;
}
.headings {
  background: var(--bg);
  color: var(--muted);
}
.compact {
  display: none;
}
footer {
  border-top: 1px solid var(--edge);
}
.pager {
  justify-content: flex-end;
}
@container (max-width:480px) {
  .pair {
    grid-template-columns: 1fr;
  }
  .tools input,
  .tools select {
    width: 100%;
  }
  .headings {
    display: none;
  }
  .item {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    text-align: left;
  }
  .item > :first-child {
    grid-column: 1/-1;
  }
  .compact {
    display: block;
  }
}
</style>
