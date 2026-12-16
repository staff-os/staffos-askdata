<script setup lang="ts">
import { ref, computed, watch, onMounted, onBeforeUnmount } from "vue";
import {
  Settings2,
  X,
  LockKeyhole,
  ArrowRight,
  Calculator,
} from "lucide-vue-next";
import { api } from "./api";
import { type Choice, operations } from "./datasets";
import { explain } from "./indicators";
import type { Answer } from "./vocabulary";
import {
  fixedConditions,
  filterText,
  shapeLabel,
  shapeChanges,
  unsupportedFilters,
  type QueryShape,
  type Response,
  type Turn,
} from "./dialogue";
const props = defineProps<{ dataset: Choice; answer: Answer; turn: Turn }>();
const emit = defineEmits<{
  close: [];
  answer: [value: Response];
  failed: [message: string];
}>();
const modal = ref<HTMLDialogElement>();
const { answer, dataset, turn } = props;
const plans = dataset.indicators.items;
const fixed = fixedConditions(turn.intent.query);
const measures = dataset.fields.filter((f) => f.role === "number");
const dimensions = dataset.fields.filter((f) => f.role !== "number");
const choice = ref<QueryShape>({
  measure: answer.measure,
  op: answer.op,
  group: answer.group,
  column: answer.cross?.field || "",
});
const plan = computed(() =>
  plans.find((p) => p.rule.name === choice.value.measure),
);
const changes = computed(() => shapeChanges(answer, choice.value));
const conflicts = computed(() =>
  unsupportedFilters(turn.intent.filters, plan.value?.rule.axes),
);
const unavailable = computed(
  () =>
    choice.value.group &&
    plan.value &&
    (!plan.value.rule.axes.includes(choice.value.group) ||
      (!!choice.value.column &&
        !plan.value.rule.axes.includes(choice.value.column))),
);
const preview = ref<{ stamp: string; answer: Answer }>();
const message = ref("");
const pending = ref<"apply" | "preview">();
const panels = computed(() => [answer, preview.value?.answer]);
watch(
  choice,
  () => {
    preview.value = undefined;
    message.value = "";
  },
  { deep: true, flush: "sync" },
);
function changeMeasure() {
  const field = measures.find((f) => f.label === choice.value.measure);
  choice.value.op = plan.value ? "metric" : (field?.op ?? "count");
}
let disposed = false;
function close() {
  if (pending.value === "apply") return;
  disposed = true;
  emit("close");
}
onMounted(() => modal.value?.showModal());
onBeforeUnmount(() => {
  disposed = true;
  modal.value?.close();
});
async function calculate(apply: boolean) {
  if (
    pending.value ||
    !changes.value.length ||
    unavailable.value ||
    conflicts.value.length ||
    (apply && !preview.value)
  )
    return;
  pending.value = apply ? "apply" : "preview";
  message.value = "";
  const body = {
    mode: apply ? "reframe" : "reframePreview",
    parent: turn.id,
    previewStamp: apply ? preview.value?.stamp : undefined,
    dataset: {
      id: dataset.id,
      version: dataset.version,
      vocabulary: dataset.vocabulary.id,
      indicators: dataset.indicators.id,
      scope: dataset.scope,
      ...choice.value,
      filter: "",
      value: "",
    },
  };
  try {
    if (apply) {
      const result = await api<Response>("ask", body);
      if (!disposed) emit("answer", result);
    } else {
      const result = await api<{ stamp: string; answer: Answer }>("ask", body);
      if (!disposed) preview.value = result;
    }
  } catch (e) {
    if (disposed) return;
    preview.value = undefined;
    const text = e instanceof Error ? e.message : "无法核对口径，请重新查询";
    if (e instanceof Error && "status" in e && e.status === 422)
      message.value = text;
    else emit("failed", text);
  } finally {
    pending.value = undefined;
  }
}
</script>
<template>
  <dialog
    class="reframe"
    ref="modal"
    aria-labelledby="reframe-title"
    @cancel.prevent="close"
  >
    <header>
      <h2 id="reframe-title"><Settings2 :size="19" />调整口径</h2>
      <button
        aria-label="关闭口径调整"
        :disabled="pending === 'apply'"
        @click="close"
      >
        <X :size="18" />
      </button>
    </header>
    <div class="body">
      <div class="context">
        <strong>{{ dataset.name }} · v{{ dataset.version }}</strong>
        <span v-if="!turn.intent.filters.length && !fixed.length"
          >当前授权范围内，未添加筛选</span
        >
        <span class="chip" v-for="f in turn.intent.filters" :key="f.field">{{
          filterText(f)
        }}</span>
        <span class="chip" v-for="f in fixed" :key="'fixed-' + f.field"
          ><LockKeyhole :size="13" />{{ filterText(f) }}</span
        >
      </div>
      <fieldset :disabled="!!pending">
        <label
          >度量或指标<select
            v-model="choice.measure"
            aria-label="调整度量"
            @change="changeMeasure"
            :disabled="!!fixed.length"
          >
            <optgroup label="已发布指标" v-if="plans.length">
              <option v-for="p in plans" :key="p.id" :value="p.rule.name">
                {{ p.rule.name }} · v{{ p.version }}
              </option>
            </optgroup>
            <optgroup label="原始度量">
              <option v-for="f in measures" :key="f.label">
                {{ f.label }}
              </option>
              <option>记录数</option>
            </optgroup>
          </select></label
        >
        <label
          >汇总方式<select
            v-model="choice.op"
            aria-label="调整汇总"
            :disabled="!!plan || choice.measure === '记录数'"
          >
            <option v-if="plan" value="metric">按指标公式</option>
            <option v-else-if="choice.measure === '记录数'" value="count">
              计数
            </option>
            <template v-else
              ><option v-for="(label, k) in operations" :key="k" :value="k">
                {{ label }}
              </option></template
            >
          </select></label
        >
        <label
          >分组维度<select
            v-model="choice.group"
            aria-label="调整分组"
            @change="
              if (!choice.group || choice.group === choice.column)
                choice.column = '';
            "
          >
            <option value="">不分组</option>
            <option
              v-for="d in dimensions"
              :key="d.label"
              :value="d.label"
              :disabled="plan && !plan.rule.axes.includes(d.label)"
            >
              {{ d.label
              }}{{
                plan && !plan.rule.axes.includes(d.label) ? "（不支持）" : ""
              }}
            </option>
          </select></label
        >
        <label v-if="dimensions.length > 1"
          >列维度<select
            v-model="choice.column"
            :disabled="!choice.group"
            aria-label="调整列维度"
          >
            <option value="">不拆列</option>
            <option
              v-for="d in dimensions.filter((d) => d.label !== choice.group)"
              :key="d.label"
              :disabled="plan && !plan.rule.axes.includes(d.label)"
            >
              {{ d.label }}
            </option>
          </select></label
        >
      </fieldset>
      <p v-if="fixed.length">本次沿用词条固定条件，切换度量请另提新问题。</p>
      <p v-if="plan">{{ explain(plan) }} · {{ plan.rule.unit }}</p>
      <p role="alert" v-if="conflicts.length">
        指标不支持按{{
          conflicts.join("、")
        }}筛选。请更换指标，或返回原结果调整筛选。
      </p>
      <p role="alert" v-else-if="unavailable">
        该指标不支持按{{
          choice.column && !plan?.rule.axes.includes(choice.column)
            ? choice.column
            : choice.group
        }}分组，请重新选择分组。
      </p>
      <p role="alert" v-else-if="message">{{ message }}</p>
      <div class="compare" aria-live="polite">
        <div
          v-for="(item, index) in panels"
          :key="index"
          :class="['side', { candidate: index, ready: index && item }]"
        >
          <strong>{{ index ? "调整后" : "原结果" }}</strong>
          <p>{{ shapeLabel(item || choice) }}</p>
          <template v-if="item">
            <b
              >{{ item.total ?? "—"
              }}<small>{{ item.calculation?.plan.rule.unit }}</small></b
            >
            <small
              >{{ item.rows }} 行{{
                item.group ? " · " + item.groups.length + " 组" : ""
              }}{{ item.groups.length > 5 ? " · 仅展示前 5 组" : "" }}</small
            >
            <ul v-if="item.group">
              <li v-for="(row, i) in item.groups.slice(0, 5)" :key="i">
                <span>{{ row.label ?? "空值" }}</span
                ><strong>{{ row.value ?? "—" }}</strong>
              </li>
            </ul>
          </template>
          <template v-else>
            <p class="empty">
              {{
                pending === "preview"
                  ? "正在按当前权限试算…"
                  : changes.length
                    ? "已修改" + changes.join("、") + "，请先试算。"
                    : "修改任一选项后可试算。"
              }}
            </p>
          </template>
        </div>
      </div>
    </div>
    <footer>
      <small>试算不保存，应用后可返回上一步。</small>
      <button :disabled="pending === 'apply'" @click="close">取消</button>
      <button
        class="primary"
        v-if="!preview"
        :disabled="
          !!pending || !changes.length || !!unavailable || !!conflicts.length
        "
        @click="calculate(false)"
      >
        <Calculator :size="16" />试算对比
      </button>
      <button
        class="primary"
        v-else
        :disabled="!!pending"
        @click="calculate(true)"
      >
        应用为新步骤<ArrowRight :size="16" />
      </button>
    </footer>
  </dialog>
