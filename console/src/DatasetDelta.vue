<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { GitCompareArrows, ChevronLeft, ChevronRight } from "lucide-vue-next";
import { operations, type Head, type Summary } from "./datasets";
import { busy, run } from "./api";
import {
  display,
  signed,
  title,
  notice,
  labels,
  selection,
  type Delta,
  type Focus,
  type Line,
} from "./delta";
const props = defineProps<{
  prior: Head;
  appending?: boolean;
  correcting?: number;
  batchLabel?: string;
  summary: Summary;
  delta: Delta;
  compare: (choice: Focus) => Promise<Line[]>;
}>();
const axis = ref(props.delta.axes[0]);
const measure = ref(props.delta.totals[0]?.name);
const op = ref<keyof typeof operations>("sum");
const lines = ref<Line[]>();
const query = ref(""),
  scope = ref("diff"),
  page = ref(0);
const size = 8;
const hint = computed(() => notice(props.delta, !props.appending));
const matching = computed(() =>
  selection(lines.value ?? [], scope.value, query.value),
);
const shown = computed(() =>
  matching.value.slice(page.value * size, (page.value + 1) * size),
);
const movement = computed(() => [
  ["新增", props.delta.added],
  ["移除", props.delta.removed],
  ["变化", props.delta.changed],
  ["未变", props.delta.same],
]);
watch([axis, measure, op], () => (lines.value = undefined));
watch([scope, query], () => (page.value = 0));
function check() {
  void run(async () => {
    lines.value = undefined;
    query.value = "";
    page.value = 0;
    const rows = await props.compare({
      axis: axis.value,
      measure: measure.value,
      op: op.value,
    });
    scope.value = rows.some((r) => r.status !== "same") ? "diff" : "all";
    lines.value = rows;
  });
}
</script>
<template>
  <div class="dataset-delta">
    <div class="lead">
      <h3><GitCompareArrows :size="17" />与上版核对</h3>
      <small
        >v{{ prior.version }} → v{{ prior.version + 1 }} ·
        {{
          batchLabel
            ? batchLabel
            : correcting
              ? "更正 v" + correcting
              : appending
                ? "追加文件"
                : "整份替换"
        }}</small
      >
    </div>
    <div class="movement">
      <span
        >主表行数 <b>{{ prior.summary.rows }} → {{ summary.rows }}</b></span
      >
      <span
        >组合分组 <b>{{ prior.summary.groups }} → {{ summary.groups }}</b></span
      >
      <template v-if="!delta.reason"
        ><span v-for="[name, n] in movement" :key="name"
          >{{ name }} <b>{{ n }}</b></span
        ></template
      >
    </div>
    <p v-if="hint" class="attention">{{ hint }}</p>
    <template v-if="!delta.reason">
      <div class="comparison" v-if="delta.totals.length">
        <div class="entry legend">
          <span>度量合计</span><span>上版</span><span>本次</span
          ><span>差额</span>
        </div>
        <div class="entry" v-for="t in delta.totals" :key="t.name">
          <strong>{{ t.name }}</strong>
          <span
            ><i>上版</i>{{ t.value.before ?? "无值"
            }}<small>有效 {{ t.value.validBefore }} 行</small></span
          >
          <span
            ><i>本次</i>{{ t.value.after ?? "无值"
            }}<small>有效 {{ t.value.validAfter }} 行</small></span
          >
          <b><i>差额</i>{{ signed(t.value.difference) }}</b>
        </div>
      </div>
      <small
        >按全部维度组合检查记录数、有效数、合计、最小和最大值。缺少有效数值时不计算差额。</small
      >
      <template
        v-if="delta.inspect && delta.axes.length && delta.totals.length"
      >
        <div class="selectors">
          <label
            >分组维度<select v-model="axis" aria-label="核对维度">
              <option v-for="name in delta.axes" :key="name">{{ name }}</option>
            </select></label
          >
          <label
            >度量<select v-model="measure" aria-label="核对度量">
              <option v-for="t in delta.totals" :key="t.name">
                {{ t.name }}
              </option>
            </select></label
          >
          <label
            >汇总方式<select v-model="op" aria-label="核对汇总方式">
              <option v-for="(text, key) in operations" :value="key" :key="key">
                {{ text }}
              </option>
            </select></label
          >
          <button type="button" @click="check" :disabled="busy">
            核对分组
          </button>
        </div>
        <small v-if="!lines">{{
          batchLabel
            ? "将使用已发布快照，按所选维度和度量核对。"
            : "将重新读取本次来源，按所选维度和度量核对。"
        }}</small>
        <div v-else class="breakdown">
          <div class="lead">
            <strong>按{{ axis }}核对{{ measure }}{{ operations[op] }}</strong>
            <small aria-live="polite"
              >匹配 {{ matching.length }} / {{ lines.length }} 组</small
            >
          </div>
          <div class="refine">
            <select v-model="scope" aria-label="分组变化类型">
              <option value="diff">仅看差异</option>
              <option value="all">全部分组</option>
              <option v-for="(text, key) in labels" :key="key" :value="key">
                {{ text }}
              </option>
            </select>
            <input
              v-model="query"
              type="search"
              aria-label="搜索上版分组"
              placeholder="搜索上版分组"
            />
          </div>
          <div class="comparison">
            <div class="entry legend">
              <span>{{ axis }}</span
              ><span>上版</span><span>本次</span><span>差额</span>
            </div>
            <div class="entry group-row" v-for="(r, i) in shown" :key="i">
              <strong
                ><small class="state" :class="r.status">{{
                  labels[r.status]
                }}</small
                >{{ title(r) }}</strong
              >
              <span
                ><i>上版</i>{{ display(r.value.before, r.beforeRows)
                }}<small v-if="r.beforeRows"
                  >有效 {{ r.value.validBefore }} / {{ r.beforeRows }} 行</small
                ></span
              >
              <span
                ><i>本次</i>{{ display(r.value.after, r.afterRows)
                }}<small v-if="r.afterRows"
                  >有效 {{ r.value.validAfter }} / {{ r.afterRows }} 行</small
                ></span
              >
              <b><i>差额</i>{{ signed(r.value.difference) }}</b>
            </div>
            <p v-if="!matching.length">没有匹配的分组，请调整筛选条件。</p>
          </div>
          <div v-if="matching.length > size" class="pages">
            <button aria-label="上页差异" :disabled="!page" @click="page--">
              <ChevronLeft :size="15" />
            </button>
            <small
              >{{ page + 1 }} / {{ Math.ceil(matching.length / size) }}</small
            >
            <button
              aria-label="下页差异"
              :disabled="(page + 1) * size >= matching.length"
              @click="page++"
            >
              <ChevronRight :size="15" />
            </button>
          </div>
          <small
            >“—”表示该侧没有分组或无法作差。“无值”表示有记录但该度量全为空。分组统计有变化时，所选汇总值可能相同。</small
          >
        </div>
      </template>
    </template>
  </div>
