<script setup lang="ts">
import { computed, ref, watch } from "vue";
import {
  ArrowRight,
  CheckCircle2,
  GitCompareArrows,
  ArrowRightLeft,
  ShieldCheck,
  TriangleAlert,
} from "lucide-vue-next";
import { api, busy, run, error } from "./api";
import { selection, charts, type Entry, type Result } from "./canvas";
import { explain } from "./indicators";
import { type Choice } from "./datasets";
import {
  changed,
  defaults,
  description,
  issue,
  match,
  transfer,
  type Binding,
  type Source,
} from "./boardRenewal";
const props = defineProps<{
  base: Entry;
  data: Choice;
  onSaved: (id: string) => Promise<void>;
}>();
const source = ref<Source>(),
  rows = ref<Binding[]>([]),
  shared = ref(false);
const result = ref<{ stamp: string; after: Result[] }>();
const accepted = ref(false);
const problems = computed(() =>
  rows.value.map((r, i) => issue(source.value!.columns[i], r, rows.value)),
);
const missing = computed(() => problems.value.filter(Boolean).length);
const changedCount = computed(
  () =>
    result.value?.after.filter((w, i) => changed(source.value!.before[i], w))
      .length,
);
watch(
  [shared, rows],
  () => {
    result.value = undefined;
    accepted.value = false;
    error.value = "";
  },
  { deep: true, flush: "sync" },
);
function update(i: number, next: string) {
  rows.value[i] = match(source.value!.columns[i], source.value!, next);
}
function request<T>(task: "inspect" | "preview" | "save") {
  const url =
    (task === "save" ? "boards" : "boards/render") +
    "?dataset=" +
    encodeURIComponent(props.data.id) +
    "&renewal=" +
    task;
  return api<T>(url, {
    dataset: selection(props.data),
    id: props.base.id,
    shared: shared.value,
    ...transfer(rows.value),
    stamp: result.value?.stamp,
  });
}
async function start() {
  const info = await request<Source>("inspect");
  source.value = info;
  rows.value = defaults(info, props.data.fields);
}
async function compare() {
  result.value = undefined;
  accepted.value = false;
  result.value = await request<{ stamp: string; after: Result[] }>("preview");
}
async function save() {
  if (!result.value || !accepted.value) return;
  try {
    const next = await request<{ id: string }>("save");
    await props.onSaved(next.id);
  } finally {
    result.value = undefined;
    accepted.value = false;
  }
}
function sides(index: number) {
  const before = source.value!.before[index];
  return result.value ? [before, result.value.after[index]] : [before];
}
</script>
<template>
  <section class="renewal" aria-label="看板换版">
    <div class="renew-head">
      <GitCompareArrows :size="22" />
      <div>
        <h2>
          {{
            base.version === data.version ? "业务词典已更新" : "数据集已更新"
          }}
          <span>v{{ base.version }} → v{{ data.version }}</span>
        </h2>
        <p>
          保留
          {{ base.size }}
          个组件的布局、筛选和下钻。新版需重新复核才能共享，个人视图留在原版。
        </p>
      </div>
      <span v-if="base.state === '待复核'">请先撤回原共享申请</span>
      <button
        class="primary"
        v-else-if="!source"
        :disabled="busy"
        @click="run(start)"
      >
        核对新版<ArrowRight :size="16" />
      </button>
      <button
        v-else
        :disabled="busy"
        @click="
          source = undefined;
          rows = [];
          shared = false;
        "
      >
        取消换版
      </button>
    </div>
    <template v-if="source">
      <div class="renew-box">
        <div class="line">
          <h3>匹配字段</h3>
          <small role="status">{{
            missing ? "还有 " + missing + " 个字段待处理" : "字段和条件值已匹配"
          }}</small>
        </div>
        <div v-if="!rows.length">
          全部组件使用记录数或已发布指标，无需指定字段。
        </div>
        <div class="binding" v-for="(r, i) in rows" :key="r.field">
          <div>
            <b>{{ r.field }}</b
            ><small>{{ source.columns[i].uses.join(" · ") }}</small>
          </div>
          <ArrowRightLeft :size="15" />
          <select
            :aria-label="'新版字段 ' + r.field"
            :value="r.next"
            :disabled="busy"
            @change="update(i, ($event.target as HTMLSelectElement).value)"
          >
            <option value="">请选择同类型字段</option>
            <option
              v-for="f in data.fields.filter(
                (f) => f.role === source!.columns[i].role,
              )"
              :key="f.label"
              :value="f.label"
            >
              {{ f.label }}
            </option>
          </select>
          <span :class="problems[i] ? 'warn' : 'ok'"
            ><component
              :is="problems[i] ? TriangleAlert : CheckCircle2"
              :size="15"
            />{{
              problems[i] || (r.next === r.field ? "同名匹配" : "已重配")
            }}</span
          >
          <div class="substitutions" v-if="r.next && r.replacements.length">
            <label v-for="v in r.replacements" :key="v.old"
              >原值「{{ v.old }}」
              <select
                :aria-label="'替换条件 ' + r.field + ' ' + v.old"
                :disabled="busy"
                v-model="v.next"
              >
                <option value="">选择替换值</option>
                <option
                  v-for="value in source.options[r.next]"
                  :key="value"
                  :value="value"
                >
                  {{ value }}
                </option>
              </select>
            </label>
          </div>
        </div>
        <div class="line decision">
          <label
            >保存方式
            <select aria-label="新版保存方式" v-model="shared" :disabled="busy">
              <option :value="false">仅自己可见</option>
              <option :value="true">提交共享复核</option>
            </select>
          </label>
          <button
            class="primary"
            :disabled="!!missing || busy"
            @click="run(compare)"
          >
            <GitCompareArrows :size="16" />逐图对账
          </button>
        </div>
      </div>
      <div class="renew-box">
        <div class="line">
          <h3>组件对账</h3>
          <small role="status">{{
            result
              ? changedCount + " 个组件有变化 · 请同时核对分组"
              : "当前显示原看板，完成匹配后可对照新版"
          }}</small>
        </div>
        <article v-for="(w, i) in source.before" :key="i">
          <div class="line">
            <b>{{ i + 1 }}. {{ w.title }} · {{ charts[w.chart] }}</b>
            <span
              v-if="result"
              :class="changed(w, result.after[i]) ? 'warn' : 'ok'"
              >{{ changed(w, result.after[i]) ? "有变化" : "一致" }}</span
            >
          </div>
          <div class="pair" :class="{ double: result }">
            <div class="side" v-for="(widget, j) in sides(i)" :key="j">
              <small
                >{{ j ? "新版" : "原版" }} · 数据集 v{{
                  j ? data.version : base.version
                }}
                · {{ widget.answer.rows }} 行</small
              >
              <strong
                >{{ widget.answer.total ?? "—" }}
                {{ widget.answer.calculation?.plan.rule.unit }}</strong
              >
              <div>{{ description(widget) }}</div>
              <small v-if="widget.drill"
                >下钻至
                {{
                  [widget.drill, ...(widget.levels ?? [])].join(" → ")
                }}</small
              >
              <p v-if="widget.answer.calculation">
                {{ widget.answer.calculation.plan.rule.code }} · 指标 v{{
                  widget.answer.calculation.plan.version
                }}
                · {{ explain(widget.answer.calculation.plan) }}
              </p>
            </div>
          </div>
          <details v-if="w.origin">
            <summary>核对全部分组</summary>
            <div class="pair" :class="{ double: result }">
              <div class="groups" v-for="(widget, j) in sides(i)" :key="j">
                <small
                  >{{ j ? "新版" : "原版" }} · {{ widget.origin }} ·
                  {{ widget.answer.groups.length }} 组</small
                >
                <div v-for="(g, k) in widget.answer.groups" :key="k">
                  <span>{{ g.label ?? "空值" }}</span
                  ><b>{{ g.value ?? "—" }}</b>
                </div>
              </div>
            </div>
          </details>
        </article>
        <div class="line decision" v-if="result">
          <label
            ><input
              type="checkbox"
              v-model="accepted"
              :disabled="busy"
            />已核对全部组件及筛选范围</label
          >
          <button
            class="primary"
            :disabled="busy || !accepted"
            @click="run(save)"
          >
            <ShieldCheck :size="16" />{{
              shared ? "提交新版复核" : "保存私有新版"
            }}
          </button>
        </div>
      </div>
    </template>
  </section>
