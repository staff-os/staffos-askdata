<script setup lang="ts">
import { askDiscard, afterLeave } from "./leave";
import { ref, computed, watch } from "vue";
import {
  ArrowLeft,
  ArrowRight,
  GitBranch,
  Columns2,
  Search,
} from "lucide-vue-next";
import {
  type Plan,
  type Previous,
  type Transfer,
  type Workspace,
  type Rule,
  explain,
  kind,
  periodText,
  statusAt,
  label,
} from "./indicators";
import {
  ordering,
  pairs,
  adapt,
  target,
  upstream,
  progress,
  problem,
  type Match,
} from "./indicatorTransfer";
import type { ModelField } from "./datasets";
import { describe } from "./termTransfer";
const props = defineProps<{
  source: Previous;
  state: Workspace;
  fields: ModelField[];
}>();
const emit = defineEmits<{
  apply: [rule: Rule, transfer: Transfer];
  open: [tab: number, id: string];
  back: [];
}>();
const q = ref(""),
  filter = ref(""),
  picked = ref("");
const all = computed(() =>
  ordering(props.source.items).map((p) => ({ p, ...progress(p, props.state) })),
);
const published = computed(() => all.value.filter((e) => e.tab === 0).length);
const list = computed(() =>
  all.value.filter(
    (e) =>
      (!filter.value || e.name === filter.value) &&
      [
        e.p.rule.code,
        e.p.rule.name,
        e.p.rule.domain,
        ...(e.p.rule.aliases || []),
      ].some((v) => v.toLowerCase().includes(q.value.trim().toLowerCase())),
  ),
);
const row = computed(
  () => list.value.find((e) => e.p.id === picked.value) ?? list.value[0],
);
const plan = computed(() => row.value?.p);
const mapping = ref<Match[]>([]);
const cache = new Map<string, Match[]>();
const changed = new Set<string>();
const dependencies = computed(() =>
  plan.value
    ? upstream(plan.value).map((p) => ({
        old: p,
        next: target(p, props.state),
      }))
    : [],
);
const blocked = computed(() => dependencies.value.some((dep) => !dep.next));
watch(
  plan,
  (p) => {
    if (!p) return;
    if (!cache.has(p.id))
      cache.set(p.id, pairs(p, props.state, props.source, props.fields));
    mapping.value = cache.get(p.id)!;
  },
  { immediate: true },
);
function locate(p: Plan) {
  q.value = "";
  filter.value = "";
  picked.value =
    props.source.items.find((n) => n.rule.code === p.rule.code)?.id ?? "";
}
function canLeave() {
  return (
    !changed.size ||
    askDiscard("指标字段匹配", "离开后，本次未载入的字段匹配将丢失。")
  );
}
defineExpose({ canLeave });
async function apply() {
  const p = plan.value;
  if (!p || blocked.value || problem(mapping.value) || row.value.tab !== -1)
    return;
  if (
    [...changed].some((id) => id !== p.id) &&
    !(await askDiscard(
      "其他指标匹配",
      "载入当前指标后，其他指标的临时匹配将丢失。",
      "只载入当前指标",
    ))
  )
    return;
  emit("apply", adapt(p, props.state, mapping.value), {
    version: props.source.version,
    id: p.id,
  });
}
</script>
<template>
  <div class="transfer-board">
    <div class="dsbar">
      <h2>
        续接旧版指标
        <small>数据集 v{{ source.version }} → v{{ state.version }}</small>
      </h2>
      <button class="link" @click="afterLeave(canLeave(), () => emit('back'))">
        <ArrowLeft :size="15" />返回指标目录
      </button>
    </div>
    <div class="layout">
      <aside>
        <div class="summary">
          <strong>原有 {{ all.length }} 项</strong
          ><span>本版已发布 {{ published }} 项</span>
        </div>
        <progress
          aria-label="同编码发布进度"
          :max="all.length"
          :value="published"
        ></progress>
        <label class="find"
          ><Search :size="16" /><input
            type="search"
            aria-label="搜索旧版指标"
            placeholder="名称、同义词、编码或分类"
            v-model="q"
        /></label>
        <select aria-label="按续接状态筛选" v-model="filter">
          <option value="">所有状态</option>
          <option
            v-for="k in [
              '可核对',
              '待发布上游',
              '私人草稿',
              '待复核',
              '已发布',
            ]"
            :key="k"
          >
            {{ k }}
          </option>
        </select>
        <div class="entries">
          <button
            v-for="e in list"
            :key="e.p.id"
            :aria-pressed="plan?.id === e.p.id"
            :aria-label="'核对 ' + e.p.rule.name"
            @click="picked = e.p.id"
          >
            <span
              >{{ e.p.rule.name
              }}<small
                >{{ kind(e.p.rule.op) }} · {{ e.p.rule.code }}</small
              ></span
            ><small :class="{ done: e.tab === 0 }">{{ e.name }}</small>
          </button>
        </div>
      </aside>
      <div class="details" v-if="plan && row" :key="plan.id">
        <div class="identity">
          <small>{{ plan.rule.domain }}　/　{{ plan.rule.owner }}</small>
          <h2>
            {{ label(plan) }}
            <small>{{ statusAt(plan.rule, state.asOf || "") }}</small>
          </h2>
          <div>{{ plan.rule.description }}</div>
          <p>{{ explain(plan) }}　·　{{ plan.rule.unit }}</p>
          <small>原适用维度　{{ plan.rule.axes.join("、") || "仅总计" }}</small>
          <small>原有效期　{{ periodText(plan.rule) }}</small>
        </div>
        <template v-if="row.tab >= 0">
          <p>本版已有同编码指标，续接不会覆盖已有工作。</p>
          <button
            @click="afterLeave(canLeave(), () => emit('open', row.tab, row.id))"
          >
            查看{{ row.name }} <ArrowRight :size="14" />
          </button>
        </template>
        <template v-else>
          <div class="area" v-if="dependencies.length">
            <h3><GitBranch :size="16" />上游指标对照</h3>
            <p>
              按编码关联本版已发布的上游。即使名称相同，也请核对公式和有效期。
            </p>
            <div class="compare" v-for="(dep, i) in dependencies" :key="i">
              <div>
                <small>原引用 · {{ dep.old.rule.code }}</small
                ><strong>{{ label(dep.old) }}</strong
                ><small>{{ explain(dep.old) }} · {{ dep.old.rule.unit }}</small>
              </div>
              <ArrowRight :size="15" />
              <div v-if="dep.next">
                <small
                  >本版 · {{ statusAt(dep.next.rule, state.asOf || "") }}</small
                ><strong>{{ label(dep.next) }}</strong
                ><small
                  >{{ explain(dep.next) }} · {{ dep.next.rule.unit }}</small
                ><small>{{ periodText(dep.next.rule) }}</small>
              </div>
              <div v-else>
                <span class="warn">本版尚未发布</span
                ><button class="link" @click="locate(dep.old)">
                  定位 {{ dep.old.rule.name }}
                </button>
              </div>
            </div>
          </div>
          <div v-if="!blocked && mapping.length" class="area">
            <h3><Columns2 :size="16" />字段对照</h3>
            <p>
              保留原公式的统计方法。只列出同角色、符合本版上游维度范围的字段。
            </p>
            <div class="compare" v-for="m in mapping" :key="m.label">
              <div>
                <strong>{{ m.label }}</strong
                ><small>{{ m.roles }}</small>
              </div>
              <ArrowRight :size="15" />
              <div>
                <select
                  v-model="m.to"
                  :aria-label="'匹配 ' + m.label"
                  @change="changed.add(plan.id)"
                >
                  <option value="">
                    {{ m.choices.length ? "选择本版字段" : "无兼容字段" }}
                  </option>
                  <option
                    v-for="f in m.choices"
                    :key="f.label"
                    :value="f.label"
                  >
                    {{ f.label }} · {{ describe(f) }}
                  </option>
                  <option v-if="m.optional" value="@drop">
                    移除此适用维度
                  </option>
                </select>
                <small v-if="m.to === '@drop'" class="warn"
                  >不再支持按此维度分组或筛选</small
                >
              </div>
            </div>
          </div>
          <div class="dsfoot">
            <small
              aria-live="polite"
              :class="{ warn: blocked || problem(mapping) }"
              >{{
                blocked
                  ? "请先完成上游指标的发布"
                  : problem(mapping) ||
                    "载入后请核对条件值、单位和有效期，再试算送审。"
              }}</small
            >
            <button
              class="primary"
              :disabled="blocked || !!problem(mapping)"
              @click="apply"
            >
              载入指标 <ArrowRight :size="15" />
            </button>
          </div>
        </template>
      </div>
      <div class="details" v-else>没有匹配的指标，请调整筛选条件。</div>
    </div>
  </div>
