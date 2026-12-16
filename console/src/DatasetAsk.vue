<script setup lang="ts">
import { useConfirmation } from "./confirmation";
import {
  computed,
  ref,
  onMounted,
  onUnmounted,
  watch,
  defineAsyncComponent,
} from "vue";
import {
  LayoutDashboard,
  ChartNoAxesColumn,
  RefreshCw,
  Search,
  History,
  Star,
  ChartLine,
  Table2,
  Sparkles,
  Undo2,
  ArrowUp,
  ArrowRight,
  Database,
  Plus,
  Trash2,
  X,
  CornerDownRight,
  BookOpen,
  SlidersHorizontal,
  Settings2,
} from "lucide-vue-next";
import { ranked, type Seed } from "./canvas";
import { allowed, api, busy, run, error, catalog, type Catalog } from "./api";
import { time } from "./sources/model";
import { operations, type Choice } from "./datasets";
import { example, rule, type Answer } from "./vocabulary";
import TermGuide from "./TermGuide.vue";
import DialogueChoices from "./DialogueChoices.vue";
import QuestionStars from "./QuestionStars.vue";
import type { Starred } from "./questionStars";
import DatasetBasis from "./DatasetBasis.vue";
import IndicatorProof from "./IndicatorProof.vue";
import { signature } from "./governance/scopes";
import {
  summary,
  ordered,
  rankLabel,
  filterText,
  insight,
  initialView,
  type Turn,
  type Response,
  type View,
} from "./dialogue";
import "./dataset.css";
const DialogueReframe = defineAsyncComponent(
  () => import("./DialogueReframe.vue"),
);
const adjusting = ref(false);
import { axesLabel } from "./dialogue";
const confirmAction = useConfirmation();
const CrossResult = defineAsyncComponent(() => import("./CrossResult.vue"));
const DialogueChart = defineAsyncComponent(() => import("./DialogueChart.vue"));
const props = defineProps<{
  dataset: Choice;
  initialMetric?: string;
  resumeId?: string;
}>();
const emit = defineEmits<{ refresh: []; board: [seed: Seed]; consumed: [] }>();
const dataset = props.dataset;
const list = dataset.indicators.items;
const namedMetrics = list.filter((p) => p.rule.aliases?.length);
const initial = list.find((p) => p.rule.name === props.initialMetric);
const dims = dataset.fields.filter((f) => f.role !== "number");
const metrics = dataset.fields.filter((f) => f.role === "number");
const measure = ref(initial?.rule.name || metrics[0]?.label || "记录数"),
  op = ref(metrics[0]?.op || "sum"),
  column = ref(""),
  group = ref(initial ? initial.rule.axes[0] || "" : dims[0]?.label || ""),
  filter = ref(""),
  value = ref(""),
  question = ref(""),
  follow = ref("");
const result = ref<Answer>(),
  turn = ref<Turn>(),
  past = ref<Turn[]>([]),
  showHistory = ref(false);
const stars = ref<Starred[]>();
const saved = ref("");
const suggestion = ref<{
  rewrite?: string;
  message?: string;
  model?: string;
}>();
const view = ref<View>("bar"),
  sort = ref("original"),
  size = ref(12),
  page = ref(0);
