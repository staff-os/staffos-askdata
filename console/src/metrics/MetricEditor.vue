<script setup lang="ts">
import { askDiscard, afterLeave } from "../leave";
import { ref, computed, watch, onBeforeUnmount, onMounted } from "vue";
import { ArrowLeft, Calculator, Send, FunctionSquare } from "lucide-vue-next";
import { api, allowed, busy, run, type Catalog } from "../api";
import { money } from "../format";
import {
  labels,
  operands,
  dimensions,
  common,
  percentage,
  formula,
  type Entry,
  type Book,
  type Preview,
} from "./model";
import MetricDiff from "./MetricDiff.vue";
const props = defineProps<{
  cat: Catalog;
  book: Book;
  initial: Entry;
  saved: (tab: string, id: string) => Promise<void>;
}>();
const emit = defineEmits<{ close: [] }>();
const rule = ref({ ...props.initial.rule }),
  fields = ref([...(rule.value.dimensions ?? dimensions)]),
  words = ref(rule.value.aliases.join("，")),
  filter = ref(rule.value.condition?.value || "");
const editing = props.initial.id !== "new";
const trial = ref<Preview>(),
  group = ref("region");
const previous = computed(() =>
  props.book.active.find((x) => x.rule.key === rule.value.key),
);
const references = computed(() =>
  operands(rule.value).map((k) =>
    props.book.active.find((v) => v.rule.key === k),
  ),
);
const compatible = computed(() => common(references.value));
const supported = computed(() =>
  compatible.value.filter((x) => fields.value.includes(x)),
);
const ratio = computed(() => rule.value.operation === "ratio");
const simple = computed(() => rule.value.operation === "reference");
const body = computed(() => ({
  ...rule.value,
  aliases: words.value
    .split(/[,，、]/)
    .map((w) => w.trim())
    .filter(Boolean),
  dimensions: supported.value,
  right: simple.value ? null : rule.value.right,
  condition: filter.value
    ? {
        field: props.cat.regions.includes(filter.value) ? "region" : "channel",
        value: filter.value,
      }
    : null,
}));
const first = ref(JSON.stringify(body.value));
function changed() {
  return first.value !== JSON.stringify(body.value);
}
function canLeave() {
  return (
    !changed() || askDiscard("指标公式", "离开后，本次未保存的公式将丢失。")
  );
}
defineExpose({ canLeave });
function protect(e: BeforeUnloadEvent) {
  if (changed()) {
    e.preventDefault();
    e.returnValue = true;
  }
}
onMounted(() => window.addEventListener("beforeunload", protect));
onBeforeUnmount(() => window.removeEventListener("beforeunload", protect));
watch([body, group], () => (trial.value = undefined), { deep: true });
watch(
  supported,
  (items) => {
    if (group.value !== "total" && !items.includes(group.value))
      group.value = items[0] || "total";
  },
  { immediate: true },
);
const duplicate = computed(
  () =>
    !editing &&
    (props.cat.metrics[rule.value.key] ||
      props.book.versions.some((v) => v.rule.key === rule.value.key) ||
      props.book.metricDrafts?.some((d) => d.rule.key === rule.value.key)),
);
const invalid = computed(
  () => !simple.value && references.value.some(percentage),
);
const ready = computed(
  () =>
    !duplicate.value &&
    !!rule.value.name &&
    /^[a-z][a-z0-9_]{0,31}$/.test(rule.value.key),
);
const complete = computed(
  () =>
    ready.value &&
    !!rule.value.description &&
    !!rule.value.domain &&
    !!rule.value.owner &&
    !!rule.value.objectName &&
    !invalid.value &&
    operands(rule.value).every(
      (k) => !!props.cat.metrics[k] && k !== rule.value.key,
    ),
);
function unit(key: string) {
  return percentage(props.book.active.find((v) => v.rule.key === key))
    ? "%"
    : "分";
}
async function preview() {
  if (
    !complete.value ||
    !allowed(props.cat, "definition:preview") ||
    !allowed(props.cat, "query:run")
  )
    return;
  trial.value = undefined;
  trial.value = await api<Preview>(
    "definitions/preview?group=" + group.value,
    body.value,
  );
}
async function persist(send: boolean) {
  const action = send ? "metric&stamp=" + trial.value?.stamp : "metricDraft";
  const result = await api<Entry>("definitions?action=" + action, body.value);
  first.value = JSON.stringify(body.value);
  await props.saved(
    send ? "待复核" : "草稿",
    send ? result.id : "draft-" + rule.value.key,
  );
}
</script>
<template>
  <button
    class="link"
    @click="afterLeave(canLeave(), () => emit('close'))"
    :disabled="busy"
  >
    <ArrowLeft :size="15" />指标目录
  </button>
  <h1>{{ editing ? "编辑指标" : "新建指标" }}</h1>
  <form class="mx-editor" @submit.prevent="run(preview)">
    <fieldset :disabled="busy">
      <h2>指标信息</h2>
      <div class="grid">
        <label
          >指标名称<input
            v-model.trim="rule.name"
            required
            maxlength="32"
            placeholder="如，退款率"
        /></label>
        <label
          >指标编码<input
            v-model.trim="rule.key"
            required
            maxlength="32"
            :readonly="editing"
            placeholder="如，refund_ratio"
          /><small v-if="duplicate" class="mx-warn"
            >编码已使用，请编辑已有指标或更换编码。</small
          ><small v-else-if="!editing"
            >以小写字母开头，可用数字和下划线。</small
          ></label
        >
        <label
          >业务域<input
            v-model.trim="rule.domain"
            required
            placeholder="销售/售后"
        /></label>
        <label
          >责任人<input
            v-model.trim="rule.owner"
            required
            placeholder="如，销售运营"
        /></label>
        <label>业务对象<input v-model.trim="rule.objectName" required /></label>
        <label
          >同义词<input v-model="words" placeholder="可选，用逗号分隔"
        /></label>
      </div>
      <label
        >口径说明<textarea
          v-model.trim="rule.description"
          required
          maxlength="160"
          placeholder="说明计算范围、单位和特殊情况"
        />
      </label>
      <h2>计算公式</h2>
      <label
        >计算方式<select v-model="rule.operation">
          <option value="reference">引用已有口径</option>
          <option value="ratio">比例 · 分子 ÷ 分母</option>
          <option value="add">相加 · 金额</option>
          <option value="subtract">相减 · 金额</option>
        </select></label
      >
      <div class="grid">
        <label
          >{{ ratio ? "分子" : simple ? "引用指标" : "左侧指标"
          }}<select v-model="rule.left" required>
            <option
              v-for="(v, k) in cat.metrics"
              :key="k"
              :value="k"
              :disabled="k === rule.key || (!simple && unit(String(k)) === '%')"
            >
              {{ v[0] }} · {{ k }}
            </option>
          </select></label
        >
        <label v-if="!simple"
          >{{ ratio ? "分母" : "右侧指标"
          }}<select v-model="rule.right" required>
            <option :value="null" disabled>请选择口径</option>
            <option
              v-for="(v, k) in cat.metrics"
              :key="k"
              :value="k"
              :disabled="k === rule.key || unit(String(k)) === '%'"
            >
              {{ v[0] }} · {{ k }}
            </option>
          </select></label
        >
        <label
          >生效条件<select v-model="filter">
            <option value="">全部成功流水</option>
            <optgroup label="区域">
              <option v-for="region in cat.regions" :key="region">
                {{ region }}
              </option>
            </optgroup>
            <optgroup label="渠道">
              <option>线上</option>
              <option>线下</option>
            </optgroup>
          </select></label
        >
      </div>
      <b>适用维度</b>
      <div class="mx-actions">
        <label class="inline" v-for="key in dimensions" :key="key"
          ><input
            type="checkbox"
            v-model="fields"
            :value="key"
            :disabled="!compatible.includes(key)"
          />{{ labels[key]
          }}{{ !compatible.includes(key) ? "（上游未开放）" : "" }}</label
        >
      </div>
      <small
        >按事件日统计，支持两个完整自然周。取消所有维度后仅可查看合计。</small
      >
    </fieldset>
    <aside>
      <h2><FunctionSquare :size="19" />公式与试算</h2>
      <div class="mx-expression">
        {{ formula(body, cat) }} {{ ratio ? "× 100%" : "" }}
      </div>
      <p v-if="invalid" class="mx-warn">百分比不能作为金额参与运算。</p>
      <p v-else-if="ratio">按分子、分母分别汇总后相除。分母为零时显示“—”。</p>
      <MetricDiff
        v-if="previous"
        :before="previous.rule"
        :rule="body"
        :cat="cat"
      />
      <small>数据批次 · {{ cat.active?.batch }}</small>
      <div class="mx-actions">
        <select v-model="group" aria-label="试算维度" :disabled="busy">
          <option
            v-for="key of [...supported, 'total']"
            :key="key"
            :value="key"
          >
            {{ labels[key] }}
          </option>
        </select>
        <button
          v-if="allowed(cat, 'definition:preview') && allowed(cat, 'query:run')"
          type="submit"
          :disabled="busy || !complete"
        >
          <Calculator :size="15" />预览计算
        </button>
      </div>
      <div v-if="trial" data-testid="formula-preview" class="mx-preview">
        <div class="mx-warn" v-if="trial.conflicts.length">
          重名口径 · {{ trial.conflicts.join("、") }}
        </div>
        <small>{{ trial.middle }} 至 {{ trial.end }}（不含结束日）</small>
        <h2>
          本期
          {{
            trial.unit === "%" && trial.total.current != null
              ? trial.total.current + " %"
              : money(trial.total.current, trial.unit)
          }}
        </h2>
        <table>
          <thead>
            <tr>
              <th>计算项</th>
              <th>前期</th>
              <th>本期</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="part in trial.components" :key="part.label">
              <td>{{ cat.metrics[part.label]?.[0] || part.label }}</td>
              <td>{{ money(part.previous, unit(part.label)) }}</td>
              <td>{{ money(part.current, unit(part.label)) }}</td>
            </tr>
          </tbody>
        </table>
        <table>
          <thead>
            <tr>
              <th>{{ labels[group] }}</th>
              <th>前期</th>
              <th>本期</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="part in group === 'total'
                ? [trial.total]
                : [...trial.rows, trial.total]"
              :key="part.label"
            >
              <td>{{ part.label }}</td>
              <td>{{ money(part.previous, trial.unit) }}</td>
              <td>{{ money(part.current, trial.unit) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else>
        {{
          complete
            ? "请先预览计算，核对结果后提交复核。"
            : "补全指标信息，选择计算项后可试算。"
        }}
      </p>
      <div class="mx-actions">
        <button
          type="button"
          :disabled="busy || !ready"
          @click="run(() => persist(false), '指标草稿已保存')"
        >
          保存草稿
        </button>
        <button
          class="primary"
          type="button"
          :disabled="busy || !trial"
          @click="run(() => persist(true), '已提交，请由另一位复核人审核')"
        >
          <Send :size="15" />提交复核
        </button>
      </div>
    </aside>
  </form>
</template>