</template>
<style scoped>
.renewal {
  margin: 18px 0;
  display: grid;
  gap: 16px;
  font-size: 14px;
  line-height: 1.6;
  overflow-wrap: anywhere;
  grid-template-columns: minmax(0, 1fr);
}
.renew-head,
.renew-box {
  padding: 20px 24px;
  border: 1px solid var(--edge);
  border-radius: 12px;
  background: var(--panel);
}
.renew-head {
  background: var(--tint);
}
.renew-head > div {
  flex: 1 1 310px;
}
.renew-head,
.line,
.renewal label,
.warn,
.ok {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.renew-head > svg,
.ok {
  color: var(--green);
}
.renewal h2,
.renewal h3,
.renewal p {
  margin: 0;
}
.renewal h2,
.renewal h3 {
  font-size: 16px;
}
.renewal p,
small,
.binding > svg {
  color: var(--muted);
  font-size: 13px;
}
.renewal p {
  margin-top: 4px;
}
.renewal h2 span {
  color: var(--green);
  font-weight: 500;
}
.line {
  justify-content: space-between;
}
.binding,
article,
.decision {
  border-top: 1px solid var(--edge);
  margin-top: 14px;
  padding-top: 14px;
}
.binding {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 18px minmax(0, 1fr) minmax(158px, 1fr);
  align-items: center;
  gap: 10px 18px;
}
.binding small {
  display: block;
}
.renewal select {
  max-width: 100%;
  min-width: 0;
  width: auto;
}
.substitutions {
  grid-column: 1/-1;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  background: var(--bg);
  padding: 12px;
  border-radius: 6px;
}
.warn {
  color: #915309;
}
.warn,
.ok {
  font-size: 13px;
  gap: 6px;
}
.pair {
  display: grid;
  gap: 12px;
  margin: 10px 0;
}
.double {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.side,
.groups {
  padding: 14px 16px;
  border-radius: 8px;
  background: var(--bg);
  min-width: 0;
}
.side:nth-child(2) {
  background: var(--tint);
}
.side strong {
  display: block;
  font-size: 22px;
  font-variant-numeric: tabular-nums;
}
.groups {
  max-height: 250px;
  overflow: auto;
}
.groups div {
  display: flex;
  gap: 8px;
  justify-content: space-between;
}
summary {
  cursor: pointer;
  color: var(--green);
  font-size: 13px;
}
.decision input {
  width: 16px;
  height: 16px;
}
@media (max-width: 760px) {
  .renew-box,
  .renew-head {
    padding: 14px;
  }
  .binding {
    grid-template-columns: minmax(0, 1fr) 15px minmax(0, 1.4fr);
    gap: 8px;
  }
  .binding > span {
    grid-column: 1/-1;
  }
  .double {
    grid-template-columns: minmax(0, 1fr);
  }
  .decision button {
    width: 100%;
    justify-content: center;
  }
}
</style>