const plan = computed(() => list.find((p) => p.rule.name === measure.value));
const compatible = computed(() =>
  dims.filter((d) => !plan.value || plan.value.rule.axes.includes(d.label)),
);
const filters = computed(() =>
  compatible.value.filter((d) => !dataset.masked?.includes(d.label)),
);
const unit = computed(() => result.value?.calculation?.plan.rule.unit || "");
const rank = computed(() => turn.value?.intent.rank);
const expanded = ref(false);
const rows = computed(() => {
  const groups = result.value?.groups || [];
  return rank.value
    ? ranked(groups, rank.value, expanded.value)
    : ordered(groups, sort.value);
});
const shown = computed(() =>
  rows.value.slice(page.value * size.value, (page.value + 1) * size.value),
);
const canFocus = computed(
  () => !!result.value?.group && !dataset.masked?.includes(result.value.group),
);
const explanation = computed(() =>
  insight(result.value?.groups || [], unit.value),
);
const display = computed(() =>
  !result.value
    ? ""
    : result.value.op === "count"
      ? "计数"
      : result.value.op === "metric"
        ? "已发布指标"
        : operations[result.value.op],
);
const panel = ref<ReturnType<typeof request>>();
function choose(parent?: string) {
  const seed = parent
    ? request("choices", "", parent)
    : request(
        "choices",
        question.value.trim(),
        undefined,
        filter.value,
        value.value.trim(),
      );
  if (!seed.dataset.value) seed.dataset.filter = "";
  panel.value = seed;
}
const entry = ref<HTMLInputElement>();
const examples = [
  ...new Set([
    (group.value ? "按" + group.value : "") + "统计" + measure.value,
    ...(compatible.value.length >= 2
      ? [
          "按" +
            compatible.value[0].label +
            "和" +
            compatible.value[1].label +
            "统计" +
            measure.value,
        ]
      : []),
    "记录数",
    ...list.slice(0, 2).map((p) => p.rule.name),
    ...(metrics.length ? ["平均" + metrics[0].label] : []),
  ]),
];
const followExamples = computed(() => {
  const r = result.value;
  if (!r) return [];
  const choices = compatible.value
    .filter((d) => d.label !== r.group)
    .slice(0, 2)
    .map((d) => "改按" + d.label + "分组");
  if (r.cross) choices.unshift("交换行列", "取消列分组");
  else if (r.group) {
    const next = compatible.value.find((d) => d.label !== r.group);
    if (next) choices.unshift("按" + r.group + "和" + next.label + "分组");
  }
  if (r.group) {
    if (rank.value)
      choices.push(
        rank.value.order === "desc"
          ? "后" + (rank.value.limit || 5) + "名"
          : "前" + (rank.value.limit || 5) + "名",
        "取消排名",
      );
    else choices.push("前5名", "后5名");
    choices.push("取消分组");
  }
  if (turn.value?.intent.filters.length) choices.push("清除筛选");
  if (r.measure !== "记录数") choices.push("改看记录数");
  return choices;
});
const modes = [
  ["bar", "柱形图", ChartNoAxesColumn],
  ["line", "折线图", ChartLine],
  ["table", "表格", Table2],
] as const;
watch([size, sort, expanded], () => (page.value = 0));

function clear() {
  saved.value = "";
  stars.value = undefined;
  adjusting.value = false;
  panel.value = undefined;
  result.value = undefined;
  turn.value = undefined;
  suggestion.value = undefined;
  follow.value = "";
  error.value = "";
}
function reset() {
  clear();
  question.value = "";
  filter.value = "";
  value.value = "";
  showHistory.value = false;
  entry.value?.focus();
}
function useExample(s: string) {
  clear();
  question.value = s;
  entry.value?.focus();
}
function setMetric() {
  if (plan.value && !plan.value.rule.axes.includes(group.value))
    group.value = "";
  if (!group.value || !compatible.value.some((f) => f.label === column.value))
    column.value = "";
  if (plan.value && !plan.value.rule.axes.includes(filter.value)) {
    filter.value = "";
    value.value = "";
  }
  op.value = metrics.find((m) => m.label === measure.value)?.op || "sum";
  useExample("");
}
function request(
  mode: string,
  text = "",
  parent?: string,
  key?: string,
  chosen?: string,
) {
  const manual = mode === "dialog" && !parent;
  return {
    text,
    mode,
    parent,
    dataset: {
      id: dataset.id,
      version: dataset.version,
      scope: dataset.scope,
      indicators: dataset.indicators.id,
      vocabulary: dataset.vocabulary.id,
      measure: measure.value,
      group: group.value,
      column: column.value || undefined,
      op: plan.value ? "metric" : op.value,
      filter: key ?? (manual ? filter.value : ""),
      value: chosen ?? (manual ? value.value.trim() : ""),
    },
  };
}
async function manageStars(fn: () => Promise<void>) {
  try {
    await fn();
  } catch (e) {
    reset();
    past.value = [];
    throw e;
  }
}
async function toggleStars() {
  if (stars.value) {
    stars.value = undefined;
    return;
  }
  showHistory.value = false;
  await manageStars(async () => {
    const list = await api<{ items: Starred[] }>("ask", request("stars"));
    if (!disposed) stars.value = list.items;
  });
}
async function starQuestion() {
  if (!turn.value) return;
  if (saved.value) {
    await toggleStars();
    return;
  }
  const id = turn.value.id;
  await manageStars(async () => {
    const stored = await api<{ id: string }>("ask", request("star", "", id));
    if (disposed || turn.value?.id !== id) return;
    saved.value = stored.id;
    if (stars.value) {
      stars.value = undefined;
      await toggleStars();
    }
  });
}
async function removeStar(s: Starred) {
  if (
    !(await confirmAction(
      "移除问数收藏",
      "此问题将从个人收藏中移除，已生成的问数历史会保留。",
      "移除收藏",
      "danger",
    ))
  )
    return;
  await manageStars(async () => {
    await api("ask", request("unstar", "", s.id));
    if (saved.value === s.id) saved.value = "";
    stars.value = stars.value?.filter((t) => t.id !== s.id);
  });
}
async function rerun(s: Starred) {
  if (!s.intent || !s.proof) return;
  clear();
  await manageStars(async () => {
    const data = await api<Response>("ask", {
      ...request("starRun", "", s.id),
      previewStamp: s.proof,
    });
    showAnswer(data);
    saved.value = s.id;
  });
}
async function openHistory() {
  stars.value = undefined;
  if (showHistory.value) {
    showHistory.value = false;
    return;
  }
  past.value = (await api<{ items: Turn[] }>("ask", request("history"))).items;
  showHistory.value = true;
}
async function removeHistory() {
  if (
    !(await confirmAction(
      "清空问数历史",
      "将永久清空你在此数据集的全部问数历史。个人收藏会保留。",
      "清空历史",
      "danger",
    ))
  )
    return;
  await api("ask", request("forget"));
  past.value = [];
  reset();
}
async function suggest() {
  if (
    !(await confirmAction(
      "使用 AI 改写问题",
      "问题和你有权查看的字段、指标名称将发送给已配置的模型。请勿输入敏感信息。",
      "发送并改写",
      "review",
    ))
  )
    return;
  clear();
  suggestion.value = await api(
    "ask",
    request("suggest", question.value.trim()),
  );
}
async function ask(
  mode = "dialog",
  text = question.value.trim(),
  parent?: string,
  key?: string,
  chosen?: string,
) {
  result.value = undefined;
  suggestion.value = undefined;
  if (!parent || mode === "resume") turn.value = undefined;
  const data = await api<Response>(
    "ask",
    request(mode, text, parent, key, chosen),
  );
  showAnswer(data, !!parent);
}
function showAnswer(data: Response, clearInputs = true) {
  if (disposed) return;
  adjusting.value = false;
  panel.value = undefined;
  suggestion.value = undefined;
  error.value = "";
  saved.value = "";
  stars.value = undefined;
  result.value = data.answer;
  turn.value = data.turn;
  showHistory.value = false;
  past.value = [];
  follow.value = "";
  view.value = initialView(data.answer);
  page.value = 0;
  size.value = 12;
  sort.value = "original";
  expanded.value = false;
  measure.value = data.answer.measure;
  group.value = data.answer.group;
  column.value = data.answer.cross?.field || "";
  op.value =
    data.answer.op === "count" || data.answer.op === "metric"
      ? "sum"
      : data.answer.op;
  if (clearInputs) {
    question.value = "";
    filter.value = "";
    value.value = "";
  }
}
function again(s: string) {
  if (turn.value) void run(() => ask("dialog", s, turn.value!.id));
}
function focus(label: string) {
  if (!canFocus.value || !turn.value || !result.value) return;
  const id = turn.value.id,
    key = result.value.group;
  void run(() => ask("dialog", "", id, key, label));
}
function resume(id: string) {
  void run(() => ask("resume", "", id));
}
let ticker: number | undefined,
  disposed = false,
  checking = false;