</template>
<style scoped>
.dataset-delta {
  container-type: inline-size;
  padding: 16px;
  border: 1px solid var(--edge);
  border-radius: 10px;
  margin: 16px 0;
  min-width: 0;
  font-size: 14px;
}
.lead,
.movement,
.pages {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  justify-content: space-between;
}
.movement {
  justify-content: flex-start;
  gap: 10px 22px;
  margin: 12px 0;
  color: var(--muted);
}
.movement b {
  margin-left: 4px;
  color: var(--ink);
}
.attention {
  padding: 10px 12px;
  border-left: 3px solid var(--green);
  background: var(--tint);
  margin: 12px 0;
  line-height: 1.6;
}
.comparison {
  max-height: 340px;
  overflow: auto;
  margin: 10px 0;
}
.entry {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) repeat(3, minmax(0, 1fr));
  align-items: center;
  gap: 10px;
  padding: 9px 12px;
  border-bottom: 1px solid var(--edge);
  text-align: right;
}
.entry > :first-child {
  text-align: left;
}
.entry span small,
.entry i {
  display: block;
  font-size: 12px;
  color: var(--muted);
  margin-top: 4px;
  font-weight: 400;
}
.entry i {
  display: none;
  font-style: normal;
}
.legend {
  font-size: 13px;
  position: sticky;
  top: 0;
  background: var(--bg);
  color: var(--muted);
}
.selectors,
.refine {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr)) auto;
  align-items: end;
  gap: 10px;
  margin: 14px 0 6px;
}
.refine {
  grid-template-columns: 120px minmax(0, 1fr);
}
.selectors label,
.selectors select,
.refine select,
.refine input {
  margin: 0;
  min-width: 0;
  font-size: 14px;
}
.selectors select {
  margin-top: 6px;
}
.breakdown {
  border-top: 1px solid var(--edge);
  margin-top: 14px;
  padding-top: 12px;
}
.state {
  display: inline-block;
  padding: 2px 6px;
  font-weight: 500;
  font-size: 12px;
  border-radius: 4px;
  margin-right: 8px;
  background: var(--tint);
  color: var(--green);
}
.state.removed {
  color: var(--danger, #a1301b);
  background: var(--bg);
}
.state.same {
  color: var(--muted);
  background: var(--bg);
}
.pages {
  justify-content: flex-end;
}
@container (max-width:605px) {
  .selectors {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .entry {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    text-align: left;
    align-items: start;
    padding: 10px 2px;
  }
  .entry strong {
    grid-column: 1/-1;
  }
  .entry i {
    display: block;
    margin-bottom: 4px;
  }
  .legend {
    display: none;
  }
}
</style>