</template>
<style scoped>
.reframe {
  width: min(754px, calc(100vw - 24px));
  max-width: none;
  max-height: calc(100dvh - 28px);
  padding: 0;
  border: 1px solid var(--edge);
  border-radius: 14px;
  background: var(--panel);
  color: var(--ink);
  box-shadow: 0 24px 70px #10205429;
  overflow: auto;
  overflow-wrap: anywhere;
  font-variant-numeric: tabular-nums;
}
.reframe::backdrop {
  background: #10234466;
}
header,
footer,
.context,
.chip,
li {
  display: flex;
  align-items: center;
  gap: 10px;
}
header,
footer {
  position: sticky;
  z-index: 1;
  background: var(--panel);
  padding: 14px 22px;
}
header {
  top: 0;
  justify-content: space-between;
  border-bottom: 1px solid var(--edge);
}
header button {
  border: none;
  padding: 6px;
}
.reframe h2 {
  font-size: 18px;
  margin: 0;
}
.body {
  padding: 20px 22px;
}
.context {
  flex-wrap: wrap;
  font-size: 13px;
  color: var(--muted);
}
.context strong {
  color: var(--ink);
}
.chip {
  background: var(--bg);
  border-radius: 5px;
  padding: 4px 9px;
  gap: 6px;
}
.reframe fieldset,
.compare {
  display: grid;
  gap: 14px;
}
.reframe fieldset {
  grid-template-columns: minmax(0, 1.45fr) repeat(2, minmax(0, 1fr));
  margin: 18px 0 0;
}
.reframe label {
  min-width: 0;
  margin: 0;
}
.reframe select {
  margin-bottom: 0;
}
.reframe p {
  margin: 9px 0;
  color: var(--muted);
  font-size: 13px;
}
.reframe p[role="alert"] {
  color: #a04412;
}
.compare {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  margin-top: 20px;
}
.side {
  border: 1px solid var(--edge);
  border-radius: 10px;
  padding: 16px;
}
.side b {
  display: block;
  font-size: 26px;
  line-height: 1.4;
  margin: 12px 0 2px;
}
.side b small {
  margin-left: 4px;
  font-size: 14px;
}
.candidate {
  border-style: dashed;
  background: var(--bg);
}
.ready {
  background: var(--tint);
  border: 1px solid var(--accent);
}
.ready b,
.ready > strong {
  color: var(--green);
}
.reframe .empty {
  padding-top: 14px;
}
ul {
  list-style: none;
  padding: 0;
  margin: 12px 0 0;
}
li {
  justify-content: space-between;
  border-top: 1px solid var(--edge);
  padding: 8px 0;
  font-size: 13px;
}
footer {
  bottom: 0;
  justify-content: flex-end;
  flex-wrap: wrap;
  border-top: 1px solid var(--edge);
}
footer small {
  margin-right: auto;
}
@media (max-width: 610px) {
  .body,
  header,
  footer {
    padding: 14px;
  }
  .reframe fieldset {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  label:first-child {
    grid-column: 1/-1;
  }
  .compare {
    grid-template-columns: minmax(0, 1fr);
  }
  footer small {
    width: 100%;
  }
  .side {
    padding: 12px;
  }
}
</style>