async function verify() {
  if (
    disposed ||
    (!turn.value &&
      !stars.value &&
      !showHistory.value &&
      !suggestion.value &&
      !panel.value) ||
    checking ||
    busy.value ||
    document.hidden
  )
    return;
  checking = true;
  const old = catalog.value;
  try {
    const updated = await api<Catalog>("catalog");
    if (disposed || old !== catalog.value) return;
    const fresh = updated.datasets?.find((d) => d.id === dataset.id);
    if (!fresh || signature(fresh) !== signature(dataset)) {
      reset();
      past.value = [];
      catalog.value = updated;
      error.value = "数据集或授权已变化，已清除旧结果，请重新选择";
    }
  } catch {
    if (!disposed) {
      reset();
      past.value = [];
      error.value = "无法核验数据授权，已清除旧结果";
    }
  } finally {
    checking = false;
  }
}
onMounted(() => {
  if (props.resumeId) {
    resume(props.resumeId);
    emit("consumed");
  }
  ticker = window.setInterval(verify, 30000);
  document.addEventListener("visibilitychange", verify);
  window.addEventListener("focus", verify);
});
onUnmounted(() => {
  disposed = true;
  window.clearInterval(ticker);
  document.removeEventListener("visibilitychange", verify);
  window.removeEventListener("focus", verify);
});
</script>
<template>
  <div class="ds dialogue">
    <DialogueReframe
      v-if="adjusting && result && turn"
      :dataset="dataset"
      :turn="turn"
      :answer="result"
      @close="adjusting = false"
      @answer="showAnswer"
      @failed="
        (message) => {
          clear();
          past = [];
          error = message;
        }
      "
    />
    <DialogueChoices
      v-if="panel"
      :seed="panel"
      :initial-field="panel.parent ? '' : filter"
      @close="panel = undefined"
      @answer="showAnswer"
      @failed="
        (message) => {
          clear();
          past = [];
          error = message;
        }
      "
    />
    <div class="title">
      <div>
        <h1>{{ dataset.name }}</h1>
        <small
          >已发布 v{{ dataset.version }} · {{ time(dataset.time) }} ·
          {{ dims.length }} 个维度 · {{ metrics.length }} 个度量 ·
          {{ list.length }} 个指标</small
        >
      </div>
      <div class="tools">
        <button :disabled="busy" @click="reset">
          <Plus :size="16" />新问题
        </button>
        <button
          :disabled="busy"
          :aria-expanded="!!stars"
          @click="run(toggleStars)"
        >
          <Star :size="16" />我的收藏
        </button>
        <button
          :disabled="busy"
          :aria-pressed="showHistory"
          @click="run(openHistory)"
        >
          <History :size="16" />问数历史
        </button>
        <button
          :disabled="busy"
          aria-label="刷新数据集"
          title="刷新数据集"
          @click="
            reset();
            past = [];
            emit('refresh');
          "
        >
          <RefreshCw :size="16" />
        </button>
      </div>
    </div>
    <p v-if="dataset.scope" class="bound">
      已按当前授权限定查询范围。<span v-if="dataset.masked?.length"
        >{{ dataset.masked.join("、") }}已脱敏，仅可合并分组。</span
      >
    </p>
    <QuestionStars
      v-if="stars"
      :items="stars"
      :fields="dataset.fields"
      :name="dataset.name"
      :version="dataset.version"
      @run="(s) => run(() => rerun(s))"
      @remove="(s) => run(() => removeStar(s))"
      @close="stars = undefined"
    />
    <section class="recent" v-if="showHistory">
      <div class="tools">
        <h2>我的查询</h2>
        <small>24 小时内最近 40 条 · 点击重新计算</small
        ><button
          v-if="past.length"
          class="link"
          :disabled="busy"
          @click="run(removeHistory)"
        >
          <Trash2 :size="15" />清空历史
        </button>
      </div>
      <p v-if="!past.length">当前版本和权限范围内没有可以恢复的记录。</p>
      <button
        v-for="t in past"
        :key="t.id"
        :disabled="busy"
        @click="resume(t.id)"
        :aria-pressed="t.id === turn?.id"
      >
        <component :is="t.parent ? CornerDownRight : Search" :size="15" /><b>{{
          summary(t)
        }}</b
        ><small>{{ time(t.time) }}</small
        ><ArrowRight :size="15" />
      </button>
    </section>
    <section class="composer">
      <form @submit.prevent="run(() => ask())">
        <fieldset :disabled="busy">
          <div class="question">
            <Search :size="18" />
            <input
              ref="entry"
              aria-label="数据集问题"
              type="search"
              maxlength="180"
              v-model="question"
              @input="clear"
              placeholder="用一句话提问，或直接选择下面的字段"
            />
            <button
              class="link"
              v-if="catalog?.model"
              type="button"
              :disabled="!question.trim()"
              @click="run(suggest)"
            >
              <Sparkles :size="15" />AI 改写
            </button>
            <button class="primary" :disabled="!!filter && !value.trim()">
              查询数据集<ArrowRight :size="15" />
            </button>
          </div>
          <div v-if="suggestion" class="bound" aria-live="polite">
            <template v-if="suggestion.rewrite"
              ><b>{{ suggestion.model }} 建议</b>　{{ suggestion.rewrite
              }}<small>请核对口径与下方手工筛选，确认后才计算。</small
              ><button
                type="button"
                @click="
                  question = suggestion.rewrite;
                  run(() => ask());
                "
              >
                按建议查询
              </button></template
            >
            <template v-else>{{ suggestion.message }}</template>
          </div>
          <div class="examples">
            <small>试试</small>
            <button
              type="button"
              v-for="s in examples"
              :key="s"
              @click="useExample(s)"
            >
              {{ s }}
            </button>
          </div>
          <details
            v-if="dataset.vocabulary.terms.length"
            class="vocab-examples"
          >
            <summary>
              <BookOpen :size="14" />业务词典 ·
              {{ dataset.vocabulary.terms.length }} 条术语 · 第
              {{ dataset.vocabulary.version }} 版
            </summary>
            <div v-for="t in dataset.vocabulary.terms" :key="t.name">
              <button
                type="button"
                @click="useExample(example(t, dataset.fields))"
              >
                {{ t.name }}</button
              ><span
                >{{ t.description
                }}<small
                  >{{ [t.domain, t.objectName, ...t.aliases].join(" · ") }} →
                  {{ rule(t) }}</small
                ><TermGuide :guide="t.guide"
              /></span>
            </div>
          </details>
          <details
            v-if="namedMetrics.length"
            class="vocab-examples alias-examples"
          >
            <summary>
              <BookOpen :size="14" />指标同义词 ·
              {{ namedMetrics.length }} 个指标
            </summary>
            <div v-for="p in namedMetrics" :key="p.id">
              <span
                >{{ p.rule.name }} · v{{ p.version
                }}<small>{{ p.rule.description }}</small></span
              >
              <button
                type="button"
                v-for="word in p.rule.aliases"
                :key="word"
                @click="useExample(word)"
              >
                {{ word }}
              </button>
            </div>
          </details>
          <div class="ds-controls">
            <label
              >度量<select
                aria-label="度量"
                v-model="measure"
                @change="setMetric"
              >
                <option v-for="m in metrics" :key="m.label">
                  {{ m.label }}
                </option>
                <option>记录数</option>
                <optgroup v-if="list.length" label="已发布指标">
                  <option v-for="p in list" :key="p.id" :value="p.rule.name">
                    {{ p.rule.name }} · v{{ p.version }}
                  </option>
                </optgroup>
              </select></label
            >
            <label
              >汇总方式<select
                aria-label="汇总方式"
                v-if="measure !== '记录数' && !plan"
                v-model="op"
                @change="useExample('')"
              >
                <option v-for="(label, id) in operations" :key="id" :value="id">
                  {{ label }}
                </option></select
              ><select v-else disabled>
                <option>{{ plan ? "按指标口径" : "计数" }}</option>
              </select></label
            >
            <label
              >行维度<select
                v-model="group"
                aria-label="行维度"
                @change="
                  if (!group || group === column) column = '';
                  useExample('');
                "
              >
                <option value="">不分组</option>
                <option v-for="d in compatible" :key="d.label">
                  {{ d.label }}
                </option>
              </select></label
            >
            <label v-if="compatible.length > 1"
              >列维度<select
                v-model="column"
                aria-label="列维度"
                :disabled="!group"
                @change="useExample('')"
              >
                <option value="">不拆列</option>
                <option
                  v-for="d in compatible.filter((d) => d.label !== group)"
                  :key="d.label"
                >
                  {{ d.label }}
                </option>
              </select></label
            >
            <label
              >筛选维度<select
                v-model="filter"
                aria-label="筛选维度"
                @change="
                  clear();
                  value = '';
                "
              >
                <option value="">不筛选</option>
                <option v-for="d in filters" :key="d.label">
                  {{ d.label }}
                </option>
              </select></label
            >
            <label v-if="filter"
              >等于<input
                aria-label="等于"
                v-model="value"
                @input="clear"
                placeholder="填写完整值"
            /></label>
            <button
              v-if="filters.length"
              class="picker"
              type="button"
              @click="choose()"
            >
              <SlidersHorizontal :size="16" />选择筛选值
            </button>
          </div>
          <small v-if="question.trim()"
            >以问题中的口径和分组为准，叠加手工筛选。直接修改度量或分组可切换为字段查询。</small
          >
        </fieldset>
      </form>
    </section>
    <section
      v-if="turn"
      class="answer"
      aria-label="数据集查询结果"
      aria-live="polite"
    >
      <div class="result-top">
        <div>
          <small>当前查询 · {{ time(turn.time) }}</small>
          <h2>{{ summary(turn) }}</h2>
        </div>
        <div class="tools">
          <button
            v-if="result"
            :disabled="busy"
            @click="run(starQuestion)"
            :title="
              saved
                ? '打开或关闭我的收藏'
                : '保存当前查询条件，清空历史后仍可提问'
            "
          >
            <Star :size="16" :fill="saved ? 'currentColor' : 'none'" />{{
              saved ? "已收藏" : "收藏问题"
            }}
          </button>
          <DatasetBasis
            v-if="result && catalog"
            :key="turn.id"
            :answer="result"
            :dataset="dataset"
            :turn="turn"
            :cat="catalog"
            @failed="
              (message) => {
                clear();
                past = [];
                error = message;
              }
            "
          />
          <button v-if="result" :disabled="busy" @click="adjusting = true">
            <Settings2 :size="16" />调整口径
          </button>
          <button
            v-if="result && filters.length"
            :disabled="busy"
            @click="choose(turn.id)"
          >
            <SlidersHorizontal :size="16" />调整筛选
          </button>
          <button
            class="primary"
            v-if="result && catalog && allowed(catalog, 'board:edit')"
            :disabled="busy"
            @click="
              emit('board', { turn, chart: result.group ? view : 'card' })
            "
          >
            <LayoutDashboard :size="15" />保存到看板
          </button>
          <button
            v-if="turn.parent"
            :disabled="busy"
            @click="resume(turn.parent)"
          >
            <Undo2 :size="15" />返回上一步
          </button>
        </div>
      </div>
      <div class="tools filter-tags" v-if="turn.intent.filters.length">
        <button
          v-for="c in turn.intent.filters"
          :key="c.field"
          :disabled="busy"
          :aria-label="'移除' + c.field + '筛选'"
          @click="again('去掉' + c.field + '筛选')"
        >
          {{ filterText(c) }}<X :size="13" />
        </button>
      </div>
      <form @submit.prevent="again(follow.trim())">
        <fieldset :disabled="busy">
          <div class="continue">
            <CornerDownRight :size="17" /><input
              v-model="follow"
              maxlength="180"
              aria-label="追问内容"
              placeholder="可追问「前3名」「只看上海仓、杭州仓」或「排除杭州仓」"
            />
            <button class="primary" :disabled="!follow.trim()">
              <ArrowUp :size="15" />继续追问
            </button>
          </div>
          <div class="examples">
            <button
              type="button"
              v-for="s in followExamples"
              :key="s"
              @click="again(s)"
            >
              {{ s }}
            </button>
          </div>
        </fieldset>
      </form>
      <div v-if="!result" class="bound">
        修改追问后可再次提交。<button :disabled="busy" @click="resume(turn.id)">
          重新计算本步
        </button>
      </div>
      <template v-else>
        <div class="output">
          <div class="visual">
            <div class="result-top">
              <div>
                <h3>
                  {{ result.measure }} · {{ display
                  }}{{ rank ? " · 全范围" : "" }}
                </h3>
                <div class="big">
                  <b class="ds-total">{{ result.total ?? "—" }}</b
                  ><span>{{ unit }}</span>
                </div>
              </div>
              <div v-if="result.group && rows.length" class="switcher">
                <button
                  v-for="[v, name, icon] in modes"
                  :key="v"
                  :aria-pressed="view === v"
                  @click="view = v"
                >
                  <component :is="icon" :size="15" />{{
                    result.cross && v === "table" ? "交叉表" : name
                  }}
                </button>
              </div>
            </div>
            <p v-if="!result.rows" class="nothing">
              没有符合条件的记录，请调整筛选范围。
            </p>
            <p v-else-if="result.total === null">
              {{ result.calculation?.report.total.note || "没有有效数值" }}
            </p>
            <template v-if="result.group && rows.length">
              <div class="chart-tools">
                <template v-if="rank">
                  <small class="rank-summary" aria-live="polite"
                    >{{ result.group }} · {{ rankLabel(rank) }} · 展示
                    {{ rows.length }} / {{ result.groups.length }} 组</small
                  >
                  <button
                    class="link"
                    v-if="rank.limit && rank.limit < result.groups.length"
                    :aria-expanded="expanded"
                    @click="expanded = !expanded"
                  >
                    {{ expanded ? "恢复榜单" : "展开全部分组" }}
                  </button>
                </template>
                <small v-else>{{ result.group }} · {{ rows.length }} 组</small>
                <select v-if="!rank" v-model="sort" aria-label="分组排序">
                  <option value="original">原始顺序</option>
                  <option value="desc">数值从高到低</option>
                  <option value="asc">数值从低到高</option>
                </select>
                <select v-model="size" aria-label="每页分组数">
                  <option v-for="n in [5, 12, 24, 50]" :key="n" :value="n">
                    每页 {{ n }} 组
                  </option>
                </select>
              </div>
              <CrossResult
                v-if="result.cross"
                :cross="result.cross"
                :answer="result"
                :rows="shown"
                :view="view"
                :unit="unit"
                :can-focus="canFocus"
                @focus="focus"
              />
              <DialogueChart
                v-else-if="view !== 'table'"
                :kind="view"
                :groups="shown"
                :metric="result.measure"
                :unit="unit"
                :can-focus="canFocus"
                @focus="focus"
              />
              <div
                v-if="!result.cross"
                class="raw"
                :class="{ compact: view !== 'table' }"
              >
                <div class="ds-plot heading">
                  <small>{{ result.group }}</small
                  ><small
                    >{{ result.measure
                    }}{{ unit ? "（" + unit + "）" : "" }}</small
                  ><small>行数</small>
                </div>
                <div
                  class="ds-plot"
                  v-for="(r, index) in shown"
                  :key="JSON.stringify(r.label)"
                >
                  <button
                    class="link"
                    v-if="canFocus && r.label"
                    :disabled="busy"
                    :aria-label="'只看' + r.label"
                    @click="focus(r.label)"
                  >
                    <span v-if="rank" class="position">{{
                      page * size + index + 1
                    }}</span
                    >{{ r.label }}<ArrowRight :size="13" />
                  </button>
                  <span v-else
                    ><span v-if="rank" class="position">{{
                      page * size + index + 1
                    }}</span
                    >{{ r.label ?? "空值" }}</span
                  ><b>{{ r.value ?? "—" }}</b
                  ><span>{{ r.rows }}</span>
                </div>
              </div>
              <div class="tools pages" v-if="rows.length > size">
                <button :disabled="page === 0" @click="page--">上一页</button
                ><small
                  >{{ page + 1 }} / {{ Math.ceil(rows.length / size) }}</small
                ><button
                  :disabled="(page + 1) * size >= rows.length"
                  @click="page++"
                >
                  下一页
                </button>
              </div>
              <small v-if="rank"
                >汇总包含所有命中行。并列按原序，空值排在最后。</small
              >
              <small v-else-if="canFocus"
                >点击行名称或图中数据点可只看该组。</small
              >
            </template>
          </div>
          <aside>
            <h3><Database :size="16" />查询依据</h3>
            <dl>
              <dt>数据集</dt>
              <dd>{{ dataset.name }} · v{{ dataset.version }}</dd>
              <dt>汇总</dt>
              <dd>
                {{ display
                }}{{
                  result.calculation
                    ? " · v" + result.calculation.plan.version
                    : ""
                }}
              </dd>
              <dt>范围</dt>
              <dd>
                {{ dataset.scope ? "授权范围内" : "当前数据集" }} · 命中
                {{ result.rows }} 行
              </dd>
              <dt>分组</dt>
              <dd>
                {{ axesLabel(result.group, result.cross?.field) || "不分组" }}
              </dd>
            </dl>
            <div v-if="result.hits.length" class="word-match">
              <b>命中词典 · 第 {{ dataset.vocabulary.version }} 版</b>
              <p v-for="h in result.hits" :key="h.word">
                {{ h.word }} → {{ rule(h.term) }}
              </p>
            </div>
            <p v-if="result.group && rows.length" class="insight">
              <b v-if="result.cross">按行合计比较　</b>
              {{ rank ? "全部分组 · " : "" }}{{ explanation }}
            </p>
            <small
              >数值汇总忽略空值，记录数含空值所在行。合计按全部命中行计算。</small
            >
          </aside>
        </div>
        <div v-if="result.calculation" class="breakdown">
          <h3><SlidersHorizontal :size="15" />指标口径与分项</h3>
          <p class="alias-hit" v-if="turn?.intent.query.indicatorAlias">
            指标同义词　{{ turn.intent.query.indicatorAlias }} →
            {{ result.measure }} · v{{ result.calculation.plan.version }}
          </p>
          <IndicatorProof
            :plan="result.calculation.plan"
            :report="result.calculation.report"
          />
        </div>
      </template>
    </section>
  </div>