</template>
<style scoped>
.layout {
  display: grid;
  grid-template-columns: minmax(262px, 0.8fr) minmax(0, 2fr);
  align-items: start;
  gap: 18px;
}
aside,
.details {
  min-width: 0;
  background: var(--panel);
  border: 1px solid var(--edge);
  border-radius: 10px;
  padding: 20px;
}
.details {
  font-size: 14px;
  line-height: 1.65;
}
.summary,
.entries button {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 14px;
}
progress {
  width: 100%;
  height: 5px;
  display: block;
  accent-color: var(--green);
  margin: 12px 0 18px;
}
.transfer-board .find {
  display: block;
  width: 100%;
  margin-bottom: 9px;
}
.transfer-board select {
  width: 100%;
  min-width: 0;
  margin: 0;
}
.entries {
  max-height: 55vh;
  overflow: auto;
  margin-top: 12px;
}
.entries button {
  width: 100%;
  text-align: left;
  border: 0;
  background: transparent;
  padding: 12px 10px;
}
.entries button:hover {
  background: var(--bg);
}
.entries button[aria-pressed="true"] {
  background: var(--tint);
  color: var(--green);
}
.entries button small {
  flex: none;
}
small {
  display: block;
  font-weight: 400;
  line-height: 1.65;
}
h2 {
  flex-wrap: wrap;
}
.identity h2 {
  margin: 6px 0 10px;
}
.identity p {
  padding: 10px 14px;
  background: var(--bg);
  border-left: 3px solid var(--green);
  font-weight: 600;
}
.area {
  margin-top: 24px;
}
.area p {
  font-size: 13px;
  color: var(--muted);
  margin: 6px 0 12px;
}
.compare {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 18px minmax(0, 1.3fr);
  align-items: center;
  gap: 15px;
  padding: 13px 0;
  border-top: 1px solid var(--edge);
}
.dsfoot {
  border-top: 1px solid var(--edge);
  padding-top: 16px;
  margin-top: 8px;
}
.done {
  color: var(--green);
}
.warn {
  color: #a84a14;
}
:root[data-theme="dark"] .warn {
  color: #ffb585;
}
@media (max-width: 840px) {
  .layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .entries {
    max-height: 178px;
  }
  .compare {
    grid-template-columns: minmax(0, 1fr);
    gap: 6px;
  }
  .compare svg {
    display: none;
  }
  .dsfoot button {
    width: 100%;
  }
  aside,
  .details {
    padding: 14px;
  }
}
</style>