</template>
<style scoped>
.picker {
  align-self: end;
  color: var(--green);
  border-color: var(--edge);
  background: var(--tint);
}
.dialogue .title,
.tools,
.examples,
.switcher,
.chart-tools,
.result-top,
.big,
.bound,
.question,
.continue,
.vocab-examples > div {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.title,
.result-top {
  justify-content: space-between;
}
.dialogue h1 {
  margin-bottom: 5px;
}
.dialogue h2 {
  margin: 5px 0;
  font-size: 18px;
}
.dialogue button[aria-pressed="true"],
.dialogue .filter-tags button,
.bound {
  color: var(--green);
  background: var(--tint);
}
.bound {
  border-radius: 8px;
  padding: 12px 16px;
  margin: 12px 0;
}
.dialogue .recent {
  max-height: 320px;
  overflow: auto;
}
.chart-tools small {
  margin-right: auto;
}
.recent .link {
  margin-left: auto;
  margin-right: 0;
}
.recent > button {
  width: 100%;
  border-width: 0 0 1px;
  border-radius: 0;
  text-align: left;
  justify-content: flex-start;
  padding: 12px;
  white-space: normal;
}
.recent > button b {
  flex: 1;
}
.question,
.continue {
  border: 1px solid var(--edge);
  border-radius: 10px;
  color: var(--green);
  padding: 6px 6px 6px 14px;
  gap: 6px;
}
.question:focus-within,
.continue:focus-within {
  border-color: var(--green);
  box-shadow: 0 0 0 3px var(--tint);
}
.dialogue :is(.question, .continue) input {
  flex: 1;
  min-width: 150px;
  border: 0;
  box-shadow: none;
  outline: none;
  margin: 0;
  background: transparent;
  padding: 9px 6px;
  font-size: 15px;
}
.continue {
  margin-top: 14px;
  background: var(--bg);
}
.examples {
  margin-top: 10px;
  gap: 6px;
}
.examples button,
.filter-tags button {
  padding: 5px 10px;
  font-size: 13px;
  min-height: 30px;
  white-space: normal;
}
.examples button {
  background: var(--bg);
  border-color: transparent;
}
.examples button:hover {
  border-color: var(--green);
  color: var(--green);
}
.vocab-examples,
.word-match,
.insight {
  border-radius: 8px;
  margin: 12px 0;
  background: var(--tint);
  padding: 12px 14px;
  line-height: 1.65;
  font-size: 14px;
}
.vocab-examples summary,
.word-match b {
  color: var(--green);
  font-weight: 600;
}
.vocab-examples summary {
  cursor: pointer;
}
.vocab-examples summary svg {
  vertical-align: middle;
  margin-right: 6px;
}
.alias-hit {
  color: var(--green);
  overflow-wrap: anywhere;
}
.alias-examples > div {
  overflow-wrap: anywhere;
}
.alias-examples button {
  white-space: normal;
  overflow-wrap: anywhere;
}
.vocab-examples > div {
  margin-top: 10px;
}
.vocab-examples small,
.composer fieldset > small {
  display: block;
  margin-top: 5px;
}
.dialogue .ds-controls {
  margin-top: 14px;
}
.ds-controls label {
  margin: 0;
}
.filter-tags {
  margin-top: 8px;
}
.output {
  margin-top: 20px;
  border-top: 1px solid var(--edge);
  padding-top: 22px;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(220px, 26%);
  gap: 24px;
}
.big {
  align-items: baseline;
  margin-top: 5px;
  gap: 5px;
}
.dialogue .ds-total {
  margin: 0;
  line-height: 1.25;
  letter-spacing: -0.5px;
}
.switcher {
  gap: 2px;
  background: var(--bg);
  border-radius: 8px;
  padding: 4px;
}
.switcher button {
  border: none;
  background: transparent;
  color: var(--muted);
  font-size: 13px;
  padding: 7px 10px;
  min-height: 30px;
  gap: 4px;
}
.dialogue .switcher button[aria-pressed="true"] {
  background: var(--tint);
  box-shadow: 0 1px 3px #18283e20;
}
.chart-tools {
  margin: 15px 0 8px;
  gap: 7px;
}
.rank-summary,
.position {
  color: var(--green);
  font-weight: 600;
}
.position {
  display: inline-block;
  min-width: 22px;
  padding: 2px 4px;
  background: var(--tint);
  margin-right: 5px;
  text-align: center;
  border-radius: 4px;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.chart-tools select {
  width: auto;
  max-width: 100%;
  font-size: 13px;
  padding: 6px;
  margin: 0;
  min-height: 32px;
}
.raw {
  margin: 12px 0;
}
.raw.compact {
  max-height: 200px;
  overflow: auto;
}
.raw .ds-plot {
  grid-template-columns: minmax(0, 1fr) minmax(76px, 1fr) 54px;
  gap: 8px;
  padding: 8px 10px;
  font-size: 14px;
}
.raw .ds-plot button {
  justify-self: start;
  justify-content: flex-start;
  white-space: normal;
  text-align: left;
  padding: 0;
  min-height: 24px;
}
.raw .ds-plot small:not(:first-child) {
  text-align: right;
}
.raw .heading {
  background: var(--bg);
  position: sticky;
  top: 0;
}
.pages {
  justify-content: flex-end;
  margin-bottom: 10px;
}
.output aside {
  border-left: 1px solid var(--edge);
  padding-left: 22px;
  min-width: 0;
}
dl {
  display: grid;
  grid-template-columns: 50px 1fr;
  gap: 12px 8px;
  font-size: 14px;
  line-height: 1.6;
}
dt {
  color: var(--muted);
}
dd {
  margin: 0;
}
.word-match p {
  margin: 4px 0;
}
.insight {
  background: var(--bg);
}
.breakdown {
  margin-top: 20px;
  border-top: 1px solid var(--edge);
  padding-top: 20px;
}
@media (max-width: 1050px) {
  .output {
    grid-template-columns: minmax(0, 1fr);
  }
  .output aside {
    border-top: 1px solid var(--edge);
    border-left: 0;
    padding: 16px 0 0;
  }
}
@media (max-width: 640px) {
  .title .tools {
    gap: 5px;
  }
  .title .tools button {
    padding-inline: 7px;
    gap: 4px;
  }
  .dialogue :is(.question, .continue) input {
    flex-basis: calc(100% - 30px);
    font-size: 14px;
  }
  .question,
  .continue {
    padding: 8px;
  }
  .question .primary,
  .continue .primary {
    flex: 1;
  }
  .chart-tools small {
    width: 100%;
  }
  .switcher {
    width: 100%;
  }
  .switcher button {
    flex: 1;
    padding: 6px 3px;
  }
  .recent > button small {
    display: none;
  }
}
</style>
